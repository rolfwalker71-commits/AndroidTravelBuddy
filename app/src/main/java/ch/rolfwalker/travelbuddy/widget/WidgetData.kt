package ch.rolfwalker.travelbuddy.widget

import android.content.Context
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.SummarySync
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.ZoneId

/**
 * Widget data from the cached `/v1/summary` (port of iOS `SharedSummary` / `WidgetData`). Lenient parsing:
 * a missing field never breaks a widget.
 */
data class WSummary(
    val generatedAt: Long?,
    val fetchedAt: Long,
    val trip: WTrip?,
    val isActive: Boolean,
    val events: List<WEvent>,
    val dayIndex: Int?,
    val dayCount: Int?,
    val today: String?,
    val ledger: WLedger?,
) {
    val zone: ZoneId get() = TripClock.zone(trip?.timezone) ?: ZoneId.systemDefault()

    /** Next event from now on (middle entries are not "next"). */
    fun next(nowMs: Long = AppClock.now()): WEvent? = events.filter { !it.isMiddle }.firstOrNull { (it.instant(zone) ?: Long.MIN_VALUE) >= nowMs }
        ?: events.firstOrNull { !it.isMiddle && it.instant(zone) == null }

    fun on(day: String): List<WEvent> = events.filter { it.appears(day) }

    companion object {
        fun load(context: Context): WSummary? {
            val (json, fetchedAt) = SummarySync.load(context) ?: return null
            return parse(json, fetchedAt)
        }

        fun parse(json: String, fetchedAt: Long = 0): WSummary? = runCatching {
            val o = TBJson.parseToJsonElement(json) as JsonObject
            val active = o["activeTrip"].obj
            val tripObj = active ?: o["nextTrip"].obj
            val trip = tripObj?.let {
                WTrip(it["id"].int ?: 0, it["title"].str ?: "", it["destination"].str, it["startDate"].str, it["endDate"].str, it["timezone"].str, it["ledgerId"].int)
            }
            val today = o["today"].obj
            val ledger = o["ledger"].obj?.let { l ->
                WLedger(l["id"].int ?: 0, l["currency"].str ?: "CHF", l["balanceMinor"].str?.toLongOrNull(),
                    (l["balances"] as? JsonArray)?.mapNotNull { b -> b.obj?.let { (it["displayName"].str ?: "") to (it["netMinor"].str?.toLongOrNull() ?: 0L) } } ?: emptyList())
            }
            WSummary(
                generatedAt = o["generatedAt"].str?.let { TBDate.parseTimestamp(it) }, fetchedAt = fetchedAt, trip = trip, isActive = active != null,
                events = (o["nextEvents"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(WEvent::parse) } ?: emptyList(),
                dayIndex = today?.get("dayIndex").int, dayCount = today?.get("dayCount").int, today = today?.get("date").str, ledger = ledger,
            )
        }.getOrNull()
    }
}

data class WTrip(val id: Int, val title: String, val destination: String?, val startDate: String?, val endDate: String?, val timezone: String?, val ledgerId: Int?) {
    fun daysUntil(today: String): Int? = startDate?.let { TBDate.days(today, it) }
}

data class WLedger(val id: Int, val currency: String, val balanceMinor: Long?, val balances: List<Pair<String, Long>>)

data class WEvent(
    val id: Int, val tripId: Int?, val type: String, val title: String, val startDate: String?, val startTime: String?, val startTz: String?,
    val endDate: String?, val endTime: String?, val endTz: String?, val location: String?, val bookingReference: String?,
    val icon: String?, val color: String?, val status: String?, val summary: List<Pair<String, String>>,
    val dayRole: String?, val displayTime: String?, val displayLabel: String?,
) {
    val isMiddle: Boolean get() = dayRole == "middle"
    val isProposal: Boolean get() = status == "proposed" || status == "needs_review"
    val timeText: String? get() = if (dayRole != null) displayTime else startTime
    val shownDate: String? get() = if (dayRole == "end") endDate ?: startDate else startDate

    fun appears(day: String): Boolean {
        if (isMiddle) { val s = startDate ?: return false; return s <= day && day <= (endDate ?: s) }
        return shownDate == day
    }

    fun instant(fallback: ZoneId): Long? = when (dayRole) {
        "middle" -> null
        "end" -> TripClock.instant(endDate ?: startDate, displayTime ?: endTime, TripClock.zone(endTz) ?: TripClock.zone(startTz) ?: fallback)
        null -> TripClock.instant(startDate, startTime, TripClock.zone(startTz) ?: fallback)
        else -> TripClock.instant(startDate, displayTime ?: startTime, TripClock.zone(startTz) ?: fallback)
    }

    val link: String get() = if (tripId != null) "travelbuddy://event/$tripId/$id" else "travelbuddy://today"

    companion object {
        fun parse(o: JsonObject): WEvent? {
            val id = o["id"].int ?: return null
            return WEvent(
                id, o["tripId"].int, o["type"].str ?: "", o["title"].str ?: "", o["startDate"].str, o["startTime"].str, o["startTz"].str,
                o["endDate"].str, o["endTime"].str, o["endTz"].str, o["location"].str, o["bookingReference"].str, o["icon"].str, o["color"].str,
                o["status"].str,
                (o["summary"] as? JsonArray)?.mapNotNull { s -> s.obj?.let { (it["label"].str ?: "") to (it["value"].str ?: "") } } ?: emptyList(),
                o["dayRole"].str, o["displayTime"].str, o["displayLabel"].str,
            )
        }
    }
}
