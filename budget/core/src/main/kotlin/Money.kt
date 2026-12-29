package com.budgethq.core

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object Money {
    /** 123456 -> "$1,234.56". Negative values use a real minus sign so they read clearly in print. */
    fun format(minor: Long, symbol: String = "$"): String {
        val abs = BigInteger.valueOf(minor).abs().toString().padStart(3, '0')
        val whole = abs.dropLast(2).reversed().chunked(3).joinToString(",").reversed()
        return (if (minor < 0) "−" else "") + symbol + whole + "." + abs.takeLast(2)
    }

    /** Plain decimal for CSV and edit fields: 1234.56 */
    fun plain(minor: Long): String = BigDecimal.valueOf(minor, 2).toPlainString()

    /** Parses what a person types or a bank exports. Null when it isn't an amount with at most two decimals. */
    fun parse(text: String): Long? {
        var t = text.trim().replace(",", "").replace("$", "").replace("−", "-").replace(" ", "")
        if (t.startsWith("(") && t.endsWith(")")) t = "-" + t.drop(1).dropLast(1)
        if (!Regex("[-+]?(\\d+(\\.\\d{0,2})?|\\.\\d{1,2})").matches(t)) return null
        return runCatching { BigDecimal(t).setScale(2).unscaledValue().longValueExact() }.getOrNull()?.takeIf { it in -MAX..MAX }
    }

    const val MAX = 99_999_999_999_99L

    /** a × num ÷ den rounded half-up, computed exactly. */
    fun mulDiv(a: Long, num: Long, den: Long): Long =
        BigDecimal(BigInteger.valueOf(a).multiply(BigInteger.valueOf(num))).divide(BigDecimal.valueOf(den), 0, RoundingMode.HALF_UP).longValueExact()

    fun average(values: List<Long>): Long = BigDecimal(values.fold(BigInteger.ZERO) { s, v -> s + BigInteger.valueOf(v) })
        .divide(BigDecimal(values.size), 0, RoundingMode.HALF_UP).longValueExact()

    fun median(values: List<Long>): Long {
        val s = values.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else average(listOf(s[m - 1], s[m]))
    }
}

val Long.money: String get() = Money.format(this)

private val dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH)
private val dMonY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
val LocalDate.short: String get() = format(dmy)
val LocalDate.nice: String get() = format(dMonY)

object Splitter {
    /**
     * Largest-remainder split. Each participant gets the whole cents they are owed; leftover cents go to the
     * largest remainders, ties broken by participant id, so the result always sums to [amount] and is repeatable.
     */
    fun byWeight(amount: Long, weights: Map<String, Long>): Map<String, Long> {
        val w = weights.filterValues { it > 0 }.toSortedMap()
        require(w.isNotEmpty()) { "Someone must have a share" }
        require(amount >= 0)
        val total = w.values.fold(BigInteger.ZERO) { s, v -> s + BigInteger.valueOf(v) }
        val parts = w.map { (id, v) -> val (q, r) = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(v)).divideAndRemainder(total); Triple(id, q.longValueExact(), r) }
        val left = (amount - parts.sumOf { it.second }).toInt()
        val extra = parts.sortedWith(compareByDescending<Triple<String, Long, BigInteger>> { it.third }.thenBy { it.first }).take(left).map { it.first }.toSet()
        return parts.associate { it.first to it.second + if (it.first in extra) 1 else 0 }
    }

    /** Shares for one amount. [income] is annualised net income per participant, used only for [SplitMode.INCOME]. */
    fun shares(amount: Long, mode: SplitMode, weights: Map<String, Long>, payerId: String, members: List<String>, income: Map<String, Long>): Map<String, Long> = when (mode) {
        SplitMode.PERSONAL -> mapOf(payerId to amount)
        SplitMode.EQUAL -> byWeight(amount, weights.filterValues { it > 0 }.keys.ifEmpty { members.toSet() }.ifEmpty { setOf(payerId) }.associateWith { 1L })
        SplitMode.PERCENT -> if (weights.values.any { it > 0 }) byWeight(amount, weights) else mapOf(payerId to amount)
        SplitMode.INCOME -> {
            val w = members.associateWith { income[it] ?: 0L }
            // With no recorded income there is no proportion to apply, so fall back to equal shares.
            if (w.values.any { it > 0 }) byWeight(amount, w) else byWeight(amount, members.ifEmpty { listOf(payerId) }.associateWith { 1L })
        }
        SplitMode.FIXED -> {
            // Others pay their fixed amounts; the payer covers whatever is left. If the bill is smaller, scale down.
            val others = weights.filter { it.key != payerId && it.value > 0 }
            val sum = others.values.sum()
            if (sum >= amount && sum > 0) byWeight(amount, others) else others + (payerId to amount - sum)
        }
    }

    /**
     * Shares for a part payment. Uses cumulative allocation so the parts add up to exactly [billShares] once fully paid.
     * Any overpayment stays with the payer.
     */
    fun paymentShares(billShares: Map<String, Long>, billAmount: Long, paidBefore: Long, payment: Long, payerId: String): Map<String, Long> {
        val covered = minOf(payment, maxOf(0, billAmount - paidBefore))
        val out = HashMap<String, Long>()
        if (covered > 0) {
            val after = cumulative(billShares, billAmount, paidBefore + covered); val before = cumulative(billShares, billAmount, paidBefore)
            after.forEach { (k, v) -> (v - (before[k] ?: 0)).let { if (it != 0L) out[k] = it } }
        }
        if (payment > covered) out.merge(payerId, payment - covered, Long::plus)
        return out
    }

    /** Running-total boundaries keep every participant's cumulative share monotonic. */
    private fun cumulative(shares: Map<String, Long>, total: Long, paid: Long): Map<String, Long> {
        var run = 0L; var last = 0L
        return shares.toSortedMap().mapValues { (_, s) -> run += s; val edge = Money.mulDiv(paid, run, total); (edge - last).also { last = edge } }
    }
}
