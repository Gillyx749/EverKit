package com.budgethq.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

object Recurrence {
    /**
     * The n-th date in a series. Always computed from the anchor, so a bill on the 31st falls on 28 February and then
     * returns to 31 March, and 29 February returns every leap year.
     */
    fun nth(anchor: LocalDate, unit: Cycle, every: Int, n: Long): LocalDate {
        require(every > 0)
        val step = every * n
        return when (unit) {
            Cycle.DAY -> anchor.plusDays(step)
            Cycle.WEEK -> anchor.plusWeeks(step)
            Cycle.MONTH -> anchor.plusMonths(step)
            Cycle.YEAR -> anchor.plusYears(step)
            Cycle.MONTH_END -> YearMonth.from(anchor).plusMonths(step).atEndOfMonth()
            Cycle.FIRST_BUSINESS_DAY -> weekend(YearMonth.from(anchor).plusMonths(step).atDay(1), WeekendRule.AFTER)
            Cycle.LAST_BUSINESS_DAY -> weekend(YearMonth.from(anchor).plusMonths(step).atEndOfMonth(), WeekendRule.BEFORE)
        }
    }

    private fun approxDays(unit: Cycle) = when (unit) { Cycle.DAY -> 1L; Cycle.WEEK -> 7L; Cycle.YEAR -> 366L; else -> 31L }

    fun firstOnOrAfter(anchor: LocalDate, unit: Cycle, every: Int, date: LocalDate): LocalDate {
        if (!date.isAfter(anchor) && unit in listOf(Cycle.DAY, Cycle.WEEK, Cycle.MONTH, Cycle.YEAR)) return anchor
        var n = maxOf(0L, ChronoUnit.DAYS.between(anchor, date) / (approxDays(unit) * every) - 1)
        while (nth(anchor, unit, every, n).isBefore(date)) n++
        return nth(anchor, unit, every, n)
    }

    fun next(anchor: LocalDate, unit: Cycle, every: Int, after: LocalDate) = firstOnOrAfter(anchor, unit, every, after.plusDays(1))

    fun between(anchor: LocalDate, unit: Cycle, every: Int, from: LocalDate, to: LocalDate): List<LocalDate> {
        val out = ArrayList<LocalDate>(); var d = firstOnOrAfter(anchor, unit, every, from)
        while (!d.isAfter(to)) { out += d; d = next(anchor, unit, every, d) }
        return out
    }

    fun weekend(d: LocalDate, rule: WeekendRule): LocalDate = when {
        rule == WeekendRule.NONE || d.dayOfWeek < DayOfWeek.SATURDAY -> d
        rule == WeekendRule.BEFORE -> d.minusDays(if (d.dayOfWeek == DayOfWeek.SATURDAY) 1 else 2)
        else -> d.plusDays(if (d.dayOfWeek == DayOfWeek.SATURDAY) 2 else 1)
    }

    /** Current period [start, endInclusive] containing [date]. */
    fun period(anchor: LocalDate, unit: Cycle, every: Int, date: LocalDate): Pair<LocalDate, LocalDate> {
        var a = anchor
        while (a.isAfter(date)) a = nth(a, unit, every, -1)
        val next = next(a, unit, every, date)
        var n = 0L
        while (nth(a, unit, every, n + 1).isBefore(next)) n++
        return nth(a, unit, every, n) to next.minusDays(1)
    }

    fun describe(unit: Cycle, every: Int): String = when {
        unit == Cycle.DAY -> if (every == 1) "Daily" else "Every $every days"
        unit == Cycle.WEEK -> when (every) { 1 -> "Weekly"; 2 -> "Fortnightly"; else -> "Every $every weeks" }
        unit == Cycle.MONTH -> when (every) { 1 -> "Monthly"; 3 -> "Quarterly"; else -> "Every $every months" }
        unit == Cycle.YEAR -> if (every == 1) "Yearly" else "Every $every years"
        else -> "On the ${unit.label}" + if (every > 1) ", every $every months" else ""
    }

    /**
     * Annual equivalent using a 365.25-day year for day and week schedules and 12 months a year, so fortnightly pay
     * (about 26.09 a year) is never confused with twice-monthly pay (24 a year).
     */
    fun annualise(amount: Long, unit: Cycle, every: Int): Long = when (unit) {
        Cycle.DAY -> Money.mulDiv(amount, 36525, 100L * every)
        Cycle.WEEK -> Money.mulDiv(amount, 36525, 700L * every)
        Cycle.YEAR -> Money.mulDiv(amount, 1, every.toLong())
        else -> Money.mulDiv(amount, 12, every.toLong())
    }
}

/** Budget guidance for people: 52 weeks, 26 fortnights, 12 months. */
data class PerPeriod(val annual: Long) {
    val weekly get() = Money.mulDiv(annual, 1, 52)
    val fortnightly get() = Money.mulDiv(annual, 1, 26)
    val monthly get() = Money.mulDiv(annual, 1, 12)
}

/** Australian financial year: 1 July to 30 June. */
object FinancialYear {
    fun of(d: LocalDate): Pair<LocalDate, LocalDate> { val y = if (d.monthValue >= 7) d.year else d.year - 1; return LocalDate.of(y, 7, 1) to LocalDate.of(y + 1, 6, 30) }
    fun previous(d: LocalDate) = of(of(d).first.minusDays(1))
}
