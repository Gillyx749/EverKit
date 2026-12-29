import com.budgethq.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class EngineTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val home = Space("h", "Home", SpaceKind.HOUSEHOLD)
    private val a = Participant("A", "Alex", isSelf = true, paymentDetails = "BSB 000-000 Acc 1")
    private val z = Participant("B", "Blake")
    private val bank = Account("acc", "h", "Bank", AccountType.EVERYDAY, 100_000, d("2025-01-01"))
    private fun books() = Books(spaces = listOf(home), participants = listOf(a, z), members = listOf(SpaceMember("h", "A"), SpaceMember("h", "B")), accounts = listOf(bank))
    private val power = Expense("e", "h", "Electricity", payerId = "A", accountId = "acc")
    private val half = SplitRule("r", "e", d("2020-01-01"), SplitMode.EQUAL, emptyMap(), 1)

    /** Specification section 27. */
    private val specBills = listOf("2025-01-15" to 28000L, "2025-03-15" to 31000L, "2025-05-15" to 36500L, "2025-07-15" to 52000L, "2025-09-15" to 47000L, "2025-11-15" to 35000L)
        .mapIndexed { i, (x, v) -> Bill("b$i", "e", d(x), d(x), v, shares = mapOf("A" to v / 2, "B" to v / 2)) }
    private fun payment(id: String, bill: Bill, amt: Long, by: String, shares: Map<String, Long>, date: LocalDate = bill.dueDate, acc: String? = null) =
        Txn(id, TxnType.EXPENSE, date, amt, "h", accountId = acc, paidById = by, expenseId = "e", billId = bill.id, shares = shares)
    private fun household() = books().copy(expenses = listOf(power), rules = listOf(half), bills = specBills, txns = specBills.map { payment("p${it.id}", it, it.amountMinor, "A", it.shares) })

    // --- money
    @Test fun formatsAndParses() {
        assertEquals("$1,234,567.05", Money.format(123456705)); assertEquals("−$0.09", Money.format(-9)); assertEquals("$0.00", Money.format(0))
        assertEquals(123450L, Money.parse("$1,234.5")); assertEquals(-500L, Money.parse("(5.00)")); assertEquals(-500L, Money.parse("−5"))
        assertEquals(50L, Money.parse(".5"))
        for (bad in listOf("", "-", "1.234", "abc", "1.2.3", "99999999999999999999")) assertNull(bad, Money.parse(bad))
    }
    @Test fun averagesAndMedians() { assertEquals(2L, Money.average(listOf(1, 2))); assertEquals(3L, Money.median(listOf(9, 1, 3))); assertEquals(2L, Money.median(listOf(1, 2, 3, 1))) }

    // --- splitting
    @Test fun splitsAlwaysSum() {
        val r = Random(1)
        repeat(3000) { val amt = r.nextLong(0, 5_000_000); val w = (1..r.nextInt(1, 7)).associate { "p$it" to r.nextLong(1, 100_000) }
            val s = Splitter.byWeight(amt, w); assertEquals(amt, s.values.sum()); assertTrue(s.values.all { it >= 0 }) }
    }
    @Test fun centsGoToAFixedPerson() { assertEquals(mapOf("A" to 34L, "B" to 33L, "C" to 33L), Splitter.byWeight(100, mapOf("C" to 1, "A" to 1, "B" to 1))) }
    @Test fun incomeProportional() { // spec section 38: $2,120 and $1,480, shared $1,200
        val s = Splitter.shares(120_000, SplitMode.INCOME, emptyMap(), "A", listOf("A", "B"), mapOf("A" to 212_000, "B" to 148_000))
        assertEquals(mapOf("A" to 70_667L, "B" to 49_333L), s)
        assertEquals(60_000L, Splitter.shares(120_000, SplitMode.INCOME, emptyMap(), "A", listOf("A", "B"), emptyMap())["B"])
    }
    @Test fun fixedSplitPayerCoversRest() {
        assertEquals(mapOf("A" to 700L, "B" to 300L), Splitter.shares(1000, SplitMode.FIXED, mapOf("B" to 300), "A", listOf("A", "B"), emptyMap()))
        assertEquals(mapOf("B" to 200L), Splitter.shares(200, SplitMode.FIXED, mapOf("B" to 300), "A", listOf("A", "B"), emptyMap()))
    }
    @Test fun partPaymentsAddUpToTheBill() {
        val r = Random(2)
        repeat(1000) { val total = r.nextLong(3, 100_000); val shares = Splitter.byWeight(total, mapOf("A" to 3, "B" to 2, "C" to 1)).filterValues { it > 0 }
            var paid = 0L; val sum = HashMap<String, Long>()
            while (paid < total) { val p = minOf(total - paid, r.nextLong(1, total + 1)); val s = Splitter.paymentShares(shares, total, paid, p, "A")
                assertEquals(p, s.values.sum()); assertTrue(s.values.all { it >= 0 }); s.forEach { (k, v) -> sum.merge(k, v, Long::plus) }; paid += p }
            assertEquals(shares, sum.filterValues { it > 0 }) }
    }
    @Test fun overpaymentStaysWithPayer() { assertEquals(mapOf("A" to 70L, "B" to 50L), Splitter.paymentShares(mapOf("A" to 50, "B" to 50), 100, 0, 120, "A")) }

    // --- recurrence
    @Test fun shortMonthsAndLeapYears() {
        assertEquals(listOf(d("2027-01-31"), d("2027-02-28"), d("2027-03-31"), d("2027-04-30")), Recurrence.between(d("2027-01-31"), Cycle.MONTH, 1, d("2027-01-01"), d("2027-04-30")))
        assertEquals(d("2028-02-29"), Recurrence.next(d("2024-02-29"), Cycle.YEAR, 1, d("2027-03-01")))
        assertEquals(d("2027-02-28"), Recurrence.next(d("2024-02-29"), Cycle.YEAR, 1, d("2026-12-01")))
        assertEquals(d("2028-02-29"), Recurrence.next(d("2028-01-31"), Cycle.MONTH_END, 1, d("2028-01-31")))
    }
    @Test fun businessDays() {
        assertEquals(d("2027-05-03"), Recurrence.firstOnOrAfter(d("2027-04-01"), Cycle.FIRST_BUSINESS_DAY, 1, d("2027-04-10"))) // 1 May 2027 is a Saturday
        assertEquals(d("2027-01-29"), Recurrence.firstOnOrAfter(d("2027-01-01"), Cycle.LAST_BUSINESS_DAY, 1, d("2027-01-02"))) // 31 Jan 2027 is a Sunday
        assertEquals(d("2027-01-01"), Recurrence.weekend(d("2027-01-02"), WeekendRule.BEFORE)); assertEquals(d("2027-01-04"), Recurrence.weekend(d("2027-01-03"), WeekendRule.AFTER))
    }
    @Test fun recurrenceMatchesBruteForce() {
        val r = Random(3)
        repeat(1500) { val an = d("2020-01-01").plusDays(r.nextLong(0, 1500)); val u = Cycle.entries.random(r); val ev = r.nextInt(1, 7); val q = d("2020-01-01").plusDays(r.nextLong(0, 4000))
            val slow = generateSequence(0L) { it + 1 }.map { Recurrence.nth(an, u, ev, it) }.first { !it.isBefore(q) }
            assertEquals("$an $u $ev $q", if (!q.isAfter(an) && u in listOf(Cycle.DAY, Cycle.WEEK, Cycle.MONTH, Cycle.YEAR)) an else slow, Recurrence.firstOnOrAfter(an, u, ev, q)) }
    }
    @Test fun periodsContainTheirDate() {
        assertEquals(d("2027-02-28") to d("2027-03-30"), Recurrence.period(d("2027-01-31"), Cycle.MONTH, 1, d("2027-03-01")))
        assertEquals(d("2026-12-24") to d("2027-01-06"), Recurrence.period(d("2027-01-07"), Cycle.WEEK, 2, d("2026-12-27")))
    }
    @Test fun fortnightlyIsNotTwiceMonthly() { assertEquals(2_608_929L, Recurrence.annualise(100_000, Cycle.WEEK, 2)); assertEquals(1_200_000L, Recurrence.annualise(100_000, Cycle.MONTH, 1)) }
    @Test fun specBudgetConversion() { val p = PerPeriod(240_500); assertEquals(4625L, p.weekly); assertEquals(9250L, p.fortnightly); assertEquals(20042L, p.monthly) } // section 36
    @Test fun financialYears() { assertEquals(d("2026-07-01") to d("2027-06-30"), FinancialYear.of(d("2026-12-27"))); assertEquals(d("2025-07-01"), FinancialYear.previous(d("2026-12-27")).first) }

    // --- ledger
    @Test fun transfersAreNeitherIncomeNorSpending() {
        val s = bank.copy(id = "sav", openingMinor = 0)
        val b = books().copy(accounts = listOf(bank, s), txns = listOf(
            Txn("1", TxnType.TRANSFER, d("2025-02-01"), 30_000, "h", "acc", "sav"), Txn("2", TxnType.INCOME, d("2025-02-01"), 5_000, "h", "acc"),
            Txn("3", TxnType.EXPENSE, d("2025-02-01"), 2_000, "h", "acc"), Txn("4", TxnType.REFUND, d("2025-02-02"), 500, "h", "acc")))
        assertEquals(mapOf("acc" to 73_500L, "sav" to 30_000L), Ledger.balances(b))
        assertEquals(Ledger.Totals(5_000, 1_500), Ledger.personalTotals(b, d("2025-02-01"), d("2025-02-28")))
    }
    @Test fun openingBalanceAlreadyIncludesOlderTransactions() {
        val b = books().copy(txns = listOf(Txn("1", TxnType.EXPENSE, d("2024-12-31"), 500, "h", "acc"), Txn("2", TxnType.EXPENSE, d("2025-01-01"), 700, "h", "acc")))
        assertEquals(99_300L, Ledger.balances(b)["acc"])
    }
    @Test fun repaymentsNeverLookLikeIncome() {
        val b = household().let { it.copy(txns = it.txns.map { t -> t.copy(accountId = "acc") } + Txn("s", TxnType.SETTLEMENT, d("2025-12-01"), 114_750, "h", "acc", paidById = "B", toParticipantId = "A")) }
        assertEquals(100_000L - 229_500 + 114_750, Ledger.balances(b)["acc"])
        assertEquals(Ledger.Totals(0, 114_750), Ledger.personalTotals(b, d("2025-01-01"), d("2025-12-31")))
        assertTrue(Settlements.whoOwesWhom(Settlements.current(b, "h", d("2025-12-31"))).isEmpty())
    }
    @Test fun settlementsCarryForwardAndBalance() {
        val b = household()
        val p = Settlements.positions(b, "h", d("2025-07-01"), d("2025-12-31")).associateBy { it.participantId }
        assertEquals(-47_750L, p["B"]!!.opening); assertEquals(67_000L, p["B"]!!.share); assertEquals(-114_750L, p["B"]!!.closing)
        assertEquals(listOf(Settlements.Owes("B", "A", 114_750)), Settlements.whoOwesWhom(p.values.toList()))
    }
    @Test fun settlementTransfersClearRandomHouseholds() {
        val r = Random(4)
        repeat(500) { val n = r.nextInt(2, 7); val v = (1 until n).map { r.nextLong(-9999, 9999) }; val pos = (v + -v.sum()).mapIndexed { i, x -> Settlements.Position("p$i", x, 0, 0, 0, 0) }
            val net = pos.associate { it.participantId to it.closing }.toMutableMap(); val o = Settlements.whoOwesWhom(pos)
            o.forEach { net.merge(it.from, it.amount, Long::plus); net.merge(it.to, -it.amount, Long::plus) }
            assertTrue(net.values.all { it == 0L }); assertTrue(o.size < n) }
    }
    @Test fun changingARuleKeepsOldShares() {
        val b = household().let { it.copy(rules = it.rules + SplitRule("r2", "e", d("2025-10-01"), SplitMode.PERCENT, mapOf("A" to 60, "B" to 40), 2)) }
        assertEquals(50L, Ledger.sharesFor(b, power, 100, d("2025-09-30"))["B"]); assertEquals(40L, Ledger.sharesFor(b, power, 100, d("2025-10-01"))["B"])
        assertEquals(-114_750L, Settlements.current(b, "h", d("2025-12-31")).first { it.participantId == "B" }.closing)
    }
    @Test fun buckets() {
        val bk = listOf(Bucket("x", "acc", "Bills", BucketKind.BILLS, percentBp = 6000), Bucket("y", "acc", "Fun", BucketKind.SPENDING, percentBp = 1000))
        val b = books().copy(buckets = bk, moves = listOf(BucketMove("m", "x", d("2025-01-01"), 60_000)), txns = listOf(Txn("1", TxnType.EXPENSE, d("2025-02-01"), 10_000, "h", "acc", bucketId = "x")))
        val bb = Ledger.bucketBalances(b); assertEquals(50_000L, bb["x"]); assertEquals(40_000L, Ledger.unallocated(b, "acc", Ledger.balances(b), bb)) // spending from a bucket leaves unallocated unchanged
        assertEquals(listOf(CashFlow.Allocation("x", 127_200), CashFlow.Allocation("y", 21_200)), CashFlow.allocate(212_000, bk))
    }

    // --- expense intelligence
    @Test fun specElectricityFigures() {
        val s = ExpenseIntel.stats(household(), "e")!!
        assertEquals(229_500L, s.total); assertEquals(38_250L, s.average); assertEquals(52_000L, s.highest); assertEquals(28_000L, s.lowest); assertEquals(6, s.count)
        assertEquals(61L, s.avgInterval); assertEquals(229_500L, s.paid)
        val p = ExpenseIntel.predictNext(household(), power, d("2025-12-01"))!!
        assertEquals(d("2026-01-15"), p.date); assertEquals(28_000L, p.amount); assertEquals(Confidence.MODERATE, p.confidence)
        assertEquals(229_500.0, s.annualised!!.toDouble(), 1500.0)
    }
    @Test fun partPaymentsAreNotExtraBills() {
        val x = specBills[0]; val b = household().copy(bills = listOf(x), txns = listOf(payment("1", x, 10_000, "A", emptyMap()), payment("2", x, 5_000, "A", emptyMap())))
        val s = ExpenseIntel.stats(b, "e")!!; assertEquals(1, s.count); assertEquals(2, s.payments); assertEquals(28_000L, s.average); assertEquals(13_000L, Ledger.outstanding(b, x))
    }
    @Test fun noHistoryMeansNoPrediction() { assertNull(ExpenseIntel.predictNext(books().copy(expenses = listOf(power)), power, d("2025-12-01"))); assertNull(ExpenseIntel.predictNext(household().copy(bills = specBills.take(1)), power, d("2025-02-01"))) }
    @Test fun secondYearScalesTheSeason() {
        val y2 = specBills.mapIndexed { i, x -> x.copy(id = "c$i", billDate = x.billDate.plusYears(1), dueDate = x.dueDate.plusYears(1), amountMinor = x.amountMinor * 11 / 10) }
        val p = ExpenseIntel.predictNext(household().copy(bills = specBills + y2), power, d("2026-12-01"))!!
        assertEquals(d("2027-01-15"), p.date); assertEquals(33_880L, p.amount); assertEquals(Confidence.HIGH, p.confidence) // 308.00 up 10%
    }
    @Test fun lateEstimateIsNeverOverdue() {
        val u = CashFlow.upcoming(household(), d("2026-01-18"), d("2026-02-10")).first(); assertTrue(u.due.isBefore(d("2026-01-18"))); assertFalse(u.overdue(d("2026-01-18")))
    }
    @Test fun staleHistoryStopsPredicting() { assertTrue(ExpenseIntel.upcomingDates(household(), power, d("2026-02-10"), d("2026-02-20")).isEmpty()) }
    @Test fun actualBillReplacesPrediction() {
        val b = household(); val t = d("2025-12-20"); val end = d("2026-02-28")
        assertEquals(1, CashFlow.upcoming(b, t, end).size)
        val m = ExpenseIntel.match(b, power, d("2026-01-14"), d("2026-01-28"), t)!!; assertEquals(28_000L, m.amount)
        val after = b.copy(bills = b.bills + Bill("new", "e", d("2026-01-14"), d("2026-01-28"), 30_100, shares = mapOf("A" to 15_050, "B" to 15_050)))
        val u = CashFlow.upcoming(after, t, end); assertEquals(1, u.size); assertEquals(30_100L, u[0].amount); assertTrue(u[0].confirmed)
    }
    @Test fun scheduledBillAdvancesOnce() {
        val rent = Expense("q", "h", "Rent", unit = Cycle.WEEK, every = 2, anchor = d("2026-01-02"), nextDue = d("2026-01-02"), method = ForecastMethod.FIXED, manualMinor = 90_000, payerId = "A")
        val b = books().copy(expenses = listOf(rent)); assertEquals(3, CashFlow.upcoming(b, d("2026-01-01"), d("2026-01-31")).size)
        val m = ExpenseIntel.match(b, rent, d("2026-01-02"), d("2026-01-02"), d("2026-01-01"))!!; assertEquals(Confidence.CONFIRMED, m.confidence)
        val moved = rent.copy(nextDue = ExpenseIntel.advance(rent, m.date)); assertEquals(d("2026-01-16"), moved.nextDue)
        val aft = b.copy(expenses = listOf(moved), bills = listOf(Bill("n", "q", d("2026-01-02"), d("2026-01-02"), 90_000)))
        assertEquals(270_000L, CashFlow.upcoming(aft, d("2026-01-01"), d("2026-01-31")).sumOf { it.amount })
        assertNull(ExpenseIntel.match(aft, moved, d("2025-06-02"), d("2025-06-02"), d("2026-01-01"))) // old history leaves the schedule alone
    }
    @Test fun detectsGasBottle() {
        val t = (0..3).map { Txn("g$it", TxnType.EXPENSE, d("2025-01-01").plusDays(42L * it + it % 2), 12_000, "h", "acc", merchant = "Gas Co") }
        val r = ExpenseIntel.detect(books().copy(txns = t), d("2025-05-20")).single(); assertTrue(r.interval in 41..43)
        assertTrue(ExpenseIntel.detect(books().copy(txns = t.map { it.copy(expenseId = "e") }), d("2025-05-20")).isEmpty())
    }

    // --- safe to spend
    private val pay = IncomeSource("i", "h", "A", "Job", 212_000, Cycle.WEEK, 2, d("2026-01-15"), d("2026-01-15"), Certainty.CONFIRMED, "acc")
    private fun bill(id: String, due: String, v: Long) = Expense("x$id", "h", id, unit = Cycle.YEAR, anchor = d(due), nextDue = d(due), method = ForecastMethod.FIXED, manualMinor = v, payerId = "A")
    @Test fun laterIncomeCannotPayAnEarlierBill() {
        val b = books().copy(incomes = listOf(pay), expenses = listOf(bill("Rego", "2026-01-10", 120_000)))
        val s = CashFlow.safeToSpend(b, d("2026-01-05"), d("2026-01-31"), Mode.EXPECTED, 0)
        assertEquals(-20_000L, s.amount); assertEquals(d("2026-01-10"), s.shortfallOn)
    }
    @Test fun billsBucketIsNotDeductedTwice() {
        val b = books().copy(expenses = listOf(bill("Rego", "2026-01-10", 40_000)), buckets = listOf(Bucket("k", "acc", "Bills", BucketKind.BILLS), Bucket("t", "acc", "Holiday", BucketKind.RESERVED)),
            moves = listOf(BucketMove("1", "k", d("2026-01-01"), 50_000), BucketMove("2", "t", d("2026-01-01"), 10_000)))
        assertEquals(100_000L - 50_000 - 10_000 - 5_000, CashFlow.safeToSpend(b, d("2026-01-05"), d("2026-01-31"), Mode.EXPECTED, 5_000).amount)
        assertEquals(100_000L - 40_000, CashFlow.safeToSpend(b.copy(buckets = emptyList(), moves = emptyList()), d("2026-01-05"), d("2026-01-31"), Mode.EXPECTED, 0).amount)
    }
    @Test fun uncertainIncomeAndCreditNeverCount() {
        val card = bank.copy(id = "cc", type = AccountType.CREDIT_CARD, openingMinor = 500_000)
        val b = books().copy(accounts = listOf(bank, card), incomes = listOf(pay.copy(certainty = Certainty.UNCERTAIN)), expenses = listOf(bill("Rego", "2026-01-20", 150_000)))
        for (m in Mode.entries) assertEquals(-50_000L, CashFlow.safeToSpend(b, d("2026-01-05"), d("2026-01-31"), m, 0).amount)
    }
    @Test fun modesAreOrdered() {
        val b = household().copy(incomes = listOf(pay.copy(certainty = Certainty.ESTIMATED)))
        val (c, e, o) = Mode.entries.map { CashFlow.safeToSpend(b, d("2025-12-20"), d("2026-02-28"), it, 0).amount }; assertTrue(c <= e && e <= o)
    }
    @Test fun someoneElsesBillOnlyNeedsYourShare() {
        val b = household().let { it.copy(expenses = listOf(power.copy(payerId = "B"))) }
        assertEquals(-14_000L, CashFlow.events(b, d("2025-12-20"), d("2026-01-31"), Mode.EXPECTED).single().amount)
    }

    // --- reports
    private fun cfg(t: ReportType, r: String? = null) = ReportConfig(t, "h", d("2025-01-01"), d("2025-12-20"), d("2026-02-28"), r, detail = Detail.DETAILED, expenseId = null)
    @Test fun householdStatementReconciles() {
        val r = ReportBuilder(household(), cfg(ReportType.HOUSEHOLD), d("2025-12-20")).build(); val txt = ReportText.plain(r)
        for (x in listOf("Blake owes Alex $1,147.50", "$2,295.00", "$382.50", "15 Jan 2026", "Same time last year")) assertTrue(x, x in txt)
        val paid = r.blocks.filterIsInstance<Block.Table>().first { it.name == "Paid expenses" }; assertEquals(229_500L, paid.total!![4].minor); assertEquals(paid.rows.sumOf { it[5].minor!! }, paid.total!![5].minor)
        val rec = Contributions.recommend(household(), "h", "B", d("2025-12-20"), d("2026-02-28")); assertEquals(114_750L + 14_000, rec.total)
    }
    @Test fun privateInformationStaysOut() {
        val b = household().let { it.copy(incomes = listOf(pay.copy(name = "SECRETJOB")), txns = it.txns + Txn("x", TxnType.EXPENSE, d("2025-05-05"), 9_999, "h", "acc", merchant = "SECRETSHOP", paidById = "A"),
            expenses = it.expenses + Expense("priv", "h", "SECRETSUB", unit = Cycle.MONTH, anchor = d("2026-01-01"), nextDue = d("2026-01-01"), method = ForecastMethod.FIXED, manualMinor = 777, payerId = "A")) }
        for (t in listOf(ReportType.HOUSEHOLD, ReportType.PARTICIPANT)) { val r = ReportBuilder(b, cfg(t, "B"), d("2025-12-20")).build(); val all = ReportText.plain(r) + ReportText.csv(r)
            for (s in listOf("SECRET", "BSB", "99.99", "2,120")) assertFalse("$t leaks $s", s in all) }
        assertTrue("BSB" in ReportText.plain(ReportBuilder(b, cfg(ReportType.PARTICIPANT, "B").copy(includePaymentDetails = true), d("2025-12-20")).build()))
    }
    @Test fun csvFormulasAreDefused() { assertEquals("'=1+1", ReportText.csvCell(Cell("=1+1"))); assertEquals("\"'@a,b\"", ReportText.csvCell(Cell("@a,b"))); assertEquals("-5.00", ReportText.csvCell(Cell("−$5.00", -500))) }
    @Test fun allReportTypesBuild() { for (t in ReportType.entries) for (det in Detail.entries) { val r = ReportBuilder(household(), cfg(t, "B").copy(detail = det, sections = ReportConfig.defaults(det), expenseId = "e"), d("2025-12-20")).build(); assertTrue(r.blocks.isNotEmpty())
        r.blocks.filterIsInstance<Block.Table>().forEach { tb -> (tb.rows + listOfNotNull(tb.total)).forEach { assertEquals("${tb.name}", tb.cols.size, it.size) } } } }
    @Test fun billCsv() {
        val r = BillCsv.parse("Date,Amount,kWh\n15/01/2025,\"$1,280.00\",512.5\n2025-03-15,310\n31/02/2025,5\nx,y\n")
        assertEquals(listOf(2, 3, 4, 5), r.map { it.line }); assertEquals(d("2025-01-15"), r[0].date); assertEquals(128_000L, r[0].amount); assertEquals(512_500L, r[0].usageMilli); assertNull(r[1].problem); assertNotNull(r[2].problem); assertNotNull(r[3].problem)
    }
}
