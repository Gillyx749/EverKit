package com.budgethq.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * The calculator library. Each calculator is a list of fields and a pure function, so the screen, saved copies and tests
 * all use the same code. Works in BigDecimal dollars and rounds only for display.
 */
enum class FieldType { MONEY, PERCENT, NUMBER, CHOICE, TEXT }
class CalcField(val key: String, val label: String, val type: FieldType, val default: String = "", val options: List<String> = emptyList(), val hint: String? = null, val optional: Boolean = false, val onlyIf: Pair<String, String>? = null)
data class Out(val label: String, val value: String, val strong: Boolean = false, /** Cents, when this is money. */ val minor: Long? = null, /** Can be saved as a goal target. */ val goal: Boolean = false)
class CalcDef(val id: String, val group: String, val title: String, val about: String, val fields: List<CalcField>, val note: String? = null, val run: CalcIn.() -> List<Out>)

sealed interface CalcResult { data object Incomplete : CalcResult; data class Problem(val message: String) : CalcResult; data class Ok(val outs: List<Out>) : CalcResult }
private class Missing : Exception()

class CalcIn(private val def: CalcDef, private val raw: Map<String, String>) {
    private fun field(k: String) = def.fields.first { it.key == k }
    fun s(k: String) = raw[k] ?: field(k).default
    fun has(k: String) = s(k).isNotBlank()
    fun v(k: String): BigDecimal { val f = field(k); val t = s(k).replace(",", "").replace("$", "").removeSuffix("%").trim()
        if (t.isEmpty()) { if (f.optional) return ZERO; throw Missing() }
        val n = t.takeIf { it.length <= 15 && Regex("\\d*\\.?\\d*").matches(it) }?.toBigDecimalOrNull() ?: throw IllegalArgumentException("Check \"${f.label}\"")
        require(f.type != FieldType.PERCENT || n <= BigDecimal(1000)) { "\"${f.label}\" is too high" }
        return n }
    fun i(k: String): Int = v(k).let { require(it.stripTrailingZeros().scale() <= 0 && it <= BigDecimal(100_000)) { "\"${field(k).label}\" needs a whole number" }; it.toInt() }
    fun pick(k: String) = s(k)
    fun index(k: String) = field(k).options.indexOf(s(k))
}

private val ZERO: BigDecimal = BigDecimal.ZERO; private val ONE: BigDecimal = BigDecimal.ONE; private val HUNDRED = BigDecimal(100); private val MC: MathContext = MathContext.DECIMAL64
private val W = BigDecimal(52); private val YEAR_DAYS = BigDecimal("365.25")
private fun b(n: Int) = BigDecimal(n)
private infix fun BigDecimal.over(o: BigDecimal): BigDecimal { require(o.signum() != 0) { "One of these can't be zero" }; return divide(o, MC) }
private fun BigDecimal.pct(p: BigDecimal) = (this * p).divide(HUNDRED, MC)
/** Rounded up; toInt() alone would silently wrap a huge value. */
private fun BigDecimal.whole(): Int = setScale(6, RoundingMode.HALF_UP).setScale(0, RoundingMode.CEILING).let { require(it < BigDecimal(1_000_000)) { "That would take too long to work out" }; it.toInt() }
private fun BigDecimal.cents() = setScale(2, RoundingMode.HALF_UP).unscaledValue().let { require(it.bitLength() < 60) { "That number is too big" }; it.toLong() }
private fun money(l: String, x: BigDecimal, strong: Boolean = false, goal: Boolean = false) = x.cents().let { Out(l, it.money, strong, it, goal) }
private fun BigDecimal.plain(places: Int) = setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
private fun num(l: String, x: BigDecimal, unit: String = "", places: Int = 1, strong: Boolean = false) = Out(l, x.plain(places) + unit, strong)
private fun percent(l: String, x: BigDecimal, strong: Boolean = false) = num(l, x, "%", 2, strong)
private fun span(months: Int) = listOfNotNull((months / 12).takeIf { it > 0 }?.let { "$it year${if (it == 1) "" else "s"}" }, (months % 12).takeIf { it > 0 || months == 0 }?.let { "$it month${if (it == 1) "" else "s"}" }).joinToString(" ")

private fun m(k: String, l: String, d: String = "", o: Boolean = false, h: String? = null) = CalcField(k, l, FieldType.MONEY, d, optional = o, hint = h)
private fun p(k: String, l: String, d: String = "", o: Boolean = false, h: String? = null) = CalcField(k, l, FieldType.PERCENT, d, optional = o, hint = h)
private fun n(k: String, l: String, d: String = "", o: Boolean = false, h: String? = null) = CalcField(k, l, FieldType.NUMBER, d, optional = o, hint = h)
private fun c(k: String, l: String, vararg o: String) = CalcField(k, l, FieldType.CHOICE, o[0], o.toList())

private val PER = arrayOf("Year", "Month", "Fortnight", "Week", "Four weeks", "Half month", "Quarter")
private val PER_YEAR = mapOf("Year" to 1, "Month" to 12, "Fortnight" to 26, "Week" to 52, "Four weeks" to 13, "Half month" to 24, "Quarter" to 4)
private fun CalcIn.yearly(amount: String, per: String) = v(amount) * b(PER_YEAR.getValue(pick(per)))
private fun periods(y: BigDecimal, vararg which: String = arrayOf("Week", "Fortnight", "Month", "Year"), strong: String = "Fortnight") = which.map { money(it, y over b(PER_YEAR.getValue(it)), it == strong) }

/** 100 years of weekly payments. Beyond that the sums are meaningless and can take minutes. */
private fun checkTerm(n: Int) = require(n in 0..5_200) { "Use a term of 100 years or less" }
/** Level payment that clears [principal] in [n] payments at [rate] per period. */
internal fun loanPayment(principal: BigDecimal, rate: BigDecimal, n: Int): BigDecimal { require(n > 0) { "The term must be longer" }; checkTerm(n)
    if (rate.signum() == 0) return principal over b(n)
    val g = (ONE + rate).pow(n, MC); return principal.multiply(rate, MC).multiply(g, MC) over g.subtract(ONE, MC) }

/** Pays a loan down in whole cents. Months is null when it never clears. */
internal data class Payoff(val months: Int?, val interest: BigDecimal, val balances: List<BigDecimal>)
internal fun payoff(principal: BigDecimal, yearlyPct: BigDecimal, monthly: BigDecimal, fee: BigDecimal = ZERO): Payoff {
    var bal = principal; var int = ZERO; val r = yearlyPct.divide(b(1200), MC); val out = arrayListOf(bal); var n = 0
    while (bal.signum() > 0) { val i = (bal * r).setScale(2, RoundingMode.HALF_UP); val next = bal + i + fee - monthly
        if (next >= bal || n >= 1200) return Payoff(null, int, out)
        int += i; bal = next.max(ZERO); out += bal; n++ }
    return Payoff(n, int, out)
}
/** Balance after [n] periods with a deposit at the end of each. */
internal fun grow(start: BigDecimal, each: BigDecimal, rate: BigDecimal, n: Int): BigDecimal { checkTerm(n); if (rate.signum() == 0) return start + each * b(n)
    val g = (ONE + rate).pow(n, MC); return start.multiply(g, MC).add(each.multiply(g.subtract(ONE, MC) over rate, MC), MC) }

private fun CalcIn.table() = if (pick("year") == "My own rates") TaxData.parse(s("rates")) ?: throw IllegalArgumentException("Type rates like 18200:15, 45000:30") else TaxData.tables.first { it.year == pick("year") }
private fun taxFields() = arrayOf(c("year", "Tax year", *(TaxData.tables.map { it.year } + "My own rates").toTypedArray()), CalcField("rates", "Rates", FieldType.TEXT, "18200:15, 45000:30, 135000:37, 190000:45", hint = "Income over the first number is taxed at the second, in percent", onlyIf = "year" to "My own rates"), p("levy", "Medicare levy", TaxData.MEDICARE))
private fun CalcIn.takeHome(gross: BigDecimal): BigDecimal = gross - TaxData.tax(gross, table()) - gross.pct(v("levy"))
private const val TAX_NOTE = "An estimate for an Australian resident with one job, for the full year. It leaves out the low income offset, Medicare levy reductions and surcharge, study loans and other offsets, so low earners may keep more than this. What's withheld from each pay can differ. Rates: Moneysmart, page updated 12 October 2026; super rate: ATO. Reference data ${TaxData.VERSION}."
private const val LOAN_NOTE = "An estimate using monthly interest. Your lender's fees, rounding and timing can differ."

object Calcs {
    val groups = listOf("Income and work", "Budget and household", "Debt", "Saving", "Home and car", "Business", "Shopping", "Retirement")

    private val income = listOf(
        CalcDef("net", groups[0], "Take-home pay", "What's left of a salary after tax", listOf(m("gross", "Pay before tax, without super"), c("per", "Per", *PER), *taxFields(), m("ded", "Deductions for the year", o = true), p("sup", "Employer super", TaxData.SUPER)), TAX_NOTE) {
            val g = yearly("gross", "per"); val base = (g - v("ded")).max(ZERO); val t = TaxData.tax(base, table()); val l = base.pct(v("levy")); val net = g - t - l
            listOf(money("Take-home a year", net, true)) + periods(net, "Month", "Fortnight", "Week") + listOf(money("Gross a year", g), money("Income tax", t), money("Medicare levy", l), percent("Share of pay that goes to tax", if (g.signum() == 0) ZERO else (t + l) * HUNDRED over g), money("Employer super on top", g.pct(v("sup")))) },
        CalcDef("hourly", groups[0], "Hourly and yearly pay", "Turn an hourly rate into a salary, or the other way round", listOf(m("amt", "Amount"), c("per", "This is per", "Hour", *PER), n("hrs", "Hours a week", "38"), n("wks", "Paid weeks a year", "52"))) {
            val hours = v("hrs") * v("wks"); val y = if (pick("per") == "Hour") v("amt") * hours else yearly("amt", "per"); listOf(money("Per hour", y over hours, true)) + periods(y, strong = "Year") },
        CalcDef("overtime", groups[0], "Overtime", "Pay for a week with overtime", listOf(m("rate", "Hourly rate"), n("hrs", "Ordinary hours", "38"), n("h1", "Overtime hours at the first rate", "2"), n("x1", "First rate, times", "1.5"), n("h2", "Hours at the second rate", o = true), n("x2", "Second rate, times", "2")), "Penalty rates depend on your award or agreement. Enter yours.") {
            val o = v("rate") * v("hrs"); val e = v("rate") * (v("h1") * v("x1") + v("h2") * v("x2")); listOf(money("Total before tax", o + e, true), money("Ordinary pay", o), money("Overtime", e)) },
        CalcDef("casual", groups[0], "Casual loading", "Compare a casual rate with permanent pay", listOf(m("rate", "Permanent hourly rate"), p("load", "Casual loading", "25"), n("hrs", "Hours a week", "38"), n("off", "Weeks off a year", "6", h = "Leave and public holidays a casual isn't paid for")), "Check your award for the loading that applies.") {
            val cr = v("rate") + v("rate").pct(v("load")); val cy = cr * v("hrs") * (W - v("off")); val py = v("rate") * v("hrs") * W; listOf(money("Casual hourly rate", cr, true), money("Casual, a year", cy), money("Permanent, a year", py), money(if (cy >= py) "Casual pays more by" else "Permanent pays more by", (cy - py).abs())) },
        CalcDef("fte", groups[0], "Part-time and reduced hours", "Work out pro rata pay and what fewer hours cost", listOf(m("sal", "Full-time salary"), n("full", "Full-time hours a week", "38"), n("hrs", "Your hours a week"))) {
            val f = v("hrs") over v("full"); val y = v("sal") * f; listOf(num("Full-time equivalent", f, places = 2, strong = true), money("Salary for those hours", y, true), money("A fortnight", y over b(26)), money("Less than full-time, a year", v("sal") - y)) },
        CalcDef("leave", groups[0], "Unpaid leave", "The cost of time off without pay", listOf(m("sal", "Yearly salary"), n("days", "Unpaid days"), n("wk", "Days you work a week", "5"))) {
            val d = v("sal") over (W * v("wk")); listOf(money("Pay lost before tax", d * v("days"), true), money("One day's pay", d), money("Salary for the year", v("sal") - d * v("days"))) },
        CalcDef("offers", groups[0], "Compare two jobs", "Take-home pay after commuting, and per hour of your time", listOf(m("a", "Job A salary"), m("ac", "Job A commute and work costs a week", "0"), n("ah", "Job A hours a week, with travel", "40"), m("b", "Job B salary"), m("bc", "Job B commute and work costs a week", "0"), n("bh", "Job B hours a week, with travel", "40"), *taxFields()), TAX_NOTE) {
            val x = takeHome(v("a")) - v("ac") * b(48); val y = takeHome(v("b")) - v("bc") * b(48)
            listOf(Out("Better off with", if (x.cents() == y.cents()) "No difference" else if (x > y) "Job A" else "Job B", true), money("Difference a year", (x - y).abs(), true), money("Job A after tax and costs", x), money("Job B after tax and costs", y), money("Job A per hour of your time", x over (v("ah") * b(48))), money("Job B per hour of your time", y over (v("bh") * b(48))), Out("Weeks worked", "48 a year")) },
        CalcDef("real", groups[0], "What you really earn an hour", "Counts travel time and work costs", listOf(m("net", "Take-home pay a week"), n("hrs", "Paid hours a week", "38"), n("trav", "Travel hours a week", "5"), m("cost", "Work costs a week", h = "Fuel, parking, lunches, uniforms"))) {
            val h = v("hrs") + v("trav"); listOf(money("Real hourly pay", (v("net") - v("cost")) over h, true), money("On paper", v("net") over v("hrs")), money("Work costs a year", v("cost") * b(48))) },
        CalcDef("commute", groups[0], "Commuting costs", "Driving compared with public transport", listOf(n("km", "Kilometres each way"), n("days", "Days a week", "5"), n("l", "Litres per 100 km", "8"), m("fuel", "Fuel price a litre"), m("park", "Parking and tolls a day", "0"), m("fare", "Public transport a day", "0"))) {
            val d = v("days"); val drive = (v("km") * b(2) * v("l") * v("fuel")).divide(HUNDRED, MC) + v("park"); listOf(money("Driving a week", drive * d, true), money("Public transport a week", v("fare") * d, true), money("Difference a year", ((drive - v("fare")) * d * b(48)).abs()), Out("Based on", "Fuel and parking only, 48 weeks")) },
    )

    private val budget = listOf(
        CalcDef("cycle", groups[1], "Pay cycle converter", "Fortnightly isn't the same as twice a month", listOf(m("amt", "Amount"), c("per", "Per", "Fortnight", "Week", "Four weeks", "Half month", "Month", "Quarter", "Year")), "Uses 52 weeks, 26 fortnights and 12 months a year.") { val y = yearly("amt", "per"); periods(y, "Week", "Fortnight", "Four weeks", "Half month", "Month", "Quarter", "Year", strong = pick("per")) + money("A day", y over YEAR_DAYS) },
        CalcDef("split", groups[1], "Split a pay by percentage", "Barefoot-inspired, 50/30/20 or your own", listOf(m("pay", "Pay"), c("how", "Method", "Barefoot-inspired", "50/30/20", "My own"), *listOf("60", "20", "10", "10").mapIndexed { x, d -> CalcField("p$x", "Share ${x + 1}", FieldType.PERCENT, d, onlyIf = "how" to "My own") }.toTypedArray())) {
            val parts = when (index("how")) { 0 -> listOf("Daily expenses" to b(60), "Splurge" to b(10), "Smile" to b(10), "Debt or wealth" to b(20)); 1 -> listOf("Needs" to b(50), "Wants" to b(30), "Savings and debt" to b(20)); else -> (0..3).map { "Share ${it + 1}" to v("p$it") } }
            val t = parts.fold(ZERO) { s, x -> s + x.second }; require(t <= HUNDRED) { "The shares add up to more than 100%" }; parts.map { money("${it.first}, ${it.second.plain(2)}%", v("pay").pct(it.second), true) } + if (t < HUNDRED) listOf(money("Not given a job", v("pay").pct(HUNDRED - t))) else emptyList() },
        CalcDef("afford", groups[1], "Can I fit this in?", "See if a purchase fits your spare money", listOf(m("inc", "Take-home a month"), m("bills", "Bills a month"), m("other", "Other spending a month"), m("sav", "Savings you have", "0"), m("keep", "Savings you want to keep", "0"), m("cost", "Cost of the purchase"), m("run", "Ongoing cost a month", "0"))) {
            val spare = v("inc") - v("bills") - v("other"); val now = (v("sav") - v("keep")).max(ZERO); val after = spare - v("run"); val gap = (v("cost") - now).max(ZERO)
            listOf(Out("Result", when { after.signum() < 0 -> "The ongoing cost is more than you have spare"; gap.signum() == 0 -> "Fits now"; spare.signum() <= 0 -> "Doesn't fit without spending less"; else -> "Fits after saving for ${span((gap over spare).whole())}" }, true), money("Spare each month now", spare), money("Spare each month after", after), money("Still to save", gap, goal = true)) },
        CalcDef("buffer", groups[1], "Emergency fund", "How much to keep for a rough patch", listOf(m("ess", "Essential costs a month"), n("mon", "Months to cover", "3"), m("have", "Already saved", "0"), m("add", "You can save a month", "0"))) {
            val t = v("ess") * v("mon"); val left = (t - v("have")).max(ZERO); listOf(money("Emergency fund", t, true, true), money("Still to save", left), percent("There already", if (t.signum() == 0) HUNDRED else (v("have") * HUNDRED over t).min(HUNDRED))) + if (v("add").signum() > 0) listOf(Out("Time to get there", span((left over v("add")).whole()))) else emptyList() },
        CalcDef("equal", groups[1], "Split a bill equally", "Shares that add up to the exact total", listOf(m("amt", "Bill"), n("ppl", "People", "2"))) {
            val n = i("ppl"); require(n in 1..100) { "Between 1 and 100 people" }; val s = Splitter.byWeight(v("amt").cents(), (1..n).associate { "%03d".format(it) to 1L }).values.groupingBy { it }.eachCount().toSortedMap(reverseOrder()); s.map { (x, k) -> Out(if (k == n) "Each person pays" else "$k ${if (k == 1) "person pays" else "people pay"}", x.money, true, x) } },
        CalcDef("ratio", groups[1], "Split by percentage or income", "Enter percentages, or what each person earns", listOf(m("amt", "Bill"), n("a", "Person 1, share or income"), n("b", "Person 2, share or income"), n("c", "Person 3", o = true), n("d", "Person 4", o = true))) {
            val w = listOf("a", "b", "c", "d").mapIndexed { x, k -> "${x + 1}" to (v(k) * HUNDRED).toLong() }.filter { it.second > 0 }.toMap(); require(w.isNotEmpty()) { "Enter at least one share" }; val t = w.values.sum(); Splitter.byWeight(v("amt").cents(), w).map { (k, x) -> Out("Person $k, ${(b(100) * BigDecimal(w[k]!!) over BigDecimal(t)).plain(1)}%", x.money, true, x) } },
        CalcDef("rent", groups[1], "Split rent by room", "Bigger rooms pay more; shared space is split equally", listOf(m("rent", "Rent"), n("area", "Whole home, square metres"), n("a", "Room 1, square metres"), n("b", "Room 2"), n("c", "Room 3", o = true), n("d", "Room 4", o = true))) {
            val r = listOf("a", "b", "c", "d").mapIndexed { x, k -> "${x + 1}" to v(k) }.filter { it.second.signum() > 0 }; val used = r.fold(ZERO) { s, x -> s + x.second }; require(r.isNotEmpty() && used <= v("area")) { "The rooms are bigger than the home" }; val each = (v("area") - used) over b(r.size)
            Splitter.byWeight(v("rent").cents(), r.associate { it.first to ((it.second + each) * b(1000)).toLong() }).map { (k, x) -> Out("Room $k", x.money, true, x) } },
        CalcDef("plans", groups[1], "Compare two plans", "Power, gas, water or phone: fixed charge plus usage", listOf(n("use", "Usage a month"), m("af", "Plan A fixed charge a month"), n("ar", "Plan A rate per unit, in dollars"), m("bf", "Plan B fixed charge a month"), n("br", "Plan B rate per unit, in dollars"))) {
            val x = v("af") + v("use") * v("ar"); val y = v("bf") + v("use") * v("br"); listOf(Out("Cheaper", if (x.cents() == y.cents()) "The same" else if (x < y) "Plan A" else "Plan B", true), money("Saving a year", (x - y).abs() * b(12), true), money("Plan A a month", x), money("Plan B a month", y)) },
    )

    private val debt = listOf(
        CalcDef("loan", groups[2], "Loan repayments", "The regular payment and total interest", listOf(m("amt", "Amount borrowed"), p("rate", "Interest rate a year"), n("yrs", "Years"), c("per", "Repayments", "Month", "Fortnight", "Week"), m("fee", "Fee with each repayment", "0")), LOAN_NOTE) {
            val k = PER_YEAR.getValue(pick("per")); val n = (v("yrs") * b(k)).whole(); val pay = loanPayment(v("amt"), v("rate").divide(b(k * 100), MC), n); listOf(money("Each repayment", pay + v("fee"), true), money("Total interest", pay * b(n) - v("amt")), money("Total fees", v("fee") * b(n)), money("Total repaid", (pay + v("fee")) * b(n)), Out("Repayments", "$n")) },
        CalcDef("amort", groups[2], "Loan balance year by year", "How fast the balance falls", listOf(m("amt", "Amount borrowed"), p("rate", "Interest rate a year"), n("yrs", "Years")), LOAN_NOTE) {
            val yrs = i("yrs"); require(yrs in 1..50) { "Between 1 and 50 years" }; val pay = loanPayment(v("amt"), v("rate").divide(b(1200), MC), yrs * 12); val r = v("rate").divide(b(1200), MC); listOf(money("Monthly repayment", pay, true)) + (1..yrs).map { y -> money("Owing after year $y", grow(v("amt"), -pay, r, y * 12).max(ZERO)) } },
        CalcDef("extra", groups[2], "Extra repayments", "Time and interest saved by paying more", listOf(m("amt", "Balance"), p("rate", "Interest rate a year"), m("pay", "Repayment a month"), m("more", "Extra a month"), m("lump", "One-off extra now", "0")), LOAN_NOTE) {
            val x = payoff(v("amt"), v("rate"), v("pay")); val y = payoff((v("amt") - v("lump")).max(ZERO), v("rate"), v("pay") + v("more")); requireNotNull(y.months) { "Those repayments don't cover the interest" }
            if (x.months == null) listOf(Out("Paid off in", span(y.months), true), Out("Without the extra", "Never paid off"), money("Interest", y.interest)) else listOf(Out("Finished sooner by", span(x.months - y.months), true), money("Interest saved", x.interest - y.interest, true), Out("Paid off in", span(y.months)), Out("Without the extra", span(x.months)), money("Interest with the extra", y.interest)) },
        CalcDef("card", groups[2], "Credit card payoff", "How long a card takes to clear", listOf(m("amt", "Balance"), p("rate", "Interest rate a year"), m("pay", "Payment a month")), "Assumes no new purchases on the card.") {
            val x = payoff(v("amt"), v("rate"), v("pay")); val two = loanPayment(v("amt"), v("rate").divide(b(1200), MC), 24); if (x.months == null) listOf(Out("Paid off in", "Never: the payment doesn't cover the interest", true), money("Interest in the first month", v("amt").pct(v("rate")) over b(12)), money("To clear it in 2 years, pay a month", two)) else listOf(Out("Paid off in", span(x.months), true), money("Interest", x.interest, true), money("To clear it in 2 years, pay a month", two)) },
        CalcDef("refi", groups[2], "Refinancing", "Is switching worth the fees?", listOf(m("amt", "Balance"), p("r1", "Current rate"), m("pay", "Current repayment a month"), p("r2", "New rate"), n("yrs", "New term, years"), m("cost", "Cost to switch", "0")), LOAN_NOTE) {
            val x = payoff(v("amt"), v("r1"), v("pay")); val n = (v("yrs") * b(12)).whole(); val np = loanPayment(v("amt"), v("r2").divide(b(1200), MC), n); val ni = np * b(n) - v("amt"); val o = arrayListOf(money("New repayment a month", np, true), money("Change a month", np - v("pay"))); if (x.months == null) o += Out("Current loan", "Never paid off at this repayment") else { val d = x.interest - ni - v("cost"); o += money(if (d.signum() >= 0) "Total saved" else "Total extra cost", d.abs(), true); o += money("Interest left on current loan", x.interest) }
            o + listOf(money("Interest on new loan", ni), Out("Current loan ends in", x.months?.let(::span) ?: "Never")) },
        CalcDef("order", groups[2], "Snowball or avalanche", "Compare two ways to clear several debts", (1..3).flatMap { listOf(m("b$it", "Debt $it balance", o = it > 2), p("r$it", "Debt $it rate", o = it > 2), m("p$it", "Debt $it minimum a month", o = it > 2)) } + m("more", "Extra a month"), LOAN_NOTE) {
            val l = (1..3).filter { v("b$it").signum() > 0 }.map { Debts.PlanDebt("$it", v("b$it").cents(), (v("r$it") * b(1000)).toInt(), v("p$it").cents()) }; val e = v("more").cents()
            val a = Debts.plan(l, e, Debts.Strategy.AVALANCHE); val s = Debts.plan(l, e, Debts.Strategy.SNOWBALL); val z = Debts.plan(l, 0, null); require(a.months != null && s.months != null) { "Those payments don't cover the interest" }
            listOf(Out("Avalanche: debt free in", span(a.months), true), Out("Avalanche interest", a.interest.money, minor = a.interest), Out("Snowball: debt free in", span(s.months), true), Out("Snowball interest", s.interest.money, minor = s.interest), Out("First debt gone with snowball", span(s.clearedIn.values.min())), Out("Minimums only", z.months?.let { "${span(it)}, ${z.interest.money} interest" } ?: "Never paid off")) },
    )

    private val saving = listOf(
        CalcDef("compound", groups[3], "Compound interest", "What savings grow to", listOf(m("start", "Starting amount", "0"), m("add", "Added each month", "0"), p("rate", "Interest rate a year"), n("yrs", "Years")), "Assumes the rate stays the same and interest is added monthly. Before tax.") {
            val n = (v("yrs") * b(12)).whole(); val e = grow(v("start"), v("add"), v("rate").divide(b(1200), MC), n); val put = v("start") + v("add") * b(n); listOf(money("Total at the end", e, true), money("You put in", put), money("Interest earned", e - put)) },
        CalcDef("target", groups[3], "Reach a savings target", "How much to put away each time", listOf(m("goal", "Target"), m("have", "Already saved", "0"), n("mon", "Months to get there"), p("rate", "Interest rate a year", "0"))) {
            val n = i("mon"); require(n in 1..1200) { "Enter at least one month" }; val r = v("rate").divide(b(1200), MC); val fv = grow(v("have"), ZERO, r, n); val f = grow(ZERO, ONE, r, n); val per = (v("goal") - fv).max(ZERO) over f; listOf(money("A month", per, true), money("A fortnight", per * b(12) over b(26)), money("A week", per * b(12) over W), money("Target", v("goal"), goal = true)) },
        CalcDef("when", groups[3], "When will I get there?", "Time to reach a target", listOf(m("goal", "Target"), m("have", "Already saved", "0"), m("add", "You save"), c("per", "Every", "Fortnight", "Week", "Month"), p("rate", "Interest rate a year", "0"))) {
            val k = PER_YEAR.getValue(pick("per")); val r = v("rate").divide(b(k * 100), MC); var x = v("have"); var n = 0; while (x < v("goal")) { x = (x * (ONE + r) + v("add")).setScale(6, RoundingMode.HALF_UP); require(++n <= 5200) { "That would take more than 100 years" } }
            listOf(Out("Time needed", span((b(n * 12) over b(k)).whole()), true), Out("Deposits", "$n"), money("You put in", v("have") + v("add") * b(n)), money("Target", v("goal"), goal = true)) },
    )

    private val home = listOf(
        CalcDef("mortgage", groups[4], "Mortgage repayments", "Repayments, deposit and loan-to-value", listOf(m("price", "Property price"), m("dep", "Deposit"), p("rate", "Interest rate a year"), n("yrs", "Years", "30"), p("up", "Test a rate rise of", "2")), LOAN_NOTE) {
            val l = v("price") - v("dep"); require(l.signum() > 0) { "The deposit covers the whole price" }; val n = (v("yrs") * b(12)).whole(); val a = loanPayment(l, v("rate").divide(b(1200), MC), n); val z = loanPayment(l, (v("rate") + v("up")).divide(b(1200), MC), n)
            listOf(money("Repayment a month", a, true), money("A fortnight", a * b(12) over b(26)), money("Loan", l), percent("Loan-to-value", l * HUNDRED over v("price")), money("Total interest", a * b(n) - l), money("A month if rates rise ${v("up").plain(2)} points", z)) },
        CalcDef("deposit", groups[4], "House deposit", "Deposit, buying costs and time to save", listOf(m("price", "Property price"), p("pct", "Deposit", "20"), m("costs", "Stamp duty and buying costs", h = "Check your state revenue office. This app doesn't estimate stamp duty."), m("have", "Already saved", "0"), m("add", "You save a month"))) {
            val t = v("price").pct(v("pct")) + v("costs"); val left = (t - v("have")).max(ZERO); listOf(money("You need", t, true, true), money("Deposit", v("price").pct(v("pct"))), money("Still to save", left)) + if (v("add").signum() > 0) listOf(Out("Time to save it", span((left over v("add")).whole()), true)) else emptyList() },
        CalcDef("rentbuy", groups[4], "Rent or buy", "Where you'd stand after some years", listOf(m("price", "Property price"), m("dep", "Deposit"), m("costs", "Buying costs"), p("rate", "Loan rate"), m("own", "Rates, insurance and upkeep a year"), p("grow", "Property growth a year", "3"), m("rent", "Rent a week"), p("rg", "Rent rises a year", "3"), p("inv", "Return on savings a year", "4"), n("yrs", "Years to compare", "10")), "Very sensitive to the growth and return you enter, which nobody can know. Uses a 30-year loan. Leaves out selling costs and tax. The renter invests the deposit, buying costs and any monthly difference.") {
            val yrs = i("yrs"); require(yrs in 1..30) { "Between 1 and 30 years" }; val l = v("price") - v("dep"); val r = v("rate").divide(b(1200), MC); val pay = loanPayment(l, r, 360); val ir = v("inv").divide(b(1200), MC); var pot = v("dep") + v("costs"); var side = ZERO; var rent = v("rent") * W over b(12)
            repeat(yrs * 12) { x -> if (x > 0 && x % 12 == 0) rent = rent.multiply(ONE + v("rg").divide(HUNDRED, MC), MC); val d = pay + (v("own") over b(12)) - rent; pot = pot.multiply(ONE + ir, MC); side = side.multiply(ONE + ir, MC); if (d.signum() > 0) pot += d else side -= d }
            val value = v("price").multiply((ONE + v("grow").divide(HUNDRED, MC)).pow(yrs, MC), MC); val buy = value - grow(l, -pay, r, yrs * 12) + side; listOf(Out("Ahead after $yrs years", if (buy > pot) "Buying" else "Renting", true), money("By about", (buy - pot).abs(), true), money("Buyer ends with", buy), money("Renter ends with", pot), money("Loan repayment a month", pay)) },
        CalcDef("own", groups[4], "Cost of owning a home", "Beyond the mortgage", listOf(m("mort", "Mortgage a month"), m("rates", "Council rates a year"), m("water", "Water a year"), m("ins", "Insurance a year"), m("strata", "Strata a year", "0"), m("fix", "Repairs a year"))) {
            val x = v("rates") + v("water") + v("ins") + v("strata") + v("fix"); val t = v("mort") * b(12) + x; listOf(money("Total a year", t, true), money("A month", t over b(12)), money("A fortnight", t over b(26)), money("On top of the mortgage a year", x)) },
        CalcDef("fuel", groups[4], "Fuel cost", "For a trip or a year", listOf(n("km", "Kilometres"), n("l", "Litres per 100 km", "8"), m("price", "Fuel price a litre"), n("ppl", "Share between", "1"))) { val lit = v("km") * v("l") over HUNDRED; val x = lit * v("price"); listOf(money("Fuel cost", x, true), money("Each", x over v("ppl")), num("Litres", lit), money("Per kilometre", x over v("km"))) },
        CalcDef("car", groups[4], "Cost of running a car", "Yearly cost and cost per kilometre", listOf(n("km", "Kilometres a year"), n("l", "Litres per 100 km", "8"), m("price", "Fuel price a litre"), m("rego", "Registration a year"), m("ins", "Insurance a year"), m("serv", "Servicing and tyres a year"), m("dep", "Value lost a year", "0"), m("fin", "Finance a month", "0"))) {
            val f = (v("km") * v("l") over HUNDRED) * v("price"); val t = f + v("rego") + v("ins") + v("serv") + v("dep") + v("fin") * b(12); listOf(money("Total a year", t, true), money("Per kilometre", t over v("km"), true), money("A fortnight", t over b(26)), money("Fuel a year", f)) },
        CalcDef("cars", groups[4], "Compare two cars", "Purchase, fuel and upkeep over the years you keep it", listOf(n("km", "Kilometres a year"), n("yrs", "Years you'll keep it", "5"), m("fp", "Fuel price a litre"), m("a", "Car A price"), m("as", "Car A resale value"), n("al", "Car A litres per 100 km"), m("au", "Car A other costs a year"), m("b", "Car B price"), m("bs", "Car B resale value"), n("bl", "Car B litres per 100 km"), m("bu", "Car B other costs a year"))) {
            fun t(x: String) = v(x) - v(x + "s") + ((v("km") * v(x + "l") over HUNDRED) * v("fp") + v(x + "u")) * v("yrs")
            val x = t("a"); val y = t("b"); listOf(Out("Cheaper overall", if (x.cents() == y.cents()) "The same" else if (x < y) "Car A" else "Car B", true), money("By", (x - y).abs(), true), money("Car A total", x), money("Car B total", y), money("Car A a year", x over v("yrs")), money("Car B a year", y over v("yrs"))) },
        CalcDef("finance", groups[4], "Compare car finance", "Two loans, including fees and balloon", listOf(m("amt", "Amount financed"), p("r1", "Loan A rate"), n("y1", "Loan A years", "5"), m("f1", "Loan A fees in total", "0"), m("b1", "Loan A balloon at the end", "0"), p("r2", "Loan B rate"), n("y2", "Loan B years", "5"), m("f2", "Loan B fees in total", "0"), m("b2", "Loan B balloon at the end", "0")), LOAN_NOTE) {
            fun x(k: Int): Pair<BigDecimal, BigDecimal> { val r = v("r$k").divide(b(1200), MC); val n = (v("y$k") * b(12)).whole(); val pv = v("b$k") over (ONE + r).pow(n, MC); val pay = loanPayment(v("amt") - pv, r, n); return pay to pay * b(n) + v("b$k") + v("f$k") }
            val (p1, t1) = x(1); val (p2, t2) = x(2); listOf(Out("Costs less in total", if (t1.cents() == t2.cents()) "The same" else if (t1 < t2) "Loan A" else "Loan B", true), money("By", (t1 - t2).abs(), true), money("Loan A a month", p1), money("Loan B a month", p2), money("Loan A total", t1), money("Loan B total", t2)) },
    )

    private val business = listOf(
        CalcDef("margin", groups[5], "Margin and markup", "Profit on something you sell", listOf(m("cost", "Cost"), m("price", "Selling price"))) { val x = v("price") - v("cost"); listOf(money("Profit", x, true), percent("Margin (share of price)", x * HUNDRED over v("price")), percent("Markup (share of cost)", x * HUNDRED over v("cost"))) },
        CalcDef("price", groups[5], "Price a product", "Materials, power, time, fees and margin", listOf(m("mat", "Materials"), n("hrs", "Your hours"), m("rate", "Your hourly rate"), m("oth", "Power, packaging and other costs", "0"), p("waste", "Allow for failures", "5"), p("fee", "Selling fees", "0"), p("mar", "Profit margin you want", "20"), c("gst", "GST", "Not registered", "Add 10%"))) {
            val cost = (v("mat") + v("oth")).let { it + it.pct(v("waste")) } + v("hrs") * v("rate"); val keep = HUNDRED - v("fee") - v("mar"); require(keep.signum() > 0) { "Fees and margin leave nothing for costs" }; val pr = cost * HUNDRED over keep; val g = if (index("gst") == 1) pr.pct(BigDecimal(TaxData.GST)) else ZERO; listOf(money("Price to charge", pr + g, true), money("Your cost", cost), money("Selling fees", pr.pct(v("fee"))), money("Profit", pr.pct(v("mar")))) + if (g.signum() > 0) listOf(money("GST included", g)) else emptyList() },
        CalcDef("even", groups[5], "Break-even", "Sales needed to cover costs or reach a profit", listOf(m("fix", "Fixed costs a month"), m("price", "Price each"), m("var", "Cost each"), m("goal", "Profit you want a month", "0"))) {
            val u = v("price") - v("var"); require(u.signum() > 0) { "You lose money on each sale at that price" }; fun up(x: BigDecimal) = (x over u).setScale(0, RoundingMode.CEILING)
            listOf(num("Sales to break even", up(v("fix")), places = 0, strong = true), num("Sales for your profit", up(v("fix") + v("goal")), places = 0, strong = true), money("Made on each sale", u), money("Revenue at that level", up(v("fix") + v("goal")) * v("price"))) },
        CalcDef("gst", groups[5], "GST", "Add GST or take it out", listOf(m("amt", "Amount"), c("dir", "This amount", "Doesn't include GST", "Includes GST")), "Uses 10% GST.") { if (index("dir") == 0) { val g = v("amt").pct(BigDecimal(TaxData.GST)); listOf(money("With GST", v("amt") + g, true), money("GST", g)) } else { val g = v("amt") over b(11); listOf(money("Without GST", v("amt") - g, true), money("GST", g)) } },
        CalcDef("bizhour", groups[5], "What your side hustle pays an hour", "After costs", listOf(m("rev", "Sales"), m("cost", "Costs"), n("hrs", "Hours worked, all of them"))) { val x = v("rev") - v("cost"); listOf(money("An hour", x over v("hrs"), true), money("Profit before tax", x)) },
        CalcDef("elec", groups[5], "Electricity to run something", "Printer, laser, heater or server", listOf(n("w", "Watts"), n("hrs", "Hours"), n("rate", "Price per kWh, in dollars"))) { val k = v("w") * v("hrs") over b(1000); listOf(money("Cost", k * v("rate"), true), num("Energy", k, " kWh", 2)) },
        CalcDef("equip", groups[5], "Pay off equipment", "Cost per job to recover a purchase", listOf(m("price", "Equipment cost"), m("resale", "Resale value", "0"), n("life", "Hours it will last"), n("job", "Hours per job", "1"), m("profit", "Profit per job", "0", h = "Before equipment costs"))) { val x = v("price") - v("resale"); listOf(money("Add per job", (x over v("life")) * v("job"), true), money("Per hour", x over v("life"))) + if (v("profit").signum() > 0) listOf(num("Jobs to pay it back", (v("price") over v("profit")).setScale(0, RoundingMode.CEILING), places = 0)) else emptyList() },
        CalcDef("rev", groups[5], "Revenue target", "Sales and customers needed", listOf(m("goal", "Revenue you want a month"), m("sale", "Average sale"), n("rep", "Sales per customer a month", "1"), p("conv", "Enquiries that buy", "25"))) { fun up(x: BigDecimal) = x.setScale(0, RoundingMode.CEILING)
            val s = up(v("goal") over v("sale")); val cu = up(s over v("rep")); listOf(num("Sales a month", s, places = 0, strong = true), num("Customers", cu, places = 0), num("Enquiries", up(cu * HUNDRED over v("conv")), places = 0), num("Sales a week", s * b(12) over W)) },
        CalcDef("replace", groups[5], "Replace your salary", "What a business must earn to match your job", listOf(m("sal", "Salary before tax"), p("sup", "Super your employer pays", TaxData.SUPER), m("cost", "Business costs a year"), p("mar", "Share of sales left after direct costs", "60"), n("wks", "Weeks you'll work", "46"), n("hrs", "Hours you can charge a week", "25")), "Compares pay before tax. Business owners arrange their own tax, super, leave and insurance.") { val need = v("sal") + v("sal").pct(v("sup")) + v("cost"); val r = need * HUNDRED over v("mar"); listOf(money("Sales needed a year", r, true), money("A week worked", r over v("wks")), money("Per hour you charge", r over (v("wks") * v("hrs")), true)) },
    )

    private val shopping = listOf(
        CalcDef("unit", groups[6], "Unit price", "Which size is better value", listOf(m("p1", "Item A price"), n("q1", "Item A size"), m("p2", "Item B price"), n("q2", "Item B size"), m("p3", "Item C price", o = true), n("q3", "Item C size", o = true), c("u", "Sizes are in", "g or mL", "kg or L", "items"))) {
            val big = index("u") == 0; val l = listOf("A" to "1", "B" to "2", "C" to "3").filter { v("p" + it.second).signum() > 0 }.map { it.first to (v("p" + it.second) over v("q" + it.second)) }; val best = l.minBy { it.second }; val worst = l.maxBy { it.second }
            listOf(Out("Best value", if (l.all { it.second.compareTo(best.second) == 0 }) "The same" else "Item ${best.first}", true)) + l.map { money("Item ${it.first} per ${if (big) "100 g or mL" else if (index("u") == 1) "kg or L" else "item"}", it.second * (if (big) HUNDRED else ONE)) } + percent("Saving against the dearest", (worst.second - best.second) * HUNDRED over worst.second) },
        CalcDef("disc", groups[6], "Discount", "Sale price, with a second discount if there is one", listOf(m("price", "Price"), p("off", "Discount"), p("off2", "Then a further", "0"), n("qty", "How many", "1"))) { require(v("off") <= HUNDRED && v("off2") <= HUNDRED) { "A discount can't be more than 100%" }; val a = v("price") - v("price").pct(v("off")); val x = a - a.pct(v("off2")); listOf(money("You pay", x * v("qty"), true), money("You save", (v("price") - x) * v("qty")), money("Each", x)) },
        CalcDef("subs", groups[6], "Regular purchase over time", "What a small habit or subscription adds up to", listOf(m("amt", "Amount"), c("per", "Every", "Month", "Week", "Fortnight", "Four weeks", "Quarter", "Year"), m("alt", "Cheaper alternative", "0", h = "Same frequency"))) { val y = yearly("amt", "per"); val d = y - yearly("alt", "per"); listOf(money("A year", y, true), money("5 years", y * b(5)), money("A week", y over W)) + if (v("alt").signum() > 0) listOf(money("Saved a year by switching", d, true)) else emptyList() },
        CalcDef("hours", groups[6], "Cost in hours of work", "How long you work to pay for it", listOf(m("price", "Price"), m("net", "Take-home pay a week"), n("hrs", "Hours a week", "38"))) { val r = v("net") over v("hrs"); val h = v("price") over r; listOf(num("Hours of work", h, strong = true), num("Working days", h over (v("hrs") over b(5))), money("You take home an hour", r)) },
        CalcDef("use", groups[6], "Cost per use", "Is the better one worth it?", listOf(m("price", "Price"), n("times", "Uses a month"), n("yrs", "Years it lasts"), m("keep", "Upkeep a year", "0"), m("resale", "Resale value", "0"))) { val t = v("price") + v("keep") * v("yrs") - v("resale"); listOf(money("Each use", t over (v("times") * b(12) * v("yrs")), true), money("Total cost", t), money("A year", t over v("yrs"))) },
    )

    private val retire = listOf(
        CalcDef("super", groups[7], "Super projection", "A rough balance at retirement, in today's money", listOf(n("age", "Your age"), n("ret", "Retirement age", "67"), m("bal", "Super balance"), m("sal", "Salary before tax"), p("sg", "Employer super", TaxData.SUPER), m("extra", "Extra you add a year, before tax", "0"), p("ctax", "Tax on contributions", "15"), p("ret2", "Return a year after fees and tax", "6"), p("inf", "Inflation a year", "2.5")), "A projection, not a prediction. Assumes level returns and a salary that rises with inflation. It ignores contribution caps, insurance premiums and the Age Pension. General information only, not financial advice.") {
            val n = i("ret") - i("age"); require(n in 1..80) { "Retirement age must be later than your age" }; val r = ((HUNDRED + v("ret2")) over (HUNDRED + v("inf"))) - ONE; val sg = v("sal").pct(v("sg")); fun net(x: BigDecimal) = x - x.pct(v("ctax"))
            val e = grow(v("bal"), net(sg + v("extra")), r, n); val z = grow(v("bal"), net(sg), r, n)
            listOf(money("At ${i("ret")}, in today's money", e, true), Out("Years to go", "$n"), money("Employer adds a year", sg), money("Difference from your extra", e - z)) },
        CalcDef("retinc", groups[7], "Retirement income", "How much a balance could pay each year", listOf(m("bal", "Balance at retirement"), n("yrs", "Years it must last", "25"), p("ret", "Return a year after fees", "5"), p("inf", "Inflation a year", "2.5"), m("other", "Other income a year", "0", h = "Such as Age Pension, if you know it")), "Runs the balance down to zero with level returns. General information only, not financial advice.") {
            val r = ((HUNDRED + v("ret")) over (HUNDRED + v("inf"))) - ONE; val n = i("yrs"); val x = loanPayment(v("bal"), r, n) + v("other"); listOf(money("A year, in today's money", x, true), money("A fortnight", x over b(26)), money("From your balance", x - v("other"))) },
        CalcDef("nest", groups[7], "How much will I need?", "Balance to fund the income you want", listOf(m("want", "Income you want a year"), m("other", "Other income a year", "0"), n("yrs", "Years it must last", "25"), p("ret", "Return a year after fees", "5"), p("inf", "Inflation a year", "2.5")), "In today's money, with level returns. General information only, not financial advice.") {
            val r = ((HUNDRED + v("ret")) over (HUNDRED + v("inf"))) - ONE; val n = i("yrs"); require(n > 0) { "Enter at least one year" }; val need = (v("want") - v("other")).max(ZERO); val x = if (r.signum() == 0) need * b(n) else need.multiply(ONE - (ONE over (ONE + r).pow(n, MC)), MC) over r; listOf(money("Balance needed", x, true, true)) },
    )

    val all: List<CalcDef> = income + budget + debt + saving + home + business + shopping + retire
    fun byId(id: String) = all.firstOrNull { it.id == id }
    fun visible(d: CalcDef, raw: Map<String, String>) = d.fields.filter { f -> f.onlyIf == null || (raw[f.onlyIf.first] ?: d.fields.first { it.key == f.onlyIf.first }.default) == f.onlyIf.second }

    fun run(d: CalcDef, raw: Map<String, String>): CalcResult = try { CalcResult.Ok(d.run(CalcIn(d, raw))) }
        catch (e: Missing) { CalcResult.Incomplete } catch (e: IllegalArgumentException) { CalcResult.Problem(e.message ?: "Check the numbers") } catch (e: ArithmeticException) { CalcResult.Problem("Those numbers don't work together") }
}
