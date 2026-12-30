package app.everkit.core
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
class WorkClockTest {
    private val z = ZoneId.of("Australia/Sydney"); private fun t(s: String) = LocalDateTime.parse("2026-12-30T$s")
    @Test fun `the clock counts seconds from the tap and stands still on a break`() {
        var w = Work().on(t("09:00:40")); assertEquals(0, w.seconds(t("09:00:40"), z)); assertEquals(65, w.seconds(t("09:01:45"), z))
        w = w.breakStart(t("10:00:40")); assertEquals(3600, w.seconds(t("10:20:00"), z))
        w = w.breakEnd(t("10:30:55"), z); assertEquals(3600, w.seconds(t("10:30:55"), z)); assertEquals(30 to 15, w.now!!.breaks to w.now!!.breakSeconds); assertEquals(3601, w.seconds(t("10:30:56"), z))
        val s = w.off(t("17:00:10"), z).shifts.single(); assertEquals(t("09:00:00"), s.from); assertEquals(t("17:00:00"), s.to); assertEquals(30, s.breaks); assertEquals(450, s.minutes(z))
    }
    @Test fun `a shift begun in an older version carries on`() { val w = Work(now = Clocked(t("09:00:00"), breaks = 10)); assertEquals(3000, w.seconds(t("10:00:00"), z)) }
    @Test fun `sayings are all different`() { assertTrue(Sayings.all.size > 80); assertEquals(Sayings.all.size, Sayings.all.toSet().size); assertTrue(Sayings.all.none { it.isBlank() || it != it.trim() }) }
}
