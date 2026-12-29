package com.budgethq.core

import java.time.LocalDate

/** Balances and totals. Every screen and report uses these functions; nothing else adds up money. */
object Ledger {
    /** Effect of one transaction on one account. */
    fun effect(t: Txn, accountId: String, selfId: String?): Long {
        var v = 0L
        if (t.accountId == accountId) v += when (t.type) {
            TxnType.INCOME, TxnType.REFUND, TxnType.ADJUSTMENT_UP -> t.amountMinor
            TxnType.EXPENSE, TxnType.TRANSFER, TxnType.ADJUSTMENT_DOWN -> -t.amountMinor
            TxnType.SETTLEMENT -> if (t.toParticipantId == selfId) t.amountMinor else -t.amountMinor
        }
        if (t.type == TxnType.TRANSFER && t.toAccountId == accountId) v += t.amountMinor
        return v
    }

    fun balances(b: Books, asOf: LocalDate = LocalDate.MAX): Map<String, Long> {
        val out = b.accounts.associateTo(HashMap()) { it.id to it.openingMinor }
        // The opening balance already includes anything that happened before its date.
        val opened = b.accounts.associate { it.id to it.openingDate }
        for (t in b.txns) {
            if (t.date.isAfter(asOf)) continue
            for (a in setOfNotNull(t.accountId, t.toAccountId)) if (opened[a]?.isAfter(t.date) == false) out.merge(a, effect(t, a, b.self?.id), Long::plus)
        }
        return out
    }

    /** Virtual bucket balance: money moved in, less spending charged to it. */
    fun bucketBalances(b: Books): Map<String, Long> {
        val out = b.buckets.associateTo(HashMap()) { it.id to 0L }
        b.moves.forEach { out.merge(it.bucketId, it.amountMinor, Long::plus) }
        b.txns.forEach { t -> if (t.bucketId != null) when (t.type) {
            TxnType.EXPENSE -> out.merge(t.bucketId, -t.amountMinor, Long::plus)
            TxnType.REFUND -> out.merge(t.bucketId, t.amountMinor, Long::plus)
            else -> {}
        } }
        return out
    }

    /** Bank balance not yet given a job. Negative means the buckets promise more than the account holds. */
    fun unallocated(b: Books, accountId: String, balances: Map<String, Long>, buckets: Map<String, Long>): Long =
        (balances[accountId] ?: 0) - b.buckets.filter { it.accountId == accountId && !it.archived }.sumOf { buckets[it.id] ?: 0 }

    data class Totals(val income: Long, val spending: Long) { val net get() = income - spending }

    /**
     * Your own income and spending. Transfers, settlements and adjustments are neither. For a shared cost only your
     * share counts, whoever paid, so a housemate paying you back never looks like income.
     */
    fun personalTotals(b: Books, from: LocalDate, to: LocalDate, spaceIds: Set<String>? = null): Totals {
        val me = b.self?.id; var inc = 0L; var out = 0L
        for (t in b.txns) if (inRange(t, from, to, spaceIds)) when (t.type) {
            TxnType.INCOME -> if (t.paidById == null || t.paidById == me) inc += t.amountMinor
            TxnType.EXPENSE -> out += shareOf(t, me)
            TxnType.REFUND -> out -= shareOf(t, me)
            else -> {}
        }
        return Totals(inc, out)
    }

    fun shareOf(t: Txn, participantId: String?): Long =
        if (t.shares.isEmpty()) (if (t.paidById == null || t.paidById == participantId) t.amountMinor else 0) else t.shares[participantId] ?: 0

    private fun inRange(t: Txn, from: LocalDate, to: LocalDate, spaces: Set<String>?) =
        !t.date.isBefore(from) && !t.date.isAfter(to) && (spaces == null || t.spaceId in spaces)

    fun spendingByCategory(b: Books, from: LocalDate, to: LocalDate, spaceIds: Set<String>? = null): Map<String?, Long> {
        val out = HashMap<String?, Long>()
        for (t in b.txns) if (inRange(t, from, to, spaceIds)) when (t.type) {
            TxnType.EXPENSE -> out[t.categoryId] = (out[t.categoryId] ?: 0) + shareOf(t, b.self?.id)
            TxnType.REFUND -> out[t.categoryId] = (out[t.categoryId] ?: 0) - shareOf(t, b.self?.id)
            else -> {}
        }
        return out.filterValues { it != 0L }
    }

    data class BudgetStatus(val line: BudgetLine, val from: LocalDate, val to: LocalDate, val spent: Long, val carried: Long = 0) { val available get() = line.amountMinor + carried; val left get() = available - spent }

    fun budgetStatus(b: Books, line: BudgetLine, today: LocalDate): BudgetStatus {
        val (f, t) = Recurrence.period(line.anchor, line.unit, line.every, today)
        fun spent(x: LocalDate, y: LocalDate) = spendingByCategory(b, x, y, setOf(line.spaceId))[line.categoryId] ?: 0
        var carried = 0L
        line.rolloverFrom?.takeIf { it.isBefore(f) }?.let { since ->
            // Everything budgeted in the finished periods, less everything spent in them.
            var n = 0L; var at = Recurrence.period(line.anchor, line.unit, line.every, since).first; val start = at
            while (at.isBefore(f)) { n++; at = Recurrence.period(line.anchor, line.unit, line.every, at).second.plusDays(1) }
            carried = line.amountMinor * n - spent(start, f.minusDays(1))
        }
        return BudgetStatus(line, f, t, spent(f, t), carried)
    }

    fun paid(b: Books, billId: String): Long = b.paymentsByBill[billId].orEmpty().sumOf { if (it.type == TxnType.REFUND) -it.amountMinor else it.amountMinor }
    fun outstanding(b: Books, bill: Bill): Long = maxOf(0, bill.amountMinor - paid(b, bill.id))

    /** Net income per participant per year, for income-proportional splitting. Uncertain and one-off income is left out. */
    fun annualIncome(b: Books): Map<String, Long> = b.incomes.filter { it.active && !it.oneOff && it.certainty != Certainty.UNCERTAIN }
        .groupBy { it.participantId }.mapValues { (_, l) -> l.sumOf { Recurrence.annualise(it.amountMinor, it.unit, it.every) } }

    fun ruleAt(b: Books, expenseId: String, date: LocalDate): SplitRule? {
        val rules = b.rules.filter { it.expenseId == expenseId }.sortedWith(compareBy({ it.effectiveFrom }, { it.createdAt }))
        return rules.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: rules.firstOrNull()
    }

    fun sharesFor(b: Books, e: Expense, amount: Long, date: LocalDate): Map<String, Long> {
        val r = ruleAt(b, e.id, date)
        return Splitter.shares(amount, r?.mode ?: SplitMode.PERSONAL, r?.weights ?: emptyMap(), e.payerId, b.membersOf(e.spaceId).map { it.id }, annualIncome(b))
    }
}

/** Who owes whom, worked out only from money that has actually been paid. */
object Settlements {
    data class Position(
        val participantId: String, val opening: Long, val share: Long, val paid: Long, val sent: Long, val received: Long,
    ) {
        /** Positive: the household owes them. Negative: they owe. */
        val closing get() = opening + paid - share + sent - received
    }
    data class Owes(val from: String, val to: String, val amount: Long)

    private fun delta(t: Txn, p: String): LongArray { // share, paid, sent, received
        val d = LongArray(4); val sign = if (t.type == TxnType.REFUND) -1 else 1
        when (t.type) {
            TxnType.EXPENSE, TxnType.REFUND -> if (isShared(t)) { d[0] = sign * (t.shares[p] ?: 0); if (t.paidById == p) d[1] = sign * t.amountMinor }
            TxnType.SETTLEMENT -> { if (t.paidById == p) d[2] = t.amountMinor; if (t.toParticipantId == p) d[3] = t.amountMinor }
            else -> {}
        }
        return d
    }

    fun isShared(t: Txn) = t.shares.isNotEmpty() && t.shares.keys != setOf(t.paidById)

    fun positions(b: Books, spaceId: String, from: LocalDate, to: LocalDate): List<Position> {
        val tx = b.txns.filter { it.spaceId == spaceId && !it.date.isAfter(to) }
        // Include anyone with history here, even if they have since left the household.
        val ids = (b.membersOf(spaceId).map { it.id } + tx.flatMap { t -> if (t.type == TxnType.SETTLEMENT) listOfNotNull(t.paidById, t.toParticipantId) else if (isShared(t)) t.shares.keys + listOfNotNull(t.paidById) else emptyList() }).distinct()
        return ids.map { p ->
            var open = 0L; val s = LongArray(4)
            for (t in tx) { val d = delta(t, p); if (t.date.isBefore(from)) open += d[1] - d[0] + d[2] - d[3] else for (i in 0..3) s[i] += d[i] }
            Position(p, open, s[0], s[1], s[2], s[3])
        }
    }

    fun current(b: Books, spaceId: String, asOf: LocalDate) = positions(b, spaceId, LocalDate.MIN, asOf)

    /** Fewest practical transfers: largest debtor pays largest creditor until everyone is square. */
    fun whoOwesWhom(positions: List<Position>): List<Owes> {
        val order = compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first }
        var debt = positions.filter { it.closing < 0 }.map { it.participantId to -it.closing }.sortedWith(order)
        var cred = positions.filter { it.closing > 0 }.map { it.participantId to it.closing }.sortedWith(order)
        val out = ArrayList<Owes>()
        while (debt.isNotEmpty() && cred.isNotEmpty()) {
            val (d, dv) = debt.first(); val (c, cv) = cred.first(); val x = minOf(dv, cv)
            out += Owes(d, c, x)
            debt = (debt.drop(1) + listOf(d to dv - x).filter { it.second > 0 }).sortedWith(order)
            cred = (cred.drop(1) + listOf(c to cv - x).filter { it.second > 0 }).sortedWith(order)
        }
        return out
    }
}
