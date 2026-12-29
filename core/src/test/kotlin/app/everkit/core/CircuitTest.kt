package app.everkit.core

import org.junit.Assert.*
import org.junit.Test

class CircuitTest {
    private fun bad(says: String, f: () -> Unit) { val e = assertThrows(InputError::class.java) { f() }; assertTrue("${e.message}", e.message!!.contains(says)) }

    @Test fun `resistor bands read both ways`() {
        assertEquals(Resistor.Value(1500.0, 5.0), Resistor.read(listOf(Band.BROWN, Band.GREEN, Band.RED, Band.GOLD)))
        for (count in 4..5) for (o in listOf(4.7, 10.0, 220.0, 4700.0, 1e6, 0.22, 91e3)) { val b = Resistor.bands(o, count, Band.BROWN); assertEquals(count, b.size); assertEquals(o, Resistor.read(b).ohms, o * 1e-9) }
        assertEquals(listOf(Band.YELLOW, Band.VIOLET, Band.RED, Band.GOLD), Resistor.bands(4700.0, 4, Band.GOLD)); assertEquals(listOf(Band.BROWN, Band.BLACK, Band.BLACK, Band.BROWN, Band.BROWN), Resistor.bands(1000.0, 5, Band.BROWN))
        bad("digits are not enough") { Resistor.bands(4990.0, 4, Band.GOLD) }; bad("above zero") { Resistor.bands(0.0, 4, Band.GOLD) }
        assertEquals(4700.0 to 5100.0, Resistor.nearest(5000.0)); assertEquals(100.0 to 100.0, Resistor.nearest(100.0)); assertEquals(910.0 to 1000.0, Resistor.nearest(950.0)); assertEquals(0.47 to 0.47, Resistor.nearest(0.47))
    }
    @Test fun `markings on small parts`() {
        assertEquals(4700.0, Resistor.marking("472"), 1e-9); assertEquals(4700.0, Resistor.marking("4701"), 1e-9); assertEquals(4.7, Resistor.marking("4R7"), 1e-9); assertEquals(0.1, Resistor.marking("R10"), 1e-9); assertEquals(4700.0, Resistor.marking("4k7"), 1e-9); assertEquals(0.0, Resistor.marking("000"), 0.0)
        bad("maker's table") { Resistor.marking("01C") }; bad("marking") { Resistor.marking("R") }
        assertEquals("100 nF", Capacitor.show(Capacitor.marking("104K").first)); assertEquals("±10%", Capacitor.marking("104K").second); assertEquals("4.7 nF", Capacitor.show(Capacitor.marking("4n7").first)); assertEquals("1 pF", Capacitor.show(Capacitor.marking("109").first)); assertEquals("10 µF", Capacitor.show(Capacitor.marking("106").first)); bad("as printed") { Capacitor.marking("1047") }
    }
    @Test fun `logic is worked out in the right order and shortened without changing it`() {
        val l = Logic("a + b·c' xor 1"); assertEquals(listOf("a", "b", "c"), l.names)
        assertTrue(Logic("A or B and C").at(4)); assertFalse(Logic("(A or B) and C").at(4)); assertTrue(Logic("A nand B").at(0)); assertEquals("B", Logic("(A and B) or (!A && B)").short()); assertEquals("1", Logic("A or not A").short()); assertEquals("0", Logic("A & A'").short())
        val r = java.util.Random(7); val n = listOf("A", "B", "C", "D", "E")
        fun make(d: Int): String = if (d == 0 || r.nextInt(5) == 0) n[r.nextInt(5)] else if (r.nextInt(4) == 0) "not (${make(d - 1)})" else "(${make(d - 1)}) ${listOf("and", "or", "xor", "nand", "nor", "xnor")[r.nextInt(6)]} (${make(d - 1)})"
        repeat(300) { val a = Logic(make(4)); val s = a.short(); if (s.length > 1 || s[0].isLetter()) { val b = Logic(s); for (row in 0 until a.rows) { var other = 0; b.names.forEachIndexed { i, x -> other = other or (a.bit(row, a.names.indexOf(x)) shl (b.names.size - 1 - i)) }; assertEquals(s, a.at(row), b.at(other)) } } else for (row in 0 until a.rows) assertEquals(s == "1", a.at(row)) }
        bad("not expected") { Logic("A B") }; bad("missing at the end") { Logic("A and") }; bad("closing") { Logic("(A or B") }; bad("not understood") { Logic("A # B") }; bad("at most 6") { Logic("A or B or C or D or E or F or G") }
    }
    @Test fun `bolt circle`() {
        val h = BoltCircle.holes(4, 100.0, 0.0); assertEquals(listOf(50.0 to 0.0, 0.0 to 50.0, -50.0 to 0.0, 0.0 to -50.0), h.map { Math.round(it.x * 1e6) / 1e6 to Math.round(it.y * 1e6) / 1e6 })
        assertEquals(50.0, BoltCircle.gap(6, 100.0), 1e-9); assertEquals(330.0, BoltCircle.holes(2, 10.0, -30.0)[0].angle, 1e-9)
        for (n in listOf(3, 5, 8)) { val a = BoltCircle.holes(n, 80.0, 17.0); assertEquals(BoltCircle.gap(n, 80.0), Math.hypot(a[0].x - a[1].x, a[0].y - a[1].y), 1e-9) }
        bad("from 2") { BoltCircle.holes(1, 10.0, 0.0) }
    }
    @Test fun `yaml is checked and turned into json and back`() {
        val c = ConfigKind.YAML.check("services:\n  web:\n    image: nginx\n    ports: [\"80:80\", 22:22]\n    restart: no\n    mode: 0644\n"); assertTrue(c.json!!.contains("\"image\": \"nginx\"")); assertEquals(3, c.notes.size); assertTrue(c.notes[0].contains("line 5"))
        bad("tab") { ConfigKind.YAML.check("a:\n\tb: 1") }; bad("Line 2") { ConfigKind.YAML.check("a: 1\na: 2") }; bad("Line ") { ConfigKind.YAML.check("a: [1, 2") }
        assertTrue(ConfigKind.YAML.check("a: 1\n---\nb: 2").says.contains("2 documents")); assertThrows(InputError::class.java) { ConfigKind.YAML.check("a: &x [*x]") }
        // A file that would grow to billions of items if it were followed.
        bad("") { ConfigKind.YAML.check("a: &a [x,x,x,x,x,x,x,x,x]\n" + "abcdefghij".zipWithNext().joinToString("\n") { (p, q) -> "$q: &$q [" + List(9) { "*$p" }.joinToString(",") + "]" }) }
        val j = """{"a":[1,"no","true","007","x: y",[],{},[[1,2],{"k":null,"m":[{"z":1.50}]}]],"on":{"deep":{"er":" lead"}},"t":"line\nbreak # é","2026-01-01":"~"}"""
        assertEquals(kotlinx.serialization.json.Json.parseToJsonElement(j.replace("1.50", "1.5")), kotlinx.serialization.json.Json.parseToJsonElement(ConfigKind.YAML.check(ConfigKind.toYaml(j)).json!!)); assertTrue(ConfigKind.YAML.check(ConfigKind.toYaml(j)).notes.isEmpty())
        assertEquals("5\n", ConfigKind.toYaml("5")); bad("twice") { ConfigKind.toYaml("""{"a":1,"a":2}""") }
    }
    @Test fun `toml, ini, env and xml faults are named by line`() {
        assertTrue(ConfigKind.TOML.check("title = \"x\"\n[a]\nn = 1_000\nd = 2026-12-28\n").json!!.contains("1000")); bad("Line 2") { ConfigKind.TOML.check("a = 1\nb = \n") }; bad("Line 2") { ConfigKind.TOML.check("a = 1\na = 2") }
        val i = ConfigKind.INI.check("top=1\n[net]\n; note\nhost = a=b\n  more\nhost: c\n[net]\n"); assertTrue(i.json!!.contains("\"top\": \"1\"")); assertTrue(i.notes[0].contains("Line 6")); assertTrue(i.notes[1].contains("Line 7")); bad("Line 2") { ConfigKind.INI.check("a=1\noops") }; bad("closing ]") { ConfigKind.INI.check("[a") }
        val e = ConfigKind.ENV.check("# x\nexport A=1\nB=\"two words\" # c\nC=two words\nA=3 # note\n"); assertTrue(e.json!!.contains("\"B\": \"two words\"")); assertTrue(e.json!!.contains("\"A\": \"3\"")); assertEquals(2, e.notes.size); bad("no space") { ConfigKind.ENV.check("A = 1") }; bad("not closed") { ConfigKind.ENV.check("A=\"x") }; bad("not a name") { ConfigKind.ENV.check("1A=x") }; bad("NAME=value") { ConfigKind.ENV.check("hello") }
        assertTrue(ConfigKind.XML.check("<?xml version=\"1.0\"?><a><b/><b/></a>").says.contains("3 elements")); bad("Line 2") { ConfigKind.XML.check("<a>\n<b></a>") }; bad("DOCTYPE") { ConfigKind.XML.check("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><a>&x;</a>") }
        bad("nothing here") { ConfigKind.XML.check(" ") }
    }
    /** Worked out separately, in the same order as they are shown. */
    @Test fun `the further answers of the electronics and workshop calculators`() {
        val expected = mapOf(
            "ohm" to listOf(0.30638297872340425, 0.30638297872340425),
            "led" to listOf(0.12),
            "divider" to listOf(3.3333333333333335, 0.16887417218543047),
            "parallel" to listOf(550.0),
            "rc" to listOf(235.0, 3.3862753849339433),
            "reactance" to listOf(31.415926535897935),
            "ac" to listOf(650.5382386902, 323.86911934510005),
            "pwm" to listOf(0.3, 1.0),
            "timer-555" to listOf(76.2461898616, 69.314718056, 52.38095238095239),
            "base-resistor" to listOf(3.0),
            "regulator" to listOf(175.0, 41.666666666666664),
            "opamp" to listOf(-10.0, 20.8278537031645),
            "decibels" to listOf(6.989700043360188, 5.0),
            "transformer" to listOf(0.1),
            "voltage-drop" to listOf(11.328, 5.6, 6.72),
            "awg" to listOf(0.8230468337313146, 20.411961156373756),
            "battery-life" to listOf(864.0),
            "solar" to listOf(200.0),
            "wavelength" to listOf(345.44669293879053, 172.72334646939527),
            "gears" to listOf(3.0, 5.7),
            "belt" to listOf(2000.0, 10.471975511965978),
            "cutting-speed" to listOf(318.3098861837907),
            "tap-drill" to listOf(76.98004215427109),
            "torque" to listOf(36.878107465, 1000.0),
            "motor-power" to listOf(21.356886422919096, 21.06472576956325),
            "cylinder-force" to listOf(989.6016858807848, 120.13248612891991),
            "stress" to listOf(5.0),
            "slope" to listOf(7.142857142857143, 14.0, 14.035668847618199),
            "wheel-speed" to listOf(2042.0352248333654, 489.70751720583183),
        )
        for (c in Calculators.all.filter { it.group == "Electronics" || it.group == "Workshop and mechanical" }) {
            val more = c.formula.more.map { Expression(it.expression).evaluate(c.formula.example) }; val e = expected[c.id.removePrefix("tool:")].orEmpty()
            assertEquals(c.id, e.size, more.size); e.zip(more).forEach { (a, b) -> assertEquals(c.id, a, b, Math.abs(a) * 1e-6) }
        }
    }
}
