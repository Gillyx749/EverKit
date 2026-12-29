package app.everkit.core

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class HomeLabTest {
    private fun bad(says: String, f: () -> Unit) { val e = assertThrows(InputError::class.java) { f() }; assertTrue("${e.message}", e.message!!.contains(says)) }
    private fun dev(id: String, title: String, parent: String? = null, vararg f: Pair<String, String>) = Record(id, Kind.DEVICE, title, fields = mapOf(*f), parent = parent, created = Instant.EPOCH, updated = Instant.EPOCH)

    @Test fun `the network notebook finds clashes and puts things in order`() {
        val l = listOf(dev("c", "Web", "b", "type" to "container", "ip" to "192.168.1.5"), dev("a", "Tower", null, "ip" to "192.168.1.5, fe80::1", "mac" to "AA-BB-CC-DD-EE-FF", "host" to "tower", "restore" to "Plug it in\nTurn it on"), dev("b", "Linux", "a", "mac" to "aabb.cc", "ip" to "dhcp"), dev("d", "Old", null, "ip" to "300.1.1.1", "mac" to "aa:bb:cc:dd:ee:ff", "host" to "Tower"))
        val f = Network.faults(l); assertEquals(f.toString(), 5, f.size)
        assertTrue(f.contains("Tower and Web have the same IP address, 192.168.1.5.")); assertTrue(f.contains("Old and Tower have the same MAC address, aa:bb:cc:dd:ee:ff.")); assertTrue(f.contains("Old and Tower have the same network name, tower.")); assertTrue(f.contains("Old: “300.1.1.1” is not an IP address."))
        assertEquals(listOf("Old" to 0, "Tower" to 0, "Linux" to 1, "Web" to 2), Network.tree(l).map { it.first.title to it.second })
        val b = Network.book(l, LocalDate.parse("2026-12-28")); assertTrue(b, b.contains("- Plug it in\n- Turn it on")); assertTrue(b.contains("bring back:** Old, Linux, Web")); assertTrue(b.contains("- **Runs on:** Linux")); assertTrue(b.indexOf("## Tower") < b.indexOf("## Linux"))
        assertEquals(2, Network.tree(listOf(dev("x", "X", "y"), dev("y", "Y", "x"))).size) // each inside the other
    }
    @Test fun `a pc plan says what fits, what does not and what is not known`() {
        fun p(s: Slot, vararg f: Pair<String, String>) = PcPart(s.name, s, s.name.lowercase(), "100", mapOf(*f))
        val cpu = p(Slot.CPU, "socket" to "AM5", "watts" to "120"); val board = p(Slot.BOARD, "socket" to "am5", "form" to "Micro-ATX", "ram" to "DDR5", "slots" to "4", "most" to "128", "m2" to "2", "sata" to "4")
        val rest = listOf(p(Slot.RAM, "ram" to "DDR5", "sticks" to "2", "size" to "16"), p(Slot.GPU, "watts" to "250", "length" to "300", "plugs" to "2"), p(Slot.STORAGE, "m2" to "1", "sata" to "0"), p(Slot.COOLER, "socket" to "LGA1700, AM5", "watts" to "180", "height" to "155"), p(Slot.PSU, "watts" to "650", "plugs" to "2"), p(Slot.CASE, "form" to "ATX", "length" to "320", "height" to "160"))
        val good = PcPlan("i", "n", rest + cpu + board).checks(); assertTrue(good.toString(), good.all { it.ok == true }); assertEquals(13 - 1, good.size)
        assertEquals(800_00L, PcPlan("i", "n", rest + cpu + board).cost)
        fun with(q: PcPart) = PcPlan("i", "n", (rest + cpu + board).map { if (it.slot == q.slot) q else it }).checks().filter { it.ok != true }
        assertEquals(listOf("Processor in the board: LGA1700 does not go in am5"), with(cpu.copy(specs = cpu.specs + ("socket" to "LGA1700"))).map { it.text })
        assertTrue(with(p(Slot.PSU, "watts" to "550", "plugs" to "1")).map { it.text }.let { it.size == 2 && it[0].contains("445 W, so look for 600 W") && it[1].contains("needs 2") })
        with(p(Slot.CASE, "form" to "ITX")).let { l -> assertEquals(listOf(false, null, null), l.map { it.ok }); assertTrue(l[1].text.contains("Fill in the tallest cooler of case")) }
        assertTrue(with(p(Slot.RAM, "ram" to "DDR4", "sticks" to "5", "size" to "32")).size == 3); assertNull(PcPlan("i", "n").checks().single().ok)
    }
    @Test fun `a host is shared out, and gaps are said`() {
        val h = HostPlan("h", "n", 8.0, 32.0, 1000.0, 0.0, 4.0, 20.0, 2.0, listOf(Guest("1", "web", 4.0, 8.0, 100.0, 50.0), Guest("2", "win", 8.0, 20.0, 650.0), Guest("3", "off", 16.0, 64.0, 100.0, on = false)))
        val c = h.checks(); assertEquals(listOf(true, true, false), c.map { it.ok }); assertTrue(c[0].text, c[0].text.startsWith("Memory: 28 GB of 28 GB used, 0 GB left")); assertTrue(c[2].text, c[2].text.contains("100 GB too much. 900 GB wanted and 800 GB"))
        val u = h.copy(threads = null, guests = listOf(Guest("1", "web", 9.0, null, 1.0, gpus = 1.0))).checks(); assertEquals(listOf(null, null, true, false), u.map { it.ok }); assertTrue(u[0].text.endsWith("Not known for web."))
        assertTrue(h.copy(guests = listOf(Guest("1", "big", 9.0, 1.0, 1.0))).checks().last().text.contains("more cores than the host"))
    }
    @Test fun `sql is split and kept inside the practice database`() {
        val s = Sql.read("-- first; note\nSELECT 'a;b' AS \"x;y\"; /* ; */\n\nCREATE TRIGGER t AFTER INSERT ON a BEGIN UPDATE a SET x = 1; DELETE FROM b; END;\nWITH q AS (SELECT 1) INSERT INTO a SELECT * FROM q;;\n with q as (select 1) select 'insert' from q")
        assertEquals(listOf(2, 4, 5, 6), s.map { it.line }); assertEquals(listOf(true, false, false, true), s.map { it.reads }); assertTrue(s[1].text.endsWith("END")); assertEquals("SELECT 'a;b' AS \"x;y\"", s[0].text)
        for (x in listOf("ATTACH DATABASE '/x' AS y", "select 1; /* */ attach 'x' as y", "VACUUM INTO 'x'", "BEGIN", "PRAGMA journal_mode=OFF", "PRAGMA writable_schema(1)", "PRAGMA main.temp_store_directory('x')", "hello", "PRAGMA table_info = 3", "'x' ATTACH")) assertThrows(x, InputError::class.java) { Sql.read(x) }
        assertEquals(2, Sql.read("PRAGMA table_info(parts); PRAGMA main.index_list('a')").size); bad("Line 2: the ' that opens") { Sql.read("select 1;\nselect 'x") }; assertTrue(Sql.read(" ; -- x\n").isEmpty())
        Sql.examples.forEach { assertTrue(Sql.read(it.second).isNotEmpty()) }; assertEquals(4, Sql.read(Sql.SAMPLE).size)
        val (make, rows) = Sql.fromCsv("a \"b\"", listOf(listOf("n", "code", "price", "none"), listOf("1", "007", "2.50", ""), listOf("22", "x", "3")))
        assertEquals("CREATE TABLE \"a \"\"b\"\"\" (\"n\" INTEGER, \"code\" TEXT, \"price\" REAL, \"none\" TEXT)", make); assertEquals(listOf("22", "x", "3", null), rows[1]); bad("Two columns") { Sql.fromCsv("t", listOf(listOf("A", "a"))) }
    }
}
