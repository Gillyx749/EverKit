package app.everkit.core

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDate

class RecordTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dir: File
    private lateinit var v: Vault
    private val now = Instant.parse("2026-12-28T00:00:00Z"); private val today = LocalDate.parse("2026-12-28")
    private fun rec(kind: Kind, title: String, vararg f: Pair<String, String>) = Record("", kind, title, fields = mapOf(*f), created = now, updated = now)
    @Before fun setup() { dir = tmp.newFolder("v"); v = Vault.create(FileStorage(dir), "t") }

    @Test fun `every part of every kind survives a copied vault`() {
        val made = Kind.entries.map { k ->
            v.createRecord(rec(k, "A \"$k\"\n日本", *k.fields.map { it.key to "v ${it.key}" }.toTypedArray()).copy(notes = "n", custom = listOf("Colour" to "red", "Colour" to "blue"), parent = "p",
                cards = listOf(Card("Reset", "Hold A + B")), log = listOf(LogLine(today, LogKind.COST, "paint", 12_05), LogLine(today, LogKind.NOTE, "x")), attachments = listOf("Attachments/a.jpg"), links = listOf("q"))).record
        }
        assertTrue(v.prepareForCopy().ok)
        val copy = File(tmp.root, "c"); dir.copyRecursively(copy); val v2 = Vault.open(FileStorage(copy)).first
        assertEquals(made.toSet(), v2.scan().records.map { it.record }.toSet()); assertTrue(v2.verifyCopy()!!.ok)
    }

    @Test fun `unknown fields stay, conflicts keep both, newer formats are left alone`() {
        val r = v.createRecord(rec(Kind.PROJECT, "Deck")); val f = File(dir, r.path)
        f.writeText(f.readText().replaceFirst("{", "{\"future\": [1],"))
        assertTrue(v.saveRecord(r, r.record.copy(title = "Mine")).second)
        val fresh = v.scan().records.single { it.record.title == "Deck" }; v.saveRecord(fresh, fresh.record.copy(title = "Deck 2"))
        assertTrue("future" in f.readText()); assertEquals(setOf("Deck 2", "Mine (conflict)"), v.scan().records.map { it.record.title }.toSet())
        File(dir, "Records/Projects/z.json").writeText(f.readText().replace("record/1", "record/2")); assertEquals(1, v.scan().problems.size)
    }

    @Test fun `an item can become equipment, even if the power is cut`() {
        for (step in 0..9) {
            val d = tmp.newFolder("m$step"); val r = Vault.create(FileStorage(d), "t").createRecord(rec(Kind.ITEM, "Drill", "serial" to "77"))
            val ok = runCatching { Vault.open(DyingStorage(FileStorage(d), step)).first.saveRecord(r, r.record.copy(kind = Kind.EQUIPMENT)) }.isSuccess
            val s = Vault.open(FileStorage(d)).first.scan(); assertTrue(s.problems.toString(), s.problems.isEmpty())
            assertEquals("77", s.records.single().record.fields["serial"])
            if (ok) { assertEquals(Kind.EQUIPMENT, s.records.single().record.kind); assertTrue(step > 2); return }
        }
        fail()
    }

    @Test fun `money`() {
        assertEquals(listOf(1234_50L, 5L, 7_00L, null, null, null), listOf("$1,234.5", ".05", "7.", "1.234", "-3", "abc").map(Money::parse))
        assertEquals("$1,234,567.05", Money.show(1_234_567_05)); assertEquals("−$0.50", Money.show(-50))
        val r = rec(Kind.ITEM, "Mugs", "qty" to "6", "value" to "4.50"); assertEquals(27_00L, r.total)
        assertNull(rec(Kind.ITEM, "x", "value" to "lots").total); assertEquals(0L, rec(Kind.ITEM, "x", "qty" to "0", "value" to "5").total)
        assertEquals(Money.MAX * 1_000_000, rec(Kind.ITEM, "x", "qty" to "1000000", "value" to "1000000000").total)
    }

    @Test fun `locations nest and loops do not hang`() {
        val m = listOf("a" to null, "b" to "a", "c" to "b", "x" to "y", "y" to "x").associate { (i, p) -> i to rec(Kind.PLACE, i.uppercase()).copy(id = i, parent = p) }
        assertEquals("A / B / C", pathOf("c", m)); assertEquals("Y / X", pathOf("x", m)); assertEquals("", pathOf("gone", m)); assertEquals("", pathOf(null, m))
        assertTrue(isInside("c", "a", m)); assertFalse(isInside("a", "c", m)); assertFalse(isInside("x", "a", m)); assertFalse(isInside("a", null, m))
    }

    @Test fun `claim checks`() {
        for (n in listOf("Misc clothing", "box of stuff", "tools", "")) assertTrue(n, Inventory.isVague(n))
        for (n in listOf("Drill", "Tool box", "2 blue mugs", "Kids bike", "日本の本")) assertFalse(n, Inventory.isVague(n))
        assertEquals(listOf("No replacement price", "No photo"), Inventory.gaps(rec(Kind.ITEM, "Lamp"), today))
        val good = rec(Kind.ITEM, "Fridge", "value" to "900", "source" to "shop", "shop" to "shop.example", "priced" to "2026-12-01").copy(attachments = listOf("a"))
        assertTrue(Inventory.gaps(good, today).isEmpty())
        assertTrue("Where the price came from is not set" in Inventory.gaps(good.copy(fields = good.fields - "source"), today))
        assertEquals(listOf("Price is more than 90 days old"), Inventory.gaps(good, today.plusDays(120)))
        assertEquals(listOf("High value based on an estimate"), Inventory.gaps(good.copy(fields = good.fields + ("source" to "estimate")), today))
        assertEquals(listOf("Fridge", "Socks", "Spoon"), Inventory.toPrice(listOf(rec(Kind.ITEM, "Spoon"), rec(Kind.ITEM, "Socks", "qty" to "9"), rec(Kind.ITEM, "Fridge"), good)).map { it.title })
    }

    @Test fun `spreadsheet is quoted, safe and never replaces an earlier one`() {
        val shed = rec(Kind.PLACE, "Shed, back").copy(id = "p")
        val csv = Inventory.csv(listOf(rec(Kind.ITEM, "=HYPERLINK(\"x\")", "qty" to "2", "value" to "3", "source" to "shop").copy(parent = "p", notes = "a\nb")), mapOf("p" to shed))
        val lines = csv.removePrefix("\uFEFF").split("\r\n")
        assertTrue(lines[0].startsWith("Location,Item,How many,Cost to replace one"))
        assertTrue(lines[1], lines[1].startsWith("\"Shed, back\",\"'=HYPERLINK(\"\"x\"\")\",2,3,Shop price")); assertTrue("6.00,\"a\nb\"" in lines[1])
        assertEquals("Exports/Inventory.csv", v.export("Inventory", "csv", csv.toByteArray())); assertEquals("Exports/Inventory (2).csv", v.export("Inventory", "csv", byteArrayOf(1)))
    }

    @Test fun `search covers cards, logs and own fields`() {
        val r = rec(Kind.EQUIPMENT, "Handheld", "serial" to "SN9").copy(cards = listOf(Card("Screenshot", "Hold Select")), log = listOf(LogLine(today, LogKind.FAULT, "stick drift")), custom = listOf("Case" to "blue"))
        for (q in listOf("select", "sn9", "drift", "blue handheld")) assertTrue(q, r.matches(q.split(' '))); assertFalse(r.matches(listOf("red")))
    }
}
