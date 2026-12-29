package app.everkit.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CodeTest {
    /** Draws the code big, on grey paper, the way a camera might see it. */
    private fun photo(g: CodeGrid, scale: Int = 5, dark: Int = 60, light: Int = 200): Triple<ByteArray, Int, Int> {
        val w = g.width * scale + 40; val h = g.height * scale + 40
        return Triple(ByteArray(w * h) { i -> val x = (i % w - 20).floorDiv(scale); val y = (i / w - 20).floorDiv(scale); (if (x in 0 until g.width && y in 0 until g.height && g[x, y]) dark else light).toByte() }, w, h)
    }
    private fun back(text: String, shape: CodeShape) = photo(Codes.make(text, shape)).let { (p, w, h) -> Codes.read(p, w, h)!! }

    @Test fun `each shape is drawn and read back`() {
        for ((shape, text) in listOf(CodeShape.QR to "Shed key: hook 3, täglich 日本", CodeShape.DATA_MATRIX to "BIN-0042", CodeShape.CODE_128 to "Box 12/b", CodeShape.CODE_39 to "PART 7-A", CodeShape.EAN_13 to "4006381333931")) {
            val r = back(text, shape); assertEquals(shape.name, text, r.text); assertEquals(shape.title, r.shape)
        }
        assertEquals("4006381333931", back("400638133393", CodeShape.EAN_13).text) // the published example number, with its check digit added
    }
    @Test fun `a code on its side, or light on dark, is still read`() {
        val (p, w, h) = photo(Codes.make("Box 12/b", CodeShape.CODE_128))
        val side = ByteArray(w * h).also { for (y in 0 until h) for (x in 0 until w) it[x * h + y] = p[y * w + x] }
        assertEquals("Box 12/b", Codes.read(side, h, w)!!.text)
        val (n, nw, nh) = photo(Codes.make("night", CodeShape.QR), dark = 220, light = 20)
        assertEquals("night", Codes.read(n, nw, nh)!!.text)
        assertNull(Codes.read(ByteArray(300 * 200) { (it * 31 % 251).toByte() }, 300, 200))
    }
    @Test fun `what cannot be held is refused with a reason`() {
        for ((shape, text) in listOf(CodeShape.EAN_13 to "4006381333930", CodeShape.EAN_13 to "12", CodeShape.CODE_128 to "日本", CodeShape.CODE_39 to "x".repeat(200), CodeShape.QR to "x".repeat(5000), CodeShape.DATA_MATRIX to "日本", CodeShape.QR to ""))
            try { Codes.make(text, shape); fail("$shape took ${text.take(20)}") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.endsWith(".") || e.message!!.endsWith("%")) }
    }
    @Test fun `contents are understood and only safe addresses can be opened`() {
        val w = back(Codes.wifi("Gum; \"Tree\"", "a:b\\c;d,e", true), CodeShape.QR)
        assertEquals(CodeKind.WIFI, w.kind); assertEquals("Gum; \"Tree\"", w.lines[0].second); assertEquals("a:b\\c;d,e", w.secret); assertNull(w.open)
        assertFalse(w.lines.any { it.second == w.secret })
        assertEquals("None", Codes.understand(Codes.wifi("Cafe", "", false)).lines[1].second)
        val c = back(Codes.contact("Ann Lee, Jr", "+61 2 5550 1234", "ann@example.com", "Test; Co"), CodeShape.QR)
        assertEquals(CodeKind.CONTACT, c.kind); assertTrue(c.lines.toString(), c.lines.containsAll(listOf("Phone" to "+61 2 5550 1234", "Email" to "ann@example.com"))); assertTrue(c.lines.any { it.first == "Name" && "Ann" in it.second })
        assertEquals("https://example.com/a?b=1", Codes.understand("https://example.com/a?b=1").open)
        assertEquals("tel:+61255501234", Codes.understand("tel:+61 2 5550 1234").open)
        for (t in listOf("intent://x#Intent;scheme=http;end", "javascript:alert(1)", "file:///sdcard/a", "content://x/y", "market://details?id=x", "everkit://item/not-an-id", "https://", "just text")) assertNull(t, Codes.understand(t).open)
        assertEquals(CodeKind.PRODUCT, back("4006381333931", CodeShape.EAN_13).kind)
    }
    @Test fun `a label holds the lasting id and nothing else`() {
        val id = "0b6f1f0e-1111-4222-8333-444455556666"
        val r = back(Codes.link(id), CodeShape.QR)
        assertEquals(CodeKind.ITEM, r.kind); assertEquals(id, Codes.itemIn(r.text)); assertNull(r.open)
        assertNull(Codes.itemIn("everkit://item/$id/../../x")); assertNull(Codes.itemIn("https://everkit/item/$id"))
    }
    @Test fun `intervals move from work to rest and end`() {
        val p = IntervalPlan("t", 20, 10, 3)
        assertEquals(80_000L, p.total); assertEquals(5, p.phases.size)
        assertEquals(IntervalPlan.Place(0, IntervalPlan.Phase(true, 1, 20), 20_000), p.at(0))
        assertEquals(1, p.at(20_000)!!.index); assertEquals(10_000L, p.at(20_000)!!.left); assertEquals(3, p.at(79_999)!!.phase.round); assertNull(p.at(80_000))
        val long = IntervalPlan("t", 10, 5, 5, 30, 2)
        assertEquals(listOf(5, 30, 5, 30), long.phases.filter { !it.work }.map { it.seconds })
        assertEquals(3, IntervalPlan("t", 10, 0, 3).phases.size)
    }
    @Test fun `big days count down and come round again`() {
        val t = LocalDate.of(2026, 12, 28)
        assertEquals(3, BigDay("x", LocalDate.of(2026, 12, 31)).days(t)); assertEquals(-3, BigDay("x", LocalDate.of(2026, 12, 25)).days(t)); assertEquals(0, BigDay("x", t, true).days(t))
        assertEquals(LocalDate.of(2027, 12, 25), BigDay("x", LocalDate.of(1990, 12, 25), true).next(t))
        assertEquals(LocalDate.of(2027, 2, 28), BigDay("x", LocalDate.of(2024, 2, 29), true).next(t)); assertEquals(LocalDate.of(2028, 2, 29), BigDay("x", LocalDate.of(2024, 2, 29), true).next(LocalDate.of(2027, 3, 1)))
        val all = listOf(BigDay("A, \"b\"", t, true), BigDay("c", t)); assertEquals(all, BigDay.read(BigDay.write(all))); assertEquals(1, BigDay.read("""[{"name":"ok","date":"2026-01-01"},{"name":"bad","date":"soon"}]""").size); assertTrue(BigDay.read("junk").isEmpty())
    }
}
