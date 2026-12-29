@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.budgethq.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.budgethq.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private fun when_(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).let { "${it.toLocalDate().nice}, ${it.toLocalTime().withSecond(0).withNano(0)}" }

/** Marked sensitive so Android 13+ doesn't preview it. */
fun copy(c: Context, text: String) { val clip = ClipData.newPlainText("EverKit", text); if (Build.VERSION.SDK_INT >= 24) clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }; c.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }
fun shareText(c: Context, text: String) = c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
fun shareFile(c: Context, name: String, mime: String, data: ByteArray) { val f = File(c.cacheDir, "share").apply { mkdirs() }.resolve(name); f.writeBytes(data); val u = FileProvider.getUriForFile(c, c.packageName + ".budget", f)
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(name, u) }, null)) }

@Composable fun Onboarding(vm: AppVm) { val today = LocalDate.now(); var name by rememberText(); var partner by rememberText(); var shared by rememberSaveable { mutableStateOf(false) }; var bank by rememberText("Everyday account"); var bal by rememberText(); var job by rememberText(); var pay by rememberText(); var every by rememberSaveable { mutableIntStateOf(2) }; var next by rememberDate(today.plusDays(1)); val b = if (bal.isBlank()) null else Money.parse(bal); val p = if (pay.isBlank()) null else Money.parse(pay); val activity = LocalContext.current as Activity; var restore by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && (bal.isBlank() || b != null) && (pay.isBlank() || p != null && p > 0) && (!shared || partner.isNotBlank())
    if (restore) { RestoreFlow(vm) { restore = false } }
    FormPage("Set up your budget", vm.host::leave, "Start", ok, { val space = Space(name = if (shared) "Household" else "Personal", kind = if (shared) SpaceKind.HOUSEHOLD else SpaceKind.PERSONAL)
        vm.run("") { vm.repo.setUp(name.trim(), if (b != null) Account(spaceId = space.id, name = bank.ifBlank { "Everyday account" }.trim(), type = AccountType.EVERYDAY, openingMinor = b, openingDate = today) else null,
            if (p != null) ({ s, me, a -> IncomeSource(spaceId = s, participantId = me, name = job.ifBlank { "Pay" }.trim(), amountMinor = p, unit = if (every == 0) Cycle.MONTH else Cycle.WEEK, every = if (every == 0) 1 else every, anchor = next, nextDate = next, certainty = Certainty.CONFIRMED, accountId = a) }) else null, partner.trim().takeIf { shared }, space) } }) {
        Text("Everything money. One place.", style = MaterialTheme.typography.titleMedium); Text("Your records stay on this phone. There's no sign-up, and nothing here goes online. Only your name is needed to start, and you can change everything later.")
        TextInput("Your name", name, { name = it }); Toggle("I share costs with someone", "A partner, housemate or family member", shared) { shared = it }; if (shared) TextInput("Their name", partner, { partner = it }, support = "You can add more people later")
        Text("Your main account (optional)", style = MaterialTheme.typography.titleSmall); TextInput("Account name", bank, { bank = it }); MoneyInput("Balance today", bal, { bal = it }, allowNegative = true)
        Text("Your pay (optional)", style = MaterialTheme.typography.titleSmall); TextInput("Employer or source", job, { job = it }); MoneyInput("Take-home amount", pay, { pay = it }); Chips(listOf(1, 2, 0), every, { when (it) { 1 -> "Weekly"; 2 -> "Fortnightly"; else -> "Monthly" } }) { every = it }; if (pay.isNotBlank()) DateInput("Next payday", next, { next = it })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ restore = true }) { Text("Restore a backup") }; OutlinedButton({ vm.host.demo(true) }) { Text("Try the demo") } }
    } }

// --- expenses

@Composable fun ExpenseList(s: UiState, go: Go) = Page("Expenses", go::back, { IconButton({ go.to("expenseform?id=") }) { Icon(Icons.Default.Add, "Add expense") } }) { val all = s.books.expenses.filter { s.space == null || it.spaceId == s.space }
    if (all.isEmpty()) item { Empty("No regular expenses", "Rent, power, insurance, subscriptions, even gas bottles. EverKit keeps the history of each and predicts the next one.", "Add one") { go.to("expenseform?id=") } }
    listOf(true, false).forEach { a -> val l = all.filter { it.active == a }; if (l.isNotEmpty()) item(a) { if (!a) Section("Archived"); Panel { l.forEach { e -> val st = ExpenseIntel.stats(s.books, e.id); Line(e.name, listOfNotNull(e.unit?.let { Recurrence.describe(it, e.every) }, st?.let { "${it.count} bill${if (it.count == 1) "" else "s"}" }).joinToString(" · ").ifBlank { "No bills yet" }, onClick = { go.to("expense/${e.id}") }) { (st?.average ?: e.manualMinor)?.let { Amount(it) } } } } } }
}

@Composable fun ExpensePage(s: UiState, vm: AppVm, go: Go, e: Expense) { val b = s.books; val bills = b.billsByExpense[e.id].orEmpty(); val st = remember(b, e) { ExpenseIntel.stats(b, e.id) }; val p = remember(b, e, s.today) { ExpenseIntel.predictNext(b, e, s.today) }; var imp by remember { mutableStateOf(false) }; val rule = Ledger.ruleAt(b, e.id, s.today); val split = rule != null && rule.mode != SplitMode.PERSONAL && b.membersOf(e.spaceId).size > 1
    if (imp) ImportBills(s, vm, e) { imp = false }
    Page(e.name, go::back, { IconButton({ go.to("expenseform?id=${e.id}") }) { Icon(Icons.Default.Edit, "Edit expense") } }) {
        val open = bills.filter { Ledger.outstanding(b, it) > 0 }
        items(open, { "o" + it.id }) { x -> Panel(color = MaterialTheme.colorScheme.secondaryContainer) { Fact(if (x.dueDate.isBefore(s.today)) "Overdue since ${x.dueDate.nice}" else "Due ${relative(x.dueDate, s.today)}", Ledger.outstanding(b, x), true); FilledTonalButton({ go.to("pay/${x.id}") }) { Text("Record payment") } } }
        item { Panel { Text("Next expected", style = MaterialTheme.typography.titleSmall)
            if (p == null) Text(if (bills.isEmpty()) "Record or import a few bills, or set how often it's due, to get a prediction." else "Not enough recent history to predict the next one. Set how often it's due, or add more bills.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else { Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Amount(p.amount, style = MaterialTheme.typography.headlineMedium, prefix = if (p.confidence == Confidence.CONFIRMED) "" else "≈ ", weight = FontWeight.Bold); Text(p.date.nice, Modifier.padding(bottom = 4.dp)) }
                Fact("Basis", p.method); Fact("Confidence", p.confidence.label); if (p.low != null && p.high != null && p.low != p.high) Fact("Likely range", "${p.low!!.money} to ${p.high!!.money}"); if (p.observations > 0) Fact("Bills used", "${p.observations}")
                if (split) Ledger.sharesFor(b, e, p.amount, p.date).forEach { (id, v) -> Fact("${b.person(id)}'s share", v) }; p.assumptions.forEach { Hint(it) } } } }
        item { FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ go.to("bill?expense=${e.id}&due=${p?.date ?: ""}&amount=") }) { Text("Record bill") }; if (e.payerId == s.me.id) { val f = b.buckets.firstOrNull { !it.archived && it.expenseId == e.id }; OutlinedButton({ go.to("goalform?id=${f?.id.orEmpty()}&expense=${e.id}&name=&target=") }) { Text(if (f == null) "Save up for it" else "Sinking fund") } }; OutlinedButton({ imp = true }) { Text("Import") }; OutlinedButton({ go.to("report?type=EXPENSE&space=${e.spaceId}&expense=${e.id}&person=") }) { Text("Report") } } }
        ExpenseIntel.annualNeed(b, e)?.let { a -> val y = PerPeriod(a); item { Panel { Text("Put aside", style = MaterialTheme.typography.titleSmall); Fact("Weekly", y.weekly); Fact("Fortnightly", y.fortnightly, true); Fact("Monthly", y.monthly); Fact("Yearly cost", a); if (split) Hint("Whole bill, before splitting") } } }
        if (st != null) { item { Section("History"); Panel { BillChart(bills, p) } }
            item { val (f, t) = FinancialYear.of(s.today); val (pf, pt) = FinancialYear.previous(s.today); fun sum(x: LocalDate, y: LocalDate) = bills.filter { it.billDate in x..y }.sumOf { it.amountMinor }
                Panel { Fact("Total billed", st.total); Fact("Total paid", st.paid); Fact("Average bill", st.average); Fact("Median bill", st.median); Fact("Highest", st.highest); Fact("Lowest", st.lowest); Fact("Bills", "${st.count}"); if (st.avgInterval != null) Fact("Time between bills", if (st.minInterval == st.maxInterval) "${st.avgInterval} days" else "${st.avgInterval} days (${st.minInterval} to ${st.maxInterval})"); Fact("This financial year so far", sum(f, t)); Fact("Last financial year", sum(pf, pt))
                    if (bills.size > 1) { val (x, y) = bills.takeLast(2); val diff = y.amountMinor - x.amountMinor; Fact("Latest compared with the one before", (if (diff > 0) "+" else "") + diff.money) }
                    val u = bills.filter { it.usageMilli != null && it.usageMilli!! > 0 }; if (u.isNotEmpty()) u.last().let { Fact("Latest cost per ${e.usageUnit}", java.math.BigDecimal(it.amountMinor).multiply(java.math.BigDecimal(10)).divide(java.math.BigDecimal(it.usageMilli!!), 4, java.math.RoundingMode.HALF_UP).let { r -> "$$r" }) } } }
            items(bills.reversed(), { it.id }) { x -> val paid = Ledger.paid(b, x.id); Panel(onClick = { go.to("billedit/${x.id}") }) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.billDate.nice, fontWeight = FontWeight.Medium); Hint(listOfNotNull(when { paid >= x.amountMinor -> "Paid by ${b.paymentsByBill[x.id].orEmpty().map { b.person(it.paidById) }.distinct().joinToString()}"; paid > 0 -> "Part paid"; else -> "Unpaid, due ${x.dueDate.nice}" }, x.usageMilli?.let { usage(it, e.usageUnit) }, x.predictedMinor?.let { if (LocalHide.current) null else "predicted ${it.money}" }).joinToString(" · ")) }; Amount(x.amountMinor) } } } }
    } }

// --- household

@Composable fun HouseholdPage(s: UiState, vm: AppVm, go: Go, h: HouseholdView) { val b = s.books; var days by rememberSaveable { mutableIntStateOf(14) }; val until = s.today.plusDays(days.toLong()); val ctx = LocalContext.current; var ask by remember { mutableStateOf<Participant?>(null) }
    Page(h.space.name, go::back) {
        item { Panel { Text("For bills already paid", style = MaterialTheme.typography.titleSmall); if (h.owes.isEmpty()) Text("Everyone is square."); h.owes.forEach { Fact("${b.person(it.from)} owes ${b.person(it.to)}", it.amount, true) } } }
        item { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ go.to("report?type=HOUSEHOLD&space=${h.space.id}&expense=&person=") }) { Text("Statement") }; FilledTonalButton({ go.to("txn?type=SETTLEMENT") }) { Text("Record contribution") }; OutlinedButton({ go.to("txn?type=EXPENSE") }) { Text("Shared expense") } } }
        item { Section("What to put in"); Chips(listOf(7, 14, 30, 90), days, { "$it days" }) { days = it } }
        items(h.members, { it.id }) { p -> val r = remember(b, days, s.today) { Contributions.recommend(b, h.space.id, p.id, s.today, until) }; Panel { Row(verticalAlignment = Alignment.CenterVertically) { Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Amount(r.total, weight = FontWeight.Bold) }
            if (r.owed > 0) Fact("Owed for paid bills", r.owed); Fact("Share of bills others will pay", r.upcoming); if (r.credit > 0) Fact("Less credit", -r.credit)
            if (!p.isSelf) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton({ ask = p }) { Text("Payment request") }; TextButton({ go.to("report?type=PARTICIPANT&space=${h.space.id}&expense=&person=${p.id}") }) { Text("Their statement") } } } }
        item { Hint("Upcoming amounts are estimates of what's needed, not debts.") }
        val up = s.upcoming.filter { it.expense.spaceId == h.space.id && it.shares.size > 1 && !it.due.isAfter(until) }; if (up.isNotEmpty()) item { Section("Shared bills coming up"); Panel { up.forEach { UpcomingRow(it, s, go) } } }
        val tx = b.txns.filter { it.spaceId == h.space.id && (it.type == TxnType.SETTLEMENT || Settlements.isShared(it)) }.take(25); item { Section("Shared history"); Panel { if (tx.isEmpty()) Text("No shared costs yet. Choose Equal, By income or Custom when you add an expense."); tx.forEach { TxnRow(s, it, null) { go.to("txn?type=&id=${it.id}") } } } }
    }
    ask?.let { p -> var det by remember { mutableStateOf(false) }; val txt = Contributions.requestText(b, h.space.id, p.id, s.today, until, det)
        AlertDialog({ ask = null }, { TextButton({ shareText(ctx, txt); ask = null }) { Text("Share") } }, dismissButton = { TextButton({ copy(ctx, txt); vm.say("Copied"); ask = null }) { Text("Copy") } }, title = { Text("Payment request") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(txt); if (s.me.paymentDetails.isNotBlank()) Toggle("Include my payment details", null, det) { det = it } else Hint("Add your payment details under People and spaces to include them.") } }) }
}

@Composable fun PeoplePage(s: UiState, vm: AppVm, go: Go) { val b = s.books; var person by remember { mutableStateOf<Participant?>(null) }; var space by remember { mutableStateOf<Space?>(null) }
    Page("People and spaces", go::back) {
        item { Section("People", "Add") { person = Participant(name = "") } }; item { Panel { b.participants.forEach { p -> Line(p.name, if (p.isSelf) "You" else null, Icons.Default.Person, { person = p }) } } }
        item { Hint("People are labels for splitting costs. They aren't separate logins, so anyone who can open the app sees everything.") }
        item { Section("Spaces", "Add") { space = Space(name = "", kind = SpaceKind.PERSONAL) } }; item { Panel { b.spaces.forEach { x -> Line(x.name, x.kind.label + " · " + b.membersOf(x.id).joinToString { it.name } + if (x.archived) " · Archived" else "", Icons.Default.Folder, { space = x }) } } }
        item { Hint("A space keeps one set of finances apart, such as your household or a project. Transfers between spaces never count as income or spending.") }
    }
    person?.let { p -> var n by remember(p) { mutableStateOf(p.name) }; var d by remember(p) { mutableStateOf(p.paymentDetails) }; var inS by remember(p) { mutableStateOf(b.members.filter { it.participantId == p.id }.map { it.spaceId }.toSet().ifEmpty { b.spaces.filter { it.kind == SpaceKind.HOUSEHOLD }.map { it.id }.toSet() }) }; val had = b.members.filter { it.participantId == p.id }.map { it.spaceId }
        AlertDialog({ person = null }, { TextButton({ person = null; vm.run("Saved") { vm.repo.saveParticipant(p.copy(name = n.trim(), paymentDetails = d.trim())); b.spaces.filter { it.id in inS && it.id !in had }.forEach { x -> vm.repo.saveSpace(x, listOf(p.id)) } } }, enabled = n.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton({ person = null }) { Text("Cancel") } }, title = { Text(if (p.name.isEmpty()) "Add person" else p.name) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { TextInput("Name", n, { n = it }); if (p.isSelf) TextInput("Payment details for requests (optional)", d, { d = it }, support = "Only shown when you tick it on a report or request", single = false); if (!p.isSelf) b.spaces.filter { !it.archived }.forEach { x -> Toggle("In ${x.name}", null, x.id in inS, x.id !in had) { on -> inS = if (on) inS + x.id else inS - x.id } } } }) }
    space?.let { x -> var n by remember(x) { mutableStateOf(x.name) }; var k by remember(x) { mutableStateOf(x.kind) }; val isNew = b.spaces.none { it.id == x.id }
        AlertDialog({ space = null }, { TextButton({ space = null; vm.run("Saved") { vm.repo.saveSpace(x.copy(name = n.trim(), kind = k), if (isNew) listOf(s.me.id) else emptyList()) } }, enabled = n.isNotBlank()) { Text("Save") } }, dismissButton = { Row { if (!isNew && (x.archived || b.spaces.count { !it.archived } > 1)) TextButton({ space = null; vm.run(if (x.archived) "Restored" else "Archived. Its records are kept.") { vm.repo.saveSpace(x.copy(archived = !x.archived), emptyList()) } }) { Text(if (x.archived) "Restore" else "Archive") }; TextButton({ space = null }) { Text("Cancel") } } }, title = { Text(if (isNew) "Add space" else x.name) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { TextInput("Name", n, { n = it }); Pick("Kind", SpaceKind.entries, k, { it.label }, { k = it }) } }) } }

// --- reports

@Composable fun ReportHome(s: UiState, vm: AppVm, go: Go) { val saved by produceState(emptyList<SnapshotInfo>()) { value = vm.repo.reports() }
    Page("Reports", go::back) { item { Panel { ReportType.entries.filter { (!it.shared || s.households.isNotEmpty()) && it != ReportType.EXPENSE }.forEach { t -> Line(t.label, when (t) { ReportType.HOUSEHOLD -> "Paid, upcoming, history and who owes whom"; ReportType.PARTICIPANT -> "Only one person's shares and balance"; ReportType.UPCOMING -> "Confirmed and estimated bills"; ReportType.INCOME_SPENDING -> "Personal totals by category"; else -> "Everything recorded in a period" }, Icons.Default.Description, { go.to("report?type=${t.name}&space=&expense=&person=") }) } } }
        item { Hint("For one expense's history, open the expense and choose Report.") }; item { Section("Saved copies") }
        if (saved.isEmpty()) item { Hint("When you share or save a report, an exact copy is kept here. It won't change if you edit your records later.") } else item { Panel { saved.forEach { r -> Line(r.title, "${r.fromDate.nice} to ${r.toDate.nice} · ${r.reference}", onClick = { go.to("saved/${r.id}") }) } } } } }

private enum class Span(val label: String) { THIS_MONTH("This month"), LAST_MONTH("Last month"), FORTNIGHT("Last 14 days"), QUARTER("Last 90 days"), FY("This financial year"), LAST_FY("Last financial year"), YEAR("Last 12 months"), ALL("Everything"), CUSTOM("Custom") }

@Composable fun ReportSetup(s: UiState, vm: AppVm, go: Go, type0: String, space0: String, expense: String, person: String) { val b = s.books; val t = s.today; val type = ReportType.valueOf(type0)
    val spaces = if (type.shared) s.households.map { it.space } else b.spaces.filter { !it.archived }; var space by rememberSaveable { mutableStateOf(space0.ifEmpty { (spaces.firstOrNull { it.id == s.space } ?: spaces.first()).id }) }; val ppl = b.membersOf(space); var who by rememberSaveable { mutableStateOf(person.ifEmpty { if (type == ReportType.PARTICIPANT) ppl.firstOrNull { !it.isSelf }?.id else null }) }
    var span by rememberSaveable { mutableStateOf(if (type == ReportType.EXPENSE) Span.ALL else if (type.shared) Span.FORTNIGHT else Span.THIS_MONTH) }; var from by rememberDate(t.minusDays(13)); var to by rememberDate(t); var ahead by rememberSaveable { mutableIntStateOf(if (type == ReportType.UPCOMING) 30 else 14) }; var detail by rememberSaveable { mutableStateOf(Detail.STANDARD) }; var secs by rememberSaveable { mutableStateOf(ArrayList(ReportConfig.defaults(Detail.STANDARD))) }; var pay by rememberSaveable { mutableStateOf(false) }; var note by rememberText(); var title by rememberText(); val busy by vm.busy.collectAsState()
    val first = b.txns.minOfOrNull { it.date } ?: t
    val (f, u) = when (span) { Span.THIS_MONTH -> t.withDayOfMonth(1) to t; Span.LAST_MONTH -> t.minusMonths(1).withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }; Span.FORTNIGHT -> t.minusDays(13) to t; Span.QUARTER -> t.minusDays(89) to t; Span.FY -> FinancialYear.of(t).first to t; Span.LAST_FY -> FinancialYear.previous(t); Span.YEAR -> t.minusYears(1).plusDays(1) to t; Span.ALL -> first to t; Span.CUSTOM -> from to to }
    FormPage(type.label, go::back, "Preview", !busy && !u.isBefore(f), { vm.buildReport(ReportConfig(type, space, f, u, t.plusDays(ahead.toLong()), who.takeIf { type.shared }, expense.ifEmpty { null }, detail, secs.toSet(), pay, note = note, title = title.trim())) { go.to("preview") } }) {
        if (expense.isNotEmpty()) Text(b.expenses.first { it.id == expense }.name, style = MaterialTheme.typography.titleLarge); if (spaces.size > 1 && expense.isEmpty()) Pick("Space", spaces, spaces.first { it.id == space }, { it.name }, { space = it.id; who = if (type == ReportType.PARTICIPANT) b.membersOf(it.id).firstOrNull { p -> !p.isSelf }?.id else null })
        if (type == ReportType.PARTICIPANT) Pick("Statement for", ppl, ppl.firstOrNull { it.id == who } ?: ppl.first(), { it.name }, { who = it.id }); if (type == ReportType.HOUSEHOLD) Pick("Prepared for (optional)", listOf<Participant?>(null) + ppl.filter { !it.isSelf }, ppl.firstOrNull { it.id == who }, { it?.name ?: "Everyone" }, { who = it?.id })
        if (type != ReportType.UPCOMING && type != ReportType.EXPENSE) { Pick("Period", Span.entries, span, { it.label }, { span = it }); if (span == Span.CUSTOM) { DateInput("From", from, { from = it }); DateInput("To", to, { to = it }) } else Hint("${f.nice} to ${u.nice}") }
        if (type.shared || type == ReportType.UPCOMING) { Text("Look ahead", style = MaterialTheme.typography.titleSmall); Chips(listOf(7, 14, 30, 90, 365), ahead, { if (it == 365) "12 months" else "$it days" }) { ahead = it } }
        if (type.shared) { Text("Detail", style = MaterialTheme.typography.titleSmall); Chips(Detail.entries, detail, { it.label }) { detail = it; secs = ArrayList(ReportConfig.defaults(it)) }
            Panel { Section.entries.forEach { x -> Toggle(x.label, null, x in secs) { on -> secs = ArrayList(if (on) secs + x else secs - x) } } }
            Toggle("Include my payment details", if (s.me.paymentDetails.isBlank()) "Add them under People and spaces first" else s.me.paymentDetails, pay, s.me.paymentDetails.isNotBlank()) { pay = it } }
        TextInput("Title (optional)", title, { title = it }); TextInput("Note to include (optional)", note, { note = it }, single = false)
    } }

/** Shows the finished PDF itself, so what you see is what gets shared. */
@Composable private fun PdfPages(pdf: ByteArray): State<List<Bitmap>> { val ctx = LocalContext.current; return produceState(emptyList(), pdf) { value = withContext(Dispatchers.IO) { val f = File.createTempFile("preview", null, ctx.cacheDir); try { f.writeBytes(pdf); ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) } finally { f.delete() }.use { d -> PdfRenderer(d).use { r -> (0 until minOf(r.pageCount, 40)).map { i -> r.openPage(i).use { p -> Bitmap.createBitmap(p.width * 2, p.height * 2, Bitmap.Config.ARGB_8888).also { it.eraseColor(-1); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } } } } } } } }

@Composable private fun Export(vm: AppVm, name: String, pdf: ByteArray, csv: String, text: String, before: suspend () -> kotlin.Unit) { val ctx = LocalContext.current
    val sp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u -> if (u != null) vm.run("PDF saved") { before(); vm.write(u, pdf) } }; val sc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> if (u != null) vm.run("CSV saved") { before(); vm.write(u, csv.toByteArray()) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ vm.run("") { before(); withContext(Dispatchers.IO) { }; shareFile(ctx, "$name.pdf", "application/pdf", pdf) } }) { Text("Share PDF") }; FilledTonalButton({ sp.launch("$name.pdf") }) { Text("Save PDF") }; OutlinedButton({ sc.launch("$name.csv") }) { Text("Save CSV") }; OutlinedButton({ copy(ctx, text); vm.say("Copied as text") }) { Text("Copy text") } } }

@Composable fun ReportPreview(vm: AppVm, go: Go) { val d by vm.draft.collectAsState(); val x = d ?: run { LaunchedEffect(Unit) { go.back() }; return }; val pages by PdfPages(x.pdf)
    Page("Preview", go::back) { items(x.report.warnings) { Notice(it, Icons.Default.Visibility) }; item { Export(vm, "Budget ${x.config.reference}", x.pdf, ReportText.csv(x.report), ReportText.plain(x.report)) { vm.keep(x) } }; if (pages.isEmpty()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        items(pages.size) { i -> Image(pages[i].asImageBitmap(), "Page ${i + 1} of ${pages.size}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) } } }

@Composable fun SavedReport(vm: AppVm, go: Go, id: String) { val r by produceState<ReportSnapshot?>(null) { value = vm.repo.report(id) }; var del by remember { mutableStateOf(false) }; val x = r ?: return; val pages by PdfPages(x.pdf)
    Page(x.title, go::back, { IconButton({ del = true }) { Icon(Icons.Default.Delete, "Delete saved copy") } }) { item { Hint("Saved ${when_(x.createdAt)}. This copy doesn't change when your records do.") }; item { Export(vm, "Budget ${x.reference}", x.pdf, x.csv, x.plainText) {} }; items(pages.size) { i -> Image(pages[i].asImageBitmap(), "Page ${i + 1} of ${pages.size}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) } }
    if (del) Confirm("Delete this saved copy?", "Your records aren't affected.", "Delete", { vm.run("Deleted", go::back) { vm.repo.deleteReport(id) } }, { del = false }) }

// --- backup, security, settings

@Composable private fun Secret(label: String, v: String, set: (String) -> kotlin.Unit, digits: Boolean = false, support: String? = null) = OutlinedTextField(v, { set(if (digits) it.filter(Char::isDigit).take(12) else it) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), supportingText = support?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = if (digits) KeyboardType.NumberPassword else KeyboardType.Password))

@Composable private fun RestoreFlow(vm: AppVm, done: () -> kotlin.Unit) { var uri by remember { mutableStateOf<Uri?>(null) }; var pw by remember { mutableStateOf("") }; var c by remember { mutableStateOf<BackupContents?>(null) }; var err by remember { mutableStateOf<String?>(null) }; val busy by vm.busy.collectAsState(); val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it == null) done() else uri = it }; LaunchedEffect(Unit) { open.launch(arrayOf("*/*")) }; val u = uri ?: return; val x = c
    if (x == null) AlertDialog(done, { TextButton({ err = null; vm.openBackup(u, pw, { err = it }) { c = it } }, enabled = pw.isNotEmpty() && !busy) { Text(if (busy) "Checking" else "Open") } }, dismissButton = { TextButton(done) { Text("Cancel") } }, title = { Text("Backup password") }, text = { Column { Secret("Password", pw, { pw = it; err = null }); err?.let { Text(it, color = MaterialTheme.colorScheme.error) } } })
    else AlertDialog(done, { TextButton({ vm.restore(x, done) }, enabled = !busy) { Text("Replace everything", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(done) { Text("Cancel") } }, title = { Text("Restore this backup?") }, text = { Column { Text("Made ${when_(x.created)}."); Fact("Accounts", "${x.count("Account")}"); Fact("Transactions", "${x.count("Txn")}"); Fact("Expenses", "${x.count("Expense")}"); Fact("Bills", "${x.count("Bill")}"); Spacer(Modifier.height(8.dp)); Text("This replaces everything in EverKit now. It doesn't merge. It can't be undone unless you have another backup.") } }) }

@Composable fun BackupPage(s: UiState, vm: AppVm, go: Go) { var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }; var res by remember { mutableStateOf(false) }; val busy by vm.busy.collectAsState(); val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u -> if (u != null) { vm.saveBackup(u, a); a = ""; b = "" } }
    if (res) RestoreFlow(vm) { res = false }
    Page("Backup and restore", go::back) { item { Text("Your budget is kept in your vault, so every EverKit backup includes it. This page makes a file of the budget alone. It is the same kind BudgetHQ used, so you can also open a backup from that app here.") }
        item { Panel { Text("Save a backup", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp)); Secret("Password", a, { a = it }, support = "At least 8 characters. Nobody can recover it for you."); Secret("Password again", b, { b = it }, support = if (b.isNotEmpty() && a != b) "These don't match yet" else null); Spacer(Modifier.height(8.dp)); Button({ save.launch("BudgetHQ-${s.today}.bhq") }, enabled = a.length >= 8 && a == b && !busy) { Text(if (busy) "Saving" else "Choose where to save") }; Hint(if (s.settings.lastBackup == 0L) "No backup saved yet" else "Last saved ${when_(s.settings.lastBackup)}") } }
        item { Panel { Text("Restore", style = MaterialTheme.typography.titleMedium); Text("Opens a backup and shows what's in it before anything changes. Works on a new phone too."); Spacer(Modifier.height(8.dp)); OutlinedButton({ res = true }) { Text("Choose a backup") } } } } }

@Composable fun SecurityPage(s: UiState, vm: AppVm, go: Go) { val on = vm.host.sealed; var old by remember { mutableStateOf("") }; var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }; val busy by vm.busy.collectAsState()
    Page("Security", go::back) { if (!s.settings.demo) item { Panel { Text(if (on) "Change the passphrase" else "Protect your budget with a passphrase", style = MaterialTheme.typography.titleMedium); Text(if (on) "Your budget is encrypted in the vault, and locks a minute after you leave EverKit." else "Without one, anyone who can open your vault folder can read your budget. With one, it is encrypted, and it locks a minute after you leave EverKit."); Spacer(Modifier.height(8.dp))
            if (on) Secret("Passphrase now", old, { old = it }); Secret("New passphrase", a, { a = it }, support = "At least 8 characters. Nobody can recover it for you. Without it, your budget is lost."); Secret("New passphrase again", b, { b = it }, support = if (b.isNotEmpty() && a != b) "These don't match yet" else null); Spacer(Modifier.height(8.dp))
            Button({ vm.run("Passphrase saved", { old = ""; a = ""; b = "" }) { vm.host.setPassphrase(old.takeIf { on }, a) } }, enabled = a.length >= 8 && a == b && (!on || old.isNotEmpty()) && !busy) { Text(if (busy) "Working" else "Save") }
            if (on) OutlinedButton({ vm.host.lock() }) { Text("Lock now") }; if (!on) Hint("Backups you made earlier, and copies of the vault, are not changed. They may still hold a readable budget.") } }
        item { Panel { Toggle("Block screenshots", "Also hides your budget in the recent apps view. Not used in demo mode.", s.settings.secureScreen) { v -> vm.set { it.copy(secureScreen = v) } } } } } }

@Composable fun SettingsPage(s: UiState, vm: AppVm, go: Go) { val x = s.settings; var wipe by remember { mutableStateOf(false) }; val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.set { it.copy(reminders = true) } else vm.say("Allow notifications in Android settings to use reminders") }
    Page("Settings", go::back) { item { Section("Reminders"); Panel { Toggle("Daily check", "Once a day, EverKit tells you if anything needs attention. Android may delay it to save battery.", x.reminders) { on -> if (on && Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.set { it.copy(reminders = on) } }; if (x.reminders) { Text("Bills due within", style = MaterialTheme.typography.titleSmall); Chips(listOf(0, 1, 3, 7), x.remindDays, { if (it == 0) "Same day" else "$it day${if (it == 1) "" else "s"}" }) { v -> vm.set { it.copy(remindDays = v) } }; Toggle("Show names and amounts", "Off keeps the notice private. On also leaves the coming notices readable in EverKit's own storage, even with a passphrase.", x.remindDetails) { v -> vm.set { it.copy(remindDetails = v) } }
            val hrs = (0..23).toList(); fun h(n: Int) = "${if (n % 12 == 0) 12 else n % 12} ${if (n < 12) "am" else "pm"}"
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Pick("Check at about", hrs, x.remindHour, ::h, { v -> vm.set { it.copy(remindHour = v) } }); Pick("Quiet from", hrs, x.quietFrom, ::h, { v -> vm.set { it.copy(quietFrom = v) } }); Pick("Quiet until", hrs, x.quietTo, ::h, { v -> vm.set { it.copy(quietTo = v) } }) }
            Spacer(Modifier.height(8.dp)); Text("Remind me about", style = MaterialTheme.typography.titleSmall); AlertKind.entries.forEach { k -> Toggle(k.label, k.about, k.name !in x.remindOff) { on -> vm.set { it.copy(remindOff = if (on) it.remindOff - k.name else it.remindOff + k.name) } } } } } }
        item { Section("Categories"); var n by rememberText(); Panel { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { s.books.categories.filter { !it.archived }.forEach { c -> InputChip(false, { vm.run("${c.name} removed from lists", undo = { vm.repo.saveCategory(c) }) { vm.repo.saveCategory(c.copy(archived = true)) } }, { Text(c.name) }, trailingIcon = { Icon(Icons.Default.Close, "Remove ${c.name}", Modifier.size(16.dp)) }) } }; Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextInput("New category", n, { n = it }, Modifier.weight(1f)); FilledTonalButton({ val c = Category(name = n.trim()); n = ""; vm.run("Added") { vm.repo.saveCategory(c) } }, enabled = n.isNotBlank()) { Text("Add") } } } }
        item { Section("Demo mode"); Panel { Text("Explore with sample data. It is thrown away when you leave and never mixes with your own records."); Spacer(Modifier.height(8.dp)); OutlinedButton({ vm.host.demo(!x.demo) }) { Text(if (x.demo) "Leave demo mode" else "Open demo mode") } } }
        item { Section("Delete"); Panel { Text(if (x.demo) "Clears the sample data." else "Erases every budget record in this vault, including saved reports. Backups you've saved elsewhere aren't touched."); Spacer(Modifier.height(8.dp)); OutlinedButton({ wipe = true }) { Text("Delete everything", color = MaterialTheme.colorScheme.error) } } } }
    if (wipe) { var t by remember { mutableStateOf("") }; AlertDialog({ wipe = false }, { TextButton({ wipe = false; vm.deleteEverything { go.back() } }, enabled = t.trim() == "DELETE") { Text("Delete everything", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton({ wipe = false }) { Text("Cancel") } }, title = { Text("Delete everything?") }, text = { Column { Text("This can't be undone. Type DELETE to confirm."); TextInput("Confirm", t, { t = it }) } }) } }

@Composable fun AuditPage(vm: AppVm, go: Go) { val l by produceState<List<Audit>?>(null) { value = vm.repo.audits() }; Page("Change history", go::back) { if (l?.isEmpty() == true) item { Hint("Edits, deletions, split changes and matched predictions will be listed here.") }; items(l.orEmpty(), { it.id }) { a -> var open by remember { mutableStateOf(false) }; Panel(onClick = { open = !open }) { Text("${a.action}: ${a.entity}", fontWeight = FontWeight.Medium); Hint(when_(a.at)); if (open && a.before.isNotBlank()) Hint("Before: ${if (LocalHide.current) "hidden" else a.before}") } } } }

@Composable fun PrivacyPage(go: Go) = Page("Privacy", go::back) { listOf("Nothing leaves this phone by itself" to "Nothing in the budget goes online. There are no accounts, ads or tracking.", "How it's stored" to "Your records are two files in the Records/Budget folder of your vault. Set a passphrase under Security to encrypt them.", "Sharing is up to you" to "A report or backup only leaves when you choose where to send it. After that, the app you picked handles it.", "Backups" to "An EverKit backup includes your budget. A backup made on the budget's own page is always encrypted with the password you give it.").forEach { (t, x) -> item { Panel { Text(t, style = MaterialTheme.typography.titleMedium); Text(x, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }
