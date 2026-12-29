package com.budgethq.core

import java.time.LocalDate

/** Turns one pay into bucket amounts. */
object Allocations {
    /** [wanted] is what the rule asked for; [amount] is what the pay could cover. */
    data class Step(val bucketId: String, val amount: Long, val wanted: Long, val rule: AllocRule?) { val short get() = wanted - amount }

    /** [payday] is when the money lands: today when confirming a pay, or a later date when looking ahead to it. Uses the income's own rules if it has any for this account, otherwise the plain bucket percentages. */
    fun forPay(b: Books, income: IncomeSource, amount: Long, accountId: String, today: LocalDate, payday: LocalDate = today): List<Step> {
        val here = b.buckets.filter { it.accountId == accountId && !it.archived }; val ids = here.map { it.id }.toSet()
        val rules = b.allocRules.filter { it.incomeId == income.id && it.bucketId in ids }
        if (rules.isEmpty()) return CashFlow.allocate(amount, here).map { Step(it.bucketId, it.amount, it.amount, null) }
        return plan(amount, rules) { r -> need(b, income, r, today, payday) }
    }

    /** Rules run in order and never hand out more than the pay. Percentages are of the whole pay, not what is left of it. */
    fun plan(amount: Long, rules: List<AllocRule>, need: (AllocRule) -> Long): List<Step> {
        var left = amount; var bp = 0L; val out = ArrayList<Step>()
        for (r in rules.sortedWith(compareBy({ it.mode == AllocMode.REST }, { it.sort }))) {
            if (r.ifAtLeast != null && amount < r.ifAtLeast) { out += Step(r.bucketId, 0, 0, r); continue }
            var want = when (r.mode) {
                // Running totals, so percentages that add to 100 hand out every cent.
                AllocMode.PERCENT -> { val before = Money.mulDiv(amount, bp, 10_000); bp += r.value; Money.mulDiv(amount, bp, 10_000) - before }
                AllocMode.FIXED -> r.value
                AllocMode.REST -> left
                else -> need(r)
            }
            r.minMinor?.let { want = maxOf(want, it) }; r.maxMinor?.let { want = minOf(want, it) }
            val give = want.coerceIn(0, maxOf(0, left)); left -= give; out += Step(r.bucketId, give, maxOf(0, want), r)
        }
        return out
    }

    private fun need(b: Books, income: IncomeSource, r: AllocRule, today: LocalDate, payday: LocalDate): Long {
        val k = b.buckets.first { it.id == r.bucketId }; val bal = Ledger.bucketBalances(b)[k.id] ?: 0
        return when (r.mode) {
            AllocMode.FILL -> maxOf(0, r.value - bal)
            AllocMode.TARGET -> CashFlow.perPay(b, k, bal, today) ?: 0
            AllocMode.BILLS_DUE -> { val next = nextAfter(income, today); val funded = b.buckets.filter { !it.archived && it.expenseId != null && it.id != k.id }.map { it.expenseId }.toSet()
                // Bills due before the pay lands use up what the bucket holds now; the pay covers the ones after.
                val (before, after) = CashFlow.events(b, today, next.minusDays(1), Mode.EXPECTED).filter { it.amount < 0 && (it.expenseId == null || it.expenseId !in funded) }.partition { it.date.isBefore(payday) }
                maxOf(0, after.sumOf { -it.amount } - maxOf(0, bal - before.sumOf { -it.amount })) }
            else -> 0
        }
    }

    /** The pay after the one being received. */
    fun nextAfter(i: IncomeSource, today: LocalDate): LocalDate = if (i.oneOff) today.plusDays(14) else Recurrence.next(i.anchor, i.unit, i.every, maxOf(i.nextDate, today))
}

object Goals {
    data class Target(val amount: Long, val date: LocalDate?, /** Taken from a bill's prediction rather than typed in. */ val fromBill: Boolean = false)
    data class View(val bucket: Bucket, val balance: Long, val target: Target, val neededPerPay: Long?, val plannedPerPay: Long, val finish: LocalDate?) {
        val left get() = maxOf(0, target.amount - balance); val done get() = balance >= target.amount
        val onTrack: Boolean? get() = if (done) true else target.date?.let { d -> finish != null && !finish.isAfter(d) }
        val fraction get() = if (target.amount == 0L) 1f else (balance.toFloat() / target.amount).coerceIn(0f, 1f)
        /** The highest quarter reached: 0, 25, 50, 75 or 100. */
        val milestone get() = if (done) 100 else (fraction * 4).toInt() * 25
    }

    fun target(b: Books, k: Bucket, today: LocalDate): Target? {
        if (k.targetMinor != null) return Target(k.targetMinor, k.targetDate)
        val e = b.expenses.firstOrNull { it.id == k.expenseId && it.active } ?: return null; val me = b.self?.id
        fun mine(amount: Long, shares: Map<String, Long>) = if (e.payerId == me) amount else shares[me] ?: 0
        b.billsByExpense[e.id].orEmpty().firstOrNull { Ledger.outstanding(b, it) > 0 }?.let { x -> val left = Ledger.outstanding(b, x); return Target(if (e.payerId == me) left else Money.mulDiv(left, x.shares[me] ?: 0, x.amountMinor), x.dueDate, true) }
        val p = ExpenseIntel.predictNext(b, e, today) ?: return null
        return Target(mine(p.amount, Ledger.sharesFor(b, e, p.amount, p.date)), p.date, true)
    }

    fun all(b: Books, today: LocalDate, spaces: Set<String>? = null): List<View> {
        val bal = Ledger.bucketBalances(b); val acc = b.accounts.filter { !it.archived && (spaces == null || it.spaceId in spaces) }.map { it.id }.toSet()
        val planned = HashMap<String, Pair<Long, IncomeSource>>()
        for (i in b.incomes) if (i.active && !i.oneOff && i.participantId == b.self?.id && i.certainty != Certainty.UNCERTAIN && i.accountId != null)
            for (s in Allocations.forPay(b, i, i.amountMinor, i.accountId, today, maxOf(today, i.nextDate))) if (s.amount > 0 && s.amount > (planned[s.bucketId]?.first ?: 0)) planned[s.bucketId] = s.amount to i
        return b.buckets.filter { !it.archived && it.accountId in acc }.mapNotNull { k ->
            val t = target(b, k, today) ?: return@mapNotNull null; val v = bal[k.id] ?: 0; val left = maxOf(0, t.amount - v); val p = planned[k.id]
            val finish = if (left == 0L) today else p?.let { (per, inc) -> val n = (left + per - 1) / per
                if (n > 2_000) null else { var d = maxOf(inc.nextDate, today); repeat((n - 1).toInt()) { d = Recurrence.next(inc.anchor, inc.unit, inc.every, d) }; d } }
            View(k, v, t, CashFlow.perPay(b, k, v, today), p?.first ?: 0, finish)
        }.sortedWith(compareBy({ it.done }, { it.bucket.priority == 0 }, { it.bucket.priority }, { it.target.date ?: LocalDate.MAX }, { it.bucket.name }))
    }

    /** Bills at least two months apart with no fund yet: the ones that hurt when they land. */
    fun sinkingFundIdeas(b: Books, today: LocalDate, spaces: Set<String>? = null): List<Pair<Expense, Prediction>> { val have = b.buckets.filter { !it.archived }.mapNotNull { it.expenseId }.toSet()
        return b.expenses.filter { it.active && it.payerId == b.self?.id && it.id !in have && (spaces == null || it.spaceId in spaces) }.mapNotNull { e ->
            val p = ExpenseIntel.predictNext(b, e, today) ?: return@mapNotNull null; val a = ExpenseIntel.annualNeed(b, e) ?: return@mapNotNull null
            if (a > 0 && a <= p.amount * 6 + p.amount / 2 && p.date.isAfter(today)) e to p else null
        }.sortedByDescending { it.second.amount } }
}

/** Starting points for a budget. Every amount can be changed before anything is saved. */
enum class Method(val label: String, val about: String) {
    THREE("Barefoot-inspired", "60% daily expenses, 10% splurge, 10% smile, 20% debt or wealth."),
    FIFTY("50/30/20", "Half for needs, 30% for wants, 20% for savings and debt."),
    PERCENT("Your own percentages", "Split each pay by percentages you choose."),
    ZERO("Zero-based", "Give every dollar a job: bills, each budget, then whatever is left."),
    ENVELOPE("Envelopes", "A bucket for each budget category. When it's empty, stop."),
    PAYDAY("Payday to payday", "Hold enough for bills due before your next pay. The rest is yours until then."),
    ALLOWANCE("Fixed allowance", "Cover bills, take a set allowance, save everything else."),
    SURVIVAL("Bare essentials", "For tight times: essential bills and essentials only. Everything else is held back."),
}

object Methods {
    data class Part(val name: String, val kind: BucketKind, val mode: AllocMode, val value: Long)
    /** Per pay, and only the part this income would carry when you have more than one. */
    data class Commitments(val bills: Long, val essentialBills: Long, val debts: Long, val budgets: List<Pair<Category, Long>>) { val budgeted get() = budgets.sumOf { it.second } }

    fun commitments(b: Books, i: IncomeSource, today: LocalDate): Commitments {
        val me = b.self?.id; val year = Recurrence.annualise(i.amountMinor, i.unit, i.every).coerceAtLeast(1)
        val total = b.incomes.filter { it.active && !it.oneOff && it.participantId == me && it.certainty != Certainty.UNCERTAIN }.sumOf { Recurrence.annualise(it.amountMinor, it.unit, it.every) }.coerceAtLeast(year)
        // annual cost × this pay ÷ all annual income
        fun per(annual: Long) = Money.mulDiv(annual, i.amountMinor, total)
        val need = b.expenses.filter { it.active }.mapNotNull { e -> ExpenseIntel.annualNeed(b, e)?.let { a -> e to (Ledger.sharesFor(b, e, a, today)[me] ?: 0) } }
        return Commitments(per(need.sumOf { it.second }), per(need.filter { it.first.essential }.sumOf { it.second }),
            per(b.debts.filter { it.inForecast && Debts.owed(b, it.accountId) > 0 }.sumOf { Recurrence.annualise(it.repaymentMinor + it.extraMinor, it.unit, it.every) }),
            b.budgets.groupBy { it.categoryId }.mapNotNull { (c, l) -> b.categories.firstOrNull { it.id == c }?.let { it to per(l.sumOf { x -> Recurrence.annualise(x.amountMinor, x.unit, x.every) }) } }.sortedBy { it.first.name })
    }

    fun parts(m: Method, c: Commitments): List<Part> {
        fun pct(n: String, k: BucketKind, p: Int) = Part(n, k, AllocMode.PERCENT, p * 100L)
        fun fix(n: String, k: BucketKind, v: Long) = Part(n, k, AllocMode.FIXED, v)
        val bills = fix("Bills", BucketKind.BILLS, c.bills + c.debts)
        return when (m) {
            Method.THREE -> listOf(pct("Daily expenses", BucketKind.BILLS, 60), pct("Splurge", BucketKind.SPENDING, 10), pct("Smile", BucketKind.RESERVED, 10), pct("Debt or wealth", BucketKind.RESERVED, 20))
            Method.FIFTY -> listOf(pct("Needs", BucketKind.BILLS, 50), pct("Wants", BucketKind.SPENDING, 30), pct("Savings and debt", BucketKind.RESERVED, 20))
            Method.PERCENT -> listOf(pct("Bills", BucketKind.BILLS, 50), pct("Everyday", BucketKind.SPENDING, 30), pct("Savings", BucketKind.RESERVED, 10), pct("Extra repayments", BucketKind.RESERVED, 10))
            Method.ZERO -> listOf(bills) + c.budgets.map { fix(it.first.name, BucketKind.SPENDING, it.second) } + Part("Still to assign", BucketKind.SPENDING, AllocMode.REST, 0)
            Method.ENVELOPE -> c.budgets.map { fix(it.first.name, BucketKind.SPENDING, it.second) }.ifEmpty { listOf("Groceries", "Fuel", "Going out").map { fix(it, BucketKind.SPENDING, 0) } }
            Method.PAYDAY -> listOf(Part("Bills before next pay", BucketKind.BILLS, AllocMode.BILLS_DUE, 0), Part("Until next pay", BucketKind.SPENDING, AllocMode.REST, 0))
            Method.ALLOWANCE -> listOf(bills, fix("Allowance", BucketKind.SPENDING, 0), Part("Savings", BucketKind.RESERVED, AllocMode.REST, 0))
            Method.SURVIVAL -> listOf(fix("Essential bills", BucketKind.BILLS, c.essentialBills + c.debts), fix("Essentials", BucketKind.SPENDING, c.budgets.filter { it.first.essential }.sumOf { it.second }), Part("Held back", BucketKind.RESERVED, AllocMode.REST, 0))
        }
    }

    /** What each part would get from one pay. BILLS_DUE uses [due], the bills actually expected before the next one. */
    fun preview(amount: Long, parts: List<Part>, due: Long): List<Allocations.Step> =
        Allocations.plan(amount, parts.mapIndexed { n, p -> AllocRule("$n", "", "$n", p.mode, p.value, sort = n) }) { due }.sortedBy { it.bucketId.toInt() }

    fun billsBeforeNextPay(b: Books, i: IncomeSource, today: LocalDate) = CashFlow.events(b, today, Allocations.nextAfter(i, today).minusDays(1), Mode.EXPECTED).filter { it.amount < 0 && !it.date.isBefore(maxOf(today, i.nextDate)) }.sumOf { -it.amount }
}

/** Everything with a date on it, for the calendar. */
object Agenda {
    enum class Kind(val label: String) { PAY("Pay"), BILL("Bills"), ESTIMATE("Estimates"), DEBT("Repayments"), GOAL("Goals"), REMINDER("Reminders"), DONE("Already happened") }
    /** [amount] is signed from the money's point of view and null when there isn't one. [ref] is the record to open. */
    data class Item(val date: LocalDate, val title: String, val kind: Kind, val amount: Long?, val ref: String, val note: String = "", val personId: String? = null, val accountId: String? = null)

    fun items(b: Books, today: LocalDate, from: LocalDate, to: LocalDate, spaces: Set<String>? = null): List<Item> {
        val out = ArrayList<Item>(); val me = b.self?.id; fun inSpace(id: String) = spaces == null || id in spaces
        fun inRange(d: LocalDate) = !d.isBefore(from) && !d.isAfter(to)
        val bal = Ledger.balances(b)
        if (!to.isBefore(today) || b.bills.isNotEmpty()) for (u in CashFlow.upcoming(b, today, maxOf(to, today), spaces)) if (inRange(u.due))
            out += Item(u.due, u.expense.name, if (u.confirmed) Kind.BILL else Kind.ESTIMATE, -u.amount, "expense/${u.expense.id}", if (u.overdue(today)) "Overdue" else if (u.confirmed) (if (u.bill != null) "Unpaid bill" else "Scheduled") else "Estimate", u.expense.payerId, u.expense.accountId)
        for (i in b.incomes) if (inSpace(i.spaceId)) for (d in CashFlow.paydays(b, i, to)) if (inRange(d)) out += Item(d, i.name, Kind.PAY, i.amountMinor, if (i.participantId == me) "receive/${i.id}" else "incomes", i.certainty.label, i.participantId, i.accountId)
        for (x in b.debts) { val a = b.accounts.firstOrNull { it.id == x.accountId && !it.archived && inSpace(it.spaceId) } ?: continue
            for (r in Debts.rows(Debts.owed(b, a.id, bal), Debts.terms(x), today).takeWhile { !it.date.isAfter(to) }) if (inRange(r.date)) out += Item(r.date, a.name, Kind.DEBT, -r.payment, "debt/${a.id}", "Repayment", me, x.payFromId) }
        for (g in Goals.all(b, today, spaces)) if (!g.target.fromBill && g.target.date != null && !g.done && inRange(g.target.date)) out += Item(g.target.date, g.bucket.name, Kind.GOAL, null, "goalform?id=${g.bucket.id}", "Goal date", me, g.bucket.accountId)
        for (r in b.reminders) if (!r.done) for (d in ReminderDates.dates(r, to)) if (inRange(d)) out += Item(d, r.title, Kind.REMINDER, null, "reminderform?id=${r.id}", r.notes)
        for (t in b.txns) if (inRange(t.date) && inSpace(t.spaceId)) {
            val name = t.merchant.ifBlank { b.expenses.firstOrNull { it.id == t.expenseId }?.name ?: t.type.label }
            when { t.type == TxnType.INCOME -> out += Item(t.date, name, Kind.DONE, t.amountMinor, "txn?type=&id=${t.id}", "Received", t.paidById, t.accountId)
                t.billId != null && t.type == TxnType.EXPENSE -> out += Item(t.date, name, Kind.DONE, -t.amountMinor, "txn?type=&id=${t.id}", "Bill paid", t.paidById, t.accountId)
                t.type == TxnType.TRANSFER && b.debts.any { it.accountId == t.toAccountId } -> out += Item(t.date, b.accounts.firstOrNull { it.id == t.toAccountId }?.name ?: name, Kind.DONE, -t.amountMinor, "txn?type=&id=${t.id}", "Repayment made", t.paidById, t.accountId)
                t.type == TxnType.SETTLEMENT -> out += Item(t.date, "${b.person(t.paidById)} paid ${b.person(t.toParticipantId)}", Kind.DONE, if (t.toParticipantId == me) t.amountMinor else -t.amountMinor, "txn?type=&id=${t.id}", "Contribution", t.paidById, t.accountId) }
        }
        return out.sortedWith(compareBy({ it.date }, { it.kind }, { it.title }))
    }
}

/** Reminders you write yourself. */
object ReminderDates {
    fun dates(r: Reminder, to: LocalDate): List<LocalDate> = if (r.unit == null) listOf(r.date).filter { !it.isAfter(to) } else Recurrence.between(r.date, r.unit, r.every, r.date, to)
    /** Ticking off a repeating reminder moves it to the next date after today. */
    fun tick(r: Reminder, today: LocalDate): Reminder = if (r.unit == null) r.copy(done = true) else r.copy(date = Recurrence.next(r.date, r.unit, r.every, maxOf(today, r.date)))
}
