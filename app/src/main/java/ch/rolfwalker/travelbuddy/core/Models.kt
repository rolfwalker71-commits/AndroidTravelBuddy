@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package ch.rolfwalker.travelbuddy.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import java.time.ZoneId

// Shapes follow docs/CONTRACT.md of the TravelBuddy server (same as the iOS app, TripModels.swift).
// Dates `YYYY-MM-DD`, times `HH:mm`, timestamps UTC ISO 8601. All decoders are lenient.

// MARK: - Trip

@Serializable
enum class TripStatus(val title: String) {
    @SerialName("planned") PLANNED("Geplant"),
    @SerialName("active") ACTIVE("Unterwegs"),
    @SerialName("done") DONE("Abgeschlossen"),
    @SerialName("cancelled") CANCELLED("Abgesagt");

    val raw: String get() = name.lowercase()
}

/** Phase of a trip relative to "today". Server: `upcoming|active|past`; older states `current`. */
@Serializable
enum class TripPhase(val title: String) {
    @JsonNames("current") @SerialName("active") ACTIVE("Unterwegs"),
    @SerialName("upcoming") UPCOMING("Demnächst"),
    @SerialName("past") PAST("Vergangen");

    companion object {
        /** Same rule as the server: past when the end is before today; active from the start. */
        fun compute(startDate: String?, endDate: String?, today: String): TripPhase {
            if (endDate != null && endDate < today) return PAST
            if (startDate != null && startDate <= today) return ACTIVE
            return UPCOMING
        }
    }
}

@Serializable
data class TripNextEvent(val id: Int, val type: String = "", val title: String = "", val startDate: String? = null, val startTime: String? = null)

/** Entry of `GET /v1/trips`. */
@Serializable
data class TripSummary(
    val id: Int,
    val title: String = "",
    val status: TripStatus = TripStatus.PLANNED,
    val destination: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val eventCount: Int = 0,
    val travelerCount: Int = 0,
    val ledgerId: Int? = null,
    val nextEvent: TripNextEvent? = null,
    val phase: TripPhase? = null,
    val coverUrl: String? = null,
    val needsReviewCount: Int = 0,
    val timezone: String? = null,
    val homeCurrency: String? = null,
)

@Serializable
data class TripListResponse(val trips: List<TripSummary> = emptyList())

@Serializable
data class Trip(
    val id: Int,
    val title: String = "",
    val status: TripStatus = TripStatus.PLANNED,
    val destination: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val summary: String? = null,
    val notes: String? = null,
    val ledgerId: Int? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val coverUrl: String? = null,
    val homeCurrency: String? = null,
    /** Default zone of the trip (IANA), e.g. `Europe/Zurich`. */
    val timezone: String? = null,
    val needsReviewCount: Int = 0,
    val phase: TripPhase? = null,
) {
    /** Zone of the trip; without one the device zone. */
    val zone: ZoneId get() = TripClock.zone(timezone) ?: ZoneId.systemDefault()
    val currency: String get() = (homeCurrency ?: "CHF").uppercase()
}

/** Participant. The id is the same as `Member.id` in the ledger. */
@Serializable
data class Traveler(
    val id: Int,
    val displayName: String = "",
    val email: String? = null,
    val userId: Int? = null,
    /** null when the guest link was revoked (or not delivered). */
    val shareToken: String? = null,
    val coupleId: Int? = null,
    /** 0–7, stable color for avatar and charts. */
    val colorIndex: Int? = null,
) {
    val initials: String
        get() {
            val letters = displayName.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().toString() }
            return if (letters.isEmpty()) "?" else letters.uppercase()
        }
}

@Serializable
data class TripComment(
    val id: Int,
    val eventId: Int? = null,
    val userId: Int? = null,
    val author: String = "",
    val body: String = "",
    val createdAt: String = "",
)

@Serializable
data class TripCommentResponse(val comment: TripComment)

// MARK: - Event

@Serializable
enum class EventStatus(val title: String) {
    @SerialName("confirmed") CONFIRMED("Bestätigt"),
    @SerialName("proposed") PROPOSED("Vorschlag"),
    @SerialName("needs_review") NEEDS_REVIEW("Zu prüfen");

    val isProposal: Boolean get() = this != CONFIRMED
}

@Serializable
enum class PaymentStatus(val title: String) {
    @SerialName("open") OPEN("Offen"),
    @SerialName("paid") PAID("Bezahlt"),
    @SerialName("deposit") DEPOSIT("Anzahlung"),
    @SerialName("onsite") ONSITE("Vor Ort");

    val raw: String get() = name.lowercase()

    companion object {
        fun from(raw: String?): PaymentStatus? = entries.firstOrNull { it.raw == raw }
    }
}

/** Origin of a field value (`fieldsMeta`). */
@Serializable
data class FieldMeta(
    val source: String = "unknown",
    val confidence: Double? = null,
    val documentId: Int? = null,
    val page: Int? = null,
    val quote: String? = null,
    val locked: Boolean? = null,
    val needsReview: Boolean? = null,
) {
    /** Recognized from a document (filled dot) instead of by hand (ring). */
    val isFromDocument: Boolean get() = source == "document" || source == "derived" || source == "geocoded"
}

/** Place of an event (derived by the server, read-only). */
@Serializable
data class EventPlace(
    val role: String = "venue",
    val label: String? = null,
    val address: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    val id: String get() = "$role|${label ?: ""}|${address ?: ""}"
    val hasCoordinate: Boolean get() = lat != null && lon != null

    val roleTitle: String
        get() = when (role) {
            "start" -> "Start"
            "end" -> "Ziel"
            "pickup" -> "Abholung"
            "return" -> "Rückgabe"
            "venue" -> "Ort"
            "stop" -> "Station"
            else -> role.replaceFirstChar { it.uppercase() }
        }

    val title: String get() = label?.takeIf { it.isNotEmpty() } ?: address ?: roleTitle
}

@Serializable
enum class DayRole {
    @SerialName("single") SINGLE,
    @SerialName("start") START,
    @SerialName("middle") MIDDLE,
    @SerialName("end") END,
}

@Serializable
data class TripEvent(
    val id: Int,
    val tripId: Int = 0,
    val type: String = "Aufgabe",
    val title: String = "",
    val startDate: String? = null,
    val endDate: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val startTz: String? = null,
    val endTz: String? = null,
    val location: String? = null,
    val address: String? = null,
    val provider: String? = null,
    val bookingReference: String? = null,
    val website: String? = null,
    val phone: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val notes: String? = null,
    val details: Map<String, JsonElement> = emptyMap(),
    val sortKey: Int = 0,
    val documentIds: List<Int> = emptyList(),
    val documents: List<TBDocument> = emptyList(),
    val comments: List<TripComment> = emptyList(),
    val imageUrl: String? = null,
    /** Origin of the image: `generated`, `uploaded` or `imported`. */
    val imageSource: String? = null,
    val mapUrl: String? = null,
    val status: EventStatus = EventStatus.CONFIRMED,
    val participantIds: List<Int> = emptyList(),
    val priceMinor: Long? = null,
    val currency: String? = null,
    val paymentStatus: PaymentStatus? = null,
    val paidByParticipantId: Int? = null,
    val cancelUntil: String? = null,
    val expenseId: Int? = null,
    val fieldsMeta: Map<String, FieldMeta> = emptyMap(),
    val sourceDocumentId: Int? = null,
    val places: List<EventPlace> = emptyList(),
    /** Day role, display time and label on the viewed day (`/v1/today`, `/v1/trips/:id/day/:date`, summary). */
    val dayRole: DayRole? = null,
    val displayTime: String? = null,
    val displayLabel: String? = null,
) {
    val hasCoordinate: Boolean get() = lat != null && lon != null

    /** Value of a type field from `details` as text. */
    fun detail(key: String): String? = details[key].str?.trim()?.takeIf { it.isNotEmpty() }

    val hasDocuments: Boolean get() = documentIds.isNotEmpty() || documents.isNotEmpty()

    /** Places for the map: `places` from the server, otherwise derived from event and type fields. */
    val resolvedPlaces: List<EventPlace>
        get() {
            if (places.isNotEmpty()) return places
            val out = mutableListOf<EventPlace>()
            val pairs = listOf(
                Triple("pickupPlace", "pickup", "pickupAddress"), Triple("returnPlace", "return", "returnAddress"),
                Triple("originPlace", "start", "originAddress"), Triple("destinationPlace", "end", "destinationAddress"),
                Triple("terminal", "venue", "terminalAddress"), Triple("venue", "venue", "venueAddress"),
            )
            for ((key, role, addressKey) in pairs) {
                val label = detail(key)
                val addr = detail(addressKey)
                if (label == null && addr == null) continue
                if (out.any { it.role == role && role == "venue" }) continue
                out.add(EventPlace(role, label, addr, null, null))
            }
            if (out.isEmpty()) {
                if (address != null || location != null || hasCoordinate) out.add(EventPlace("venue", location, address, lat, lon))
            } else if ((hasCoordinate || address != null) && (out[0].address == null || !out[0].hasCoordinate)) {
                var first = out[0]
                if (first.address == null) first = first.copy(address = address)
                if (!first.hasCoordinate) first = first.copy(lat = lat, lon = lon)
                out[0] = first
            }
            return out
        }

    /** Wall clock zones: start in `startTz`, end in `endTz`, otherwise the trip zone. */
    fun startZone(trip: ZoneId): ZoneId = TripClock.zone(startTz) ?: trip
    fun endZone(trip: ZoneId): ZoneId = TripClock.zone(endTz) ?: TripClock.zone(startTz) ?: trip

    fun startInstant(trip: ZoneId): Long? = TripClock.instant(startDate, startTime, startZone(trip))

    fun endInstant(trip: ZoneId): Long? {
        if (endTime == null && endDate == null) return null
        return TripClock.instant(endDate ?: startDate, endTime, endZone(trip))
    }
}

// MARK: - Document

@Serializable
enum class AnalysisStatus(val title: String) {
    @SerialName("pending") PENDING("Wartet auf Auswertung"),
    @SerialName("processing") PROCESSING("Wird ausgewertet …"),
    @SerialName("done") DONE("Ausgewertet"),
    @SerialName("failed") FAILED("Auswertung fehlgeschlagen"),
    @SerialName("skipped") SKIPPED("Nicht ausgewertet");

    val isFinished: Boolean get() = this == DONE || this == FAILED || this == SKIPPED
}

@Serializable
data class ProposedTrip(
    val title: String? = null,
    val destination: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val timezone: String? = null,
    val eventCount: Int = 0,
    val candidateTripIds: List<Int> = emptyList(),
)

@Serializable
data class DocumentAddress(
    val eventId: Int? = null,
    val label: String? = null,
    val address: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
)

@Serializable
data class TBDocument(
    val id: Int,
    val title: String = "",
    val fileName: String = "",
    val contentType: String = "application/pdf",
    val sizeBytes: Long = 0,
    val pages: Int? = null,
    val sha256: String? = null,
    val createdAt: String? = null,
    val analysisStatus: AnalysisStatus = AnalysisStatus.PENDING,
    val analysisError: String? = null,
    val summary: String? = null,
    val tripIds: List<Int> = emptyList(),
    val eventIds: List<Int> = emptyList(),
    val thumbnailUrl: String? = null,
    val fileUrl: String? = null,
    val source: String? = null,
    val proposedTrip: ProposedTrip? = null,
    val addresses: List<DocumentAddress> = emptyList(),
) {
    val isPDF: Boolean get() = contentType.lowercase().contains("pdf") || fileName.lowercase().endsWith(".pdf")
    val isImage: Boolean get() = contentType.lowercase().startsWith("image/")
    val displayTitle: String get() = title.ifEmpty { fileName.ifEmpty { "Dokument" } }
    val sizeText: String get() = Format.bytes(sizeBytes)
}

@Serializable
data class DocumentResponse(val document: TBDocument, val duplicate: Boolean = false)

@Serializable
data class DocumentListResponse(val documents: List<TBDocument> = emptyList())

/** `GET /v1/inbox`: everything that needs attention. */
@Serializable
data class InboxResponse(
    val documents: List<TBDocument> = emptyList(),
    val review: List<ReviewItem> = emptyList(),
) {
    @Serializable
    data class ReviewItem(val tripId: Int, val tripTitle: String = "", val event: TripEvent) {
        val id: Int get() = event.id
    }
}

// MARK: - Responses

/** `GET /v1/trips/:id` and all writing calls that return the trip. */
@Serializable
data class TripDetail(
    val trip: Trip,
    val travelers: List<Traveler> = emptyList(),
    val events: List<TripEvent> = emptyList(),
    /** Only with `POST …/events`: id of the new event. */
    @SerialName("eventId") val createdEventId: Int? = null,
) {
    fun event(id: Int): TripEvent? = events.firstOrNull { it.id == id }
}

@Serializable
data class DirectoryUser(val id: Int, val displayName: String = "")

@Serializable
data class UserDirectoryResponse(val users: List<DirectoryUser> = emptyList())

// MARK: - Requests

@Serializable
data class TravelerInput(val displayName: String, val email: String? = null, val userId: Int? = null)

@Serializable
data class CreateTripRequest(
    val title: String,
    val destination: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val summary: String? = null,
    val homeCurrency: String? = null,
    val timezone: String? = null,
    val travelers: List<TravelerInput> = emptyList(),
)

// MARK: - Ledger

@Serializable
data class User(
    val id: Int,
    val username: String = "",
    val displayName: String = "",
    val email: String? = null,
    val isAdmin: Boolean = false,
)

@Serializable
data class LoginResponse(val token: String, val user: User)

@Serializable
data class MeResponse(val user: User)

@Serializable
data class Ledger(
    val id: Int,
    val title: String = "",
    val baseCurrency: String = "CHF",
    val kind: String? = null,
    val tripId: Int? = null,
    val archivedAt: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
) {
    val isArchived: Boolean get() = archivedAt != null
    val isCashbook: Boolean get() = kind == "cashbook"
}

@Serializable
data class Member(
    val id: Int,
    val displayName: String = "",
    val email: String? = null,
    val userId: Int? = null,
    val coupleId: Int? = null,
    val hidden: Boolean = false,
)

@Serializable
data class MemberResponse(val member: Member)

@Serializable
data class Couple(val id: Int, val name: String = "", val memberIds: List<Int> = emptyList())

@Serializable
data class LedgerTotals(val expenseMinor: Long = 0, val incomeMinor: Long = 0, val netMinor: Long = 0, val count: Int = 0)

@Serializable
data class Balance(
    val memberId: Int,
    val displayName: String = "",
    val paidMinor: Long = 0,
    val owedMinor: Long = 0,
    val settlementsPaidMinor: Long = 0,
    val settlementsReceivedMinor: Long = 0,
    val netMinor: Long = 0,
)

@Serializable
data class Transfer(
    val fromMemberId: Int,
    val fromName: String = "",
    val toMemberId: Int,
    val toName: String = "",
    val amountMinor: Long = 0,
) {
    val id: String get() = "$fromMemberId>$toMemberId:$amountMinor"
}

@Serializable
data class LedgerOverview(
    val ledger: Ledger,
    val members: List<Member> = emptyList(),
    val couples: List<Couple> = emptyList(),
    val totals: LedgerTotals = LedgerTotals(),
    val balances: List<Balance> = emptyList(),
    val suggestedTransfers: List<Transfer> = emptyList(),
    val payerDebts: List<Transfer> = emptyList(),
) {
    val hasOpenBalances: Boolean get() = balances.any { it.netMinor != 0L }
    val showsPayerDebts: Boolean get() = hasOpenBalances && payerDebts.isNotEmpty()
}

@Serializable
enum class Direction { @SerialName("expense") EXPENSE, @SerialName("income") INCOME }

@Serializable
enum class SplitMode { @SerialName("equal") EQUAL, @SerialName("coupleEqual") COUPLE_EQUAL, @SerialName("exact") EXACT, @SerialName("shares") SHARES }

@Serializable
data class ExpenseSplit(val memberId: Int, val shareBaseMinor: Long = 0, val shareUnits: Double? = null)

@Serializable
data class Place(val name: String? = null, val lat: Double? = null, val lon: Double? = null)

@Serializable
data class Expense(
    val id: Int,
    val ledgerId: Int = 0,
    val paidByMemberId: Int = 0,
    val createdByMemberId: Int? = null,
    val direction: Direction = Direction.EXPENSE,
    val amountMinor: Long = 0,
    val currency: String = "CHF",
    val exchangeRate: Double = 1.0,
    val amountBaseMinor: Long = 0,
    val description: String? = null,
    val expenseDate: String? = null,
    val category: String? = null,
    val note: String? = null,
    val splitMode: SplitMode = SplitMode.EQUAL,
    /** 0 open, 1 automatically settled ("already settled"), 2 couple settlement. */
    val settledStatus: Int = 0,
    val documentId: Int? = null,
    val tripEventId: Int? = null,
    val place: Place? = null,
    val splits: List<ExpenseSplit> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    val dayKey: String get() = expenseDate ?: createdAt.take(10)
    val isForeignCurrency: Boolean get() = exchangeRate != 1.0
    val isSettled: Boolean get() = settledStatus != 0
}

@Serializable
data class ExpenseResponse(val expense: Expense)

@Serializable
data class ExpenseListResponse(val expenses: List<Expense> = emptyList())

@Serializable
data class Settlement(
    val id: Int,
    val ledgerId: Int = 0,
    val fromMemberId: Int,
    val toMemberId: Int,
    val amountMinor: Long = 0,
    val currency: String = "CHF",
    val exchangeRate: Double = 1.0,
    val amountBaseMinor: Long = 0,
    val note: String? = null,
    val settledAt: String = "",
    val relatedExpenseId: Int? = null,
    /** Created automatically from an expense; managed only together with it. */
    val auto: Boolean = false,
    val createdAt: String = "",
)

@Serializable
data class SettlementResponse(val settlement: Settlement)

@Serializable
data class SettlementListResponse(val settlements: List<Settlement> = emptyList())

@Serializable
data class FxRate(val from: String = "", val to: String = "", val rate: Double = 1.0, val date: String = "", val source: String = "")

@Serializable
data class AddMemberRequest(val displayName: String)

@Serializable
data class SettlementBody(
    val fromMemberId: Int,
    val toMemberId: Int,
    val amountMinor: Long,
    val currency: String? = null,
    val note: String? = null,
    val settledAt: String? = null,
)

// MARK: - Today

@Serializable
data class TodayTrip(
    val id: Int,
    val title: String = "",
    val destination: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val dayIndex: Int? = null,
    val dayCount: Int? = null,
    val coverUrl: String? = null,
    val timezone: String? = null,
) {
    val zone: ZoneId get() = TripClock.zone(timezone) ?: ZoneId.systemDefault()
}

@Serializable
data class TodayUpcoming(val id: Int, val title: String = "", val startDate: String? = null, val daysUntil: Int? = null)

@Serializable
data class TodayTask(val eventId: Int, val title: String = "", val dueDate: String? = null)

@Serializable
data class TodayDeadline(val eventId: Int, val title: String = "", val kind: String = "cancel", val date: String = "") {
    val id: String get() = "$eventId-$kind-$date"
    val kindTitle: String get() = if (kind == "payment") "Zahlung fällig" else "Stornierbar bis"
}

@Serializable
data class TodayLedger(val id: Int, val balanceMinor: Long = 0, val currency: String = "CHF", val myMemberId: Int? = null)

@Serializable
data class TodayNow(val local: String? = null, val tz: String? = null)

@Serializable
data class TodayResponse(
    val generatedAt: String? = null,
    val trip: TodayTrip? = null,
    val upcoming: TodayUpcoming? = null,
    val date: String? = null,
    val now: TodayNow? = null,
    val next: TripEvent? = null,
    val nextInSeconds: Double? = null,
    val events: List<TripEvent> = emptyList(),
    val tomorrow: List<TripEvent> = emptyList(),
    val tasks: List<TodayTask> = emptyList(),
    val deadlines: List<TodayDeadline> = emptyList(),
    val review: Int = 0,
    val ledger: TodayLedger? = null,
)

// MARK: - Account

@Serializable
data class LoginRequest(val username: String, val password: String, val deviceName: String?, val platform: String?)

@Serializable
data class UserDevice(
    val id: Int,
    val name: String? = null,
    val platform: String? = null,
    val createdAt: String = "",
    val lastUsedAt: String? = null,
    val push: Boolean = false,
    val current: Boolean = false,
) {
    val displayName: String get() = name?.trim()?.takeIf { it.isNotEmpty() } ?: platformTitle
    val platformTitle: String
        get() = when (platform) {
            "ios" -> "iPhone"
            "ipados" -> "iPad"
            "macos" -> "Mac"
            "android" -> "Android"
            "web" -> "Browser"
            else -> "Gerät"
        }

    fun activityLine(): String =
        if (lastUsedAt != null) "Zuletzt aktiv ${TBDate.displayDateTime(lastUsedAt)}"
        else "Angemeldet ${TBDate.displayDateTime(createdAt)}"
}

@Serializable
data class UserDevicesResponse(val devices: List<UserDevice> = emptyList())

@Serializable
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)

/** `GET /v1/version` (public). */
@Serializable
data class ServerVersion(val name: String? = null, val version: String = "", val build: String? = null, val builtAt: String? = null, val api: Int? = null)

@Serializable
data class Airport(
    val iata: String,
    val name: String = "",
    val city: String? = null,
    val country: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val tz: String? = null,
) {
    val title: String get() = listOfNotNull(city, name).joinToString(" · ")
}

@Serializable
data class AirportsResponse(val airports: List<Airport> = emptyList())

@Serializable
data class TimezoneResponse(val tz: String)

@Serializable
data class NotificationPrefsResponse(val prefs: Map<String, JsonElement> = emptyMap())

/** Kinds of notifications (contract). On Android the server cannot push (APNs only); the switches are still synced. */
enum class TripNotificationKind(val raw: String, val title: String, val detail: String, val prefKey: String) {
    TODAY("trip.today", "Morgenbriefing", "Jeden Reisetag um 07:30 Reisezeit: was heute ansteht.", "tripToday"),
    DEPART("trip.depart", "Abflug und Abfahrt", "24 Stunden, 3 Stunden und 1 Stunde vor Abflug oder Abfahrt, und wenn der Check-in öffnet.", "tripDepart"),
    STAY("trip.stay", "Check-in und Check-out", "Check-in am Anreisetag und Check-out eine Stunde vorher.", "tripStay"),
    PICKUP("trip.pickup", "Mietwagen", "Erinnerung an die Abholung des Mietwagens.", "tripPickup"),
    DEADLINE("trip.deadline", "Fristen", "Kostenlos stornierbar bis … und Zahlungsfristen.", "tripDeadline"),
    REVIEW("trip.review", "Vorschläge zu prüfen", "Neue Vorschläge aus Dokumenten, die du prüfen solltest.", "tripReview"),
    COMMENT("trip.comment", "Kommentare", "Neue Kommentare zu Ereignissen deiner Reisen.", "tripComment"),
    EXPENSE("ledger.expense", "Neue Ausgaben", "Neue Ausgaben in der Reisekasse.", "ledgerExpense"),
    SETTLEMENT("ledger.settlement", "Rückzahlungen", "Rückzahlungen an dich.", "ledgerSettlement"),
}

/** Lead times of the notifications (`leadTimes`). */
@Serializable
data class LeadTimes(
    val departHours: List<Int> = listOf(24, 3, 1),
    val checkoutMinutes: Int = 60,
    val deadlineDays: Int = 3,
    val todayBriefing: String = "07:30",
)

/** Quiet hours (`quietHours`): no sounds in this time (default on, 22:30–06:30). */
@Serializable
data class QuietHours(val enabled: Boolean = true, val from: String = "22:30", val to: String = "06:30")
