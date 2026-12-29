package com.fileforge.kit

import com.fileforge.core.ToolException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.*

class KitTest {
    @get:Rule val tmp = TemporaryFolder()
    private val pw get() = "correct horse".toCharArray()
    @Test fun encryptionRoundTrip() { for (n in listOf(0, 1, 1 shl 20, (1 shl 20) + 1, 3_000_000)) { val a = tmp.newFile().apply { writeBytes(ByteArray(n) { (it * 31).toByte() }) }; val e = tmp.newFile(); val d = tmp.newFile()
        Vault.encrypt(a, e, pw, 1000); Vault.decrypt(e, d, pw); assertArrayEquals(a.readBytes(), d.readBytes()) } }
    @Test fun encryptionRejectsTampering() { val a = tmp.newFile().apply { writeBytes(ByteArray(2_500_000)) }; val e = tmp.newFile(); Vault.encrypt(a, e, pw, 1000); val ok = e.readBytes(); val chunk = (1 shl 20) + 16
        val bad = listOf(ok.copyOf(ok.size - 1), ok.copyOf(31 + chunk), ok.clone().also { it[40] = (it[40] + 1).toByte() }, ok.clone().also { it[10] = (it[10] + 1).toByte() }, ok.copyOf(31) + ok.copyOfRange(31 + chunk, 31 + 2 * chunk) + ok.copyOfRange(31, 31 + chunk) + ok.copyOfRange(31 + 2 * chunk, ok.size))
        bad.forEachIndexed { i, b -> val f = tmp.newFile().apply { writeBytes(b) }; val o = File(tmp.root, "o$i"); assertThrows("case $i", ToolException::class.java) { Vault.decrypt(f, o, pw) }; assertFalse(o.exists()) }
        assertThrows(ToolException::class.java) { Vault.decrypt(e, File(tmp.root, "x"), "wrong".toCharArray()) } }
    private fun zip(vararg n: Pair<String, ByteArray>) = tmp.newFile().also { f -> ZipOutputStream(f.outputStream()).use { z -> n.forEach { (k, v) -> z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry() } } }
    @Test fun zipTraversal() { for (n in listOf("../evil", "a/../../evil", "/etc/x", "..\\evil", "C:/x")) { val r = tmp.newFolder(); assertThrows(n, ToolException::class.java) { SafeZip.extract(zip(n to byteArrayOf(1)), r, 1000) }; assertEquals(0, r.walk().count { it.isFile }) } }
    @Test fun zipLimits() { assertThrows(ToolException::class.java) { SafeZip.extract(zip("a" to ByteArray(5000)), tmp.newFolder(), 1000) }; assertThrows(ToolException::class.java) { SafeZip.extract(zip("a" to ByteArray(1), "b" to ByteArray(1)), tmp.newFolder(), 1000, 1) }
        assertThrows(ToolException::class.java) { SafeZip.extract(zip("b" to ByteArray(60 shl 20)), tmp.newFolder(), 1L shl 40) }; val r = tmp.newFolder(); assertEquals(1, SafeZip.extract(zip("d/a.txt" to "hi".toByteArray()), r, 1000)); assertEquals("hi", File(r, "d/a.txt").readText()) }
}
