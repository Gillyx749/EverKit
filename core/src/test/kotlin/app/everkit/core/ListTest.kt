package app.everkit.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ListTest {
    @get:Rule val tmp = TemporaryFolder()
    private val syd = ZoneId.of("Australia/Sydney")
    private fun t(s: String) = LocalDateTime.parse(s)
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun `lists are kept in the vault and a file that cannot be understood is never written over`() {
        val dir = tmp.newFolder(); val v = Vault.create(FileStorage(dir), "t")
        assertEquals(Shopping(), v.list(ListFile.SHOPPING))
        v.change(ListFile.SHOPPING) { it.add("Milk\n- Bread\n\nmilk") }
        v.change(ListFile.HABITS) { Habits(listOf(Habit("h", "Walk", done = setOf(d("2026-12-27"))))) }
        v.change(ListFile.TAX) { TaxChoice(TaxYear.y2026) }
        v.change(ListFile.WORK) { Work(3000, "w-", d("2026-12-28"), now = Clocked(t("2026-12-28T09:00")), shifts = listOf(Shift(t("2026-12-27T09:00"), t("2026-12-27T17:00"), 30, 3000, "x"))) }
        v.change(ListFile.HOLIDAYS) { Holidays("NSW", listOf(OwnDay(d("2026-12-29"), "Shut"))) }
        v.change(ListFile.CALCULATORS) { OwnCalculators(listOf(OwnCalculator.example)) }
        v.change(ListFile.PLANS) { Plans(listOf(PcPlan("p", "Desk", listOf(PcPart("x", Slot.CPU, "Chip", "300", mapOf("socket" to "AM5"))))), listOf(HostPlan("h", "Box", 16.0, guests = listOf(Guest("g", "web", 2.0))))) }
        v.change(ListFile.REQUESTS) { Requests(listOf(SavedAsk("r", "Status", "GET", "http://nas/status"))) }
        v.change(ListFile.EXTRAS) { Extras(mapOf("card" to kotlinx.serialization.json.JsonPrimitive("x"))) }
        v.change(ListFile.FEEDBACK) { FeedbackList(listOf(Feedback("f", "Timers", "Too quiet\nat night", t("2026-12-28T09:00"), "1.0", FeedbackKind.CHANGE))) }
        v.change(ListFile.SKILLS) { Skills(listOf(Skill("s", "Weld", 1).practise(d("2026-12-28")))) }
        val again = Vault.open(FileStorage(dir)).first
        for (f in ListFile.all) assertNotEquals(f.empty, again.list(f))
        assertEquals(listOf("Milk", "Bread"), again.list(ListFile.SHOPPING).items.map { it.name })
        val file = File(dir, "Records/Lists/Shopping.json")
        for (bad in listOf("{", "[]", "{}", file.readText().replace("everkit-list/1", "everkit-list/2"), """{"format":"everkit-list/1","items":3}""")) {
            file.writeText(bad)
            assertThrows(VaultException::class.java) { again.change(ListFile.SHOPPING) { it.add("Eggs") } }
            assertEquals(bad, file.readText())
        }
    }
    @Test fun `hours are right across midnight, breaks and the night the clocks change`() {
        val w = Work(rate = 3000).on(t("2026-12-28T22:00:40")).breakStart(t("2026-12-29T01:00")).breakEnd(t("2026-12-29T01:30"), syd).breakStart(t("2026-12-29T05:45"))
        assertEquals(435, w.soFar(t("2026-12-29T05:50"), syd)!!.minutes(syd))
        val s = w.off(t("2026-12-29T06:00"), syd); assertNull(s.now)
        assertEquals(Shift(t("2026-12-28T22:00"), t("2026-12-29T06:00"), 45, 3000), s.shifts.single()); assertEquals(435, s.shifts.single().minutes(syd)); assertEquals(21750L, s.shifts.single().pay(syd))
        assertEquals(s, s.off(t("2026-12-29T09:00"), syd))
        // Clocks go back at 3 am on 5 April 2026 and forward at 2 am on 4 October 2026.
        assertEquals(540, Shift(t("2026-04-04T22:00"), t("2026-04-05T06:00")).minutes(syd)); assertEquals(420, Shift(t("2026-10-03T22:00"), t("2026-10-04T06:00")).minutes(syd))
        assertTrue(s.csv(syd).lines()[1].startsWith("2026-12-28,22:00,06:00,45,7.25,0.00,,30.00,0.00,217.50"))
        assertTrue("'=1+1" in Work(shifts = listOf(Shift(t("2026-12-28T09:00"), t("2026-12-28T10:00"), note = "=1+1"))).csv(syd))
    }
    @Test fun `overtime starts after the set hours, and older files still open`() {
        val w = Work(rate = 3000, overAfter = 456, overTimes = 1.5, extra = 1250).on(t("2026-12-28T08:00")).off(t("2026-12-28T17:36"), syd)
        val s = w.shifts.single(); assertEquals(576, s.minutes(syd)); assertEquals(120, s.overtime(syd)); assertEquals(22800L + 9000 + 1250, s.pay(syd))
        assertEquals(0, s.copy(overAfter = 0).overtime(syd)); assertEquals(0, s.copy(overAfter = 600).overtime(syd))
        assertTrue(w.csv(syd).lines()[1].startsWith("2026-12-28,08:00,17:36,0,9.60,2.00,1.5,30.00,12.50,330.50"))
        val old = """{"format":"everkit-list/1","rate":3000,"shifts":[{"from":"2026-12-28T08:00","to":"2026-12-28T09:00","breaks":0,"rate":3000,"note":""}]}"""
        assertEquals(3000L, ListFile.WORK.read(old.toByteArray()).shifts.single().pay(syd)); assertTrue(ListFile.WORK.write(w).decodeToString().contains("everkit-list/2"))
    }
    @Test fun `rosters repeat, nights run on and paydays come round`() {
        val four = Work(pattern = "wwww----", patternFrom = d("2026-12-28"), start = 18 * 60, end = 6 * 60)
        assertTrue(four.works(d("2026-12-31"))); assertFalse(four.works(d("2027-01-01"))); assertTrue(four.works(d("2027-01-05"))); assertFalse(four.works(d("2026-12-27")))
        assertEquals(t("2026-12-31T18:00") to t("2027-01-01T06:00"), four.next(t("2027-01-01T03:00"))); assertEquals(t("2027-01-05T18:00"), four.next(t("2027-01-01T06:00"))!!.first)
        assertNull(Work().next(t("2027-01-01T06:00"))); assertNull(Work(pattern = "--", patternFrom = d("2026-12-28")).next(t("2027-01-01T06:00")))
        val p = Work(paid = d("2026-12-17"), payEvery = 14)
        assertEquals(d("2026-12-31"), p.payday(d("2026-12-28"))); assertEquals(d("2026-12-31"), p.payday(d("2026-12-31"))); assertEquals(d("2026-12-03"), p.payday(d("2026-11-20"))) ; assertNull(Work().payday(d("2026-12-28")))
    }
    @Test fun `a streak skips days off and does not break before today is over`() {
        val m = d("2026-12-28"); assertEquals(DayOfWeek.MONDAY, m.dayOfWeek)
        val h = Habit("a", "Gym", setOf(1, 3, 5), setOf(d("2026-12-21"), d("2026-12-23"), d("2026-12-25")))
        assertEquals(3, h.streak(m)); assertEquals(4, h.tick(m).streak(m)); assertEquals(0, h.streak(d("2026-12-29"))); assertEquals(3, h.tick(m).tick(m).streak(m)); assertEquals(0, Habit("b", "x").streak(m))
    }
    @Test fun `public holidays are left out of working days`() {
        for (s in PublicHolidays.states.keys) for (y in PublicHolidays.years) {
            val l = PublicHolidays.of(s).filter { it.year == y }
            assertTrue("$s $y", l.size in 9..16); assertTrue(d("$y-01-01") in l && d("$y-12-25") in l && d("$y-12-28") in l)
            val easter = if (y == 2026) d("2026-04-05") else d("2027-03-28"); assertTrue(easter.minusDays(2) in l && easter.plusDays(1) in l)
        }
        val nsw = PublicHolidays.of("NSW")
        assertEquals(d("2026-12-29"), Dates.addWeekdays(d("2026-12-24"), 1, nsw)); assertEquals(d("2026-12-28"), Dates.addWeekdays(d("2026-12-24"), 2)); assertEquals(d("2027-01-04"), Dates.addWeekdays(d("2026-12-31"), 1, nsw))
        assertEquals(d("2026-12-24"), Dates.addWeekdays(d("2026-12-29"), -1, nsw)); assertEquals(d("2027-03-30"), Dates.addWeekdays(d("2027-03-25"), 1, nsw)); assertEquals(d("2026-12-24"), Dates.addWeekdays(d("2026-12-24"), 0, nsw))
        assertEquals(3, Dates.holidays(d("2026-12-24"), d("2027-01-02"), nsw)); assertEquals(0, Dates.holidays(d("2026-12-24"), d("2026-12-25"), nsw))
    }
    @Test fun `tax agrees with the figures the tax office gives`() {
        fun before(y: TaxYear, i: Double) = y.on(i, false).let { it.tax + it.offset }
        for ((i, want) in listOf(18_200.0 to 0.0, 45_000.0 to 4_020.0, 135_000.0 to 31_020.0, 190_000.0 to 51_370.0)) assertEquals(want, before(TaxYear.y2027, i), 0.001)
        for ((i, want) in listOf(45_000.0 to 4_288.0, 135_000.0 to 31_288.0, 190_000.0 to 51_638.0)) assertEquals(want, before(TaxYear.y2026, i), 0.001)
        assertEquals(98.90, TaxYear.y2026.on(29_000.0, false).medicare, 0.001); assertEquals(0.0, TaxYear.y2026.on(28_011.0, false).medicare, 0.0); assertEquals(1_600.0, TaxYear.y2026.on(80_000.0, false).medicare, 0.001)
        assertEquals(700.0, TaxYear.y2027.on(37_500.0, false).offset, 0.001); assertEquals(325.0, TaxYear.y2027.on(45_000.0, false).offset, 0.001); assertEquals(0.0, TaxYear.y2027.on(66_667.0, false).offset, 0.001); assertEquals(0.0, TaxYear.y2027.on(20_000.0, false).tax, 0.0)
        assertEquals(9_028.0, TaxYear.y2027.on(129_717.0, true).loan, 0.5); assertEquals(8_700.0, TaxYear.y2026.on(125_000.0, true).loan, 0.001); assertEquals(20_000.0, TaxYear.y2027.on(200_000.0, true).loan, 0.001); assertEquals(0.0, TaxYear.y2027.on(69_528.0, true).loan, 0.0)
        assertEquals(TaxYear.y2027.steps, TaxYear.steps("18,200 15%\n45000 30\n\n$135000 37\n190000 45")); assertNull(TaxYear.steps("45000 30\n18200 15")); assertNull(TaxYear.steps("a b")); assertNull(TaxYear.steps(""))
    }
}
