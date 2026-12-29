package com.budgethq.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.budgethq.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** What the budget needs from the app around it. */
interface BudgetHost {
    /** Null if nothing has been kept yet. Fails if there is something that cannot be read. */
    suspend fun read(part: String): ByteArray?
    /** Safe to call with only some of the parts. They are all kept, or an error says otherwise. */
    suspend fun write(parts: Map<String, ByteArray>)
    val sealed: Boolean
    /** [old] is null for the first passphrase. */
    suspend fun setPassphrase(old: String?, new: String)
    fun leave()
    fun demo(on: Boolean)
    fun lock()
}

/**
 * One opened budget. The working copy is a database in memory only. The two files the host keeps are the real records:
 * they are read once here and written after every change, so nothing readable is left on the phone by a sealed budget.
 */
class BudgetSession private constructor(private val ctx: Context, val host: BudgetHost, val demo: Boolean) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val db = BudgetDb.open(ctx)
    val prefs = Prefs(ctx, demo); private val backup = BackupManager(db, prefs)
    private val saving = Mutex()
    private val kept = mutableMapOf<String, ByteArray>()
    val vm = AppVm(ctx, RoomRepository(db), prefs, backup, db, this, scope)

    private suspend fun load() {
        val books = host.read(BOOKS) ?: return
        val j = JSONObject(books.decodeToString()); if (j.optString("format") != FORMAT || j.getInt("schema") > SCHEMA) throw BackupException("The budget in this vault was made by a newer EverKit. Update the app to use it.")
        val r = host.read(REPORTS)
        if (r != null) { val t = JSONObject(r.decodeToString()).getJSONObject("tables"); t.keys().forEach { j.getJSONObject("tables").put(it, t.get(it)) } }
        backup.replaceAll(BackupContents(j), note = false)
        kept[BOOKS] = books; if (r != null) kept[REPORTS] = r
    }

    /** Writes what changed. If that fails, the change is taken back so the screen never shows more than what is kept. */
    suspend fun save(): Unit = saving.withLock {
        if (demo) return
        val now = withContext(Dispatchers.IO) { mapOf(BOOKS to part(ALL_TABLES - REPORT_TABLE, true), REPORTS to part(listOf(REPORT_TABLE), false)) }
        val changed = now.filter { (k, v) -> kept[k]?.contentEquals(v) != true }; if (changed.isEmpty()) return
        try { withContext(NonCancellable) { host.write(changed); kept += changed } } catch (e: Exception) {
            withContext(NonCancellable) { runCatching { if (host.read(BOOKS) == null) backup.clear() else load() } }
            throw BackupException("This change could not be kept, so it was undone. ${e.message.orEmpty()}")
        }
        Reminders.plan(ctx, vm.repo.current(), prefs.now())
    }
    private suspend fun part(tables: List<String>, settings: Boolean): ByteArray = JSONObject().put("format", FORMAT).put("schema", SCHEMA).put("created", 0).apply { if (settings) put("settings", JSONObject(prefs.portable())) }.put("tables", backup.dump(tables)).toString(1).toByteArray()

    fun close() { scope.cancel(); GlobalScope.launch(Dispatchers.IO) { runCatching { db.close() } } }

    companion object {
        const val BOOKS = "Books"; const val REPORTS = "Reports"; const val FORMAT = "everkit-budget"; const val REPORT_TABLE = "ReportSnapshot"
        suspend fun open(ctx: Context, host: BudgetHost, demo: Boolean = false): BudgetSession {
            val s = BudgetSession(ctx.applicationContext, host, demo)
            try { withContext(Dispatchers.IO) { if (demo) Demo.seed(s.vm.repo) else s.load() } } catch (e: Throwable) { s.close(); throw e }
            return s
        }
    }
}

/** Call once when the app starts. */
fun startBudget(c: Context) {
    File(c.cacheDir, "share").deleteRecursively() // exported copies don't outlive the session that made them
    c.getSystemService(NotificationManager::class.java).createNotificationChannels(Reminders.channels.map { (id, n) -> NotificationChannel(id, n, NotificationManager.IMPORTANCE_DEFAULT) })
}

@Composable fun BudgetPages(b: BudgetSession) {
    val holder = rememberSaveableStateHolder(); val s by b.vm.settings.collectAsStateWithLifecycle(); val set = s ?: return
    LaunchedEffect(b) { b.vm.refreshDay() }
    CompositionLocalProvider(LocalHide provides set.hideBalances) { holder.SaveableStateProvider("main") { Root(b.vm) } }
}
