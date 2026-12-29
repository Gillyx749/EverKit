package com.budgethq.core

import java.time.LocalDate

enum class ReportType(val label: String, val shared: Boolean) {
    HOUSEHOLD("Household statement", true), PARTICIPANT("Individual participant statement", true),
    EXPENSE("Expense history", false), UPCOMING("Upcoming bills", false),
    INCOME_SPENDING("Income and spending", false), TRANSACTIONS("Transaction history", false),
}
enum class Detail(val label: String) { SUMMARY("Summary"), STANDARD("Standard"), DETAILED("Detailed") }
enum class Section(val label: String) {
    OVERVIEW("Overview"), PAID("Paid expenses"), UNPAID("Unpaid bills"), CONTRIBUTIONS("Contributions received"), SETTLEMENT("Who owes whom"),
    UPCOMING("Upcoming expenses"), HISTORY("Expense histories"), CHARTS("Charts"), ASSUMPTIONS("How estimates were made"),
}

data class ReportConfig(
    val type: ReportType, val spaceId: String, val from: LocalDate, val to: LocalDate, val forecastTo: LocalDate,
    val recipientId: String? = null, val expenseId: String? = null, val detail: Detail = Detail.STANDARD,
    val sections: Set<Section> = defaults(detail), val includePaymentDetails: Boolean = false, val reference: String = "", val note: String = "", val title: String = "",
) {
    companion object {
        fun defaults(d: Detail): Set<Section> = when (d) {
            Detail.SUMMARY -> setOf(Section.OVERVIEW, Section.SETTLEMENT, Section.UPCOMING)
            Detail.STANDARD -> Section.entries.toSet() - Section.CHARTS
            Detail.DETAILED -> Section.entries.toSet()
        }
    }
}

data class Cell(val text: String, val minor: Long? = null)
data class Col(val title: String, val weight: Float, val right: Boolean = false)
sealed interface Block {
    data class Heading(val text: String) : Block
    data class Sub(val text: String) : Block
    data class Para(val text: String, val small: Boolean = false) : Block
    data class Callout(val text: String) : Block
    data class Facts(val rows: List<Pair<String, Cell>>) : Block
    data class Table(val name: String, val cols: List<Col>, val rows: List<List<Cell>>, val total: List<Cell>? = null) : Block
    data class Bars(val title: String, val bars: List<Pair<String, Long>>) : Block
}
data class Report(val title: String, val reference: String, val header: List<Pair<String, String>>, val blocks: List<Block>, val warnings: List<String>)

private fun t(s: String) = Cell(s)
private fun m(v: Long) = Cell(v.money, v)

/** Turns [Books] into a document. All figures come from [Ledger], [Settlements], [CashFlow] and [ExpenseIntel]. */
class ReportBuilder(private val b: Books, private val c: ReportConfig, private val today: LocalDate) {
    private val out = ArrayList<Block>()
    private val space = b.spaces.first { it.id == c.spaceId }
    private val me = b.self?.id
    /** People whose shares may be shown. An individual statement only ever contains that person's share. */
    private val people: List<Participant> = if (c.type == ReportType.PARTICIPANT) b.participants.filter { it.id == c.recipientId }
        else (b.membersOf(c.spaceId) + b.participants.filter { p -> sharedTxns().any { p.id in it.shares } }).distinctBy { it.id }
    private fun has(s: Section) = s in c.sections
    private fun sharedTxns() = b.txns.filter { it.spaceId == c.spaceId && (it.type == TxnType.EXPENSE || it.type == TxnType.REFUND) && Settlements.isShared(it) }
    private fun isSharedExpense(e: Expense) = e.spaceId == c.spaceId && ((Ledger.ruleAt(b, e.id, today)?.mode ?: SplitMode.PERSONAL) != SplitMode.PERSONAL || b.billsByExpense[e.id].orEmpty().any { it.shares.size > 1 })
    private fun shareCols() = if (people.size > 4) emptyList() else people.map { Col("${it.name}'s share", 1.3f, true) }
    private fun shareCells(s: Map<String, Long>, sign: Int = 1) = if (people.size > 4) emptyList() else people.map { m(sign * (s[it.id] ?: 0)) }

    fun build(): Report {
        require(!c.to.isBefore(c.from)) { "The end date is before the start date" }
        val warn = ArrayList<String>()
        when (c.type) {
            ReportType.HOUSEHOLD, ReportType.PARTICIPANT -> household(warn)
            ReportType.EXPENSE -> { val e = b.expenses.first { it.id == c.expenseId }; history(e, b.membersOf(e.spaceId).takeIf { isSharedExpense(e) }.orEmpty(), true, null) }
            ReportType.UPCOMING -> { upcoming(CashFlow.upcoming(b, today, c.forecastTo, setOf(c.spaceId)), false) }
            ReportType.INCOME_SPENDING -> { incomeSpending(); warn += "This report shows your personal income and spending." }
            ReportType.TRANSACTIONS -> { transactions(); warn += "This report lists your personal transactions, including merchants." }
        }
        if (c.note.isNotBlank()) { out += Block.Heading("Notes"); out += Block.Para(c.note.trim()) }
        val head = buildList {
            add("${space.kind.label} space" to space.name)
            if (c.type != ReportType.UPCOMING) add("Period" to "${c.from.nice} to ${c.to.nice}")
            if (c.type.shared || c.type == ReportType.UPCOMING) add("Forecast to" to c.forecastTo.nice)
            add("Generated" to today.nice)
            b.self?.let { add("Prepared by" to it.name) }
            c.recipientId?.let { add("Prepared for" to b.person(it)) }
            add("Currency" to "AUD")
        }
        return Report(c.title.ifBlank { if (c.type == ReportType.EXPENSE) "${b.expenses.first { it.id == c.expenseId }.name} history" else c.type.label }, c.reference, head, out, warn)
    }

    private fun household(warn: MutableList<String>) {
        val pays = sharedTxns().filter { it.date in c.from..c.to }.sortedBy { it.date }
        val sign = { t: Txn -> if (t.type == TxnType.REFUND) -1 else 1 }
        val pos = Settlements.positions(b, c.spaceId, c.from, c.to); val owes = Settlements.whoOwesWhom(pos)
        val up = CashFlow.upcoming(b, today, c.forecastTo, setOf(c.spaceId)).filter { it.shares.keys != setOf(it.expense.payerId) }
        val unpaid = up.filter { it.bill != null }; val future = up.filter { it.bill == null }
        val settle = b.txns.filter { it.spaceId == c.spaceId && it.type == TxnType.SETTLEMENT && it.date in c.from..c.to }.sortedBy { it.date }
        val totalPaid = pays.sumOf { sign(it) * it.amountMinor }
        check(pos.sumOf { it.share } == totalPaid && pos.sumOf { it.paid } == totalPaid && pos.sumOf { it.closing } == 0L) { "Report does not reconcile with the ledger" }
        val one = people.singleOrNull().takeIf { c.type == ReportType.PARTICIPANT }

        if (has(Section.OVERVIEW)) {
            out += Block.Heading("Overview")
            out += Block.Facts(buildList {
                add("Shared expenses paid this period" to m(totalPaid))
                if (one != null) add("${one.name}'s share of those" to m(pays.sumOf { sign(it) * (it.shares[one.id] ?: 0) }))
                add("Contributions between participants" to m(settle.filter { one == null || it.paidById == one.id || it.toParticipantId == one.id }.sumOf { it.amountMinor }))
                add("Bills received but not yet paid" to m(unpaid.sumOf { it.amount }))
                add("Upcoming confirmed expenses" to m(future.filter { it.confirmed }.sumOf { it.amount }))
                add("Upcoming estimated expenses" to m(future.filter { !it.confirmed }.sumOf { it.amount }))
            })
        }
        if (has(Section.PAID)) {
            out += Block.Heading("Paid expenses")
            if (pays.isEmpty()) out += Block.Para("No shared expenses were paid in this period.")
            else out += Block.Table("Paid expenses", listOf(Col("Paid", 1.15f), Col("Expense", 2f), Col("Due", 1.15f), Col("Paid by", 1.1f), Col("Amount", 1.2f, true)) + shareCols(),
                pays.map { p -> val e = b.expenses.firstOrNull { it.id == p.expenseId }
                    listOf(t(p.date.short), t(label(p, e)), t(b.bills.firstOrNull { it.id == p.billId }?.dueDate?.short ?: "–"), t(b.person(p.paidById)), m(sign(p) * p.amountMinor)) + shareCells(p.shares, sign(p)) },
                listOf(t("Total"), t(""), t(""), t(""), m(totalPaid)) + if (people.size > 4) emptyList() else people.map { q -> m(pays.sumOf { sign(it) * (it.shares[q.id] ?: 0) }) })
        }
        if (has(Section.UNPAID) && unpaid.isNotEmpty()) {
            out += Block.Heading("Unpaid bills")
            out += Block.Table("Unpaid bills", listOf(Col("Due", 1.2f), Col("Expense", 2f), Col("Status", 1.2f), Col("Outstanding", 1.3f, true)) + shareCols(),
                unpaid.map { u -> listOf(t(u.due.short), t(u.expense.name), t(if (u.due.isBefore(today)) "Overdue" else "Not yet due"), m(u.amount)) + shareCells(u.shares) },
                listOf(t("Total"), t(""), t(""), m(unpaid.sumOf { it.amount })) + if (people.size > 4) emptyList() else people.map { q -> m(unpaid.sumOf { it.shares[q.id] ?: 0 }) })
        }
        if (has(Section.CONTRIBUTIONS)) {
            val s = settle.filter { one == null || it.paidById == one.id || it.toParticipantId == one.id }
            if (s.isNotEmpty()) {
                out += Block.Heading("Contributions")
                out += Block.Table("Contributions", listOf(Col("Date", 1f), Col("From", 1.4f), Col("To", 1.4f), Col("Amount", 1.2f, true)),
                    s.map { listOf(t(it.date.short), t(b.person(it.paidById)), t(b.person(it.toParticipantId)), m(it.amountMinor)) }, listOf(t("Total"), t(""), t(""), m(s.sumOf { it.amountMinor })))
            }
        }
        if (has(Section.SETTLEMENT)) {
            out += Block.Heading("Who owes whom")
            val shown = pos.filter { one == null || it.participantId == one.id }
            out += Block.Table("Settlement", listOf(Col("Participant", 1.4f), Col("Opening", 1.2f, true), Col("Paid bills", 1.2f, true), Col("Own share", 1.2f, true), Col("Sent", 1.1f, true), Col("Received", 1.1f, true), Col("Closing", 1.2f, true)),
                shown.map { listOf(t(b.person(it.participantId)), m(it.opening), m(it.paid), m(it.share), m(it.sent), m(it.received), m(it.closing)) })
            out += Block.Para("Closing = opening + paid bills − own share + sent − received. A negative closing balance is owed to the household.", true)
            val mine = owes.filter { one == null || it.from == one.id || it.to == one.id }
            if (mine.isEmpty()) out += Block.Callout("Everything already paid is settled as at ${c.to.nice}.")
            mine.forEach { out += Block.Callout("${b.person(it.from)} owes ${b.person(it.to)} ${it.amount.money} for shared expenses already paid.") }
        }
        if (has(Section.UPCOMING)) {
            out += Block.Heading("Upcoming expenses")
            upcoming(future, true)
            val rec = people.mapNotNull { p -> Contributions.recommend(b, c.spaceId, p.id, today, c.forecastTo, c.to).takeIf { it.total > 0 }?.let { p to it } }.filter { it.first.id != me || one != null }
            if (rec.isNotEmpty()) {
                out += Block.Sub("Recommended contributions to ${c.forecastTo.nice}")
                out += Block.Table("Recommended contributions", listOf(Col("Participant", 1.5f), Col("Already owed", 1.3f, true), Col("Share of unpaid and upcoming", 1.9f, true), Col("Credit", 1.1f, true), Col("Recommended", 1.4f, true)),
                    rec.map { (p, r) -> listOf(t(p.name), m(r.owed), m(r.upcoming), m(r.credit), m(r.total)) })
                out += Block.Para("Upcoming amounts are not overdue. They cover bills someone else pays, so the money is ready in time.", true)
            }
        }
        if (has(Section.HISTORY)) b.expenses.filter { isSharedExpense(it) && b.billsByExpense[it.id].orEmpty().isNotEmpty() && (c.expenseId == null || c.expenseId == it.id) }.sortedBy { it.name }
            .forEach { history(it, people, c.detail == Detail.DETAILED, if (c.detail == Detail.DETAILED) null else 6) }
        if (c.includePaymentDetails) b.self?.paymentDetails?.takeIf { it.isNotBlank() }?.let { out += Block.Heading("Payment details"); out += Block.Para(it); warn += "Your payment details will be visible to anyone who receives this." }
        if (c.recipientId == null || c.type == ReportType.HOUSEHOLD) warn += "Shows every household participant's name and share."
    }

    private fun label(p: Txn, e: Expense?) = (e?.name ?: p.merchant.ifBlank { b.category(p.categoryId) }) + (if (p.type == TxnType.REFUND) " (refund)" else "") +
        (if (p.notes.isNotBlank() && c.detail == Detail.DETAILED) " – ${p.notes}" else "")

    private fun upcoming(list: List<Upcoming>, shares: Boolean) {
        if (list.isEmpty()) { out += Block.Para("Nothing is expected before ${c.forecastTo.nice}."); return }
        out += Block.Table("Upcoming expenses", listOf(Col("Due", 1.2f), Col("Expense", 1.9f), Col("Status", 1.6f), Col("Amount", 1.3f, true)) + if (shares) shareCols() else emptyList(),
            list.map { u -> listOf(t(u.due.short), t(u.expense.name), t(if (u.bill != null) "Bill received" else if (u.confirmed) "Confirmed" else "Estimate: ${u.prediction!!.confidence.label.lowercase()}"), Cell((if (u.confirmed) "" else "≈ ") + u.amount.money, u.amount)) + if (shares) shareCells(u.shares) else emptyList() },
            listOf(t("Total"), t(""), t(""), m(list.sumOf { it.amount })) + if (shares && people.size <= 4) people.map { q -> m(list.sumOf { it.shares[q.id] ?: 0 }) } else emptyList())
        if (has(Section.ASSUMPTIONS)) list.filter { !it.confirmed }.distinctBy { it.expense.id }.forEach { u ->
            out += Block.Para("${u.expense.name}: ${u.prediction!!.method.lowercase()}. ${u.prediction.assumptions.joinToString(". ")}.", true) }
    }

    private fun history(e: Expense, who: List<Participant>, all: Boolean, limit: Int?) {
        val bills = b.billsByExpense[e.id].orEmpty()
        out += Block.Heading("${e.name} history")
        val s = ExpenseIntel.stats(b, e.id) ?: run { out += Block.Para("No bills recorded yet."); return }
        val shown = if (limit != null) bills.takeLast(limit) else bills; val cols = if (who.size > 4) emptyList() else who
        val sh = { x: Bill, p: Participant -> x.shares[p.id] ?: if (x.shares.isEmpty() && p.id == e.payerId) x.amountMinor else 0 }
        if (e.provider.isNotBlank()) out += Block.Para("Provider: ${e.provider}")
        out += Block.Table("${e.name} history", listOf(Col("Bill date", 1.2f), Col("Paid on", 1.2f), Col("Paid by", 1.2f)) + (if (all && bills.any { it.usageMilli != null }) listOf(Col("Usage", 1.1f, true)) else emptyList()) + Col("Amount", 1.2f, true) + cols.map { Col("${it.name}'s share", 1.3f, true) },
            shown.map { x -> val p = b.paymentsByBill[x.id].orEmpty().filter { it.type == TxnType.EXPENSE }.sortedBy { it.date }
                listOf(t(x.billDate.short), t(p.lastOrNull()?.date?.short ?: "Unpaid"), t(p.map { b.person(it.paidById) }.distinct().joinToString().ifBlank { "–" })) +
                    (if (all && bills.any { it.usageMilli != null }) listOf(t(x.usageMilli?.let { usage(it, e.usageUnit) } ?: "–")) else emptyList()) + m(x.amountMinor) + cols.map { m(sh(x, it)) } },
            listOf(t("Total"), t(""), t("")) + (if (all && bills.any { it.usageMilli != null }) listOf(t("")) else emptyList()) + m(shown.sumOf { it.amountMinor }) + cols.map { q -> m(shown.sumOf { sh(it, q) }) })
        if (shown.size < bills.size) out += Block.Para("Showing the last ${shown.size} of ${bills.size} bills. The figures below cover all of them.", true)
        if (has(Section.CHARTS) && shown.size > 1) out += Block.Bars("${e.name} bills", shown.takeLast(24).map { it.billDate.format(java.time.format.DateTimeFormatter.ofPattern("MMM yy", java.util.Locale.ENGLISH)) to it.amountMinor })
        val p = ExpenseIntel.predictNext(b, e, today)
        out += Block.Facts(buildList {
            add((if (s.count == 1) "Total of 1 bill" else "Total of all ${s.count} bills") to m(s.total)); add("Average bill" to m(s.average)); add("Highest bill" to m(s.highest)); add("Lowest bill" to m(s.lowest))
            s.avgInterval?.let { add("Average time between bills" to t("$it days")) }
            if (p != null) {
                add("Next expected" to t(p.date.nice)); add((if (p.confidence == Confidence.CONFIRMED) "Amount" else "Estimated amount") to m(p.amount))
                if (p.low != null && p.high != null && p.low != p.high) add("Likely range" to t("${p.low.money} to ${p.high.money}"))
                val fs = Ledger.sharesFor(b, e, p.amount, p.date); cols.forEach { q -> add("${q.name}'s expected share" to m(fs[q.id] ?: 0)) }
                add("Basis" to t("${p.method} (${p.confidence.label.lowercase()}, ${p.observations} bill${if (p.observations == 1) "" else "s"})"))
            } else add("Next expected" to t("Not enough history"))
            ExpenseIntel.annualNeed(b, e)?.let { add("Suggested budget per fortnight" to m(PerPeriod(it).fortnightly)) }
        })
        if (has(Section.ASSUMPTIONS) && p != null && p.assumptions.isNotEmpty()) out += Block.Para(p.assumptions.joinToString(". ") + ".", true)
    }

    private fun incomeSpending() {
        val s = setOf(c.spaceId); val tot = Ledger.personalTotals(b, c.from, c.to, s)
        out += Block.Heading("Summary")
        out += Block.Facts(listOf("Income" to m(tot.income), "Spending (your share)" to m(tot.spending), "Left over" to m(tot.net)))
        val cats = Ledger.spendingByCategory(b, c.from, c.to, s).toList().sortedByDescending { it.second }
        out += Block.Heading("Spending by category")
        if (cats.isEmpty()) out += Block.Para("No spending in this period.")
        else out += Block.Table("Spending by category", listOf(Col("Category", 3f), Col("Amount", 1.3f, true)), cats.map { listOf(t(b.category(it.first)), m(it.second)) }, listOf(t("Total"), m(tot.spending)))
        if (has(Section.CHARTS) && cats.size > 1) out += Block.Bars("Spending by category", cats.filter { it.second > 0 }.take(10).map { b.category(it.first) to it.second })
        out += Block.Para("Transfers, household contributions and balance adjustments are not income or spending, so they are left out.", true)
    }

    private fun transactions() {
        val l = b.txns.filter { it.spaceId == c.spaceId && it.date in c.from..c.to && (it.paidById == null || it.paidById == me || it.accountId != null) }.sortedBy { it.date }
        out += Block.Heading("Transactions")
        if (l.isEmpty()) { out += Block.Para("No transactions in this period."); return }
        out += Block.Table("Transactions", listOf(Col("Date", 1.1f), Col("Description", 2.2f), Col("Category", 1.5f), Col("Account", 1.4f), Col("Type", 1.2f), Col("Amount", 1.2f, true)),
            l.map { x -> listOf(t(x.date.short), t(x.merchant.ifBlank { b.expenses.firstOrNull { it.id == x.expenseId }?.name ?: x.type.label }), t(if (x.categoryId == null) "–" else b.category(x.categoryId)), t(b.accounts.firstOrNull { it.id == x.accountId }?.name ?: "–"), t(x.type.label), m(x.amountMinor)) })
    }
}

fun usage(milli: Long, unit: String): String = java.math.BigDecimal.valueOf(milli, 3).stripTrailingZeros().toPlainString() + if (unit.isBlank()) "" else " $unit"

object Contributions {
    data class Recommendation(val owed: Long, val upcoming: Long, val credit: Long) { val total get() = maxOf(0, owed + upcoming - credit) }

    /** What [p] should put in: anything owed for paid bills, plus their share of unpaid and upcoming bills that someone else pays. */
    fun recommend(b: Books, spaceId: String, p: String, today: LocalDate, until: LocalDate, settledTo: LocalDate = today): Recommendation {
        val closing = Settlements.current(b, spaceId, settledTo).firstOrNull { it.participantId == p }?.closing ?: 0
        val up = CashFlow.upcoming(b, today, until, setOf(spaceId)).filter { it.expense.payerId != p }.sumOf { it.shares[p] ?: 0 }
        return Recommendation(maxOf(0, -closing), up, maxOf(0, closing))
    }

    fun requestText(b: Books, spaceId: String, p: String, today: LocalDate, until: LocalDate, withDetails: Boolean): String {
        val r = recommend(b, spaceId, p, today, until)
        val up = CashFlow.upcoming(b, today, until, setOf(spaceId)).filter { it.expense.payerId != p && (it.shares[p] ?: 0) > 0 }
        return buildString {
            appendLine("Hi ${b.person(p)}, here is where we're at with ${b.spaces.first { it.id == spaceId }.name}.")
            appendLine()
            if (r.owed > 0) appendLine("Owed for bills already paid: ${r.owed.money}")
            if (up.isNotEmpty()) { appendLine("Your share of what's coming up to ${until.nice}: ${r.upcoming.money}"); up.forEach { appendLine("• ${it.expense.name}, ${it.due.nice}: ${it.shares[p]!!.money}${if (it.confirmed) "" else " (estimate)"}") } }
            if (r.credit > 0) appendLine("Less your credit: ${r.credit.money}")
            appendLine("Total: ${r.total.money}")
            val d = b.self?.paymentDetails.orEmpty()
            if (withDetails && d.isNotBlank()) { appendLine(); appendLine("Pay to: $d") }
        }.trim()
    }
}

object ReportText {
    /** Quotes for CSV and defuses text a spreadsheet would run as a formula. */
    fun csvCell(c: Cell): String {
        if (c.minor != null) return Money.plain(c.minor)
        val s = if (c.text.trimStart().firstOrNull()?.let { it in "=+-@\t\r" } == true || c.text.startsWith("\t")) "'" + c.text else c.text
        return if (s.any { it in ",\"\n\r" }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    fun csv(r: Report): String = buildString {
        fun line(vararg x: Cell) = appendLine(x.joinToString(",") { csvCell(it) })
        line(Cell(r.title)); r.header.forEach { line(Cell(it.first), Cell(it.second)) }
        for (x in r.blocks) when (x) {
            is Block.Heading -> { appendLine(); line(Cell(x.text)) }
            is Block.Sub -> { appendLine(); line(Cell(x.text)) }
            is Block.Para -> line(Cell(x.text)); is Block.Callout -> line(Cell(x.text))
            is Block.Facts -> x.rows.forEach { line(Cell(it.first), it.second) }
            is Block.Table -> { line(*x.cols.map { Cell(it.title) }.toTypedArray()); x.rows.forEach { line(*it.toTypedArray()) }; x.total?.let { line(*it.toTypedArray()) } }
            is Block.Bars -> {}
        }
    }

    fun plain(r: Report): String = buildString {
        appendLine(r.title); r.header.forEach { appendLine("${it.first}: ${it.second}") }
        for (x in r.blocks) when (x) {
            is Block.Heading -> { appendLine(); appendLine(x.text.uppercase()) }
            is Block.Sub -> { appendLine(); appendLine(x.text) }
            is Block.Para -> appendLine(x.text); is Block.Callout -> appendLine(x.text)
            is Block.Facts -> x.rows.forEach { appendLine("${it.first}: ${it.second.text}") }
            is Block.Table -> (x.rows + listOfNotNull(x.total)).forEach { row -> appendLine("• " + row.map { it.text }.zip(x.cols).filter { it.first.isNotBlank() }.joinToString("  ") { (v, col) -> if (col.right && x.cols.count { it.right } > 1) "${col.title} $v" else v }) }
            is Block.Bars -> {}
        }
    }
}

/** Reads "date, amount[, usage]" bill history, tolerating headers and quoted fields. */
object BillCsv {
    data class Row(val line: Int, val date: LocalDate?, val amount: Long?, val usageMilli: Long?, val problem: String?)

    fun split(line: String): List<String> {
        val out = ArrayList<String>(); val cur = StringBuilder(); var q = false; var i = 0
        while (i < line.length) { val ch = line[i]
            if (q) { if (ch == '"') { if (line.getOrNull(i + 1) == '"') { cur.append('"'); i++ } else q = false } else cur.append(ch) }
            else when (ch) { '"' -> q = true; ',', ';', '\t' -> { out += cur.toString().trim(); cur.clear() }; else -> cur.append(ch) }
            i++ }
        return out + cur.toString().trim()
    }

    fun date(s: String): LocalDate? {
        Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").matchEntire(s.trim())?.destructured?.let { (y, mo, d) -> return runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull() }
        // Australian order: day first.
        Regex("(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4}|\\d{2})").matchEntire(s.trim())?.destructured?.let { (d, mo, y) -> return runCatching { LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), mo.toInt(), d.toInt()) }.getOrNull() }
        return null
    }

    fun parse(text: String): List<Row> = text.removePrefix("\uFEFF").lines().mapIndexedNotNull { i, l ->
        if (l.isBlank()) return@mapIndexedNotNull null
        val f = split(l); val d = date(f[0]); val a = f.getOrNull(1)?.let(Money::parse)
        if (i == 0 && d == null && a == null) return@mapIndexedNotNull null // header
        val u = f.getOrNull(2)?.replace(",", "")?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }?.movePointRight(3)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()
        Row(i + 1, d, a, u, when { d == null -> "Date not recognised"; a == null -> "Amount not recognised"; a <= 0 -> "Amount must be more than zero"; else -> null })
    }
}
