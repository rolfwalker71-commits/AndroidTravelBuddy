package ch.rolfwalker.travelbuddy.core

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.pow

/** Currency metadata. Mirrors `server/src/lib/money.ts`. */
object Currency {
    /** Currencies without decimals (as on the server). */
    val zeroDecimal = setOf("JPY", "KRW", "ISK", "VND", "CLP", "UGX", "XAF", "XOF")

    /** Choice for currency menus (order = display). */
    val common = listOf(
        "CHF", "EUR", "USD", "GBP", "JPY", "CAD", "AUD", "NZD", "SEK", "NOK", "DKK",
        "PLN", "CZK", "HUF", "TRY", "THB", "SGD", "HKD", "CNY", "ZAR", "MXN", "BRL", "AED", "ISK",
    )

    fun exponent(code: String): Int = if (code.trim().uppercase() in zeroDecimal) 0 else 2

    fun choices(extra: List<String>): List<String> = common + extra.filter { it !in common }.distinct()
}

/** Money is always Long in minor units (Rappen, Cent, Yen …). No floating point for amounts. */
object Money {
    const val MAX_MINOR = 9_007_199_254_740_991L
    const val GROUPING = "’"   // ’ (de-CH)
    const val DECIMAL = "."
    const val MINUS = "−"      // −

    /**
     * Reads an amount input exactly in minor units. Accepts `1234.5`, `1’234.50`, `1 234,50`, `.5`.
     * Exactly one decimal separator; more decimals than the currency knows only when they are `0`.
     */
    fun parseMinor(input: String, currency: String, allowNegative: Boolean = false): Long? {
        val ignorable = setOf('’', '\'', 'ʼ', '‘', ' ', ' ', ' ', ' ')
        var text = input.trim().filter { it !in ignorable }
        var negative = false
        if (text.startsWith("-") || text.startsWith("−")) { negative = true; text = text.drop(1) }
        if (negative && !allowNegative) return null
        if (text.isEmpty()) return null
        if (text.count { it == '.' || it == ',' } > 1) return null
        val parts = text.split('.', ',')
        if (parts.size > 2) return null
        val intPart = parts[0]
        var frac = if (parts.size == 2) parts[1] else ""
        if (intPart.isEmpty() && frac.isEmpty()) return null
        if (!intPart.all { it in '0'..'9' } || !frac.all { it in '0'..'9' }) return null
        val exp = Currency.exponent(currency)
        if (frac.length > exp) {
            if (!frac.drop(exp).all { it == '0' }) return null
            frac = frac.take(exp)
        }
        while (frac.length < exp) frac += "0"
        val digits = (intPart.ifEmpty { "0" }) + frac
        val value = digits.toLongOrNull() ?: return null
        if (value > MAX_MINOR) return null
        return if (negative) -value else value
    }

    /** `1’234.50` (without currency code). Negative with typographic minus. */
    fun formatMinor(minor: Long, currency: String): String {
        val exp = Currency.exponent(currency)
        val magnitude = abs(minor)
        val divisor = 10.0.pow(exp).toLong()
        val whole = magnitude / divisor
        val fraction = magnitude % divisor
        var text = group(whole.toString())
        if (exp > 0) text += DECIMAL + fraction.toString().padStart(exp, '0')
        return if (minor < 0) MINUS + text else text
    }

    /** `CHF 1’234.50`; with [signed] also a `+` for positive amounts. */
    fun formatted(minor: Long, currency: String, signed: Boolean = false): String {
        val body = "${currency.uppercase()} ${formatMinor(abs(minor), currency)}"
        if (minor < 0) return MINUS + body
        return if (signed && minor > 0) "+$body" else body
    }

    /** Value for input fields: `1234.50`, without grouping. */
    fun inputString(minor: Long, currency: String): String = formatMinor(minor, currency).replace(GROUPING, "").replace(MINUS, "-")

    /** Integer with de-CH grouping: `1039` → `1’039`. */
    fun groupedCount(value: Long): String {
        val text = group(abs(value).toString())
        return if (value < 0) MINUS + text else text
    }

    private fun group(digits: String): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder()
        digits.reversed().forEachIndexed { i, c ->
            if (i > 0 && i % 3 == 0) sb.append(GROUPING)
            sb.append(c)
        }
        return sb.reverse().toString()
    }

    /** Like `convertMinor` on the server: `rate` = units `to` per 1 unit `from`, rounded half away from zero. */
    fun convertMinor(amountMinor: Long, from: String, to: String, rate: Double): Long {
        val f = from.uppercase(); val t = to.uppercase()
        if (f == t) return amountMinor
        val factor = rate * 10.0.pow(Currency.exponent(t) - Currency.exponent(f))
        return BigDecimal(amountMinor * factor).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    /** Exchange rate for display/input: at most 6 decimals, at least 2. */
    fun formatRate(rate: Double): String {
        var text = "%.6f".format(java.util.Locale.ROOT, rate)
        while (text.endsWith("0") && text.length - text.indexOf('.') > 3) text = text.dropLast(1)
        return text
    }

    /** Rate from text (`0.9412` or `0,9412`). null when not positive/finite. */
    fun parseRate(input: String): Double? {
        val v = input.trim().replace(",", ".").toDoubleOrNull() ?: return null
        return if (v.isFinite() && v > 0) v else null
    }
}

/** Client preview of the split. Mirrors `server/src/ledgers/splits.ts` (largest remainder; sum == total). */
object SplitCalculator {
    fun byWeights(total: Long, items: List<Pair<Int, Double>>): Map<Int, Long> {
        if (items.isEmpty()) return emptyMap()
        val totalWeight = items.sumOf { it.second }
        if (totalWeight <= 0) return emptyMap()
        val sign = if (total < 0) -1 else 1
        val absolute = abs(total)
        data class Part(val id: Int, val index: Int, var floor: Long, val frac: Double)
        val parts = items.mapIndexed { index, (id, w) ->
            val exact = absolute.toDouble() * w / totalWeight
            val floor = kotlin.math.floor(exact + 1e-9).toLong()
            Part(id, index, floor, exact - floor)
        }
        var remainder = absolute - parts.sumOf { it.floor }
        val order = parts.indices.sortedWith(compareByDescending<Int> { parts[it].frac }.thenBy { parts[it].index })
        for (i in order) {
            if (remainder <= 0) break
            parts[i].floor += 1
            remainder -= 1
        }
        return parts.associate { it.id to sign * it.floor }
    }

    fun equal(total: Long, memberIDs: List<Int>): Map<Int, Long> = byWeights(total, memberIDs.map { it to 1.0 })
    fun shares(total: Long, units: List<Pair<Int, Double>>): Map<Int, Long> = byWeights(total, units)
}

/** Wording of balances: `net > 0` receives money, `net < 0` owes. */
object BalancePhrase {
    enum class Tone { POSITIVE, NEGATIVE, NEUTRAL }

    fun tone(net: Long): Tone = if (net > 0) Tone.POSITIVE else if (net < 0) Tone.NEGATIVE else Tone.NEUTRAL

    /** `du bekommst CHF 12.30` · `schuldet CHF 5.00` · `ausgeglichen`. [subject] null means "me". */
    fun text(net: Long, currency: String, subject: String?): String {
        val amount = Money.formatted(abs(net), currency)
        return when (tone(net)) {
            Tone.NEUTRAL -> "ausgeglichen"
            Tone.POSITIVE -> if (subject == null) "du bekommst $amount" else "bekommt $amount"
            Tone.NEGATIVE -> if (subject == null) "du schuldest $amount" else "schuldet $amount"
        }
    }
}
