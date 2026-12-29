@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.budgethq.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.*
import androidx.navigation.compose.*
import com.budgethq.core.*
import kotlinx.coroutines.launch
import java.time.LocalDate

private data class Tab(val route: String, val label: String, val icon: ImageVector)
private val tabs = listOf(Tab("home", "Home", Icons.Default.Home), Tab("planner", "Planner", Icons.Default.EventNote), Tab("add", "Add", Icons.Default.AddCircle), Tab("money", "Money", Icons.Default.AccountBalanceWallet), Tab("more", "More", Icons.Default.MoreHoriz))

class Go(val nav: NavController, val vm: AppVm) {
    fun to(r: String) = nav.navigate(r) { launchSingleTop = true }
    fun back() { nav.popBackStack() }
    fun bill(u: Upcoming) = if (u.bill != null) to("pay/${u.bill!!.id}") else to("bill?expense=${u.expense.id}&due=${u.due}&amount=${u.amount}")
}

@Composable fun Root(vm: AppVm) {
    val st by vm.state.collectAsStateWithLifecycle(); val s = st ?: return
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { m -> launch { snack.currentSnackbarData?.dismiss(); if (snack.showSnackbar(m.text, if (m.undo != null) "Undo" else null, duration = if (m.undo != null) SnackbarDuration.Long else SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.run("Undone") { m.undo!!() } } } }
    if (s.books.self == null) { Scaffold(snackbarHost = { SnackbarHost(snack) }) { Box(Modifier.padding(it)) { Onboarding(vm) } }; return }
    val nav = rememberNavController(); val go = remember(nav) { Go(nav, vm) }; val entry by nav.currentBackStackEntryAsState(); val here = entry?.destination?.route; var add by remember { mutableStateOf(false) }
    Scaffold(snackbarHost = { SnackbarHost(snack, if (here in tabs.map { it.route }) Modifier else Modifier.navigationBarsPadding()) }, contentWindowInsets = WindowInsets(0), bottomBar = {
        if (here in tabs.map { it.route }) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) { tabs.forEach { t -> NavigationBarItem(here == t.route, { if (t.route == "add") add = true else nav.navigate(t.route) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } }, { Icon(t.icon, null) }, label = { Text(t.label) }) } }
    }) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).then(if (here in tabs.map { it.route }) Modifier else Modifier.navigationBarsPadding()).imePadding()) {
            if (s.settings.demo) Surface(color = MaterialTheme.colorScheme.primaryContainer) { Row(Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp, 6.dp)) { Text("Demo mode: sample data only, nothing is kept", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge); TextButton({ vm.host.demo(false) }) { Text("Leave") } } }
            Box(if (s.settings.demo) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier) { Routes(nav, s, vm, go) }
        }
    }
    if (add) QuickAdd(s, { add = false }) { add = false; go.to(it) }
}

@Composable private fun QuickAdd(s: UiState, close: () -> Unit, open: (String) -> Unit) = ModalBottomSheet(close) {
    val shared = s.households.isNotEmpty()
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Text("Add", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Line("Expense", "Something you bought", Icons.Default.ShoppingCart, { open("txn?type=EXPENSE") }); Line("Income", "Pay or other money in", Icons.Default.Payments, { open("txn?type=INCOME") })
        Line("Transfer", "Between your own accounts", Icons.Default.SwapHoriz, { open("txn?type=TRANSFER") }); Line("Bill", "One you've received or already paid", Icons.Default.ReceiptLong, { open("bill?expense=&due=&amount=") })
        if (shared) Line("Household contribution", "Money between housemates or partners", Icons.Default.Group, { open("txn?type=SETTLEMENT") }); Line("Refund", "Money back from a purchase", Icons.Default.Undo, { open("txn?type=REFUND") })
    }
}

@Composable private fun Routes(nav: NavHostController, s: UiState, vm: AppVm, go: Go) {
    fun NavGraphBuilder.r(route: String, vararg opt: String, c: @Composable (NavBackStackEntry) -> Unit) = composable(route, arguments = opt.map { navArgument(it) { defaultValue = "" } }) { c(it) }
    fun NavBackStackEntry.a(k: String) = arguments?.getString(k).orEmpty()
    // A record can disappear while its page is open (deleted, or replaced by a restore), so leave instead of crashing.
    @Composable fun <T : Any> found(v: T?, c: @Composable (T) -> Unit) { if (v != null) c(v) else LaunchedEffect(Unit) { go.back() } }
    NavHost(nav, "home") {
        r("home") { Home(s, vm, go) }; r("planner") { Planner(s, vm, go) }; r("money") { MoneyTab(s, vm, go) }; r("more") { More(s, vm, go) }
        r("safe") { SafePage(s, vm, go) }; r("txns?account={account}", "account") { TxnList(s, vm, go, it.a("account")) }
        r("txn?type={type}&id={id}", "type", "id") { e -> val t = s.books.txns.firstOrNull { it.id == e.a("id") }; if (e.a("id").isNotEmpty()) found(t) { TxnForm(s, vm, go, it.type, it) } else TxnForm(s, vm, go, TxnType.valueOf(e.a("type")), null) }
        r("bill?expense={expense}&due={due}&amount={amount}", "expense", "due", "amount") { BillForm(s, vm, go, it.a("expense"), it.a("due").takeIf(String::isNotEmpty)?.let(LocalDate::parse), it.a("amount").toLongOrNull()) }
        r("pay/{id}") { e -> found(s.books.bills.firstOrNull { it.id == e.a("id") }) { PayForm(s, vm, go, it) } }; r("billedit/{id}") { e -> found(s.books.bills.firstOrNull { it.id == e.a("id") }) { BillEdit(s, vm, go, it) } }
        r("expense/{id}") { e -> found(s.books.expenses.firstOrNull { it.id == e.a("id") }) { ExpensePage(s, vm, go, it) } }; r("expenses") { ExpenseList(s, go) }
        r("expenseform?id={id}", "id") { e -> ExpenseForm(s, vm, go, s.books.expenses.firstOrNull { it.id == e.a("id") }) }
        r("account/{id}") { e -> found(s.books.accounts.firstOrNull { it.id == e.a("id") }) { AccountPage(s, vm, go, it) } }; r("accountform?id={id}", "id") { e -> AccountForm(s, vm, go, s.books.accounts.firstOrNull { it.id == e.a("id") }) }
        r("bucketform/{account}?id={id}", "id") { e -> BucketForm(s, vm, go, e.a("account"), s.books.buckets.firstOrNull { it.id == e.a("id") }) }; r("bucketmove/{account}?to={to}", "to") { BucketMoveForm(s, vm, go, it.a("account"), it.a("to")) }
        r("incomes") { IncomeList(s, go) }; r("incomeform?id={id}", "id") { e -> IncomeForm(s, vm, go, s.books.incomes.firstOrNull { it.id == e.a("id") }) }; r("receive/{id}") { e -> found(s.books.incomes.firstOrNull { it.id == e.a("id") }) { ReceiveForm(s, vm, go, it) } }
        r("budgetform?id={id}", "id") { e -> BudgetForm(s, vm, go, s.books.budgets.firstOrNull { it.id == e.a("id") }) }
        r("household/{id}") { e -> found(s.households.firstOrNull { it.space.id == e.a("id") }) { HouseholdPage(s, vm, go, it) } }; r("people") { PeoplePage(s, vm, go) }
        r("report?type={type}&space={space}&expense={expense}&person={person}", "type", "space", "expense", "person") { ReportSetup(s, vm, go, it.a("type"), it.a("space"), it.a("expense"), it.a("person")) }
        r("preview") { ReportPreview(vm, go) }; r("reports") { ReportHome(s, vm, go) }; r("saved/{id}") { SavedReport(vm, go, it.a("id")) }
        r("goals") { GoalsPage(s, vm, go) }; r("goalform?id={id}&expense={expense}&name={name}&target={target}", "id", "expense", "name", "target") { e -> GoalForm(s, vm, go, s.books.buckets.firstOrNull { it.id == e.a("id") }, e.a("expense"), e.a("name"), e.a("target").toLongOrNull()) }
        r("method?income={income}", "income") { MethodPage(s, vm, go, it.a("income")) }; r("rules/{id}") { e -> found(s.books.incomes.firstOrNull { it.id == e.a("id") }) { RulesPage(s, vm, go, it) } }
        r("debts") { DebtsPage(s, vm, go) }; r("debtform/{id}") { e -> found(s.books.accounts.firstOrNull { it.id == e.a("id") }) { DebtForm(s, vm, go, it) } }
        r("debt/{id}") { e -> found(s.books.debts.firstOrNull { it.accountId == e.a("id") }) { d -> DebtPage(s, vm, go, s.books.accounts.first { it.id == d.accountId }, d) } }; r("repay/{id}") { e -> found(s.books.debts.firstOrNull { it.accountId == e.a("id") }) { d -> RepayForm(s, vm, go, s.books.accounts.first { it.id == d.accountId }, d) } }
        r("calendar") { CalendarPage(s, vm, go) }; r("reminders") { ReminderList(s, vm, go) }; r("reminderform?id={id}&date={date}", "id", "date") { e -> ReminderForm(s, vm, go, s.books.reminders.firstOrNull { it.id == e.a("id") }, e.a("date").takeIf(String::isNotEmpty)?.let(LocalDate::parse)) }
        r("calcs") { CalcList(s, go) }; r("calc/{id}?saved={saved}", "saved") { e -> found(Calcs.byId(e.a("id"))) { CalcPage(s, vm, go, it, e.a("saved")) } }
        r("backup") { BackupPage(s, vm, go) }; r("settings") { SettingsPage(s, vm, go) }; r("security") { SecurityPage(s, vm, go) }; r("audit") { AuditPage(vm, go) }; r("privacy") { PrivacyPage(go) }
    }
}
