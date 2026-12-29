package app.everkit.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class WorkbenchTest {
    private fun bad(says: String, f: () -> Unit) { val e = assertThrows(InputError::class.java) { f() }; assertTrue("${e.message}", e.message!!.contains(says)) }

    @Test fun `every coding comes back the same, and faults are named`() {
        val t = "Hëllo \"wörld\" <b>&amp; 100% \\n\n\t😀'"
        for (c in Coding.entries) assertEquals(c.name, t, c.decode(c.encode(t)))
        // Test values from RFC 4648.
        assertEquals("Zm9vYg==", Coding.BASE64.encode("foob")); assertEquals("foob", Coding.BASE64.decode("Zm9v\nYg")); assertEquals("66 6f", Coding.HEX.encode("fo")); assertEquals("%F0%9F%98%80%20a", Coding.URL.encode("😀 a")); assertEquals("U+1F600", Coding.CODEPOINTS.encode("😀"))
        assertEquals("é&bogus;€", Coding.HTML.decode("&#xe9;&bogus;&euro;"))
        bad("not used in Base64") { Coding.BASE64.decode("a*bc") }; bad("cut short") { Coding.BASE64.decode("abcde") }; bad("not text") { Coding.HEX.decode("ff fe 00") }; bad("odd number") { Coding.HEX.decode("abc") }; bad("letter 2") { Coding.URL.decode("a%4") }; bad("%") { Coding.URL.decode("%+1") }; bad("left over") { Coding.BINARY.decode("0101") }; bad("four") { Coding.ESCAPES.decode("\\u12") }
    }
    @Test fun `lines are sorted, counted and compared`() {
        assertEquals("a\nB\nc\n", LineTool.SORT.run("c\na\nB\n")); assertEquals("x 2\nx 10\nnone", LineTool.SORT_NUMBERS.run("x 10\nnone\nx 2")); assertEquals("2\ta\n1\tb", LineTool.COUNT.run("a\nb\na")); assertEquals("a b", LineTool.JOIN.run("a \n b"))
        assertEquals(TextCount(5, 4, 2, 1, 8), countText("ab 😀c")); assertEquals(2, countText("a\nb\n").lines); assertEquals(0, countText("").lines)
        val d = Diff.lines("a\nb\nc\nd\ne".lines(), "a\nc\nx\nd\ne\nf".lines())
        assertEquals("  a\n- b\n  c\n+ x\n  d\n  e\n+ f", Diff.show(d)); assertEquals("…\n- b\n…\n+ x\n…\n+ f", Diff.show(d, 0))
        // Against random edits: taking out the added lines must give the first text, and the removed ones the second.
        val r = java.util.Random(7)
        repeat(300) {
            val a = List(r.nextInt(30)) { "${r.nextInt(5)}" }; val b = List(r.nextInt(30)) { "${r.nextInt(5)}" }; val x = Diff.lines(a, b)
            assertEquals(a, x.filter { it.left != null }.map { it.text }); assertEquals(b, x.filter { it.right != null }.map { it.text })
            assertEquals(a.indices.map { it + 1 }, x.mapNotNull { it.left }); assertEquals(b.indices.map { it + 1 }, x.mapNotNull { it.right })
            // As short as the longest common run allows.
            val t = Array(a.size + 1) { IntArray(b.size + 1) }; for (i in a.indices) for (j in b.indices) t[i + 1][j + 1] = if (a[i] == b[j]) t[i][j] + 1 else maxOf(t[i][j + 1], t[i + 1][j])
            assertEquals(t[a.size][b.size], x.count { it.left != null && it.right != null })
        }
        bad("too many") { Diff.lines(List(4000) { "a$it" }, List(4000) { "b$it" }) }
    }
    @Test fun `patterns find, group and replace`() {
        val r = RegexTool.run("(\\w+)@(\\w+)?", true, false, false, "Ann@home, bob@", "$2:$1")
        assertEquals(listOf("Ann", "home"), r.matches[0].groups); assertEquals(listOf("bob", null), r.matches[1].groups); assertEquals("home:Ann, :bob", r.replaced!!.replace("null", ""))
        assertEquals(3, RegexTool.run("^", false, true, false, "a\nb\nc", null).matches.size); assertTrue(RegexTool.run("a", false, false, false, "a".repeat(600), null).more)
        bad("near") { RegexTool.run("(a", false, false, false, "", null) }; bad("replacement") { RegexTool.run("a", false, false, false, "a", "$5") }
    }
    @Test fun `JSON is laid out without changing it, and faults have a place`() {
        val t = "{\"a\":1.10,\"b\":[1e5,{},[]],\"a\":\"x\\u00e9\"}"; val j = JsonText(t)
        assertEquals(t, j.small()); assertEquals(setOf("a"), j.repeats); assertEquals(t, JsonText(j.pretty()).small()); assertEquals("{\n  \"a\": 1.10,", j.pretty().take(14).trimEnd())
        for ((s, says) in listOf("{\"a\":1,}" to "comma before }", "[1 2]" to "comma or ]", "{'a':1}" to "double quotation", "[01]" to "number", "[1]x" to "more after", "{\n \"a\" 1}" to "Line 2, letter 6", "[\"a" to "closing quotation", "[// x\n1]" to "comments", "" to "nothing here", "[tru]" to "value was expected", "[1.]" to "number", "[" .repeat(300) to "nested")) bad(says) { JsonText(s) }
    }
    @Test fun `tables go to JSON and back`() {
        val csv = "name;qty;code\r\n\"Bolt; \"\"M6\"\"\";12.5;007\r\n\"two\nlines\";;+61\r\n"
        val rows = Csv.read(csv); assertEquals(listOf("Bolt; \"M6\"", "12.5", "007"), rows[1]); assertEquals("two\nlines", rows[2][0])
        val j = Csv.toJson(csv, true); assertTrue(j.contains("\"qty\": 12.5") && j.contains("\"code\": \"007\"") && j.contains("\"+61\"")); assertEquals(rows, Csv.read(Csv.fromJson(j))); assertEquals(rows, Csv.read(Csv.write(rows, '\t'), '\t'))
        assertEquals("a,b\r\n1,\r\n,\"{\"\"c\"\":[1]}\"\r\n", Csv.fromJson("[{\"a\":1},{\"b\":{\"c\":[1]}}]"))
        bad("never closed") { Csv.read("a\n\"b\n") }; bad("cells") { Csv.toJson("a\n1,2", false) }; bad("Two columns") { Csv.toJson("a,a\n1,2", false) }; bad("Item 2") { Csv.fromJson("[{},3]") }
        assertEquals(1, Csv.read("a,b").size); assertEquals(listOf(listOf("a", "")), Csv.read("a,"))
    }
    @Test fun `checksums match published values, and files are known by their contents`() {
        val s = Sums.of("abc".byteInputStream()).list.toMap() // from RFC 1321 and FIPS 180
        assertEquals("900150983cd24fb0d6963f7d28e17f72", s["MD5"]); assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", s["SHA-1"]); assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", s["SHA-256"]); assertTrue(s["SHA-512"]!!.startsWith("ddaf35a193617abacc417349ae204131"))
        assertEquals("cbf43926", Sums.of("123456789".byteInputStream()).list[0].second)
        val x = Sums.of("abc".byteInputStream()); assertEquals("SHA-256", x.matching("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD *file.iso")); assertEquals("MD5", x.matching("MD5 (a.txt) = 900150983cd24fb0d6963f7d28e17f72")); assertNull(x.matching("ba78")); assertNull(x.matching(""))
        assertEquals(8.0, Sums.of(ByteArray(256) { it.toByte() }.inputStream()).entropy, 1e-9); assertEquals(0.0, Sums.of(ByteArray(9).inputStream()).entropy, 0.0)
        val zip = byteArrayOf(0x50, 0x4b, 3, 4, 0); assertNotNull(FileKind.mismatch(zip, "photo.jpg")); assertNull(FileKind.mismatch(zip, "app.APK")); assertNotNull(FileKind.mismatch("abc".toByteArray(), "photo.jpg")); assertNull(FileKind.mismatch("abc".toByteArray(), "notes.txt")); assertNull(FileKind.mismatch(zip, "thing.xyz")); assertEquals("Probably plain text", FileKind.of("héllo\n".toByteArray())); assertNull(FileKind.of(byteArrayOf(0, 1, 2)))
        assertEquals("WAV sound", FileKind.of("RIFF1234WAVE".toByteArray()))
    }
    @Test fun `computer times are read either way`() {
        val syd = ZoneId.of("Australia/Sydney"); fun r(s: String) = UnixTime.read(s, syd).epochSecond
        assertEquals(1798410600L, r("2026-12-28 09:30")); assertEquals(1798410600L, r("1798410600000")); assertEquals(1798410600L, r("2026-12-28T09:30:00+11:00")); assertEquals(1798410600L, r("2026-12-27T22:30:00Z")); assertEquals(1798410600L, r("2026-12-28 9:30")); assertEquals(-1L, r("-1"))
        assertEquals("2026-12-28T09:30:00+11:00", UnixTime.show(UnixTime.read("1798410600", syd), syd).toMap()["ISO 8601"]); bad("Type a count") { r("yesterday") }
    }
    @Test fun `cron lines say when they run`() {
        fun n(s: String, from: String = "2026-12-28T09:30", c: Int = 2) = Cron(s).next(LocalDateTime.parse(from), c).map { it.toString() }
        assertEquals(listOf("2026-12-29T06:30", "2026-12-30T06:30"), n("30 6 * * 1-5")); assertEquals(listOf("2026-12-28T09:45", "2026-12-28T10:00"), n("*/15 * * * *")); assertEquals(listOf("2028-02-29T00:00"), n("0 0 29 feb *", c = 1)); assertEquals(emptyList<String>(), n("0 0 31 2 *"))
        assertEquals("either the 1st or a Friday", listOf("2027-01-01T00:00", "2027-01-08T00:00"), n("0 0 1 * fri")); assertEquals(n("0 0 * * 0"), n("0 0 * * 7")); assertEquals(n("0 0 * * 0"), n("@weekly"))
        assertEquals("At 06:30, on Monday, Tuesday, Wednesday, Thursday and Friday.", Cron("30 6 * * 1-5").describe()); assertEquals("Every minute.", Cron("* * * * *").describe()); assertEquals("At 5 minutes past every hour.", Cron("5 * * * *").describe())
        bad("5 parts") { Cron("* * *") }; bad("not a minute") { Cron("60 * * * *") }; bad("first is after") { Cron("0 5-1 * * *") }; bad("whole number") { Cron("*/0 * * * *") }; bad("@reboot") { Cron("@reboot") }
    }
    @Test fun `subnets are worked out for both versions`() {
        val f = Subnet.of("192.168.1.130/26").facts().toMap()
        assertEquals("192.168.1.128/26", f["Network"]); assertEquals("192.168.1.129", f["First device"]); assertEquals("192.168.1.190", f["Last device"]); assertEquals("192.168.1.191", f["Broadcast"]); assertEquals("62", f["Room for devices"]); assertEquals("255.255.255.192", f["Mask"]); assertEquals("0.0.0.63", f["Wildcard"]); assertEquals("Private (RFC 1918)", f["Kind"])
        assertEquals("10.0.0.0/8", Subnet.of("10.1.2.3 255.0.0.0").network); assertEquals("2", Subnet.of("10.0.0.0/31").facts().toMap()["Room for devices"]); assertEquals("0.0.0.0", Subnet.of("0.0.0.0/0").facts().toMap()["Mask"]); assertEquals("4,294,967,294", Subnet.of("1.2.3.4/0").facts().toMap()["Room for devices"])
        assertEquals("10.0.0.1/32", Subnet.of("10.0.0.1").network); bad("ones must") { Subnet.of("10.0.0.1 255.0.255.0") }; bad("four numbers") { Subnet.of("10.0.0/8") }; bad("zeros in front") { Subnet.of("10.0.010.1/8") }; bad("0 to 32") { Subnet.of("10.0.0.0/33") }
        fun six(s: String) = Subnet.of(s).facts().toMap()
        // Examples from RFC 5952.
        assertEquals("2001:db8::1:0:0:1", six("2001:db8:0:0:1:0:0:1")["Address shortened"]); assertEquals("2001:db8:0:1:1:1:1:1", six("2001:0DB8:0:1:1:1:1:1")["Address shortened"]); assertEquals("::", six("0:0:0:0:0:0:0:0")["Address shortened"]); assertEquals("::1", six("::1")["Address shortened"])
        val s = six("2001:db8:abcd:12::5/56"); assertEquals("2001:db8:abcd::/56", s["Network"]); assertEquals("2001:db8:abcd:ff:ffff:ffff:ffff:ffff", s["Last address"]); assertEquals("256", s["Networks of /64"]); assertEquals("2001:0db8:abcd:0012:0000:0000:0000:0005", s["Address in full"])
        assertEquals("::ffff:c0a8:101", six("::ffff:192.168.1.1")["Address shortened"]); for (x in listOf("1::2::3", "1:2:3", "12345::", ":::")) bad("not an IPv6") { Subnet.of(x) }
        val p = Subnet.of("192.168.10.0/24").plan(listOf("Phones" to 20L, "Office" to 100L, "Link" to 2L))
        assertEquals(listOf("Office 192.168.10.0/25", "Phones 192.168.10.128/27", "Link 192.168.10.160/30"), p.map { "${it.first} ${it.second.network}" }); bad("not enough room") { Subnet.of("192.168.10.0/24").plan(listOf("A" to 200L, "B" to 2L)) }
    }
}
