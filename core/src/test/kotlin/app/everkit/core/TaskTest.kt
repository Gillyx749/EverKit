package app.everkit.core

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class TaskTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dir: File
    private lateinit var v: Vault
    private val now = Instant.parse("2026-12-28T00:00:00Z")
    private fun d(s: String) = LocalDate.parse(s)
    private fun task(title: String = "Bins") = Task("", title, created = now, updated = now)
    private fun reopen(at: File = dir) = Vault.open(FileStorage(at)).first
    @Before fun setup() { dir = tmp.newFolder("v"); v = Vault.create(FileStorage(dir), "t") }

    @Test fun `every field survives a copied vault`() {
        val n = v.createNote("N", "x")
        val t = v.createTask(task("Say \"hi\"\n日本").copy(details = "a\nb", priority = Priority.HIGH, links = listOf(n.note.id), lastDone = now)
            .withSchedule(d("2027-01-31"), LocalTime.of(7, 30), Repeat.MONTHLY))
        assertTrue(v.prepareForCopy().ok)
        val copy = File(tmp.root, "c"); dir.copyRecursively(copy)
        assertEquals(t.task, reopen(copy).scan().tasks.single().task)
        assertTrue(reopen(copy).verifyCopy()!!.ok)
    }

    @Test fun `fields from a newer version are kept`() {
        val t = v.createTask(task()); val f = File(dir, t.path)
        f.writeText(f.readText().replaceFirst("{", "{\n \"colour\": {\"r\": 1},"))
        v.saveTask(v.scan().tasks.single(), v.scan().tasks.single().task.copy(title = "New"))
        assertTrue("\"colour\"" in f.readText() && "New" in f.readText())
    }

    @Test fun `repeats count from the first date`() {
        fun next(a: String, r: Repeat, after: String) = nextDate(d(a), r, d(after)).toString()
        assertEquals("2027-02-28", next("2027-01-31", Repeat.MONTHLY, "2027-01-31"))
        assertEquals("2027-03-31", next("2027-01-31", Repeat.MONTHLY, "2027-02-28"))
        assertEquals("2029-02-28", next("2028-02-29", Repeat.YEARLY, "2028-02-29"))
        assertEquals("2032-02-29", next("2028-02-29", Repeat.YEARLY, "2031-03-01"))
        assertEquals("2027-01-05", next("2026-12-01", Repeat.WEEKLY, "2026-12-29"))
        assertEquals("2026-12-29", next("2016-01-01", Repeat.DAILY, "2026-12-28"))
        assertEquals("2027-05-01", next("2027-05-01", Repeat.WEEKLY, "2026-12-28"))
        for (r in Repeat.entries - Repeat.NONE) for (i in 0L..800L step 7) {
            val after = d("2027-01-31").plusDays(i); val n = nextDate(d("2027-01-31"), r, after)
            assertTrue(n > after)
            assertTrue("$r $after $n", generateSequence(0L) { it + 1 }.map { k -> when (r) { Repeat.DAILY -> d("2027-01-31").plusDays(k); Repeat.WEEKLY -> d("2027-01-31").plusWeeks(k); Repeat.MONTHLY -> d("2027-01-31").plusMonths(k); else -> d("2027-01-31").plusYears(k) } }.first { it > after } == n)
        }
    }

    @Test fun `a completed date ticks it off`() {
        val now = Instant.parse("2026-12-30T01:00:00Z"); val day = LocalDate.parse("2026-12-20"); val t = Task("", "Seal", created = now, updated = now)
        val f = t.finishedOn(day, now); assertTrue(f.done); assertEquals(day, f.completed); assertTrue(f.finishedOn(null, now).done)
        assertFalse(t.withSchedule(day, null, Repeat.WEEKLY).finishedOn(day, now).done)
    }

    @Test fun `ticking`() {
        val once = task().withSchedule(d("2026-12-28"), LocalTime.NOON, Repeat.NONE)
        val done = once.ticked(now, d("2026-12-28"))
        assertTrue(done.done); assertNull(done.reminderAt); assertFalse(done.ticked(now, d("2026-12-28")).done)
        val monthly = task().withSchedule(d("2026-10-31"), LocalTime.NOON, Repeat.MONTHLY).ticked(now, d("2026-12-28"))
        assertEquals(d("2026-12-31"), monthly.due); assertFalse(monthly.done); assertEquals(d("2026-10-31"), monthly.anchor)
        assertEquals("early tick skips the coming date", d("2027-01-31"), monthly.ticked(now, d("2026-12-28")).due)
        val none = monthly.withSchedule(null, LocalTime.NOON, Repeat.MONTHLY)
        assertNull(none.remind); assertEquals(Repeat.NONE, none.repeat); assertNull(none.anchor)
    }

    @Test fun `outside edits, copies and unreadable to-dos are kept`() {
        val t = v.createTask(task()); val f = File(dir, t.path)
        f.writeText(f.readText().replace("Bins", "PC")); val (_, conflict) = v.saveTask(t, t.task.copy(title = "Phone"))
        assertTrue(conflict)
        assertEquals(setOf("PC", "Phone (conflict)"), v.scan().tasks.map { it.task.title }.toSet())
        f.copyTo(File(dir, "Records/Tasks/copy.json")); File(dir, "Records/Tasks/odd.json").writeText("{\"format\":\"everkit-task/2\"}")
        val s = v.scan(); assertEquals(2, s.tasks.size); assertEquals(2, s.problems.size)
    }

    @Test fun `delete only from trash`() {
        val t = v.createTask(task()); assertThrows(VaultException::class.java) { v.deleteTaskForever(t) }
        val (b, _) = v.saveTask(t, t.task.copy(trashedAt = now)); v.deleteTaskForever(b); assertTrue(v.scan().tasks.isEmpty())
    }

    @Test fun `attachments`() {
        val a = v.attach("site photo.JPG", "one".byteInputStream()); val b = v.attach("Site Photo.jpg", "two".byteInputStream())
        assertEquals("Attachments/site photo.JPG", a); assertEquals("Attachments/Site Photo (2).jpg", b)
        assertEquals("Attachments/passwd", v.attach("../../etc/passwd", "x".byteInputStream()))
        val n = v.createNote("N", "x", attachments = listOf(a), links = listOf("id")); val e = v.saveNote(n, "N", "y", emptyList()).file
        val got = reopen().scan().notes.single().note
        assertEquals(e.note, got); assertEquals(listOf(a), got.attachments); assertEquals(listOf("id"), got.links)
        assertEquals("one", File(dir, a).readText())
    }

    @Test fun `a cut short attachment is removed`() {
        val broken = object : InputStream() { var n = 0; override fun read() = if (n++ < 10_000) 65 else throw IOException("unplugged") }
        assertThrows(IOException::class.java) { v.attach("big.bin", broken) }
        assertTrue(File(dir, "Attachments").list()!!.isEmpty())
        // The app is killed instead, so nothing tidies up until the next start.
        File(dir, "Attachments/half.bin").writeText("ha"); File(dir, "Attachments/mine.txt").writeText("keep")
        File(dir, "AppData/Journal/x.importing.json").writeText("{\"target\":\"Attachments/half.bin\"}")
        reopen(); assertEquals(listOf("mine.txt"), File(dir, "Attachments").list()!!.toList())
        assertTrue(File(dir, Vault.JOURNAL).list()!!.isEmpty())
    }
}
