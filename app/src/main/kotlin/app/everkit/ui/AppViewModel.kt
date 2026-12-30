package app.everkit.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.everkit.EverKitApp
import com.budgethq.app.BudgetHost
import com.budgethq.app.BudgetSession
import app.everkit.core.Inventory as InventoryRules
import app.everkit.core.Article
import app.everkit.core.Guide
import app.everkit.core.Kind
import app.everkit.core.Knowledge
import app.everkit.core.AttachmentCheck
import app.everkit.core.BackupInfo
import app.everkit.core.BigDay
import app.everkit.core.CalendarEvent
import app.everkit.core.CalendarFile
import app.everkit.core.InputError
import app.everkit.core.Online
import app.everkit.core.Sums
import app.everkit.core.Calculators
import app.everkit.core.OwnCalculator
import app.everkit.core.VaultException
import app.everkit.core.toEvent
import app.everkit.core.toTask
import app.everkit.core.Codes
import app.everkit.core.Reading
import app.everkit.core.Tool
import app.everkit.core.ListFile
import app.everkit.core.NoteFile
import app.everkit.core.Part
import app.everkit.core.PartSize
import app.everkit.core.PrivateFile
import app.everkit.core.Record
import app.everkit.core.RecordFile
import app.everkit.core.Priority
import app.everkit.core.Repeat
import app.everkit.core.Task
import app.everkit.core.TaskFile
import app.everkit.core.Vault
import app.everkit.data.HomePart
import app.everkit.data.ProjectPdf
import app.everkit.data.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import app.everkit.core.Mesh
import com.contentshq.ChqBackup
import com.contentshq.Event
import com.contentshq.Owner
import com.contentshq.ReportOptions
import com.contentshq.ReportPdf
import com.contentshq.reportOf
import org.json.JSONObject
import java.io.File
import java.time.Instant

enum class Screen(val title: String) {
    Home("Home"), Notes("Notes"), Tasks("To-dos"), Vault("Vault"), Editor("Note"), TaskEditor("To-do"), Trash("Trash"), History("Earlier versions"), LinkPicker("Choose where it goes"), Projects("Projects"), Equipment("Equipment"), Inventory("Inventory"), Network("Network notebook"),
    RecordEditor("Details"), PlacePicker("Choose"), CountSheets("Count sheets"), Help("Help"),
    Private("Private notes"), PrivateEditor("Private note"), Backup("Back up and restore"), Server("Your server"), ServerProject("On the server"), Sections("Sections"), Feedback("App feedback"), Add("Add something new"), Capture("Add something new"), Inbox("Inbox"), HomeEditor("Home page"), Files("Attached files"),
    Library("Knowledge"), Article("Article"), Guide("Troubleshooting"), Reader("Reading"),
    Tools("Tools"), Tool("Tool"), More("More"), MenuEditor("Bottom menu"), FileMatch("Use a file"), FileJobs("File jobs"), Engines("File tool settings"), Budget("Budget"), Report("Home contents report"), BringIn("Bring in from ContentsHQ")
}

/** Something being edited. Leaving its screen saves it. */
sealed interface Draft { var links: List<String>; val id: String?; /** What the user has entered, without dates and version numbers. */ val content: Any }
sealed interface HasFiles : Draft { var attachments: List<String> }

/** [base] is the saved file it started from, or null for a new note. */
class NoteDraft(base: NoteFile?, title: String = base?.note?.title.orEmpty(), body: String = base?.note?.body.orEmpty(), startLinks: List<String> = emptyList(), inbox: Boolean = base?.inInbox == true, /** Folder for a new note, or for one leaving the inbox. */ var dir: String = Vault.NOTES) : HasFiles {
    /** Shows the boxes for a measurement. */
    var measuring = false
    /** Takes in what is typed on the page but not yet in the note. */
    var finish: (() -> Unit)? = null
    private val startLinks = startLinks
    var base by mutableStateOf(base)
    var title by mutableStateOf(title)
    var body by mutableStateOf(body)
    var tags by mutableStateOf(base?.note?.tags?.joinToString(", ").orEmpty())
    override var attachments by mutableStateOf(base?.note?.attachments.orEmpty())
    override var links by mutableStateOf(base?.note?.links ?: startLinks)
    /** Turning this off moves the note out of the inbox when it is saved. */
    var inbox by mutableStateOf(inbox)
    override val id get() = base?.note?.id
    override val content get() = listOf(title, body, tags, attachments, links, inbox)
    /** The version from before this spell of typing is already in the history, so saves along the way add no more. */
    var kept = false
    fun tagList() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    fun changed(): Boolean = base?.note?.let { it.title != title || it.body != body || it.tags != tagList() || it.attachments != attachments || it.links != links || base?.inInbox != inbox }
        ?: (title.isNotBlank() || body.isNotBlank() || attachments.isNotEmpty() || links != startLinks)
}

class RecordDraft(base: RecordFile?, start: Record? = null) : HasFiles {
    var base by mutableStateOf(base)
    var record by mutableStateOf(base?.record ?: start!!)
    private val blank = record
    override var links: List<String>
        get() = record.links
        set(v) { record = record.copy(links = v) }
    override var attachments: List<String>
        get() = record.attachments
        set(v) { record = record.copy(attachments = v) }
    override val id get() = base?.record?.id
    override val content get() = record.copy(id = "", updated = Instant.EPOCH, created = Instant.EPOCH, revision = 0)
    fun field(key: String) = record.fields[key].orEmpty()
    fun set(key: String, value: String) { record = record.copy(fields = if (value.isEmpty()) record.fields - key else record.fields + (key to value)) }
    // Choosing a room or a status is not enough on its own to make a new record.
    fun changed() = base?.let { it.record != record } ?: (record.copy(fields = record.fields - "status", parent = null) != blank.copy(fields = blank.fields - "status", parent = null))
}

/** Its text is only ever saved sealed. Private notes cannot be linked, because the link would show that they exist. */
class PrivateDraft(base: PrivateFile?) : Draft {
    var base by mutableStateOf(base)
    var title by mutableStateOf(base?.note?.title.orEmpty())
    var body by mutableStateOf(base?.note?.body.orEmpty())
    override var links: List<String>
        get() = emptyList()
        set(_) {}
    override val id get() = base?.note?.id
    override val content get() = title to body
    fun changed() = base?.note?.let { it.title != title || it.body != body } ?: (title.isNotBlank() || body.isNotBlank())
}

class TaskDraft(base: TaskFile?, links: List<String> = emptyList()) : Draft {
    var base by mutableStateOf(base)
    private val startLinks = links
    var task by mutableStateOf(base?.task ?: Task("", "", links = links, created = Instant.EPOCH, updated = Instant.EPOCH))
    override var links: List<String>
        get() = task.links
        set(v) { task = task.copy(links = v) }
    override val id get() = base?.task?.id
    override val content get() = task.copy(id = "", updated = Instant.EPOCH, created = Instant.EPOCH, revision = 0)
    /** A step that is still empty is only a place to type. */
    fun tidy(t: Task = task) = t.copy(steps = t.steps.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() })
    fun changed() = base?.let { it.task != tidy() } ?: (task.title.isNotBlank() || task.details.isNotBlank() || task.links != startLinks || tidy().steps.isNotEmpty())
}

/** A backup or restore in progress. [total] is 0 when it is not known. */
class LongJob(val label: String, val total: Long, val done: Long, val job: Job)
/** A backup file the user picked. [info] is set once the whole file has been read and found good. */
class Picked(val uri: Uri, val sealed: Boolean, val passphrase: String? = null, val info: BackupInfo? = null, val problem: String? = null)

class Route(val screen: Screen, val draft: Draft? = null, /** The built-in article or guide shown. */ val item: String? = null)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as EverKitApp).repository
    val vault = repo.state
    private val stack = mutableStateListOf(Route(Screen.Home))
    val screen get() = stack.last().screen
    val item get() = stack.last().item
    val canGoBack get() = stack.size > 1
    /** The item being edited, also while its history is on top of it. */
    val draft: Draft? get() = stack.lastOrNull { it.draft != null }?.draft
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var createIn by mutableStateOf<Pair<Uri, String>?>(null); private set
    var query by mutableStateOf(""); private set
    /** Kept here so that coming back from an article finds the list as it was. */
    var toolQuery by mutableStateOf("")
    val toolList = LazyListState()
    // The calculator. Kept while EverKit is open, so that looking something up does not lose a sum.
    var sum by mutableStateOf("")
    var degrees by mutableStateOf(true)
    /** Newest first: what was typed, the answer, and whether angles were in degrees. */
    var sums by mutableStateOf<List<Pair<String, Pair<Double, Boolean>>>>(emptyList())
    val timers = (app as EverKitApp).timers
    val torch get() = getApplication<EverKitApp>().torch
    var libraryQuery by mutableStateOf("")
    /** Only articles with this in them, if set. */
    internal var libraryMark by mutableStateOf<Mark?>(null)
    internal val look = Look(getApplication())
    val libraryList = LazyListState()
    var results by mutableStateOf<List<NoteFile>>(emptyList()); private set
    var revisions by mutableStateOf<List<Vault.Revision>>(emptyList()); private set
    var files by mutableStateOf<AttachmentCheck?>(null); private set
    var long by mutableStateOf<LongJob?>(null); private set
    var sizes by mutableStateOf<Map<Part?, PartSize>?>(null); private set
    var backedUp by mutableStateOf<BackupInfo?>(null); private set
    var picked by mutableStateOf<Picked?>(null); private set
    private var leftAt = 0L
    private var locking: Job? = null
    private val saving = Mutex()
    private var searching: Job? = null
    private var lastSave: Job? = null

    private fun run(label: String? = null, scope: CoroutineScope = viewModelScope, block: suspend () -> Unit) = scope.launch {
        if (label != null) busy = label
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            message = e.message ?: "Something went wrong. Nothing was removed."
        } finally { if (label != null) busy = null }
    }
    private fun open() = vault.value as? VaultState.Open

    fun onShown() {
        locking?.cancel()
        // The timer does not run while Android has the app frozen, so check the clock as well.
        if (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt >= LOCK_AFTER) lockAll()
        leftAt = 0
        load()
    }
    fun onHidden() {
        saveDraft()
        if (open()?.privateNotes == null && !(budgetSealed && budget != null)) return
        leftAt = SystemClock.elapsedRealtime()
        locking = viewModelScope.launch { delay(LOCK_AFTER); lockAll() }
    }
    private fun load() = run { if (open() != null) repo.refresh(false) else repo.start() }

    // Navigation
    fun go(s: Screen) { saveDraft(); stack.clear(); stack += Route(Screen.Home); if (s != Screen.Home) stack += Route(s) }
    /** Touching the page already shown goes back to its top. */
    fun tap(s: Screen) {
        if (s != screen) return go(s)
        if (s == Screen.Tools) { toolQuery = ""; toolList.requestScrollToItem(0) }
        if (s == Screen.Library) { libraryQuery = ""; libraryMark = null; libraryList.requestScrollToItem(0) }
    }
    fun push(s: Screen) { saveDraft(auto = true); if (screen != s) stack += Route(s) }
    /** For widgets, notices, labels and shared things, so that Back goes home and not to whatever was open last time. */
    fun fromOutside() { if (open() != null) go(Screen.Home) }
    fun back() {
        if (stack.size < 2) return
        if (stack.last().draft == null) { stack.removeAt(stack.lastIndex); return }
        saveDraft()
        stack.removeAt(stack.lastIndex)
        // The item underneath may have been changed from the one just closed.
        val under = stack.last().draft ?: return
        run { lastSave?.join(); reload(under)?.let { if (stack.last().draft === under) stack[stack.lastIndex] = it } }
    }
    private fun reload(d: Draft): Route? = when (d) {
        is NoteDraft -> open()?.notes?.firstOrNull { it.note.id == d.id }?.let { Route(Screen.Editor, NoteDraft(it)) }
        is TaskDraft -> open()?.tasks?.firstOrNull { it.task.id == d.id }?.let { Route(Screen.TaskEditor, TaskDraft(it)) }
        is PrivateDraft -> open()?.privateNotes?.firstOrNull { it.note.id == d.id }?.let { Route(Screen.PrivateEditor, PrivateDraft(it)) }
        is RecordDraft -> open()?.records?.firstOrNull { it.record.id == d.id }?.let { Route(Screen.RecordEditor, RecordDraft(it)) }
    }

    // Vault
    fun folderChosen(uri: Uri?) {
        if (uri == null) return
        run("Looking in the folder") {
            when (val f = repo.choose(uri)) {
                is Vault.Companion.Found.CanCreate -> createIn = uri to f.subfolder
                is Vault.Companion.Found.Existing -> newVault()
            }
        }
    }
    fun cancelCreate() { createIn = null }
    fun confirmCreate() {
        val (uri, sub) = createIn ?: return
        createIn = null
        run("Creating your vault") { repo.create(uri, sub); newVault() }
    }
    private fun newVault() { query = ""; results = emptyList(); if (draft == null) go(Screen.Home) }
    fun prepareForCopy() = run("Checking every file") { repo.prepareForCopy() }
    fun rebuild() = run("Reading every file") { repo.refresh(true); message = "Index rebuilt." }
    fun setSection(module: String, on: Boolean) = run { repo.setSection(module, on) }

    // Private notes
    fun createPrivate(passphrase: String) = run("Setting up") { repo.createPrivate(passphrase.toCharArray()) }
    fun unlockPrivate(passphrase: String) = run("Unlocking") { repo.unlockPrivate(passphrase.toCharArray()) }
    fun changePassphrase(old: String, new: String, done: () -> Unit) = run("Changing the passphrase") {
        repo.changePassphrase(old.toCharArray(), new.toCharArray()); message = "Passphrase changed. Older backups still open with the old one."; done()
    }
    /** Saves what is open first, and takes private screens off the display before the notes are dropped. */
    private fun lockAll() { if (open()?.privateNotes != null) lockPrivate(); if (budgetSealed) closeBudget() }

    // Budget
    var budget by mutableStateOf<BudgetSession?>(null); private set
    var budgetSealed by mutableStateOf(false); private set
    /** Null while looking, otherwise whether the passphrase is needed. */
    var budgetLocked by mutableStateOf<Boolean?>(null); private set
    var budgetError by mutableStateOf<String?>(null); private set
    private var budgetVault = ""
    private val budgetHost = object : BudgetHost {
        override val sealed get() = budgetSealed
        override suspend fun read(part: String) = repo.budget { it.read(part) }
        override suspend fun write(parts: Map<String, ByteArray>) = repo.budget(true) { check(vaultId() == budgetVault) { "Another vault is open now." }; it.write(parts) }
        override suspend fun setPassphrase(old: String?, new: String) { try { repo.budget(true) { it.setPassphrase(old?.toCharArray(), new.toCharArray()) } } finally { budgetSealed = repo.budget { it.sealed } } }
        override fun leave() { if (budget?.demo == true) closeBudget(); back() }
        override fun demo(on: Boolean) { closeBudget(); openBudget(demo = on) }
        override fun lock() = closeBudget()
    }
    private fun vaultId() = open()?.id.orEmpty()
    fun openBudget(passphrase: String? = null, demo: Boolean = false) {
        if (budget != null && budgetVault != vaultId()) closeBudget()
        if (budget != null || busy != null) return
        run("Opening the budget") {
            closing?.join(); budgetError = null; budgetVault = vaultId()
            try {
                if (passphrase != null) repo.budget(true) { it.unlock(passphrase.toCharArray()) }
                budgetSealed = repo.budget { it.sealed }; budgetLocked = !demo && repo.budget { it.locked }
                if (budgetLocked == false) budget = BudgetSession.open(getApplication(), budgetHost, demo)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { budgetError = e.message ?: "The budget could not be opened. Nothing was changed." }
        }
    }
    private var closing: Job? = null
    /** A change still being kept is finished before the key goes, and nothing opens the budget again until then. */
    fun closeBudget() { val b = budget; val before = closing; budget = null; budgetLocked = null; closing = run { before?.join(); b?.vm?.settled(); b?.close(); repo.budget { it.lock() } } }

    fun lockPrivate() {
        (draft as? PrivateDraft)?.let(::saveDraft)
        stack.removeAll { it.draft is PrivateDraft }
        run { lastSave?.join(); repo.lockPrivate() }
    }
    fun openPrivate(f: PrivateFile?) { stack += Route(Screen.PrivateEditor, PrivateDraft(f)) }
    fun restore(f: PrivateFile) = run { repo.savePrivate(f, f.note.title, f.note.body); message = "Note restored." }
    fun deleteForever(f: PrivateFile) = run { repo.deletePrivateForever(f); message = "Deleted." }

    // Backup and restore
    fun loadSizes() = run { sizes = null; sizes = repo.backupSizes() }
    internal val desk = ServerDesk(this, repo, app)
    /** Everything typed so far is in the vault when this returns. */
    internal suspend fun settled() { saveDraft(); lastSave?.join() }
    /** After a sync, pages underneath show what is in the vault now, and pages of things that left it are closed. Something being typed is kept. */
    internal fun freshen() {
        for (i in stack.indices.reversed()) {
            val d = stack[i].draft ?: continue; if (d.id == null || d is PrivateDraft) continue
            val dirty = when (d) { is NoteDraft -> d.changed(); is TaskDraft -> d.changed(); is RecordDraft -> d.changed(); is PrivateDraft -> true }
            if (dirty) continue
            val r = reload(d); val gone = when (val n = r?.draft) { null -> true; is NoteDraft -> n.base?.inTrash == true; is TaskDraft -> n.task.trashedAt != null; is RecordDraft -> n.record.trashedAt != null; else -> false }
            if (gone) stack.removeAt(i) else if (stack[i].screen == r!!.screen) stack[i] = r
        }
    }
    internal fun runLong(stopped: String = "Stopped. Nothing was changed.", block: suspend (show: (String, Long, Long) -> Unit) -> Unit) {
        if (long != null) return
        lateinit var job: Job
        // Not tied to the screen, so that turning the phone or going back does not stop it.
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                block { label, total, done ->
                    // Called for every block of data, so only pass on what would look different.
                    val old = long
                    if (old == null || old.label != label || done < old.done || done - old.done >= if (total < 100_000) 1 else maxOf(total / 200, 1_000_000)) long = LongJob(label, total, done, job)
                }
            } catch (e: CancellationException) { message = stopped } catch (e: Exception) {
                message = e.message ?: "Something went wrong. Nothing was changed."
            } finally { long = null }
        }
        long = LongJob("Starting", 0, 0, job)
        job.start()
    }
    fun backup(to: Uri, leaveOut: Set<Part>, passphrase: String?) = runLong { show ->
        saveDraft(); lastSave?.join()
        backedUp = null
        val total = sizes.orEmpty().filterKeys { it !in leaveOut }.values.sumOf { it.bytes }
        backedUp = repo.backup(to, leaveOut, passphrase?.toCharArray(), { show("Backing up", total, it) }, { show("Checking the backup", repo.sizeOf(to), it) })
    }
    fun pickBackup(uri: Uri) = run {
        val sealed = repo.isSealed(uri)
        picked = Picked(uri, sealed)
        if (!sealed) checkPicked(null)
    }
    fun checkPicked(passphrase: String?) {
        val p = picked ?: return
        runLong { show ->
            val size = repo.sizeOf(p.uri)
            picked = try {
                Picked(p.uri, p.sealed, passphrase, repo.checkBackup(p.uri, passphrase?.toCharArray()) { show("Checking the backup", size, it) })
            } catch (e: java.io.IOException) { Picked(p.uri, p.sealed, problem = e.message ?: "This file could not be read.") }
        }
    }
    fun restorePicked(folder: Uri) {
        val p = picked ?: return
        val info = p.info ?: return
        runLong { show ->
            saveDraft(); lastSave?.join()
            try {
                repo.restoreBackup(p.uri, p.passphrase?.toCharArray(), info, folder) { show("Restoring", repo.sizeOf(p.uri), it) }
            } catch (e: java.io.IOException) {
                picked = Picked(p.uri, p.sealed, p.passphrase, info, e.message ?: "It could not be restored there.")
                return@runLong
            }
            picked = null; newVault(); message = "Restored and checked. This is now the vault in use."
        }
    }
    fun forgetPicked() { picked = null }
    fun setTheme(t: String) = run { repo.setTheme(t) }

    // Opening items. A save may still be running, so start from its result and not from what was on screen.
    fun newArticle() { saveDraft(); stack += Route(Screen.Editor, NoteDraft(null, dir = Knowledge.FOLDER)) }
    fun noteAbout(id: String) { saveDraft(); stack += Route(Screen.Editor, NoteDraft(null, startLinks = listOf(id))) }
    /** The copy is made at once, so it is there even if nothing in it is changed yet. */
    fun copyArticle(a: Article) = run {
        val f = repo.addArticle(a.title, Knowledge.asMarkdown(a), extra = listOf(Knowledge.basedOn(a)))
        stack += Route(Screen.Editor, NoteDraft(f)); message = "Copied to your vault. This one is yours to change."
    }
    fun saveFindings(g: Guide, text: String) = run {
        stack += Route(Screen.Editor, NoteDraft(repo.addArticle("${g.title}, ${java.time.LocalDate.now()}", text, links = listOf(g.id)))); message = "Saved. Add anything else worth remembering."
    }
    fun newNote(title: String = "", body: String = "") { saveDraft(); stack += Route(Screen.Editor, NoteDraft(null, title, body)) }
    fun capture(title: String = "", body: String = "") {
        // Tapping the widget twice should not stack two empty captures.
        if (screen == Screen.Capture && (draft as? NoteDraft)?.changed() == false) stack.removeAt(stack.lastIndex)
        saveDraft(); stack += Route(Screen.Capture, NoteDraft(null, title, body, inbox = true))
    }
    internal var feedback by mutableStateOf<FeedbackDraft?>(null)
    var feedbackOpen by mutableStateOf(false)
    /** The last one deleted, to put back. */
    var dropped by mutableStateOf<app.everkit.core.Feedback?>(null)
    /** Carries on with one that was started on the same page and not saved. */
    fun writeFeedback(old: app.everkit.core.Feedback?, place: String = "") {
        val now = feedback
        if (now == null || now.old != old || now.text.isBlank()) feedback = FeedbackDraft(old, place)
        feedbackOpen = true
    }
    internal fun saveFeedback(d: FeedbackDraft) {
        feedback = null; feedbackOpen = false
        change(ListFile.FEEDBACK) { l ->
            if (d.old != null && l.items.any { it.id == d.old.id }) l.copy(items = l.items.map { if (it.id == d.old.id) it.copy(place = d.place.trim(), kind = d.kind, text = d.text.trim()) else it })
            else l.copy(items = l.items + newFeedback(d.place, d.text, d.kind))
        }
        message = "Saved in App feedback."
    }
    fun dropFeedback(f: app.everkit.core.Feedback) { dropped = f; change(ListFile.FEEDBACK) { l -> l.copy(items = l.items.filter { it.id != f.id }) } }

    /** Back to the choices when the camera or picker was closed without taking anything. */
    fun nothingTaken(d: Draft) { if (screen == Screen.Capture && draft === d && d is NoteDraft && d.id == null && !d.changed()) { stack.removeAt(stack.lastIndex); stack += Route(Screen.Add) } }
    /** What the new thing starts with. The page opens the camera or picker once and clears it. */
    var start by mutableStateOf<Start?>(null)
    fun addNew(from: Start) = instead { capture(); start = from; (draft as NoteDraft).measuring = from == Start.MEASUREMENT }
    /** Goes on from the page that asks what to add, so that Back does not return to it. */
    fun instead(go: () -> Unit) { if (screen == Screen.Add) stack.removeAt(stack.lastIndex); go() }
    fun leave(d: NoteDraft) { d.finish?.invoke(); val new = d.changed(); back(); if (new) message = "Saved to your inbox." }
    /** Moves it out of the inbox. From the page for new things this also closes it. */
    fun keepAs(d: NoteDraft, folder: String, said: String) { d.dir = folder; d.inbox = false; if (screen == Screen.Capture) back() else saveDraft(d); message = said }
    fun link(d: Draft, id: String, title: String) {
        val sorting = d is NoteDraft && d.inbox
        d.links += id
        if (sorting) (d as NoteDraft).inbox = false
        back()
        if (screen == Screen.Capture) { back(); message = "Saved, and linked to $title." } else if (sorting) message = "Linked, and moved out of the inbox."
    }
    fun captureNext() { (draft as? NoteDraft)?.finish?.invoke(); stack.removeAt(stack.lastIndex).draft?.let(::saveDraft); capture(); message = "Saved to your inbox." }
    /** Starts something from a captured note. The note is kept and linked, so nothing in it can be lost. */
    fun promote(n: NoteDraft, kind: Kind?) {
        n.inbox = false
        saveDraft(n)
        run {
            lastSave?.join()
            val note = n.base?.note ?: return@run
            val now = Instant.EPOCH
            val route = if (kind == null) Route(Screen.TaskEditor, TaskDraft(repo.saveTask(null, Task("", note.title, links = listOf(note.id), created = now, updated = now)).first))
            else Route(Screen.RecordEditor, RecordDraft(repo.saveRecord(null, Record("", kind, note.title, fields = if (kind == Kind.PROJECT) mapOf("status" to "active") else emptyMap(),
                attachments = if (kind == Kind.PROJECT) emptyList() else note.attachments, links = listOf(note.id), created = now, updated = now)).first))
            if (stack.last().draft === n) stack.removeAt(stack.lastIndex)
            stack += route
            message = "${if (kind == null) "To-do" else kind.label} made. The note is linked to it."
        }
    }
    fun sort(notes: List<NoteFile>, keep: Boolean) = run {
        for (n in notes) if (keep) repo.save(n, n.note.title, n.note.body, n.note.tags, n.note.attachments, n.note.links) else repo.trash(n)
        message = "${count(notes.size, "note")} ${if (keep) "kept" else "moved to Trash"}."
    }
    fun star(id: String, on: Boolean) = run { repo.star(id, on) }
    fun setMenu(pages: List<String>) = run { repo.setMenu(pages) }
    fun <T> change(f: ListFile<T>, edit: (T) -> T) = run { repo.change(f, edit) }
    val recorder = (app as EverKitApp).recorder
    /** Recordings that did not reach the vault, for example because the phone stopped. */
    var unsaved by mutableStateOf<List<File>>(emptyList()); private set
    fun lookForRecordings() { unsaved = recorder.unsaved() }
    fun saveRecording(f: File) = run("Saving the recording") { try { repo.saveRecording(f, "") ; message = "Saved to your inbox." } finally { lookForRecordings() } }
    fun deleteRecording(f: File) { f.delete(); lookForRecordings() }
    /** What is in the boxes of the text and data tools. Kept here and not in saved state, which has room for very little. */
    var toTop by mutableIntStateOf(0)
    val bench = mutableStateMapOf<String, String>()
    /** The file last looked at on the checksum page, by name. */
    var checked by mutableStateOf<Pair<String, Sums>?>(null)
    var sqlTables by mutableStateOf<List<app.everkit.data.SqlTable>?>(null); private set
    var sqlOut by mutableStateOf<Result<List<app.everkit.data.SqlAnswer>>?>(null); private set
    var sqlBusy by mutableStateOf(false); private set
    private val practice get() = getApplication<EverKitApp>().practice
    private fun sql(work: suspend () -> Unit) { if (sqlBusy) return; sqlBusy = true; viewModelScope.launch { try { work() } catch (e: InputError) { sqlOut = Result.failure(e) } catch (e: android.database.SQLException) { sqlOut = Result.failure(InputError("The practice database cannot be read. Empty it to start again.")) } finally { sqlBusy = false } } }
    fun sqlLook() = sql { sqlTables = practice.tables() }
    fun sqlRun(text: String, undo: Boolean) = sql { sqlOut = null; sqlOut = Result.success(practice.run(text, undo)); sqlTables = practice.tables() }
    fun sqlClear() = sql { practice.clear(); sqlOut = null; sqlTables = practice.tables() }
    fun sqlLoad(uri: Uri) = sql {
        val name = repo.nameOf(uri).substringBeforeLast('.').trim().ifEmpty { "data" }
        val text = try { repo.readText(uri).first } catch (e: java.io.IOException) { throw InputError(e.message ?: "That file could not be read.") }
        val n = practice.load(name, app.everkit.core.Csv.read(text)); sqlTables = practice.tables(); message = "Made the table “$name” with ${if (n == 1) "1 row" else "$n rows"}."
    }
    // ---- the network pages ----
    var netBusy by mutableStateOf<String?>(null); private set
    val netOut = mutableStateMapOf<String, Result<Any>>()
    private var netLine: Online.Line? = null
    /** Runs one thing the owner asked for. It ends by itself after two minutes, or when they tap Stop or close EverKit. */
    fun net(key: String, host: String, work: (Online.Line) -> Any) {
        if (netBusy != null) return
        val line = Online.Line(); netLine = line; netBusy = key; netOut.remove(key)
        // Not a child of what waits for it, because a name lookup cannot be cut short and nobody should have to wait for it.
        val job = CoroutineScope(SupervisorJob() + Dispatchers.IO).async { work(line) }
        viewModelScope.launch {
            val out = try { Result.success(withTimeout(120_000) { job.await() }) } catch (e: TimeoutCancellationException) { Result.failure(InputError("Stopped after two minutes.")) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(InputError(Online.why(e, host.trim().take(80)))) } finally { line.close(); job.cancel() }
            if (netLine === line) { netOut[key] = out; netLine = null; netBusy = null }
        }
    }
    fun netStop() { netLine?.close(); netLine = null; netBusy = null }
    fun readText(uri: Uri, named: (String) -> Unit = {}, set: (String) -> Unit) = run("Opening the file") { val (t, guess) = repo.readText(uri); named(repo.nameOf(uri)); set(t); if (guess) message = "This file is not UTF-8, so it was read as an older Windows text. Accents may be wrong." }
    fun saveText(name: String, ending: String, text: String) = run { message = "Saved in your vault as " + repo.export(name, ending, text.toByteArray()) }
    fun checkFile(uri: Uri) = runLong { show -> checked = null; val total = repo.sizeOf(uri); checked = repo.nameOf(uri) to repo.sums(uri) { show("Reading the file", total, it) } }
    /** A calendar file that has been read, until its events are added or left. */
    class Events(val list: List<CalendarEvent>, val failed: Int)
    var events by mutableStateOf<Events?>(null)
    fun pickCalendar(uri: Uri) = run("Reading the calendar") { val (l, failed) = repo.readCalendar(uri); if (l.isEmpty()) message = if (failed == 0) "There are no events in this file." else "None of the events in this file could be understood." else events = Events(l, failed) }
    fun addEvents(l: List<CalendarEvent>) = run("Adding to-dos") { repo.addTasks(l.map { it.toTask(java.time.LocalDate.now()) }); events = null; message = if (l.size == 1) "1 to-do added." else "${l.size} to-dos added." }
    fun exportCalendar() = run("Saving the calendar") {
        val now = java.time.Instant.now(); val tasks = open()!!.tasks.map { it.task }.filter { it.due != null && !it.done && it.trashedAt == null }
        val text = CalendarFile.write(tasks.mapNotNull { it.toEvent() }, now, tasks.filter { it.anchor != null }.associate { it.toEvent()!!.uid to it.anchor!! })
        message = "Saved in your vault as " + repo.export("EverKit calendar ${java.time.LocalDate.now()}", "ics", text.toByteArray())
    }
    // Calculators the user makes
    fun saveCalculator(c: OwnCalculator) {
        val n = if (c.id.isEmpty()) c.copy(id = java.util.UUID.randomUUID().toString()) else c
        run { repo.change(ListFile.CALCULATORS) { l -> l.copy(items = if (l.items.any { it.id == n.id }) l.items.map { if (it.id == n.id) n else it } else l.items + n) }; if (c.id.isEmpty()) openItem(n.item) }
    }
    fun pasteCalculator(text: String) { try { val c = OwnCalculator.read(text, ""); val taken = open()?.lists?.get(ListFile.CALCULATORS)?.items.orEmpty().map { it.name }.toSet()
        saveCalculator(if (c.name in taken) c.copy(name = generateSequence(2) { it + 1 }.map { "${c.name} ($it)" }.first { it !in taken }) else c) } catch (e: VaultException) { message = e.message } }
    fun deleteCalculator(c: OwnCalculator) = run { repo.change(ListFile.CALCULATORS) { l -> l.copy(items = l.items.filter { it.id != c.id }) }; if (item == c.item) back(); message = "Deleted." }
    fun exportHours() = run { message = "Saved in your vault as " + repo.export("Work hours ${java.time.LocalDate.now()}", "csv", open()!!.lists[ListFile.WORK].csv(java.time.ZoneId.systemDefault()).toByteArray()) }
    /** Today's page, made the first time it is opened. */
    fun journal() {
        val title = java.time.LocalDate.now().toString()
        val there = open()?.notes?.firstOrNull { it.path.startsWith("$JOURNAL/") && it.note.title == title }
        if (there != null) openItem(there.note.id) else { saveDraft(); stack += Route(Screen.Editor, NoteDraft(null, title, dir = JOURNAL)) }
    }
    fun setDays(days: List<BigDay>) = run { repo.setDays(days) }

    // Codes and tags
    /** The code or tag last read, until its page is left. */
    var reading by mutableStateOf<Reading?>(null)
    /** The item a label is being made for: its ID and name. */
    var label by mutableStateOf<Pair<String, String>?>(null); private set
    /** What the next tag held to the phone will get. */
    var toWrite by mutableStateOf<String?>(null)
    fun makeLabel(id: String, name: String) { openItem(Tool.MAKER.id); label = id to name }
    fun writeTag(text: String) { openItem(Tool.NFC.id); toWrite = text }
    fun found(r: Reading) { val id = Codes.itemIn(r.text); if (id != null) openItem(id) else reading = r }
    fun readPicture(uri: Uri) = run("Looking for a code") { val r = repo.readCode(uri); if (r == null) message = "No code was found in that picture. Try one that is closer and sharper." else found(r) }
    fun savePicture(name: String, png: ByteArray) = run { message = "Saved in your vault as " + repo.export(name, "png", png) }
    fun newItemWith(code: String) { newRecord(Kind.ITEM); (draft as? RecordDraft)?.set("barcode", code) }
    fun newSnippet(body: String = "") { saveDraft(); stack += Route(Screen.Editor, NoteDraft(null, body = body, dir = SNIPPETS)) }
    fun setClocks(zones: List<String>) = run { repo.setClocks(zones) }
    fun setHome(parts: List<HomePart>) = run { repo.setHome(parts) }
    fun makePrivate(d: NoteDraft) {
        saveDraft(d)
        run {
            lastSave?.join()
            d.base?.let { repo.makePrivate(it) }
            stack.removeAll { it.draft === d || it.screen == Screen.History }
            message = "This note is now private."
        }
    }
    fun checkFiles() = run("Checking attached files") { files = null; files = repo.attachmentCheck() }
    fun deleteUnused(paths: List<String>) = run("Deleting") { message = "${count(repo.deleteUnused(paths), "file")} deleted."; files = repo.attachmentCheck() }
    fun newTask(day: java.time.LocalDate? = null) { saveDraft(); stack += Route(Screen.TaskEditor, TaskDraft(null).also { it.task = it.task.withSchedule(day, null, Repeat.NONE) }) }
    fun newRecord(kind: Kind, parent: String? = null) {
        saveDraft()
        val fields = if (kind == Kind.PROJECT) mapOf("status" to "active") else emptyMap()
        stack += Route(Screen.RecordEditor, RecordDraft(null, Record("", kind, "", fields = fields, parent = parent, created = Instant.EPOCH, updated = Instant.EPOCH)))
    }
    /** Starts a note or to-do already linked to the item on screen, which has to be saved first so that it has an ID. */
    fun addLinked(task: Boolean) {
        val d = draft ?: return
        saveDraft()
        run {
            lastSave?.join()
            val id = d.id
            if (id == null) message = "Give this a name first."
            else stack += if (task) Route(Screen.TaskEditor, TaskDraft(null, listOf(id))) else Route(Screen.Editor, NoteDraft(null, startLinks = listOf(id)))
        }
    }
    fun openItem(id: String) {
        saveDraft()
        if (toolTitle(id, open()) != null || Knowledge.title(id) != null) look.used(id)
        Tool.entries.firstOrNull { it.id == id }?.page?.let { return com.gillcentre.Features.open(getApplication(), it) }
        if (id.startsWith(Calculators.PREFIX)) {
            if (item != id) { reading = null; label = null; toWrite = null }
            if (id.startsWith(FILE_TOOL)) inHand = emptyList()
            if (toolTitle(id, open()) == null) message = "That tool is not in this version of EverKit." else if (item != id) stack += Route(Screen.Tool, item = id)
            return
        }
        if (id.startsWith(Knowledge.PREFIX)) {
            val screen = if (Knowledge.articleOf(id) != null) Screen.Article else if (Knowledge.guideOf(id) != null) Screen.Guide else null
            if (screen == null) message = "That article is not in this version of EverKit." else if (item != id) stack += Route(screen, item = id)
            return
        }
        run {
            lastSave?.join()
            val s = vault.first { it !is VaultState.Loading } as? VaultState.Open ?: return@run
            val route = s.notes.firstOrNull { it.note.id == id }?.let { Route(Screen.Editor, NoteDraft(it)) }
                ?: s.records.firstOrNull { it.record.id == id }?.let { Route(Screen.RecordEditor, RecordDraft(it)) }
                ?: s.tasks.firstOrNull { it.task.id == id }?.let { Route(Screen.TaskEditor, TaskDraft(it)) }
            when {
                route == null -> message = "That item is not in this vault."
                draft?.id == id -> {}
                else -> stack += route
            }
        }
    }

    /** [auto] is a save while the user is still typing: a missing title is not filled in under their fingers. */
    fun saveDraft(d: Draft? = draft, auto: Boolean = false) {
        if (!auto) (d as? NoteDraft)?.finish?.invoke()
        if (d == null) return
        // No vault yet, as when something is shared to a new install. The draft stays on screen until there is one.
        if (open() == null) return
        lastSave = run(scope = repo.scope) {
            saving.withLock {
                val conflict = when (d) {
                    is NoteDraft -> d.changed() && saveNote(d, auto)
                    is TaskDraft -> d.changed() && saveTask(d, auto)
                    is PrivateDraft -> d.changed() && savePrivate(d, auto)
                    is RecordDraft -> d.changed() && saveRecord(d, auto)
                }
                // Whatever comes next is a new spell of typing, and this version goes in the history first.
                if (!auto && d is NoteDraft) d.kept = false
                if (conflict) message = "This was also changed outside EverKit. Both versions are kept."
            }
        }
    }
    private suspend fun saveNote(d: NoteDraft, auto: Boolean): Boolean {
        val title = d.title.ifBlank {
            d.body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(60) ?: d.attachments.firstOrNull()?.let(::fileName) ?: "Untitled"
        }
        val saved = repo.save(d.base, title, d.body, d.tagList(), d.attachments, d.links, d.inbox, d.dir, keep = !d.kept)
        d.kept = true
        if (!auto && d.title.isBlank()) d.title = title
        d.base = saved.file
        return saved.conflictPath != null
    }
    private suspend fun saveRecord(d: RecordDraft, auto: Boolean): Boolean {
        val sent = d.record
        val title = sent.title.ifBlank { sent.fields["model"]?.takeIf { it.isNotBlank() } ?: sent.attachments.firstOrNull()?.let(::fileName) ?: "Untitled" }
        val (file, conflict) = repo.saveRecord(d.base, sent.copy(title = title))
        d.base = file
        d.record = if (d.record == sent) file.record.copy(title = if (auto) sent.title else title) else d.record.copy(id = file.record.id, created = file.record.created, updated = file.record.updated, revision = file.record.revision)
        return conflict
    }
    private suspend fun savePrivate(d: PrivateDraft, auto: Boolean): Boolean {
        val (title, body) = d.title to d.body
        val (file, conflict) = repo.savePrivate(d.base, title.ifBlank { "Untitled" }, body)
        d.base = file
        if (!auto && d.title.isBlank()) d.title = file.note.title
        return conflict
    }
    private suspend fun saveTask(d: TaskDraft, auto: Boolean): Boolean {
        val sent = d.task
        val title = sent.title.ifBlank { sent.details.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(60) ?: "Untitled" }
        val (file, conflict) = repo.saveTask(d.base, d.tidy(sent).copy(title = title))
        d.base = file
        // Keep anything typed while the save was running.
        d.task = if (d.task == sent) file.task.copy(title = if (auto) sent.title else title, steps = if (auto) sent.steps else file.task.steps) else d.task.copy(id = file.task.id, created = file.task.created, updated = file.task.updated, revision = file.task.revision)
        return conflict
    }

    // Trash
    fun trashDraft() {
        val d = draft ?: return
        saveDraft() // anything just typed goes to Trash with the item instead of being lost
        stack.removeAt(stack.lastIndex)
        run {
            lastSave?.join()
            when (d) {
                is NoteDraft -> d.base?.let { repo.trash(it) }
                is PrivateDraft -> d.base?.let { repo.savePrivate(it, it.note.title, it.note.body, trashed = true) }
                is TaskDraft -> d.base?.let { repo.saveTask(it, it.task.copy(trashedAt = Instant.now())) }
                is RecordDraft -> d.base?.let { repo.saveRecord(it, it.record.copy(trashedAt = Instant.now())) }
            }
            message = "Moved to Trash."
        }
    }
    fun restore(n: NoteFile) = run { repo.restore(n); message = "Note restored." }
    fun restore(t: TaskFile) = run { repo.saveTask(t, t.task.copy(trashedAt = null)); message = "To-do restored." }
    fun deleteForever(n: NoteFile) = run { repo.deleteForever(n); message = "Deleted." }
    fun deleteForever(t: TaskFile) = run { repo.deleteTaskForever(t); message = "Deleted." }

    fun restore(r: RecordFile) = run { repo.saveRecord(r, r.record.copy(trashedAt = null)); message = "${r.record.kind.label} restored." }
    fun deleteForever(r: RecordFile) = run { repo.deleteRecordForever(r); message = "Deleted." }

    /** Uses the location of this name if there is one, otherwise makes it. */
    fun choosePlace(d: RecordDraft, name: String) = run {
        val s = open() ?: return@run
        val there = s.records.firstOrNull { it.record.kind == Kind.PLACE && it.record.trashedAt == null && it.record.title.equals(name.trim(), true) }
        val place = there ?: repo.saveRecord(null, Record("", Kind.PLACE, name.trim(), created = Instant.EPOCH, updated = Instant.EPOCH)).first
        d.record = d.record.copy(parent = place.record.id)
        if (screen == Screen.PlacePicker) stack.removeAt(stack.lastIndex)
    }
    fun addCounted(place: String, counts: Map<String, Int>) = run("Adding items") {
        val id = place.trim().takeIf { it.isNotEmpty() }?.let { name ->
            open()?.records?.firstOrNull { it.record.kind == Kind.PLACE && it.record.trashedAt == null && it.record.title.equals(name, true) }
                ?: repo.saveRecord(null, Record("", Kind.PLACE, name, created = Instant.EPOCH, updated = Instant.EPOCH)).first
        }?.record?.id
        repo.addRecords(counts.map { (n, q) -> Record("", Kind.ITEM, n, fields = mapOf("qty" to "$q"), parent = id, created = Instant.EPOCH, updated = Instant.EPOCH) })
        message = "${counts.size} added."
        if (screen == Screen.CountSheets) stack.removeAt(stack.lastIndex)
    }
    // Files on the phone
    val phone by lazy { PhoneFiles(getApplication()) { repo.folder } }
    /** Short work on files, off the screen's thread. The folder is read again afterwards. */
    fun fileJob(block: () -> Unit) = run { try { withContext(Dispatchers.IO) { block() } } finally { if (phone.page == PhoneFiles.Page.FOLDER) withContext(Dispatchers.IO) { phone.look() } } }
    fun put(files: List<File>, to: File, leave: Boolean) {
        if (leave) { fileJob { phone.work.move(files, to); phone.carried = null }; return }
        runLong("Stopped. The files that were finished are kept.") { show ->
            try { withContext(Dispatchers.IO) {
                val total = files.sumOf { f -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() } }; var done = 0L; val job = currentCoroutineContext()[Job]!!
                phone.work.copy(files, to) { n -> job.ensureActive(); done += n; show("Copying", total, done) }; phone.carried = null
            } } finally { withContext(NonCancellable + Dispatchers.IO) { phone.look() } }
        }
    }
    fun findLargest() = runLong("Stopped.") { show -> show("Looking through every folder", 0, 0)
        val found = withContext(Dispatchers.IO) { val job = currentCoroutineContext()[Job]!!; phone.work.largest(phone.dir) { job.ensureActive() } }; phone.marked = emptySet(); phone.list = found; phone.page = PhoneFiles.Page.LARGEST }

    // Reading a PDF
    var pdf by mutableStateOf<OpenPdf?>(null); private set
    fun readPdf(f: File, name: String = f.name) { if (pdf?.file != f || f.path.startsWith(getApplication<Application>().cacheDir.path)) pdf = OpenPdf(f, name); openItem(Tool.PDF.id) }
    /** Copied first, because Android can only show pages from a file it can jump around in. */
    fun readPdf(uri: Uri) = run("Opening the PDF") {
        val name = repo.nameOf(uri); val f = withContext(Dispatchers.IO) { cachePdf(name) }; repo.copyOut(uri, f); readPdf(f, name)
    }
    private fun cachePdf(name: String): File {
        val home = File(getApplication<Application>().cacheDir, "pdf"); home.deleteRecursively()
        return File(home, "${System.currentTimeMillis()}").apply { mkdirs() }.let { File(it, app.everkit.core.safeFileName(name.removeSuffix(".pdf")) + ".pdf") }
    }

    // The home contents report
    var owner by mutableStateOf<Owner?>(null)
    fun loadOwner() = run { val j = runCatching { JSONObject(repo.setting(OWNER) ?: "{}") }.getOrDefault(JSONObject()); owner = Owner(j.optString("name"), j.optString("address"), j.optString("contact")) }
    private suspend fun keepOwner(o: Owner) = repo.keepSetting(OWNER, JSONObject().put("name", o.name).put("address", o.address).put("contact", o.contact).toString())
    fun makeReport(event: Event, items: List<Record>, who: Owner, options: ReportOptions) = run("Making the PDF") {
        val s = open() ?: return@run; keepOwner(who)
        val f = withContext(Dispatchers.IO) {
            val f = cachePdf(event.name)
            val r = reportOf(event, items, { app.everkit.core.pathOf(it.parent, s.byId) }, who, options, java.time.LocalDate.now())
            ReportPdf(r) { path, px -> runBlocking { thumbnail(path, px) } }.render(f); f
        }
        message = "Saved in your vault as " + repo.export("${event.name} ${java.time.LocalDate.now()}", "pdf", withContext(Dispatchers.IO) { f.readBytes() }); readPdf(f, event.name)
    }
    fun projectPdf(id: String, options: ProjectPdf.Options) = run("Making the PDF") {
        settled(); val s = open() ?: return@run; val p = s.byId[id] ?: return@run
        val f = withContext(Dispatchers.IO) { cachePdf(p.title).also { f -> ProjectPdf(ProjectPdf.of(s, p), options) { path, px -> runBlocking { thumbnail(path, px) } }.render(f) } }
        message = "Saved in your vault as " + repo.export("${p.title} ${java.time.LocalDate.now()}", "pdf", withContext(Dispatchers.IO) { f.readBytes() }); readPdf(f, p.title)
    }
    fun bringIn(from: Uri, password: String) = run("Reading the backup") {
        val stage = File(getApplication<Application>().cacheDir, "contents")
        try {
            val b = withContext(Dispatchers.IO) { stage.deleteRecursively(); repo.reading(from) { ChqBackup.read(it, password.toCharArray(), stage) } }
            busy = "Copying it into your vault"; val here = open()!!.records.map { it.record.id }.toSet(); val put = HashMap<File, String>()
            val new = b.records.filter { it.id !in here }.map { r -> r.copy(attachments = b.pictures[r.id].orEmpty().map { f -> put.getOrPut(f) { repo.attachFile(Uri.fromFile(f)) } }) }
            val n = repo.bringIn(new); if (owner?.name.isNullOrBlank() && b.owner != Owner()) { keepOwner(b.owner); owner = b.owner }
            message = if (n == 0) "Everything in this backup was already here." else "Brought in ${count(n, "thing")} and ${count(put.size, "photo")}." + if (n < b.records.size) " ${b.records.size - n} were already here and were left as they are." else ""
            if (screen == Screen.BringIn) stack.removeAt(stack.lastIndex)
        } finally { withContext(NonCancellable + Dispatchers.IO) { stage.deleteRecursively() } }
    }

    // 3D files
    var mesh by mutableStateOf<Pair<String, Mesh>?>(null)
    fun openMesh(uri: Uri) = run("Reading the shape") {
        if (repo.sizeOf(uri) > Mesh.LARGEST) throw java.io.IOException("That file is over 100 MB, which is too much for this page.")
        val b = try { repo.reading(uri) { it.readBytes() } } catch (e: OutOfMemoryError) { throw java.io.IOException("That file is too large for this phone's memory.") }
        mesh = repo.nameOf(uri).substringBeforeLast('.') to withContext(Dispatchers.Default) { try { Mesh.read(b) } catch (e: OutOfMemoryError) { throw java.io.IOException("That shape is too large for this phone's memory.") } }
    }
    fun saveMesh(type: Mesh.Type, scale: Double) = run("Saving the shape") { val (n, s) = mesh ?: return@run; message = "Saved in your vault as " + repo.export(n, type.ending, withContext(Dispatchers.Default) { s.scaled(scale).write(type) }) }

    fun exportInventory() = run("Making the spreadsheet") {
        val s = open() ?: return@run
        val items = s.records.map { it.record }.filter { it.kind == Kind.ITEM && it.trashedAt == null }
        message = "Saved in your vault as " + repo.export("Inventory ${java.time.LocalDate.now()}", "csv", InventoryRules.csv(items, s.byId).toByteArray())
    }

    fun tick(t: TaskFile) = run {
        repo.tick(t.task.id)
        val now = open()?.tasks?.firstOrNull { it.task.id == t.task.id }?.task
        if (now != null && !now.done && now.repeat != Repeat.NONE) message = "Done. Next on ${date(now.due!!)}."
    }

    // Notes
    fun openHistory(n: NoteFile) = run { saveDraft(); lastSave?.join(); revisions = repo.revisions(n); push(Screen.History) }
    fun useRevision(r: Vault.Revision) {
        (draft as? NoteDraft)?.apply {
            title = r.note.title ?: title; body = r.note.body; tags = r.note.tags.joinToString(", "); attachments = r.note.attachments; links = r.note.links
        }
        if (screen == Screen.History) stack.removeAt(stack.lastIndex)
        message = "Older version restored. The newer one stays in the list."
    }

    /** Copies files into the vault and adds them to the note being edited. [after] runs whether or not it worked. */
    fun attach(files: List<Uri>, d: HasFiles? = draft as? HasFiles, after: () -> Unit = {}) {
        if (d == null || files.isEmpty()) return
        run {
            try {
                vault.first { it is VaultState.Open } // shared files wait here until a vault is chosen
                busy = "Copying ${if (files.size == 1) "a file" else "${files.size} files"} into your vault"
                for (f in files) d.attachments += repo.attachFile(f)
                saveDraft(d) // the user may have left the note while a big file was copying
            } finally { busy = null; after() }
        }
    }
    /** Files picked on the Tools page, to see which tools can use them. */
    var inHand by mutableStateOf<List<Uri>>(emptyList()); private set
    var scanFirst by mutableStateOf(false)
    fun useFiles(files: List<Uri>) { inHand = files; push(Screen.FileMatch) }
    fun openFileTool(id: String, files: List<Uri>) { openItem(FILE_TOOL + id); inHand = files }
    fun shared(title: String, text: String, files: List<Uri>) {
        capture(title, text)
        attach(files)
    }
    suspend fun thumbnail(path: String, side: Int): Bitmap? = try { repo.thumbnail(path, side) } catch (e: java.io.IOException) { null }
    fun view(path: String, show: (Uri) -> Unit) = run {
        repo.attachmentUri(path)?.let(show) ?: run { message = "${fileName(path)} is not in the vault." }
    }

    fun search(q: String) {
        query = q
        searching?.cancel()
        searching = run { results = if (q.isBlank()) emptyList() else repo.search(q) }
    }

    companion object {
        private const val OWNER = "report.owner"
        const val SNIPPETS = "Notes/Snippets"
        const val JOURNAL = "Notes/Journal"
        private const val LOCK_AFTER = 60_000L
        fun fileName(path: String) = path.substringAfterLast('/')
        val PRIORITY_ORDER = compareBy<TaskFile>({ it.task.due == null }, { it.task.due }, { it.task.remind }, { -it.task.priority.ordinal }, { it.task.title.lowercase() })
        val Priority.label get() = when (this) { Priority.LOW -> "Low"; Priority.NORMAL -> "Normal"; Priority.HIGH -> "High" }
    }
}

internal fun newFeedback(place: String, text: String, kind: app.everkit.core.FeedbackKind) = app.everkit.core.Feedback(java.util.UUID.randomUUID().toString(), place.trim().ifEmpty { "EverKit" }, text.trim(), java.time.LocalDateTime.now().withNano(0), app.everkit.BuildConfig.VERSION_NAME, kind)
