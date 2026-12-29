package com.budgethq.app

import android.content.Context
import android.net.Uri
import com.budgethq.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class HouseholdView(val space: Space, val members: List<Participant>, val positions: List<Settlements.Position>, val owes: List<Settlements.Owes>)

/** Everything screens show, computed once per change from the same engines the reports use. */
data class UiState(
    val books: Books, val settings: Settings, val today: LocalDate, val space: String?,
    val balances: Map<String, Long>, val buckets: Map<String, Long>, val safe: Map<Mode, SafeToSpend>, val upcoming: List<Upcoming>, val payday: Pair<LocalDate, IncomeSource>?,
    val month: List<DayPoint>, val households: List<HouseholdView>, val budgets: List<Ledger.BudgetStatus>, val suggestions: List<ExpenseIntel.Recurring>, val totals: Ledger.Totals, val goals: List<Goals.View>,
) {
    val spaces get() = space?.let { setOf(it) }
    val accounts get() = books.accounts.filter { !it.archived && (space == null || it.spaceId == space) }
    val me get() = books.self!!
    val defaultSpace get() = books.spaces.firstOrNull { it.id == space } ?: books.spaces.first { !it.archived }
}

data class Msg(val text: String, val undo: (suspend () -> Unit)? = null)
class Draft(val config: ReportConfig, val report: Report, val pdf: ByteArray)

class AppVm(private val ctx: Context, val repo: BudgetRepository, val prefs: Prefs, private val backup: BackupManager, private val db: BudgetDb, val session: BudgetSession, private val viewModelScope: CoroutineScope) {
    val host get() = session.host
    val settings = prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val fatal = MutableStateFlow<String?>(null)
    private val today = MutableStateFlow(LocalDate.now()); val space = MutableStateFlow<String?>(null)
    private val books = repo.books.catch { fatal.value = it.message ?: "Your data could not be opened." }
    private val _msg = Channel<Msg>(Channel.BUFFERED); val messages = _msg.receiveAsFlow()
    /** Values another page hands to the next calculator it opens. */
    var prefill: Map<String, String>? = null
    val draft = MutableStateFlow<Draft?>(null); val busy = MutableStateFlow(false)

    /** Null while loading; a state with no self participant means onboarding is needed. */
    val state: StateFlow<UiState?> = combine(books, prefs.settings, today, space) { b, s, t, sp -> compute(b, s, t, sp?.takeIf { id -> b.spaces.any { it.id == id } }) }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun refreshDay() { today.value = LocalDate.now() }

    private fun compute(b: Books, s: Settings, t: LocalDate, sp: String?): UiState {
        val set = sp?.let { setOf(it) }; val pay = CashFlow.nextPayday(b, t, set)
        // "Until payday" ends the day before the money arrives; with no payday known, look two weeks ahead.
        val until = if (s.horizonDays > 0) t.plusDays(s.horizonDays.toLong()) else pay?.first?.minusDays(1)?.let { maxOf(it, t) } ?: t.plusDays(14)
        return UiState(b, s, t, sp, Ledger.balances(b), Ledger.bucketBalances(b), Mode.entries.associateWith { CashFlow.safeToSpend(b, t, until, it, s.buffer, set) }, CashFlow.upcoming(b, t, t.plusDays(92), set), pay,
            CashFlow.project(b, t, t.plusDays(30), s.mode, set),
            b.spaces.filter { !it.archived && (sp == null || it.id == sp) && b.membersOf(it.id).size > 1 }.map { x -> val p = Settlements.current(b, x.id, t); HouseholdView(x, b.membersOf(x.id), p, Settlements.whoOwesWhom(p)) },
            b.budgets.filter { sp == null || it.spaceId == sp }.map { Ledger.budgetStatus(b, it, t) }, ExpenseIntel.detect(b, t), Ledger.personalTotals(b, t.withDayOfMonth(1), t, set), Goals.all(b, t, set))
    }

    /** Changes under way. Two can overlap, and a lock waits for all of them. */
    private val running = MutableStateFlow(0)
    suspend fun settled() { withTimeoutOrNull(15_000) { running.first { it == 0 } } }
    /** Runs a change, reports the outcome, and offers undo where one is supplied. */
    fun run(done: String, then: () -> Unit = {}, undo: (suspend () -> Unit)? = null, block: suspend () -> Unit) { viewModelScope.launch {
        running.value++; busy.value = true
        try { block(); session.save(); if (done.isNotEmpty()) _msg.trySend(Msg(done, undo)); then() } catch (e: CancellationException) { throw e } catch (e: Exception) { _msg.trySend(Msg(e.message ?: "That didn't work. Nothing was changed.")) } finally { running.value--; busy.value = running.value > 0 }
    } }
    fun say(s: String) { _msg.trySend(Msg(s)) }
    fun set(f: (Settings) -> Settings) { viewModelScope.launch { val old = prefs.settings.first(); val n = f(old); prefs.update(n); if (!n.demo) try { session.save(); Reminders.plan(ctx, repo.current(), n) } catch (e: Exception) { say(e.message ?: "That setting could not be kept.") }; if (n.reminders != old.reminders || n.remindHour != old.remindHour) Reminders.schedule(ctx, n) } }

    fun buildReport(c: ReportConfig, then: () -> Unit) = run("", then) { withContext(Dispatchers.Default) {
        val now = LocalDate.now(); val ref = c.reference.ifBlank { "BHQ-" + now.format(DateTimeFormatter.ofPattern("yyMMdd")) + "-" + "%04X".format(java.security.SecureRandom().nextInt(0x10000)) }
        val cfg = c.copy(reference = ref); val r = ReportBuilder(repo.current(), cfg, now).build(); draft.value = Draft(cfg, r, ReportPdf(r).render())
    } }
    /** Keeps an unchangeable copy the first time a report leaves the app. */
    suspend fun keep(d: Draft) { if (repo.reports().none { it.reference == d.config.reference }) d.config.let { c -> repo.saveReport(ReportSnapshot(reference = c.reference, title = d.report.title, createdAt = System.currentTimeMillis(), fromDate = c.from, toDate = c.to, forecastTo = c.forecastTo, spaceId = c.spaceId, recipientId = c.recipientId, plainText = ReportText.plain(d.report), csv = ReportText.csv(d.report), pdf = d.pdf)) } }

    suspend fun write(uri: Uri, data: ByteArray) = withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) } }
    suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }

    fun saveBackup(uri: Uri, pw: String) = run("Backup saved. Keep the password safe: it can't be recovered.") {
        val d = backup.create(pw.toCharArray()); write(uri, d); backup.open(read(uri), pw.toCharArray()) // read it back so a bad file is noticed now
        prefs.update(prefs.settings.first().copy(lastBackup = System.currentTimeMillis()))
    }
    fun openBackup(uri: Uri, pw: String, onError: (String) -> Unit, onOpen: (BackupContents) -> Unit) = run("") { try { onOpen(backup.open(read(uri), pw.toCharArray())) } catch (e: BackupException) { onError(e.message!!) } }
    fun restore(c: BackupContents, then: () -> Unit) = run("Backup restored", then) { backup.replaceAll(c) }
    fun deleteEverything(then: () -> Unit) = run("", then) { withContext(Dispatchers.IO) { db.clearAllTables() } }
}
