package ch.rolfwalker.travelbuddy.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Input state of the event form, built from the catalog. Pure logic (immutable; every change returns a copy):
 * sections, visibility ("Wichtiges" / "Alle Felder"), validation and the API body. Port of iOS `EventDraft`.
 */
data class EventDraft(
    /** Catalog `id` of the type (e.g. `Flug`). */
    val typeID: String,
    /** All values flat; numbers/amounts as int, yes/no as bool, `participantIds` and `passengers` as lists. */
    val values: Map<String, JsonElement> = emptyMap(),
    /** Trip zone: default for start and end. */
    val tripZoneID: String,
    val original: TripEvent? = null,
    /** "In Reisekasse übernehmen": after saving an expense is created. */
    val addToLedger: Boolean = false,
) {
    companion object {
        const val MONEY_CURRENCY_KEY = "currency"

        fun create(type: EventTypeDef, tripZoneID: String, startDate: String? = null, defaultCurrency: String = "CHF"): EventDraft {
            val v = mutableMapOf<String, JsonElement>()
            if (startDate != null) v["startDate"] = JsonPrimitive(startDate)
            v["startTz"] = JsonPrimitive(tripZoneID)
            v[MONEY_CURRENCY_KEY] = JsonPrimitive(defaultCurrency)
            return EventDraft(type.id, v, tripZoneID)
        }

        fun editing(event: TripEvent, tripZoneID: String, defaultCurrency: String = "CHF"): EventDraft {
            val v = mutableMapOf<String, JsonElement>()
            for (key in columnKeys) columnValue(key, event)?.let { v[key] = it }
            v.putAll(event.details)
            if (v["startTz"].isBlankValue) v["startTz"] = JsonPrimitive(tripZoneID)
            if (v["endTz"].isBlankValue) v["endTz"] = v["startTz"]!!
            if (v[MONEY_CURRENCY_KEY].isBlankValue) v[MONEY_CURRENCY_KEY] = JsonPrimitive(defaultCurrency)
            return EventDraft(event.type, v, tripZoneID, event)
        }

        /** Common fields that are columns of the event (everything else lives in `details`). */
        val columnKeys = listOf(
            "title", "startDate", "startTime", "startTz", "endDate", "endTime", "endTz", "location", "address",
            "provider", "bookingReference", "website", "phone", "participantIds", "priceMinor", "currency",
            "paymentStatus", "paidByParticipantId", "cancelUntil", "notes", "lat", "lon",
        )

        fun columnValue(key: String, e: TripEvent): JsonElement? {
            fun s(v: String?) = v?.let { JsonPrimitive(it) }
            return when (key) {
                "title" -> JsonPrimitive(e.title)
                "startDate" -> s(e.startDate)
                "startTime" -> s(e.startTime)
                "startTz" -> s(e.startTz)
                "endDate" -> s(e.endDate)
                "endTime" -> s(e.endTime)
                "endTz" -> s(e.endTz)
                "location" -> s(e.location)
                "address" -> s(e.address)
                "provider" -> s(e.provider)
                "bookingReference" -> s(e.bookingReference)
                "website" -> s(e.website)
                "phone" -> s(e.phone)
                "participantIds" -> if (e.participantIds.isEmpty()) null else JsonArray(e.participantIds.map { JsonPrimitive(it) })
                "priceMinor" -> e.priceMinor?.let { JsonPrimitive(it) }
                "currency" -> s(e.currency)
                "paymentStatus" -> s(e.paymentStatus?.raw)
                "paidByParticipantId" -> e.paidByParticipantId?.let { JsonPrimitive(it) }
                "cancelUntil" -> s(e.cancelUntil)
                "notes" -> s(e.notes)
                "lat" -> e.lat?.let { JsonPrimitive(it) }
                "lon" -> e.lon?.let { JsonPrimitive(it) }
                else -> null
            }
        }

        private val timeKeys = listOf("startDate", "startTime", "startTz", "endDate", "endTime", "endTz")
        private val placeKeys = listOf("location", "address")
        private val bookingKeys = listOf("provider", "bookingReference", "website", "phone")
        private val priceKeys = listOf("priceMinor", "paymentStatus", "paidByParticipantId", "cancelUntil")
    }

    val isNew: Boolean get() = original == null

    fun changeType(type: EventTypeDef, catalog: EventCatalog): EventDraft {
        val oldKeys = catalog.type(typeID)?.let { t -> catalog.fields(t).map { it.key }.toSet() } ?: emptySet()
        val v = values.filterKeys { k -> k !in oldKeys || k in catalog.commonKeys }
        return copy(typeID = type.id, values = v)
    }

    // MARK: Access

    fun string(key: String): String = values[key].str ?: ""
    fun int(key: String): Int? = values[key].int
    fun long(key: String): Long? = values[key].str?.toLongOrNull()
    fun bool(key: String): Boolean = values[key].bool ?: false
    fun hasValue(key: String): Boolean = values[key]?.let { !it.isBlankValue } ?: false

    fun withValue(key: String, value: JsonElement?): EventDraft =
        copy(values = if (value == null) values - key else values + (key to value))

    fun set(key: String, text: String, field: CatalogField? = null): EventDraft {
        var t = text
        if (field?.transform == "upper") t = t.uppercase()
        val max = field?.maxLength
        if (max != null && t.length > max) t = t.take(max)
        val new: JsonElement? = if (t.isEmpty()) null else JsonPrimitive(t)
        var v = values
        // When the place is changed by hand, the old coordinates no longer fit: they are resolved again.
        if ((key == "address" || key == "location") && values[key] != new) v = v - "lat" - "lon"
        v = if (new == null) v - key else v + (key to new)
        return copy(values = v)
    }

    /** Map search hit: set coordinates (and address). */
    fun applyPlace(name: String, address: String, lat: Double, lon: Double): EventDraft {
        val v = values.toMutableMap()
        v["location"] = JsonPrimitive(name)
        if (address.isNotEmpty()) v["address"] = JsonPrimitive(address)
        v["lat"] = JsonPrimitive(lat)
        v["lon"] = JsonPrimitive(lon)
        return copy(values = v)
    }

    /** Participants who are in; empty = all. */
    val participantIDs: List<Int> get() = values["participantIds"].arr?.mapNotNull { it.int } ?: emptyList()

    fun setParticipants(ids: List<Int>): EventDraft =
        withValue("participantIds", if (ids.isEmpty()) null else JsonArray(ids.sorted().map { JsonPrimitive(it) }))

    // MARK: Passengers

    val passengers: List<Map<String, JsonElement>> get() = values["passengers"].arr?.mapNotNull { it.obj } ?: emptyList()

    fun passengerValue(participantID: Int, key: String): String =
        passengers.firstOrNull { it["participantId"].int == participantID }?.get(key).str ?: ""

    fun setPassenger(participantID: Int, key: String, text: String): EventDraft {
        val list = passengers.map { it.toMutableMap() }.toMutableList()
        val t = text.trim()
        val i = list.indexOfFirst { it["participantId"].int == participantID }
        if (i >= 0) {
            if (t.isEmpty()) list[i].remove(key) else list[i][key] = JsonPrimitive(t)
            if (list[i].keys.none { it != "participantId" }) list.removeAt(i)
        } else if (t.isNotEmpty()) {
            list.add(mutableMapOf("participantId" to JsonPrimitive(participantID), key to JsonPrimitive(t)))
        }
        list.sortBy { it["participantId"].int ?: 0 }
        return withValue("passengers", if (list.isEmpty()) null else JsonArray(list.map { JsonObject(it) }))
    }

    // MARK: Zones

    /** Airport chosen: zone of departure → `startTz`, arrival → `endTz`. */
    fun applyAirport(key: String, airport: Airport): EventDraft {
        var d = withValue(key, JsonPrimitive(airport.iata))
        val tz = airport.tz?.takeIf { it.isNotEmpty() } ?: return d
        if (key == "departureAirport") d = d.withValue("startTz", JsonPrimitive(tz))
        if (key == "arrivalAirport") d = d.withValue("endTz", JsonPrimitive(tz))
        return d
    }

    /** Wall clock duration start → end in minutes, across zones. */
    val computedDurationMinutes: Int?
        get() {
            val sd = values["startDate"].str ?: return null
            val st = values["startTime"].str ?: return null
            val ed = values["endDate"].str ?: sd
            val et = values["endTime"].str ?: return null
            val sz = TripClock.zone(values["startTz"].str) ?: TripClock.zone(tripZoneID) ?: return null
            val s = TripClock.instant(sd, st, sz) ?: return null
            val ez = TripClock.zone(values["endTz"].str) ?: sz
            val e = TripClock.instant(ed, et, ez) ?: return null
            val minutes = ((e - s) / 60000).toInt()
            return if (minutes >= 0) minutes else null
        }

    // MARK: Sections

    data class Section(val id: String, val title: String, val fields: List<CatalogField>)

    /** Sections for the UI. `showAll == false` shows only important, required and filled fields. */
    fun sections(catalog: EventCatalog, showAll: Boolean): List<Section> {
        val type = catalog.typeOrFallback(typeID)
        fun include(f: CatalogField) = showAll || f.important || f.required || hasValue(f.key)
        fun common(keys: List<String>): List<CatalogField> = keys.mapNotNull { key ->
            val base = catalog.commonFields.firstOrNull { it.key == key } ?: return@mapNotNull null
            val f = relabel(base, type)
            if (type.endLabel.isEmpty() && key in listOf("endDate", "endTime", "endTz")) return@mapNotNull null
            if (include(f)) f else null
        }
        val out = mutableListOf<Section>()
        common(listOf("title")).takeIf { it.isNotEmpty() }?.let { out.add(Section("title", "Titel", it)) }
        common(timeKeys).takeIf { it.isNotEmpty() }?.let { out.add(Section("time", "Zeit", it)) }
        for (s in type.sections) {
            val fs = s.fields.filter(::include)
            if (fs.isNotEmpty()) out.add(Section(s.id, s.title, fs))
        }
        common(placeKeys).takeIf { it.isNotEmpty() }?.let { out.add(Section("place", "Ort", it)) }
        common(bookingKeys).takeIf { it.isNotEmpty() }?.let { out.add(Section("booking", "Buchung", it)) }
        common(listOf("participantIds")).takeIf { it.isNotEmpty() }?.let { out.add(Section("people", "Wer ist dabei", it)) }
        common(priceKeys).takeIf { it.isNotEmpty() }?.let { out.add(Section("price", "Preis und Zahlung", it)) }
        common(listOf("notes")).takeIf { it.isNotEmpty() }?.let { out.add(Section("notes", "Notizen", it)) }
        val placed = out.flatMap { s -> s.fields.map { it.key } }.toSet()
        val known = listOf("title", "notes", "participantIds") + timeKeys + placeKeys + bookingKeys + priceKeys
        val rest = catalog.commonFields.filter { it.key !in placed && include(it) && it.key !in known }
        if (rest.isNotEmpty()) out.add(Section("more", "Weiteres", rest))
        return out
    }

    /** "Beginn" becomes "Abflug", "Check-in", "Abholung" … per type. */
    private fun relabel(f: CatalogField, type: EventTypeDef): CatalogField {
        val label = when (f.key) {
            "startDate" -> type.startLabel
            "startTime" -> "Uhrzeit ${type.startLabel}"
            "endDate" -> type.endLabel
            "endTime" -> "Uhrzeit ${type.endLabel}"
            "startTz" -> "Zeitzone ${type.startLabel}"
            "endTz" -> "Zeitzone ${type.endLabel}"
            else -> return f
        }
        return f.copy(label = label)
    }

    // MARK: Validation

    /** Blocking errors (the server would refuse or the input is unusable). */
    fun issues(catalog: EventCatalog): List<String> {
        val out = mutableListOf<String>()
        if (string("title").isBlank()) out.add("Bitte einen Titel eingeben.")
        if (hasValue("endDate") && !hasValue("startDate")) out.add("Ein Enddatum braucht ein Startdatum.")
        val s = values["startDate"].str
        val e = values["endDate"].str
        if (s != null && e != null) {
            val sz = TripClock.zone(string("startTz")) ?: TripClock.zone(tripZoneID)
            val si = sz?.let { TripClock.instant(s, values["startTime"].str, it) }
            val ei = sz?.let { TripClock.instant(e, values["endTime"].str, TripClock.zone(string("endTz")) ?: it) }
            if (si != null && ei != null) { if (ei < si) out.add("Das Ende liegt vor dem Beginn.") }
            else if (e < s) out.add("Das Ende liegt vor dem Beginn.")
        }
        val type = catalog.typeOrFallback(typeID)
        for (f in catalog.fields(type) + catalog.commonFields) {
            val v = values[f.key] ?: continue
            if (v.isBlankValue) continue
            when (f.kind) {
                FieldKind.NUMBER -> if (v.int == null) out.add("«${f.label}» muss eine ganze Zahl sein.")
                FieldKind.DATE -> v.str?.let { if (!TBDate.isValid(it)) out.add("«${f.label}» ist kein gültiges Datum.") }
                FieldKind.TIME -> v.str?.let { if (!TBDate.isValidTime(it)) out.add("«${f.label}» ist keine gültige Uhrzeit (hh:mm).") }
                else -> {}
            }
        }
        return out
    }

    fun isValid(catalog: EventCatalog) = issues(catalog).isEmpty()

    /** Non-blocking hint: end on the same day before the start (night ride without end date?). */
    val timeWarning: String?
        get() {
            val st = values["startTime"].str ?: return null
            val et = values["endTime"].str ?: return null
            if (et >= st) return null
            val sameDay = !hasValue("endDate") || values["endDate"] == values["startDate"]
            val sameZone = string("startTz") == string("endTz") || !hasValue("endTz")
            return if (sameDay && sameZone) "Die Endzeit liegt vor der Startzeit. Bei Nachtfahrten das Enddatum setzen." else null
        }

    /** Pattern hit (e.g. flight number) – only as a hint. */
    fun patternWarning(field: CatalogField): String? {
        val p = field.pattern ?: return null
        val v = values[field.key].str?.takeIf { it.isNotEmpty() } ?: return null
        if (runCatching { Regex(p).containsMatchIn(v) }.getOrDefault(true)) return null
        return "Format prüfen" + (field.placeholder?.let { " (z. B. $it)" } ?: "")
    }

    // MARK: Body

    private fun detailKeys(catalog: EventCatalog): List<String> {
        val type = catalog.typeOrFallback(typeID)
        return catalog.fields(type).map { it.key }.filter { it !in catalog.commonKeys }
    }

    private fun normalized(key: String): JsonElement? {
        val v = values[key] ?: return null
        if (v.isBlankValue) return null
        if (v is JsonPrimitive && v.isString) return JsonPrimitive(v.content.trim())
        return v
    }

    /** Body for `POST` (all filled fields) or `PATCH` (only changes; cleared fields as `null`). */
    fun makeBody(catalog: EventCatalog): JsonObject {
        val out = linkedMapOf<String, JsonElement>()
        val orig = original
        fun originalValue(key: String): JsonElement? {
            orig ?: return null
            if (key == "startTz") return JsonPrimitive(orig.startTz ?: tripZoneID)
            if (key == "endTz") return JsonPrimitive(orig.endTz ?: orig.startTz ?: tripZoneID)
            if (key == MONEY_CURRENCY_KEY && orig.priceMinor == null) return normalized(key)
            val v = columnValue(key, orig)
            return if (v != null && !v.isBlankValue) v else null
        }
        out["type"] = JsonPrimitive(typeID)
        for (key in columnKeys) {
            val now = normalized(key)
            if (orig == null) {
                if ((key == "startTz" || key == "endTz") && now.str == tripZoneID) continue
                if (key == MONEY_CURRENCY_KEY && normalized("priceMinor") == null) continue
                if (now != null) out[key] = now
            } else {
                val before = originalValue(key)
                if (!sameValue(now, before)) out[key] = now ?: JsonNull
            }
        }
        if (orig == null) normalized("title")?.let { out["title"] = it }

        val details = linkedMapOf<String, JsonElement>()
        for (key in detailKeys(catalog)) normalized(key)?.let { details[key] = it }
        if (orig != null) {
            val known = detailKeys(catalog).toSet()
            for ((k, v) in orig.details) if (k !in known && k !in catalog.commonKeys) details[k] = v
        }
        if (orig == null) {
            if (details.isNotEmpty()) out["details"] = JsonObject(details)
        } else {
            val before = orig.details.filterValues { !it.isBlankValue }
            if (!sameMap(details, before)) out["details"] = JsonObject(details)
        }
        return JsonObject(out)
    }

    /** Value comparison that treats `1` and `1.0` or `"1"` as equal (numbers from different sources). */
    private fun sameValue(a: JsonElement?, b: JsonElement?): Boolean {
        if (a == null || b == null) return a == null && b == null
        if (a is JsonPrimitive && b is JsonPrimitive) return a.str == b.str
        if (a is JsonArray && b is JsonArray) return a.size == b.size && a.indices.all { sameValue(a[it], b[it]) }
        if (a is JsonObject && b is JsonObject) return sameMap(a, b)
        return a == b
    }

    private fun sameMap(a: Map<String, JsonElement>, b: Map<String, JsonElement>): Boolean =
        a.keys == b.keys && a.keys.all { sameValue(a[it], b[it]) }
}
