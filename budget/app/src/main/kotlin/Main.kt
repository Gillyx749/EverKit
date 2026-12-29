@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.budgethq.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.budgethq.core.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

fun relative(d: LocalDate, today: LocalDate): String { val n = ChronoUnit.DAYS.between(today, d); return when { n == 0L -> "today"; n == 1L -> "tomorrow"; n == -1L -> "yesterday"; n < 0 -> "${-n} days ago"; n < 14 -> "in $n days"; else -> d.nice } }

@Composable fun UpcomingRow(u: Upcoming, s: UiState, go: Go) = Line(u.expense.name, listOfNotNull(
    (if (u.overdue(s.today)) "Overdue, was due ${u.due.nice}" else if (u.due.isBefore(s.today)) "Expected around ${u.due.nice}, not recorded yet" else if (u.confirmed) "Due ${relative(u.due, s.today)}" else "Expected ${relative(u.due, s.today)}"), if (u.bill != null) null else if (u.confirmed) "Scheduled" else "Estimate",
    if (u.expense.payerId != s.me.id) "${s.books.person(u.expense.payerId)} pays" else if (u.expense.autoPay) "Automatic payment" else null).joinToString(" · "), if (u.overdue(s.today)) Icons.Default.Warning else Icons.Default.ReceiptLong, { go.to("expense/${u.expense.id}") }) {
    Column(horizontalAlignment = Alignment.End) { Amount(u.amount, prefix = if (u.confirmed) "" else "≈ "); TextButton({ go.bill(u) }, contentPadding = PaddingValues(8.dp, 0.dp)) { Text(if (u.bill != null) "Record payment" else "Record bill") } }
}

@Composable fun Home(s: UiState, vm: AppVm, go: Go) = Page("Budget", back = vm.host::leave, actions = {
    IconButton({ vm.set { it.copy(hideBalances = !it.hideBalances) } }) { Icon(if (s.settings.hideBalances) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (s.settings.hideBalances) "Show amounts" else "Hide amounts") }
    IconButton({ go.to("txns?account=") }) { Icon(Icons.Default.Search, "Search transactions") }
}) {
    val b = s.books; val safe = s.safe[s.settings.mode]!!; val sp = b.spaces.filter { !it.archived }
    if (sp.size > 1) item { Chips(listOf<String?>(null) + sp.map { it.id }, s.space, { id -> sp.firstOrNull { it.id == id }?.name ?: "Everything" }) { vm.space.value = it } }
    item { Panel(onClick = { go.to("safe") }, color = MaterialTheme.colorScheme.primaryContainer) {
        val c = MaterialTheme.colorScheme.onPrimaryContainer
        Text(if (safe.amount < 0) "Short by" else "Safe to spend", color = c, style = MaterialTheme.typography.titleSmall)
        Amount(kotlin.math.abs(safe.amount), style = MaterialTheme.typography.displaySmall, color = c, weight = FontWeight.Bold)
        Text(if (safe.amount < 0) "Expected on ${safe.shortfallOn!!.nice}. Tap to see what's behind it." else "Until ${safe.until.nice}" + if (s.settings.horizonDays == 0 && s.payday != null) ", the day before your next pay" else "", color = c, style = MaterialTheme.typography.bodyMedium)
    } }
    if (s.accounts.isEmpty()) item { Empty("Add your first account", "Safe to spend starts from the money you have now.", "Add account") { go.to("accountform?id=") } }
    val due = b.incomes.filter { it.active && it.participantId == s.me.id && !it.nextDate.isAfter(s.today) && (s.space == null || it.spaceId == s.space) }
    items(due, { "p" + it.id }) { i -> Notice("${i.name} was expected ${relative(i.nextDate, s.today)}. Has it arrived?", Icons.Default.Payments, { go.to("receive/${i.id}") }, "Confirm") }
    val over = s.accounts.filter { a -> b.buckets.any { it.accountId == a.id && !it.archived } && Ledger.unallocated(b, a.id, s.balances, s.buckets) < 0 }
    items(over, { "o" + it.id }) { a -> Notice("Buckets in ${a.name} hold ${(-Ledger.unallocated(b, a.id, s.balances, s.buckets)).let { if (LocalHide.current) "more" else it.money + " more" }} than the account does.", Icons.Default.Warning, { go.to("account/${a.id}") }, "Fix") }
    item { Panel {
        Fact("In spendable accounts", safe.liquid, true); val held = b.buckets.filter { x -> !x.archived && s.accounts.any { it.id == x.accountId } }.sumOf { maxOf(0, s.buckets[it.id] ?: 0) }; if (held > 0) Fact("Set aside in buckets", held)
        s.payday?.let { (d, i) -> Fact("Next pay, ${relative(d, s.today)}", i.amountMinor) }; Fact("Spent this month", s.totals.spending); Fact("Received this month", s.totals.income)
    } }
    item { Section("Coming up", "All bills") { go.to("planner") } }
    val up = s.upcoming.filter { !it.due.isAfter(s.today.plusDays(14)) }
    if (up.isEmpty()) item { if (b.expenses.isEmpty()) Empty("No bills yet", "Add a bill once and EverKit will track it, predict it and include it in safe to spend.", "Add a regular bill") { go.to("expenseform?id=") } else Panel { Text("Nothing due in the next two weeks.") } }
    else item { Panel { up.take(6).forEach { UpcomingRow(it, s, go) }; if (up.size > 6) Hint("${up.size - 6} more in Planner") } }
    if (safe.events.isNotEmpty() || s.upcoming.isNotEmpty()) { item { Section("Next 30 days") }; item { Panel { BalanceChart(s.month, s.settings.buffer) } } }
    items(s.households, { "h" + it.space.id }) { h -> HouseholdCard(s, h, go) }
    val saving = s.goals.filter { !it.done }.take(3); if (saving.isNotEmpty()) item { Section("Saving for", "All goals") { go.to("goals") }; Panel { saving.forEach { GoalRow(s, it) { go.to("goalform?id=${it.bucket.id}&expense=&name=&target=") } } } }
    if (s.budgets.isNotEmpty()) { item { Section("Budgets") }; item { Panel { s.budgets.forEach { BudgetRow(s, it, null) } } } }
    if (s.suggestions.isNotEmpty()) item { Section("Looks like a regular expense") }
    items(s.suggestions.take(3), { "s" + it.merchant + it.spaceId }) { r -> Panel { Line(r.merchant, "About every ${r.interval} days, ${r.txnIds.size} purchases. Next around ${r.next.nice}.") { Amount(r.typical) }
        FilledTonalButton({ vm.run("Now tracking ${r.merchant}") { vm.repo.acceptRecurring(r) } }) { Text("Track it") } } }
}

@Composable fun HouseholdCard(s: UiState, h: HouseholdView, go: Go) = Panel(onClick = { go.to("household/${h.space.id}") }) {
    Row(verticalAlignment = Alignment.CenterVertically) { Text(h.space.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); Icon(Icons.Default.ChevronRight, null) }
    if (h.owes.isEmpty()) Text("Everyone is square for bills already paid.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    h.owes.forEach { Fact(if (it.to == s.me.id) "${s.books.person(it.from)} owes you" else if (it.from == s.me.id) "You owe ${s.books.person(it.to)}" else "${s.books.person(it.from)} owes ${s.books.person(it.to)}", it.amount, true) }
}

@Composable fun BudgetRow(s: UiState, x: Ledger.BudgetStatus, onClick: (() -> Unit)?) {
    Line(s.books.category(x.line.categoryId), "${x.from.nice} to ${x.to.nice}" + if (x.carried != 0L && !LocalHide.current) (if (x.carried > 0) " · ${x.carried.money} carried over" else " · ${(-x.carried).money} overspent before") else "", onClick = onClick) { Column(horizontalAlignment = Alignment.End) { Amount(kotlin.math.abs(x.left), color = if (x.left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface); Hint(if (x.left < 0) "over" else "left") } }
    Progress(if (x.available <= 0L) 1f else x.spent.toFloat() / x.available, x.left < 0); Spacer(Modifier.height(4.dp)); Hint(if (LocalHide.current) "" else "${x.spent.money} of ${maxOf(0, x.available).money} spent")
}

@Composable fun SafePage(s: UiState, vm: AppVm, go: Go) = Page("Safe to spend", go::back) {
    val x = s.safe[s.settings.mode]!!
    item { Chips(Mode.entries, s.settings.mode, { it.label }) { m -> vm.set { it.copy(mode = m) } } }
    item { Hint(when (x.mode) { Mode.CONSERVATIVE -> "Counts only confirmed income, and allows for each estimate coming in high."; Mode.EXPECTED -> "Counts confirmed and expected income, and the best estimate for each bill."; Mode.OPTIMISTIC -> "Also counts estimated income, and assumes estimates come in low." } + " Uncertain income is never counted.") }
    item { Panel {
        Text(if (x.amount < 0) "Projected shortfall" else "You can safely spend", style = MaterialTheme.typography.titleSmall); Amount(kotlin.math.abs(x.amount), style = MaterialTheme.typography.headlineLarge, weight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp)); 
        Fact("Money in spendable accounts", x.liquid); if (x.tightIncome != 0L) Fact("Income before the tightest day", x.tightIncome); Fact("Bills and repayments by ${x.tightest.nice}", -x.tightCosts)
        if (x.unusedBills > 0) Fact("Extra held in bills buckets", -x.unusedBills); if (x.reserved > 0) Fact("Reserved buckets", -x.reserved); if (x.buffer > 0) Fact("Your safety buffer", -x.buffer)
        HorizontalDivider(Modifier.padding(vertical = 6.dp)); Fact(if (x.amount < 0) "Short by" else "Safe to spend", x.amount, true)
    } }
    item { Hint("The tightest day is ${x.tightest.nice}. Money arriving later can't pay an earlier bill, so that day sets the limit. Money in a bills bucket covers the bills themselves, so it is only taken off once. A sinking fund only covers its own bill.") }
    item { Section("What was counted to ${x.until.nice}") }
    item { Panel { if (x.events.isEmpty()) Text("No bills or income expected in this time."); x.events.forEach { e -> Line(e.label, "${e.dueDate.nice} · ${e.kind.label}") { if (e.kind == EventKind.UNCERTAIN_INCOME) Text("Not counted", style = MaterialTheme.typography.bodySmall) else Amount(e.amount, prefix = if (e.amount > 0) "+" else "") } } } }
    item { Section("Look ahead") }
    item { Chips(listOf(0, 7, 14, 30, 60), s.settings.horizonDays, { if (it == 0) "Until payday" else "$it days" }) { d -> vm.set { it.copy(horizonDays = d) } } }
    item { var t by rememberText(Money.plain(s.settings.buffer)); val v = Money.parse(t)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { MoneyInput("Safety buffer", t, { t = it }, Modifier.weight(1f)); FilledTonalButton({ vm.set { it.copy(buffer = v!!) }; vm.say("Buffer saved") }, enabled = v != null && v >= 0 && v != s.settings.buffer) { Text("Save") } } }
}

@Composable fun Planner(s: UiState, vm: AppVm, go: Go) { var tab by rememberSaveable { mutableIntStateOf(0) }
    Page("Planner", actions = { IconButton({ go.to("calendar") }) { Icon(Icons.Default.CalendarMonth, "Calendar") } }) {
        item { SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) { listOf("Bills", "Forecast", "Budget").forEachIndexed { i, t -> SegmentedButton(tab == i, { tab = i }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(t) } } } }
        when (tab) {
            0 -> {
                item { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilledTonalButton({ go.to("expenseform?id=") }) { Text("Add regular bill") }; OutlinedButton({ go.to("expenses") }) { Text("All expenses") } } }
                val g = s.upcoming.groupBy { when { it.overdue(s.today) -> 0; !it.due.isAfter(s.today.plusDays(7)) -> 1; !it.due.isAfter(s.today.plusDays(30)) -> 2; else -> 3 } }
                if (s.upcoming.isEmpty()) item { Empty("Nothing coming up", "Regular bills and expenses with enough history show here for the next three months.") }
                listOf("Overdue", "Next 7 days", "Next 30 days", "Up to 3 months").forEachIndexed { i, n -> g[i]?.let { l -> item("g$i") { Section(n); Panel { l.forEach { UpcomingRow(it, s, go) }; HorizontalDivider(Modifier.padding(vertical = 4.dp)); Fact("Total", l.sumOf { it.amount }, true) } } } }
            }
            1 -> item { Forecast(s, vm) }
            else -> budgets(s, vm, go)
        }
    } }

@Composable private fun Forecast(s: UiState, vm: AppVm) { var days by rememberSaveable { mutableIntStateOf(90) }; val m = s.settings.mode
    val pts by produceState<Pair<List<DayPoint>, List<FlowEvent>>?>(null, s.books, days, m, s.space, s.today) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { val u = s.today.plusDays(days.toLong()); CashFlow.project(s.books, s.today, u, m, s.spaces) to CashFlow.events(s.books, s.today, u, m, s.spaces) } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Chips(listOf(30, 90, 182, 365, 1826), days, { when (it) { 182 -> "6 months"; 365 -> "1 year"; 1826 -> "5 years"; else -> "$it days" } }) { days = it }; Chips(Mode.entries, m, { it.label }) { x -> vm.set { it.copy(mode = x) } }
        pts?.let { (p, e) -> val low = p.minBy { it.balance }
            Panel { BalanceChart(p, s.settings.buffer, 190.dp) }
            Panel { Fact("Today", p.first().balance); Fact("On ${p.last().date.nice}", p.last().balance); Fact("Income counted", e.filter { it.amount > 0 }.sumOf { it.amount }); Fact("Bills and repayments", e.filter { it.amount < 0 }.sumOf { it.amount }); Fact("Lowest, on ${low.date.nice}", low.balance, true) }
            p.firstOrNull { it.balance < 0 }?.let { Notice("At this rate your spendable accounts run out on ${it.date.nice}.", Icons.Default.Warning) }
            if (days > 365) Hint("This far ahead, treat it as a direction rather than a forecast: it assumes today's pay and prices don't change.")
            Hint("Includes known bills, repayments, estimates and income only. Everyday spending isn't predicted here, so allow for it.")
            Section("Events"); Panel { if (e.isEmpty()) Text("Nothing expected."); e.take(60).forEach { x -> Line(x.label, "${x.dueDate.nice} · ${x.kind.label}") { if (x.kind == EventKind.UNCERTAIN_INCOME) Hint("Not counted") else Amount(x.amount, prefix = if (x.amount > 0) "+" else "") } }; if (e.size > 60) Hint("Showing the first 60 of ${e.size}") }
        }
    } }

private fun androidx.compose.foundation.lazy.LazyListScope.budgets(s: UiState, vm: AppVm, go: Go) {
    item { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilledTonalButton({ go.to("budgetform?id=") }) { Text("Add budget") }; OutlinedButton({ go.to("method?income=") }) { Text("Budgeting method") } } }
    if (s.budgets.isEmpty()) item { Empty("No budgets yet", "Set an amount for a category and period. Only your share of household costs counts towards it.") } else item { Panel { s.budgets.forEach { b -> BudgetRow(s, b) { go.to("budgetform?id=${b.line.id}") } } } }
    val need = s.books.expenses.filter { it.active && (s.space == null || it.spaceId == s.space) }.mapNotNull { e -> ExpenseIntel.annualNeed(s.books, e)?.let { a -> val share = Ledger.sharesFor(s.books, e, a, s.today)[s.me.id] ?: 0; e to share } }.filter { it.second > 0 }.sortedByDescending { it.second }
    if (need.isNotEmpty()) { item { Section("Put aside for bills") }
        item { Panel { Hint("Your share, spread evenly over the year"); need.forEach { (e, a) -> Line(e.name, "${if (LocalHide.current) "••••" else a.money} a year", onClick = { go.to("expense/${e.id}") }) { Column(horizontalAlignment = Alignment.End) { Amount(PerPeriod(a).fortnightly); Hint("a fortnight") } } }
            HorizontalDivider(Modifier.padding(vertical = 4.dp)); val t = PerPeriod(need.sumOf { it.second }); Fact("Weekly", t.weekly); Fact("Fortnightly", t.fortnightly, true); Fact("Monthly", t.monthly) } } }
}

@Composable fun MoneyTab(s: UiState, vm: AppVm, go: Go) = Page("Money", actions = { IconButton({ go.to("txns?account=") }) { Icon(Icons.Default.Search, "Search transactions") }; IconButton({ go.to("accountform?id=") }) { Icon(Icons.Default.Add, "Add account") } }) {
    val (owe, own) = s.accounts.partition { it.type.liability }; val a = own.sumOf { s.balances[it.id] ?: 0 }; val l = owe.sumOf { s.balances[it.id] ?: 0 }
    item { Panel { Fact("What you have", a); Fact("What you owe", l); HorizontalDivider(Modifier.padding(vertical = 4.dp)); Fact("Net worth in these accounts", a + l, true) } }
    if (s.accounts.isEmpty()) item { Empty("No accounts yet", "Add the account you use most. No bank login needed.", "Add account") { go.to("accountform?id=") } }
    listOf("Accounts" to own, "Debts and cards" to owe).filter { it.second.isNotEmpty() }.forEach { (t, list) -> item(t) { Section(t); Panel { list.forEach { x -> val n = s.books.buckets.count { it.accountId == x.id && !it.archived }; Line(x.name, x.type.label + if (n > 0) " · $n buckets" else "", onClick = { go.to("account/${x.id}") }) { Amount(s.balances[x.id] ?: 0) } } } } }
    item { Panel { Line("Goals and sinking funds", if (s.goals.isEmpty()) "Save up without opening another account" else "${s.goals.count { !it.done }} in progress", Icons.Default.Savings, { go.to("goals") }); Line("Debts", "Payoff dates, extra repayments and plans", Icons.Default.TrendingDown, { go.to("debts") }) } }
    item { Section("Recent", "See all") { go.to("txns?account=") } }
    val r = s.books.txns.filter { s.space == null || it.spaceId == s.space }.take(12)
    item { Panel { if (r.isEmpty()) Text("Nothing recorded yet. Tap Add to start."); r.forEach { TxnRow(s, it, null) { go.to("txn?type=&id=${it.id}") } } } }
}

@Composable fun TxnRow(s: UiState, t: Txn, account: String?, onClick: () -> Unit) { val b = s.books
    val name = when (t.type) { TxnType.TRANSFER -> "${b.accounts.firstOrNull { it.id == t.accountId }?.name} to ${b.accounts.firstOrNull { it.id == t.toAccountId }?.name}"; TxnType.SETTLEMENT -> "${b.person(t.paidById)} paid ${b.person(t.toParticipantId)}"; else -> t.merchant.ifBlank { if (t.categoryId != null) b.category(t.categoryId) else t.type.label } }
    val shared = Settlements.isShared(t)
    val v = if (account != null) Ledger.effect(t, account, s.me.id) else when (t.type) { TxnType.INCOME, TxnType.REFUND, TxnType.ADJUSTMENT_UP -> t.amountMinor; TxnType.EXPENSE, TxnType.ADJUSTMENT_DOWN -> -t.amountMinor; else -> t.amountMinor }
    Line(name, listOfNotNull(t.date.nice, if (t.type == TxnType.EXPENSE && t.categoryId != null) b.category(t.categoryId) else if (t.type != TxnType.EXPENSE) t.type.label else null, if (shared) "Shared, your part ${if (LocalHide.current) "••••" else Ledger.shareOf(t, s.me.id).money}" else null, if (t.paidById != null && t.paidById != s.me.id && t.type != TxnType.SETTLEMENT) "Paid by ${b.person(t.paidById)}" else null).joinToString(" · "), onClick = onClick) { Amount(v, prefix = if (v > 0 && t.type != TxnType.TRANSFER && t.type != TxnType.SETTLEMENT) "+" else "") }
}

@Composable fun TxnList(s: UiState, vm: AppVm, go: Go, account: String) { var q by rememberText(); var type by rememberSaveable { mutableStateOf<TxnType?>(null) }; val b = s.books
    val list = remember(b, q, type, account, s.space) { val w = q.trim().lowercase(); b.txns.filter { t -> (account.isEmpty() || t.accountId == account || t.toAccountId == account) && (account.isNotEmpty() || s.space == null || t.spaceId == s.space) && (type == null || t.type == type) &&
        (w.isEmpty() || listOf(t.merchant, t.notes, b.category(t.categoryId), Money.plain(t.amountMinor), t.date.nice).any { w in it.lowercase() }) } }
    Page(if (account.isEmpty()) "Transactions" else b.accounts.firstOrNull { it.id == account }?.name ?: "Transactions", go::back) {
        item { TextInput("Search by name, note, category or amount", q, { q = it }) }; item { Chips(listOf(null, TxnType.EXPENSE, TxnType.INCOME, TxnType.TRANSFER, TxnType.SETTLEMENT), type, { it?.label ?: "All" }) { type = it } }
        item { Hint("${list.size} transactions") }
        items(list, { it.id }) { TxnRow(s, it, account.ifEmpty { null }) { go.to("txn?type=&id=${it.id}") } }
    } }

@Composable fun AccountPage(s: UiState, vm: AppVm, go: Go, a: Account) = Page(a.name, go::back, { IconButton({ go.to("accountform?id=${a.id}") }) { Icon(Icons.Default.Edit, "Edit account") } }) {
    val b = s.books; val bal = s.balances[a.id] ?: 0; val planned = b.allocRules.any { r -> b.incomes.any { it.id == r.incomeId && it.accountId == a.id } }; val bk = b.buckets.filter { it.accountId == a.id && !it.archived }; val free = Ledger.unallocated(b, a.id, s.balances, s.buckets)
    item { Panel { Text(if (a.type.liability) "Balance owed" else "Balance", style = MaterialTheme.typography.titleSmall); Amount(bal, style = MaterialTheme.typography.headlineLarge, weight = FontWeight.Bold); Hint(a.type.label + if (!a.inSafeToSpend || a.type.liability) " · Not counted in safe to spend" else "") } }
    item { var open by remember { mutableStateOf(false) }; OutlinedButton({ open = true }) { Text("Check against bank") }
        if (open) { var t by remember { mutableStateOf("") }; val v = Money.parse(t); AlertDialog({ open = false }, { TextButton({ val diff = v!! - bal; open = false
            if (diff == 0L) vm.say("Balances match") else vm.run("Balance adjusted by ${diff.money}") { vm.repo.saveTxn(Txn(type = if (diff > 0) TxnType.ADJUSTMENT_UP else TxnType.ADJUSTMENT_DOWN, date = s.today, amountMinor = kotlin.math.abs(diff), spaceId = a.spaceId, accountId = a.id, paidById = s.me.id, notes = "Matched to bank balance")) } }, enabled = v != null) { Text("Match") } }, dismissButton = { TextButton({ open = false }) { Text("Cancel") } }, title = { Text("Check against bank") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Text("EverKit has ${bal.money}. Enter what your bank shows and any difference is recorded as an adjustment, not as spending."); MoneyInput("Bank balance", t, { t = it }, allowNegative = true) } }) } }
    if (a.type.liability) item { val d = b.debts.firstOrNull { it.accountId == a.id }; FilledTonalButton({ go.to(if (d == null) "debtform/${a.id}" else "debt/${a.id}") }) { Text(if (d == null) "Add rate and repayments" else "Payoff plan") } }
    if (!a.type.liability) {
        item { Section("Buckets", "Add") { go.to("bucketform/${a.id}?id=") } }
        if (bk.isEmpty()) item { Hint("Buckets give the money in this account different jobs without moving it at the bank.") }
        else item { Panel { bk.forEach { k -> val v = s.buckets[k.id] ?: 0
            Line(k.name, listOfNotNull(k.kind.label, if (k.percentBp > 0 && !planned) "${Money.plain(k.percentBp.toLong()).trimEnd('0').trimEnd('.')}% of pay" else null, CashFlow.perPay(b, k, v, s.today)?.takeIf { it > 0 }?.let { "needs ${it.money} per pay" }).joinToString(" · "), onClick = { go.to(if (k.targetMinor != null || k.expenseId != null) "goalform?id=${k.id}&expense=&name=&target=" else "bucketform/${a.id}?id=${k.id}") }) { Amount(v, color = if (v < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
            k.targetMinor?.takeIf { it > 0 }?.let { Progress(v.toFloat() / it); Hint("${if (LocalHide.current) "••••" else it.money} target" + (k.targetDate?.let { d -> " by ${d.nice}" } ?: "")) } }
            HorizontalDivider(Modifier.padding(vertical = 4.dp)); Fact(if (free < 0) "Over-allocated" else "Not allocated", free, true); Spacer(Modifier.height(8.dp)); FilledTonalButton({ go.to("bucketmove/${a.id}?to=") }) { Text("Move money") } } }
    }
    item { Section("Transactions", "See all") { go.to("txns?account=${a.id}") } }
    val tx = b.txns.filter { it.accountId == a.id || it.toAccountId == a.id }.take(20)
    item { Panel { if (tx.isEmpty()) Text("Nothing recorded yet."); tx.forEach { TxnRow(s, it, a.id) { go.to("txn?type=&id=${it.id}") } } } }
}

@Composable fun More(s: UiState, vm: AppVm, go: Go) = Page("More") {
    if (s.households.isNotEmpty()) { item { Section("Household") }; items(s.households, { it.space.id }) { HouseholdCard(s, it, go) } }
    item { Panel { Line("Calendar", "Paydays, bills, repayments and reminders", Icons.Default.CalendarMonth, { go.to("calendar") }); Line("Goals and sinking funds", "What you're saving for", Icons.Default.Savings, { go.to("goals") }); Line("Debts", "Payoff dates and plans", Icons.Default.TrendingDown, { go.to("debts") }); Line("Budgeting method", "Split each pay your way", Icons.Default.PieChart, { go.to("method?income=") }); Line("Calculators", "${Calcs.all.size} that work without any setup", Icons.Default.Calculate, { go.to("calcs") }); Line("My reminders", "Contracts, warranties and anything else", Icons.Default.Notifications, { go.to("reminders") }) } }
    item { Panel { Line("People and spaces", "Partners, housemates and separate budgets", Icons.Default.Group, { go.to("people") }); Line("Income", "Pay cycles and other income", Icons.Default.Payments, { go.to("incomes") }); Line("Expenses", "Bill history, predictions and splits", Icons.Default.QueryStats, { go.to("expenses") }); Line("Reports", "Statements to print or share", Icons.Default.Description, { go.to("reports") }) } }
    item { Panel { Line("Backup and restore", if (s.settings.lastBackup == 0L) "Also part of every EverKit backup" else "Last saved ${java.time.Instant.ofEpochMilli(s.settings.lastBackup).atZone(java.time.ZoneId.systemDefault()).toLocalDate().nice}", Icons.Default.Backup, { go.to("backup") }); Line("Security", if (vm.host.sealed) "Passphrase on" else "No passphrase", Icons.Default.Lock, { go.to("security") }); Line("Settings", "Theme, reminders and demo mode", Icons.Default.Settings, { go.to("settings") }); Line("Change history", "Edits, deletions and matched predictions", Icons.Default.History, { go.to("audit") }); Line("Privacy", "What is stored and where", Icons.Default.PrivacyTip, { go.to("privacy") }) } }
}
