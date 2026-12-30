package app.everkit.core

import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate

/** Runs against the real EverKit Web when EVERKIT_WEB says where it is, because agreeing with it is the whole point. */
class SyncTest {
    @get:Rule val tmp = TemporaryFolder()
    private val web = System.getenv("EVERKIT_WEB")
    private var proc: Process? = null; private val port = 21000 + (System.nanoTime() % 3000).toInt(); private val at = "http://127.0.0.1:$port"; private var jar = ""
    private lateinit var v: Vault; private lateinit var root: File; private lateinit var server: String; private lateinit var key: String
    private fun data() = File(tmp.root, "data")
    private fun start() { proc = ProcessBuilder("node", "$web/server/server.mjs").redirectError(ProcessBuilder.Redirect.INHERIT).apply { environment() += mapOf("DATA_DIR" to data().path, "PORT" to "$port", "KEEP_ROOT" to "1") }.start(); proc!!.inputStream.bufferedReader().readLine() }
    /** The computer, signed in. */
    private fun pc(m: String, p: String, b: JsonElement = JsonObject(emptyMap())): JsonObject {
        val c = java.net.URL("$at/api/$p").openConnection() as java.net.HttpURLConnection; c.requestMethod = m; c.setRequestProperty("X-EverKit", "1"); c.setRequestProperty("Cookie", jar)
        if (m != "GET") { c.doOutput = true; c.outputStream.use { it.write(b.toString().toByteArray()) } }
        c.getHeaderField("Set-Cookie")?.let { jar = it.substringBefore(';') }; assertEquals("$m $p", 200, c.responseCode); return Json.parseToJsonElement(c.inputStream.use { it.readBytes() }.decodeToString()).jsonObject
    }
    private fun pcItem(id: String) = pc("GET", "state").getValue("items").jsonArray.map { it.jsonObject }.firstOrNull { it.s("id") == id }
    private fun pcSave(id: String, vararg to: Pair<String, JsonElement>) = pc("PUT", "items/$id", JsonObject(pcItem(id)!! + to)).getValue("items").jsonArray[0].jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun j(s: String) = JsonPrimitive(s); private fun J(s: String) = Json.parseToJsonElement(s)

    /** Drops the line, or fails, when told to. */
    private class Flaky(val real: Remote) : Remote by real { var pushes = 99; var uploads = 99
        override fun push(items: List<Pair<JsonObject, Int?>>) = if (pushes-- <= 0) throw IOException("dropped") else real.push(items)
        override fun upload(name: String, file: RemoteFile, open: (Long) -> InputStream, sent: (Long) -> Unit) = if (uploads-- <= 0) throw IOException("dropped") else real.upload(name, file, open, sent) }
    private inner class Here : SyncVault { override val space = 1L shl 40; override fun scan() = v.scan(); override fun <T> alone(block: (Vault) -> T) = block(v); override fun temp(name: String) = File(tmp.root, "t-$name") }
    private fun link() = ServerLink(at, key, Online.Line())
    private fun run(there: Remote = link()) = SyncRun(Here(), there, server) { _, _, _ -> }

    @Before fun up() {
        Assume.assumeTrue(web != null); start(); pc("POST", "setup", J("""{"password":"a good password"}""")); val code = pc("POST", "phones").s("code")!!
        val (h, k) = ServerLink(ServerLink.address("127.0.0.1:$port"), null, Online.Line()).pair(code, "Test"); server = h.vault; key = k
        root = tmp.newFolder("vault"); v = Vault.create(FileStorage(root), "test")
    }
    @After fun down() { proc?.destroyForcibly()?.waitFor() }

    private val zero = Instant.EPOCH
    private fun rec(kind: Kind, t: String, links: List<String> = emptyList(), parent: String? = null, fields: Map<String, String> = emptyMap(), files: List<String> = emptyList(), log: List<LogLine> = emptyList()) = v.createRecord(Record("", kind, t, links = links, parent = parent, fields = fields, attachments = files, log = log, created = zero, updated = zero))
    private fun task(t: String, link: String) = v.createTask(Task("", t, links = listOf(link), created = zero, updated = zero, steps = listOf(TaskStep("Measure"), TaskStep("Cut", true)), allocated = LocalDate.parse("2026-12-01")))
    private fun photo(name: String, seed: Int, size: Int = 200_000) = v.attach(name, kotlin.random.Random(seed).nextBytes(size).inputStream())
    private fun mine(id: String) = v.scan().run { records.firstOrNull { it.record.id == id }?.record }
    private fun myTask(id: String) = v.scan().tasks.firstOrNull { it.task.id == id }
    private fun myNote(id: String) = v.scan().notes.firstOrNull { it.note.id == id }
    private fun SyncResult.none() = also { assertEquals(emptyList<Question>(), it.questions); assertEquals(emptyList<String>(), it.notes) }
    private fun still(id: String) = run().project(id).none().run { assertEquals("a second sync has nothing to do", listOf(0, 0, 0, 0), listOf(toServer, toPhone, filesUp, filesDown)) }

    private class Van(val p: String, val t: String, val n: String, val drill: String, val pic: String, val notePic: String)
    private fun van(): Van {
        val shed = rec(Kind.PLACE, "Shed").record.id; val drill = rec(Kind.EQUIPMENT, "Drill", parent = shed, files = listOf(photo("drill.jpg", 9))).record.id; val pic = photo("fit (1).jpg", 1); val np = photo("wiring plan.jpg", 2)
        val p = rec(Kind.PROJECT, "Van \"Bessie\" 🚐", listOf(drill), fields = mapOf("status" to "active", "budget" to "1200.00", "goal" to "one\ntwo\nthree"), files = listOf(pic), log = listOf(LogLine(LocalDate.parse("2026-12-20"), LogKind.COST, "Bolts", 450))).record.id
        val n = v.createNote("Wiring: 12V / fuse?", "See ![](Attachments/wiring%20plan.jpg)\nend", listOf("12v"), links = listOf(p), dir = "Notes/Van"); rec(Kind.PROJECT, "Boat, not sent", listOf(drill)); v.createNote("Diary", "not sent")
        return Van(p, task("Crimp lugs", p).task.id, n.note.id, drill, pic, np)
    }

    @Test fun `a project goes over whole, changes come back, and nothing else leaves the phone`() {
        val x = van(); val r = run().project(x.p).none(); assertEquals(5, r.toServer); assertEquals(3, r.filesUp); still(x.p)
        assertEquals(5, pc("GET", "state").getValue("items").jsonArray.size); assertTrue(root.walk().filter { it.isFile && it.extension != "json" }.none { key in it.readText() })
        assertEquals("the server can use a different name for a file", "Attachments/fit (1).jpg", pcItem(x.p)!!.getValue("attachments").jsonArray[0].jsonPrimitive.content)
        // On the computer: progress, a cost, a ticked step, a new to-do. On the phone meanwhile: a photo and another cost.
        val now = pcItem(x.p)!!; pcSave(x.p, "log" to JsonArray(now.getValue("log").jsonArray + J("""{"date":"2026-12-30","kind":"cost","text":"Paint","amount":"30"}""")), "fields" to JsonObject(now.getValue("fields").jsonObject + ("goal" to j("one\ntwo\nthree changed on the computer"))))
        pcSave(x.t, "steps" to J("""[{"text":"Measure","done":true},{"text":"Cut","done":true}]""")); val new = pc("POST", "items", J("""{"kind":"task","title":"From the computer","due":"2027-01-05","links":["${x.p}"]}""")).getValue("items").jsonArray[0].jsonObject.s("id")!!
        val f = v.scan().records.first { it.record.id == x.p }; v.saveRecord(f, f.record.copy(attachments = f.record.attachments + photo("door.jpg", 3), log = f.record.log + LogLine(LocalDate.parse("2026-12-29"), LogKind.COST, "Screws", 275), fields = f.record.fields + ("goal" to "one, from the phone\ntwo\nthree")))
        val s = run().project(x.p).none(); assertEquals(1, s.filesUp); still(x.p)
        val m = mine(x.p)!!; assertEquals(listOf(450L, 275L, 3000L).toSet(), m.log.map { it.amount }.toSet()); assertEquals("one, from the phone\ntwo\nthree changed on the computer", m.fields["goal"]); assertEquals(2, m.attachments.size); assertEquals(2, pcItem(x.p)!!.getValue("attachments").jsonArray.size); assertEquals(3, pcItem(x.p)!!.getValue("log").jsonArray.size)
        assertEquals(listOf(true, true), myTask(x.t)!!.task.steps.map { it.done }); assertEquals(LocalDate.parse("2026-12-01"), myTask(x.t)!!.task.allocated); assertEquals(LocalDate.parse("2027-01-05"), myTask(new)!!.task.due)
    }
    @Test fun `the same thing changed twice is asked about, and each answer does what it says`() {
        val x = van(); run().project(x.p)
        for (keep in Keep.entries) {
            val want = when (keep) { Keep.PHONE -> "phone $keep"; Keep.SERVER -> "computer $keep"; Keep.BOTH -> "phone $keep\n\ncomputer $keep" }
            val n = myNote(x.n)!!; v.saveNote(n, "$keep", "phone $keep", n.note.tags); pcSave(x.n, "body" to j("computer $keep"))
            val t = myTask(x.t)!!; v.saveTask(t, t.task.copy(priority = if (keep == Keep.BOTH) Priority.LOW else Priority.HIGH))
            val r = run().project(x.p); assertEquals("only the one question", listOf("Text"), r.questions.map { it.what }); assertEquals("phone $keep" to "computer $keep", r.questions[0].run { phone to server }); assertEquals("phone $keep", myNote(x.n)!!.note.body); assertEquals("the rest goes ahead", myTask(x.t)!!.task.priority.name.lowercase(), pcItem(x.t)!!.s("priority"))
            run().project(x.p, mapOf(r.questions[0].key to keep)).none(); assertEquals(want, myNote(x.n)!!.note.body); assertEquals(want, pcItem(x.n)!!.s("body")); assertEquals("$keep", pcItem(x.n)!!.s("title")); still(x.p)
        }
        assertTrue("what was replaced is in the history", v.revisions(x.n).any { it.note.body == "phone SERVER" })
    }
    @Test fun `a deletion is never passed on without asking`() {
        val x = van(); run().project(x.p)
        pc("DELETE", "items/${x.t}"); var q = run().project(x.p).questions.single(); assertEquals("Deleted on the computer", q.what); assertNull(myTask(x.t)!!.task.trashedAt)
        run().project(x.p, mapOf(q.key to Keep.PHONE)).none(); assertNull(pcItem(x.t)!!.s("trashed")); still(x.p)
        pc("DELETE", "items/${x.t}"); q = run().project(x.p).questions.single(); run().project(x.p, mapOf(q.key to Keep.SERVER)).none(); assertNotNull(myTask(x.t)!!.task.trashedAt); still(x.p)
        v.trash(myNote(x.n)!!); q = run().project(x.p).questions.single(); assertEquals("Deleted on the phone", q.what); assertNull(pcItem(x.n)!!.s("trashed")); run().project(x.p, mapOf(q.key to Keep.SERVER)).none(); assertFalse(myNote(x.n)!!.inTrash); assertTrue(myNote(x.n)!!.path, myNote(x.n)!!.path.startsWith("Notes/Van/")); still(x.p)
        v.deleteForever(v.trash(myNote(x.n)!!)); q = run().project(x.p).questions.single(); run().project(x.p, mapOf(q.key to Keep.PHONE)).none(); assertNotNull(pcItem(x.n)!!.s("trashed")); assertNull(myNote(x.n)); still(x.p)
    }
    @Test fun `a restore on the server never undoes newer work on the phone quietly`() {
        val x = van(); run().project(x.p); val b = pc("POST", "backups").s("name"); val n = myNote(x.n)!!; v.saveNote(n, n.note.title, "newer", n.note.tags); run().project(x.p); assertEquals("newer", pcItem(x.n)!!.s("body"))
        pc("POST", "backups/$b/restore"); val r = run().project(x.p); assertEquals(listOf("Text"), r.questions.map { it.what }); assertEquals("newer", myNote(x.n)!!.note.body); run().project(x.p, mapOf(r.questions[0].key to Keep.PHONE)).none(); assertEquals("newer", pcItem(x.n)!!.s("body"))
    }
    @Test fun `a line that drops at any point leaves both sides whole, and the next sync finishes`() {
        val x = van(); for (up in 0..2) assertThrows(IOException::class.java) { run(Flaky(link()).apply { uploads = if (up == 0) 0 else 1 }).project(x.p) }; assertNull(pcItem(x.p))
        assertThrows(IOException::class.java) { run(Flaky(link()).apply { pushes = 0 }).project(x.p) }; assertNull(pcItem(x.p)); assertNotNull(mine(x.p)); val r = run().project(x.p).none(); assertEquals("nothing is sent twice", 0, r.filesUp); assertEquals(3, File(data(), "vault/Attachments").list()!!.size); still(x.p)
        // Files with the same name and different content on each side
        val f = v.scan().records.first { it.record.id == x.p }; v.saveRecord(f, f.record.copy(attachments = f.record.attachments + photo("same.jpg", 50))); File(data(), "vault/Attachments/same.jpg").writeBytes(byteArrayOf(1, 2, 3)); pcSave(x.p, "attachments" to JsonArray(pcItem(x.p)!!.getValue("attachments").jsonArray + j("Attachments/same.jpg")))
        run().project(x.p).none(); val a = mine(x.p)!!.attachments; assertEquals(3, a.size); assertEquals(3, a.map { v.sum(it) }.toSet().size); assertEquals(3L, a.minOf { v.sum(it)!!.size }); still(x.p)
    }
    @Test fun `archiving checks everything, frees the space, and comes back the same`() {
        val x = van(); val other = rec(Kind.PROJECT, "Uses the note", listOf(x.n)).record.id; val lone = v.createNote("Only here", "![](${x.pic.replace(" ", "%20").replace("(", "%28").replace(")", "%29")})", links = listOf(x.p)); run().project(x.p); val before = mine(x.p)!!
        for (n in File(data(), "vault/Attachments").listFiles()!!) n.setLastModified(1_700_000_000_000); run().project(x.p)
        // A photo that went bad on the server stops it.
        val f = File(data(), "vault/${x.pic}"); val good = f.readBytes(); f.writeBytes(good.copyOf().also { it[5]++ }); f.setLastModified(1_700_000_000_000); assertThrows(IOException::class.java) { run().archive(x.p) }; assertNotNull(mine(x.p)); assertNotNull(v.sizeOf(x.pic)); f.writeBytes(good); f.setLastModified(1_700_000_000_000)
        // So does a line that drops when it is marked.
        assertThrows(IOException::class.java) { run(Flaky(link()).apply { pushes = 0 }).archive(x.p) }; assertNotNull(mine(x.p))
        run().archive(x.p).none(); assertNull(mine(x.p)); assertNull(myTask(x.t)); assertNull(myNote(lone.note.id)); assertNull("the photo is gone from the phone", v.sizeOf(x.pic)); assertNotNull("another project uses this note", myNote(x.n)); assertNotNull(v.sizeOf(x.notePic)); assertNotNull(mine(x.drill)); assertNotNull(mine(other))
        val shelf = SyncBook.file(server); val a = v.list(shelf).projects.getValue(x.p).archived!!; assertEquals("active", a.status); assertNull(a.going); assertTrue(a.bytes >= 200_000); assertEquals("archived", pcItem(x.p)!!.getValue("fields").jsonObject.s("status")); assertTrue(v.scan().problems.isEmpty())
        // Another project that shares the drill can sync without pulling the archived one back.
        run().project(other).none(); assertNull(mine(x.p)); still(other); pcSave(x.t, "title" to j("Renamed while archived"))
        run().bringBack(x.p).none(); val back = mine(x.p)!!; assertEquals(before.copy(revision = 0, updated = zero, attachments = emptyList()), back.copy(revision = 0, updated = zero, attachments = emptyList())); assertEquals(RemoteFile(200_000, sha256(good)), v.sum(back.attachments.single())); assertEquals("Renamed while archived", myTask(x.t)!!.task.title); assertNotNull(myNote(lone.note.id)); assertNull(v.list(shelf).projects.getValue(x.p).archived); still(x.p)
        // The phone stops halfway through removing. The next opening finishes it, but leaves alone what was changed since.
        run().archive(x.p).none(); run().bringBack(x.p).none(); val p = v.scan().records.first { it.record.id == x.p }; val t = myTask(x.t)!!; v.change(shelf) { k -> k.copy(projects = k.projects + (x.p to k.projects.getValue(x.p).copy(archived = Archived("", "active", listOf(x.p, x.t), 0, 0, Going(mapOf(p.path to p.sha, t.path to t.sha), emptyMap()))))) }
        v.saveTask(t, t.task.copy(title = "Edited since")); v = Vault.open(FileStorage(root)).first; assertTrue(SyncRun.finishAll(v)); assertNull(mine(x.p)); assertEquals("Edited since", myTask(x.t)!!.task.title); assertFalse(SyncRun.finishAll(v))
    }
    @Test fun `a project made on the computer can be fetched, and a backup arrives as sent`() {
        val p = pc("POST", "items", J("""{"kind":"project","title":"Made there","fields":{"status":"active","start":"2027-01-01","budget":"5"},"custom":[{"label":"Colour","value":"Red"}],"cards":[{"title":"Code","text":"1234"}]}""")).getValue("items").jsonArray[0].jsonObject.s("id")!!; pc("POST", "items", J("""{"kind":"note","title":"n","body":"b","folder":"Plans/Old","links":["$p"]}"""))
        assertEquals(listOf("Made there"), link().projects().second.map { it.title }); run().bringBack(p).none(); assertEquals("2027-01-01", mine(p)!!.fields["start"]); assertEquals(listOf("Colour" to "Red"), mine(p)!!.custom); assertTrue(v.scan().notes.any { it.path == "Notes/Plans/Old/n.md" }); still(p)
        link().backup(1000) { v.backup(it, passphrase = "four unrelated words".toCharArray()) }; val f = File(data(), "phone-backups").walk().single { it.extension == "everkit" }; assertTrue(Backup.check(f.inputStream(), "four unrelated words".toCharArray()).files.isNotEmpty())
        assertThrows(IOException::class.java) { link().backup(1000) { it.write(ByteArray(100_000)); throw IOException("dropped") } }; Thread.sleep(500); assertEquals(1, File(data(), "phone-backups").walk().count { it.extension == "everkit" || it.extension == "part" })
    }
    @Test fun `only an address at home, in Tailscale or with https is used`() {
        assertEquals("http://100.101.1.2:8095", ServerLink.address(" 100.101.1.2:8095/#/settings")); assertEquals("https://nas.tail1.ts.net", ServerLink.address("https://nas.tail1.ts.net/"))
        assertTrue(assertThrows(InputError::class.java) { ServerLink("http://8.8.8.8:80", "k", Online.Line()).hello() }.message!!.contains("not encrypted")); assertTrue(assertThrows(ServerSays::class.java) { ServerLink(at, "x".repeat(43), Online.Line()).hello() }.message!!.contains("not connected"))
    }
}
