package com.budgethq.core

import java.time.LocalDate

enum class Mode(val label: String) { CONSERVATIVE("Conservative"), EXPECTED("Expected"), OPTIMISTIC("Optimistic") }
enum class EventKind(val label: String) { UNPAID_BILL("Unpaid bill"), CONFIRMED("Confirmed"), ESTIMATED("Estimated"), DEBT("Debt repayment"), INCOME("Income"), UNCERTAIN_INCOME("Uncertain income") }

/** One future money event. Amount is signed. An actual bill and its prediction can never both appear. */
data class FlowEvent(val date: LocalDate, val label: String, val amount: Long, val kind: EventKind, val refId: String, val dueDate: LocalDate = date, val confidence: Confidence? = null, val expenseId: String? = null)

data class Upcoming(
    val expense: Expense, val bill: Bill?, val prediction: Prediction?, val due: LocalDate, val amount: Long,
    val high: Long, val low: Long, val shares: Map<String, Long>,
) {
    val confirmed get() = bill != null || prediction?.confidence == Confidence.CONFIRMED
    /** Only something actually owed can be overdue. An estimate whose date has passed is just late to arrive. */
    fun overdue(today: LocalDate) = confirmed && due.isBefore(today)
}

data class DayPoint(val date: LocalDate, val balance: Long)

data class SafeToSpend(
    val amount: Long, val mode: Mode, val until: LocalDate, val liquid: Long, val buffer: Long, val reserved: Long, val billsBuckets: Long,
    val events: List<FlowEvent>, val tightest: LocalDate, val shortfallOn: LocalDate?,
    val obligations: Long, val income: Long, /** Bills-bucket money still unused on the tightest day. */ val unusedBills: Long,
    /** Costs and income up to the tightest day: liquid + tightIncome − tightCosts − reserved − buffer − unusedBills = amount. */
    val tightCosts: Long, val tightIncome: Long,
)

object CashFlow {
    /** All unpaid actual bills plus predicted ones up to [until]. The single source for bill lists, forecasts and reports. */
    fun upcoming(b: Books, today: LocalDate, until: LocalDate, spaces: Set<String>? = null): List<Upcoming> {
        val out = ArrayList<Upcoming>()
        for (e in b.expenses) {
            if (spaces != null && e.spaceId !in spaces) continue
            for (bill in b.billsByExpense[e.id].orEmpty()) {
                val left = Ledger.outstanding(b, bill); if (left == 0L || bill.dueDate.isAfter(until)) continue
                val paid = Ledger.paid(b, bill.id)
                out += Upcoming(e, bill, null, bill.dueDate, left, left, left, Splitter.paymentShares(bill.shares.ifEmpty { mapOf(e.payerId to bill.amountMinor) }, bill.amountMinor, paid, left, e.payerId))
            }
            for (d in ExpenseIntel.upcomingDates(b, e, today, until)) {
                val p = ExpenseIntel.predict(b, e, d) ?: continue
                val recentMax = b.billsByExpense[e.id].orEmpty().takeLast(6).maxOfOrNull { it.amountMinor } ?: p.amount
                out += Upcoming(e, null, p, d, p.amount, maxOf(p.amount, p.high ?: recentMax), minOf(p.amount, p.low ?: p.amount), Ledger.sharesFor(b, e, p.amount, d))
            }
        }
        return out.sortedWith(compareBy({ it.due }, { it.expense.name }))
    }

    fun paydays(b: Books, i: IncomeSource, until: LocalDate): List<LocalDate> {
        if (!i.active) return emptyList()
        if (i.oneOff) return listOf(i.nextDate).filter { !it.isAfter(until) }
        val out = ArrayList<LocalDate>(); var d = i.nextDate
        while (!d.isAfter(until)) { out += d; d = Recurrence.next(i.anchor, i.unit, i.every, d) }
        return out
    }

    fun nextPayday(b: Books, today: LocalDate, spaces: Set<String>? = null): Pair<LocalDate, IncomeSource>? = b.incomes
        .filter { it.active && it.participantId == b.self?.id && it.certainty != Certainty.UNCERTAIN && (spaces == null || it.spaceId in spaces) }
        .map { it.nextDate to it }.filter { !it.first.isBefore(today) }.minByOrNull { it.first }

    /** Future events from your point of view. Late events are treated as happening today. */
    fun events(b: Books, today: LocalDate, until: LocalDate, mode: Mode, spaces: Set<String>? = null): List<FlowEvent> {
        val me = b.self?.id; val out = ArrayList<FlowEvent>()
        for (u in upcoming(b, today, until, spaces)) {
            val full = when (mode) { Mode.CONSERVATIVE -> u.high; Mode.EXPECTED -> u.amount; Mode.OPTIMISTIC -> u.low }
            // If you pay the provider you need the whole amount on the day; if someone else pays, you need your share.
            val mine = if (u.expense.payerId == me) full else if (u.amount == 0L) 0 else Money.mulDiv(full, u.shares[me] ?: 0, u.amount)
            if (mine > 0) out += FlowEvent(maxOf(u.due, today), u.expense.name, -mine,
                if (u.bill != null) EventKind.UNPAID_BILL else if (u.confirmed) EventKind.CONFIRMED else EventKind.ESTIMATED, u.bill?.id ?: u.expense.id, u.due, u.prediction?.confidence, u.expense.id)
        }
        for (x in b.debts) if (x.inForecast) {
            val a = b.accounts.firstOrNull { it.id == x.accountId && !it.archived } ?: continue; if (spaces != null && a.spaceId !in spaces) continue
            for (r in Debts.repayments(b, x, today, until)) out += FlowEvent(maxOf(r.date, today), a.name, -r.payment, EventKind.DEBT, x.accountId, r.date)
        }
        for (i in b.incomes) {
            if (i.participantId != me || (spaces != null && i.spaceId !in spaces)) continue
            val counted = when (mode) {
                Mode.CONSERVATIVE -> i.certainty == Certainty.CONFIRMED
                Mode.EXPECTED -> i.certainty <= Certainty.EXPECTED
                Mode.OPTIMISTIC -> i.certainty <= Certainty.ESTIMATED
            }
            // Pay that is past its date but not confirmed as received is not money you have.
            for (d in paydays(b, i, until)) if (!d.isBefore(today)) out += FlowEvent(d, i.name, if (counted) i.amountMinor else 0, if (counted) EventKind.INCOME else EventKind.UNCERTAIN_INCOME, i.id, d)
        }
        return out.sortedWith(compareBy({ it.date }, { it.amount }, { it.label })) // costs before income on the same day
    }

    fun spendableAccounts(b: Books, spaces: Set<String>? = null) = b.accounts.filter { !it.archived && it.inSafeToSpend && !it.type.liability && (spaces == null || it.spaceId in spaces) }

    /** Projected balance at the end of each day. */
    fun project(b: Books, today: LocalDate, until: LocalDate, mode: Mode, spaces: Set<String>? = null): List<DayPoint> {
        val bal = Ledger.balances(b); var run = spendableAccounts(b, spaces).sumOf { bal[it.id] ?: 0 }
        val byDay = events(b, today, until, mode, spaces).groupBy { it.date }
        return generateSequence(today) { it.plusDays(1) }.takeWhile { !it.isAfter(until) }.map { d -> run += byDay[d].orEmpty().sumOf { it.amount }; DayPoint(d, run) }.toList()
    }

    /**
     * The most you could spend today without any day up to [until] dropping below your buffer and reserves.
     *
     * For each point in time: money in spendable accounts + income so far − costs so far − reserved buckets − buffer
     * − bills-bucket money not yet used by those costs. The lowest point is the answer. Bills buckets and the bills they
     * cover are therefore never both deducted, and later income never pays an earlier bill. A sinking fund linked to one
     * bill only ever covers that bill, so money saved for the car insurance is not treated as covering the rent.
     */
    fun safeToSpend(b: Books, today: LocalDate, until: LocalDate, mode: Mode, buffer: Long, spaces: Set<String>? = null): SafeToSpend {
        val bal = Ledger.balances(b); val bb = Ledger.bucketBalances(b); val acc = spendableAccounts(b, spaces)
        val liquid = acc.sumOf { bal[it.id] ?: 0 }; val ids = acc.map { it.id }.toSet()
        val live = b.buckets.filter { !it.archived && it.accountId in ids }.map { it to maxOf(0L, bb[it.id] ?: 0) }
        val reserved = live.filter { it.first.kind == BucketKind.RESERVED }.sumOf { it.second }
        val known = b.expenses.map { it.id }.toSet()
        val (linked, general) = live.filter { it.first.kind == BucketKind.BILLS }.partition { it.first.expenseId in known }
        val funds = linked.groupBy({ it.first.expenseId!! }, { it.second }).mapValues { it.value.sum() }; val pool = general.sumOf { it.second }
        val ev = events(b, today, until, mode, spaces)
        var out = 0L; var inc = 0L; val used = HashMap<String, Long>()
        fun unused(): Long { val covered = funds.entries.sumOf { minOf(it.value, used[it.key] ?: 0) }; return (funds.values.sum() - covered) + maxOf(0, pool - (out - covered)) }
        var min = Long.MAX_VALUE; var tight = today; var short: LocalDate? = null; var tu = 0L; var tc = 0L; var ti = 0L
        fun check(d: LocalDate) {
            val u = unused(); val v = liquid + inc - out - reserved - buffer - u
            if (v < min) { min = v; tight = d; tu = u; tc = out; ti = inc }
            if (v < 0 && short == null) short = d
        }
        check(today)
        for (e in ev) { if (e.amount < 0) { out -= e.amount; e.expenseId?.let { used.merge(it, -e.amount, Long::plus) } } else inc += e.amount; check(e.date) }
        return SafeToSpend(min, mode, until, liquid, buffer, reserved, pool + funds.values.sum(), ev, tight, short, out, inc, tu, tc, ti)
    }

    data class Allocation(val bucketId: String, val amount: Long)

    /** Splits [amount] across buckets by percentage. Whatever isn't covered stays unallocated. */
    fun allocate(amount: Long, buckets: List<Bucket>): List<Allocation> {
        val p = buckets.filter { it.percentBp > 0 && !it.archived }; val total = p.sumOf { it.percentBp }
        if (p.isEmpty()) return emptyList()
        require(total <= 10_000) { "Bucket percentages add up to more than 100%" }
        val w = p.associate { it.id to it.percentBp.toLong() } + if (total < 10_000) mapOf("~rest" to (10_000L - total)) else emptyMap()
        val s = Splitter.byWeight(amount, w)
        return p.map { Allocation(it.id, s[it.id] ?: 0) }
    }

    /** Amount needed per pay to reach a bucket target by its date. A sinking fund follows its bill's next prediction. */
    fun perPay(b: Books, bucket: Bucket, balance: Long, today: LocalDate): Long? {
        val t = Goals.target(b, bucket, today) ?: return null
        val left = t.amount - balance; if (left <= 0) return 0
        val by = t.date ?: return null; val pay = nextPayday(b, today)?.second ?: return null
        val n = paydays(b, pay, by).count { !it.isBefore(today) }
        return if (n == 0) left else (left + n - 1) / n
    }
}
