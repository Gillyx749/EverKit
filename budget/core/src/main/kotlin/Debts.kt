package com.budgethq.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Loan estimates. Interest builds up daily on what is owed (balance × rate ÷ 365) and is added at each repayment.
 * A lender's own rounding and timing can differ, so these never replace the lender's figures.
 */
object Debts {
    data class Row(val date: LocalDate, val payment: Long, val interest: Long, val fee: Long, val balance: Long) { val principal get() = payment - interest - fee }
    data class Terms(
        val rateMilli: Int, val payment: Long, val unit: Cycle, val every: Int, val anchor: LocalDate, val first: LocalDate,
        val fee: Long = 0, val promoRateMilli: Int? = null, val promoUntil: LocalDate? = null,
    )
    /** [payoff] is null when the repayments never clear the debt. */
    data class Outlook(val rows: List<Row>, val payoff: LocalDate?, val interest: Long, val fees: Long, val paid: Long)

    private const val DAY_BASE = 100_000L * 365
    private const val MAX_ROWS = 6_000

    fun terms(d: Debt, extra: Long = d.extraMinor) = Terms(d.rateMilli, d.repaymentMinor + extra, d.unit, d.every, d.anchor, d.nextDue, d.feeMinor, d.promoRateMilli, d.promoUntil)
    fun rateOn(d: Debt, date: LocalDate): Int = if (d.promoRateMilli != null && d.promoUntil?.isBefore(date) == false) d.promoRateMilli else d.rateMilli
    fun owed(b: Books, accountId: String, balances: Map<String, Long> = Ledger.balances(b)): Long = maxOf(0L, -(balances[accountId] ?: 0))

    /** Interest for the days after [from] up to and including [to]; the promotional rate applies through its last day. */
    fun interest(balance: Long, t: Terms, from: LocalDate, to: LocalDate): Long {
        val days = maxOf(0L, ChronoUnit.DAYS.between(from, to))
        val promo = if (t.promoRateMilli == null || t.promoUntil == null) 0L else ChronoUnit.DAYS.between(from, minOf(to, t.promoUntil)).coerceIn(0, days)
        return Money.mulDiv(balance, promo * (t.promoRateMilli ?: 0) + (days - promo) * t.rateMilli, DAY_BASE)
    }

    fun rows(owed: Long, t: Terms, today: LocalDate): Sequence<Row> = sequence {
        var bal = owed; var last = today; var date = t.first
        while (bal > 0) {
            val i = interest(bal, t, last, date); val pay = minOf(t.payment, bal + i + t.fee)
            bal = bal + i + t.fee - pay
            yield(Row(date, pay, i, t.fee, bal))
            last = maxOf(date, today); date = Recurrence.next(t.anchor, t.unit, t.every, date)
        }
    }

    fun outlook(owed: Long, t: Terms, today: LocalDate): Outlook {
        val out = ArrayList<Row>(); var prev = owed; var done = owed <= 0
        for (r in rows(owed, t, today)) {
            out += r; if (r.balance <= 0) { done = true; break }
            // No progress and no better rate still to come: it will never finish.
            if (r.balance >= prev && r.date.isAfter(today) && (t.promoUntil == null || r.date.isAfter(t.promoUntil) || (t.promoRateMilli ?: 0) <= t.rateMilli)) break
            prev = r.balance; if (out.size >= MAX_ROWS) break
        }
        return Outlook(out, if (done) out.lastOrNull()?.date ?: today else null, out.sumOf { it.interest }, out.sumOf { it.fee }, out.sumOf { it.payment })
    }

    fun repayments(b: Books, d: Debt, today: LocalDate, until: LocalDate): List<Row> = rows(owed(b, d.accountId), terms(d), today).takeWhile { !it.date.isAfter(until) }.toList()

    // --- payoff plans across several debts, month by month

    enum class Strategy(val label: String, val about: String) {
        AVALANCHE("Avalanche", "Highest interest rate first. Usually costs the least."),
        SNOWBALL("Snowball", "Smallest balance first. Quickest early wins."),
        CUSTOM("My order", "The order you set."),
    }
    data class PlanDebt(val id: String, val balance: Long, val rateMilli: Int, val monthly: Long, val fee: Long = 0, val priority: Int = 0, val promoRateMilli: Int? = null, val promoMonths: Int = 0)
    /** [months] is null when the debts never clear. [clearedIn] is the month each one finishes, counting from 1. */
    data class Plan(val months: Int?, val interest: Long, val fees: Long, val clearedIn: Map<String, Int>, val totals: List<Long>)

    fun monthly(amount: Long, unit: Cycle, every: Int) = Money.mulDiv(Recurrence.annualise(amount, unit, every), 1, 12)

    fun planDebts(b: Books, today: LocalDate, spaces: Set<String>? = null): List<PlanDebt> { val bal = Ledger.balances(b)
        return b.debts.mapNotNull { d -> val a = b.accounts.firstOrNull { it.id == d.accountId && !it.archived } ?: return@mapNotNull null; val o = owed(b, a.id, bal)
            if (o == 0L || spaces != null && a.spaceId !in spaces) null
            else PlanDebt(a.id, o, d.rateMilli, monthly(d.repaymentMinor, d.unit, d.every), if (d.feeMinor > 0) monthly(d.feeMinor, d.unit, d.every) else 0, d.priority, d.promoRateMilli, d.promoUntil?.let { maxOf(0, ChronoUnit.MONTHS.between(today, it).toInt()) } ?: 0) } }

    /** [strategy] null pays only the regular amounts, and money freed by a finished debt is not reused. */
    fun plan(debts: List<PlanDebt>, extra: Long, strategy: Strategy?): Plan {
        val bal = debts.associateTo(LinkedHashMap()) { it.id to it.balance }; val cleared = HashMap<String, Int>(); val totals = arrayListOf(debts.sumOf { it.balance })
        val budget = debts.sumOf { it.monthly } + extra; val start = totals[0]; var interest = 0L; var fees = 0L; var m = 0
        while (bal.values.any { it > 0 }) {
            if (++m > 1200 || bal.values.sum() > start * 20 + 1_000_000) return Plan(null, interest, fees, cleared, totals)
            val left = debts.filter { bal[it.id]!! > 0 }
            fun rate(d: PlanDebt) = if (d.promoRateMilli != null && m <= d.promoMonths) d.promoRateMilli else d.rateMilli
            for (d in left) { val i = Money.mulDiv(bal[d.id]!!, rate(d).toLong(), 1_200_000); interest += i; fees += d.fee; bal[d.id] = bal[d.id]!! + i + d.fee }
            var pool = budget
            for (d in left) { val p = minOf(d.monthly, bal[d.id]!!); bal[d.id] = bal[d.id]!! - p; pool -= p }
            if (strategy != null) for (d in left.sortedWith(when (strategy) {
                Strategy.AVALANCHE -> compareByDescending<PlanDebt> { rate(it) }.thenBy { it.balance }
                Strategy.SNOWBALL -> compareBy { bal[it.id]!! }
                Strategy.CUSTOM -> compareBy({ it.priority }, { it.balance })
            }.thenBy { it.id })) { val p = minOf(pool, bal[d.id]!!); bal[d.id] = bal[d.id]!! - p; pool -= p }
            for (d in left) if (bal[d.id] == 0L) cleared[d.id] = m
            totals += bal.values.sum()
        }
        return Plan(m, interest, fees, cleared, totals)
    }
}
