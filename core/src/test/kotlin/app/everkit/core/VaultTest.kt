package app.everkit.core

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Fails after a set number of changes, half-writing the file it dies on, as a power cut would. */
class DyingStorage(private val inner: VaultStorage, var budget: Int) : VaultStorage by inner {
    private fun spend(): Boolean { if (budget < 0) throw IOException("dead"); return budget-- == 0 }
    override fun write(path: String, bytes: ByteArray) {
        if (spend()) { inner.write(path, bytes.copyOf(bytes.size / 2)); throw IOException("power cut") }
        inner.write(path, bytes)
    }
    override fun write(path: String, from: java.io.InputStream): Long = throw IOException("not used")
    override fun delete(path: String) { if (spend()) throw IOException("power cut"); inner.delete(path) }
}

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dir: File
    @Before fun setup() { dir = tmp.newFolder("vault") }
    private fun st(d: File = dir) = FileStorage(d)
    private fun reopen(d: File = dir) = Vault.open(st(d)).first
    private fun Vault.live() = scan().notes.filter { !it.inTrash }

    @Test fun `note survives restart and a copied folder`() {
        val v = Vault.create(st(), "t")
        val body = "Line one\n\n---\ntitle: not a header\n  spaces  \r\nπ 日本 🎉"
        val a = v.createNote("Pump: 12/24 V?", body, listOf("workshop", "a \"quoted\" tag"))
        assertEquals(a.note, reopen().live().single().note)
        assertTrue(v.prepareForCopy().ok)
        val copy = File(tmp.root, "phone2/EverKit"); dir.copyRecursively(copy)
        val v2 = reopen(copy)
        assertEquals(a.note, v2.live().single().note)
        assertEquals(v.manifest.id, v2.manifest.id)
        assertTrue(v2.verifyCopy()!!.ok)
    }

    @Test fun `partial copy is reported`() {
        val v = Vault.create(st(), "t")
        val a = v.createNote("A", "1"); val b = v.createNote("B", "2"); v.prepareForCopy()
        val copy = File(tmp.root, "c"); dir.copyRecursively(copy)
        File(copy, a.path).delete(); File(copy, b.path).writeText("")
        val r = reopen(copy).verifyCopy()!!
        assertEquals(listOf(a.path), r.missing); assertEquals(listOf(b.path), r.changed)
    }

    @Test fun `editing ends the checkpoint`() {
        val v = Vault.create(st(), "t"); v.createNote("A", "1"); v.prepareForCopy(); v.createNote("B", "2")
        assertNull(v.verifyCopy())
    }

    /** Cuts the power at every possible step of every kind of change. */
    @Test fun `power cut at any step never loses a note`() {
        val changes: Map<String, (Vault, NoteFile) -> Unit> = mapOf(
            "edit" to { v, n -> v.saveNote(n, "Old", "new body", emptyList()) },
            "rename" to { v, n -> v.saveNote(n, "New", "new body", emptyList()) },
            "trash" to { v, n -> v.trash(n) },
        )
        for ((name, change) in changes) {
            var step = 0
            while (true) {
                val d = tmp.newFolder("$name$step")
                val n = Vault.create(st(d), "t").createNote("Old", "old body")
                val dying = DyingStorage(st(d), step)
                val finished = runCatching { change(Vault.open(dying).first, n) }.isSuccess
                val v = reopen(d)
                val s = v.scan()
                assertTrue("$name step $step problems ${s.problems}", s.problems.isEmpty())
                assertEquals("$name step $step: ${s.notes.map { it.path }}", 1, s.notes.size)
                assertTrue(s.notes.single().note.body in setOf("old body", "new body"))
                assertEquals(n.note.id, s.notes.single().note.id)
                assertTrue(File(d, Vault.JOURNAL).list()!!.isEmpty())
                if (finished) { assertTrue("$name only had $step steps", step >= 3); break }
                step++
            }
        }
    }

    @Test fun `recovery keeps content it does not recognise`() {
        val n = Vault.create(st(), "t").createNote("Old", "old body")
        // Dies while writing the real file, after the revision commit and the journal entry.
        for (step in 0..9) {
            val d = tmp.newFolder("r$step"); dir.copyRecursively(d, overwrite = true)
            if (runCatching { Vault.open(DyingStorage(st(d), step)).first.saveNote(n, "Old", "new", emptyList()) }.isSuccess) break
            val f = File(d, n.path)
            if (f.readText().length in 1 until n.size.toInt()) {
                f.writeText("typed on my PC")
                val (_, rec) = Vault.open(st(d))
                assertEquals("typed on my PC", File(d, rec.setAside.single()).readText())
                return
            }
        }
        fail("never reached the half-written state")
    }

    @Test fun `outside edit is never overwritten`() {
        val v = Vault.create(st(), "t"); val n = v.createNote("A", "mine")
        File(dir, n.path).appendText(" plus PC edit")
        val s = v.saveNote(n, "A", "phone edit", emptyList())
        assertEquals(n.path, s.conflictPath)
        assertEquals(setOf("mine plus PC edit", "phone edit"), v.live().map { it.note.body }.toSet())
        assertEquals(2, v.live().map { it.note.id }.toSet().size)
        assertThrows(VaultException::class.java) { v.trash(n) }
    }

    @Test fun `file deleted outside is saved again`() {
        val v = Vault.create(st(), "t"); val n = v.createNote("A", "x"); File(dir, n.path).delete()
        v.saveNote(n, "A", "y", emptyList()); assertEquals("y", v.live().single().note.body)
    }

    @Test fun `hand-made and duplicated files are found and left alone`() {
        val v = Vault.create(st(), "t"); val n = v.createNote("A", "x")
        File(dir, "Notes/Work").mkdirs()
        val foreign = File(dir, "Notes/Work/shed.md").apply { writeText("---\ntitle: 'Shed'\naliases: [hut]\n---\nPaint it") }
        File(dir, n.path).copyTo(File(dir, "Notes/A copy.md"))
        File(dir, "Notes/bin.md").writeBytes(byteArrayOf(-1, -2, 0))
        val before = foreign.readText()
        val s = v.scan()
        assertEquals(before, foreign.readText())
        assertEquals("Notes/bin.md", s.problems.single().path)
        assertEquals(3, s.notes.map { it.note.id }.toSet().size)
        val shed = s.notes.single { it.note.title == "Shed" }
        assertEquals(s.notes.map { it.note.id }.sorted(), reopen().scan().notes.map { it.note.id }.sorted())
        v.saveNote(shed, "Shed", "Painted", emptyList())
        val text = foreign.readText()
        assertTrue(text, "aliases: [hut]" in text && text.split("title:").size == 2)
        assertEquals("Painted", reopen().live().single { it.note.title == "Shed" }.note.body)
    }

    @Test fun `trash restore delete and revisions`() {
        val v = Vault.create(st(), "t"); var n = v.createNote("A", "1")
        assertThrows(VaultException::class.java) { v.deleteForever(n) }
        repeat(25) { n = v.saveNote(n, "A", "v$it", emptyList()).file }
        assertEquals(Vault.MAX_REVISIONS, v.revisions(n.note.id).size)
        assertEquals("v23", v.revisions(n.note.id).first().note.body)
        val t = v.trash(n); assertTrue(v.live().isEmpty())
        val other = v.createNote("A", "newer"); val r = v.restore(t)
        assertNotEquals(other.path, r.path); assertNull(r.note.trashedAt)
        v.deleteForever(v.trash(r)); assertEquals("newer", v.scan().notes.single().note.body)
        assertTrue(v.revisions(r.note.id).isEmpty())
    }

    @Test fun `creating never touches a folder with things in it`() {
        File(dir, "photo.jpg").writeText("x")
        assertThrows(VaultException::class.java) { Vault.create(st(), "t") }
        assertEquals(Vault.Companion.Found.CanCreate("EverKit"), Vault.inspect(st()))
        Vault.create(SubStorage(st(), "EverKit"), "t")
        assertEquals(Vault.Companion.Found.Existing("EverKit"), Vault.inspect(st()))
        assertEquals("x", File(dir, "photo.jpg").readText())
        val d2 = tmp.newFolder("busy"); File(d2, "EverKit").mkdir(); File(d2, "EverKit/mine.txt").writeText("x")
        assertThrows(VaultException::class.java) { Vault.inspect(st(d2)) }
    }

    @Test fun `newer or damaged vault is refused unchanged`() {
        Vault.create(st(), "t"); val m = File(dir, Vault.MANIFEST)
        val good = m.readText()
        for (bad in listOf(good.replace("\"schema\": 1", "\"schema\": 99"), good.take(30), "{}")) {
            assertNotEquals(good, bad); m.writeText(bad)
            assertThrows(VaultException::class.java) { reopen() }; assertEquals(bad, m.readText())
        }
    }

    @Test fun `awkward titles become safe file names`() {
        val v = Vault.create(st(), "t")
        for (t in listOf("", "...", "../../etc", "CON", "a/b\\c:d", "日本".repeat(100), "🎉".repeat(80), "x\ny")) v.createNote(t, t)
        val got = reopen().live()
        assertEquals(8, got.size)
        assertTrue(got.all { it.path.count { c -> c == '/' } == 1 && it.note.title == it.note.body })
        assertThrows(IOException::class.java) { st().read("../x") }
    }

    @Test fun `case only rename keeps one file`() {
        val v = Vault.create(st(), "t"); val n = v.createNote("pump", "x")
        v.saveNote(n, "Pump", "x", emptyList()); assertEquals("Pump", v.live().single().note.title)
    }

    @Test fun `unfinished features are not visible or searchable`() {
        assertTrue(Capabilities.visible.all { it.working }); assertEquals("sensors", Capabilities.search("compass").single().id)
        assertEquals("vault.copy", Capabilities.search("backup").single().id)
        assertTrue(Capabilities.visible.all { it.help.isNotBlank() })
    }
}
