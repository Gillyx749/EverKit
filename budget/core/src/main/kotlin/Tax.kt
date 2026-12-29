package com.budgethq.core

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Bundled, versioned Australian reference data. Only figures checked against a named source are included; anything not
 * verified (low income offset, Medicare levy thresholds, stamp duty) is left out and said so on screen.
 */
object TaxData {
    const val VERSION = "2026-12"
    data class Table(val year: String, val source: String, /** Income over the first value is taxed at the second, in percent. */ val brackets: List<Pair<BigDecimal, BigDecimal>>)
    private fun table(year: String, vararg x: Pair<Int, Int>) = Table(year, "Moneysmart (Australian Government), page updated 12 October 2026", x.map { BigDecimal(it.first) to BigDecimal(it.second) })
    val tables = listOf(
        table("2026–27", 18_200 to 15, 45_000 to 30, 135_000 to 37, 190_000 to 45),
        table("2025–26", 18_200 to 16, 45_000 to 30, 135_000 to 37, 190_000 to 45),
    )
    /** Standard Medicare levy, percent. Low-income reductions are not applied. */
    const val MEDICARE = "2"
    /** Super guarantee, percent, 2025–26 and 2026–27 (ATO). */
    const val SUPER = "12"
    const val GST = "10"

    fun tax(taxable: BigDecimal, t: Table): BigDecimal = t.brackets.mapIndexed { i, (over, rate) ->
        val top = t.brackets.getOrNull(i + 1)?.first; ((if (top != null) taxable.min(top) else taxable) - over).max(BigDecimal.ZERO) * rate / BigDecimal(100)
    }.fold(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP)

    /** Your own rates, typed as "18200:15, 45000:30": over $18,200 pay 15%, over $45,000 pay 30%. */
    fun parse(text: String): Table? {
        val rows = text.split(',', ';', '\n').filter { it.isNotBlank() }.map { r -> val (a, b) = r.split(':').takeIf { it.size == 2 } ?: return null
            (a.trim().replace("$", "").toBigDecimalOrNull() ?: return null) to (b.trim().removeSuffix("%").toBigDecimalOrNull() ?: return null) }
        if (rows.isEmpty() || rows.any { it.first < BigDecimal.ZERO || it.second < BigDecimal.ZERO || it.second > BigDecimal(100) } || rows.zipWithNext().any { it.first.first >= it.second.first }) return null
        return Table("Your own rates", "Entered by you", rows)
    }
}
