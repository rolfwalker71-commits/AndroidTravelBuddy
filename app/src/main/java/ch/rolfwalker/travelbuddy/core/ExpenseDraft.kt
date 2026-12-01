package ch.rolfwalker.travelbuddy.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs

/**
 * Input state of the expense form (text fields as strings) with validation, split preview and API body.
 * Port of iOS `ExpenseDraft`; immutable, change with `copy`.
 */
data class ExpenseDraft(
    val baseCurrency: String,
    /** Visible members in display order (also the order for rounding). */
    val memberIDs: List<Int>,
    val isCashbook: Boolean,
    /** With [SplitKind.COUPLES]: base amount of the stored split; the amount cannot change then. */
    val lockedSplitBaseMinor: Long? = null,
    val amountText: String = "",
    val currency: String = baseCurrency,
    val rateText: String = "",
    val description: String = "",
    val dateISO: String,
    val paidByMemberID: Int?,
    val direction: Direction = Direction.EXPENSE,
    val splitKind: SplitKind = SplitKind.EQUAL,
    val includedMemberIDs: Set<Int> = memberIDs.toSet(),
    val unitsText: Map<Int, String> = emptyMap(),
    val exactText: Map<Int, String> = emptyMap(),
    val preSettled: Boolean = false,
) {
    enum class SplitKind { EQUAL, SHARES, EXACT, COUPLES }

    companion object {
        fun new(baseCurrency: String, memberIDs: List<Int>, isCashbook: Boolean, today: String, paidBy: Int?) =
            ExpenseDraft(baseCurrency.uppercase(), memberIDs, isCashbook, currency = baseCurrency.uppercase(), dateISO = today, paidByMemberID = paidBy)

        fun editing(e: Expense, baseCurrency: String, memberIDs: List<Int>, isCashbook: Boolean, today: String): ExpenseDraft {
            var d = new(baseCurrency, memberIDs, isCashbook, e.expenseDate ?: today, e.paidByMemberId)
            d = d.copy(currency = e.currency.uppercase(), amountText = Money.inputString(e.amountMinor, e.currency),
                description = e.description ?: "", direction = e.direction, preSettled = e.isSettled)
            if (d.isForeign) d = d.copy(rateText = Money.formatRate(e.exchangeRate))
            val rows = e.splits
            d = when (e.splitMode) {
                SplitMode.EQUAL -> d.copy(splitKind = SplitKind.EQUAL, includedMemberIDs = rows.map { it.memberId }.toSet())
                SplitMode.SHARES -> d.copy(splitKind = SplitKind.SHARES, includedMemberIDs = rows.map { it.memberId }.toSet(),
                    unitsText = rows.associate { it.memberId to unitsString(it.shareUnits ?: 1.0) })
                SplitMode.EXACT -> d.copy(splitKind = SplitKind.EXACT, includedMemberIDs = rows.map { it.memberId }.toSet(),
                    exactText = rows.associate { it.memberId to Money.inputString(it.shareBaseMinor, baseCurrency) })
                SplitMode.COUPLE_EQUAL -> d.copy(splitKind = SplitKind.COUPLES, includedMemberIDs = rows.filter { it.shareBaseMinor > 0 }.map { it.memberId }.toSet(),
                    lockedSplitBaseMinor = e.amountBaseMinor)
            }
            return d
        }

        private fun unitsString(u: Double) = if (u == Math.rint(u)) u.toLong().toString() else u.toString()
    }

    val isForeign: Boolean get() = currency != baseCurrency

    val amountMinor: Long? get() = Money.parseMinor(amountText, currency)?.takeIf { it > 0 }

    val exchangeRate: Double? get() = if (isForeign) Money.parseRate(rateText) else 1.0

    val baseMinor: Long?
        get() {
            val a = amountMinor ?: return null
            val r = exchangeRate ?: return null
            return if (isForeign) Money.convertMinor(a, currency, baseCurrency, r) else a
        }

    fun units(id: Int): Double? {
        val text = (unitsText[id] ?: "1").trim().replace(",", ".")
        if (text.isEmpty()) return 0.0
        val v = text.toDoubleOrNull() ?: return null
        return if (v.isFinite() && v >= 0) v else null
    }

    fun exactMinor(id: Int): Long? {
        val text = (exactText[id] ?: "").trim()
        if (text.isEmpty()) return 0
        return Money.parseMinor(text, baseCurrency)
    }

    private val activeMemberIDs: List<Int> get() = memberIDs.filter { it in includedMemberIDs }

    val sharePreview: Map<Int, Long>
        get() {
            val base = baseMinor ?: return emptyMap()
            return when (splitKind) {
                SplitKind.EQUAL -> SplitCalculator.equal(base, activeMemberIDs)
                SplitKind.SHARES -> SplitCalculator.shares(base, activeMemberIDs.mapNotNull { id -> units(id)?.takeIf { it > 0 }?.let { id to it } })
                SplitKind.EXACT -> memberIDs.associateWith { exactMinor(it) ?: 0 }
                SplitKind.COUPLES -> emptyMap()
            }
        }

    val exactRemainder: Long?
        get() {
            if (splitKind != SplitKind.EXACT) return null
            val base = baseMinor ?: return null
            var sum = 0L
            for (id in memberIDs) sum += exactMinor(id) ?: return null
            return base - sum
        }

    val issues: List<String>
        get() {
            val out = mutableListOf<String>()
            if (amountText.isBlank()) out.add("Betrag eingeben.")
            else if (amountMinor == null) out.add("Betrag ist ungültig (z. B. 12.50).")
            if (isForeign && exchangeRate == null) out.add("Wechselkurs eingeben (grösser als 0).")
            if (isCashbook) return out
            if (paidByMemberID == null) out.add("Zahler wählen.")
            when (splitKind) {
                SplitKind.EQUAL -> if (includedMemberIDs.isEmpty()) out.add("Mindestens eine Person für die Aufteilung wählen.")
                SplitKind.SHARES -> {
                    if (activeMemberIDs.none { (units(it) ?: 0.0) > 0 }) out.add("Mindestens eine Person mit Anteilen grösser als 0.")
                    if (activeMemberIDs.any { units(it) == null }) out.add("Anteile müssen Zahlen sein.")
                }
                SplitKind.EXACT -> {
                    if (memberIDs.any { exactMinor(it) == null }) out.add("Ein Anteil ist ungültig.")
                    else {
                        val rest = exactRemainder
                        if (rest != null && rest != 0L && baseMinor != null) {
                            val text = Money.formatted(abs(rest), baseCurrency)
                            out.add(if (rest > 0) "Es fehlen noch $text." else "Die Anteile liegen $text über dem Betrag.")
                        }
                    }
                }
                SplitKind.COUPLES -> {
                    val locked = lockedSplitBaseMinor; val base = baseMinor
                    if (locked != null && base != null && base != locked)
                        out.add("Bei Aufteilung nach Paaren kann der Betrag nicht geändert werden. Wähle eine andere Aufteilung.")
                }
            }
            return out
        }

    val isValid: Boolean get() = issues.isEmpty() && amountMinor != null

    /** API body for `POST`/`PATCH`; null while the input is invalid. */
    fun makeBody(isNew: Boolean, tripEventId: Int? = null): JsonObject? {
        if (!isValid) return null
        val amount = amountMinor ?: return null
        val out = linkedMapOf<String, JsonElement>(
            "amountMinor" to JsonPrimitive(amount),
            "currency" to JsonPrimitive(currency),
            "description" to JsonPrimitive(description.trim()),
            "expenseDate" to JsonPrimitive(dateISO),
        )
        if (isForeign) exchangeRate?.let { out["exchangeRate"] = JsonPrimitive(it) }
        if (tripEventId != null) out["tripEventId"] = JsonPrimitive(tripEventId)
        if (isCashbook) { out["direction"] = JsonPrimitive(if (direction == Direction.INCOME) "income" else "expense"); return JsonObject(out) }
        paidByMemberID?.let { out["paidByMemberId"] = JsonPrimitive(it) }
        when (splitKind) {
            SplitKind.EQUAL -> out["split"] = JsonObject(mapOf("mode" to JsonPrimitive("equal"), "memberIds" to JsonArray(activeMemberIDs.map { JsonPrimitive(it) })))
            SplitKind.SHARES -> out["split"] = JsonObject(mapOf("mode" to JsonPrimitive("shares"), "shares" to JsonArray(activeMemberIDs.mapNotNull { id ->
                units(id)?.takeIf { it > 0 }?.let { JsonObject(mapOf("memberId" to JsonPrimitive(id), "units" to JsonPrimitive(it))) }
            })))
            SplitKind.EXACT -> out["split"] = JsonObject(mapOf("mode" to JsonPrimitive("exact"), "amounts" to JsonArray(memberIDs.mapNotNull { id ->
                exactMinor(id)?.takeIf { it != 0L }?.let { JsonObject(mapOf("memberId" to JsonPrimitive(id), "amountBaseMinor" to JsonPrimitive(it))) }
            })))
            SplitKind.COUPLES -> {}
        }
        if (isNew && preSettled) out["preSettled"] = JsonPrimitive(true)
        return JsonObject(out)
    }

    /** When switching to "Exakt", take the current distribution as the start value. */
    fun switchSplit(kind: SplitKind): ExpenseDraft {
        if (kind == SplitKind.EXACT && splitKind != SplitKind.EXACT) {
            val preview = sharePreview
            return copy(splitKind = kind, exactText = preview.filterValues { it != 0L }.mapValues { Money.inputString(it.value, baseCurrency) })
        }
        return copy(splitKind = kind)
    }
}
