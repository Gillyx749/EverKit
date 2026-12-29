package app.everkit.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.abs

class ToolTest {
    private fun calc(s: String, deg: Boolean = false) = Expression(s).evaluate(degrees = deg)

    @Test fun `key derivation gives exactly what Java's own does`() {
        val salt = ByteArray(16) { (it * 17).toByte() }
        for ((p, n) in listOf("a" to 1, "correct horse battery" to 2, "correct horse battery" to 4096, "pässwörd ✓ 日本 🙂" to 1000, "x".repeat(64) to 3, "x".repeat(65) to 3, "long ".repeat(60) to 100)) {
            val want = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(p.toCharArray(), salt, n, 256)).encoded
            assertArrayEquals("$p $n", want, Sealing.deriveKey(p.toCharArray(), salt, n).encoded)
        }
    }

    @Test fun `calculator extras`() {
        assertEquals(180.0, calc("200-10%"), 1e-9); assertEquals(20.0, calc("200*10%"), 1e-9); assertEquals(0.1, calc("10%"), 0.0); assertEquals(120.0, calc("5!"), 0.0); assertEquals(1.0, calc("0!"), 0.0)
        assertEquals(0.5, calc("sin(30)", true), 1e-12); assertEquals(0.0, calc("sin(180)", true), 0.0); assertEquals(-1.0, calc("cos(-180)", true), 0.0); assertEquals(1.0, calc("sin(-270)", true), 0.0); assertEquals(45.0, calc("atan(1)", true), 1e-12)
        assertEquals(1.0, calc("sin(pi/2)"), 0.0); assertEquals(10.0, calc("log2(1024)"), 1e-12)
        listOf("tan(90)" to true, "(-1)!" to false, "2.5!" to false, "171!" to false, "asin(2)" to false).forEach { (s, d) -> assertThrows(s, ExpressionError::class.java) { calc(s, d) } }
        assertEquals("$1,234.57", Quantity.money(1234.565)); assertEquals("−$0.50", Quantity.money(-0.5))
    }

    /** Factors as printed in NIST Special Publication 811, Appendix B.8 and B.9, to the digits given there. */
    @Test fun `conversions match the published factors`() {
        fun check(g: String, from: String, to: String, want: Double) { val u = Units.group(g); val got = Units.convert(u, 1.0, u.unit(from), u.unit(to)); assertTrue("$from to $to gave $got", abs(got / want - 1) < 2.5e-7) }
        check("length", "in", "cm", 2.54); check("length", "mi", "km", 1.609344); check("length", "yd", "m", 0.9144); check("length", "nmi", "km", 1.852)
        check("area", "ac", "ha", 0.40468564224); check("volume", "galus", "l", 3.785412); check("volume", "galuk", "l", 4.54609); check("volume", "flozus", "ml", 29.57353); check("volume", "flozuk", "ml", 28.41306); check("volume", "ptus", "l", 0.4731765)
        check("mass", "lb", "kg", 0.45359237); check("mass", "oz", "g", 28.349523125); check("mass", "tonus", "kg", 907.18474); check("mass", "tonuk", "kg", 1016.0469088)
        check("pressure", "psi", "kpa", 6.894757); check("pressure", "atm", "pa", 101325.0); check("force", "lbf", "n", 4.448222); check("torque", "lbft", "nm", 1.355818)
        check("energy", "btu", "j", 1055.056); check("energy", "kwh", "mj", 3.6); check("energy", "ftlb", "j", 1.355818); check("power", "hp", "w", 745.6999); check("power", "ps", "w", 735.4988)
        check("speed", "kt", "ms", 0.5144444); check("fuel", "mpgus", "kml", 0.4251437); check("fuel", "mpgus", "l100", 235.2146)
        val t = Units.group("temperature"); fun temp(v: Double, a: String, b: String) = Units.convert(t, v, t.unit(a), t.unit(b))
        assertEquals(212.0, temp(100.0, "c", "f"), 1e-9); assertEquals(-40.0, temp(-40.0, "f", "c"), 1e-9); assertEquals(0.0, temp(-273.15, "c", "k"), 1e-9)
        assertThrows(ExpressionError::class.java) { temp(-274.0, "c", "f") }
        assertThrows(ExpressionError::class.java) { Units.group("fuel").let { Units.convert(it, 0.0, it.unit("l100"), it.unit("kml")) } }
    }
    @Test fun `every conversion goes there and back`() {
        for (g in Units.groups) {
            assertEquals(g.units.size, g.units.map { it.id }.toSet().size)
            for (a in g.units) for (b in g.units) assertEquals("${g.id} ${a.id} ${b.id}", 12.5, Units.convert(g, Units.convert(g, 12.5, a, b), b, a), 1e-9)
        }
    }

    @Test fun `every calculator gives the answer in its example`() {
        val ids = Calculators.all.map { it.id } + Tool.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (c in Calculators.all) {
            val f = c.formula
            val used = (listOf(f.expression) + f.more.map { it.expression }).flatMap { Expression(it).variables }.toSet()
            assertEquals(c.id, f.variables.map { it.symbol }.toSet(), used)
            assertEquals(c.id, f.expected, f.solve(f.example), maxOf(1e-9, abs(f.expected) * 1e-6))
            assertEquals(c.id, 1 + f.more.size, f.answers(f.example).size)
            c.see?.let { assertNotNull(c.id, Knowledge.title(it)) }
        }
    }
    /** Worked examples from OpenStax Contemporary Mathematics, chapter 6. */
    @Test fun `money calculators match published examples`() {
        fun answer(id: String, vararg v: Pair<String, Double>) = Calculators.of("tool:$id")!!.formula.answers(mapOf(*v)).first().second
        // The book rounds payments up to the next cent, as lenders do.
        fun payment(p: Double, r: Double, t: Double) = kotlin.math.ceil(Calculators.of("tool:loan")!!.formula.solve(mapOf("p" to p, "r" to r, "t" to t, "n" to 12.0)) * 100) / 100
        assertEquals(524.75, payment(28500.0, 3.99, 5.0), 0.0); assertEquals(1135.18, payment(136700.0, 5.75, 15.0), 0.0)
        // It rounds savings down.
        fun saved(vararg v: Pair<String, Double>) = kotlin.math.floor(Calculators.of("tool:savings")!!.formula.solve(mapOf(*v)) * 100) / 100
        assertEquals(6044.43, saved("p" to 5000.0, "d" to 0.0, "r" to 3.8, "t" to 5.0, "n" to 12.0), 0.0)
        assertEquals(11732.82, saved("p" to 7500.0, "d" to 0.0, "r" to 4.5, "t" to 10.0, "n" to 4.0), 0.0)
        assertEquals(27938.20, saved("p" to 0.0, "d" to 250.0, "r" to 3.75, "t" to 8.0, "n" to 12.0), 0.0)
        assertEquals(60694.77, saved("p" to 0.0, "d" to 2500.0, "r" to 3.4, "t" to 18.0, "n" to 1.0), 0.0)
        // Paying a card month by month has to agree with the formula.
        var left = 5000.0; var months = 0; while (left > 0.005) { left += left * 20 / 1200 - 200; months++ }
        assertEquals("$months months", answer("card", "b" to 5000.0, "r" to 20.0, "m" to 200.0))
        assertThrows(ExpressionError::class.java) { answer("card", "b" to 5000.0, "r" to 20.0, "m" to 50.0) }
    }

    @Test fun `dates count correctly`() {
        val a = LocalDate.of(2024, 2, 28)
        assertEquals(Dates.Gap(2, 2, 0, 0, 2), Dates.between(a, LocalDate.of(2024, 3, 1)))
        assertEquals(366, Dates.between(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)).days)
        for (s in 0L..13) for (n in -23L..23) {
            val from = a.plusDays(s); var slow = from; var left = abs(n)
            while (left > 0) { slow = slow.plusDays(if (n < 0) -1 else 1); if (slow.dayOfWeek.value <= 5) left-- }
            assertEquals("$from $n", slow, Dates.addWeekdays(from, n))
            val to = from.plusDays(abs(n)); assertEquals((0 until abs(n)).count { from.plusDays(it).dayOfWeek.value <= 5 }.toLong(), Dates.between(to, from).weekdays)
        }
    }
}
