package app.everkit.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.time.Instant
import java.time.LocalDate

/** An item without its dates and version numbers, in one form whichever app wrote it. Two copies are equal when this is. */
class Synced(val id: String, val kind: String, val body: JsonObject, val trashed: Boolean, val created: Instant, val updated: Instant, val revision: Int) {
    val title get() = body["title"]?.jsonPrimitive?.content.orEmpty()
    fun list(k: String) = (body[k] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
    val parent get() = body["parent"]?.jsonPrimitive?.contentOrNull
    val files get() = (list("attachments").filter { it.startsWith(HOME) } + named(body["body"]?.jsonPrimitive?.content.orEmpty())).distinct()
    /** The same item with its files under other names. */
    fun rename(name: (String) -> String): Synced {
        val m = LinkedHashMap(body)
        if ("attachments" in m) m["attachments"] = JsonArray(list("attachments").map(name).distinct().map(::JsonPrimitive))
        m["body"]?.let { m["body"] = JsonPrimitive(inText(it.jsonPrimitive.content, name)) }
        return with(JsonObject(m))
    }
    fun with(body: JsonObject, updated: Instant = this.updated) = Synced(id, kindOf(body, kind), body, trashed, created, updated, revision)

    /** As it goes to the server. */
    fun send(created: Instant, trash: Boolean = false): JsonObject = buildJsonObject {
        flat(body).forEach { (k, v) -> put(k, v) }
        put("id", id); put("kind", kind); put("created", created.toString()); put("updated", updated.toString()); if (trash) put("trashed", Instant.now().toString())
    }
    fun task() = TaskFormat.parse(file("everkit-task/1"))
    fun record() = RecordFormat.parse(file("everkit-record/1", kind))
    private fun file(format: String, kind: String? = null) = JsonObject(flat(body) + buildMap { put("format", JsonPrimitive(format)); put("id", JsonPrimitive(id)); kind?.let { put("kind", JsonPrimitive(it)) }
        put("created", JsonPrimitive("$created")); put("updated", JsonPrimitive("$updated")); put("revision", JsonPrimitive(revision)) }).toString().toByteArray()
    fun note(old: Note?): Note = Note(id, title, body["body"]?.jsonPrimitive?.content.orEmpty(), list("tags"), created, updated, revision, attachments = list("attachments"), links = list("links"), extra = list("extra"), stored = true)
    val folder get() = body["folder"]?.jsonPrimitive?.content.orEmpty()

    companion object {
        const val HOME = "Attachments/"
        private val DROP = setOf("format", "id", "revision", "updated", "created", "trashed", "trashedFrom", "stored")
        private val NAMED = Regex("Attachments/[^\\s)\"'<>\\]]+")
        /** These say together when a to-do is due, so they are kept or replaced together. */
        private val WHEN = listOf("due", "remind", "repeat", "anchor")
        private fun plain(s: String) = runCatching { URI(s).path }.getOrNull() ?: s
        /** Files that the text of a note names. */
        fun named(text: String): List<String> = NAMED.findAll(text).map { plain(it.value) }.toList()
        private fun inText(text: String, name: (String) -> String) = NAMED.replace(text) { m -> val old = plain(m.value); val new = name(old); if (new == old) m.value else URI(null, null, new, null).rawPath.replace("(", "%28").replace(")", "%29") }
        private fun empty(v: JsonElement) = v is JsonNull || v is JsonArray && v.isEmpty() || v is JsonObject && v.isEmpty() || v is JsonPrimitive && v.isString && v.content.isEmpty()
        private fun tidy(o: Map<String, JsonElement>) = o.filterKeys { it !in DROP }.filterValues { !empty(it) }
        private fun nest(o: Map<String, JsonElement>): JsonObject { val w = o.filterKeys { it in WHEN }; return JsonObject(o - WHEN.toSet() + if (w.isEmpty()) emptyMap() else mapOf("when" to JsonObject(w))) }
        private fun flat(o: JsonObject): Map<String, JsonElement> = o - "when" + (o["when"] as? JsonObject).orEmpty()
        private fun kindOf(body: JsonObject, was: String) = body["kind"]?.jsonPrimitive?.content ?: was

        fun of(t: Task) = Synced(t.id, "task", nest(tidy(Json.parseToJsonElement(TaskFormat.write(t).decodeToString()).jsonObject)), t.trashedAt != null, t.created, t.updated, t.revision)
        fun of(r: Record) = Synced(r.id, r.kind.name.lowercase(), JsonObject(tidy(Json.parseToJsonElement(RecordFormat.write(r).decodeToString()).jsonObject)), r.trashedAt != null, r.created, r.updated, r.revision)
        fun of(n: Note, folder: String) = Synced(n.id, "note", JsonObject(tidy(buildJsonObject {
            put("title", n.title); put("body", n.body); put("folder", folder)
            for ((k, l) in listOf("tags" to n.tags, "attachments" to n.attachments, "links" to n.links, "extra" to n.extra)) put(k, JsonArray(l.map(::JsonPrimitive)))
        })), n.trashedAt != null, n.created, n.updated, n.revision)
        fun of(f: NoteFile): Synced = of(f.note, (if (f.inTrash) f.note.trashedFrom.orEmpty() else f.path).substringBeforeLast('/', "").removePrefix(Vault.NOTES).trimStart('/'))

        /** What the server sent, or null if this version cannot read it. Reading it into this app's own form settles every difference in writing. */
        fun of(o: JsonObject): Synced? = try {
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
            val kind = s("kind")!!; val real = JsonObject(o.filterValues { !empty(it) } - "kind")
            fun bytes(format: String, more: Map<String, JsonElement> = emptyMap()) = JsonObject(real + more + ("format" to JsonPrimitive(format))).toString().toByteArray()
            when (kind) {
                "note" -> { fun l(k: String) = o[k]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                    val folder = if (s("trashed") != null) s("trashedFrom").orEmpty().substringBeforeLast('/', "").removePrefix(Vault.NOTES).trimStart('/') else s("folder").orEmpty()
                    of(Note(s("id")!!, s("title").orEmpty(), s("body").orEmpty(), l("tags"), Instant.parse(s("created")!!), Instant.parse(s("updated")!!), s("revision")!!.toInt(), s("trashed")?.let(Instant::parse), attachments = l("attachments"), links = l("links"), extra = l("extra")), folder) }
                "task" -> of(TaskFormat.parse(bytes("everkit-task/1")))
                else -> of(RecordFormat.parse(bytes("everkit-record/1", mapOf("kind" to JsonPrimitive(kind)))))
            }
        } catch (e: Exception) { null }
    }
}

enum class Keep(val label: String) { PHONE("Use the phone's"), SERVER("Use the computer's"), BOTH("Keep both") }
/** Something only the owner can settle. [key] changes when either side does, so an old answer is never used for a new question. */
data class Question(val key: String, val item: String, val what: String, val phone: String, val server: String, val choices: Map<Keep, String>)

/** Puts two copies together, given what both looked like after the last sync. */
class Merge(private val id: String, private val title: String, private val answers: Map<String, Keep>, private val name: (String) -> String?) {
    val questions = mutableListOf<Question>()

    /** [baseL] and [baseR] are the phone's and the server's copy after the last sync, or null if they are not known. */
    fun of(l: JsonObject, r: JsonObject, baseL: JsonObject?, baseR: JsonObject?): JsonObject = both("", l, r, baseL, baseR)

    private fun both(at: String, l: JsonObject, r: JsonObject, baseL: JsonObject?, baseR: JsonObject?): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        for (k in l.keys + r.keys) {
            val a = l[k]; val b = r[k]
            val v = when {
                a == b -> a
                baseL != null && baseL[k] == a -> b
                baseR != null && baseR[k] == b -> a
                k == "fields" -> both("fields.", a as? JsonObject ?: JsonObject(emptyMap()), b as? JsonObject ?: JsonObject(emptyMap()), baseL?.let { it[k] as? JsonObject ?: JsonObject(emptyMap()) }, baseR?.let { it[k] as? JsonObject ?: JsonObject(emptyMap()) })
                k in LISTS && at.isEmpty() -> lists(a as? JsonArray, b as? JsonArray, baseL?.get(k) as? JsonArray, baseR?.get(k) as? JsonArray)
                // Nothing is known of the past, so what only one side has is kept.
                baseL == null && (a == null || b == null) -> a ?: b
                (k == "lastDone" || k == "done") && a != null && b != null -> if (Instant.parse(a.jsonPrimitive.content) > Instant.parse(b.jsonPrimitive.content)) a else b
                else -> texts(at + k, a, b, baseL?.get(k)) ?: ask(at + k, a, b)
            }
            if (v != null && !(v is JsonObject && v.isEmpty()) && !(v is JsonArray && v.isEmpty())) out[k] = v
        }
        return JsonObject(out)
    }

    private fun lists(a: JsonArray?, b: JsonArray?, wasA: JsonArray?, wasB: JsonArray?): JsonArray {
        val l = a.orEmpty(); val r = b.orEmpty()
        val nl = l.groupingBy { it }.eachCount(); val nr = r.groupingBy { it }.eachCount(); val bl = wasA.orEmpty().groupingBy { it }.eachCount(); val br = wasB.orEmpty().groupingBy { it }.eachCount()
        val want = (l + r).toSet().associateWith { e ->
            val x = nl[e] ?: 0; val y = nr[e] ?: 0; val p = bl[e] ?: 0; val q = br[e] ?: 0
            if (x == p) y else if (y == q) x else if (x > p && y > q) maxOf(x, y) else minOf(x, y)
        }.toMutableMap()
        return JsonArray((l + r).filter { e -> (want[e]!! > 0).also { if (it) want[e] = want[e]!! - 1 } })
    }

    /** Two people can write in different parts of the same text. */
    private fun texts(k: String, a: JsonElement?, b: JsonElement?, was: JsonElement?): JsonElement? {
        if (k !in LONG || a !is JsonPrimitive || b !is JsonPrimitive || was !is JsonPrimitive) return null
        val o = was.content.lines(); val x = a.content.lines(); val y = b.content.lines()
        fun change(n: List<String>): Triple<Int, Int, List<String>> {
            var top = 0; while (top < o.size && top < n.size && o[top] == n[top]) top++
            var end = 0; while (end < o.size - top && end < n.size - top && o[o.size - 1 - end] == n[n.size - 1 - end]) end++
            return Triple(top, o.size - end, n.subList(top, n.size - end))
        }
        val (p, q) = listOf(change(x), change(y)).sortedBy { it.first }
        if (p.second >= q.first) return null // the same lines, or right next to each other
        return JsonPrimitive((o.subList(0, p.first) + p.third + o.subList(p.second, q.first) + q.third + o.subList(q.second, o.size)).joinToString("\n"))
    }

    private fun ask(k: String, a: JsonElement?, b: JsonElement?): JsonElement? {
        val long = k in LONG && a != null && b != null
        val q = Question(sha256("$id|$k|$a|$b".toByteArray()).take(24), title, label(k), show(k, a), show(k, b), buildMap { put(Keep.PHONE, Keep.PHONE.label); put(Keep.SERVER, Keep.SERVER.label); if (long) put(Keep.BOTH, "Keep both texts, one after the other") })
        return when (answers[q.key]) {
            Keep.PHONE -> a; Keep.SERVER -> b
            Keep.BOTH -> if (long) JsonPrimitive(a!!.jsonPrimitive.content.trimEnd() + "\n\n" + b!!.jsonPrimitive.content) else a
            null -> { questions += q; a }
        }
    }
    private fun label(k: String) = when (k) {
        "title" -> "Name"; "body" -> "Text"; "when" -> "Date and repeat"; "done" -> "Done"; "parent" -> "Where it belongs"; "stage" -> "Column on the board"; "allocated" -> "Allocated"; "completed" -> "Completed"; "kind" -> "What it is"
        else -> k.removePrefix("fields.").let { f -> Kind.entries.flatMap { it.fields }.firstOrNull { it.key == f }?.label ?: f.replaceFirstChar(Char::uppercase) }
    }
    private fun show(k: String, v: JsonElement?): String = when {
        v == null -> if (k == "done") "Not done" else "Empty"
        k == "done" -> "Done"
        k == "parent" -> name(v.jsonPrimitive.content) ?: "Something else"
        k == "when" -> v.jsonObject.run { listOfNotNull(this["due"], this["remind"], this["repeat"]).joinToString(", ") { it.jsonPrimitive.content } }
        k.startsWith("fields.") -> v.jsonPrimitive.content.let { x -> Kind.entries.flatMap { it.fields }.firstOrNull { it.key == k.substring(7) }?.choices?.get(x) ?: x }
        v is JsonPrimitive -> v.content
        else -> "$v"
    }.let { if (it.length > 600) it.take(600) + "…" else it }

    private companion object {
        val LISTS = setOf("links", "attachments", "tags", "extra", "log", "custom", "cards", "steps")
        val LONG = setOf("body", "notes", "details", "fields.goal")
    }
}

// ---- what is remembered between syncs ----

@Serializable data class FileLink(val phone: String, val server: String, val size: Long, val sha256: String)
@Serializable data class Settled(val phone: JsonObject, /** Null when the server's is the same. */ val server: JsonObject? = null, val revision: Int)
@Serializable data class Going(val items: Map<String, String>, val files: Map<String, String>)
/** A project whose only copy is on the server. [members] are the items that left the phone with it, and [going] is what still has to be removed here. */
@Serializable data class Archived(val at: String, val status: String, val members: List<String>, val files: Int, val bytes: Long, val going: Going? = null)
@Serializable data class SentProject(val title: String, val sent: String, val synced: String? = null, val archived: Archived? = null)
@Serializable data class SyncBook(val epoch: String = "", val projects: Map<String, SentProject> = emptyMap(), val files: List<FileLink> = emptyList(), val items: Map<String, Settled> = emptyMap()) {
    companion object {
        const val FOLDER = "AppData/Sync"
        /** One for each server, so that connecting to another never mixes them up. */
        fun file(server: String): ListFile<SyncBook> { require(NoteFormat.isId(server)); return ListFile(server, 1, serializer(), SyncBook(), FOLDER) }
    }
}

/** The vault as the sync uses it. Another part of the app can change it between two calls. */
interface SyncVault {
    fun scan(): Scan
    /** Runs with nothing else changing the vault. */
    fun <T> alone(block: (Vault) -> T): T
    val space: Long
    /** A place for a download that is not finished. */
    fun temp(name: String): java.io.File
}

class SyncResult(val questions: List<Question>, val toServer: Int, val toPhone: Int, val filesUp: Int, val filesDown: Int, val notes: List<String>)

/** Sends, fetches and combines one project at a time. Every step can be cut short and started again. */
class SyncRun(private val here: SyncVault, private val there: Remote, private val server: String, private val show: (label: String, total: Long, done: Long) -> Unit) {
    private val shelf = SyncBook.file(server)
    private fun book() = here.alone { it.list(shelf) }
    private fun note(edit: (SyncBook) -> SyncBook) = here.alone { it.change(shelf, edit) }
    private fun now() = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()

    /** Everything on the phone at one moment. */
    private class Look(scan: Scan) {
        val notes = scan.notes.associateBy { it.note.id }; val tasks = scan.tasks.associateBy { it.task.id }; val records = scan.records.associateBy { it.record.id }; val problems = scan.problems
        val all: Map<String, Synced> = scan.notes.associate { it.note.id to Synced.of(it) } + scan.tasks.associate { it.task.id to Synced.of(it.task) } + scan.records.associate { it.record.id to Synced.of(it.record) }
        fun path(id: String) = notes[id]?.path ?: tasks[id]?.path ?: records[id]?.path
        fun sha(id: String) = notes[id]?.sha ?: tasks[id]?.sha ?: records[id]?.sha
    }

    /** Brings both copies of a project to the same state. What needs an answer is left alone and asked. */
    fun project(id: String, answers: Map<String, Keep> = emptyMap(), bringing: Boolean = false): SyncResult {
        var toServer = 0; var toPhone = 0; var up = 0; var down = 0; val notes = linkedSetOf<String>(); var questions = emptyList<Question>()
        repeat(PASSES) { pass ->
            show("Comparing", 0, 0)
            val look = Look(here.scan()); val mine = bundle(look.all.values, id)
            look.notes.values.filter { it.note.id in mine && !it.note.stored }.let { l -> if (l.isNotEmpty()) { here.alone { v -> l.forEach { v.settle(it, it.note.copy(stored = true), it.path.substringBeforeLast('/')) } }; return@repeat } }
            val b = there.bundle(id, mine); if (b.hello.vault != server) throw ServerSays("The server now holds another vault. Connect this phone again before syncing.", 0)
            // After a restore on the server, its older copies must not look like new changes.
            var book = book(); if (book.epoch != b.hello.epoch) book = note { it.copy(epoch = b.hello.epoch, items = emptyMap()) }
            val remote = HashMap<String, Synced>()
            for (o in b.items) { val s = Synced.of(o); if (s != null) remote[s.id] = s else notes += "“${o["title"]?.jsonPrimitive?.contentOrNull ?: "An item"}” on the server could not be read by this version, so it was left alone." }
            val unread = b.items.mapNotNull { it["id"]?.jsonPrimitive?.contentOrNull }.toSet() - remote.keys
            val gone = if (bringing) emptySet() else book.projects.values.flatMap { it.archived?.members.orEmpty() }.toSet()
            val scope = (mine + b.inside).filter { it !in unread && (it in look.all || it !in gone) }
            if (id !in look.all && id !in remote) throw ServerSays("This project is not on the server any more.", 404)

            // 1. The phone's files, before anything on the server names them.
            val sent = files(scope.mapNotNull { look.all[it] }.filter { !it.trashed }, b, book); up += sent; book = book()
            val toServerName = book.files.associate { it.phone to it.server }; val toPhoneNames = book.files.groupBy({ it.server }, { it.phone })

            // 2. What has to happen to each item.
            questions = emptyList(); val asked = mutableListOf<Question>(); val push = mutableListOf<Pair<Synced, JsonObject>>(); val write = mutableListOf<Pair<Synced, Synced?>>(); val settle = HashMap<String, Settled>(); val bin = mutableListOf<String>(); val unbin = mutableListOf<String>(); val drop = mutableListOf<String>()
            for (i in scope) {
                val l = look.all[i]?.rename { toServerName[it] ?: it }; val r = remote[i]
                val was = book.items[i]?.takeIf { r == null || it.revision <= r.revision }
                fun trash(where: String): Keep? {
                    val t = (l ?: r)!!.title; val phoneSays = if (where == "phone") "Deleted" else "Still here"; val serverSays = if (where == "phone") "Still there" else "Deleted"
                    val q = Question(sha256("$i|gone|$where|${l?.trashed}|${r?.trashed}|${(l ?: r)!!.updated}".toByteArray()).take(24), t, "Deleted on the $where", phoneSays, serverSays,
                        if (where == "phone") mapOf(Keep.SERVER to "Keep it, and bring it back to the phone", Keep.PHONE to "Move it to Trash on the computer too") else mapOf(Keep.PHONE to "Keep it, and put it back on the computer", Keep.SERVER to "Move it to Trash on the phone too"))
                    return answers[q.key] ?: null.also { asked += q }
                }
                when {
                    l == null && r == null || l == null && r!!.trashed || r == null && l!!.trashed || l != null && r != null && l.trashed && r.trashed -> if (was != null) drop += i
                    l == null -> if (was == null) write += r!! to null else when (trash("phone")) { Keep.SERVER -> write += r!! to null; Keep.PHONE -> push += r!! to r.send(r.created, trash = true); else -> {} }
                    r == null -> if (was == null) push += l to l.send(l.created) else when (trash("computer")) { Keep.PHONE -> push += l to l.send(l.created); Keep.SERVER -> bin += i; else -> {} }
                    l.trashed -> when (trash("phone")) { Keep.SERVER -> unbin += i; Keep.PHONE -> push += r to r.send(r.created, trash = true); else -> {} }
                    r.trashed -> when (trash("computer")) { Keep.PHONE -> push += l to l.send(r.created); Keep.SERVER -> bin += i; else -> {} }
                    l.body == r.body -> { val s = Settled(l.body, null, r.revision); if (book.items[i] != s) settle[i] = s }
                    else -> {
                        val m = Merge(i, l.title, answers) { p -> (look.all[p] ?: remote[p])?.title }
                        val both = m.of(l.body, r.body, was?.phone, was?.let { it.server ?: it.phone }); asked += m.questions
                        // Nothing is half done: an item with an open question waits as a whole.
                        if (m.questions.isEmpty()) {
                            val time = if (both == r.body) r.updated else if (both == l.body) l.updated else maxOf(l.updated, r.updated)
                            val now = l.with(both, time)
                            if (both != r.body) push += now to now.send(r.created)
                            if (both != l.body) write += now to l
                            if (both == r.body && both == l.body) settle[i] = Settled(l.body, null, r.revision)
                        }
                    }
                }
            }
            questions = asked

            // 3. Files the phone does not have, before anything here names them.
            val got = fetch(write.map { it.first }, b, toPhoneNames, notes); down += got.second; val names = got.first

            // 4. The items themselves. The server refuses any it has changed since we looked, and the phone does the same.
            var again = false; val refused = HashSet<String>(); val answered = HashMap<String, Synced>()
            if (push.isNotEmpty()) {
                show("Sending ${push.size} ${if (push.size == 1) "item" else "items"}", 0, 0)
                for (p in there.push(push.map { (s, o) -> o to remote[s.id]?.revision })) when {
                    p.item != null -> { toServer++; Synced.of(p.item)?.let { answered[p.id] = it } }
                    p.changed -> { again = true; refused += p.id }
                    else -> { refused += p.id; notes += "The server did not take “${look.all[p.id]?.title ?: "an item"}”: ${p.error}" }
                }
            }
            for ((s, _) in push) if (s.id !in refused && write.none { it.first.id == s.id }) { val l = look.all[s.id]?.rename { toServerName[it] ?: it } ?: continue; val r = answered[s.id] ?: continue; if (!l.trashed && !r.trashed) settle[s.id] = Settled(l.body, r.body.takeIf { it != l.body }, r.revision) }
            if (write.isNotEmpty() || bin.isNotEmpty() || unbin.isNotEmpty()) here.alone { v ->
                // The project itself goes last, so that one that is only partly here does not look finished.
                val list = write.filter { it.first.id !in refused }.sortedBy { it.first.id == id }
                list.forEachIndexed { n, (s, old) ->
                    show("Saving on the phone", list.size.toLong(), n.toLong())
                    val have = look.all[s.id]; val local = s.rename { x -> have?.files?.firstOrNull { toServerName[it] == x } ?: names[x] ?: x }.let { w ->
                        // Two files here can be one on the server. Both stay.
                        val twins = have?.list("attachments").orEmpty().filter { f -> toServerName[f] in s.list("attachments") && f !in w.list("attachments") }
                        if (twins.isEmpty()) w else w.with(JsonObject(w.body + ("attachments" to JsonArray((w.list("attachments") + twins).map(::JsonPrimitive))))) }
                    val rev = (look.notes[s.id]?.note?.revision ?: look.tasks[s.id]?.task?.revision ?: look.records[s.id]?.record?.revision ?: 0) + 1
                    val kept = try { when (local.kind) {
                        "note" -> look.notes[s.id].let { c -> v.settle(c, local.note(c?.note).copy(revision = rev, created = c?.note?.created ?: local.created), listOf(Vault.NOTES, local.folder).filter { it.isNotEmpty() }.joinToString("/")).let { Synced.of(it) } }
                        "task" -> look.tasks[s.id].let { c -> v.settle(c, local.task().copy(revision = rev, created = c?.task?.created ?: local.created)).let { Synced.of(it.task) } }
                        else -> look.records[s.id].let { c -> v.settle(c, local.record().copy(revision = rev, created = c?.record?.created ?: local.created)).let { Synced.of(it.record) } }
                    } } catch (e: Vault.Moved) { again = true; return@forEachIndexed }
                    toPhone++; val l = kept.rename { x -> names.entries.firstOrNull { it.value == x }?.key ?: toServerName[x] ?: x }; val r = answered[s.id] ?: remote[s.id]!!
                    settle[s.id] = Settled(l.body, r.body.takeIf { it != l.body }, r.revision)
                }
                for (i in bin) try { look.notes[i]?.let(v::trash); look.tasks[i]?.let { v.saveTask(it, it.task.copy(trashedAt = Instant.now())) }; look.records[i]?.let { v.saveRecord(it, it.record.copy(trashedAt = Instant.now())) }; drop += i; toPhone++ } catch (e: VaultException) { again = true }
                for (i in unbin) try { look.notes[i]?.let(v::restore); look.tasks[i]?.let { v.saveTask(it, it.task.copy(trashedAt = null)) }; look.records[i]?.let { v.saveRecord(it, it.record.copy(trashedAt = null)) }; toPhone++ } catch (e: VaultException) { again = true }
            }
            val moved = push.isNotEmpty() || write.isNotEmpty() || bin.isNotEmpty() || unbin.isNotEmpty()
            val title = (look.all[id] ?: remote[id])?.title.orEmpty(); val live = look.all[id]?.trashed == false && id !in bin || write.any { it.first.id == id } || id in unbin
            if (settle.isNotEmpty() || drop.isNotEmpty() || !moved) note { k ->
                val old = k.projects[id]; val done = !moved && questions.isEmpty()
                k.copy(items = k.items + settle - drop.toSet(), projects = if (!live && done) k.projects.filterKeys { it != id || old?.archived != null } else k.projects + (id to (old ?: SentProject(title, now())).copy(title = title, synced = if (done) now() else old?.synced)))
            }
            // Only a look that finds nothing left to do counts as finished.
            if (!moved && !again) return SyncResult(questions, toServer, toPhone, up, down, notes.toList())
        }
        throw IOException("This project kept changing while it was being synced. Nothing was lost. Sync it again in a moment.")
    }

    /** Sends the files that the server does not have, and remembers which is which. */
    private fun files(items: List<Synced>, b: RemoteBundle, book: SyncBook): Int {
        val known = book.files.associateBy { it.phone }; val need = LinkedHashMap<String, RemoteFile>()
        val all = items.flatMap { it.files }.distinct(); var n = 0
        for (f in all) {
            val size = here.alone { it.sizeOf(f) } ?: continue; val k = known[f]
            if (k != null && k.size == size && b.files[k.server] == RemoteFile(k.size, k.sha256)) continue
            show("Checking photos and files", all.size.toLong(), (n++).toLong())
            need[f] = if (k != null && k.size == size) RemoteFile(k.size, k.sha256) else here.alone { v -> v.sum(f) } ?: continue
        }
        if (need.isEmpty()) return 0
        val have = there.have(need.values.toSet()); var sent = 0; val total = need.values.filter { it.sha256 !in have }.sumOf { it.size }; var before = 0L; val links = mutableListOf<FileLink>()
        try { for ((f, x) in need) {
            val at = have[x.sha256] ?: there.upload(f.substringAfterLast('/'), x, { from -> (here.alone { it.openFile(f) } ?: throw IOException("$f is no longer in the vault.")).also { skip(it, from) } }) { show("Sending photos and files", total, before + it) }.also { before += x.size; sent++ }
            links += FileLink(f, at, x.size, x.sha256)
        } } finally { if (links.isNotEmpty()) { val mine = links.map { it.phone }.toSet(); note { k -> k.copy(files = k.files.filter { it.phone !in mine } + links) } } }
        return sent
    }
    private fun skip(i: InputStream, n: Long) { var left = n; val b = ByteArray(65536); while (left > 0) { val r = i.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (r < 0) throw IOException("The file became shorter while it was being sent."); left -= r } }

    /** Fetches files, checks each against the server's checksum, and says what each is called here. */
    private fun fetch(items: List<Synced>, b: RemoteBundle, known: Map<String, List<String>>, notes: MutableSet<String>): Pair<Map<String, String>, Int> {
        val names = HashMap<String, String>(); val need = LinkedHashMap<String, RemoteFile>()
        for (s in items) for (f in s.files) {
            val local = known[f]?.firstOrNull { p -> here.alone { it.sizeOf(p) } != null }
            val x = b.files[f]
            if (local != null) names[f] = local else if (x != null) need[f] = x else if (f in b.files && f in s.list("attachments")) notes += "${f.substringAfterLast('/')} is missing on the server."
        }
        if (need.isEmpty()) return names to 0
        val total = need.values.sumOf { it.size }; var before = 0L; val room = here.space
        if (room < total + 100_000_000) throw IOException("There is not enough free space on this phone for ${total / 1_000_000} MB of photos and files. Nothing was removed.")
        for ((f, x) in need) {
            val t = here.temp(x.sha256)
            try {
                there.download(f, x.size) { from, content -> java.io.RandomAccessFile(t, "rw").use { o -> o.setLength(from); o.seek(from); val buf = ByteArray(65536); var n = from; while (true) { val r = content.read(buf); if (r < 0) break; o.write(buf, 0, r); n += r; show("Fetching photos and files", total, before + n) } } }
                val d = java.security.MessageDigest.getInstance("SHA-256"); t.inputStream().use { i -> val buf = ByteArray(65536); while (true) { val r = i.read(buf); if (r < 0) break; d.update(buf, 0, r) } }
                if (t.length() != x.size || d.digest().hex() != x.sha256) throw IOException("${f.substringAfterLast('/')} did not arrive as it was sent. Sync again.")
                val p = here.alone { v -> val same = f.takeIf { v.sizeOf(it) == x.size && v.sum(it) == x }; (same ?: t.inputStream().use { v.attach(f.substringAfterLast('/'), it) }).also { p -> v.change(shelf) { k -> k.copy(files = k.files.filter { it.phone != p } + FileLink(p, f, x.size, x.sha256)) } } }
                names[f] = p; before += x.size
            } finally { t.delete() }
        }
        return names to need.size
    }

    // ---- archive ----

    /**
     * Moves a project off the phone. It is synced first, then every item and file on the server is read again and compared with the
     * phone's, and only then is anything removed here. Equipment, inventory, locations and network devices stay, and so does
     * whatever another item on the phone still uses.
     */
    fun archive(id: String, answers: Map<String, Keep> = emptyMap()): SyncResult {
        val r = project(id, answers); if (r.questions.isNotEmpty()) return r
        val look = Look(here.scan()); if (look.problems.isNotEmpty()) throw VaultException("${look.problems.size} ${if (look.problems.size == 1) "file" else "files"} in your vault cannot be read, and may still need these photos. Look at Files to check on the Vault page first. Nothing was removed.")
        val mine = bundle(look.all.values, id); val book = book(); if (look.all[id]?.trashed != false) throw ServerSays("This project is no longer on the phone.", 404)
        show("Checking every file on the server", 0, 0)
        val b = there.bundle(id, mine, fresh = true); val remote = b.items.mapNotNull(Synced::of).associateBy { it.id }
        val leave = leaving(look, mine)
        fun differs(why: String): Nothing = throw IOException("$why Nothing was removed from the phone. Sync the project, then try again.")
        val links = book.files.associateBy { it.phone }
        for (i in leave) { val l = look.all.getValue(i).rename { links[it]?.server ?: it }; val o = remote[i]; val was = book.items[i]
            if (o == null || o.trashed || !(o.body == l.body || was != null && was.phone == l.body && (was.server ?: was.phone) == o.body)) differs("“${l.title}” on the server is not the same as here.") }
        val stay = look.all.filterKeys { it !in leave }.values.flatMap { it.files }.toSet() + here.alone { it.revisionFiles(leave) }
        val files = leave.flatMap { look.all.getValue(it).files }.distinct(); val out = LinkedHashMap<String, String>(); var bytes = 0L
        files.forEachIndexed { n, f ->
            show("Comparing photos and files", files.size.toLong(), n.toLong())
            val x = here.alone { it.sum(f) } ?: return@forEachIndexed; val k = links[f]
            if (k == null || b.files[k.server] != x) differs("${f.substringAfterLast('/')} on the server is not the same as here.")
            if (f !in stay) { out[f] = x.sha256; bytes += x.size }
        }
        // Marked as archived on the server first. If that fails, nothing has happened here.
        val p = remote.getValue(id); val status = status(p)
        if (status != "archived") { val s = with(p, "archived"); val a = there.push(listOf(s.send(p.created) to p.revision)).single(); if (a.item == null) differs("The project changed on the server just now.") }
        here.alone { v ->
            // Anything changed on the phone since the comparison stays.
            v.change(shelf) { k -> k.copy(projects = k.projects - leave.filter { it != id }.toSet() + (id to (k.projects[id] ?: SentProject(p.title, now())).copy(title = p.title, synced = now(),
                archived = Archived(now(), if (status == "archived") "" else status, leave.toList(), files.size, bytes, Going(leave.associate { look.path(it)!! to look.sha(it)!! }, out))))) }
            finish(v, shelf)
        }
        return r
    }
    private fun status(s: Synced) = (s.body["fields"] as? JsonObject)?.get("status")?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun with(s: Synced, status: String): Synced { val f = (s.body["fields"] as? JsonObject).orEmpty(); return s.with(JsonObject(s.body + ("fields" to JsonObject(if (status.isEmpty()) f - "status" else f + ("status" to JsonPrimitive(status)))))) }

    /** Fetches a project from the server, whether it was archived from here or made on the computer. */
    fun bringBack(id: String, answers: Map<String, Keep> = emptyMap()): SyncResult {
        val a = book().projects[id]?.archived
        if (a != null) {
            val b = there.bundle(id, emptyList()); val p = b.items.mapNotNull(Synced::of).firstOrNull { it.id == id } ?: throw ServerSays("This project is not on the server any more.", 404)
            if (status(p) == "archived") there.push(listOf(with(p, a.status.ifEmpty { "active" }).send(p.created) to p.revision)).single().let { if (it.item == null) throw IOException("The project changed on the server just now. Try again.") }
        }
        val r = project(id, answers, bringing = true)
        if (r.questions.isEmpty()) note { k -> k.copy(projects = k.projects + (id to k.projects.getValue(id).copy(archived = null))) }
        return r
    }

    companion object {
        private const val PASSES = 6
        private val STAYS = setOf("equipment", "item", "place", "device")

        /** The same rule as on the server: the project and its parts, what is linked to any of them, and the places those things are in. */
        fun bundle(items: Collection<Synced>, id: String): Set<String> {
            val live = items.filter { !it.trashed }.associateBy { it.id }; val out = LinkedHashSet<String>()
            fun grow(p: String) { if (out.add(p)) live.values.filter { it.kind == "project" && it.parent == p }.forEach { grow(it.id) } }
            if (live[id]?.kind != "project") return out
            grow(id); val parts = out.toList()
            for (p in parts) live.getValue(p).list("links").filterTo(out) { l -> live[l]?.let { it.kind != "project" } == true }
            live.values.filter { i -> i.kind != "project" && i.list("links").any { it in parts } }.mapTo(out) { it.id }
            for (i in out.toList()) if (live.getValue(i).kind != "project") { var at = live[live.getValue(i).parent]; while (at != null && out.add(at.id)) at = live[at.parent] }
            return out
        }
        /** What leaves the phone with an archived project. */
        private fun leaving(look: Look, mine: Set<String>): Set<String> {
            val live = look.all.values.filter { !it.trashed }
            return mine.filter { i -> val s = look.all.getValue(i); s.kind !in STAYS && (s.kind == "project" || live.none { o -> o.id !in mine && (o.id in s.list("links") || i in o.list("links")) }) }.toSet()
        }

        /** Removes what an archived project left behind, also after being cut short. Each file goes only if it is still exactly what was compared. */
        fun finish(v: Vault, shelf: ListFile<SyncBook>): Boolean {
            val book = v.list(shelf); val all = book.projects.filterValues { it.archived?.going != null }; if (all.isEmpty()) return false
            for ((_, p) in all) { val g = p.archived!!.going!!; for ((f, sum) in g.items + g.files) if (v.sum(f)?.sha256 == sum) v.dropFile(f) }
            val left = all.values.flatMap { it.archived!!.going!!.items.keys + it.archived.going!!.files.keys }.filter { v.sizeOf(it) != null }.toSet(); val out = all.values.flatMap { it.archived!!.members }.toSet(); val files = all.values.flatMap { it.archived!!.going!!.files.keys }.toSet() - left
            v.change(shelf) { k -> k.copy(items = k.items - out, files = k.files.filter { it.phone !in files }, projects = k.projects.mapValues { (_, p) -> if (p.archived?.going == null) p else p.copy(archived = p.archived.copy(going = null)) }) }
            return true
        }
        /** Every server's shelf in this vault, for finishing what was cut short. */
        fun finishAll(v: Vault): Boolean = v.shelves().map { finish(v, SyncBook.file(it)) }.any { it }
    }
}
