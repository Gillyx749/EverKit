package app.everkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

class VaultException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A note together with where it is and exactly what the file held when we read it. */
data class NoteFile(val path: String, val note: Note, val sha: String, val size: Long, val modified: Long) {
    val inTrash get() = path.startsWith(Vault.TRASH + "/")
    /** Captured quickly and not sorted yet. */
    val inInbox get() = path.startsWith(Vault.INBOX + "/")
}
data class Problem(val path: String, val reason: String)
/** A to-do together with where it is and exactly what the file held when we read it. */
data class TaskFile(val path: String, val task: Task, val sha: String, val size: Long, val modified: Long)
/** A project, piece of equipment, inventory item or location. */
data class RecordFile(val path: String, val record: Record, val sha: String, val size: Long, val modified: Long)
data class Scan(val notes: List<NoteFile>, val problems: List<Problem>, val tasks: List<TaskFile> = emptyList(), val records: List<RecordFile> = emptyList())
data class Saved(val file: NoteFile, /** Set when the file had been changed elsewhere: both versions are kept. */ val conflictPath: String?)
data class Recovery(val completed: Int, val discarded: Int, val setAside: List<String>)
/** [unreadable] is how many items could not be read. If there are any, [unused] is empty. */
data class AttachmentCheck(val unused: List<Pair<String, Long>>, val unreadable: Int, /** Item title and file. */ val missing: List<Pair<String, String>>)
data class Verification(val checkedAt: Instant, val files: Int, val missing: List<String>, val changed: List<String>) {
    val ok get() = missing.isEmpty() && changed.isEmpty()
}
data class Manifest(val id: String, val schema: Int, val created: Instant)

/**
 * The vault folder is the authority for everything the user makes. Databases are only indexes
 * that can be rebuilt from it.
 *
 * Every change is first written in full to AppData/Journal, then to its real place, then checked,
 * then removed from the journal. If the phone dies at any point, [recover] either finishes the
 * change or leaves the old file untouched.
 */
class Vault private constructor(
    private val storage: VaultStorage,
    val manifest: Manifest,
    private val clock: Clock,
) {
    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    // ---- notes ----

    /** [cached] may return an already-parsed note when size and time are unchanged, to avoid re-reading. */
    @Synchronized
    fun scan(
        cachedTask: (path: String, size: Long, modified: Long) -> TaskFile? = { _, _, _ -> null },
        cachedRecord: (path: String, size: Long, modified: Long) -> RecordFile? = { _, _, _ -> null },
        cached: (path: String, size: Long, modified: Long) -> NoteFile? = { _, _, _ -> null },
    ): Scan {
        val notes = mutableListOf<NoteFile>()
        val problems = mutableListOf<Problem>()
        val seen = mutableSetOf<String>()
        fun walk(dir: String) {
            for (e in storage.list(dir)) {
                val path = "$dir/${e.name}"
                if (e.isDir) { walk(path); continue }
                if (!e.name.endsWith(".md", ignoreCase = true)) continue
                val nf = try {
                    cached(path, e.size, e.modified) ?: load(path, e) ?: continue
                } catch (x: IOException) {
                    problems += Problem(path, x.message ?: "Could not be read"); continue
                }
                // A file duplicated by hand carries the same ID. Give the second one its own.
                notes += if (seen.add(nf.note.id)) nf
                else nf.copy(note = nf.note.copy(id = pathId(path), stored = false)).also { seen += it.note.id }
            }
        }
        walk(NOTES)
        walk(TRASH)
        val tasks = mutableListOf<TaskFile>()
        for (e in storage.list(TASKS)) {
            if (e.isDir || !e.name.endsWith(".json", ignoreCase = true)) continue
            val path = "$TASKS/${e.name}"
            try {
                val t = cachedTask(path, e.size, e.modified)
                    ?: storage.read(path)?.let { TaskFile(path, TaskFormat.parse(it), sha256(it), e.size, e.modified) } ?: continue
                if (seen.add(t.task.id)) tasks += t else problems += Problem(path, "Another item has the same ID, so this copy is not shown.")
            } catch (x: IOException) { problems += Problem(path, x.message ?: "Could not be read") }
        }
        val records = mutableListOf<RecordFile>()
        for (kind in Kind.entries) for (e in storage.list("Records/${kind.folder}")) {
            if (e.isDir || !e.name.endsWith(".json", ignoreCase = true)) continue
            val path = "Records/${kind.folder}/${e.name}"
            try {
                val r = cachedRecord(path, e.size, e.modified)
                    ?: storage.read(path)?.let { RecordFile(path, RecordFormat.parse(it), sha256(it), e.size, e.modified) } ?: continue
                if (seen.add(r.record.id)) records += r else problems += Problem(path, "Another item has the same ID, so this copy is not shown.")
            } catch (x: IOException) { problems += Problem(path, x.message ?: "Could not be read") }
        }
        return Scan(notes, problems, tasks, records)
    }

    private fun load(path: String, stat: Entry? = storage.stat(path)): NoteFile? {
        val bytes = storage.read(path) ?: return null
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (x: CharacterCodingException) {
            throw VaultException("Not a UTF-8 text file. It was left alone.", x)
        }
        val p = NoteFormat.parse(text)
        val fileTime = Instant.ofEpochMilli(stat?.modified ?: 0)
        val note = Note(
            id = p.id ?: pathId(path),
            title = p.title ?: path.substringAfterLast('/').dropLast(3),
            body = p.body, tags = p.tags,
            created = p.created ?: fileTime, updated = p.updated ?: fileTime,
            revision = p.revision ?: 1, trashedAt = p.trashedAt, trashedFrom = p.trashedFrom, extra = p.extra,
            attachments = p.attachments, links = p.links, stored = p.id != null,
        )
        return NoteFile(path, note, sha256(bytes), stat?.size ?: bytes.size.toLong(), stat?.modified ?: 0)
    }

    private fun pathId(path: String) = UUID.nameUUIDFromBytes("${manifest.id}/$path".toByteArray()).toString()

    @Synchronized
    fun createNote(title: String, body: String, tags: List<String> = emptyList(), attachments: List<String> = emptyList(), links: List<String> = emptyList(), dir: String = NOTES,
        /** Extra header lines to keep with the note. */ extra: List<String> = emptyList()): NoteFile {
        val t = now()
        val note = Note(UUID.randomUUID().toString(), title, body, tags, t, t, attachments = attachments, links = links, extra = extra)
        return store(freePath(dir, title), note, previousPath = null)
    }

    /** [dir] moves the note to another folder under Notes. */
    @Synchronized
    fun saveNote(
        base: NoteFile, title: String, body: String, tags: List<String>,
        attachments: List<String> = base.note.attachments, links: List<String> = base.note.links, dir: String = base.path.substringBeforeLast('/'),
        /** False for the second and later saves of one spell of typing, so that they do not push real versions out of the history. */ keep: Boolean = true,
    ): Saved {
        val onDisk = storage.read(base.path)
        val next = base.note.copy(title = title, body = body, tags = tags, attachments = attachments, links = links, updated = now(), revision = base.note.revision + 1, stored = true)
        if (onDisk != null && sha256(onDisk) != base.sha) {
            // Changed outside the app since we read it. Keep that version and save ours beside it.
            val path = freePath(NOTES, "$title (conflict)")
            val copy = store(path, next.copy(id = UUID.randomUUID().toString()), previousPath = null)
            return Saved(copy, base.path)
        }
        if (onDisk != null && keep) keepRevision(base.note.id, base.note.revision, onDisk)
        val stays = dir == base.path.substringBeforeLast('/')
        val path = if (stays && title == base.note.title) base.path else freePath(dir, title, except = base.path.takeIf { stays })
        return Saved(store(path, next, previousPath = base.path.takeIf { it != path }), null)
    }

    @Synchronized
    fun trash(file: NoteFile): NoteFile {
        val current = unchanged(file)
        val note = current.note.copy(trashedAt = now(), trashedFrom = current.path, stored = true)
        return store(freePath(TRASH, note.title), note, previousPath = current.path)
    }

    @Synchronized
    fun restore(file: NoteFile): NoteFile {
        val current = unchanged(file)
        val dir = current.note.trashedFrom?.substringBeforeLast('/', "")
            ?.takeIf { d -> (d == NOTES || d.startsWith("$NOTES/")) && runCatching { requireSafePath(d) }.isSuccess } ?: NOTES
        val note = current.note.copy(trashedAt = null, trashedFrom = null, stored = true)
        return store(freePath(dir, note.title), note, previousPath = current.path)
    }

    /** Permanent. Only allowed for something already in the trash. */
    @Synchronized
    fun deleteForever(file: NoteFile) {
        if (!file.inTrash) throw VaultException("Move the note to the trash first.")
        purge(unchanged(file))
    }

    private fun purge(current: NoteFile) {
        endCheckpoint()
        val dir = "$REVISIONS/${current.note.id}"
        storage.list(dir).filter { !it.isDir }.forEach { storage.delete("$dir/${it.name}") }
        if (storage.stat(dir) != null) storage.delete(dir)
        storage.delete(current.path)
    }

    private fun unchanged(file: NoteFile): NoteFile {
        val current = load(file.path) ?: throw VaultException("The file is no longer in the vault.")
        if (current.sha != file.sha) throw VaultException("This note was changed outside EverKit. Refresh and try again.")
        return file
    }

    data class Revision(val number: Int, val note: ParsedNote)

    @Synchronized
    fun revisions(id: String): List<Revision> = storage.list("$REVISIONS/$id")
        .mapNotNull { e ->
            val n = e.name.removeSuffix(".md").toIntOrNull() ?: return@mapNotNull null
            storage.read("$REVISIONS/$id/${e.name}")?.let { Revision(n, NoteFormat.parse(it.decodeToString())) }
        }.sortedByDescending { it.number }

    private fun keepRevision(id: String, revision: Int, content: ByteArray) {
        val dir = "$REVISIONS/$id"
        commit("$dir/${revision.toString().padStart(6, '0')}.md", content, null)
        storage.list(dir).map { it.name }.sorted().dropLast(MAX_REVISIONS).forEach { storage.delete("$dir/$it") }
    }

    private fun store(path: String, note: Note, previousPath: String?): NoteFile {
        val bytes = NoteFormat.write(note).toByteArray()
        commit(path, bytes, previousPath)
        val stat = storage.stat(path)
        return NoteFile(path, note, sha256(bytes), stat?.size ?: bytes.size.toLong(), stat?.modified ?: 0)
    }

    private fun freePath(dir: String, title: String, except: String? = null): String {
        val base = safeFileName(title)
        val taken = storage.list(dir).map { it.name.lowercase() }.toMutableSet()
        except?.let { taken -= it.substringAfterLast('/').lowercase() }
        var name = "$base.md"; var i = 2
        while (name.lowercase() in taken) name = "$base (${i++}).md"
        // Changing only capitals would be the same file on some storage, so keep the old name.
        if (except != null && "$dir/$name".equals(except, ignoreCase = true)) return except
        return "$dir/$name"
    }

    // ---- to-dos ----

    /** Fills in the ID and times, so callers only describe the to-do. */
    @Synchronized
    fun createTask(task: Task): TaskFile {
        val t = now()
        return storeTask(task.copy(id = UUID.randomUUID().toString(), created = t, updated = t, revision = 1))
    }

    /** If the file changed elsewhere, that version stays and this one is saved as a separate to-do. */
    @Synchronized
    fun saveTask(base: TaskFile, task: Task): Pair<TaskFile, Boolean> {
        val onDisk = storage.read(base.path)
        val next = task.copy(id = base.task.id, updated = now(), revision = base.task.revision + 1)
        if (onDisk != null && sha256(onDisk) != base.sha)
            return storeTask(next.copy(id = UUID.randomUUID().toString(), title = "${next.title} (conflict)")) to true
        return storeTask(next, base.path) to false
    }

    @Synchronized
    fun deleteTaskForever(file: TaskFile) {
        if (file.task.trashedAt == null) throw VaultException("Move the to-do to the trash first.")
        if (storage.read(file.path)?.let(::sha256) != file.sha) throw VaultException("This to-do was changed outside EverKit. Refresh and try again.")
        endCheckpoint()
        storage.delete(file.path)
    }

    private fun storeTask(t: Task, path: String = "$TASKS/${t.id}.json"): TaskFile {
        val bytes = TaskFormat.write(t)
        commit(path, bytes, null)
        val stat = storage.stat(path)
        return TaskFile(path, t, sha256(bytes), stat?.size ?: bytes.size.toLong(), stat?.modified ?: 0)
    }

    // ---- records ----

    @Synchronized
    fun createRecord(record: Record, /** For things brought in from another app, so the same one is not brought in twice. */ keepId: Boolean = false): RecordFile {
        val t = now(); if (keepId) require(NoteFormat.isId(record.id))
        return storeRecord(record.copy(id = if (keepId) record.id else UUID.randomUUID().toString(), created = t, updated = t, revision = 1), null)
    }

    /** The same promise as [saveTask]. Changing the kind moves the file to the other kind's folder. */
    @Synchronized
    fun saveRecord(base: RecordFile, record: Record): Pair<RecordFile, Boolean> {
        val onDisk = storage.read(base.path)
        val next = record.copy(id = base.record.id, updated = now(), revision = base.record.revision + 1)
        if (onDisk != null && sha256(onDisk) != base.sha)
            return storeRecord(next.copy(id = UUID.randomUUID().toString(), title = "${next.title} (conflict)"), null) to true
        return storeRecord(next, base) to false
    }

    @Synchronized
    fun deleteRecordForever(file: RecordFile) {
        if (file.record.trashedAt == null) throw VaultException("Move it to the trash first.")
        if (storage.read(file.path)?.let(::sha256) != file.sha) throw VaultException("This was changed outside EverKit. Refresh and try again.")
        endCheckpoint()
        storage.delete(file.path)
    }

    private fun storeRecord(r: Record, base: RecordFile?): RecordFile {
        val path = if (base != null && base.record.kind == r.kind) base.path else "Records/${r.kind.folder}/${r.id}.json"
        val bytes = RecordFormat.write(r)
        commit(path, bytes, base?.path?.takeIf { it != path })
        val stat = storage.stat(path)
        return RecordFile(path, r, sha256(bytes), stat?.size ?: bytes.size.toLong(), stat?.modified ?: 0)
    }

    // ---- sync: an item that came from the server is written as it is, with its own ID and times ----

    /** The file is not as it was when the sync looked at it, so the sync has to look again. */
    internal class Moved : IOException("Changed in the meantime")
    private fun same(path: String, sha: String): ByteArray = storage.read(path)?.takeIf { sha256(it) == sha } ?: throw Moved()
    @Synchronized internal fun settle(cur: NoteFile?, note: Note, dir: String): NoteFile {
        val old = cur?.let { same(it.path, it.sha) }
        if (cur != null && !cur.inTrash) keepRevision(cur.note.id, cur.note.revision, old!!)
        val stays = cur != null && dir == cur.path.substringBeforeLast('/')
        val path = if (stays && note.title == cur!!.note.title) cur.path else freePath(dir, note.title, except = cur?.path.takeIf { stays })
        return store(path, note, previousPath = cur?.path.takeIf { it != path })
    }
    @Synchronized internal fun settle(cur: TaskFile?, task: Task): TaskFile { cur?.let { same(it.path, it.sha) }; return storeTask(task, cur?.path ?: "$TASKS/${task.id}.json") }
    @Synchronized internal fun settle(cur: RecordFile?, record: Record): RecordFile { cur?.let { same(it.path, it.sha) }; return storeRecord(record, cur) }
    internal fun openFile(path: String): InputStream? = storage.open(path)
    @Synchronized internal fun sizeOf(path: String): Long? = storage.stat(path)?.takeIf { !it.isDir }?.size
    /** Reads a file of any size. Null if there is none. */
    internal fun sum(path: String, at: (Long) -> Unit = {}): RemoteFile? = storage.open(path)?.use { i ->
        val d = java.security.MessageDigest.getInstance("SHA-256"); val b = ByteArray(65536); var n = 0L
        while (true) { val r = i.read(b); if (r < 0) break; d.update(b, 0, r); n += r; at(n) }
        RemoteFile(n, d.digest().hex())
    }
    internal fun shelves(): List<String> = storage.list(SyncBook.FOLDER).filter { !it.isDir && it.name.endsWith(".json") }.map { it.name.removeSuffix(".json") }.filter(NoteFormat::isId)
    /** Files that earlier versions of notes name, by note. */
    @Synchronized internal fun revisionFiles(except: Set<String>): Set<String> = storage.list(REVISIONS).filter { it.isDir && it.name !in except }.flatMap { d ->
        storage.list("$REVISIONS/${d.name}").flatMap { e -> storage.read("$REVISIONS/${d.name}/${e.name}")?.let { NoteFormat.parse(it.decodeToString()).run { attachments + Synced.named(body) } }.orEmpty() } }.toSet()

    /** Writes a file for use outside EverKit and returns its path. Never replaces an earlier one. */
    @Synchronized
    fun export(name: String, extension: String, content: ByteArray): String {
        val taken = storage.list(EXPORTS).map { it.name.lowercase() }.toSet()
        var file = "${safeFileName(name)}.$extension"; var i = 2
        while (file.lowercase() in taken) file = "${safeFileName(name)} (${i++}).$extension"
        commit("$EXPORTS/$file", content, null)
        return "$EXPORTS/$file"
    }

    // ---- attachments ----

    /** Copies a file into the vault under a free name and returns its path. The original is not touched. */
    @Synchronized
    fun attach(fullName: String, content: InputStream): String {
        val name = fullName.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= 12 } ?: name.length
        val base = safeFileName(name.take(dot)); val ext = name.drop(dot).filter { it.isLetterOrDigit() || it == '.' }
        val taken = storage.list(ATTACHMENTS).map { it.name.lowercase() }.toSet()
        var file = base + ext; var i = 2
        while (file.lowercase() in taken) file = "$base (${i++})$ext"
        val path = "$ATTACHMENTS/$file"
        endCheckpoint()
        // The marker lets a copy that was cut short be removed the next time the vault opens.
        val marker = "$JOURNAL/${UUID.randomUUID()}$IMPORTING"
        storage.write(marker, buildJsonObject { put("target", path) }.toString().toByteArray())
        try {
            val copied = storage.write(path, content)
            val size = storage.stat(path)?.size
            if (size != copied) throw VaultException("$name did not copy completely.")
        } catch (e: IOException) {
            runCatching { storage.delete(path); storage.delete(marker) }
            throw e
        }
        storage.delete(marker)
        return path
    }

    /** Files in Attachments that nothing uses, and files that items use but are gone. Reads earlier versions of notes too, as they can be brought back. */
    @Synchronized
    fun attachmentCheck(): AttachmentCheck {
        val s = scan()
        val users = s.notes.map { it.note.title to it.note.attachments } + s.records.map { it.record.title to it.record.attachments }
        val old = mutableSetOf<String>()
        for (d in storage.list(REVISIONS)) if (d.isDir) for (e in storage.list("$REVISIONS/${d.name}"))
            storage.read("$REVISIONS/${d.name}/${e.name}")?.let { old += NoteFormat.parse(it.decodeToString()).attachments }
        val used = users.flatMap { it.second }.toSet() + old
        val present = storage.list(ATTACHMENTS).filter { !it.isDir }.associate { "$ATTACHMENTS/${it.name}" to it.size }
        // An item that could not be read may use any of them, so nothing can be called unused.
        return AttachmentCheck(if (s.problems.isEmpty()) present.filterKeys { it !in used }.toList() else emptyList(), s.problems.size,
            users.flatMap { (title, files) -> files.filter { it.startsWith("$ATTACHMENTS/") && it !in present }.map { title to it } })
    }

    /** Permanent. Checks again first, so a file that has been used in the meantime is kept. Returns how many went. */
    @Synchronized
    fun deleteUnused(paths: List<String>): Int {
        val go = attachmentCheck().unused.map { it.first }.filter { it in paths }
        if (go.isNotEmpty()) endCheckpoint()
        go.forEach(storage::delete)
        return go.size
    }

    // ---- private notes ----

    val hasPrivate: Boolean @Synchronized get() = storage.stat(PrivateFormat.KEY) != null

    /** Sets the first passphrase. Refused if there is already a key, because replacing it would lose every private note. */
    @Synchronized
    fun createPrivate(passphrase: CharArray): PrivateKey {
        if (hasPrivate) throw VaultException("This vault already has a passphrase for private notes.")
        if (storage.list(PrivateFormat.FOLDER).any { it.name.endsWith(PrivateFormat.SUFFIX) })
            throw VaultException("${PrivateFormat.KEY} is missing, so the private notes in this vault cannot be opened. Restore it from a backup or another copy of the vault first.")
        return PrivateFormat.newKey().also { commit(PrivateFormat.KEY, PrivateFormat.writeKey(it, passphrase), null) }
    }

    @Synchronized
    fun unlockPrivate(passphrase: CharArray): PrivateKey =
        PrivateFormat.readKey(storage.read(PrivateFormat.KEY) ?: throw VaultException("${PrivateFormat.KEY} is missing."), passphrase)

    @Synchronized
    fun changePassphrase(old: CharArray, new: CharArray) = commit(PrivateFormat.KEY, PrivateFormat.writeKey(unlockPrivate(old), new), null)

    @Synchronized
    fun privateNotes(key: PrivateKey): Pair<List<PrivateFile>, List<Problem>> {
        val notes = mutableListOf<PrivateFile>(); val problems = mutableListOf<Problem>()
        for (e in storage.list(PrivateFormat.FOLDER)) {
            if (e.isDir || !e.name.endsWith(PrivateFormat.SUFFIX)) continue
            val path = "${PrivateFormat.FOLDER}/${e.name}"
            try { storage.read(path)?.let { notes += PrivateFile(path, PrivateFormat.read(path, it, key), sha256(it)) } }
            catch (x: IOException) { problems += Problem(path, x.message ?: "Could not be read") }
        }
        return notes.sortedByDescending { it.note.updated } to problems
    }

    /** Same promise as [saveTask]: a version changed elsewhere stays, and this one is saved beside it. */
    @Synchronized
    fun savePrivate(key: PrivateKey, base: PrivateFile?, title: String, body: String, trashed: Boolean = false): Pair<PrivateFile, Boolean> {
        val t = now()
        val onDisk = base?.let { storage.read(it.path) }
        val conflict = base != null && onDisk != null && sha256(onDisk) != base.sha
        val note = if (base == null || conflict) PrivateNote(UUID.randomUUID().toString(), if (conflict) "$title (conflict)" else title, body, t, t)
        else base.note.copy(title = title, body = body, updated = t, revision = base.note.revision + 1, trashedAt = if (trashed) base.note.trashedAt ?: t else null)
        val path = PrivateFormat.path(note.id)
        val bytes = PrivateFormat.write(note, key)
        commit(path, bytes, null)
        return PrivateFile(path, note, sha256(bytes)) to conflict
    }

    /** Seals a copy, reads it back, and only then removes the readable note and its earlier versions. */
    @Synchronized
    fun makePrivate(key: PrivateKey, file: NoteFile): PrivateFile {
        val current = unchanged(file)
        if (current.note.attachments.isNotEmpty()) throw VaultException("Private notes hold text only. Take the files off this note first.")
        val sealed = savePrivate(key, null, current.note.title, current.note.body).first
        val back = storage.read(sealed.path)?.let { PrivateFormat.read(sealed.path, it, key) }
        if (back?.body != current.note.body) throw VaultException("The private copy could not be checked, so the note was left as it was.")
        purge(current)
        return sealed
    }

    @Synchronized
    fun deletePrivateForever(file: PrivateFile) {
        if (file.note.trashedAt == null) throw VaultException("Move the note to the trash first.")
        if (storage.read(file.path)?.let(::sha256) != file.sha) throw VaultException("This note was changed outside EverKit. Lock and unlock, then try again.")
        endCheckpoint()
        storage.delete(file.path)
    }

    // ---- backup ----

    @Synchronized
    fun backupSizes(): Map<Part?, PartSize> = Backup.sizes(allFiles())

    /** Nothing else can change the vault until this returns, so the backup is of one moment. Closes [to]. */
    @Synchronized
    fun backup(to: OutputStream, leaveOut: Set<Part> = emptySet(), passphrase: CharArray? = null, progress: Backup.Progress = Backup.Progress { }): BackupInfo =
        to.use { Backup.write(storage, manifest, allFiles(), it, leaveOut, passphrase, now(), progress) }

    // ---- lists ----

    /** Empty if there is no such file yet. Fails if there is one that cannot be understood. */
    @Synchronized
    fun <T> list(f: ListFile<T>): T = storage.read(f.path)?.let(f::read) ?: f.empty
    /** Changes what is on disk now, so that nothing written there since is lost. A file that cannot be understood is left as it is. */
    @Synchronized
    fun <T> change(f: ListFile<T>, edit: (T) -> T): T = edit(list(f)).also { commit(f.path, f.write(it), null) }

    // ---- files that another part of the app gives a meaning, such as BudgetFiles ----

    @Synchronized internal fun fileThere(path: String) = storage.stat(path) != null
    @Synchronized internal fun readFile(path: String): ByteArray? = storage.read(path)
    @Synchronized internal fun writeFile(path: String, bytes: ByteArray) = commit(path, bytes, null)
    @Synchronized internal fun dropFile(path: String) { if (storage.stat(path) != null) { endCheckpoint(); storage.delete(path) } }

    // ---- settings ----

    @Synchronized
    fun setting(key: String): String? = settings()[key]?.jsonPrimitive?.content

    @Synchronized
    fun putSetting(key: String, value: String) =
        commit(SETTINGS, JsonObject(settings() + (key to JsonPrimitive(value))).pretty(), null)

    private fun settings(): JsonObject =
        storage.read(SETTINGS)?.let { runCatching { Json.parseToJsonElement(it.decodeToString()).jsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())

    // ---- safe writes ----

    private fun commit(path: String, bytes: ByteArray, deletePath: String?) {
        requireSafePath(path)
        endCheckpoint()
        val journal = "$JOURNAL/${UUID.randomUUID()}$PENDING"
        val entry = buildJsonObject {
            put("target", path)
            put("before", storage.read(path)?.let(::sha256) ?: "")
            put("after", sha256(bytes))
            put("delete", deletePath ?: "")
            put("deleteSha", deletePath?.let { p -> storage.read(p)?.let(::sha256) } ?: "")
            put("content", Base64.getEncoder().encodeToString(bytes))
        }
        storage.write(journal, entry.toString().toByteArray())
        storage.write(path, bytes)
        if (storage.read(path)?.contentEquals(bytes) != true) throw VaultException("Could not verify $path after writing.")
        deletePath?.let(storage::delete)
        storage.delete(journal)
    }

    /** Finishes or discards changes that were interrupted. Runs whenever a vault is opened. */
    private fun recover(): Recovery {
        var completed = 0; var discarded = 0
        val setAside = mutableListOf<String>()
        fun keep(path: String, content: ByteArray) {
            val copy = "$RECOVERED/${UUID.randomUUID()}-${path.substringAfterLast('/')}"
            storage.write(copy, content); setAside += copy
        }
        for (e in storage.list(JOURNAL).filter { it.name.endsWith(PENDING) }) {
            val file = "$JOURNAL/${e.name}"
            val parsed = runCatching {
                val o = Json.parseToJsonElement(storage.read(file)!!.decodeToString()).jsonObject
                fun s(k: String) = o.getValue(k).jsonPrimitive.content
                val content = Base64.getDecoder().decode(s("content"))
                check(sha256(content) == s("after"))
                requireSafePath(s("target")); requireSafePath(s("delete"))
                Triple(content, listOf(s("target"), s("before"), s("after")), s("delete") to s("deleteSha"))
            }.getOrNull()
            if (parsed == null) { // The journal itself was cut short, so the real file was never touched.
                storage.delete(file); discarded++; continue
            }
            val (content, t, del) = parsed
            val (target, before, after) = t
            val current = storage.read(target)
            val sha = current?.let(::sha256)
            if (sha != after) {
                if (current != null && current.isNotEmpty() && sha != before) keep(target, current)
                storage.write(target, content)
            }
            if (storage.read(target)?.contentEquals(content) != true) throw VaultException("Could not finish an interrupted save of $target.")
            if (del.first.isNotEmpty()) storage.read(del.first)?.let { old ->
                if (sha256(old) == del.second) storage.delete(del.first) else keep(del.first, old)
            }
            storage.delete(file); completed++
        }
        for (e in storage.list(JOURNAL).filter { it.name.endsWith(IMPORTING) }) {
            val file = "$JOURNAL/${e.name}"
            runCatching { Json.parseToJsonElement(storage.read(file)!!.decodeToString()).jsonObject.getValue("target").jsonPrimitive.content }
                .getOrNull()?.takeIf { it.startsWith("$ATTACHMENTS/") }?.let { requireSafePath(it); storage.delete(it) }
            storage.delete(file); discarded++
        }
        return Recovery(completed, discarded, setAside)
    }

    // ---- copying ----

    /** Records every file and its checksum so that a copied folder can prove it arrived whole. */
    @Synchronized
    fun prepareForCopy(): Verification {
        if (storage.list(JOURNAL).any { it.name.endsWith(PENDING) || it.name.endsWith(IMPORTING) }) throw VaultException("A save is still unfinished. Close and reopen EverKit, then try again.")
        val t = now()
        val files = allFiles().associate { (path, size) -> path to fingerprint(path, size) }
        val doc = buildJsonObject {
            put("format", "everkit-checkpoint/1"); put("vault", manifest.id); put("created", t.toString())
            put("files", buildJsonObject { files.forEach { (p, f) -> put(p, buildJsonObject { put("size", f.first); put("sha256", f.second) }) } })
        }.pretty()
        storage.write(CHECKPOINT, doc)
        return verifyCopy() ?: throw VaultException("The checkpoint could not be read back.")
    }

    /** Null when there is no checkpoint, which is normal once anything has been edited after one. */
    @Synchronized
    fun verifyCopy(): Verification? {
        val doc = storage.read(CHECKPOINT)?.let { runCatching { Json.parseToJsonElement(it.decodeToString()).jsonObject }.getOrNull() } ?: return null
        val missing = mutableListOf<String>(); val changed = mutableListOf<String>()
        val files = doc["files"]?.jsonObject ?: return null
        val created = runCatching { Instant.parse(doc.getValue("created").jsonPrimitive.content) }.getOrNull() ?: return null
        val present = allFiles().toMap()
        for ((path, v) in files) {
            val o = v.jsonObject
            val size = present[path]
            when {
                size == null -> missing += path
                fingerprint(path, size) != (o.getValue("size").jsonPrimitive.long to o.getValue("sha256").jsonPrimitive.content) -> changed += path
            }
        }
        return Verification(created, files.size, missing, changed)
    }

    private fun allFiles(): List<Pair<String, Long>> {
        val out = mutableListOf<Pair<String, Long>>()
        fun walk(dir: String) {
            for (e in storage.list(dir)) {
                val p = if (dir.isEmpty()) e.name else "$dir/${e.name}"
                if (p == CHECKPOINT) continue
                if (e.isDir) walk(p) else out += p to e.size
            }
        }
        walk("")
        return out
    }

    /** Large media is compared by size only, so that a vault full of video can still be checked. */
    private fun fingerprint(path: String, size: Long): Pair<Long, String> =
        size to if (size > HASH_LIMIT) "" else storage.read(path)?.let(::sha256).orEmpty()

    private fun endCheckpoint() { if (storage.stat(CHECKPOINT) != null) storage.delete(CHECKPOINT) }

    companion object {
        const val SCHEMA = 1
        const val MANIFEST = "everkit-vault.json"
        const val NOTES = "Notes"
        const val INBOX = "Notes/Inbox"
        const val TRASH = "Trash"
        const val TASKS = "Records/Tasks"
        const val ATTACHMENTS = "Attachments"
        const val EXPORTS = "Exports"
        const val JOURNAL = "AppData/Journal"
        const val RECOVERED = "AppData/Recovered"
        const val REVISIONS = "AppData/Revisions"
        const val SETTINGS = "AppData/Configuration/settings.json"
        const val CHECKPOINT = "AppData/checkpoint.json"
        const val MAX_REVISIONS = 20
        private const val PENDING = ".pending.json"
        private const val IMPORTING = ".importing.json"
        private const val HASH_LIMIT = 16L * 1024 * 1024
        private const val FORMAT = "everkit-vault"
        private val pretty = Json { prettyPrint = true }
        private fun JsonObject.pretty() = pretty.encodeToString(JsonObject.serializer(), this).toByteArray()

        sealed interface Found {
            /** [subfolder] is "" when the chosen folder is itself the vault. */
            data class Existing(val subfolder: String) : Found
            data class CanCreate(val subfolder: String) : Found
        }

        /** Works out what a folder the user picked means, without changing anything. */
        fun inspect(storage: VaultStorage): Found {
            if (storage.stat(MANIFEST) != null) return Found.Existing("")
            val children = storage.list("")
            val sub = children.firstOrNull { it.isDir && it.name.equals("EverKit", ignoreCase = true) }
            if (sub != null) {
                if (storage.stat("${sub.name}/$MANIFEST") != null) return Found.Existing(sub.name)
                if (storage.list(sub.name).isNotEmpty())
                    throw VaultException("There is already a folder called ${sub.name} here that is not an EverKit vault. Choose another folder.")
                return Found.CanCreate(sub.name)
            }
            return Found.CanCreate(if (children.isEmpty()) "" else "EverKit")
        }

        fun create(storage: VaultStorage, appVersion: String, clock: Clock = Clock.systemUTC()): Vault {
            if (storage.list("").isNotEmpty()) throw VaultException("The folder is not empty, so no vault was created.")
            for (d in listOf(NOTES, TRASH, JOURNAL)) storage.mkdirs(d)
            storage.write("README.txt", README.toByteArray())
            val m = Manifest(UUID.randomUUID().toString(), SCHEMA, clock.instant().truncatedTo(ChronoUnit.MILLIS))
            // Written last: a folder without this file was never finished and is not treated as a vault.
            storage.write(MANIFEST, buildJsonObject {
                put("format", FORMAT); put("schema", m.schema); put("id", m.id)
                put("created", m.created.toString()); put("createdBy", "EverKit $appVersion")
            }.pretty())
            return open(storage, clock).first
        }

        fun open(storage: VaultStorage, clock: Clock = Clock.systemUTC()): Pair<Vault, Recovery> {
            val bytes = storage.read(MANIFEST) ?: throw VaultException("This folder is not an EverKit vault.")
            val m = try {
                val o = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                require(o.getValue("format").jsonPrimitive.content == FORMAT)
                val id = o.getValue("id").jsonPrimitive.content
                require(NoteFormat.isId(id))
                Manifest(id, o.getValue("schema").jsonPrimitive.int, Instant.parse(o.getValue("created").jsonPrimitive.content))
            } catch (x: Exception) {
                throw VaultException("The vault's $MANIFEST file is damaged. Nothing was changed.", x)
            }
            if (m.schema > SCHEMA) throw VaultException("This vault was made by a newer EverKit. Update the app to open it. Nothing was changed.")
            val v = Vault(storage, m, clock)
            return v to v.recover()
        }

        private val README = """
            This folder is an EverKit vault. It belongs to you.

            Notes/    your notes, as Markdown text files any editor can open
            Attachments/  photos and files attached to notes
            Private/  private notes, sealed with your passphrase. Without it nobody can open them
            Records/  to-dos, projects, equipment and inventory, as JSON text files
            Exports/  lists and reports you asked for
            Trash/    notes you deleted, until you empty it
            AppData/  settings, older versions of notes, and records that protect unfinished saves

            To move to a new phone, copy this whole folder, install EverKit and choose the copy.
            You can add your own .md files to Notes/ and EverKit will find them.
            Keep $MANIFEST: it is how EverKit recognises the vault.
        """.trimIndent() + "\n"
    }
}
