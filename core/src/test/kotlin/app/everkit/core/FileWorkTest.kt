package app.everkit.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class FileWorkTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun File.put(path: String, text: String = path) = File(this, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun File.all() = walk().filter { it.isFile && it.name != ".nomedia" }.map { it.relativeTo(this).path }.toSortedSet()

    @Test fun `many files are renamed at once, can swap names, and stay as they were if one cannot`() {
        val r = tmp.newFolder(); val w = FileWork(r); val f = listOf("b.jpg", "a.JPG", "c d.png").map { r.put(it) }
        assertEquals(listOf("Trip 09.jpg", "Trip 10.JPG", "Trip 11.png"), RenameRule(name = "Trip", number = true, start = 9).apply(f.map { it.name }).getOrThrow())
        assertEquals(listOf("x b.jpg", "x a.JPG", "x c_d.png"), RenameRule(find = " ", replace = "_", before = "x ").apply(f.map { it.name }).getOrThrow())
        assertTrue(RenameRule(name = "Same").apply(listOf("a.txt", "b.txt")).isFailure); assertTrue(RenameRule(before = "a/").apply(listOf("a.txt")).isFailure); assertTrue(RenameRule(name = "x", number = false).apply(listOf("a.txt", "b.jpg")).isSuccess)
        w.renameAll(f.take(2), listOf("a.JPG", "b.jpg")); assertEquals("b.jpg", File(r, "a.JPG").readText()); assertEquals("a.JPG", File(r, "b.jpg").readText())
        w.rename(File(r, "c d.png"), "C D.png"); assertTrue(File(r, "C D.png").exists())
        val before = r.all(); assertThrows(IOException::class.java) { w.renameAll(listOf(File(r, "a.JPG"), File(r, "b.jpg")), listOf("new.jpg", "C D.png")) }; assertEquals(before, r.all())
        assertThrows(IOException::class.java) { w.renameAll(listOf(File(r, "a.JPG"), File(r, "gone.jpg")), listOf("1.jpg", "2.jpg")) }; assertEquals(before, r.all())
    }
    @Test fun `copy and move never write over anything`() {
        val r = tmp.newFolder(); val w = FileWork(r); r.put("a/x.txt", "one"); r.put("b/x.txt", "two"); r.put("a/deep/y.txt")
        w.copy(listOf(File(r, "a/x.txt")), File(r, "b")); assertEquals("two", File(r, "b/x.txt").readText()); assertEquals("one", File(r, "b/x (2).txt").readText())
        w.move(listOf(File(r, "a/x.txt")), File(r, "b")); assertEquals("one", File(r, "b/x (3).txt").readText()); assertFalse(File(r, "a/x.txt").exists())
        assertThrows(IOException::class.java) { w.copy(listOf(File(r, "a")), File(r, "a/deep")) }; assertThrows(IOException::class.java) { w.move(listOf(File(r, "a")), File(r, "a/deep")) }
        assertThrows(IllegalStateException::class.java) { w.copy(listOf(File(r, "a")), File(r, "b")) { error("stop") } }; assertEquals(sortedSetOf("a/deep/y.txt", "b/x (2).txt", "b/x (3).txt", "b/x.txt"), r.all())
    }
    @Test fun `deleted files wait in the bin and go back where they were`() {
        val r = tmp.newFolder(); val w = FileWork(r); r.put("a/one.txt"); r.put("a/two.txt"); r.put("a/dir/in.txt"); r.put("z.txt"); val all = r.all()
        w.delete(listOf(File(r, "a/one.txt"))); w.delete(listOf(File(r, "a/dir"), File(r, "a/two.txt"))); w.delete(listOf(File(r, "z.txt")))
        assertEquals(setOf("a/one.txt", "a/dir", "a/two.txt", "z.txt"), w.binned().map { it.from.relativeTo(r).path }.toSet()); assertEquals(listOf("a"), w.list(r).map { it.name })
        r.put("z.txt", "newer"); w.binned().forEach(w::restore); assertEquals(all + "z (2).txt", r.all()); assertEquals("newer", File(r, "z.txt").readText()); assertTrue(w.binned().isEmpty())
        w.delete(listOf(File(r, "z.txt"))); w.forget(w.binned()); assertTrue(w.binned().isEmpty()); assertFalse(File(r, "z.txt").exists())
    }
    @Test fun `nothing in or around a vault is changed`() {
        val r = tmp.newFolder(); val v = File(r, "Docs/My vault").apply { mkdirs() }; Vault.create(FileStorage(v), "t"); r.put("free.txt"); val w = FileWork(r); val seen = r.all()
        for (f in listOf(v, File(v, Vault.MANIFEST), File(v, "Notes"), File(r, "Docs"))) { assertThrows(IOException::class.java) { w.delete(listOf(f)) }; assertThrows(IOException::class.java) { w.rename(f, "other") }; assertThrows(IOException::class.java) { w.move(listOf(f), r) } }
        assertThrows(IOException::class.java) { w.move(listOf(File(r, "free.txt")), File(v, "Notes")) }; assertThrows(IOException::class.java) { w.copy(listOf(File(r, "free.txt")), v) }; assertThrows(IOException::class.java) { w.newFolder(v, "x") }
        assertThrows(IOException::class.java) { w.delete(listOf(r)) }; assertThrows(IOException::class.java) { w.delete(listOf(tmp.newFile("outside"))) }; assertEquals(seen, r.all())
        // Android may hide the vault's own files, but EverKit still knows where it is.
        File(v, Vault.MANIFEST).delete(); assertThrows(IOException::class.java) { FileWork(r) { v }.delete(listOf(File(r, "Docs"))) }
    }
    @Test fun `the largest files are found`() {
        val r = tmp.newFolder(); for (i in 1..9) r.put("d$i/f$i", "x".repeat(i)); assertEquals(listOf("f9", "f8", "f7"), FileWork(r).largest(r, 3).map { it.name })
    }
}
