@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.budgethq.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.budgethq.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

private fun pct(bp: Long) = Money.plain(bp).removeSuffix(".00") + "%"
private fun rate(milli: Int) = java.math.BigDecimal(milli).movePointLeft(3).stripTrailingZeros().toPlainString()
private fun rateOf(t: String): Int? = t.trim().removeSuffix("%").toBigDecimalOrNull()?.movePointRight(3)?.takeIf { it.signum() >= 0 && it <= java.math.BigDecimal(1_000_000) }?.setScale(0, java.math.RoundingMode.HALF_UP)?.toInt()
private fun months(n: Int) = listOfNotNull((n / 12).takeIf { it > 0 }?.let { "$it year${if (it == 1) "" else "s"}" }, (n % 12).takeIf { it > 0 || n == 0 }?.let { "$it month${if (it == 1) "" else "s"}" }).joinToString(" ")
private fun decimal(t: String) = t.filter { it.isDigit() || it == '.' }.take(8)

// --- goals and sinking funds

@Composable fun GoalRow(s: UiState, g: Goals.View, onClick: () -> Unit) {
    val sub = listOfNotNull(when { g.done -> if (g.target.fromBill) "Ready for the next bill" else "Reached"; g.onTrack == false && g.finish != null -> "Behind: ${g.finish!!.nice} at this pace"; g.finish != null -> "On pace for ${g.finish!!.nice}"; else -> "Nothing set aside from pay yet" }, g.target.date?.let { (if (g.target.fromBill) "bill expected " else "due ") + it.nice }).joinToString(" · ")
    Line(g.bucket.name, sub, onClick = onClick) { Column(horizontalAlignment = Alignment.End) { Amount(g.balance); Hint(if (LocalHide.current) "of ••••" else "of ${g.target.amount.money}") } }
    Progress(g.fraction, g.onTrack == false)
    val need = g.neededPerPay; if (!g.done && need != null && need > 0) Hint((if (LocalHide.current) "" else "Needs ${need.money} a pay, getting ${g.plannedPerPay.money}. ") + if (g.milestone > 0) "Past ${g.milestone}%." else "", Modifier.padding(top = 4.dp))
}

@Composable fun GoalsPage(s: UiState, vm: AppVm, go: Go) = Page("Goals and sinking funds", go::back, { IconButton({ go.to("goalform?id=&expense=&name=&target=") }) { Icon(Icons.Default.Add, "Add goal") } }) {
    if (s.goals.isEmpty()) item { Empty("Nothing to save for yet", "Pick something to save towards. The money stays in your own account, in a bucket with a target.", "Add a goal") { go.to("goalform?id=&expense=&name=&target=") } }
    val (funds, goals) = s.goals.partition { it.target.fromBill }
    if (goals.isNotEmpty()) item { Section("Goals"); Panel { goals.forEach { GoalRow(s, it) { go.to("goalform?id=${it.bucket.id}&expense=&name=&target=") } } } }
    if (funds.isNotEmpty()) item { Section("Sinking funds"); Panel { Hint("Each one follows its bill. The target changes when the prediction does."); funds.forEach { GoalRow(s, it) { go.to("goalform?id=${it.bucket.id}&expense=&name=&target=") } } } }
    val ideas = Goals.sinkingFundIdeas(s.books, s.today, s.spaces).take(6)
    if (ideas.isNotEmpty()) item { Section("Worth saving up for"); Panel { Hint("Bills that come around less often, so they're easy to forget."); ideas.forEach { (e, p) -> Line(e.name, "Next around ${p.date.nice}", onClick = { go.to("goalform?id=&expense=${e.id}&name=&target=") }) { Column(horizontalAlignment = Alignment.End) { Amount(p.amount, prefix = "≈ "); Text("Start a fund", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) } } } } }
    item { Hint("Setting money aside isn't spending. It only counts as spending when the bill or purchase is paid.") }
}

@Composable fun GoalForm(s: UiState, vm: AppVm, go: Go, old: Bucket?, expense: String, name0: String, target0: Long?) { val b = s.books
    val e = b.expenses.firstOrNull { it.id == (old?.expenseId ?: expense) }; val fund = e != null && old?.targetMinor == null
    val accs = b.accounts.filter { !it.archived && !it.type.liability }
    var name by rememberText(old?.name ?: e?.let { "${it.name} fund" } ?: name0); var acc by rememberSaveable { mutableStateOf(old?.accountId ?: e?.accountId?.takeIf { x -> accs.any { it.id == x } } ?: accs.firstOrNull()?.id) }
    var tgt by rememberText((old?.targetMinor ?: target0)?.let(Money::plain).orEmpty()); var dated by rememberSaveable { mutableStateOf(old?.targetDate != null) }; var date by rememberDate(old?.targetDate ?: s.today.plusMonths(6)); var pri by rememberSaveable { mutableIntStateOf(old?.priority ?: 0) }; var notes by rememberText(old?.notes.orEmpty())
    val inc = b.incomes.filter { it.active && !it.oneOff && it.participantId == s.me.id && it.accountId == acc }; fun ruled(i: IncomeSource) = b.allocRules.any { it.incomeId == i.id && it.bucketId == old?.id }
    val hasRule = old != null && inc.any(::ruled); var auto by rememberSaveable { mutableStateOf(if (old == null) true else hasRule) }
    val t = Money.parse(tgt); val bal = old?.let { s.buckets[it.id] } ?: 0; val canAuto = (fund || dated) && inc.isNotEmpty()
    FormPage(when { old == null && fund -> "New sinking fund"; old == null -> "New goal"; else -> old.name }, go::back, "Save", name.isNotBlank() && acc != null && (fund || t != null && t > 0), {
        val k = (old ?: Bucket(accountId = acc!!, name = name, kind = if (fund) BucketKind.BILLS else BucketKind.RESERVED, sort = b.buckets.size, expenseId = e?.id)).copy(name = name.trim(), targetMinor = if (fund) null else t, targetDate = if (dated && !fund) date else null, priority = pri, notes = notes.trim())
        vm.run("Saved", go::back) { vm.repo.saveBucket(k)
            if (canAuto && auto && !hasRule) inc.first().let { i -> vm.repo.setRules(i.id, startingRules(b, i) + AllocRule(incomeId = i.id, bucketId = k.id, mode = AllocMode.TARGET)) }
            if (hasRule && !auto) inc.filter(::ruled).forEach { i -> vm.repo.setRules(i.id, b.allocRules.filter { it.incomeId == i.id && it.bucketId != k.id }) } }
    }, { if (old != null) IconButton({ if (bal != 0L) vm.say("Move the ${bal.money} out first") else vm.run("Removed", go::back, { vm.repo.saveBucket(old) }) { vm.repo.saveBucket(old.copy(archived = true)) } }) { Icon(Icons.Default.Delete, "Remove") } }) {
        if (accs.isEmpty()) { Notice("Add an account first.", onClick = { go.to("accountform?id=") }, action = "Add"); return@FormPage }
        s.goals.firstOrNull { it.bucket.id == old?.id }?.let { g -> Panel { GoalRow(s, g) {}; Spacer(Modifier.height(8.dp)); FilledTonalButton({ go.to("bucketmove/${old!!.accountId}?to=${old.id}") }) { Text("Add or take out money") } } }
        TextInput("Name", name, { name = it }); if (old == null) Pick("Keep it in", accs, accs.firstOrNull { it.id == acc }, { it?.name ?: "Choose" }, { acc = it?.id })
        if (fund) { val p = ExpenseIntel.predictNext(b, e!!, s.today); Hint(if (p != null) "Saves for ${e.name}: about ${if (LocalHide.current) "••••" else p.amount.money} around ${p.date.nice}. The target updates as the prediction changes." else "Set how often ${e.name} is due so EverKit knows what to save.") }
        else { MoneyInput("Target", tgt, { tgt = it }); Toggle("Set a date", null, dated) { dated = it }; if (dated) DateInput("Reach it by", date, { date = it }) }
        if (canAuto) Toggle("Put aside from each pay", "Adds what it needs to reach the target in time to your payday plan. You confirm it on payday.", auto) { auto = it } else if (inc.isNotEmpty()) Hint("Set a date and EverKit can work out how much to put aside each pay.")
        Pick("Priority", listOf(0, 1, 2, 3), pri, { listOf("Not set", "High", "Medium", "Low")[it] }, { pri = it }); TextInput("Notes (optional)", notes, { notes = it }, single = false)
    } }

/** Existing rules, or the plain percentages turned into rules so that adding one never drops them. */
fun startingRules(b: Books, i: IncomeSource): List<AllocRule> = b.allocRules.filter { it.incomeId == i.id }.ifEmpty { b.buckets.filter { it.accountId == i.accountId && !it.archived && it.percentBp > 0 }.map { AllocRule(incomeId = i.id, bucketId = it.id, mode = AllocMode.PERCENT, value = it.percentBp.toLong()) } }

// --- pay rules and budgeting methods

private fun describe(r: AllocRule) = listOfNotNull(when (r.mode) { AllocMode.PERCENT -> "${pct(r.value)} of the pay"; AllocMode.FIXED -> r.value.money; AllocMode.FILL -> "Top up to ${r.value.money}"; else -> r.mode.label }, r.minMinor?.let { "at least ${it.money}" }, r.maxMinor?.let { "at most ${it.money}" }, r.ifAtLeast?.let { "only if the pay is ${it.money} or more" }).joinToString(", ")

@Composable fun RulesPage(s: UiState, vm: AppVm, go: Go, i: IncomeSource) { val b = s.books; val bk = b.buckets.filter { it.accountId == i.accountId && !it.archived }; var rules by remember(i.id) { mutableStateOf(startingRules(b, i)) }; var edit by remember { mutableStateOf<Pair<Int, AllocRule>?>(null) }; var clear by remember { mutableStateOf(false) }
    val steps = remember(rules, b) { Allocations.forPay(b.copy(allocRules = rules), i, i.amountMinor, i.accountId.orEmpty(), s.today, maxOf(s.today, i.nextDate)) }.associateBy { it.rule?.id }; val left = i.amountMinor - steps.values.sumOf { it.amount }
    fun move(n: Int, d: Int) { rules = rules.toMutableList().apply { add(n + d, removeAt(n)) } }
    Page("Payday plan", go::back, { if (b.allocRules.any { it.incomeId == i.id }) IconButton({ clear = true }) { Icon(Icons.Default.Delete, "Remove plan") } }, bottom = { Surface(color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Alignment.Center) { Button({ vm.run("Payday plan saved", go::back) { vm.repo.setRules(i.id, rules) } }, Modifier.widthIn(max = 688.dp).fillMaxWidth().height(50.dp), rules.isNotEmpty()) { Text("Save") } } } }) {
        item { Text(i.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold); Hint("Goes in order from the top. \"Whatever is left\" always runs last. You check the amounts each payday before anything is recorded.") }
        if (i.accountId == null) { item { Notice("Choose which account this pay goes into first.", onClick = { go.to("incomeform?id=${i.id}") }, action = "Edit") }; return@Page }
        if (bk.isEmpty()) item { Empty("No buckets yet", "Rules send money to buckets. Start with a budgeting method, or add your own.", "Choose a method") { go.to("method?income=${i.id}") } }
        itemsIndexed(rules, { _, r -> r.id }) { n, r -> val x = steps[r.id]; Panel(onClick = { edit = n to r }) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(bk.firstOrNull { it.id == r.bucketId }?.name ?: "Removed bucket", fontWeight = FontWeight.Medium); Hint(if (LocalHide.current) r.mode.label else describe(r)); if (x != null && x.short > 0) Text("${x.short.money} short this pay", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Amount(x?.amount ?: 0); Column { IconButton({ move(n, -1) }, enabled = n > 0) { Icon(Icons.Default.KeyboardArrowUp, "Move up") }; IconButton({ move(n, 1) }, enabled = n < rules.lastIndex) { Icon(Icons.Default.KeyboardArrowDown, "Move down") } } } } }
        if (bk.isNotEmpty()) item { FilledTonalButton({ edit = -1 to AllocRule(incomeId = i.id, bucketId = (bk.firstOrNull { k -> rules.none { it.bucketId == k.id } } ?: bk.first()).id, mode = AllocMode.PERCENT, value = 1000) }) { Text("Add rule") } }
        item { Panel { Fact("Usual pay", i.amountMinor); Fact("Given a job", i.amountMinor - left); Fact("Left over", left, true) } }
    }
    if (clear) Confirm("Remove this payday plan?", "Buckets and their balances stay. Bucket percentages are used again.", "Remove", { vm.run("Payday plan removed", go::back) { vm.repo.setRules(i.id, emptyList()) } }, { clear = false })
    edit?.let { (n, r0) -> var r by remember(r0) { mutableStateOf(r0) }; var v by remember(r0) { mutableStateOf(if (r0.mode in setOf(AllocMode.PERCENT, AllocMode.FIXED, AllocMode.FILL)) Money.plain(r0.value).removeSuffix(".00") else "") }; var lo by remember(r0) { mutableStateOf(r0.minMinor?.let(Money::plain).orEmpty()) }; var hi by remember(r0) { mutableStateOf(r0.maxMinor?.let(Money::plain).orEmpty()) }; var cond by remember(r0) { mutableStateOf(r0.ifAtLeast?.let(Money::plain).orEmpty()) }; var more by remember(r0) { mutableStateOf(r0.minMinor != null || r0.maxMinor != null || r0.ifAtLeast != null) }
        val needs = r.mode in setOf(AllocMode.PERCENT, AllocMode.FIXED, AllocMode.FILL); val x = Money.parse(v); fun opt(t: String) = if (t.isBlank()) null else Money.parse(t)
    val bad = needs && (x == null || x < 0 || r.mode == AllocMode.PERCENT && x > 10_000) || listOf(lo, hi, cond).any { it.isNotBlank() && Money.parse(it) == null }
        ModalBottomSheet({ edit = null }, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Pick("Bucket", bk, bk.firstOrNull { it.id == r.bucketId } ?: bk.first(), { it.name }, { r = r.copy(bucketId = it.id) }); Pick("Gets", AllocMode.entries, r.mode, { it.label }, { r = r.copy(mode = it) })
            if (r.mode == AllocMode.PERCENT) TextInput("Percent", v, { v = decimal(it) }, keyboard = KeyboardType.Decimal) else if (needs) MoneyInput("Amount", v, { v = it })
            if (more) { MoneyInput("At least (optional)", lo, { lo = it }); MoneyInput("At most (optional)", hi, { hi = it }); MoneyInput("Only if the pay is at least (optional)", cond, { cond = it }) } else TextButton({ more = true }) { Text("Limits and conditions") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Button({ val y = r.copy(value = if (needs) x!! else 0, minMinor = opt(lo), maxMinor = opt(hi), ifAtLeast = opt(cond)); rules = if (n < 0) rules + y else rules.map { if (it.id == r0.id) y else it }; edit = null }, enabled = !bad) { Text("Done") }; if (n >= 0) OutlinedButton({ rules = rules.filter { it.id != r0.id }; edit = null }) { Text("Remove") } }
        } } }
}

@Composable fun MethodPage(s: UiState, vm: AppVm, go: Go, income0: String) { val b = s.books; val incs = b.incomes.filter { it.active && it.participantId == s.me.id }; val accs = b.accounts.filter { !it.archived && !it.type.liability }
    var inc by rememberSaveable { mutableStateOf(income0.ifEmpty { incs.firstOrNull()?.id.orEmpty() }) }; val i = incs.firstOrNull { it.id == inc }; var acc by rememberSaveable(inc) { mutableStateOf(i?.accountId ?: accs.firstOrNull()?.id) }; var m by rememberSaveable { mutableStateOf<Method?>(null) }; var ask by remember { mutableStateOf(false) }
    val c = remember(b, i, s.today) { i?.let { Methods.commitments(b, it, s.today) } }; val base = remember(m, c) { if (m != null && c != null) Methods.parts(m!!, c) else emptyList() }; var vals by remember(base) { mutableStateOf(base.map { Money.plain(it.value).removeSuffix(".00") }) }
    val typed = vals.map { Money.parse(it) }; val parts = if (typed.size == base.size) base.mapIndexed { n, p -> p.copy(value = typed[n] ?: 0) } else base; val due = remember(b, i, s.today) { i?.let { Methods.billsBeforeNextPay(b, it, s.today) } ?: 0 }
    val steps = if (i != null) Methods.preview(i.amountMinor, parts, due) else emptyList(); val left = (i?.amountMinor ?: 0) - steps.sumOf { it.amount }; val short = steps.sumOf { it.short }; val has = b.allocRules.any { it.incomeId == inc }
    val apply = { vm.run("Budget set up. Buckets fill on your next payday.", { go.back() }) { vm.repo.applyMethod(i!!, acc!!, parts) } }
    Page("Budgeting method", go::back, bottom = { if (m != null && i != null) Surface(color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Alignment.Center) { Button({ if (has) ask = true else apply() }, Modifier.widthIn(max = 688.dp).fillMaxWidth().height(50.dp), acc != null && typed.all { it != null && it >= 0 }) { Text("Use this for ${i.name}") } } } }) {
        if (i == null) { item { Empty("Add your pay first", "A budgeting method splits each pay, so EverKit needs to know what you earn.", "Add income") { go.to("incomeform?id=") } }; return@Page }
        if (accs.isEmpty()) { item { Empty("Add an account first", "Buckets live inside one of your accounts.", "Add account") { go.to("accountform?id=") } }; return@Page }
        item { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { if (incs.size > 1) Pick("Income", incs, i, { it.name }, { inc = it.id }); if (accs.size > 1) Pick("Paid into", accs, accs.firstOrNull { it.id == acc } ?: accs.first(), { it.name }, { acc = it.id }); if (incs.size > 1) Hint("Each income can use a different method.") } }
        items(Method.entries, { it.name }) { x -> val on = x == m; Panel(onClick = { m = if (on) null else x }, color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.label, fontWeight = FontWeight.SemiBold); Text(x.about, style = MaterialTheme.typography.bodySmall) }; RadioButton(on, null) }
            if (on) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { parts.forEachIndexed { n, p -> when (p.mode) { AllocMode.PERCENT -> TextInput("${p.name}, %", vals.getOrElse(n) { "" }, { t -> vals = vals.toMutableList().also { it[n] = decimal(t) } }, support = if (LocalHide.current) null else steps[n].amount.money, keyboard = KeyboardType.Decimal); AllocMode.FIXED -> MoneyInput("${p.name}, each pay", vals.getOrElse(n) { "" }, { t -> vals = vals.toMutableList().also { it[n] = t } }, support = steps[n].short.takeIf { it > 0 }?.let { "${it.money} more than this pay covers" }); else -> Fact("${p.name}: ${p.mode.label.lowercase()}", steps[n].amount) } }
                Fact(if (left == 0L) "Every dollar has a job" else "Not given a job", left, true) } } }
        if (m != null && c != null) { val need = c.bills + c.debts; val given = parts.indices.filter { parts[it].kind == BucketKind.BILLS }.sumOf { steps[it].amount }
            item { Panel { Text("Check it against real life", style = MaterialTheme.typography.titleSmall); Fact("Your regular bills and repayments, per pay", need); if (c.budgeted > 0) Fact("Your category budgets, per pay", c.budgeted); Fact("This method gives bills", given, true) } }
            if (short > 0) item { Notice("These amounts add up to ${short.money} more than the pay. The ones at the bottom would miss out.", Icons.Default.Warning) }
            if (given < need && m != Method.SURVIVAL) item { Notice("Bills need about ${(need - given).money} more each pay than this gives them. Raise their share, or expect to dip into another bucket.", Icons.Default.Warning) } }
        item { Hint("These are common approaches, not financial advice. EverKit isn't linked to the people or companies behind them."); if (has) TextButton({ go.to("rules/$inc") }) { Text("Edit the current payday plan instead") } }
    }
    if (ask) Confirm("Replace the current payday plan?", "Rules for ${i?.name} are replaced. Your buckets and the money in them stay." + (s.goals.filter { g -> !g.done && b.allocRules.any { it.incomeId == inc && it.bucketId == g.bucket.id } && parts.none { it.name.equals(g.bucket.name, true) } }.takeIf { it.isNotEmpty() }?.let { l -> " ${l.joinToString { it.bucket.name }} will stop getting money from this pay unless you add ${if (l.size == 1) "it" else "them"} to the new plan." } ?: ""), "Replace", { apply() }, { ask = false }) }

// --- debts

@Composable fun DebtsPage(s: UiState, vm: AppVm, go: Go) { val b = s.books; val accs = s.accounts.filter { it.type.liability }; val plan = remember(b, s.today, s.space) { Debts.planDebts(b, s.today, s.spaces) }; var extra by rememberText(); val saved = b.debts.filter { d -> plan.any { it.id == d.accountId } }.sumOf { Debts.monthly(it.extraMinor, it.unit, it.every) }; val e = if (extra.isBlank()) saved else Money.parse(extra) ?: 0; var st by rememberSaveable { mutableStateOf(Debts.Strategy.AVALANCHE) }
    val res by produceState<Pair<Debts.Plan, Map<Debts.Strategy, Debts.Plan>>?>(null, plan, e) { value = withContext(Dispatchers.Default) { Debts.plan(plan, 0, null) to Debts.Strategy.entries.associateWith { Debts.plan(plan, e, it) } } }
    Page("Debts", go::back, { IconButton({ go.to("accountform?id=") }) { Icon(Icons.Default.Add, "Add debt account") } }) {
        if (accs.isEmpty()) { item { Empty("No debts here", "Add a loan, card or buy now, pay later account to see when it could be paid off.", "Add one") { go.to("accountform?id=") } }; return@Page }
        item { Panel { Text("You owe", style = MaterialTheme.typography.titleSmall); Amount(accs.sumOf { Debts.owed(b, it.id, s.balances) }, style = MaterialTheme.typography.headlineLarge, weight = FontWeight.Bold) } }
        items(accs, { it.id }) { a -> val d = b.debts.firstOrNull { it.accountId == a.id }; val o = Debts.owed(b, a.id, s.balances); Panel(onClick = { go.to(if (d == null) "debtform/${a.id}" else "debt/${a.id}") }) {
            Line(a.name, if (d == null) "Add the rate and repayment to see a payoff date" else "${rate(Debts.rateOn(d, s.today))}% · ${Recurrence.describe(d.unit, d.every).lowercase()} repayments") { Amount(o) }
            d?.originalMinor?.takeIf { it > 0 }?.let { Progress(1f - o.toFloat() / it); Hint("${((1 - o.toDouble() / it) * 100).toInt().coerceIn(0, 100)}% paid off") } } }
        val r = res; if (plan.isNotEmpty() && r != null) { item { Section("Payoff plan") }; item { MoneyInput("Extra you can pay a month", extra, { extra = it }, support = if (extra.isBlank() && saved > 0) "Using the ${saved.money} already in your repayments" else null) }
            if (plan.size > 1) item { Chips(Debts.Strategy.entries, st, { it.label }) { st = it }; Hint(st.about) }
            val x = r.second[st]!!; val now = r.first
            item { Panel { Fact("Debt free", x.months?.let { YearMonth.from(s.today).plusMonths(it.toLong()).let { m -> "${m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${m.year}" } } ?: "Never at these payments", true); if (x.months != null) { Fact("Time", months(x.months!!)); Fact("Interest from here", x.interest); if (x.fees > 0) Fact("Fees from here", x.fees) }
                if (now.months == null) Hint("Paying only the regular amounts never clears these.") else if (x.months != null && (now.interest - x.interest > 0)) { Fact("Interest saved against regular repayments", now.interest - x.interest); Fact("Sooner by", months(now.months!! - x.months!!)) } } }
            if (plan.size > 1) { item { Panel { Text("Order they finish", style = MaterialTheme.typography.titleSmall); plan.sortedBy { x.clearedIn[it.id] ?: 9999 }.forEach { p -> Fact(b.accounts.first { it.id == p.id }.name, x.clearedIn[p.id]?.let { months(it) } ?: "Not cleared") } } }
                if (st == Debts.Strategy.CUSTOM) item { val order = plan.sortedWith(compareBy({ it.priority }, { it.balance })).map { it.id }; Panel { Text("Your order", style = MaterialTheme.typography.titleSmall); order.forEachIndexed { n, id -> Row(verticalAlignment = Alignment.CenterVertically) { Text("${n + 1}. ${b.accounts.first { it.id == id }.name}", Modifier.weight(1f)); IconButton({ vm.run("") { vm.repo.orderDebts(order.toMutableList().apply { add(n - 1, removeAt(n)) }) } }, enabled = n > 0) { Icon(Icons.Default.KeyboardArrowUp, "Move up") } } } } } }
            item { Hint("Estimates in monthly steps. Money freed when a debt finishes goes to the next one. Your lender's terms always come first.") } }
    } }

@Composable fun DebtPage(s: UiState, vm: AppVm, go: Go, a: Account, d: Debt) { val b = s.books; val o = Debts.owed(b, a.id, s.balances); var more by rememberText(); val add = Money.parse(more)?.takeIf { it > 0 } ?: 0; var all by rememberSaveable { mutableStateOf(false) }
    val base = remember(d, o, s.today) { Debts.outlook(o, Debts.terms(d), s.today) }; val x = remember(base, add) { if (add == 0L) base else Debts.outlook(o, Debts.terms(d, d.extraMinor + add), s.today) }
    Page(a.name, go::back, { IconButton({ go.to("debtform/${a.id}") }) { Icon(Icons.Default.Edit, "Edit loan details") } }) {
        item { Panel { Text("You owe", style = MaterialTheme.typography.titleSmall); Amount(o, style = MaterialTheme.typography.headlineLarge, weight = FontWeight.Bold); d.originalMinor?.takeIf { it > 0 }?.let { Progress(1f - o.toFloat() / it); if (!LocalHide.current) Hint("Started at ${it.money}") }; Fact("Rate", "${rate(Debts.rateOn(d, s.today))}% a year"); if (d.promoRateMilli != null && d.promoUntil?.isBefore(s.today) == false) Hint("Promotional rate until ${d.promoUntil!!.nice}, then ${rate(d.rateMilli)}%"); if (o > 0) Fact("Next repayment, ${d.nextDue.nice}", minOf(d.repaymentMinor + d.extraMinor, x.rows.firstOrNull()?.payment ?: 0)) } }
        item { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ go.to("repay/${a.id}") }, enabled = o > 0) { Text("Record repayment") }; OutlinedButton({ go.to("account/${a.id}") }) { Text("Transactions") }; if (d.repaymentMinor > 0) OutlinedButton({ vm.prefill = mapOf("amt" to Money.plain(o), "r1" to rate(d.rateMilli), "pay" to Money.plain(Debts.monthly(d.repaymentMinor + d.extraMinor, d.unit, d.every))); go.to("calc/refi?saved=") }) { Text("Compare refinancing") } } }
        if (o == 0L) { item { Notice("Paid off.", Icons.Default.CheckCircle) }; return@Page }
        item { Section("If you keep going") }; item { MoneyInput("Try paying extra each time", more, { more = it }, support = if (d.extraMinor > 0) "On top of the ${d.extraMinor.money} you already add" else null) }
        item { Panel { Fact("Paid off", x.payoff?.nice ?: "Never at this repayment", true); if (x.payoff != null) { Fact("Interest from here", x.interest); if (x.fees > 0) Fact("Fees from here", x.fees); Fact("Total still to pay", x.paid); if (add > 0 && base.payoff != null) { Fact("Interest saved", base.interest - x.interest, true); Fact("Sooner by", "${java.time.temporal.ChronoUnit.DAYS.between(x.payoff, base.payoff)} days") } } else Text("The repayment doesn't cover the interest, so the balance isn't falling.", color = MaterialTheme.colorScheme.error) } }
        if (x.payoff != null && x.rows.size > 1) item { Panel { BalanceChart(listOf(DayPoint(s.today, o)) + x.rows.map { DayPoint(it.date, it.balance) }, 0, low = false) } }
        if (add > 0) item { FilledTonalButton({ vm.run("Extra repayment saved", undo = { vm.repo.saveDebt(d) }) { vm.repo.saveDebt(d.copy(extraMinor = d.extraMinor + add)) }; more = "" }) { Text("Plan to pay this extra") } }
        item { Section("Repayment schedule", if (x.rows.size > 12) (if (all) "Show less" else "Show all ${x.rows.size}") else null) { all = !all } }
        items(if (all) x.rows else x.rows.take(12)) { r -> Panel { Fact(r.date.nice, r.payment, true); if (!LocalHide.current) Hint("Principal ${r.principal.money} · interest ${r.interest.money}" + (if (r.fee > 0) " · fee ${r.fee.money}" else "") + " · leaves ${r.balance.money}") } }
        item { Hint("An estimate. Interest is worked out daily from today's balance and added at each repayment. Your lender's figures and terms are the ones that count.") }
    } }

@Composable fun DebtForm(s: UiState, vm: AppVm, go: Go, a: Account) { val b = s.books; val old = b.debts.firstOrNull { it.accountId == a.id }; var r by rememberText(old?.let { rate(it.rateMilli) }.orEmpty()); var pay by rememberText(old?.let { Money.plain(it.repaymentMinor) }.orEmpty()); var unit by rememberSaveable { mutableStateOf(old?.unit ?: Cycle.MONTH) }; var every by rememberSaveable { mutableIntStateOf(old?.every ?: 1) }; var next by rememberDate(old?.nextDue ?: s.today.plusDays(7)); var extra by rememberText(old?.extraMinor?.takeIf { it > 0 }?.let(Money::plain).orEmpty()); var fee by rememberText(old?.feeMinor?.takeIf { it > 0 }?.let(Money::plain).orEmpty()); var orig by rememberText(old?.originalMinor?.let(Money::plain).orEmpty())
    var promo by rememberSaveable { mutableStateOf(old?.promoRateMilli != null) }; var pr by rememberText(old?.promoRateMilli?.let { rate(it) } ?: "0"); var pu by rememberDate(old?.promoUntil ?: s.today.plusMonths(6)); var fc by rememberSaveable { mutableStateOf(old?.inForecast ?: true) }; var from by rememberSaveable { mutableStateOf(old?.payFromId ?: b.accounts.firstOrNull { !it.archived && it.type.liquid && !it.type.liability }?.id) }; var notes by rememberText(old?.notes.orEmpty()); var del by remember { mutableStateOf(false) }
    val rv = rateOf(r); val p = Money.parse(pay); fun opt(t: String) = if (t.isBlank()) 0L else Money.parse(t)
    val ex = opt(extra); val f = opt(fee); val og = opt(orig); val prv = rateOf(pr); val src = b.accounts.filter { !it.archived && !it.type.liability }
    FormPage("${a.name} details", go::back, "Save", rv != null && p != null && p > 0 && ex != null && ex >= 0 && f != null && f >= 0 && og != null && og >= 0 && (!promo || prv != null), {
        val d = (old ?: Debt(a.id, rv!!, p!!, unit, every, next, next)).copy(rateMilli = rv!!, repaymentMinor = p!!, unit = unit, every = every, anchor = if (old != null && old.nextDue == next && old.unit == unit && old.every == every) old.anchor else next, nextDue = next, extraMinor = ex!!, feeMinor = f!!, originalMinor = og!!.takeIf { it > 0 }, promoRateMilli = if (promo) prv else null, promoUntil = if (promo) pu else null, inForecast = fc, payFromId = from, notes = notes.trim())
        vm.run("Saved", { go.back(); if (old == null) go.to("debt/${a.id}") }) { vm.repo.saveDebt(d) } }, { if (old != null) IconButton({ del = true }) { Icon(Icons.Default.Delete, "Remove loan details") } }) {
        TextInput("Interest rate, % a year", r, { r = decimal(it) }, support = "Use 0 for interest-free", keyboard = KeyboardType.Decimal); MoneyInput("Required repayment", pay, { pay = it }); CyclePick("How often", unit, every, false) { u, n -> unit = u!!; every = n }; DateInput("Next repayment", next, { next = it }); MoneyInput("Extra you add each time (optional)", extra, { extra = it }); MoneyInput("Lender fee with each repayment (optional)", fee, { fee = it }); MoneyInput("Original amount (optional)", orig, { orig = it }, support = "Shows how far you've come")
        Toggle("Promotional or interest-free period", null, promo) { promo = it }; if (promo) { TextInput("Rate during the period, %", pr, { pr = decimal(it) }, keyboard = KeyboardType.Decimal); DateInput("Last day of the period", pu, { pu = it }) }
        Pick("Paid from", listOf<Account?>(null) + src, src.firstOrNull { it.id == from }, { it?.name ?: "An account not tracked here" }, { from = it?.id }); Toggle("Include in safe to spend", "Turn off if you already track this repayment as a regular bill, so it isn't counted twice", fc) { fc = it }; TextInput("Notes (optional)", notes, { notes = it }, single = false)
        Hint("On a hardship or repayment arrangement? Enter the agreed repayment and next date here, and change them when it ends.")
    }
    if (del) Confirm("Remove loan details?", "The account, its balance and its transactions stay.", "Remove", { vm.run("Removed", { go.back(); go.back() }, { vm.repo.saveDebt(old!!) }) { vm.repo.deleteDebt(a.id) } }, { del = false }) }

@Composable fun RepayForm(s: UiState, vm: AppVm, go: Go, a: Account, d: Debt) { val o = Debts.owed(s.books, a.id, s.balances); var amt by rememberText(Money.plain(minOf(d.repaymentMinor + d.extraMinor, o))); var int by rememberText(); var fee by rememberText(d.feeMinor.takeIf { it > 0 }?.let(Money::plain).orEmpty()); var date by rememberDate(s.today); val src = s.books.accounts.filter { !it.archived && !it.type.liability }; var from by rememberSaveable { mutableStateOf(d.payFromId?.takeIf { x -> src.any { it.id == x } }) }; var counts by rememberSaveable { mutableStateOf(!d.nextDue.isAfter(s.today.plusDays(10))) }
    val v = Money.parse(amt); fun opt(t: String) = if (t.isBlank()) 0L else Money.parse(t)
    val i = opt(int); val f = opt(fee); val ok = v != null && v > 0 && i != null && i >= 0 && f != null && f >= 0
    FormPage("Record repayment", go::back, "Save", ok, { vm.run("Repayment recorded", go::back) { vm.repo.repayDebt(d, a.spaceId, v!!, i!!, f!!, date, from, counts) } }) {
        MoneyInput("Amount paid", amt, { amt = it }); DateInput("Paid on", date, { date = it }); Pick("From", listOf<Account?>(null) + src, src.firstOrNull { it.id == from }, { it?.name ?: "An account not tracked here" }, { from = it?.id })
        Toggle("This is the repayment due ${d.nextDue.nice}", "Turn off if it's an extra payment", counts) { counts = it }
        MoneyInput("Interest added since last time (optional)", int, { int = it }, support = "From your statement"); MoneyInput("Fees added (optional)", fee, { fee = it })
        if (ok) Panel { Fact("Owing now", o); if (i!! + f!! > 0) Fact("Interest and fees", i + f); Fact("Repayment", -v!!); Fact("Owing after", o + i + f - v, true) }
        Hint("The repayment itself isn't counted as spending, because you're paying back what you already owe. Interest and fees are.")
    } }

// --- calendar

@Composable private fun kindColour(k: Agenda.Kind): Color = when (k) { Agenda.Kind.PAY -> MaterialTheme.colorScheme.primary; Agenda.Kind.BILL -> MaterialTheme.colorScheme.error; Agenda.Kind.ESTIMATE -> Color(0xFFD08A1E); Agenda.Kind.DEBT -> Color(0xFF8E6BD1); Agenda.Kind.GOAL -> Color(0xFF3C8DD9); Agenda.Kind.REMINDER -> MaterialTheme.colorScheme.onSurfaceVariant; Agenda.Kind.DONE -> MaterialTheme.colorScheme.outline }

@Composable fun CalendarPage(s: UiState, vm: AppVm, go: Go) { val b = s.books; var view by rememberSaveable { mutableStateOf("Month") }; var at by rememberDate(s.today); var off by rememberSaveable { mutableStateOf(setOf<String>()) }; var person by rememberSaveable { mutableStateOf<String?>(null) }; var acc by rememberSaveable { mutableStateOf<String?>(null) }; var filters by rememberSaveable { mutableStateOf(false) }
    // Pay cycles run from one of your paydays to the day before the next.
    val pay = b.incomes.firstOrNull { it.active && !it.oneOff && it.participantId == s.me.id }
    val (from, to) = remember(view, at, pay, s.today) { when (view) { "Month" -> YearMonth.from(at).let { it.atDay(1) to it.atEndOfMonth() }; "Week" -> at.minusDays(at.dayOfWeek.value - 1L).let { it to it.plusDays(6) }; "Pay cycle" -> if (pay != null) Recurrence.period(pay.anchor, pay.unit, pay.every, at) else at to at.plusDays(13); else -> at to at.plusDays(59) } }
    val items by produceState<List<Agenda.Item>?>(null, b, from, to, s.space, s.today) { value = withContext(Dispatchers.Default) { Agenda.items(b, s.today, from, to, s.spaces) } }
    val shown = items.orEmpty().filter { it.kind.name !in off && (person == null || it.personId == person) && (acc == null || it.accountId == acc) }; val byDay = shown.groupBy { it.date }
    fun step(n: Long) { at = when (view) { "Month" -> YearMonth.from(at).plusMonths(n).let { m -> if (m == YearMonth.from(s.today)) s.today else m.atDay(1) }; "Week" -> at.plusWeeks(n); "Pay cycle" -> if (n > 0) to.plusDays(1) else from.minusDays(1); else -> at.plusDays(60 * n) } }
    Page("Calendar", go::back, { IconButton({ filters = !filters }) { Icon(Icons.Default.FilterList, "Filters") }; IconButton({ go.to("reminderform?id=&date=$at") }) { Icon(Icons.Default.Add, "Add reminder") } }) {
        item { Chips(listOf("Month", "Week", "Pay cycle", "Agenda"), view, { it }) { view = it; at = s.today } }
        if (filters) item { Panel { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Agenda.Kind.entries.forEach { k -> FilterChip(k.name !in off, { off = if (k.name in off) off - k.name else off + k.name }, { Text(k.label) }) } }
            if (b.participants.size > 1) Pick("Person", listOf<Participant?>(null) + b.participants, b.participants.firstOrNull { it.id == person }, { it?.name ?: "Everyone" }, { person = it?.id }); Spacer(Modifier.height(8.dp)); Pick("Account", listOf<Account?>(null) + b.accounts.filter { !it.archived }, b.accounts.firstOrNull { it.id == acc }, { it?.name ?: "Any account" }, { acc = it?.id }) } }
        item { Row(verticalAlignment = Alignment.CenterVertically) { IconButton({ step(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier") }; Text(if (view == "Month") "${at.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${at.year}" else "${from.nice} to ${to.nice}", Modifier.weight(1f).clickable(onClickLabel = "Go to today") { at = s.today }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center); IconButton({ step(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later") } } }
        if (view == "Month") { item { MonthGrid(from, at, s.today, byDay) { at = it } }
            item { Section(if (at == s.today) "Today" else at.nice) }; val l = byDay[at].orEmpty(); item { Panel { if (l.isEmpty()) Text(if (items == null) "Loading" else "Nothing on this day."); l.forEach { AgendaRow(it, go) } } } }
        val whose = person ?: s.me.id; val sumIn = shown.filter { it.kind == Agenda.Kind.PAY && it.personId == whose }.sumOf { it.amount ?: 0 }; val sumOut = shown.filter { it.kind in setOf(Agenda.Kind.BILL, Agenda.Kind.ESTIMATE, Agenda.Kind.DEBT) && it.personId == whose }.sumOf { it.amount ?: 0 }
        item { Panel { val n = if (whose == s.me.id) "you" else b.person(whose); Fact(if (n == "you") "Your pay still to come" else "$n's pay still to come", sumIn); Fact("Bills and repayments $n pay${if (n == "you") "" else "s"}", sumOut) } }
        if (view != "Month") { if (items != null && byDay.isEmpty()) item { Empty("Nothing in this time", "Bills, paydays, repayments, goal dates and your own reminders show up here.") }; byDay.forEach { (d, l) -> item("d$d") { Section(if (d == s.today) "Today" else "${d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${d.nice}"); Panel { l.forEach { AgendaRow(it, go) } } } } }
    } }

@Composable private fun AgendaRow(x: Agenda.Item, go: Go) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Box(Modifier.size(10.dp).background(kindColour(x.kind), CircleShape)); Line(x.title, x.note.ifBlank { x.kind.label }, onClick = { go.to(x.ref) }) { if (x.amount != null) Amount(x.amount!!, prefix = (if (x.kind == Agenda.Kind.ESTIMATE) "≈ " else "") + if (x.amount!! > 0) "+" else "") } }

@Composable private fun MonthGrid(first: LocalDate, sel: LocalDate, today: LocalDate, days: Map<LocalDate, List<Agenda.Item>>, pick: (LocalDate) -> Unit) = Panel {
    Row { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Box(Modifier.weight(1f).clearAndSetSemantics {}, Alignment.Center) { Hint(it) } } }
    val lead = first.dayOfWeek.value - 1; val n = first.lengthOfMonth()
    for (w in 0 until (lead + n + 6) / 7) Row { for (c in 0..6) { val i = w * 7 + c - lead + 1; if (i !in 1..n) Spacer(Modifier.weight(1f)) else { val d = first.withDayOfMonth(i); val l = days[d].orEmpty(); val on = d == sel
        Column(Modifier.weight(1f).heightIn(min = 50.dp).clip(RoundedCornerShape(10.dp)).then(if (on) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier).then(if (d == today) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)) else Modifier).clickable { pick(d) }
            .clearAndSetSemantics { contentDescription = "${d.nice}, ${if (l.isEmpty()) "nothing" else l.joinToString { it.title }}"; selected = on; onClick { pick(d); true } }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$i", style = MaterialTheme.typography.bodyMedium, fontWeight = if (d == today) FontWeight.Bold else null, color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 3.dp)) { l.map { it.kind }.distinct().take(4).forEach { Box(Modifier.size(6.dp).background(kindColour(it), CircleShape)) } } } } } }
}

@Composable fun ReminderList(s: UiState, vm: AppVm, go: Go) = Page("My reminders", go::back, { IconButton({ go.to("reminderform?id=&date=") }) { Icon(Icons.Default.Add, "Add reminder") } }) {
    if (!s.settings.reminders) item { Notice("Notifications are off, so these only show in the calendar.", Icons.Default.NotificationsOff, { go.to("settings") }, "Settings") }
    val (done, open) = s.books.reminders.partition { it.done }; if (open.isEmpty()) item { Empty("No reminders", "Contract ending, warranty running out, time to compare insurers: write it down once.", "Add reminder") { go.to("reminderform?id=&date=") } }
    items(open, { it.id }) { r -> Panel { Line(r.title, (if (r.date.isBefore(s.today)) "Was due " else "") + r.date.nice + (r.unit?.let { " · ${Recurrence.describe(it, r.every)}" } ?: "") + if (r.notes.isNotBlank()) "\n${r.notes}" else "", onClick = { go.to("reminderform?id=${r.id}&date=") }) { TextButton({ vm.run(if (r.unit == null) "Done" else "Moved to the next date", undo = { vm.repo.saveReminder(r) }) { vm.repo.saveReminder(ReminderDates.tick(r, s.today)) } }) { Text("Done") } } } }
    if (done.isNotEmpty()) item { Section("Finished"); Panel { done.take(20).forEach { r -> Line(r.title, r.date.nice, onClick = { go.to("reminderform?id=${r.id}&date=") }) } } }
}

@Composable fun ReminderForm(s: UiState, vm: AppVm, go: Go, old: Reminder?, date0: LocalDate?) { var t by rememberText(old?.title.orEmpty()); var date by rememberDate(old?.date ?: date0 ?: s.today.plusDays(1)); var rep by rememberSaveable { mutableStateOf(old?.unit != null) }; var unit by rememberSaveable { mutableStateOf(old?.unit ?: Cycle.MONTH) }; var every by rememberSaveable { mutableIntStateOf(old?.every ?: 1) }; var n by rememberText(old?.notes.orEmpty())
    FormPage(if (old == null) "New reminder" else "Reminder", go::back, "Save", t.isNotBlank(), { vm.run("Saved", go::back) { vm.repo.saveReminder((old ?: Reminder(title = t, date = date)).copy(title = t.trim(), date = date, unit = if (rep) unit else null, every = every, notes = n.trim(), done = false)) } }, { if (old != null) IconButton({ vm.run("Deleted", go::back, { vm.repo.saveReminder(old) }) { vm.repo.deleteReminder(old.id) } }) { Icon(Icons.Default.Delete, "Delete reminder") } }) {
        TextInput("Remind me to", t, { t = it }); DateInput("On", date, { date = it }); Toggle("Repeat", null, rep) { rep = it }; if (rep) CyclePick("How often", unit, every, false) { u, x -> unit = u!!; every = x }; TextInput("Notes (optional)", n, { n = it }, single = false); if (!s.settings.reminders) Hint("Turn on reminders in Settings to be notified. It will show in the calendar either way.") } }

// --- calculators

@Composable fun CalcList(s: UiState?, go: Go) { var q by rememberText(); val w = q.trim().lowercase(); val l = Calcs.all.filter { w.isEmpty() || w in it.title.lowercase() || w in it.about.lowercase() || w in it.group.lowercase() }
    Page("Calculators", go::back) { item { TextInput("Search ${Calcs.all.size} calculators", q, { q = it }) }
        val saved = s?.books?.savedCalcs.orEmpty().filter { Calcs.byId(it.calcId) != null }; if (saved.isNotEmpty() && w.isEmpty()) item { Section("Saved"); Panel { saved.take(8).forEach { x -> Line(x.name, Calcs.byId(x.calcId)!!.title, Icons.Default.Bookmark, { go.to("calc/${x.calcId}?saved=${x.id}") }) } } }
        if (l.isEmpty()) item { Hint("Nothing matches \"$q\".") }
        Calcs.groups.forEach { g -> val x = l.filter { it.group == g }; if (x.isNotEmpty()) item(g) { Section(g); Panel { x.forEach { c -> Line(c.title, c.about, onClick = { go.to("calc/${c.id}?saved=") }) } } } } } }

@Composable fun CalcPage(s: UiState, vm: AppVm, go: Go, d: CalcDef, savedId: String) { val ctx = LocalContext.current; val mine = s.books.savedCalcs.filter { it.calcId == d.id }
    fun load(x: SavedCalc) = JSONObject(x.inputs).let { j -> HashMap(d.fields.filter { j.has(it.key) }.associate { it.key to j.getString(it.key) }) }
    var raw by rememberSaveable { mutableStateOf(mine.firstOrNull { it.id == savedId }?.let(::load) ?: HashMap(vm.prefill.orEmpty())) }; LaunchedEffect(Unit) { vm.prefill = null }; var name by remember { mutableStateOf<String?>(null) }; val res = remember(raw) { Calcs.run(d, raw) }
    Page(d.title, go::back, { if (res is CalcResult.Ok) { IconButton({ shareText(ctx, "${d.title}\n" + Calcs.visible(d, raw).joinToString("\n") { "${it.label}: ${raw[it.key] ?: it.default}" } + "\n\n" + res.outs.joinToString("\n") { "${it.label}: ${it.value}" } + (d.note?.let { "\n\n$it" } ?: "")) }) { Icon(Icons.Default.Share, "Share result") }; IconButton({ name = "" }) { Icon(Icons.Default.BookmarkAdd, "Save") } } }) {
        item { Hint(d.about) }
        item { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Calcs.visible(d, raw).forEach { f -> val v = raw[f.key] ?: f.default; val set = { t: String -> raw = HashMap(raw + (f.key to t)) }; val label = f.label + if (f.optional) " (optional)" else ""
            when (f.type) { FieldType.CHOICE -> Pick(f.label, f.options, v, { it }, set); FieldType.MONEY -> OutlinedTextField(v, { set(decimal2(it)) }, Modifier.fillMaxWidth(), label = { Text(label) }, prefix = { Text("$") }, singleLine = true, supportingText = f.hint?.let { { Text(it) } }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = RoundedCornerShape(12.dp))
                FieldType.TEXT -> TextInput(label, v, set, support = f.hint); else -> TextInput(label + if (f.type == FieldType.PERCENT) ", %" else "", v, { set(decimal2(it)) }, support = f.hint, keyboard = KeyboardType.Decimal) } } } }
        item { Panel(color = if (res is CalcResult.Ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) { when (res) { CalcResult.Incomplete -> Text("Fill in the fields to see the result."); is CalcResult.Problem -> Text(res.message, color = MaterialTheme.colorScheme.error); is CalcResult.Ok -> res.outs.forEach { o -> Fact(o.label, o.value, o.strong) } } } }
        if (res is CalcResult.Ok) res.outs.firstOrNull { it.goal && (it.minor ?: 0) > 0 }?.let { o -> item { FilledTonalButton({ go.to("goalform?id=&expense=&name=&target=${o.minor}") }) { Text("Save ${if (LocalHide.current) "this" else o.value} as a goal") } } }
        d.note?.let { item { Hint(it) } }
        if (mine.isNotEmpty()) { item { Section("Saved, to compare") }; items(mine, { it.id }) { x -> val r = Calcs.run(d, load(x)); Panel(onClick = { raw = load(x) }) { Row(verticalAlignment = Alignment.CenterVertically) { Text(x.name, Modifier.weight(1f), fontWeight = FontWeight.Medium); IconButton({ vm.run("Deleted", undo = { vm.repo.saveCalc(x) }) { vm.repo.deleteCalc(x.id) } }) { Icon(Icons.Default.Delete, "Delete ${x.name}") } }; if (r is CalcResult.Ok) r.outs.let { o -> o.filter { it.strong }.ifEmpty { o.take(2) } }.forEach { Fact(it.label, it.value) } } } }
    }
    name?.let { n -> AlertDialog({ name = null }, { TextButton({ vm.run("Saved") { vm.repo.saveCalc(SavedCalc(calcId = d.id, name = n.trim(), inputs = JSONObject(d.fields.associate { it.key to (raw[it.key] ?: it.default) }).toString())) }; name = null }, enabled = n.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton({ name = null }) { Text("Cancel") } }, title = { Text("Save this calculation") }, text = { TextInput("Name", n, { name = it }, support = "Save a few versions to compare them") }) }
}
private fun decimal2(t: String) = t.filter { it.isDigit() || it == '.' }.take(15)
