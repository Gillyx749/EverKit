package app.everkit.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.everkit.core.Keep
import app.everkit.core.Kind
import app.everkit.core.Note
import app.everkit.core.Online
import app.everkit.core.Part
import app.everkit.core.Question
import app.everkit.core.Record
import app.everkit.core.RemoteFile
import app.everkit.core.RemoteProject
import app.everkit.core.ServerLink
import app.everkit.core.ServerSays
import app.everkit.core.SyncBook
import app.everkit.core.SyncResult
import app.everkit.core.SyncRun
import app.everkit.core.Synced
import app.everkit.core.Task
import app.everkit.core.safeFileName
import app.everkit.data.VaultRepository
import app.everkit.data.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal enum class Way { SYNC, ARCHIVE, BRING }
/** How one project went. With [questions], everything else is done and these wait for the owner. */
internal class Outcome(val id: String, val title: String, val way: Way, val said: String, val questions: List<Question> = emptyList(), val answered: Map<String, Keep> = emptyMap(), val bad: Boolean = false, /** The server no longer has it. */ val gone: Boolean = false)
internal class ServerPlace(val address: String, val key: String, /** The id of the vault there. */ val vault: String)
/** A project read from the server to look at. Nothing of it is in the vault. */
internal class FarProject(val project: Record, val tasks: List<Task>, val notes: List<Note>, val things: List<Record>, val files: Map<String, RemoteFile?>) {
    val pictures get() = files.filter { (p, f) -> f != null && p.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp") }.keys.toList()
}
private typealias Show = (String, Long, Long) -> Unit

/** Everything between this phone and the owner's server. Each piece of work starts from a tap and ends by itself. */
internal class ServerDesk(private val m: AppViewModel, private val repo: VaultRepository, private val app: Application) {
    // The key belongs to this phone, so it is not in the vault, where a copy or a backup would carry it along.
    private val kept = app.getSharedPreferences("server", Context.MODE_PRIVATE)
    var server by mutableStateOf(kept.getString("key", null)?.let { ServerPlace(kept.getString("address", "")!!, it, kept.getString("vault", "")!!) }); private set
    /** What this phone has sent to the server and archived there. */
    var book by mutableStateOf<SyncBook?>(null); private set
    var outcomes by mutableStateOf<List<Outcome>>(emptyList()); private set
    var said by mutableStateOf<String?>(null)
    /** Kept here, because the form makes way for the progress bar and a wrong code should not mean typing it all again. */
    var typedAddress by mutableStateOf(""); var typedCode by mutableStateOf("")
    var bad by mutableStateOf(false); private set
    var there by mutableStateOf<List<RemoteProject>?>(null); private set
    var far by mutableStateOf<FarProject?>(null); private set
    val pictures = mutableStateMapOf<String, File>()

    /** Reads what the vault remembers. Nothing connects. */
    suspend fun remember() { val at = server; book = if (at == null) null else try { repo.book(at.vault) } catch (e: IOException) { say(e.message ?: "What was synced before could not be read.", true); null } }
    private fun say(text: String?, wrong: Boolean = false) { said = text; bad = wrong }

    private fun go(changes: Boolean = true, address: String? = null, work: (ServerLink, Online.Line, Show) -> Unit, then: () -> Unit = {}) {
        if (m.long != null) return
        val at = server; val to = address ?: at?.address ?: return
        m.runLong("Stopped. What had already arrived is kept, and the rest carries on next time.") { show ->
            m.settled(); say(null)
            val line = Online.Line()
            // Not a child of the wait, so that Stop can cut the line and still let a save in the vault finish.
            val job = CoroutineScope(SupervisorJob() + Dispatchers.IO).async { work(ServerLink(to, at?.key, line), line, show) }
            try { job.await(); then() } catch (e: CancellationException) { line.close(); show("Stopping", 0, 0); withContext(NonCancellable) { job.join() }; throw e }
            catch (e: IOException) { say(ServerLink.why(e, to), true) }
            finally { line.close(); if (changes) withContext(NonCancellable) { runCatching { repo.afterSync() }; remember(); m.freshen() } }
        }
    }

    // ---- connecting ----

    fun connect(address: String, code: String) {
        val to = try { ServerLink.address(address) } catch (e: IOException) { return say(e.message, true) }
        go(address = to, work = { _, line, show ->
            show("Connecting", 0, 0)
            val (hello, key) = ServerLink(to, null, line).pair(code.trim(), Build.MODEL.take(40)); keep(ServerPlace(to, key, hello.vault))
        }, then = { typedCode = ""; say("Connected. Open a project and tap Send to server, or bring one here from the list.") })
    }
    /** The same server at another address, such as its Tailscale one. The access key stays. */
    fun move(address: String) {
        val at = server ?: return
        val to = try { ServerLink.address(address) } catch (e: IOException) { return say(e.message, true) }
        go(address = to, work = { link, _, show -> show("Connecting", 0, 0); if (link.hello().vault != at.vault) throw ServerSays("Another EverKit answers at that address, so the old address was kept.", 0); keep(ServerPlace(to, at.key, at.vault)) }, then = { say("The server answers at the new address.") })
    }
    private fun keep(p: ServerPlace) { kept.edit().putString("address", p.address).putString("key", p.key).putString("vault", p.vault).commit(); server = p }
    /** Forgets the key here even if the server cannot be told. */
    fun disconnect() {
        var told = false
        go(work = { link, _, show -> show("Disconnecting", 0, 0); told = runCatching { link.leave() }.isSuccess; kept.edit().clear().commit(); server = null }, then = {
            outcomes = emptyList(); there = null; say(if (told) "Disconnected. Nothing was removed from the phone or the server." else "Disconnected here. The server could not be reached, so also cancel this phone's access in the web app's settings.") })
    }

    // ---- projects ----

    fun run(way: Way, id: String, title: String, answers: Map<String, Keep> = emptyMap()) = go(work = { link, _, show -> outcomes = listOf(one(link, show, way, id, title, answers)) })
    fun all() {
        val list = book?.projects.orEmpty().filter { it.value.archived == null }.toList(); outcomes = emptyList()
        go(work = { link, line, show -> for ((n, p) in list.withIndex()) { if (line.stopped) break
            val o = one(link, { l, t, d -> show("${n + 1} of ${list.size}, ${p.second.title}: $l", t, d) }, Way.SYNC, p.first, p.second.title, emptyMap()); outcomes += o } })
    }
    fun answer(o: Outcome, answers: Map<String, Keep>) {
        val rest = outcomes - o
        go(work = { link, _, show -> outcomes = listOf(one(link, show, o.way, o.id, o.title, o.answered + answers)) + rest })
    }
    private fun one(link: ServerLink, show: Show, way: Way, id: String, title: String, answers: Map<String, Keep>): Outcome {
        val at = server!!; val run = SyncRun(repo.synced(), link, at.vault, show)
        val r = try { when (way) {
            Way.SYNC -> run.project(id, answers)
            Way.ARCHIVE -> { cover(id); run.archive(id, answers) }
            Way.BRING -> run.bringBack(id, answers)
        } } catch (e: ServerSays) { return Outcome(id, title, way, e.message!!, bad = true, gone = e.status == 404) } // this project only; a dropped line ends the whole round
        if (way == Way.BRING && r.questions.isEmpty()) { coverFile(id).delete(); there = there?.filter { it.id != id } }
        return Outcome(id, title, way, words(way, r), r.questions, answers)
    }
    private fun words(way: Way, r: SyncResult): String {
        val did = listOfNotNull(
            listOfNotNull(count(r.toServer, "item").takeIf { r.toServer > 0 }, count(r.filesUp, "file").takeIf { r.filesUp > 0 }).joinToString(" and ").takeIf { it.isNotEmpty() }?.let { "$it sent" },
            listOfNotNull(count(r.toPhone, "item").takeIf { r.toPhone > 0 }, count(r.filesDown, "file").takeIf { r.filesDown > 0 }).joinToString(" and ").takeIf { it.isNotEmpty() }?.let { "$it brought to the phone" }).joinToString(", ")
        val end = when { r.questions.isNotEmpty() -> "Some changes to this project wait for your ${if (r.questions.size == 1) "choice" else "choices"} below."; way == Way.ARCHIVE -> "Archived. Every item and file was checked on the server, then removed from this phone."; way == Way.BRING -> "Back on this phone."; did.isEmpty() -> "Already the same on both."; else -> "Both are the same now." }
        return (listOf(if (did.isEmpty()) end else "$did. $end") + r.notes).joinToString("\n")
    }
    /** Ends the syncing of a project. Both copies stay as they are. */
    suspend fun forget(id: String) { val at = server ?: return; repo.changeBook(at.vault) { it.copy(projects = it.projects - id) }; coverFile(id).delete(); outcomes = outcomes.filter { it.id != id }; remember() }
    fun dismiss(o: Outcome) { outcomes = outcomes - o }

    // ---- looking at what is there ----

    fun list() { var got: List<RemoteProject>? = null; go(false, work = { link, _, show -> show("Asking the server", 0, 0); val (h, l) = link.projects(); if (h.vault != server?.vault) throw ServerSays("The server now holds another vault. Disconnect, then connect this phone again.", 0); got = l }, then = { there = got }) }
    fun look(id: String) {
        var got: FarProject? = null
        go(false, work = { link, _, show ->
            show("Reading the project", 0, 0); val b = link.bundle(id, emptyList()); val all = b.items.mapNotNull(Synced::of).filter { !it.trashed }
            val p = all.firstOrNull { it.id == id } ?: throw ServerSays("This project is not on the server any more.", 404)
            got = FarProject(p.record(), all.filter { it.kind == "task" }.map { it.task() }, all.filter { it.kind == "note" }.map { it.note(null) }, all.filter { it.id != id && it.kind != "task" && it.kind != "note" }.map { it.record() }.filter { it.kind != Kind.PLACE }, b.files)
        }, then = { place.deleteRecursively(); pictures.clear(); far = got; m.push(Screen.ServerProject) })
    }
    // Under camera/, because that is the folder other apps may be shown a file from.
    private val place get() = File(app.cacheDir, "camera/server")
    private fun fetch(link: ServerLink, path: String, f: RemoteFile, at: (Long) -> Unit): File {
        val to = File(File(place, f.sha256.take(16)).apply { mkdirs() }, safeFileName(path.substringAfterLast('/')))
        if (to.length() == f.size && f.size > 0) return to
        if (place.usableSpace < f.size + 100_000_000) throw IOException("There is not enough free space on this phone to open this.")
        val part = File(to.path + ".part")
        link.download(path, f.size) { from, i -> java.io.RandomAccessFile(part, "rw").use { o -> o.setLength(from); o.seek(from); val b = ByteArray(65536); var n = from; while (true) { val r = i.read(b); if (r < 0) break; o.write(b, 0, r); n += r; at(n) } } }
        part.renameTo(to); return to
    }
    fun showPictures() { val p = far ?: return; val all = p.pictures.filter { it !in pictures }; val total = all.sumOf { p.files[it]!!.size }
        go(false, work = { link, _, show -> var before = 0L; for (x in all) { val f = p.files[x]!!; pictures[x] = fetch(link, x, f) { show("Fetching photos", total, before + it) }; before += f.size }
            // The first photo stands for it in the list from now on.
            all.firstOrNull()?.let { x -> if (book?.projects?.get(p.project.id)?.archived != null && !coverFile(p.project.id).exists()) small(pictures.getValue(x), 240)?.let { b -> put(p.project.id, b) } } }) }
    fun openFile(path: String, show: (File) -> Unit) { val f = far?.files?.get(path) ?: return; pictures[path]?.let { return show(it) }; var got: File? = null
        go(false, work = { link, _, say -> got = fetch(link, path, f) { say("Fetching ${path.substringAfterLast('/')}", f.size, it) } }, then = { got?.let(show) }) }

    // ---- covers ----

    fun coverFile(id: String) = File(File(app.filesDir, "covers").apply { mkdirs() }, "$id.jpg")
    private fun put(id: String, b: Bitmap) { coverFile(id).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
    /** Kept before the photos leave, so that the list of archived projects still shows what each one is. */
    private fun cover(id: String) { val s = repo.state.value as? VaultState.Open ?: return; val p = s.byId[id] ?: return
        val paths = p.attachments + s.notes.filter { id in it.note.links || it.note.id in p.links }.flatMap { it.note.attachments }
        runCatching { paths.firstNotNullOfOrNull { x -> runBlocking { m.thumbnail(x, 240) } }?.let { put(id, it) } } }

    // ---- backup ----

    fun sendBackup(leaveOut: Set<Part>, passphrase: String) {
        val about = m.sizes.orEmpty().filterKeys { it !in leaveOut }.values.sumOf { it.bytes }; var size = 0L
        go(work = { link, line, show ->
            fun on() { if (line.stopped) throw IOException("Stopped") }
            size = repo.backupTo(leaveOut, passphrase.toCharArray(), about, { on(); show("Making the backup", about, it) }, { on(); show("Checking the backup", about, it) }) { n, write ->
                link.backup(n) { o -> var sent = 0L; write(object : java.io.FilterOutputStream(o) { override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); sent += len; show("Sending the backup", n, sent) } }) } }
        }, then = { say("Backup sent, and the server has all of it (${android.text.format.Formatter.formatShortFileSize(app, size)}). It is in the web app under Backup and settings, Backups from phones.") })
    }
}

/** Read from a file that is not in the vault. */
internal fun small(f: File, side: Int): Bitmap? = runCatching {
    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(f)) { d, i, _ ->
        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE; val k = side.toFloat() / maxOf(i.size.width, i.size.height)
        if (k < 1) d.setTargetSize(maxOf(1, (i.size.width * k).toInt()), maxOf(1, (i.size.height * k).toInt()))
    }
}.getOrNull()
