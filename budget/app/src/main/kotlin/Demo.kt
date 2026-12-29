package com.budgethq.app

import com.budgethq.core.*
import java.time.LocalDate

/** Sample data for demo mode. Goes into a separate database and through the same code paths as real entries. */
object Demo {
    suspend fun seed(r: BudgetRepository) {
        val t = LocalDate.now(); val home = Space(name = "Sample household", kind = SpaceKind.HOUSEHOLD)
        val bank = Account(spaceId = "", name = "Everyday", type = AccountType.EVERYDAY, openingMinor = 412_000, openingDate = t.minusDays(60))
        r.setUp("Sam (demo)", bank, { s, p, a -> IncomeSource(spaceId = s, participantId = p, name = "Wages", amountMinor = 212_000, unit = Cycle.WEEK, every = 2, anchor = t.plusDays(9), nextDate = t.plusDays(9), certainty = Certainty.CONFIRMED, accountId = a) }, "Jordan (demo)", home)
        var b = r.current(); val me = b.self!!.id; val other = b.participants.first { !it.isSelf }.id
        fun cat(n: String) = b.categories.first { it.name == n }.id
        val acc = b.accounts.first().id
        r.saveAccount(Account(spaceId = home.id, name = "Savings", type = AccountType.SAVINGS, openingMinor = 650_000, openingDate = t.minusDays(60), inSafeToSpend = false))
        r.saveIncome(IncomeSource(spaceId = home.id, participantId = other, name = "Jordan's wages", amountMinor = 148_000, unit = Cycle.WEEK, every = 2, anchor = t.plusDays(4), nextDate = t.plusDays(4)))
        val epoch = LocalDate.of(1970, 1, 1); val start = t.minusMonths(14).withDayOfMonth(12)
        val power = Expense(spaceId = home.id, name = "Electricity", provider = "Sample Energy", categoryId = cat("Utilities"), payerId = me, accountId = acc, usageUnit = "kWh"); r.saveExpense(power, SplitMode.EQUAL, emptyMap(), epoch)
        listOf(34100L to 812L, 28400L to 655L, 31200L to 720L, 37800L to 905L, 52300L to 1290L, 46100L to 1120L, 35900L to 840L).forEachIndexed { i, (a, u) -> val d = start.plusMonths(2L * i); r.addBill(power.id, NewBill(d, d.plusDays(14), a, u * 1000), Payment(a, d.plusDays(10).coerceAtMost(t), me, null, settled = i < 6)) }
        suspend fun fixed(n: String, c: String, a: Long, u: Cycle, e: Int, d: LocalDate, m: SplitMode, w: Map<String, Long> = emptyMap(), payer: String = me) = r.saveExpense(Expense(spaceId = home.id, name = n, categoryId = cat(c), unit = u, every = e, anchor = d, nextDue = d, method = ForecastMethod.FIXED, manualMinor = a, payerId = payer, accountId = acc), m, w, epoch)
        fixed("Rent", "Housing", 98_000, Cycle.WEEK, 2, t.plusDays(3), SplitMode.PERCENT, mapOf(me to 60, other to 40)); fixed("Internet", "Phone and internet", 7_900, Cycle.MONTH, 1, t.plusDays(6), SplitMode.EQUAL, payer = other)
        fixed("Car insurance", "Insurance", 118_000, Cycle.YEAR, 1, t.plusDays(47), SplitMode.PERSONAL); fixed("Phone plan", "Phone and internet", 3_500, Cycle.MONTH, 1, t.plusDays(12), SplitMode.PERSONAL)
        b = r.current()
        for (i in 0..5) { val a = 21_400L + i * 730; r.saveTxn(Txn(type = TxnType.EXPENSE, date = t.minusDays(3L + 7 * i), amountMinor = a, spaceId = home.id, accountId = if (i % 3 == 2) null else acc, categoryId = cat("Groceries"), merchant = "Sample Grocer", paidById = if (i % 3 == 2) other else me, shares = Splitter.shares(a, SplitMode.INCOME, emptyMap(), me, listOf(me, other), Ledger.annualIncome(b)))) }
        for (i in 0..3) r.saveTxn(Txn(type = TxnType.EXPENSE, date = t.minusDays(5L + 42 * i), amountMinor = 13_900, spaceId = home.id, accountId = acc, categoryId = cat("Household"), merchant = "Sample Gas Bottles", paidById = me))
        val bills = Bucket(accountId = acc, name = "Upcoming bills", kind = BucketKind.BILLS, percentBp = 4500, sort = 0); val food = Bucket(accountId = acc, name = "Groceries and fuel", kind = BucketKind.SPENDING, percentBp = 1500, sort = 1); val hol = Bucket(accountId = acc, name = "Holiday", kind = BucketKind.RESERVED, percentBp = 1000, targetMinor = 200_000, targetDate = t.plusMonths(7), sort = 2)
        listOf(bills, food, hol).forEach { r.saveBucket(it) }; r.moveBucket(listOf(BucketMove(bucketId = bills.id, date = t, amountMinor = 95_400), BucketMove(bucketId = food.id, date = t, amountMinor = 31_800), BucketMove(bucketId = hol.id, date = t, amountMinor = 42_000)))
        r.saveBudget(BudgetLine(spaceId = home.id, categoryId = cat("Groceries"), amountMinor = 32_000, unit = Cycle.WEEK, every = 2, anchor = t.minusDays(5)))
        r.saveTxn(Txn(type = TxnType.SETTLEMENT, date = t.minusDays(20), amountMinor = 60_000, spaceId = home.id, accountId = acc, paidById = other, toParticipantId = me))
        val wages = r.current().incomes.first { it.participantId == me }; val fund = Bucket(accountId = acc, name = "Car insurance fund", kind = BucketKind.BILLS, sort = 3, expenseId = r.current().expenses.first { it.name == "Car insurance" }.id); r.saveBucket(fund); r.moveBucket(listOf(BucketMove(bucketId = fund.id, date = t, amountMinor = 35_000)))
        r.setRules(wages.id, listOf(AllocRule(incomeId = wages.id, bucketId = bills.id, mode = AllocMode.BILLS_DUE), AllocRule(incomeId = wages.id, bucketId = fund.id, mode = AllocMode.TARGET), AllocRule(incomeId = wages.id, bucketId = food.id, mode = AllocMode.FIXED, value = 32_000), AllocRule(incomeId = wages.id, bucketId = hol.id, mode = AllocMode.TARGET)))
        val card = Account(spaceId = home.id, name = "Credit card", type = AccountType.CREDIT_CARD, openingMinor = -184_000, openingDate = t.minusDays(60)); val car = Account(spaceId = home.id, name = "Car loan", type = AccountType.VEHICLE_LOAN, openingMinor = -1_150_000, openingDate = t.minusDays(60)); r.saveAccount(card); r.saveAccount(car)
        r.saveDebt(Debt(card.id, 19_990, 6_000, Cycle.MONTH, 1, t.plusDays(15), t.plusDays(15), extraMinor = 4_000, payFromId = acc)); r.saveDebt(Debt(car.id, 7_490, 38_000, Cycle.MONTH, 1, t.plusDays(8), t.plusDays(8), originalMinor = 1_800_000, payFromId = acc))
        r.saveReminder(Reminder(title = "Compare internet plans", date = t.plusDays(20), notes = "Contract ends next month"))
    }
}
