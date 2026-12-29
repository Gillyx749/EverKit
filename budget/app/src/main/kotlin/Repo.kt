package com.budgethq.app

import androidx.room.withTransaction
import com.budgethq.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import java.time.LocalDate

data class Payment(val amount: Long, val date: LocalDate, val payerId: String, val accountId: String?, val bucketId: String? = null, /** The others already paid their share back. */ val settled: Boolean = false)
data class NewBill(val billDate: LocalDate, val dueDate: LocalDate, val amount: Long, val usageMilli: Long? = null, val notes: String = "")

interface BudgetRepository {
    val books: Flow<Books>
    suspend fun current(): Books
    suspend fun setUp(name: String, account: Account?, income: ((String, String, String?) -> IncomeSource)?, partner: String?, space: Space)
    suspend fun saveSpace(v: Space, memberIds: List<String>); suspend fun saveParticipant(v: Participant); suspend fun saveAccount(v: Account); suspend fun saveCategory(v: Category)
    suspend fun saveIncome(v: IncomeSource); suspend fun deleteIncome(v: IncomeSource); suspend fun saveBucket(v: Bucket); suspend fun moveBucket(v: List<BucketMove>)
    suspend fun saveBudget(v: BudgetLine); suspend fun deleteBudget(id: String)
    suspend fun saveExpense(v: Expense, mode: SplitMode, weights: Map<String, Long>, from: LocalDate); suspend fun deleteExpense(v: Expense)
    suspend fun saveTxn(v: Txn); suspend fun deleteTxn(v: Txn)
    suspend fun addBill(expenseId: String, bill: NewBill, payment: Payment?): Bill
    suspend fun editBill(v: Bill); suspend fun deleteBill(v: Bill): List<Txn>; suspend fun restoreBill(v: Bill, payments: List<Txn>)
    suspend fun payBill(billId: String, p: Payment)
    suspend fun receivePay(source: IncomeSource, amount: Long, date: LocalDate, accountId: String, moves: List<CashFlow.Allocation>)
    suspend fun importBills(expenseId: String, rows: List<BillCsv.Row>, payerId: String, settled: Boolean): Int
    suspend fun acceptRecurring(r: ExpenseIntel.Recurring): Expense
    suspend fun saveReport(v: ReportSnapshot); suspend fun reports(): List<SnapshotInfo>; suspend fun report(id: String): ReportSnapshot?; suspend fun deleteReport(id: String)
    suspend fun audits(): List<Audit>
    suspend fun setRules(incomeId: String, rules: List<AllocRule>)
    /** Creates any missing buckets, then replaces this income's rules. Existing buckets keep their balances. */
    suspend fun applyMethod(income: IncomeSource, accountId: String, parts: List<Methods.Part>)
    suspend fun saveDebt(v: Debt); suspend fun deleteDebt(id: String); suspend fun orderDebts(ids: List<String>)
    suspend fun repayDebt(v: Debt, spaceId: String, amount: Long, interest: Long, fees: Long, date: LocalDate, fromId: String?, countsAsDue: Boolean)
    suspend fun saveReminder(v: Reminder); suspend fun deleteReminder(id: String)
    suspend fun saveCalc(v: SavedCalc); suspend fun deleteCalc(id: String)
}

/** Every method that touches more than one record runs in a single database transaction. */
class RoomRepository(private val db: BudgetDb) : BudgetRepository {
    private val d = db.dao()
    override val books: Flow<Books> = db.invalidationTracker.createFlow(*BOOK_TABLES).conflate().map { current() }.flowOn(Dispatchers.IO)

    override suspend fun current(): Books = db.withTransaction {
        Books(d.spaces(), d.participants(), d.members(), d.accounts(), d.categories(), d.incomes(), d.expenses(), d.rules(), d.bills(), d.txns(), d.buckets(), d.moves(), d.budgets(), d.allocRules(), d.debts(), d.reminders(), d.savedCalcs())
    }

    private suspend fun audit(action: String, entity: String, id: String, before: Any? = null) = d.audit(Audit(action = action, entity = entity, entityId = id, before = before?.toString().orEmpty()))

    override suspend fun setUp(name: String, account: Account?, income: ((String, String, String?) -> IncomeSource)?, partner: String?, space: Space) = db.withTransaction {
        val me = Participant(name = name, isSelf = true); d.participant(me); d.space(space); d.member(SpaceMember(space.id, me.id))
        if (!partner.isNullOrBlank()) { val p = Participant(name = partner); d.participant(p); d.member(SpaceMember(space.id, p.id)) }
        account?.let { d.account(it.copy(spaceId = space.id)) }
        income?.let { d.income(it(space.id, me.id, account?.id)) }
        for ((n, e) in listOf("Housing" to true, "Utilities" to true, "Groceries" to true, "Fuel and transport" to true, "Insurance" to true, "Health" to true, "Phone and internet" to true,
            "Subscriptions" to false, "Eating out" to false, "Personal" to false, "Gifts" to false, "Pets" to true, "Household" to true, "Entertainment" to false, "Holidays" to false)) d.category(Category(name = n, essential = e))
        for (n in listOf("Salary", "Other income")) d.category(Category(name = n, income = true))
    }

    override suspend fun saveSpace(v: Space, memberIds: List<String>) = db.withTransaction { d.space(v); memberIds.forEach { d.member(SpaceMember(v.id, it)) } }
    override suspend fun saveParticipant(v: Participant) = d.participant(v)
    override suspend fun saveAccount(v: Account) = db.withTransaction { d.accounts().firstOrNull { it.id == v.id }?.let { audit("Edited", "Account", v.id, it) }; d.account(v) }
    override suspend fun saveCategory(v: Category) = d.category(v)
    override suspend fun saveIncome(v: IncomeSource) = d.income(v)
    override suspend fun deleteIncome(v: IncomeSource) = db.withTransaction { audit("Deleted", "Income source", v.id, v); d.deleteIncome(v.id) }
    override suspend fun saveBucket(v: Bucket) = d.bucket(v)
    override suspend fun moveBucket(v: List<BucketMove>) = db.withTransaction { v.forEach { d.move(it) } }
    override suspend fun saveBudget(v: BudgetLine) = d.budget(v)
    override suspend fun deleteBudget(id: String) = d.deleteBudget(id)

    override suspend fun saveExpense(v: Expense, mode: SplitMode, weights: Map<String, Long>, from: LocalDate) = db.withTransaction {
        val old = d.expenses().firstOrNull { it.id == v.id }; if (old != null && old != v) audit("Edited", "Expense", v.id, old)
        d.expense(v)
        val last = Ledger.ruleAt(current(), v.id, LocalDate.MAX)
        if (last == null || last.mode != mode || last.weights != weights) {
            // The first rule covers all history; later ones only apply from their start date.
            d.rule(SplitRule(expenseId = v.id, effectiveFrom = if (last == null) LocalDate.of(1970, 1, 1) else from, mode = mode, weights = weights))
            if (last != null) audit("Changed split", "Expense", v.id, last)
        }
    }

    override suspend fun deleteExpense(v: Expense) = db.withTransaction {
        check(d.txns().none { it.expenseId == v.id }) { "This expense has payments. Archive it instead so your history stays correct." }
        audit("Deleted", "Expense", v.id, v); d.deleteExpense(v.id)
    }

    override suspend fun saveTxn(v: Txn) = db.withTransaction {
        require(v.amountMinor > 0) { "Enter an amount above zero" }
        val old = d.txnById(v.id); if (old != null) audit("Edited", "Transaction", v.id, old)
        d.txn(v)
        listOfNotNull(v.billId, old?.billId).distinct().forEach { rebalance(it) }
    }

    override suspend fun deleteTxn(v: Txn) = db.withTransaction { audit("Deleted", "Transaction", v.id, v); d.deleteTxn(v.id); v.billId?.let { rebalance(it) }; Unit }

    /** After any change to a bill or its payments, recompute each payment's shares in date order so they add up. */
    private suspend fun rebalance(billId: String) {
        val bill = d.bills().firstOrNull { it.id == billId } ?: return; var paid = 0L
        for (p in d.payments(billId)) if (p.type == TxnType.EXPENSE) {
            val s = if (bill.shares.size > 1 || bill.shares.keys.any { it != p.paidById }) Splitter.paymentShares(bill.shares, bill.amountMinor, paid, p.amountMinor, p.paidById ?: bill.shares.keys.first()) else emptyMap()
            if (s != p.shares) d.txn(p.copy(shares = s)); paid += p.amountMinor
        }
    }

    override suspend fun addBill(expenseId: String, bill: NewBill, payment: Payment?): Bill = db.withTransaction {
        require(bill.amount > 0) { "Enter an amount above zero" }
        val b = current(); val e = b.expenses.first { it.id == expenseId }
        val match = ExpenseIntel.match(b, e, bill.billDate, bill.dueDate, LocalDate.now())
        val v = Bill(expenseId = expenseId, billDate = bill.billDate, dueDate = bill.dueDate, amountMinor = bill.amount, usageMilli = bill.usageMilli, notes = bill.notes,
            shares = Ledger.sharesFor(b, e, bill.amount, bill.billDate).filterValues { it != 0L }, predictedDate = match?.date, predictedMinor = match?.amount, predictedMethod = match?.method)
        d.bill(v)
        if (match != null) { audit("Matched prediction", "Bill", v.id, "${match.date} ${match.amount.money} (${match.method})"); d.expense(e.copy(nextDue = ExpenseIntel.advance(e, match.date))) }
        payment?.let { pay(b, e, v, it) }
        v
    }

    private suspend fun pay(b: Books, e: Expense, v: Bill, p: Payment) {
        require(p.amount > 0) { "Enter an amount above zero" }
        d.txn(Txn(type = TxnType.EXPENSE, date = p.date, amountMinor = p.amount, spaceId = e.spaceId, accountId = p.accountId.takeIf { p.payerId == b.self?.id }, categoryId = e.categoryId,
            merchant = e.provider.ifBlank { e.name }, paidById = p.payerId, expenseId = e.id, billId = v.id, bucketId = p.bucketId.takeIf { p.payerId == b.self?.id }))
        rebalance(v.id)
        if (p.settled) Ledger.sharesFor(b, e, p.amount, v.billDate).filter { it.key != p.payerId && it.value > 0 }.forEach { (who, x) ->
            d.txn(Txn(type = TxnType.SETTLEMENT, date = p.date, amountMinor = x, spaceId = e.spaceId, paidById = who, toParticipantId = p.payerId, notes = "Share of ${e.name}, settled at the time", linkId = v.id)) }
    }

    override suspend fun payBill(billId: String, p: Payment) = db.withTransaction { val b = current(); val v = b.bills.first { it.id == billId }; pay(b, b.expenses.first { it.id == v.expenseId }, v, p) }

    override suspend fun editBill(v: Bill) = db.withTransaction {
        require(v.amountMinor > 0) { "Enter an amount above zero" }
        val old = d.bills().first { it.id == v.id }; audit("Edited", "Bill", v.id, old)
        // Keep the proportions agreed at the time, not today's rule.
        d.bill(if (v.amountMinor != old.amountMinor && old.shares.isNotEmpty()) v.copy(shares = Splitter.byWeight(v.amountMinor, old.shares)) else v); rebalance(v.id)
    }

    override suspend fun deleteBill(v: Bill): List<Txn> = db.withTransaction { val p = d.payments(v.id) + d.linked(v.id); audit("Deleted", "Bill", v.id, v); p.forEach { audit("Deleted", "Transaction", it.id, it); d.deleteTxn(it.id) }; d.deleteBill(v.id); p }
    override suspend fun restoreBill(v: Bill, payments: List<Txn>) = db.withTransaction { d.bill(v); payments.forEach { d.txn(it) }; audit("Restored", "Bill", v.id) }

    override suspend fun receivePay(source: IncomeSource, amount: Long, date: LocalDate, accountId: String, moves: List<CashFlow.Allocation>) = db.withTransaction {
        require(amount > 0) { "Enter an amount above zero" }
        val t = Txn(type = TxnType.INCOME, date = date, amountMinor = amount, spaceId = source.spaceId, accountId = accountId, merchant = source.name, paidById = source.participantId, incomeSourceId = source.id,
            categoryId = d.categories().firstOrNull { it.income }?.id); d.txn(t)
        d.income(if (source.oneOff) source.copy(active = false) else source.copy(nextDate = Recurrence.next(source.anchor, source.unit, source.every, source.nextDate)))
        moves.filter { it.amount > 0 }.forEach { d.move(BucketMove(bucketId = it.bucketId, date = date, amountMinor = it.amount, note = "From ${source.name}")) }
    }

    override suspend fun importBills(expenseId: String, rows: List<BillCsv.Row>, payerId: String, settled: Boolean): Int = db.withTransaction {
        val have = d.bills().filter { it.expenseId == expenseId }.map { it.billDate to it.amountMinor }.toMutableSet(); var n = 0
        for (r in rows.filter { it.problem == null }.sortedBy { it.date }) if (have.add(r.date!! to r.amount!!)) {
            // Imported history was paid before EverKit was tracking the account, so no balance changes.
            addBill(expenseId, NewBill(r.date!!, r.date!!, r.amount!!, r.usageMilli), Payment(r.amount!!, r.date!!, payerId, null, settled = settled)); n++
        }
        audit("Imported $n bills", "Expense", expenseId); n
    }

    override suspend fun acceptRecurring(r: ExpenseIntel.Recurring): Expense = db.withTransaction {
        val b = current(); val e = Expense(spaceId = r.spaceId, name = r.merchant, provider = r.merchant, categoryId = r.categoryId, payerId = b.self!!.id, essential = false)
        d.expense(e); d.rule(SplitRule(expenseId = e.id, effectiveFrom = LocalDate.of(1970, 1, 1), mode = SplitMode.PERSONAL, weights = emptyMap()))
        for (t in b.txns.filter { it.id in r.txnIds }) {
            val v = Bill(expenseId = e.id, billDate = t.date, dueDate = t.date, amountMinor = t.amountMinor, shares = t.shares); d.bill(v)
            d.txn(t.copy(expenseId = e.id, billId = v.id))
        }
        e
    }

    override suspend fun saveReport(v: ReportSnapshot) = d.snapshot(v)
    override suspend fun reports() = d.snapshots()
    override suspend fun report(id: String) = d.snapshotById(id)
    override suspend fun deleteReport(id: String) = d.deleteSnapshot(id)
    override suspend fun audits() = d.audits()

    override suspend fun setRules(incomeId: String, rules: List<AllocRule>) = db.withTransaction { d.clearRules(incomeId); rules.forEachIndexed { i, r -> d.allocRule(r.copy(incomeId = incomeId, sort = i)) } }

    override suspend fun applyMethod(income: IncomeSource, accountId: String, parts: List<Methods.Part>) = db.withTransaction {
        val have = d.buckets().filter { it.accountId == accountId && !it.archived }; val old = d.allocRules().filter { it.incomeId == income.id }
        if (old.isNotEmpty()) audit("Changed pay rules", "Income source", income.id, old)
        val ids = parts.mapIndexed { i, p -> (have.firstOrNull { it.name.equals(p.name.trim(), true) && it.expenseId == null } ?: Bucket(accountId = accountId, name = p.name.trim(), kind = p.kind, sort = have.size + i).also { d.bucket(it) }).id }
        d.clearRules(income.id); if (income.accountId != accountId) d.income(income.copy(accountId = accountId))
        parts.forEachIndexed { i, p -> d.allocRule(AllocRule(incomeId = income.id, bucketId = ids[i], mode = p.mode, value = p.value, sort = i)) }
    }

    override suspend fun saveDebt(v: Debt) = db.withTransaction { d.debts().firstOrNull { it.accountId == v.accountId }?.let { if (it != v) audit("Edited", "Debt", v.accountId, it) }; d.debt(v) }
    override suspend fun deleteDebt(id: String) = db.withTransaction { d.debts().firstOrNull { it.accountId == id }?.let { audit("Removed loan details", "Debt", id, it) }; d.deleteDebt(id) }
    override suspend fun orderDebts(ids: List<String>) = db.withTransaction { val all = d.debts().associateBy { it.accountId }; ids.forEachIndexed { i, id -> all[id]?.let { d.debt(it.copy(priority = i + 1)) } } }

    /** The repayment is a transfer, so it never counts as spending. Only interest and fees are a cost. */
    override suspend fun repayDebt(v: Debt, spaceId: String, amount: Long, interest: Long, fees: Long, date: LocalDate, fromId: String?, countsAsDue: Boolean) = db.withTransaction {
        require(amount > 0) { "Enter an amount above zero" }; require(interest >= 0 && fees >= 0)
        val me = d.participants().first { it.isSelf }.id; val name = d.accounts().first { it.id == v.accountId }.name; val group = newId()
        suspend fun cost(n: String, x: Long) { if (x > 0) d.txn(Txn(type = TxnType.EXPENSE, date = date, amountMinor = x, spaceId = spaceId, accountId = v.accountId, merchant = "$n, $name", paidById = me, categoryId = category("Interest and fees"), linkId = group)) }
        cost("Interest", interest); cost("Fees", fees)
        d.txn(if (fromId != null) Txn(type = TxnType.TRANSFER, date = date, amountMinor = amount, spaceId = spaceId, accountId = fromId, toAccountId = v.accountId, paidById = me, notes = "Repayment", linkId = group)
            else Txn(type = TxnType.ADJUSTMENT_UP, date = date, amountMinor = amount, spaceId = spaceId, accountId = v.accountId, paidById = me, notes = "Repayment from an account not tracked here", linkId = group))
        if (countsAsDue) d.debt(v.copy(nextDue = Recurrence.next(v.anchor, v.unit, v.every, v.nextDue)))
    }
    private suspend fun category(name: String): String = d.categories().firstOrNull { it.name == name }?.id ?: Category(name = name, essential = true).also { d.category(it) }.id

    override suspend fun saveReminder(v: Reminder) = d.reminder(v)
    override suspend fun deleteReminder(id: String) = d.deleteReminder(id)
    override suspend fun saveCalc(v: SavedCalc) = d.savedCalc(v)
    override suspend fun deleteCalc(id: String) = d.deleteCalc(id)
}
