package app.everkit.core

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PlanTest {
    private val sydney = ZoneId.of("Australia/Sydney")
    private fun file(vararg events: String) = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + events.joinToString("") { "BEGIN:VEVENT\r\n" + it.trimIndent().replace("\n", "\r\n") + "\r\nEND:VEVENT\r\n" } + "END:VCALENDAR\r\n"

    @Test fun `events from other calendars come out on this clock`() {
        val (l, failed) = CalendarFile.read("\uFEFFBEGIN:VCALENDAR\nBEGIN:VTIMEZONE\nTZID:X\nBEGIN:STANDARD\nDTSTART:19700101T000000\nEND:STANDARD\nEND:VTIMEZONE\n" + file(
            "UID:a\nSUMMARY:Dentist\\, check up\nDTSTART:20270105T230000Z\nDTEND:20270105T234500Z\nLOCATION:12 High St\nDESCRIPTION:Bring\\nthe card\nBEGIN:VALARM\nDESCRIPTION:not this\nTRIGGER:-PT15M\nEND:VALARM",
            "UID:b\nSUMMARY;LANGUAGE=en:Long\n  title\nDTSTART;TZID=\"AUS Eastern Standard Time\":20270706T090000\nRRULE:FREQ=WEEKLY;INTERVAL=1;BYDAY=TU;WKST=MO",
            "UID:c\nSUMMARY:Birthday\nDTSTART;VALUE=DATE:20270228\nDTEND;VALUE=DATE:20270301\nRRULE:FREQ=YEARLY",
            "UID:d\nSUMMARY:Odd one\nDTSTART;TZID=Nowhere/Here:20270301T080000\nRRULE:FREQ=MONTHLY;BYDAY=1MO",
            "UID:e\nSUMMARY:Off\nSTATUS:CANCELLED\nDTSTART:20270101T080000Z", "UID:f\nSUMMARY:Broken\nDTSTART:soon", "UID:g\nSUMMARY:Perth\nDTSTART;TZID=Australia/Perth:20270110T120000",
        ).removePrefix("BEGIN:VCALENDAR\r\n"), sydney)
        assertEquals(1, failed); val by = l.associateBy { it.uid }
        assertEquals(setOf("a", "b", "c", "d", "g"), by.keys)
        by.getValue("a").run { assertEquals("Dentist, check up", title); assertEquals(LocalDate.of(2027, 1, 6), date); assertEquals(LocalTime.of(10, 0), time); assertEquals(45, minutes); assertEquals("Where: 12 High St\n\nBring\nthe card", details); assertNull(caution) }
        by.getValue("b").run { assertEquals("Long title", title); assertEquals(LocalTime.of(9, 0), time); assertEquals(Repeat.WEEKLY, repeat); assertNull(caution) }
        by.getValue("c").run { assertNull(time); assertEquals(Repeat.YEARLY, repeat); assertNull(caution) }
        by.getValue("d").run { assertEquals(Repeat.NONE, repeat); assertEquals(LocalTime.of(8, 0), time); assertTrue(caution!!.contains("Nowhere/Here") && caution!!.contains("cannot follow")) }
        assertEquals(LocalTime.of(15, 0), by.getValue("g").time)
        assertThrows(VaultException::class.java) { CalendarFile.read("hello", sydney) }
        assertEquals(0, CalendarFile.read("BEGIN:VCALENDAR\nEND:VCALENDAR", sydney).first.size)
    }
    @Test fun `what is written comes back the same, with short lines`() {
        val l = listOf(CalendarEvent("1@everkit", "Täglich ünterwegs, " + "ä".repeat(90) + "; and \\ more", LocalDate.of(2027, 1, 5), LocalTime.of(9, 30), 15, Repeat.DAILY, "one\ntwo"),
            CalendarEvent("2@everkit", "Rent", LocalDate.of(2027, 2, 28), null, 0, Repeat.MONTHLY), CalendarEvent("3@everkit", "Once", LocalDate.of(2027, 3, 1)))
        val t = CalendarFile.write(l, Instant.EPOCH, mapOf("2@everkit" to LocalDate.of(2027, 1, 31)))
        assertTrue(t.contains("RRULE:FREQ=MONTHLY;BYMONTHDAY=28,29,30,31;BYSETPOS=-1\r\n")); assertTrue(t.split("\r\n").all { it.toByteArray().size <= 75 }); assertFalse(t.replace("\r\n", "").contains('\n'))
        assertEquals(l to 0, CalendarFile.read(t, sydney))
        assertEquals(LocalDate.of(2027, 3, 28), l[1].toTask(LocalDate.of(2027, 3, 1)).run { assertEquals(l[1].date, anchor); due })
        val task = l[1].toTask(LocalDate.of(2027, 1, 1)).copy(anchor = LocalDate.of(2027, 1, 31)); assertEquals("2@everkit", TaskFormat.parse(TaskFormat.write(task.copy(id = "00000000-0000-4000-8000-000000000000"))).calendarUid())
        assertEquals(listOf(LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 31), LocalDate.of(2027, 4, 30)), task.dates(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 4, 30)))
    }
    @Test fun `sums can choose, and 2x means 2 times x`() {
        fun v(s: String, vararg p: Pair<String, Double>) = Expression(s).evaluate(mapOf(*p))
        assertEquals(10.0, v("2x+4", "x" to 3.0), 0.0); assertEquals(18.0, v("2x^2", "x" to 3.0), 0.0); assertEquals(12.0, v("3(x+1)", "x" to 3.0), 0.0); assertEquals(3.0, v("log2(8)"), 1e-12); assertEquals(2000.0, v("2e3"), 0.0); assertEquals(6.0, v("(1+2)(2)"), 0.0)
        assertEquals(5.0, v("if(a > 0, 10/a, 0)", "a" to 2.0), 0.0); assertEquals(0.0, v("if(a > 0, 10/a, 0)", "a" to 0.0), 0.0)
        assertEquals(1.0, v("if(and(a >= 2, or(a = 5, not(a = 3))), 1, 0)", "a" to 2.0), 0.0); assertEquals(3.0, v("max(1, min(3, 9), 2)"), 0.0)
        for (bad in listOf("if(1,2)", "min()", "if 1", "min", "1 > 2", "max(1,", "not(1,2)")) assertThrows(bad, ExpressionError::class.java) { v(bad) }
    }
    @Test fun `own calculators say what is wrong, work, and can be passed on`() {
        val c = OwnCalculator.example
        assertNull(c.fault()); assertEquals("$452.10", c.formula().answers(c.formula().example)[0].second)
        assertEquals("$150.00", c.formula().answers(mapOf("m" to 0.0, "u" to 0.0, "h" to 1.0, "r" to 65.0, "g" to 1.0))[0].second)
        val back = OwnCalculator.read(c.copy(id = "old").share(), "new"); assertEquals(c.copy(id = "new"), back)
        assertTrue(c.copy(inputs = c.inputs.drop(1)).fault()!!.contains("“m”")); assertTrue(c.copy(inputs = c.inputs + c.inputs[0]).fault()!!.contains("same short name"))
        assertTrue(c.copy(inputs = listOf(OwnInput("pi", "Pie"))).fault()!!.contains("already has a meaning")); assertTrue(c.copy(results = listOf(OwnResult("A", "m*("))).fault()!!.startsWith("In “A”"))
        assertThrows(VaultException::class.java) { OwnCalculator.read("{}", "x") }; assertThrows(VaultException::class.java) { OwnCalculator.read("words", "x") }
        assertEquals(listOf(Pick("Hard wood", 12.5), Pick("Pine", 4.0)), OwnCalculator.picks("Hard wood 12.5\n\nPine 4")); assertNull(OwnCalculator.picks("Pine")); assertNull(OwnCalculator.picks("12"))
        val file = ListFile.CALCULATORS; assertEquals(OwnCalculators(listOf(back)), file.read(file.write(OwnCalculators(listOf(back)))))
    }
    @Test fun `curves are measured`() {
        val q = Graph.curve("y = x^2 - 4", false); val inv = Graph.curve("1/x", false)
        assertEquals(listOf(-2.0, 2.0), Graph.crossings(-10.0, 10.0, f = q::at).map { Math.round(it * 1e9) / 1e9 })
        assertEquals("a gap is not a crossing", emptyList<Double>(), Graph.crossings(-10.1, 10.0, f = inv::at)); assertEquals(emptyList<Double>(), Graph.crossings(0.1, 3.0) { kotlin.math.tan(it) })
        assertEquals(listOf(0.0, 180.0, 360.0), Graph.crossings(0.0, 360.0, f = Graph.curve("sin(x)", true)::at).map { Math.round(it * 1e6) / 1e6 })
        val (low, high) = Graph.height(listOf(Graph.sample(inv, -10.0, 10.0, 401))); assertTrue("$low $high", high < 20 && low > -20)
        assertTrue(Graph.curve("sqrt(x)", false).at(-1.0).isNaN()); assertEquals(listOf(-10.0, -5.0, 0.0, 5.0, 10.0), Graph.ticks(-10.0, 10.0, 4)); assertEquals(listOf(0.1, 0.2, 0.3), Graph.ticks(0.05, 0.35, 3))
        assertThrows(ExpressionError::class.java) { Graph.curve("a*x", false) }; Graph.height(listOf(doubleArrayOf(3.0, 3.0))).let { assertTrue(it.first < 3 && it.second > 3) }
    }
    @Test fun `an event is as long going out as it was coming in`() {
        val e = CalendarEvent("u", "Dentist", LocalDate.of(2027, 1, 4), java.time.LocalTime.of(9, 0), 30); val t = e.toTask(LocalDate.of(2026, 12, 28)).copy(id = "00000000-0000-4000-8000-000000000001")
        assertEquals(30, TaskFormat.parse(TaskFormat.write(t)).toEvent()!!.minutes); assertEquals(15, t.copy(extra = emptyMap()).toEvent()!!.minutes)
    }
}
