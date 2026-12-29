package app.everkit.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BudgetFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val books = """{"accounts":"Everyday 4120"}""".toByteArray(); private val reports = """{"pdf":"x"}""".toByteArray()

    @Test fun `plain, then sealed, locked and opened again`() {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t"); val b = BudgetFiles(v)
        assertNull(b.read("Books")); assertNull(b.read("Reports")); assertFalse(b.locked)
        assertThrows(VaultException::class.java) { b.setPassphrase(null, "long enough".toCharArray()) }
        b.write(mapOf("Books" to books, "Reports" to reports)); assertArrayEquals(books, File(dir, "Records/Budget/Books.json").readBytes())
        assertThrows(VaultException::class.java) { b.setPassphrase(null, "short".toCharArray()) }
        b.setPassphrase(null, "long enough".toCharArray()); assertTrue(b.sealed); assertFalse(b.locked); assertArrayEquals(books, b.read("Books"))
        assertEquals(setOf("Books.sealed", "Reports.sealed", "key.json"), File(dir, "Records/Budget").list()!!.toSet())
        assertTrue(dir.walk().filter { it.isFile }.none { "4120" in it.readText(Charsets.ISO_8859_1) })
        val two = """{"accounts":"Everyday 9999"}""".toByteArray(); b.write(mapOf("Books" to two))
        val again = BudgetFiles(Vault.open(FileStorage(dir)).first); assertTrue(again.locked); assertThrows(VaultException::class.java) { again.read("Books") }
        assertThrows(Exception::class.java) { again.unlock("wrong one".toCharArray()) }; assertTrue(again.locked)
        again.unlock("long enough".toCharArray()); assertArrayEquals(two, again.read("Books")); assertArrayEquals(reports, again.read("Reports"))
        assertThrows(Exception::class.java) { again.setPassphrase("wrong one".toCharArray(), "another one".toCharArray()) }
        again.setPassphrase("long enough".toCharArray(), "another one".toCharArray()); again.lock(); again.unlock("another one".toCharArray()); assertArrayEquals(two, again.read("Books"))
    }

    @Test fun `a change made elsewhere is not written over`() {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t"); val b = BudgetFiles(v); b.read("Books"); b.write(mapOf("Books" to books))
        File(dir, "Records/Budget/Books.json").writeText("{}"); assertThrows(VaultException::class.java) { b.write(mapOf("Books" to books)) }
        assertEquals("{}", File(dir, "Records/Budget/Books.json").readText())
    }

    @Test fun `sealing cut off at any step leaves one whole budget`() {
        for (stop in 0..40) {
            val dir = tmp.newFolder(); var left = Int.MAX_VALUE; val real = FileStorage(dir)
            val s = object : VaultStorage by real {
                private fun step() { if (left-- <= 0) throw java.io.IOException("power cut") }
                override fun write(path: String, bytes: ByteArray) { step(); real.write(path, bytes) }
                override fun delete(path: String) { step(); real.delete(path) }
            }
            val b = BudgetFiles(Vault.create(s, "t")); b.read("Books"); b.read("Reports"); b.write(mapOf("Books" to books, "Reports" to reports))
            left = stop; val cut = runCatching { b.setPassphrase(null, "long enough".toCharArray()) }.isFailure; left = Int.MAX_VALUE
            val again = BudgetFiles(Vault.open(FileStorage(dir)).first); if (again.sealed) again.unlock("long enough".toCharArray())
            assertArrayEquals("stopped at $stop", books, again.read("Books")); assertArrayEquals("stopped at $stop", reports, again.read("Reports"))
            if (again.sealed) assertFalse(File(dir, "Records/Budget/Books.json").exists())
            if (!cut) return
        }
        fail("never finished")
    }
}
