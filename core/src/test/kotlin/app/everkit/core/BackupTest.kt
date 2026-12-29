package app.everkit.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val pass get() = "correct horse battery".toCharArray()
    private val big = ByteArray(300_000) { (it * 31 % 251).toByte() }

    private fun sample(): Pair<Vault, File> {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t")
        val a = v.attach("photo.jpg", big.inputStream())
        v.saveNote(v.createNote("Shed 冷蔵庫", "blue", attachments = listOf(a)), "Shed 冷蔵庫", "green", emptyList())
        v.createTask(Task("", "Bins", created = Instant.EPOCH, updated = Instant.EPOCH))
        v.createRecord(Record("", Kind.PROJECT, "Van", created = Instant.EPOCH, updated = Instant.EPOCH))
        v.export("list", "csv", "a,b".toByteArray()); v.prepareForCopy()
        return v to dir
    }
    private fun Vault.pack(leaveOut: Set<Part> = emptySet(), p: CharArray? = null) = ByteArrayOutputStream().also { backup(it, leaveOut, p) }.toByteArray()
    private fun tree(d: File) = d.walk().filter { it.isFile }.associate { it.relativeTo(d).path to it.readBytes().toList() }
    private fun fails(says: String, block: () -> Unit) { val e = assertThrows(IOException::class.java, block); assertTrue(e.message, e.message!!.contains(says)) }

    @Test fun `plain and sealed backups come back exactly, and can be opened without EverKit if plain`() {
        val (v, dir) = sample()
        for (p in listOf(null, pass)) {
            val bytes = v.pack(p = p)
            assertEquals(p != null, Backup.isSealed(bytes.inputStream()))
            val info = Backup.check(bytes.inputStream(), p)
            assertEquals(1, info.count(Vault.NOTES)); assertEquals(1, info.count(Vault.ATTACHMENTS))
            val to = tmp.newFolder()
            val r = Backup.restore(bytes.inputStream(), p, info, FileStorage(to))
            assertEquals(tree(dir) - Vault.CHECKPOINT, tree(to))
            assertEquals("green", r.scan().notes.single().note.body); assertEquals(1, r.revisions(r.scan().notes.single().note.id).size)
        }
        val zip = File(tmp.root, "b.zip").apply { writeBytes(v.pack()) }
        ZipFile(zip).use { z -> assertArrayEquals(big, z.getInputStream(z.getEntry("Attachments/photo.jpg")).readBytes()) }
    }

    @Test fun `parts left out are reported and still in the vault`() {
        val (v, dir) = sample()
        val sizes = v.backupSizes()
        assertEquals(PartSize(1, big.size.toLong()), sizes[Part.ATTACHMENTS])
        val info = Backup.check(v.pack(setOf(Part.ATTACHMENTS, Part.EXPORTS)).inputStream(), null)
        assertEquals(listOf(Part.ATTACHMENTS, Part.EXPORTS), info.leftOut)
        assertEquals(0, info.count(Vault.ATTACHMENTS)); assertTrue(File(dir, "Attachments/photo.jpg").exists())
    }

    @Test fun `sealed backup shows nothing, and refuses a wrong passphrase, any change and any cut`() {
        val (v, _) = sample(); val b = v.pack(p = pass)
        assertFalse("Notes/" in String(b, Charsets.ISO_8859_1))
        fails("passphrase") { Backup.check(b.inputStream(), "wrong horse battery".toCharArray()) }
        for (i in listOf(20, 30, 40, b.size / 2, b.size - 1)) fails("passphrase") { Backup.check(b.clone().also { it[i] = (it[i] + 1).toByte() }.inputStream(), pass) }
        // 35 bytes of header, then chunks of 65,552. Cutting exactly between chunks must be noticed too.
        for (n in listOf(35, 35 + 65_552, b.size - 1)) fails("passphrase") { Backup.check(b.copyOf(n).inputStream(), pass) }
    }

    @Test fun `sealing works at every awkward size`() {
        for (n in listOf(0, 1, 65_535, 65_536, 65_537, 131_072)) {
            val data = ByteArray(n) { it.toByte() }
            val out = ByteArrayOutputStream(); Sealing.Output(out, pass).use { it.write(data) }
            assertArrayEquals(data, Sealing.Input(out.toByteArray().inputStream(), pass).readBytes())
        }
    }

    @Test fun `damaged, shortened and unrelated files are refused`() {
        val (v, _) = sample(); val b = v.pack()
        fails("not an EverKit backup") { Backup.check(ByteArrayInputStream("hello there".toByteArray()), null) }
        fails("") { Backup.check(b.copyOf(b.size / 2).inputStream(), null) }
        fails("do not match") { Backup.check(rezip(b) { n, c -> if (n == "Attachments/photo.jpg") n to c.reversedArray() else n to c }, null) }
        fails("do not match") { Backup.check(rezip(b) { n, c -> if (n.startsWith("Notes/")) null else n to c }, null) }
        fails("incomplete") { Backup.check(rezip(b) { n, c -> if (n == Backup.LIST) null else n to c }, null) }
    }

    private fun rezip(b: ByteArray, extra: Map<String, ByteArray> = emptyMap(), change: (String, ByteArray) -> Pair<String, ByteArray>? = { n, c -> n to c }) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z ->
            extra.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c) }
            ZipInputStream(b.inputStream()).use { i -> while (true) { val e = i.nextEntry ?: break; change(e.name, i.readBytes())?.let { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c) } } }
        }
    }.toByteArray().inputStream()

    @Test fun `hostile names never leave the folder or reach the journal`() {
        val (v, _) = sample(); val b = v.pack()
        for (n in listOf("../evil.txt", "/evil.txt", "Notes/../../evil", "a\\..\\evil")) fails("") { Backup.check(rezip(b, mapOf(n to ByteArray(1))), null) }
        fails("does not belong") { Backup.check(rezip(b, mapOf("AppData/Journal/x.pending.json" to ByteArray(1))), null) }
        fails("twice") { Backup.check(rezip(b, mapOf("notes/A.md" to ByteArray(1), "Notes/a.md" to ByteArray(1))), null) }
    }

    @Test fun `failed or stopped restore leaves the folder empty`() {
        val (v, _) = sample(); val b = v.pack(); val info = Backup.check(b.inputStream(), null)
        val to = tmp.newFolder()
        class Stop : RuntimeException()
        assertThrows(Stop::class.java) { Backup.restore(b.inputStream(), null, info, FileStorage(to), progress = { if (it > b.size * 3 / 4) throw Stop() }) }
        assertEquals(emptyList<String>(), to.list()!!.toList())
        fails("changed after") { Backup.restore(rezip(b) { n, c -> if (n.startsWith("Records/")) n to (c + 32) else n to c }, null, info, FileStorage(to)) }
        assertEquals(emptyList<String>(), to.list()!!.toList())
        File(to, "mine.txt").writeText("x")
        fails("not empty") { Backup.restore(b.inputStream(), null, info, FileStorage(to)) }
        assertEquals("x", File(to, "mine.txt").readText())
    }

    @Test fun `a note made private leaves nothing readable behind`() {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t"); val key = v.createPrivate(pass)
        val n = v.saveNote(v.createNote("Gate", "zebra 1"), "Gate", "zebra 2", emptyList()).file
        val withFile = v.createNote("Has file", "x", attachments = listOf(v.attach("a.txt", "a".byteInputStream())))
        assertThrows(VaultException::class.java) { v.makePrivate(key, withFile) }
        v.makePrivate(key, n)
        assertEquals("zebra 2", v.privateNotes(key).first.single().note.body)
        assertEquals(listOf("Has file"), v.scan().notes.map { it.note.title })
        assertTrue(tree(dir).values.none { "zebra" in String(it.toByteArray(), Charsets.ISO_8859_1) })
    }

    @Test fun `only files nothing uses are offered for deletion`() {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t")
        fun file(n: String) = v.attach(n, n.byteInputStream())
        val (now, old, binned, rec) = listOf("now.txt", "old.txt", "binned.txt", "rec.txt").map(::file); val spare = file("spare.txt")
        v.saveNote(v.createNote("A", "", attachments = listOf(old)), "A", "", emptyList(), attachments = listOf(now))
        v.trash(v.createNote("B", "", attachments = listOf(binned)))
        v.createRecord(Record("", Kind.ITEM, "Lamp", attachments = listOf(rec, "Attachments/gone.jpg"), created = Instant.EPOCH, updated = Instant.EPOCH))
        val c = v.attachmentCheck()
        assertEquals(listOf(spare to 9L), c.unused); assertEquals(listOf("Lamp" to "Attachments/gone.jpg"), c.missing)
        assertEquals(1, v.deleteUnused(listOf(spare, now))); assertTrue(File(dir, now).exists()); assertFalse(File(dir, spare).exists())
        file("spare2.txt"); File(dir, "Records/Inventory/bad.json").writeText("{")
        v.attachmentCheck().let { assertEquals(1, it.unreadable); assertTrue(it.unused.isEmpty()) }
    }

    @Test fun `inbox note stays there while edited and moves out once`() {
        val v = Vault.create(FileStorage(tmp.newFolder()), "t"); v.createNote("Idea", "first")
        val n = v.createNote("Idea", "x", dir = Vault.INBOX); assertTrue(n.inInbox)
        val edited = v.saveNote(n, "Idea", "y", emptyList()).file; assertEquals("Notes/Inbox/Idea.md", edited.path)
        val out = v.saveNote(edited, "Idea", "y", emptyList(), dir = Vault.NOTES).file
        assertEquals("Notes/Idea (2).md", out.path); assertEquals(n.note.id, out.note.id); assertEquals(2, v.scan().notes.size)
        assertEquals("Notes/Inbox/Idea.md", v.restore(v.trash(v.createNote("Idea", "z", dir = Vault.INBOX))).path)
    }

    @Test fun `private notes are sealed on disk and open on another device with the passphrase`() {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t")
        assertFalse(v.hasPrivate)
        val key = v.createPrivate(pass)
        val n = v.savePrivate(key, null, "Gate code", "zebra 4711").first
        val n2 = v.savePrivate(key, n, "Gate code", "zebra 4712").first
        assertTrue(tree(dir).values.none { val s = String(it.toByteArray(), Charsets.ISO_8859_1); "zebra" in s || "Gate" in s })
        assertThrows(VaultException::class.java) { v.createPrivate("another long one".toCharArray()) }
        assertThrows(WrongPassphrase::class.java) { v.unlockPrivate("correct horse".toCharArray()) }

        val copy = tmp.newFolder(); dir.copyRecursively(copy, overwrite = true)
        val other = Vault.open(FileStorage(copy)).first
        assertEquals("zebra 4712", other.privateNotes(other.unlockPrivate(pass)).first.single().note.body)
        // Changing the passphrase keeps the notes, and the old one stops working.
        other.changePassphrase(pass, "a different phrase".toCharArray())
        assertThrows(WrongPassphrase::class.java) { other.unlockPrivate(pass) }
        assertEquals("Gate code", other.privateNotes(other.unlockPrivate("a different phrase".toCharArray())).first.single().note.title)

        // The first version is out of date, so saving from it must not replace the second.
        val (beside, conflict) = v.savePrivate(key, n, "Gate code", "older edit")
        assertTrue(conflict); assertEquals(setOf("zebra 4712", "older edit"), v.privateNotes(key).first.map { it.note.body }.toSet())
        assertThrows(VaultException::class.java) { v.deletePrivateForever(beside) }
        v.deletePrivateForever(v.savePrivate(key, beside, "x", "y", trashed = true).first)
        // One sealed note renamed over another is noticed, and the vault still opens.
        File(dir, n2.path).copyTo(File(dir, "Private/11111111-1111-1111-1111-111111111111.sealed"))
        val (ok, bad) = v.privateNotes(key); assertEquals(1, ok.size); assertEquals(1, bad.size)
    }

    @Test fun `a backup saved into the vault itself stops at once instead of filling the phone`() {
        for (p in listOf(null, "long enough".toCharArray())) {
            val (v, dir) = sample(); val out = File(dir, "zz backup.zip").apply { createNewFile() }
            // Random, so that it cannot shrink to nothing, and named to come before the backup.
            File(dir, "Attachments").mkdirs(); File(dir, "Attachments/a.bin").writeBytes(ByteArray(3_000_000).also { java.util.Random(1).nextBytes(it) })
            fails("outside your vault") { v.backup(out.outputStream(), emptySet(), p) }
            assertTrue("${out.length()}", out.length() < 8_000_000)
        }
    }
}
