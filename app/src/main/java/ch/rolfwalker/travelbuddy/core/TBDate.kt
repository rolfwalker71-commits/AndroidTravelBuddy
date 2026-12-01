package ch.rolfwalker.travelbuddy.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Display date `dd.MM.yyyy`, time `HH:mm` (24 h); API and storage stay `YYYY-MM-DD`, `HH:mm` and UTC ISO 8601.
 * Instants are epoch milliseconds.
 */
object TBDate {
    private fun parse(iso: String): LocalDate? {
        if (iso.length < 10) return null
        return try { LocalDate.parse(iso.take(10)) } catch (_: DateTimeParseException) { null }
    }

    /** Valid calendar date `YYYY-MM-DD`. */
    fun isValid(iso: String): Boolean = iso.length == 10 && parse(iso) != null

    fun localDate(iso: String?): LocalDate? = iso?.let { parse(it) }

    /** `2026-10-10` → `10.10.2026`. Unknown format is returned unchanged. */
    fun display(iso: String): String {
        val d = parse(iso) ?: return iso
        return "%02d.%02d.%04d".format(d.dayOfMonth, d.monthValue, d.year)
    }

    val weekdayNames = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
    val weekdayShort = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

    fun weekdayName(iso: String): String? = parse(iso)?.let { weekdayNames[it.dayOfWeek.value - 1] }
    fun weekdayShortName(iso: String): String? = parse(iso)?.let { weekdayShort[it.dayOfWeek.value - 1] }

    /** `Sonntag, 25.10.2026` */
    fun longDay(iso: String): String = weekdayName(iso)?.let { "$it, ${display(iso)}" } ?: display(iso)

    /** `So 25.10.2026` */
    fun shortDay(iso: String): String = weekdayShortName(iso)?.let { "$it ${display(iso)}" } ?: display(iso)

    /** Days from `from` to `to` (negative when `to` is earlier). */
    fun days(from: String, to: String): Int? {
        val a = parse(from) ?: return null
        val b = parse(to) ?: return null
        return ChronoUnit.DAYS.between(a, b).toInt()
    }

    fun addDays(n: Int, iso: String): String? = parse(iso)?.plusDays(n.toLong())?.toString()

    fun isoString(date: LocalDate): String = date.toString()

    /** Calendar day of an instant in a zone. */
    fun isoDay(instantMs: Long, zone: ZoneId): String = Instant.ofEpochMilli(instantMs).atZone(zone).toLocalDate().toString()

    fun today(zone: ZoneId = ZoneId.systemDefault()): String = isoDay(AppClock.now(), zone)

    /** `20.12.2026 – 28.12.2026`, single date, "ab …", "bis …" or null. */
    fun range(start: String?, end: String?): String? = when {
        start != null && end != null && start == end -> display(start)
        start != null && end != null -> "${display(start)} – ${display(end)}"
        start != null -> "ab ${display(start)}"
        end != null -> "bis ${display(end)}"
        else -> null
    }

    // MARK: Time (HH:mm)

    fun isValidTime(text: String): Boolean {
        if (text.length != 5 || text[2] != ':') return false
        val h = text.substring(0, 2).toIntOrNull() ?: return false
        val m = text.substring(3, 5).toIntOrNull() ?: return false
        return h in 0..23 && m in 0..59
    }

    /** Minutes since midnight, null for an invalid time. */
    fun minutes(time: String): Int? {
        val t = time.take(5)
        if (!isValidTime(t)) return null
        return t.substring(0, 2).toInt() * 60 + t.substring(3, 5).toInt()
    }

    fun timeString(minutes: Int): String {
        val m = ((minutes % 1440) + 1440) % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    /** Duration as text: `2 Std. 35 Min.` */
    fun duration(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        if (h == 0) return "$m Min."
        return if (m == 0) "$h Std." else "$h Std. $m Min."
    }

    // MARK: Timestamps (UTC ISO 8601)

    fun parseTimestamp(text: String): Long? = try {
        OffsetDateTime.parse(text).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        try { Instant.parse(text).toEpochMilli() } catch (_: DateTimeParseException) { null }
    }

    /** `2026-10-10T13:05:00.000Z` → `10.10.2026 15:05` (device zone or given zone). */
    fun displayDateTime(isoTimestamp: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val ms = parseTimestamp(isoTimestamp) ?: return isoTimestamp
        return displayDateTime(ms, zone)
    }

    fun displayDateTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val z = Instant.ofEpochMilli(ms).atZone(zone)
        return "%02d.%02d.%04d %02d:%02d".format(z.dayOfMonth, z.monthValue, z.year, z.hour, z.minute)
    }

    /** `HH:mm` of an instant in a zone. */
    fun displayTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val z = Instant.ofEpochMilli(ms).atZone(zone)
        return "%02d:%02d".format(z.hour, z.minute)
    }

    fun nowIsoTimestamp(): String = Instant.ofEpochMilli(AppClock.now()).toString()
}

/**
 * Event times are "wall clock" at a place. Only with the zone (`startTz`/`endTz`, otherwise trip zone)
 * do they become instants that can be compared across zones.
 */
object TripClock {
    fun zone(id: String?): ZoneId? {
        if (id.isNullOrEmpty()) return null
        return try { ZoneId.of(id) } catch (_: Exception) { null }
    }

    /** Wall clock (`YYYY-MM-DD`, optional `HH:mm`) in `zone` → epoch ms. Without time: start of day (00:00). */
    fun instant(date: String?, time: String?, zone: ZoneId): Long? {
        if (date == null || !TBDate.isValid(date)) return null
        val d = LocalDate.parse(date)
        val m = time?.let { TBDate.minutes(it) } ?: 0
        return ZonedDateTime.of(LocalDateTime.of(d, LocalTime.of(m / 60, m % 60)), zone).toInstant().toEpochMilli()
    }

    /** Short zone name for "14:05 Ortszeit Miami". */
    fun placeName(zoneID: String): String = zoneID.split("/").last().replace("_", " ")

    /** Does the zone differ from the trip zone (other name **and** other UTC offset at the time)? */
    fun differs(zoneID: String?, tripZoneID: String?, atMs: Long = AppClock.now()): Boolean {
        if (zoneID.isNullOrEmpty() || zoneID == tripZoneID) return false
        val z = zone(zoneID) ?: return true
        val t = zone(tripZoneID) ?: return true
        val i = Instant.ofEpochMilli(atMs)
        return z.rules.getOffset(i) != t.rules.getOffset(i)
    }

    /** `14:05` or `14:05 Ortszeit Miami` when the zone differs from the trip zone. */
    fun timeLabel(time: String, zoneID: String?, tripZoneID: String?, atMs: Long = AppClock.now()): String {
        if (!differs(zoneID, tripZoneID, atMs) || zoneID == null) return time
        return "$time Ortszeit ${placeName(zoneID)}"
    }

    fun offsetDifferenceHours(a: ZoneId, b: ZoneId, atMs: Long): Double {
        val i = Instant.ofEpochMilli(atMs)
        return (b.rules.getOffset(i).totalSeconds - a.rules.getOffset(i).totalSeconds) / 3600.0
    }

    /** All IANA zones, sorted (for zone pickers). */
    val allZones: List<String> by lazy { ZoneId.getAvailableZoneIds().filter { it.contains("/") && !it.startsWith("Etc") && !it.startsWith("SystemV") }.sorted() }
}

/** App clock (shiftable only for demos). */
object AppClock {
    @Volatile var offsetMs: Long = 0
    fun now(): Long = System.currentTimeMillis() + offsetMs
}

/** Countdown texts (iOS `CountdownText`). */
object CountdownText {
    /** `1:42` from one hour on, else minutes, under a minute `1`; past: `jetzt`. */
    fun short(seconds: Double): String {
        if (seconds <= 0) return "jetzt"
        val minutes = ceil(seconds / 60).toInt()
        if (minutes >= 24 * 60) {
            val d = minutes / (24 * 60)
            return if (d == 1) "1 Tag" else "$d Tage"
        }
        if (minutes >= 60) return "%d:%02d".format(minutes / 60, minutes % 60)
        return "${maxOf(minutes, 1)}"
    }

    fun unit(seconds: Double): String {
        if (seconds <= 0) return ""
        val minutes = ceil(seconds / 60).toInt()
        if (minutes >= 24 * 60) return ""
        return if (minutes >= 60) "Std." else "Min."
    }

    fun spoken(seconds: Double): String {
        if (seconds <= 0) return "jetzt"
        val minutes = ceil(seconds / 60).toInt()
        if (minutes >= 24 * 60) { val d = minutes / 1440; return if (d == 1) "in 1 Tag" else "in $d Tagen" }
        if (minutes >= 60) {
            val h = minutes / 60; val m = minutes % 60
            return if (m == 0) "in $h Stunden" else "in $h Stunden und $m Minuten"
        }
        return "in $minutes Minuten"
    }
}

object Format {
    /** File size like `1.2 MB` (decimal, de-CH). */
    fun bytes(n: Long): String {
        if (n < 1000) return "$n Byte"
        val units = listOf("KB", "MB", "GB")
        var v = n.toDouble()
        var i = -1
        while (v >= 1000 && i < units.size - 1) { v /= 1000; i++ }
        return if (v < 10) "%.1f %s".format(java.util.Locale.ROOT, v, units[i]) else "%d %s".format(v.toInt(), units[i])
    }

    @Suppress("unused")
    fun abs(v: Long) = kotlin.math.abs(v)
}

@Suppress("unused")
private fun keepAbs(x: Int) = abs(x)
