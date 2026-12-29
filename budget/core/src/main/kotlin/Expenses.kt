package com.budgethq.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Historical facts about one expense, from actual bills only. Part payments never count as extra bills. */
data class ExpenseStats(
    val count: Int, val total: Long, val paid: Long, val payments: Int, val average: Long, val median: Long, val highest: Long, val lowest: Long, val latest: Long,
    val first: LocalDate, val last: LocalDate,
    val avgInterval: Long?, val medianInterval: Long?, val minInterval: Long?, val maxInterval: Long?,
    /** Based on the last year of bills when the history is that long, otherwise on average bill and interval. */
    val annualised: Long?,
)

enum class Confidence(val label: String) {
    CONFIRMED("Confirmed"), HIGH("High confidence"), MODERATE("Moderate confidence"), LOW("Low confidence"), NONE("Not enough history"),
}

data class Prediction(
    val expenseId: String, val date: LocalDate, val amount: Long, val low: Long?, val high: Long?,
    val confidence: Confidence, val method: String, val observations: Int, val assumptions: List<String>,
)

object ExpenseIntel {
    fun stats(b: Books, expenseId: String): ExpenseStats? = stats(b.billsByExpense[expenseId].orEmpty(), b)

    fun stats(bills: List<Bill>, b: Books): ExpenseStats? {
        if (bills.isEmpty()) return null
        val s = bills.sortedBy { it.billDate }; val a = s.map { it.amountMinor }
        val gaps = gaps(s)
        val avgGap = if (gaps.isEmpty()) null else Money.average(gaps)
        return ExpenseStats(
            s.size, a.sum(), s.sumOf { Ledger.paid(b, it.id) }, s.sumOf { b.paymentsByBill[it.id].orEmpty().size },
            Money.average(a), Money.median(a), a.max(), a.min(), a.last(), s.first().billDate, s.last().billDate,
            avgGap, gaps.ifEmpty { null }?.let(Money::median), gaps.minOrNull(), gaps.maxOrNull(), annualised(s, gaps),
        )
    }

    private fun gaps(s: List<Bill>) = s.zipWithNext { x, y -> ChronoUnit.DAYS.between(x.billDate, y.billDate) }.filter { it > 0 }

    private fun annualised(s: List<Bill>, gaps: List<Long>): Long? {
        if (gaps.isEmpty()) return null
        // n bills cover n intervals, the last one being the typical interval.
        val typical = Money.median(gaps); val last = s.last().billDate
        val year = s.filter { it.billDate.isAfter(last.minusYears(1)) }
        val covered = ChronoUnit.DAYS.between(year.first().billDate, last) + typical
        return Money.mulDiv(year.sumOf { it.amountMinor }, 36525, 100 * covered)
    }

    /** Same day-of-month history (15 Jan, 15 Mar…) steps by calendar months; anything else steps by median days. */
    private fun historicalNext(s: List<Bill>): Pair<LocalDate, String>? {
        val gaps = gaps(s); if (gaps.isEmpty()) return null
        val med = Money.median(gaps); val last = s.last().billDate
        val months = Money.mulDiv(med, 100, 3044)
        val calendar = months >= 1 && s.map { it.billDate.dayOfMonth }.let { it.max() - it.min() <= 3 } && abs(med - Money.mulDiv(months, 3044, 100)) <= 4
        return if (calendar) last.plusMonths(months) to "Bills arrive about every ${if (months == 1L) "month" else "$months months"}"
        else last.plusDays(med) to "Bills arrive about every $med days"
    }

    /** Next [until]-bounded predicted due dates that don't yet have an actual bill. */
    fun upcomingDates(b: Books, e: Expense, today: LocalDate, until: LocalDate): List<LocalDate> {
        if (!e.active) return emptyList()
        val bills = b.billsByExpense[e.id].orEmpty(); val out = ArrayList<LocalDate>()
        if (e.unit != null && e.nextDue != null) {
            val anchor = e.anchor ?: e.nextDue; var d: LocalDate = e.nextDue
            while (!d.isAfter(until)) { out += Recurrence.weekend(d, e.weekend); d = Recurrence.next(anchor, e.unit, e.every, d) }
        } else {
            val first = historicalNext(bills)?.first ?: return emptyList()
            val lag = ChronoUnit.DAYS.between(bills.last().billDate, bills.last().dueDate); val step = ChronoUnit.DAYS.between(bills.last().billDate, first)
            var n = 0L
            // A prediction well past its date with nothing recorded is stale: stop showing it rather than call it overdue.
            while (true) { val d = first.plusDays(lag + step * n++); if (d.isAfter(until)) break; if (d.isAfter(today.minusDays(maxOf(7, step / 4)))) out += d }
        }
        return out
    }

    fun predictNext(b: Books, e: Expense, today: LocalDate): Prediction? =
        upcomingDates(b, e, today, today.plusYears(2)).firstOrNull()?.let { predict(b, e, it) }

    /** Predicts the amount of the bill expected around [date]. Null when there is nothing to base it on. */
    fun predict(b: Books, e: Expense, date: LocalDate): Prediction? {
        val h = b.billsByExpense[e.id].orEmpty().filter { it.billDate.isBefore(date.plusDays(1)) }.takeLast(60)
        val notes = ArrayList<String>()
        if (e.unit != null) notes += "Schedule: ${Recurrence.describe(e.unit, e.every).lowercase()}, set by you" else historicalNext(h)?.let { notes += it.second }
        val a = h.map { it.amountMinor }
        fun make(amount: Long, low: Long?, high: Long?, c: Confidence, m: String) = Prediction(e.id, date, amount, low, high, c, m, a.size, notes)

        if (e.method == ForecastMethod.FIXED || (e.method == ForecastMethod.AUTO && e.manualMinor != null)) {
            val m = e.manualMinor ?: return null
            return if (e.method == ForecastMethod.FIXED) make(m, m, m, if (e.unit != null) Confidence.CONFIRMED else Confidence.MODERATE, "Fixed amount set by you")
            else if (a.size < 3) make(m, null, null, Confidence.LOW, "Your own estimate").also { notes += "Will switch to your billing history after 3 bills" }
            else auto(h, date, notes, ::make)
        }
        if (a.isEmpty()) return e.manualMinor?.let { make(it, null, null, Confidence.LOW, "Your own estimate") }
        val recent = a.takeLast(6); val lo = recent.min(); val hi = recent.max()
        val c = spread(recent)
        return when (e.method) {
            ForecastMethod.LAST -> make(a.last(), lo, hi, c, "Last amount")
            ForecastMethod.MEAN -> make(Money.average(a), a.min(), a.max(), c, "Average of all ${a.size} bills")
            ForecastMethod.MEDIAN -> make(Money.median(a), a.min(), a.max(), c, "Median of all ${a.size} bills")
            ForecastMethod.ROLLING -> make(Money.average(a.takeLast(3)), lo, hi, c, "Average of the last ${minOf(3, a.size)} bills")
            ForecastMethod.SEASONAL -> seasonal(h, date, notes, ::make) ?: make(Money.average(a.takeLast(3)), lo, hi, Confidence.LOW, "Average of recent bills")
                .also { notes += "No bill from the same time last year yet, so recent bills were used" }
            else -> auto(h, date, notes, ::make)
        }
    }

    private fun spread(recent: List<Long>): Confidence = when {
        recent.size < 3 -> Confidence.LOW
        recent.max() - recent.min() <= Money.average(recent) / 10 -> if (recent.size >= 4) Confidence.HIGH else Confidence.MODERATE
        recent.max() - recent.min() <= Money.average(recent) / 2 -> Confidence.MODERATE
        else -> Confidence.LOW
    }

    private fun auto(h: List<Bill>, date: LocalDate, notes: MutableList<String>, make: (Long, Long?, Long?, Confidence, String) -> Prediction): Prediction? {
        val a = h.map { it.amountMinor }
        if (a.isEmpty()) return null
        if (a.size < 3) return make(a.last(), null, null, Confidence.LOW, "Last known amount").also { notes += "Only ${a.size} bill${if (a.size == 1) "" else "s"} recorded" }
        if (a.takeLast(3).distinct().size == 1) return make(a.last(), a.last(), a.last(), Confidence.HIGH, "Same amount for the last 3 bills")
        seasonal(h, date, notes, make)?.let { return it }
        val r = a.takeLast(6)
        return make(Money.average(a.takeLast(3)), r.min(), r.max(), spread(r), "Average of the last 3 bills")
    }

    /**
     * Same time in earlier years. Needs at least 4 bills over 10 months and one within 31 days of the same date last year.
     * With two or more years, last year's bill is scaled by the measured year-on-year change.
     */
    private fun seasonal(h: List<Bill>, date: LocalDate, notes: MutableList<String>, make: (Long, Long?, Long?, Confidence, String) -> Prediction): Prediction? {
        if (h.size < 4 || ChronoUnit.DAYS.between(h.first().billDate, h.last().billDate) < 300) return null
        fun near(target: LocalDate) = h.minByOrNull { abs(ChronoUnit.DAYS.between(it.billDate, target)) }?.takeIf { abs(ChronoUnit.DAYS.between(it.billDate, target)) <= 31 }
        val base = near(date.minusYears(1)) ?: return null
        val pairs = h.filter { it.billDate.isAfter(h.last().billDate.minusYears(1)) }
            .mapNotNull { n -> near(n.billDate.minusYears(1))?.takeIf { it.id != n.id }?.let { n.amountMinor to it.amountMinor } }.filter { it.second > 0 }
        if (pairs.size < 3) {
            notes += "Based on the bill of ${base.billDate.nice} (${base.amountMinor.money})"
            notes += "One year of history: price changes since then are not included"
            return make(base.amountMinor, null, null, Confidence.MODERATE, "Same time last year")
        }
        val now = pairs.sumOf { it.first }; val then = pairs.sumOf { it.second }
        val est = Money.mulDiv(base.amountMinor, now, then)
        val each = pairs.map { Money.mulDiv(base.amountMinor, it.first, it.second) }
        val pct = Money.mulDiv(now - then, 100, then)
        notes += "Based on the bill of ${base.billDate.nice} (${base.amountMinor.money})"
        notes += "Adjusted ${if (pct >= 0) "up" else "down"} ${abs(pct)}% for the change across ${pairs.size} comparable bills"
        val tight = each.max() - each.min() <= est / 5
        return make(est, minOf(est, each.min()), maxOf(est, each.max()), if (tight) Confidence.HIGH else Confidence.MODERATE, "Same time last year, adjusted")
    }

    /** What to put aside each year: scheduled fixed costs exactly, otherwise history. */
    fun annualNeed(b: Books, e: Expense): Long? {
        if (e.unit != null && (e.method == ForecastMethod.FIXED || b.billsByExpense[e.id].orEmpty().size < 3)) {
            val amt = e.manualMinor ?: b.billsByExpense[e.id]?.lastOrNull()?.amountMinor ?: return null
            return Recurrence.annualise(amt, e.unit, e.every)
        }
        return stats(b, e.id)?.annualised
    }

    /** The prediction an actual bill should replace: the nearest expected date within half a cycle. */
    fun match(b: Books, e: Expense, billDate: LocalDate, dueDate: LocalDate, today: LocalDate): Prediction? {
        val dates = upcomingDates(b, e, today, dueDate.plusYears(1)); if (dates.isEmpty()) return null
        val cycle = if (dates.size > 1) ChronoUnit.DAYS.between(dates[0], dates[1]) else 60
        val d = dates.minBy { abs(ChronoUnit.DAYS.between(it, dueDate)) }
        // The bill can be issued well before it is due, so accept either date.
        val gap = minOf(abs(ChronoUnit.DAYS.between(d, dueDate)), abs(ChronoUnit.DAYS.between(d, billDate)))
        return if (gap * 2 <= cycle) predict(b, e, d) else null
    }

    /** Schedule position after a bill has been matched to [matched]. */
    fun advance(e: Expense, matched: LocalDate): LocalDate? {
        if (e.unit == null || e.nextDue == null) return e.nextDue
        var d: LocalDate = e.nextDue; val anchor = e.anchor ?: e.nextDue
        while (!Recurrence.weekend(d, e.weekend).isAfter(matched)) d = Recurrence.next(anchor, e.unit, e.every, d)
        return d
    }

    data class Recurring(val merchant: String, val spaceId: String, val categoryId: String?, val typical: Long, val interval: Long, val txnIds: List<String>, val next: LocalDate)

    /** Suggests expense profiles from repeated unlinked purchases. Only ever a suggestion. */
    fun detect(b: Books, today: LocalDate): List<Recurring> = b.txns
        .filter { it.type == TxnType.EXPENSE && it.expenseId == null && it.merchant.isNotBlank() }
        .groupBy { it.merchant.trim().lowercase() to it.spaceId }.values.mapNotNull { g ->
            val s = g.sortedBy { it.date }; if (s.size < 3) return@mapNotNull null
            val gaps = s.zipWithNext { x, y -> ChronoUnit.DAYS.between(x.date, y.date) }
            val med = Money.median(gaps)
            if (med < 5 || gaps.any { abs(it - med) > maxOf(3, med / 4) }) return@mapNotNull null
            val next = s.last().date.plusDays(med)
            if (next.isBefore(today.minusDays(med / 2 + 1))) null
            else Recurring(s.last().merchant.trim(), s.last().spaceId, s.last().categoryId, Money.median(s.map { it.amountMinor }), med, s.map { it.id }, next)
        }.sortedByDescending { it.typical }
}
