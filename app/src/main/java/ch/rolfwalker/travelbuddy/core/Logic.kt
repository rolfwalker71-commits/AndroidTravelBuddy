package ch.rolfwalker.travelbuddy.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.net.URLEncoder
import java.text.Normalizer
import java.time.ZoneId

// Pure logic ported 1:1 from the iOS Kit (TripModels, TodayModels, AccountModels).

// MARK: - Timeline

/** A day of the plan. `dayKey == null`: events without a date (at the end). */
data class TripDayGroup(val dayKey: String?, val events: List<TripEvent>, val dayNumber: Int?) {
    val id: String get() = dayKey ?: "undated"
}

object TripTimeline {
    /** Grouped by start day ascending, "Ohne Datum" last; within the day by instant, then time, sortKey, id. */
    fun groups(events: List<TripEvent>, tripStart: String? = null, tripZone: ZoneId = ZoneId.systemDefault()): List<TripDayGroup> {
        val sorted = sort(events, tripZone)
        val order = mutableListOf<String?>()
        val buckets = linkedMapOf<String?, MutableList<TripEvent>>()
        for (e in sorted) {
            val key = e.startDate
            if (!buckets.containsKey(key)) order.add(key)
            buckets.getOrPut(key) { mutableListOf() }.add(e)
        }
        return order.map { key ->
            val number = if (key != null && tripStart != null) TBDate.days(tripStart, key)?.plus(1) else null
            TripDayGroup(key, buckets[key] ?: emptyList(), number?.takeIf { it >= 1 })
        }
    }

    fun sort(events: List<TripEvent>, tripZone: ZoneId): List<TripEvent> = events.sortedWith { a, b ->
        val da = a.startDate ?: "9999-12-31"; val db = b.startDate ?: "9999-12-31"
        if (da != db) return@sortedWith da.compareTo(db)
        val ia = a.startInstant(tripZone); val ib = b.startInstant(tripZone)
        if (a.startTime != null && b.startTime != null && ia != null && ib != null && ia != ib) return@sortedWith ia.compareTo(ib)
        if ((a.startTime == null) != (b.startTime == null)) return@sortedWith if (a.startTime != null) -1 else 1
        if (a.sortKey != b.sortKey) return@sortedWith a.sortKey.compareTo(b.sortKey)
        a.id.compareTo(b.id)
    }
}

// MARK: - Trip list

data class TripPhaseGroup(val phase: TripPhase, val trips: List<TripSummary>)

object TripListLogic {
    /** Grouped by phase: Unterwegs, Demnächst, Vergangen. Past newest first. */
    fun groups(trips: List<TripSummary>, phaseOf: (TripSummary) -> TripPhase, query: String = ""): List<TripPhaseGroup> {
        val q = normalize(query)
        val filtered = if (q.isEmpty()) trips else trips.filter { t ->
            listOf(t.title, t.destination ?: "", t.nextEvent?.title ?: "").any { normalize(it).contains(q) }
        }
        return TripPhase.entries.mapNotNull { phase ->
            val items = filtered.filter { phaseOf(it) == phase }.sortedWith { a, b ->
                val da = a.startDate ?: "9999-12-31"; val db = b.startDate ?: "9999-12-31"
                if (da != db) (if (phase == TripPhase.PAST) db.compareTo(da) else da.compareTo(db)) else a.id.compareTo(b.id)
            }
            if (items.isEmpty()) null else TripPhaseGroup(phase, items)
        }
    }

    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").trim()
}

// MARK: - Guest link

object TripShareLink {
    /** `<server>/t/<shareToken>` (like `tripShareUrl` in the web client). */
    fun url(base: String, token: String): String? {
        val origin = base.trimEnd('/')
        val encoded = URLEncoder.encode(token, "UTF-8").replace("+", "%20")
        if (encoded.isEmpty()) return null
        return "$origin/t/$encoded"
    }
}

// MARK: - Day role

/** How an event appears on a day: role, displayed time (wall clock), label and zone of this time. */
data class DayDisplay(val role: DayRole, val time: String?, val label: String?, val zoneID: String?)

object DayRules {
    val stayTypes = setOf("Hotel", "Unterkunft")

    /** null when the event does not touch the day (or has no start date). */
    fun display(e: TripEvent, day: String, catalog: EventCatalog): DayDisplay? {
        val start = e.startDate ?: return null
        val type = catalog.typeOrFallback(e.type)
        val endRaw = e.endDate ?: start
        val end = if (endRaw < start) start else endRaw
        if (day < start || day > end) return null
        if (e.type == "Kreuzfahrt" && e.detail("entryKind") == "Reise") return DayDisplay(DayRole.MIDDLE, null, "Unterwegs", null)
        if (end == start) return DayDisplay(DayRole.SINGLE, e.startTime, null, e.startTz)
        if (day == start) return DayDisplay(DayRole.START, e.startTime, type.startLabel.ifEmpty { null }, e.startTz)
        if (day == end) return DayDisplay(DayRole.END, e.endTime, type.endLabel.ifEmpty { null }, e.endTz ?: e.startTz)
        return DayDisplay(DayRole.MIDDLE, null, if (e.type in stayTypes) "Aufenthalt" else "Unterwegs", null)
    }

    /** Server fields win; otherwise own computation. */
    fun resolve(e: TripEvent, day: String, catalog: EventCatalog): DayDisplay? {
        val role = e.dayRole ?: return display(e, day, catalog)
        val computed = display(e, day, catalog)
        return DayDisplay(role, e.displayTime, e.displayLabel ?: computed?.label,
            when (role) { DayRole.END -> e.endTz ?: e.startTz; DayRole.MIDDLE -> null; else -> e.startTz })
    }

    fun annotated(e: TripEvent, day: String, catalog: EventCatalog): TripEvent {
        val d = display(e, day, catalog) ?: return e
        return e.copy(dayRole = d.role, displayTime = d.time, displayLabel = d.label)
    }
}

// MARK: - Today

/** A line of the day: an event in its role (start, end, ongoing) with instant. */
data class TodayEntry(
    val event: TripEvent,
    val role: Role,
    /** Wall clock `HH:mm` (in [zoneID]), null without time. */
    val time: String?,
    val zoneID: String?,
    val instant: Long?,
    val label: String?,
) {
    enum class Role { START, END, ONGOING }
    val id: String get() = "${event.id}-${role.name.lowercase()}"
}

/** Prepared today state for the UI: one pipeline for server response and offline state. */
data class TodayPlan(
    val trip: TodayTrip?,
    val upcoming: TodayUpcoming?,
    val date: String,
    val zoneID: String,
    val generatedAt: Long?,
    val isOffline: Boolean = false,
    val ongoing: List<TodayEntry> = emptyList(),
    val entries: List<TodayEntry> = emptyList(),
    val tomorrow: List<TodayEntry> = emptyList(),
    val next: TodayEntry? = null,
    val tasks: List<TodayTask> = emptyList(),
    val deadlines: List<TodayDeadline> = emptyList(),
    val review: Int = 0,
    val ledger: TodayLedger? = null,
) {
    val tripZone: ZoneId get() = TripClock.zone(zoneID) ?: ZoneId.systemDefault()
    val isEmpty: Boolean get() = entries.isEmpty() && ongoing.isEmpty()

    /** Remaining seconds until "Als Nächstes". */
    fun remaining(nowMs: Long): Double? = next?.instant?.let { (it - nowMs) / 1000.0 }

    /** Ring progress 0…1: share of the waiting time since the previous entry (at most 6 h). */
    fun ringProgress(nowMs: Long): Double {
        val target = next?.instant ?: return 0.0
        val previous = entries.mapNotNull { it.instant }.filter { it < target }.maxOrNull()
        val window = minOf(6 * 3600_000L, previous?.let { target - it } ?: 6 * 3600_000L)
        if (window <= 0) return 1.0
        val left = maxOf(0L, target - nowMs)
        return (1 - left.toDouble() / window).coerceIn(0.0, 1.0)
    }
}

object TodayPlanner {
    fun plan(response: TodayResponse, catalog: EventCatalog, nowMs: Long = AppClock.now(), isOffline: Boolean = false): TodayPlan {
        val zoneID = response.trip?.timezone ?: response.now?.tz ?: ZoneId.systemDefault().id
        val zone = TripClock.zone(zoneID) ?: ZoneId.systemDefault()
        val date = response.date ?: TBDate.isoDay(nowMs, zone)
        val built = entries(response.events, date, zone, catalog)
        val entries = built.filter { it.role != TodayEntry.Role.ONGOING }
        val tomorrowDate = TBDate.addDays(1, date) ?: date
        val tomorrow = entries(response.tomorrow, tomorrowDate, zone, catalog).filter { it.role != TodayEntry.Role.ONGOING }
        val computed = entries.firstOrNull { (it.instant ?: Long.MIN_VALUE) >= nowMs }
            ?: tomorrow.firstOrNull { (it.instant ?: Long.MIN_VALUE) >= nowMs }
        val serverEntry = response.next?.let { entry(it, date, zone, catalog) }
        val t = serverEntry?.instant
        val next = if (serverEntry != null && t != null && t >= nowMs && (computed == null || (computed.instant ?: Long.MAX_VALUE) >= t)) serverEntry else computed
        return TodayPlan(
            trip = response.trip, upcoming = response.upcoming, date = date, zoneID = zoneID,
            generatedAt = response.generatedAt?.let { TBDate.parseTimestamp(it) }, isOffline = isOffline,
            ongoing = built.filter { it.role == TodayEntry.Role.ONGOING }, entries = entries, tomorrow = tomorrow, next = next,
            tasks = response.tasks, deadlines = response.deadlines, review = response.review, ledger = response.ledger,
        )
    }

    /** Entries for events on a day: without time first, then by instant; ongoing grouped at the end. */
    fun entries(events: List<TripEvent>, date: String, zone: ZoneId, catalog: EventCatalog): List<TodayEntry> {
        val out = events.filter { it.type != "Aufgabe" }.mapNotNull { entry(it, date, zone, catalog) }
        return out.sortedWith { a, b ->
            val ao = a.role == TodayEntry.Role.ONGOING; val bo = b.role == TodayEntry.Role.ONGOING
            if (ao != bo) return@sortedWith if (bo) -1 else 1
            val x = a.instant; val y = b.instant
            when {
                x != null && y != null -> if (x != y) x.compareTo(y) else a.event.sortKey.compareTo(b.event.sortKey)
                x == null && y != null -> -1
                x != null && y == null -> 1
                else -> {
                    if (a.time != null && b.time != null && a.time != b.time) a.time.compareTo(b.time)
                    else if (a.event.sortKey != b.event.sortKey) a.event.sortKey.compareTo(b.event.sortKey)
                    else a.event.id.compareTo(b.event.id)
                }
            }
        }
    }

    fun entry(e: TripEvent, date: String, zone: ZoneId, catalog: EventCatalog): TodayEntry? {
        val d = DayRules.resolve(e, date, catalog)
            ?: return if (e.startDate == null) TodayEntry(e, TodayEntry.Role.START, e.startTime, e.startTz, null, null) else null
        val role = when (d.role) { DayRole.MIDDLE -> TodayEntry.Role.ONGOING; DayRole.END -> TodayEntry.Role.END; else -> TodayEntry.Role.START }
        var instant: Long? = null
        if (d.time != null && role != TodayEntry.Role.ONGOING) {
            val z = if (role == TodayEntry.Role.END) e.endZone(zone) else e.startZone(zone)
            val instantDate = if (role == TodayEntry.Role.END) (e.endDate ?: date) else (e.startDate ?: date)
            instant = TripClock.instant(instantDate, d.time, z)
        }
        return TodayEntry(e, role, d.time, d.zoneID, instant, d.label)
    }

    /** Derive the today state from a (cached) trip without the server; same rules as the server. */
    fun response(detail: TripDetail, nowMs: Long = AppClock.now(), myParticipantId: Int? = null, ledger: TodayLedger? = null, catalog: EventCatalog): TodayResponse {
        val trip = detail.trip
        val zone = trip.zone
        val today = TBDate.isoDay(nowMs, zone)
        val tomorrow = TBDate.addDays(1, today) ?: today
        val visible = detail.events.filter { e -> myParticipantId == null || e.participantIds.isEmpty() || myParticipantId in e.participantIds }
        fun on(day: String): List<TripEvent> {
            val list = visible.filter { it.type != "Aufgabe" && DayRules.display(it, day, catalog) != null }.map { DayRules.annotated(it, day, catalog) }
            return TripTimeline.sort(list, zone)
        }
        val tasks = visible.filter { it.type == "Aufgabe" && it.detail("done") != "true" && (it.startDate ?: today) <= tomorrow }
            .map { TodayTask(it.id, it.title, it.startDate) }
        val deadlines = visible.mapNotNull { e ->
            val c = e.cancelUntil ?: return@mapNotNull null
            if (c >= today && (TBDate.days(today, c) ?: 99) <= 14) TodayDeadline(e.id, e.title, "cancel", c) else null
        }.sortedBy { it.date }
        val dayIndex = trip.startDate?.let { TBDate.days(it, today) }?.plus(1)
        val dayCount = trip.startDate?.let { s -> trip.endDate?.let { TBDate.days(s, it) } }?.plus(1)
        return TodayResponse(
            generatedAt = java.time.Instant.ofEpochMilli(nowMs).toString(),
            trip = TodayTrip(trip.id, trip.title, trip.destination, trip.startDate, trip.endDate, dayIndex, dayCount, trip.coverUrl, trip.timezone),
            date = today,
            now = TodayNow(TBDate.displayTime(nowMs, zone), zone.id),
            events = on(today), tomorrow = on(tomorrow).filter { it.dayRole != DayRole.MIDDLE },
            tasks = tasks, deadlines = deadlines, review = detail.events.count { it.status.isProposal }, ledger = ledger,
        )
    }
}

// MARK: - Facts per type

/** The big facts on the ticket card: per type the fields you need at the counter. */
data class EventFact(val key: String, val label: String, val value: String, val mono: Boolean)

object EventFacts {
    private val priority = mapOf(
        "Flug" to listOf("departureTerminal", "departureGate", "seat", "boardingTime", "flightNumber"),
        "Zugreisen" to listOf("departurePlatform", "coach", "seat", "trainNumber"),
        "Mietauto" to listOf("pickupPlace", "pickupHours", "emergencyPhone", "vehicleCategory"),
        "Transfer" to listOf("meetingPoint", "originPlace", "driverContact", "destinationPlace"),
        "Hotel" to listOf("address", "accessCode", "checkInFrom", "checkOutUntil"),
        "Unterkunft" to listOf("address", "accessCode", "checkInFrom", "checkOutUntil"),
        "Kreuzfahrt" to listOf("cabin", "terminal", "allAboard", "ship"),
        "Ausflug" to listOf("meetingPoint", "voucher", "durationMinutes", "bring"),
        "Restaurant" to listOf("reservationName", "partySize", "table", "dressCode"),
        "Veranstaltung" to listOf("doorsOpen", "seat", "venue", "ticketNumber"),
        "Versicherung" to listOf("emergencyPhone", "policyNumber", "insurer"),
        "Visum" to listOf("authorizationNumber", "applicationStatus", "country", "documentKind"),
        "Aufgabe" to emptyList(),
    )

    val monoKeys = setOf(
        "departureTerminal", "departureGate", "seat", "boardingTime", "flightNumber", "departurePlatform", "coach",
        "trainNumber", "accessCode", "checkInFrom", "checkOutUntil", "cabin", "terminal", "allAboard", "doorsOpen",
        "ticketNumber", "policyNumber", "authorizationNumber", "emergencyPhone", "pickupHours", "partySize", "table",
        "bookingReference", "checkInOpens", "checkInCloses", "arrivalTerminal", "arrivalGate", "baggageBelt",
        "arrivalPlatform", "durationMinutes",
    )

    fun big(event: TripEvent, catalog: EventCatalog, participantId: Int? = null, limit: Int = 4): List<EventFact> {
        val type = catalog.typeOrFallback(event.type)
        val out = mutableListOf<EventFact>()
        val used = mutableSetOf<String>()
        fun add(key: String) {
            if (out.size >= limit || key in used) return
            val f = fact(key, event, type, catalog, participantId) ?: return
            if (f.value.length > 48) return
            used.add(key); out.add(f)
        }
        (priority[type.id] ?: priority[catalog.aliases[type.id] ?: ""] ?: emptyList()).forEach(::add)
        catalog.fields(type).filter { it.important }.forEach { add(it.key) }
        return out
    }

    fun fact(key: String, event: TripEvent, type: EventTypeDef, catalog: EventCatalog, participantId: Int?): EventFact? {
        var label: String? = null
        val value: String? = when (key) {
            "address" -> { label = "Adresse"; event.address }
            "bookingReference" -> { label = "Buchung"; event.bookingReference }
            "seat", "coach" -> {
                label = if (key == "seat") "Sitz" else "Wagen"
                passenger(event, participantId)?.get(key).str?.takeIf { it.isNotEmpty() } ?: if (key == "seat") event.detail("seat") else null
            }
            else -> event.detail(key)
        }
        if (label == null) label = catalog.field(key, type)?.label ?: key
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val f = catalog.field(key, type)
        val display = when {
            f?.kind == FieldKind.SELECT -> f.optionLabel(v)
            key == "durationMinutes" && v.toIntOrNull() != null -> TBDate.duration(v.toInt())
            f?.kind == FieldKind.BOOL -> if (v == "true") "Ja" else "Nein"
            else -> v
        }
        return EventFact(key, label, display, key in monoKeys)
    }

    /** Entry of "me" in `details.passengers`, otherwise the first one. */
    fun passenger(event: TripEvent, participantId: Int?): Map<String, JsonElement>? {
        val list = event.details["passengers"].arr?.mapNotNull { it.obj } ?: return null
        if (list.isEmpty()) return null
        if (participantId != null) list.firstOrNull { it["participantId"].int == participantId }?.let { return it }
        return list.first()
    }

    /** Summary line of a row (catalog `summary` fields). */
    fun summary(event: TripEvent, catalog: EventCatalog): List<String> {
        val type = catalog.typeOrFallback(event.type)
        return type.summary.mapNotNull { fact(it, event, type, catalog, null)?.value }
    }
}

// MARK: - Account

object VersionLine {
    /** «TravelBuddy 0.1.0 (Build 1) · Server 0.1.0 · Stand 11.10.2026 14:30» */
    fun text(appVersion: String, build: String, server: ServerVersion?, nowMs: Long = AppClock.now()): String =
        listOf("TravelBuddy $appVersion (Build $build)", "Server ${server?.version ?: "–"}", "Stand ${TBDate.displayDateTime(nowMs)}").joinToString(" · ")

    fun mismatch(app: String, server: String?): Boolean {
        if (server == null) return false
        fun major(v: String) = v.split(".").firstOrNull()?.filter { it.isDigit() }?.toIntOrNull()
        val a = major(app) ?: return false
        val s = major(server) ?: return false
        return a != s
    }
}

object PasswordPolicy {
    const val MIN_LENGTH = 12
    const val MAX_LENGTH = 200

    fun problems(current: String, new: String, confirmation: String): List<String> {
        val out = mutableListOf<String>()
        if (current.isEmpty()) out.add("Bitte gib dein aktuelles Passwort ein.")
        if (new.length < MIN_LENGTH) out.add("Das neue Passwort braucht mindestens $MIN_LENGTH Zeichen (noch ${MIN_LENGTH - new.length}).")
        else if (new.length > MAX_LENGTH) out.add("Das neue Passwort darf höchstens $MAX_LENGTH Zeichen lang sein.")
        if (current.isNotEmpty() && new.isNotEmpty() && new == current) out.add("Das neue Passwort muss sich vom aktuellen unterscheiden.")
        if ((confirmation.isNotEmpty() || new.isNotEmpty()) && new != confirmation) out.add("Die beiden neuen Passwörter stimmen nicht überein.")
        return out
    }
}

/** `GET/PUT /v1/me/notification-prefs`: one switch per kind, plus `leadTimes` and `quietHours`. Unknown keys stay. */
data class NotificationPrefs(val raw: Map<String, JsonElement> = emptyMap()) {
    fun isOn(kind: TripNotificationKind): Boolean = raw[kind.prefKey].bool ?: true
    fun set(kind: TripNotificationKind, on: Boolean) = copy(raw = raw + (kind.prefKey to JsonPrimitive(on)))

    val leadTimes: LeadTimes get() = raw["leadTimes"]?.let { runCatching { TBJson.decodeFromJsonElement<LeadTimes>(it) }.getOrNull() } ?: LeadTimes()
    val quietHours: QuietHours get() = raw["quietHours"]?.let { runCatching { TBJson.decodeFromJsonElement<QuietHours>(it) }.getOrNull() } ?: QuietHours()

    fun withLeadTimes(v: LeadTimes) = copy(raw = raw + ("leadTimes" to TBJson.encodeToJsonElement(v)))
    fun withQuietHours(v: QuietHours) = copy(raw = raw + ("quietHours" to TBJson.encodeToJsonElement(v)))

    fun toJson(): JsonObject = JsonObject(raw)
}

// MARK: - Destinations (deep links)

/** Target within the app from a link (`travelbuddy://event/3/17`), a widget or a notification. */
sealed interface AppDestination {
    data object Today : AppDestination
    data object Trips : AppDestination
    data object Account : AppDestination
    data object Inbox : AppDestination
    data class TripDest(val id: Int) : AppDestination
    data class EventDest(val tripID: Int, val eventID: Int, val action: String = "open") : AppDestination
    data class LedgerDest(val id: Int) : AppDestination

    companion object {
        const val SCHEME = "travelbuddy"

        fun url(d: AppDestination): String = when (d) {
            Today -> "$SCHEME://today"
            Trips -> "$SCHEME://trips"
            Account -> "$SCHEME://account"
            Inbox -> "$SCHEME://inbox"
            is TripDest -> "$SCHEME://trip/${d.id}"
            is EventDest -> "$SCHEME://event/${d.tripID}/${d.eventID}"
            is LedgerDest -> "$SCHEME://ledger/${d.id}"
        }

        fun parse(url: String?): AppDestination? {
            if (url == null) return null
            val uri = try { java.net.URI(url) } catch (_: Exception) { return null }
            if (uri.scheme?.lowercase() != SCHEME) return null
            val parts = mutableListOf<String>()
            uri.host?.takeIf { it.isNotEmpty() }?.let { parts.add(it.lowercase()) }
            parts += (uri.path ?: "").split("/").filter { it.isNotEmpty() }
            val area = parts.firstOrNull() ?: return null
            val rest = parts.drop(1)
            fun id(s: String) = s.trim().toIntOrNull()?.takeIf { it > 0 }
            val section = uri.query?.split("&")?.firstOrNull { it.startsWith("section=") }?.substringAfter("=")
            return when (area) {
                "today", "heute" -> if (rest.isEmpty()) Today else null
                "trips", "reisen" -> if (rest.isEmpty()) Trips else null
                "account", "konto" -> if (rest.isEmpty()) Account else null
                "inbox", "pruefung" -> if (rest.isEmpty()) Inbox else null
                "trip" -> rest.singleOrNull()?.let(::id)?.let { TripDest(it) }
                "ledger" -> rest.singleOrNull()?.let(::id)?.let { LedgerDest(it) }
                "event" -> if (rest.size == 2) {
                    val t = id(rest[0]); val e = id(rest[1])
                    if (t != null && e != null) EventDest(t, e, when (section) { "documents" -> "document"; "route" -> "route"; else -> "open" }) else null
                } else null
                else -> null
            }
        }
    }
}
