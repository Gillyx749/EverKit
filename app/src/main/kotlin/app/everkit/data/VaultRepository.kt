package app.everkit.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import com.gillcentre.Features
import app.everkit.core.Extras
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.everkit.BuildConfig
import app.everkit.core.Knowledge
import app.everkit.core.Backup
import app.everkit.core.Codes
import app.everkit.core.Reading
import app.everkit.core.BackupInfo
import app.everkit.core.BigDay
import app.everkit.core.BudgetFiles
import app.everkit.core.ListFile
import app.everkit.core.NoteFile
import app.everkit.core.Part
import app.everkit.core.PartSize
import app.everkit.core.PrivateFile
import app.everkit.core.PrivateKey
import app.everkit.core.Problem
import app.everkit.core.Record
import app.everkit.core.RecordFile
import app.everkit.core.Recovery
import app.everkit.core.Saved
import app.everkit.core.SubStorage
import app.everkit.core.Task
import app.everkit.core.TaskFile
import app.everkit.core.Vault
import app.everkit.core.VaultStorage
import app.everkit.core.Verification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The small files that each hold one list. One that could not be read counts as empty here, and is never written over. */
class Lists(private val values: Map<ListFile<*>, Any?> = emptyMap()) {
    @Suppress("UNCHECKED_CAST") operator fun <T> get(f: ListFile<T>): T = if (f in values) values[f] as T else f.empty
    fun <T> with(f: ListFile<T>, value: T) = Lists(values + (f to value))
    fun has(f: ListFile<*>) = f in values
}

sealed interface VaultState {
    data object Loading : VaultState
    /** [error] is set when a vault was in use before and could not be opened. */
    data class None(val error: String? = null) : VaultState
    data class Open(
        val id: String, val location: String, val notes: List<NoteFile>, val problems: List<Problem>, val tasks: List<TaskFile>, val records: List<RecordFile>,
        val recovery: Recovery, val copyCheck: Verification?, val theme: String, val off: Set<String>,
        /** IDs of starred items, and the parts of the home page in order. */
        val stars: List<String>, val home: List<HomePart>, val lastBackup: Instant?,
        /** Private notes: whether there is a passphrase, and the notes themselves while unlocked. */
        val hasPrivate: Boolean, val privateNotes: List<PrivateFile>? = null, val privateProblems: List<Problem> = emptyList(),
        /** Pages between Home and More in the bottom menu, and the time zones on the world clock. */
        val menu: List<String> = MENU, val clocks: List<String> = CLOCKS, val days: List<BigDay> = emptyList(), val lists: Lists = Lists(),
    ) : VaultState {
        val binned get() = notes.count { it.inTrash } + tasks.count { it.task.trashedAt != null } + records.count { it.record.trashedAt != null }
        val byId: Map<String, Record> by lazy { records.associate { it.record.id to it.record } }
    }
    companion object {
        val MENU = listOf("tools", "knowledge", "vault")
        val CLOCKS = listOf("Australia/Sydney", "Australia/Brisbane", "Australia/Adelaide", "Australia/Perth", "UTC")
    }
}

class VaultRepository(private val context: Context, private val storageFor: (Uri) -> VaultStorage) {
    /** Saves must finish even when the screen that started them is gone. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
    private val index = NoteIndex(context)
    private var vault: Vault? = null
    private var storage: VaultStorage? = null
    private var privateKey: PrivateKey? = null
    private var budget: BudgetFiles? = null
    private val reminders = Reminders(context)
    private val _state = MutableStateFlow<VaultState>(VaultState.Loading)
    val state: StateFlow<VaultState> = _state

    private suspend fun <T> work(block: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }
    private fun open() = vault ?: error("No vault is open")
    private fun current() = _state.value as VaultState.Open

    suspend fun start() = work {
        if (vault != null) return@work
        val uri = prefs.getString("uri", null)?.let(Uri::parse)
        if (uri == null) { _state.value = VaultState.None(); return@work }
        try {
            attach(uri, prefs.getString("sub", "").orEmpty())
        } catch (e: Exception) {
            _state.value = VaultState.None("Your vault could not be opened. ${e.message.orEmpty()} Your files have not been removed. Check that the folder is still there, then choose it again.")
        }
    }

    /** Looks at the folder and opens a vault if there is one. Otherwise says where a new one would go. */
    suspend fun choose(uri: Uri): Vault.Companion.Found = work {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) context.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        Vault.inspect(storageFor(uri)).also { if (it is Vault.Companion.Found.Existing) attach(uri, it.subfolder, chosen = true) }
    }

    suspend fun create(uri: Uri, subfolder: String) = work {
        val s = sub(uri, subfolder)
        if (subfolder.isNotEmpty()) s.mkdirs("")
        Vault.create(s, BuildConfig.VERSION_NAME)
        attach(uri, subfolder, chosen = true)
    }

    private fun sub(uri: Uri, name: String) = storageFor(uri).let { if (name.isEmpty()) it else SubStorage(it, name) }

    /** [chosen] is true when the user has just picked this vault, false when the app reopens its own. */
    private fun attach(uri: Uri, subfolder: String, chosen: Boolean = false) {
        keepExtras()
        val st = sub(uri, subfolder)
        val (v, recovery) = Vault.open(st)
        // An archived project whose removal was cut short. Every file was already found whole on the server.
        runCatching { app.everkit.core.SyncRun.finishAll(v) }
        val check = v.verifyCopy()
        val known = runCatching { index.load(v.manifest.id) }.getOrDefault(emptyList()).associateBy { it.path }
        val knownTasks = runCatching { index.loadTasks(v.manifest.id) }.getOrDefault(emptyList()).associateBy { it.path }
        val knownRecords = runCatching { index.loadRecords(v.manifest.id) }.getOrDefault(emptyList()).associateBy { it.path }
        val scan = v.scan({ path, size, modified -> knownTasks[path]?.takeIf { modified != 0L && it.size == size && it.modified == modified } },
            { path, size, modified -> knownRecords[path]?.takeIf { modified != 0L && it.size == size && it.modified == modified } }) {
            path, size, modified -> known[path]?.takeIf { modified != 0L && it.size == size && it.modified == modified } }
        index.replaceAll(v.manifest.id, scan.notes)
        index.replaceTasks(scan.tasks)
        index.replaceRecords(scan.records)
        prefs.edit().putString("uri", uri.toString()).putString("sub", subfolder).commit()
        vault = v; storage = st; budget = BudgetFiles(v)
        // Old reminders in a copied vault were for the old phone, so they must not all go off here.
        val off = v.setting(OFF).orEmpty().split(',').filter { it.isNotEmpty() }.toSet()
        privateKey = null
        publish(if ("tasks" in off) emptyList() else scan.tasks, silencePast = chosen)
        val lists = readLists(v)
        val shownAs = (uri.lastPathSegment ?: "").substringAfterLast(':').ifEmpty { "Phone storage" }
        _state.value = VaultState.Open(v.manifest.id, listOf(shownAs, subfolder).filter { it.isNotEmpty() }.joinToString("/"),
            scan.notes.sortedByDescending { it.note.updated }, scan.problems + lists.second, scan.tasks, scan.records, recovery, check, v.setting("theme") ?: "system", off,
            v.setting(STARS).orEmpty().split(',').filter { it.isNotEmpty() }, HomePart.read(v.setting(HOME)), v.setting(BACKED_UP)?.let { runCatching { Instant.parse(it) }.getOrNull() }, v.hasPrivate,
            menu = v.setting(MENU)?.let { list(it).distinct().take(3) } ?: VaultState.MENU,
            // Skips any zone this version of Android does not know.
            clocks = v.setting(CLOCKS)?.let { l -> list(l).filter { runCatching { ZoneId.of(it) }.isSuccess } } ?: VaultState.CLOCKS,
            days = BigDay.read(v.setting(DAYS)), lists = lists.first)
        folder = place(uri, subfolder); shareExtras(v, lists.first, folder)
    }

    // ---- what the screens from GillCentre keep ----

    /** The newest of each part that the vault does not have yet. */
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun shareExtras(v: Vault, lists: Lists, folder: File?) {
        waiting.clear()
        val held = if (lists.has(ListFile.EXTRAS)) lists[ListFile.EXTRAS].parts.mapValues { it.value.toString() } else null
        Features.vault(context, v.manifest.id, folder, held) { key, json -> waiting[key] = json; scope.launch { runCatching { work { keepExtras() } } } }
    }
    /** If this fails, the part stays on the phone, marked as not saved, and is tried again when the vault is next opened. */
    private fun keepExtras() {
        val v = vault ?: return
        val now = waiting.toMap().ifEmpty { return }
        try {
            val saved = v.change(ListFile.EXTRAS) { x -> Extras(x.parts + now.mapValues { Json.parseToJsonElement(it.value) }) }
            now.forEach { (k, j) -> waiting.remove(k, j); Features.reached(context, k, j) }
            (_state.value as? VaultState.Open)?.let { _state.value = it.copy(lists = it.lists.with(ListFile.EXTRAS, saved), copyCheck = null) }
        } catch (e: IOException) { android.util.Log.w("EverKit", "Extras were not saved", e) }
    }
    /** Where the vault is, if Android says. */
    private fun place(uri: Uri, subfolder: String): File? = runCatching {
        if (uri.scheme == "file") return File(uri.path!!, subfolder)
        val (disk, path) = DocumentsContract.getTreeDocumentId(uri).split(':', limit = 2)
        val root = when { disk == "raw" -> File("/"); disk == "primary" -> android.os.Environment.getExternalStorageDirectory(); uri.authority == "com.android.externalstorage.documents" -> File("/storage/$disk"); else -> return null }
        File(File(root, path), subfolder)
    }.getOrNull()

    private fun readLists(v: Vault): Pair<Lists, List<Problem>> {
        val problems = mutableListOf<Problem>()
        return Lists(ListFile.all.mapNotNull { f -> try { f to v.list(f) } catch (e: IOException) { problems += Problem(f.path, e.message.orEmpty()); null } }.toMap()) to problems
    }
    suspend fun <T> change(f: ListFile<T>, edit: (T) -> T) = work { val now = open().change(f, edit); _state.value = current().run { copy(lists = lists.with(f, now), copyCheck = null) } }

    /** Moves a finished recording into the vault, attached to a new note in the inbox. The original goes only once that is done. */
    suspend fun saveRecording(file: File, body: String) {
        start()
        work {
            if (vault == null) throw IOException("There is no vault open. The recording is kept until there is.")
            val path = file.inputStream().use { open().attach(file.name, it) }
            changed(null, open().createNote(file.nameWithoutExtension, body, attachments = listOf(path), dir = Vault.INBOX))
            file.delete()
        }
    }

    private fun publish(tasks: List<TaskFile>, silencePast: Boolean = false) { reminders.sync(tasks, silencePast); Widgets.show(context, tasks) }

    /** Applies a change to the list on screen and to search without reading the whole vault again. */
    private fun changed(remove: String?, add: NoteFile?) {
        val s = current()
        val notes = (s.notes.filter { it.path != remove && it.path != add?.path } + listOfNotNull(add)).sortedByDescending { it.note.updated }
        index.replaceAll(s.id, notes)
        _state.value = s.copy(notes = notes, copyCheck = null)
    }

    suspend fun save(base: NoteFile?, title: String, body: String, tags: List<String>, attachments: List<String>, links: List<String>, inbox: Boolean = false, dir: String = Vault.NOTES, keep: Boolean = true): Saved = work {
        adopt(links)
        if (base == null) open().createNote(title, body, tags, attachments, links, if (inbox) Vault.INBOX else dir).let { changed(null, it); Saved(it, null) }
        else {
            val r = if (base.inInbox && !inbox) open().saveNote(base, title, body, tags, attachments, links, dir, keep = keep) else open().saveNote(base, title, body, tags, attachments, links, keep = keep)
            if (r.conflictPath == null) changed(base.path, r.file) else { changed(null, r.file); rescan(true) }
            r
        }
    }
    /** Adds a note to the owner's own part of the library. */
    suspend fun addArticle(title: String, body: String, links: List<String> = emptyList(), extra: List<String> = emptyList()): NoteFile = work {
        open().createNote(title, body, links = links, dir = Knowledge.FOLDER, extra = extra).also { changed(null, it) }
    }
    /** A note added by hand has no ID of its own until it is saved once. A link needs a lasting one. */
    private fun adopt(ids: List<String>) {
        for (n in current().notes.filter { it.note.id in ids && !it.note.stored })
            changed(n.path, open().saveNote(n, n.note.title, n.note.body, n.note.tags).file)
    }

    /** Returns the saved to-do, and true if it became a separate copy because the file had changed elsewhere. */
    suspend fun saveTask(base: TaskFile?, task: Task): Pair<TaskFile, Boolean> = work {
        adopt(task.links)
        val r = if (base == null) open().createTask(task) to false else open().saveTask(base, task)
        if (r.second) rescan(true)
        taskChanged(if (r.second) null else base?.path, r.first)
        r
    }
    /** Saves several at once and refreshes the screen only at the end. */
    suspend fun addTasks(tasks: List<Task>) = work {
        try { tasks.forEach { open().createTask(it) } } finally { rescan(false) }
    }
    suspend fun readCalendar(uri: Uri): Pair<List<app.everkit.core.CalendarEvent>, Int> = withContext(Dispatchers.IO) {
        val bytes = input(uri).use { i -> val o = java.io.ByteArrayOutputStream(); i.copyLimited(o, app.everkit.core.CalendarFile.MAX_BYTES); o.toByteArray() }
        app.everkit.core.CalendarFile.read(bytes.decodeToString(), java.time.ZoneId.systemDefault())
    }
    private fun InputStream.copyLimited(to: java.io.OutputStream, most: Int, tooLong: String = "That file is too large to be a calendar.") {
        val b = ByteArray(65536); var n = 0L
        while (true) { val r = read(b); if (r < 0) return; n += r; if (n > most) throw IOException(tooLong); to.write(b, 0, r) }
    }
    suspend fun tick(id: String) = work {
        val t = current().tasks.firstOrNull { it.task.id == id } ?: return@work
        taskChanged(t.path, open().saveTask(t, t.task.ticked(Instant.now(), LocalDate.now())).first)
    }
    suspend fun deleteTaskForever(t: TaskFile) = work { open().deleteTaskForever(t); taskChanged(t.path, null) }

    suspend fun saveRecord(base: RecordFile?, record: Record): Pair<RecordFile, Boolean> = work {
        adopt(record.links)
        val r = if (base == null) open().createRecord(record) to false else open().saveRecord(base, record)
        if (r.second) rescan(true)
        recordChanged(if (r.second) null else base?.path, listOf(r.first))
        r
    }
    /** For count sheets: saves several at once and refreshes the screen only at the end. */
    suspend fun addRecords(records: List<Record>) = work {
        val made = mutableListOf<RecordFile>()
        try { records.forEach { made += open().createRecord(it) } } finally { recordChanged(null, made) }
    }
    /** Things from another app, which keep their ids. Leaves out any that are already here, and says how many it added. */
    suspend fun bringIn(records: List<Record>): Int = work {
        val here = current().records.map { it.record.id }.toSet(); val made = mutableListOf<RecordFile>()
        try { records.filter { it.id !in here }.forEach { made += open().createRecord(it, keepId = true) } } finally { recordChanged(null, made) }
        made.size
    }
    suspend fun setting(key: String): String? = work { open().setting(key) }
    suspend fun keepSetting(key: String, value: String) = work { open().putSetting(key, value); _state.value = current().copy(copyCheck = null) }
    /** Where the open vault is on the phone, if Android says. */
    @Volatile var folder: File? = null; private set
    suspend fun copyOut(uri: Uri, to: File) = withContext(Dispatchers.IO) { input(uri).use { i -> to.outputStream().use { i.copyTo(it) } } }
    suspend fun <T> reading(uri: Uri, block: (InputStream) -> T): T = withContext(Dispatchers.IO) { input(uri).use(block) }
    suspend fun deleteRecordForever(r: RecordFile) = work { open().deleteRecordForever(r); recordChanged(r.path, emptyList()) }
    suspend fun export(name: String, extension: String, content: ByteArray): String = work {
        open().export(name, extension, content).also { _state.value = current().copy(copyCheck = null) }
    }

    private fun recordChanged(remove: String?, add: List<RecordFile>) {
        val s = current()
        val paths = add.map { it.path }.toSet() + listOfNotNull(remove)
        val records = s.records.filter { it.path !in paths } + add
        index.replaceRecords(records)
        _state.value = s.copy(records = records, copyCheck = null)
    }

    private fun taskChanged(remove: String?, add: TaskFile?) {
        val s = current()
        val tasks = s.tasks.filter { it.path != remove && it.path != add?.path } + listOfNotNull(add)
        index.replaceTasks(tasks)
        _state.value = s.copy(tasks = tasks, copyCheck = null)
        if ("tasks" !in s.off) publish(tasks)
    }

    fun nameOf(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"
    suspend fun sums(uri: Uri, progress: (Long) -> Unit): app.everkit.core.Sums = long(progress) { p -> input(uri).use { app.everkit.core.Sums.of(it) { n -> p.at(n) } } }
    /** The text in a file, and true if the way it is written had to be guessed. */
    suspend fun readText(uri: Uri): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        val b = input(uri).use { i -> java.io.ByteArrayOutputStream().also { i.copyLimited(it, 1_000_000, "That file is over 1 MB, which is too much for these tools.") }.toByteArray() }
        fun at(i: Int) = b.getOrElse(i) { 0 }.toInt() and 255
        if (at(0) == 0xFF && at(1) == 0xFE) return@withContext String(b, 2, b.size - 2, Charsets.UTF_16LE) to false
        if (at(0) == 0xFE && at(1) == 0xFF) return@withContext String(b, 2, b.size - 2, Charsets.UTF_16BE) to false
        if (b.any { it == 0.toByte() }) throw IOException("That is not a text file.")
        try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF") to false } catch (e: java.nio.charset.CharacterCodingException) { String(b, charset("windows-1252")) to true }
    }
    suspend fun attachFile(uri: Uri): String = work {
        val r = context.contentResolver
        val name = nameOf(uri)
        val input = try { r.openInputStream(uri) } catch (e: SecurityException) { throw IOException("The other app did not allow EverKit to read $name.", e) }
        (input ?: throw IOException("$name could not be opened.")).use { open().attach(name, it) }.also { _state.value = current().copy(copyCheck = null) }
    }

    /** An address for an attached file that can be handed to another app to view. */
    suspend fun attachmentUri(path: String): Uri? = work {
        fun resolve(s: VaultStorage?, p: String): Uri? = when (s) { is SubStorage -> resolve(s.base, "${s.prefix}/$p"); is SafStorage -> s.uriOf(p); else -> null }
        resolve(storage, path)
    }

    /** The code in a picture from anywhere on the phone, or null if none was found. */
    suspend fun readCode(uri: Uri): Reading? = withContext(Dispatchers.Default) {
        val b = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = 1600f / maxOf(info.size.width, info.size.height)
                if (scale < 1) d.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
            }
        } catch (e: IOException) { throw IOException("That picture could not be opened.", e) }
        Codes.read(Pictures.grey(b), b.width, b.height)
    }

    /** A small preview, or null if the file is missing or is not a picture. */
    suspend fun thumbnail(path: String, side: Int): Bitmap? {
        val bytes = work { val s = storage; if ((s?.stat(path)?.size ?: Long.MAX_VALUE) > 40_000_000) null else s?.read(path) } ?: return null
        return withContext(Dispatchers.Default) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val scale = side.toFloat() / maxOf(info.size.width, info.size.height)
                    if (scale < 1) d.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
                }
            }.getOrNull()
        }
    }

    suspend fun trash(n: NoteFile) = work { changed(n.path, open().trash(n)) }
    suspend fun restore(n: NoteFile) = work { changed(n.path, open().restore(n)) }
    suspend fun deleteForever(n: NoteFile) = work { open().deleteForever(n); changed(n.path, null) }
    suspend fun revisions(n: NoteFile) = work { open().revisions(n.note.id) }
    suspend fun search(query: String): List<NoteFile> = work {
        val byPath = current().notes.associateBy { it.path }
        index.search(query).mapNotNull(byPath::get).filter { !it.inTrash }
    }
    suspend fun setTheme(theme: String) = work { open().putSetting("theme", theme); _state.value = current().copy(theme = theme, copyCheck = null) }
    /** Switches a section on or off. Its files are never touched. */
    suspend fun setSection(module: String, on: Boolean) = work {
        val s = current()
        val off = if (on) s.off - module else s.off + module
        open().putSetting(OFF, off.sorted().joinToString(","))
        _state.value = s.copy(off = off, copyCheck = null)
        // Reminders that passed while the section was off are not worth a burst of notices now.
        if (module == "tasks") publish(if (on) s.tasks else emptyList(), silencePast = true)
    }

    suspend fun star(id: String, on: Boolean) = work {
        if (on) adopt(listOf(id))
        val stars = current().stars.filter { it != id } + if (on) listOf(id) else emptyList()
        open().putSetting(STARS, stars.joinToString(","))
        _state.value = current().copy(stars = stars, copyCheck = null)
    }
    suspend fun setHome(parts: List<HomePart>) = work { open().putSetting(HOME, HomePart.write(parts)); _state.value = current().copy(home = parts, copyCheck = null) }

    suspend fun setMenu(pages: List<String>) = work { open().putSetting(MENU, pages.joinToString(",")); _state.value = current().copy(menu = pages, copyCheck = null) }
    suspend fun setClocks(zones: List<String>) = work { open().putSetting(CLOCKS, zones.joinToString(",")); _state.value = current().copy(clocks = zones, copyCheck = null) }
    suspend fun setDays(days: List<BigDay>) = work { open().putSetting(DAYS, BigDay.write(days)); _state.value = current().copy(days = days, copyCheck = null) }
    private fun list(s: String) = s.split(',').filter { it.isNotEmpty() }

    /** Whether a file the user has just saved is inside the open vault, where it would be lost along with it. */
    fun insideVault(file: Uri): Boolean = runCatching {
        val tree = Uri.parse(prefs.getString("uri", null)); val sub = prefs.getString("sub", "").orEmpty()
        val root = DocumentsContract.getTreeDocumentId(tree) + if (sub.isEmpty()) "" else "/$sub"
        tree.authority == file.authority && DocumentsContract.getDocumentId(file).startsWith("$root/")
    }.getOrDefault(false)

    suspend fun attachmentCheck() = work { open().attachmentCheck() }
    suspend fun deleteUnused(paths: List<String>): Int = work { open().deleteUnused(paths).also { _state.value = current().copy(copyCheck = null) } }

    // ---- private notes ----

    suspend fun makePrivate(n: NoteFile) = work {
        open().makePrivate(key(), n)
        changed(n.path, null)
        val id = n.note.id
        if (id in current().stars) { val left = current().stars - id; open().putSetting(STARS, left.joinToString(",")); _state.value = current().copy(stars = left) }
        readPrivate()
    }

    /** Work on the budget's files. [changes] is true if it may write. */
    suspend fun <T> budget(changes: Boolean = false, block: (BudgetFiles) -> T): T = work {
        try { block(budget ?: error("No vault is open")) } finally { if (changes) (_state.value as? VaultState.Open)?.let { _state.value = it.copy(copyCheck = null) } }
    }

    suspend fun createPrivate(passphrase: CharArray) = work { privateKey = open().createPrivate(passphrase); readPrivate(); _state.value = current().copy(copyCheck = null) }
    suspend fun unlockPrivate(passphrase: CharArray) = work { privateKey = open().unlockPrivate(passphrase); readPrivate() }
    suspend fun changePassphrase(old: CharArray, new: CharArray) = work { open().changePassphrase(old, new); _state.value = current().copy(copyCheck = null) }
    suspend fun lockPrivate() = work {
        privateKey = null
        (_state.value as? VaultState.Open)?.let { _state.value = it.copy(privateNotes = null, privateProblems = emptyList()) }
    }
    private fun key() = privateKey ?: throw IOException("Private notes are locked.")
    private fun readPrivate() {
        val (notes, problems) = open().privateNotes(key())
        _state.value = current().copy(hasPrivate = true, privateNotes = notes, privateProblems = problems)
    }
    suspend fun savePrivate(base: PrivateFile?, title: String, body: String, trashed: Boolean = false): Pair<PrivateFile, Boolean> = work {
        open().savePrivate(key(), base, title, body, trashed).also { readPrivate(); _state.value = current().copy(copyCheck = null) }
    }
    suspend fun deletePrivateForever(f: PrivateFile) = work { open().deletePrivateForever(f); readPrivate(); _state.value = current().copy(copyCheck = null) }

    // ---- backup ----

    private fun input(uri: Uri): InputStream =
        try { context.contentResolver.openInputStream(uri) } catch (e: SecurityException) { throw IOException("EverKit was not allowed to read that file.", e) }
            ?: throw IOException("That file could not be opened.")

    /** Work that can take minutes. [progress] gets the bytes done so far, and cancelling the caller stops it at the next one. */
    private suspend fun <T> long(progress: (Long) -> Unit, block: (Backup.Progress) -> T): T {
        val job = currentCoroutineContext().job
        return withContext(Dispatchers.IO) { block { job.ensureActive(); progress(it) } }
    }

    suspend fun backupSizes(): Map<Part?, PartSize> = work { open().backupSizes() }

    /** Writes the backup, then reads it back and checks every file. An unfinished one is deleted. */
    suspend fun backup(to: Uri, leaveOut: Set<Part>, passphrase: CharArray?, progress: (Long) -> Unit, checking: (Long) -> Unit): BackupInfo {
        if (insideVault(to)) {
            // Only the empty file the save screen has just made. Anything with content was there before.
            withContext(Dispatchers.IO) { if (sizeOf(to) == 0L) runCatching { DocumentsContract.deleteDocument(context.contentResolver, to) } }
            throw IOException("That place is inside your vault folder, so the backup would be lost along with it. Nothing was saved. Choose Downloads or another folder.")
        }
        try {
            long(progress) { p ->
                val out = context.contentResolver.openOutputStream(to, "wt") ?: throw IOException("That place could not be written to.")
                runBlocking { lock.withLock { open().backup(out, leaveOut, passphrase, p) } }
            }
            val info = long(checking) { p -> Backup.check(input(to), passphrase, p) }
            // The backup is good even if this cannot be noted.
            runCatching { work { open().putSetting(BACKED_UP, info.created.toString()); _state.value = current().copy(lastBackup = info.created, copyCheck = null) } }
            return info
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, to) } }
            throw e
        }
    }

    // ---- the owner's server ----

    /** The vault as the sync sees it. Only for a thread that may wait. It fails if another vault is opened meanwhile. */
    fun synced(): app.everkit.core.SyncVault = object : app.everkit.core.SyncVault {
        private val mine = current().id
        private fun <T> held(block: (Vault) -> T): T = runBlocking { lock.withLock { val v = open(); if (v.manifest.id != mine) throw IOException("Another vault is open now. Nothing more was synced."); block(v) } }
        override fun scan() = held { fast(it) }
        override fun <T> alone(block: (Vault) -> T): T = held(block)
        override val space get() = context.cacheDir.usableSpace
        override fun temp(name: String) = File(context.cacheDir, "sync").apply { mkdirs() }.let { File(it, name) }
    }
    suspend fun book(server: String): app.everkit.core.SyncBook = work { open().list(app.everkit.core.SyncBook.file(server)) }
    suspend fun changeBook(server: String, edit: (app.everkit.core.SyncBook) -> app.everkit.core.SyncBook) = work { open().change(app.everkit.core.SyncBook.file(server), edit) }
    suspend fun afterSync() = work { if (vault != null) { rescan(false); _state.value = current().copy(copyCheck = null) } }
    /**
     * Makes a backup for [send], which is given its content. With enough room it is made and checked here first, so the vault is not held
     * while it travels. Without, it goes out as it is made.
     */
    fun backupTo(leaveOut: Set<Part>, passphrase: CharArray, about: Long, making: (Long) -> Unit, checking: (Long) -> Unit, send: (size: Long, write: (java.io.OutputStream) -> Unit) -> Long): Long {
        val f = File(context.cacheDir, "to-server.everkit")
        try {
            f.delete()
            val sent = if (context.cacheDir.usableSpace > about + about / 10 + 500_000_000) {
                f.outputStream().buffered().use { o -> runBlocking { lock.withLock { open().backup(o, leaveOut, passphrase, making) } } }
                Backup.check(f.inputStream().buffered(), passphrase, checking)
                send(f.length()) { o -> f.inputStream().use { it.copyTo(o, 65536) } }
            } else send(about) { o -> runBlocking { lock.withLock { open().backup(o, leaveOut, passphrase, making) } } }
            runBlocking { runCatching { work { val now = Instant.now(); open().putSetting(BACKED_UP, now.toString()); _state.value = current().copy(lastBackup = now, copyCheck = null) } } }
            return sent
        } finally { f.delete() }
    }

    suspend fun isSealed(backup: Uri) = withContext(Dispatchers.IO) { Backup.isSealed(input(backup)) }
    fun sizeOf(file: Uri): Long = runCatching {
        context.contentResolver.query(file, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
    }.getOrNull() ?: 0
    suspend fun checkBackup(from: Uri, passphrase: CharArray?, progress: (Long) -> Unit) = long(progress) { Backup.check(input(from), passphrase, it) }

    /** Makes a new vault in [folder] and opens it. The vault in use until now is left as it is. */
    suspend fun restoreBackup(from: Uri, passphrase: CharArray?, checked: BackupInfo, folder: Uri, progress: (Long) -> Unit) {
        val place = work {
            if (folder.scheme == ContentResolver.SCHEME_CONTENT) context.contentResolver.takePersistableUriPermission(
                folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            when (val f = Vault.inspect(storageFor(folder))) {
                is Vault.Companion.Found.Existing -> throw IOException("There is already a vault in that folder. A backup is only ever restored to a new place, so choose another folder.")
                is Vault.Companion.Found.CanCreate -> f.subfolder
            }
        }
        long(progress) { p ->
            val s = sub(folder, place)
            if (place.isNotEmpty()) s.mkdirs("")
            Backup.restore(input(from), passphrase, checked, s, progress = p)
        }
        work { attach(folder, place, chosen = true) }
    }

    suspend fun prepareForCopy(): Verification = work { open().prepareForCopy().also { _state.value = current().copy(copyCheck = it) } }
    suspend fun refresh(everything: Boolean) = work { if (vault != null) rescan(everything) }

    /** Reads only the files that look different from what is on screen. */
    private fun fast(v: Vault): app.everkit.core.Scan {
        val s = current(); val notes = s.notes.associateBy { it.path }; val tasks = s.tasks.associateBy { it.path }; val records = s.records.associateBy { it.path }
        return v.scan({ p, size, mod -> tasks[p]?.takeIf { mod != 0L && it.size == size && it.modified == mod } }, { p, size, mod -> records[p]?.takeIf { mod != 0L && it.size == size && it.modified == mod } }) { p, size, mod -> notes[p]?.takeIf { mod != 0L && it.size == size && it.modified == mod } }
    }
    private fun rescan(everything: Boolean) {
        val s = current()
        val known = if (everything) emptyMap() else s.notes.associateBy { it.path }
        val knownTasks = if (everything) emptyMap() else s.tasks.associateBy { it.path }
        val knownRecords = if (everything) emptyMap() else s.records.associateBy { it.path }
        val scan = open().scan({ p, size, mod -> knownTasks[p]?.takeIf { mod != 0L && it.size == size && it.modified == mod } },
            { p, size, mod -> knownRecords[p]?.takeIf { mod != 0L && it.size == size && it.modified == mod } }) { p, size, mod -> known[p]?.takeIf { mod != 0L && it.size == size && it.modified == mod } }
        val notes = scan.notes.sortedByDescending { it.note.updated }
        if (everything || notes != s.notes) index.replaceAll(s.id, notes)
        val lists = readLists(open())
        _state.value = s.copy(lists = lists.first, notes = notes, problems = scan.problems + lists.second, tasks = scan.tasks, records = scan.records)
        if (everything || scan.records != s.records) index.replaceRecords(scan.records)
        if (everything || scan.tasks != s.tasks) index.replaceTasks(scan.tasks)
        if ("tasks" !in s.off) publish(scan.tasks)
    }

    private companion object { const val OFF = "sections.off"; const val STARS = "favourites"; const val HOME = "home.parts"; const val BACKED_UP = "backup.last"; const val MENU = "menu"; const val CLOCKS = "clocks"; const val DAYS = "days" }
}
