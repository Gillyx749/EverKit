import com.budgethq.core.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random

class PlanTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val now = d("2026-01-05")
    private val me = Participant("A", "Alex", isSelf = true)
    private val bank = Account("acc", "h", "Bank", AccountType.EVERYDAY, 300_000, d("2025-01-01"))
    private val pay = IncomeSource("i", "h", "A", "Wages", 212_000, Cycle.WEEK, 2, d("2026-01-15"), d("2026-01-15"), Certainty.CONFIRMED, "acc")
    private fun books() = Books(spaces = listOf(Space("h", "Home", SpaceKind.PERSONAL)), participants = listOf(me), members = listOf(SpaceMember("h", "A")), accounts = listOf(bank), incomes = listOf(pay))
    private fun fixed(id: String, amount: Long, due: String, unit: Cycle = Cycle.MONTH, every: Int = 1) = Expense(id, "h", id, unit = unit, every = every, anchor = d(due), nextDue = d(due), method = ForecastMethod.FIXED, manualMinor = amount, payerId = "A")
    private fun rule(b: String, m: AllocMode, v: Long = 0, sort: Int = 0, min: Long? = null, max: Long? = null, ifAt: Long? = null) = AllocRule("r$b", "i", b, m, v, min, max, ifAt, sort)

    // --- allocation
    @Test fun percentagesHandOutEveryCent() { val r = Random(3)
        repeat(3000) { val cuts = (1..4).map { r.nextLong(0, 10_001) }.sorted(); val v = (listOf(0L) + cuts + 10_000L).zipWithNext { x, y -> y - x }; val amt = r.nextLong(1, 900_000)
            val s = Allocations.plan(amt, v.mapIndexed { i, x -> rule("$i", AllocMode.PERCENT, x, i) }) { 0 }; assertEquals(amt, s.sumOf { it.amount }); assertTrue(s.all { it.amount >= 0 && it.short == 0L }) } }
    @Test fun specBarefootSplit() = assertEquals(listOf(127_200L, 21_200L, 21_200L, 42_400L), Methods.preview(212_000, Methods.parts(Method.THREE, Methods.Commitments(0, 0, 0, emptyList())), 0).map { it.amount })
    @Test fun rulesRunInOrderAndNeverOverspend() {
        val s = Allocations.plan(100_000, listOf(rule("rest", AllocMode.REST, sort = 0), rule("a", AllocMode.FIXED, 70_000, 1), rule("b", AllocMode.FIXED, 50_000, 2), rule("c", AllocMode.PERCENT, 1000, 3))) { 0 }.associateBy { it.bucketId }
        assertEquals(70_000L, s["a"]!!.amount); assertEquals(30_000L, s["b"]!!.amount); assertEquals(20_000L, s["b"]!!.short); assertEquals(0L, s["c"]!!.amount); assertEquals(0L, s["rest"]!!.amount)
    }
    @Test fun limitsAndConditions() {
        val s = Allocations.plan(200_000, listOf(rule("a", AllocMode.PERCENT, 1000, 1, min = 30_000), rule("b", AllocMode.PERCENT, 5000, 2, max = 40_000), rule("c", AllocMode.FIXED, 10_000, 3, ifAt = 250_000), rule("d", AllocMode.REST, sort = 4))) { 0 }.associate { it.bucketId to it.amount }
        assertEquals(mapOf("a" to 30_000L, "b" to 40_000L, "c" to 0L, "d" to 130_000L), s)
    }
    @Test fun billsDueFillAndTarget() {
        val bk = listOf(Bucket("bills", "acc", "Bills", BucketKind.BILLS), Bucket("fill", "acc", "Food", BucketKind.SPENDING), Bucket("goal", "acc", "Trip", BucketKind.RESERVED, 100_000, d("2026-03-01")), Bucket("other", "x", "Elsewhere", BucketKind.RESERVED))
        val b = books().copy(expenses = listOf(fixed("Rent", 90_000, "2026-01-20"), fixed("Later", 5_000, "2026-02-20")), buckets = bk, moves = listOf(BucketMove("m", "bills", now, 15_000), BucketMove("n", "fill", now, 12_000)),
            allocRules = listOf(rule("bills", AllocMode.BILLS_DUE, sort = 0), rule("fill", AllocMode.FILL, 40_000, 1), rule("goal", AllocMode.TARGET, sort = 2), rule("other", AllocMode.FIXED, 9_999, 3)))
        val s = Allocations.forPay(b, pay, 212_000, "acc", d("2026-01-15")).associate { it.bucketId to it.amount }
        // Pays on 15 and 29 Jan, 12 and 26 Feb: four pays to save $1,000.
        assertEquals(mapOf("bills" to 75_000L, "fill" to 28_000L, "goal" to 25_000L), s)
    }
    @Test fun lookingAheadIgnoresBillsPaidBeforeThatPay() {
        val b = books().copy(expenses = listOf(fixed("Early", 40_000, "2026-01-10"), fixed("Rent", 90_000, "2026-01-20")), buckets = listOf(Bucket("bills", "acc", "Bills", BucketKind.BILLS)), moves = listOf(BucketMove("m", "bills", now, 50_000)), allocRules = listOf(rule("bills", AllocMode.BILLS_DUE)))
        assertEquals(80_000L, Allocations.forPay(b, pay, 212_000, "acc", now, d("2026-01-15")).single().amount); assertEquals(90_000L, Methods.billsBeforeNextPay(b, pay, now))
    }
    @Test fun incomeWithoutRulesKeepsUsingBucketPercentages() { val b = books().copy(buckets = listOf(Bucket("x", "acc", "X", BucketKind.RESERVED, percentBp = 1000)))
        assertEquals(21_200L, Allocations.forPay(b, pay, 212_000, "acc", now).single().amount) }

    // --- goals and sinking funds
    @Test fun goalProjection() {
        val b = books().copy(buckets = listOf(Bucket("g", "acc", "Car", BucketKind.RESERVED, 100_000, d("2026-02-12"), 1000)), moves = listOf(BucketMove("m", "g", now, 40_000)))
        val g = Goals.all(b, now).single(); assertEquals(20_000L, g.neededPerPay); assertEquals(21_200L, g.plannedPerPay); assertEquals(d("2026-02-12"), g.finish); assertEquals(true, g.onTrack); assertEquals(25, g.milestone)
        val slow = Goals.all(b.copy(buckets = b.buckets.map { it.copy(percentBp = 500) }), now).single(); assertEquals(d("2026-03-26"), slow.finish); assertEquals(false, slow.onTrack)
        assertNull(Goals.all(b.copy(buckets = b.buckets.map { it.copy(percentBp = 0) }), now).single().finish)
    }
    private fun fund(held: Long) = books().copy(expenses = listOf(fixed("Rent", 100_000, "2026-01-08"), fixed("Rego", 90_000, "2026-06-01", Cycle.YEAR)), buckets = listOf(Bucket("f", "acc", "Rego fund", BucketKind.BILLS, expenseId = "Rego")), moves = listOf(BucketMove("m", "f", now, held)))
    @Test fun sinkingFundFollowsItsBill() { val b = fund(30_000); assertEquals(Goals.Target(90_000, d("2026-06-01"), true), Goals.target(b, b.buckets[0], now)); assertTrue(Goals.sinkingFundIdeas(b, now).isEmpty()); assertEquals("Rego", Goals.sinkingFundIdeas(b.copy(buckets = emptyList()), now).single().first.id) }
    @Test fun sinkingFundDoesNotCoverOtherBills() {
        val s = CashFlow.safeToSpend(fund(30_000), now, d("2026-01-14"), Mode.EXPECTED, 0); assertEquals(300_000L - 100_000 - 30_000, s.amount)
        // A general bills bucket holding the same amount does cover the rent.
        val g = fund(30_000).let { it.copy(buckets = it.buckets.map { k -> k.copy(expenseId = null) }) }; assertEquals(200_000L, CashFlow.safeToSpend(g, now, d("2026-01-14"), Mode.EXPECTED, 0).amount)
        // Once its own bill falls due the fund is used, not deducted twice.
        val e = CashFlow.safeToSpend(fund(30_000).copy(incomes = emptyList()), now, d("2026-01-14"), Mode.EXPECTED, 0); val later = fund(30_000).let { it.copy(incomes = emptyList(), expenses = it.expenses.map { x -> if (x.id == "Rego") x.copy(anchor = d("2026-01-10"), nextDue = d("2026-01-10")) else x }) }
        assertEquals(170_000L, e.amount); assertEquals(300_000L - 100_000 - 90_000, CashFlow.safeToSpend(later, now, d("2026-01-14"), Mode.EXPECTED, 0).amount)
    }
    @Test fun safeToSpendBreakdownAlwaysAddsUp() { val r = Random(9)
        repeat(400) { val ex = (1..4).map { n -> fixed("e$n", r.nextLong(1, 90_000), "2026-01-0${r.nextInt(5, 10)}", Cycle.WEEK, r.nextInt(1, 4)) }
            val bk = (1..5).map { n -> Bucket("b$n", "acc", "b$n", BucketKind.entries[r.nextInt(3)], expenseId = if (r.nextBoolean()) "e${r.nextInt(1, 6)}" else null) }
            val b = books().copy(expenses = ex, buckets = bk, moves = bk.map { BucketMove("m${it.id}", it.id, now, r.nextLong(-5_000, 60_000)) }); val s = CashFlow.safeToSpend(b, now, now.plusDays(40), Mode.EXPECTED, 5_000)
            assertEquals(s.amount, s.liquid + s.tightIncome - s.tightCosts - s.reserved - s.buffer - s.unusedBills); assertTrue(s.unusedBills in 0..s.billsBuckets) } }

    // --- debts
    private val card = Account("card", "h", "Card", AccountType.CREDIT_CARD, -200_000, d("2025-01-01"))
    private val terms = Debt("card", 18_000, 20_000, Cycle.MONTH, 1, d("2026-01-20"), d("2026-01-20"), payFromId = "acc")
    private fun debtBooks(x: Debt = terms) = books().copy(accounts = listOf(bank, card), debts = listOf(x))
    @Test fun dailyInterest() { val t = Debts.terms(terms); assertEquals(1_479L, Debts.interest(200_000, t, now, d("2026-01-20"))) // 2000 × 18% × 15 ÷ 365 = 14.79
        val p = t.copy(promoRateMilli = 0, promoUntil = d("2026-01-10")); assertEquals(986L, Debts.interest(200_000, p, now, d("2026-01-20"))) }
    @Test fun scheduleClearsExactly() { val r = Random(5)
        repeat(300) { val owed = r.nextLong(1_000, 5_000_000); val t = Debts.Terms(r.nextInt(0, 25_000), owed / r.nextLong(12, 60) + owed / 40 + 2_000, Cycle.WEEK, r.nextInt(1, 5), d("2026-01-12"), d("2026-01-12"), r.nextLong(0, 1_000)); val o = Debts.outlook(owed, t, now)
            assertNotNull(o.payoff); assertEquals(owed, o.rows.sumOf { it.principal }); assertEquals(owed + o.interest + o.fees, o.paid); assertEquals(0L, o.rows.last().balance) } }
    @Test fun neverEndingDebtIsSaidSo() { assertNull(Debts.outlook(1_000_000, Debts.terms(terms.copy(repaymentMinor = 10_000)), now).payoff); assertNotNull(Debts.outlook(200_000, Debts.terms(terms), now).payoff); assertEquals(now, Debts.outlook(0, Debts.terms(terms), now).payoff) }
    @Test fun repaymentsCountOnceInForecasts() {
        val b = debtBooks(); val u = d("2026-01-31"); val e = CashFlow.events(b, now, u, Mode.EXPECTED).single { it.kind == EventKind.DEBT }; assertEquals(-20_000L, e.amount); assertEquals(d("2026-01-20"), e.date)
        assertTrue(CashFlow.events(debtBooks(terms.copy(inForecast = false)), now, u, Mode.EXPECTED).none { it.kind == EventKind.DEBT })
        // Paying it is a transfer: the debt falls and spending doesn't move.
        val paid = b.copy(txns = listOf(Txn("t", TxnType.TRANSFER, now, 20_000, "h", "acc", "card", paidById = "A"), Txn("x", TxnType.EXPENSE, now, 1_500, "h", "card", paidById = "A")))
        assertEquals(-181_500L, Ledger.balances(paid)["card"]); assertEquals(1_500L, Ledger.personalTotals(paid, now, now).spending)
        // The last repayment is only what's left.
        assertEquals(listOf(5_000L), Debts.repayments(b.copy(accounts = listOf(bank, card.copy(openingMinor = -5_000))), terms.copy(rateMilli = 0), now, d("2027-01-01")).map { it.payment })
    }
    @Test fun strategies() {
        val l = listOf(Debts.PlanDebt("big", 1_000_000, 20_000, 25_000), Debts.PlanDebt("small", 100_000, 5_000, 5_000), Debts.PlanDebt("mid", 400_000, 10_000, 10_000))
        val a = Debts.plan(l, 20_000, Debts.Strategy.AVALANCHE); val s = Debts.plan(l, 20_000, Debts.Strategy.SNOWBALL); val z = Debts.plan(l, 0, null)
        assertTrue(a.interest < s.interest && s.interest < z.interest); assertTrue(a.months!! <= s.months!! && s.months!! < z.months!!); assertTrue(s.clearedIn["small"]!! < a.clearedIn["small"]!!); assertEquals(0L, a.totals.last())
        assertNull(Debts.plan(listOf(Debts.PlanDebt("x", 1_000_000, 20_000, 10_000)), 0, Debts.Strategy.AVALANCHE).months)
        assertEquals(a, Debts.plan(l.mapIndexed { i, x -> x.copy(priority = listOf(1, 3, 2)[i]) }, 20_000, Debts.Strategy.CUSTOM))
    }

    // --- budgets
    @Test fun rolloverCarriesUnspentAndOverspent() {
        val c = Category("c", "Food"); fun tx(id: String, on: String, v: Long) = Txn(id, TxnType.EXPENSE, d(on), v, "h", "acc", categoryId = "c", paidById = "A")
        val b = books().copy(categories = listOf(c), txns = listOf(tx("a", "2025-12-03", 7_000), tx("b", "2025-12-10", 14_000), tx("z", "2026-01-05", 1_000)))
        val l = BudgetLine("l", "h", "c", 10_000, Cycle.WEEK, 1, d("2025-12-01"), rolloverFrom = d("2025-12-02")); val s = Ledger.budgetStatus(b, l, now)
        assertEquals(50_000L - 21_000, s.carried); assertEquals(1_000L, s.spent); assertEquals(38_000L, s.left); assertEquals(0L, Ledger.budgetStatus(b, l.copy(rolloverFrom = null), now).carried); assertEquals(0L, Ledger.budgetStatus(b, l.copy(rolloverFrom = now), now).carried)
    }
    @Test fun methodsAlwaysFitThePay() { val b = debtBooks().copy(expenses = listOf(fixed("Rent", 90_000, "2026-01-20"))); val c = Methods.commitments(b, pay, now); assertTrue(c.bills in 41_000..42_000); assertTrue(c.debts in 9_000..9_300)
        for (m in Method.entries) { val s = Methods.preview(212_000, Methods.parts(m, c), 50_000); assertTrue("$m", s.sumOf { it.amount } <= 212_000 && s.size == Methods.parts(m, c).size) } }

    // --- calendar and reminders
    @Test fun calendarShowsEachThingOnce() {
        val e = fixed("Rent", 90_000, "2026-01-20"); val b = debtBooks().copy(expenses = listOf(e), reminders = listOf(Reminder("r", "Check tyres", d("2026-01-03"), Cycle.WEEK, 1), Reminder("q", "Done", now, done = true)), buckets = listOf(Bucket("g", "acc", "Trip", BucketKind.RESERVED, 5_000, d("2026-01-30"))),
            txns = listOf(Txn("t", TxnType.INCOME, d("2026-01-01"), 212_000, "h", "acc", merchant = "Wages", paidById = "A")))
        val k = Agenda.items(b, now, d("2026-01-01"), d("2026-01-31")).groupingBy { it.kind }.eachCount(); assertEquals(mapOf(Agenda.Kind.PAY to 2, Agenda.Kind.BILL to 1, Agenda.Kind.DEBT to 1, Agenda.Kind.GOAL to 1, Agenda.Kind.REMINDER to 5, Agenda.Kind.DONE to 1), k)
        assertEquals(d("2026-01-10"), ReminderDates.tick(b.reminders[0], now).date); assertTrue(ReminderDates.tick(Reminder("o", "Once", now), now).done)
    }

    // --- calculators
    private fun ok(id: String, vararg v: Pair<String, String>): Map<String, Out> { val r = Calcs.run(Calcs.byId(id)!!, v.toMap()); assertTrue("$id $r", r is CalcResult.Ok); return (r as CalcResult.Ok).outs.associateBy { it.label } }
    private fun Map<String, Out>.cents(l: String) = getValue(l).minor
    @Test fun taxTablesMatchPublishedFigures() { // Moneysmart's own base amounts
        fun t(y: Int, x: Int) = TaxData.tax(BigDecimal(x), TaxData.tables[y]).toPlainString()
        for ((x, v) in listOf(18_200 to "0.00", 45_000 to "4020.00", 135_000 to "31020.00", 190_000 to "51370.00")) assertEquals(v, t(0, x)); for ((x, v) in listOf(45_000 to "4288.00", 135_000 to "31288.00", 190_000 to "51638.00")) assertEquals(v, t(1, x))
        val n = ok("net", "gross" to "100,000"); assertEquals(2_052_000L, n.cents("Income tax")); assertEquals(7_748_000L, n.cents("Take-home a year")); assertEquals(1_200_000L, n.cents("Employer super on top"))
        assertEquals(n.cents("Income tax"), ok("net", "gross" to "100000", "year" to "My own rates").cents("Income tax")); assertNull(TaxData.parse("5:10, 5:20")); assertNull(TaxData.parse("abc")); assertNull(TaxData.parse("5:200"))
    }
    @Test fun loanFigures() {
        assertEquals(299_775L, ok("loan", "amt" to "500000", "rate" to "6", "yrs" to "30").cents("Each repayment")); assertEquals(100_000L, ok("loan", "amt" to "12000", "rate" to "0", "yrs" to "1").cents("Each repayment"))
        assertEquals(1_647_009L, ok("compound", "start" to "10000", "rate" to "5", "yrs" to "10").cents("Total at the end")); assertEquals(0L, ok("amort", "amt" to "20000", "rate" to "8", "yrs" to "5").cents("Owing after year 5"))
        assertTrue(ok("card", "amt" to "5000", "rate" to "20", "pay" to "50").getValue("Paid off in").value.startsWith("Never")); assertEquals("2 years", ok("extra", "amt" to "2400", "rate" to "0", "pay" to "50", "more" to "50").getValue("Paid off in").value)
        assertEquals(ok("mortgage", "price" to "600000", "dep" to "100000", "rate" to "6").cents("Repayment a month"), 299_775L)
    }
    @Test fun everydayFigures() {
        assertEquals(1_000L, ok("gst", "amt" to "110", "dir" to "Includes GST").cents("GST")); assertEquals(97_846L, ok("cycle", "amt" to "2120", "per" to "Month").cents("Fortnight")); assertEquals(listOf(334L, 333L), ok("equal", "amt" to "10", "ppl" to "3").values.map { it.minor })
        assertEquals(7_200L, ok("disc", "price" to "100", "off" to "20", "off2" to "10").cents("You pay")); assertEquals(1_800L, ok("fuel", "km" to "100", "l" to "9", "price" to "2").cents("Fuel cost")); assertEquals("25%", ok("margin", "cost" to "75", "price" to "100").getValue("Margin (share of price)").value)
        assertEquals("Item B", ok("unit", "p1" to "4", "q1" to "500", "p2" to "7", "q2" to "1000").getValue("Best value").value); assertEquals("40", ok("even", "fix" to "1000", "price" to "50", "var" to "25").getValue("Sales to break even").value)
        val z = ok("nest", "want" to "50000"); val back = ok("retinc", "bal" to Money.plain(z.cents("Balance needed")!!)); assertTrue(kotlin.math.abs(back.cents("A year, in today's money")!! - 5_000_000) <= 1)
    }
    /** Every calculator, thousands of odd inputs: always an answer or a plain message, never a crash. */
    @Test(timeout = 30_000) fun calculatorsNeverCrash() { val r = Random(11); val odd = listOf("", "0", "1", "2", "5", "0.5", "38", "100", "1,250.50", "999999", "999999999999999", ".", "abc", "-5", "12.345"); var good = 0
        assertEquals(Calcs.all.size, Calcs.all.map { it.id }.distinct().size); assertTrue(Calcs.all.all { it.group in Calcs.groups })
        for (c in Calcs.all) { var any = false; assertNotEquals(CalcResult.Ok(emptyList()), Calcs.run(c, emptyMap()))
            repeat(150) { n -> val sane = n % 3 == 0; val m = c.fields.associate { f -> f.key to if (f.type == FieldType.CHOICE) f.options.random(r) else if (f.type == FieldType.TEXT) f.default else if (sane) "${r.nextInt(1, 60)}" else odd.random(r) }; val x = Calcs.run(c, m); if (x is CalcResult.Ok) { any = true; good++; assertTrue(x.outs.isNotEmpty()) } }
            assertTrue("${c.id} never gave an answer", any) }
        assertTrue(good > 2000) }
}
