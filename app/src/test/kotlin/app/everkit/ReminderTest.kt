package app.everkit

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.everkit.core.IntervalPlan
import app.everkit.core.FileStorage
import app.everkit.core.Repeat
import app.everkit.core.Task
import app.everkit.core.TaskFile
import app.everkit.core.Vault
import app.everkit.data.ReminderReceiver
import app.everkit.data.Reminders
import app.everkit.data.RingService
import app.everkit.data.Timers
import app.everkit.data.VaultState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class ReminderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<EverKitApp>()
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val notices get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private fun file(id: String, at: LocalDateTime, repeat: Repeat = Repeat.NONE) = TaskFile("p/$id",
        Task(id, "Task $id", created = Instant.EPOCH, updated = Instant.EPOCH).withSchedule(at.toLocalDate(), at.toLocalTime(), repeat), "", 0, 0)
    private val now = LocalDateTime.now().withNano(0)
    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun receive(what: String?, id: String? = null) = ReminderReceiver().onReceive(app, Intent().putExtra(Reminders.WHAT, what).putExtra(Reminders.ID, id))

    @Test fun `next alarm, one notice each, and none after ticking`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val r = Reminders(app); val late = file("a", now.minusMinutes(5)); val soon = file("b", now.plusHours(1)); val far = file("c", now.plusDays(3))
        Reminders(app) { ms(now.minusMinutes(10)) }.sync(listOf(far, late, soon)) // set while it was still to come
        assertEquals(0, notices.size()); r.due() // the phone was off when it came due
        assertEquals(1, notices.size()); assertEquals("Task a", notices.allNotifications.single().extras.getString(Notification.EXTRA_TITLE))
        assertEquals(ms(soon.task.reminderAt!!), alarms.scheduledAlarms.single().triggerAtTime)
        app.getSystemService(NotificationManager::class.java).cancelAll()
        r.sync(listOf(far, late, soon)); receive(null) // a restart must not show it again
        assertEquals(0, notices.size())
        r.sync(listOf(soon.copy(task = soon.task.copy(doneAt = Instant.now()))))
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun `snooze comes back in ten minutes and ticking clears the notice`() {
        val r = Reminders(app); val a = file("a", now.minusMinutes(1))
        Reminders(app) { ms(now.minusMinutes(5)) }.sync(listOf(a)); r.due(); assertEquals(1, notices.size())
        receive(Reminders.SNOOZE, "a"); assertEquals(0, notices.size())
        assertEquals(System.currentTimeMillis() + 600_000.0, alarms.scheduledAlarms.single().triggerAtTime.toDouble(), 5_000.0)
        r.sync(listOf(a)); assertEquals(1, alarms.scheduledAlarms.size)
        r.sync(emptyList()); assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun `a reminder set for a time already gone gives no notice, but one for this minute does`() {
        val r = Reminders(app); r.sync(listOf(file("a", now.minusMinutes(5)))); assertEquals(0, notices.size())
        r.sync(listOf(file("b", now.minusSeconds(20)))); assertEquals(1, notices.size())
    }

    @Test fun `without permission for exact alarms a reminder is still set`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        Reminders(app).sync(listOf(file("a", now.plusHours(1)))); assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test fun `opening a copied vault does not fire old reminders, and Done in the notice ticks the to-do`() {
        val dir = tmp.newFolder("v"); val v = Vault.create(FileStorage(dir), "t")
        val old = file("x", now.minusDays(2), Repeat.WEEKLY).task; v.createTask(old)
        runBlocking { app.repository.choose(Uri.fromFile(dir)) }
        assertEquals(0, notices.size()); assertEquals(0, alarms.scheduledAlarms.size)
        val t = (app.repository.state.value as VaultState.Open).tasks.single()
        receive(Reminders.DONE, t.task.id)
        val until = System.currentTimeMillis() + 5000
        // The alarm is the last step, so once it is set the file is finished too.
        while (alarms.scheduledAlarms.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)
        fun due() = Vault.open(FileStorage(dir)).first.scan().tasks.single().task.due
        assertEquals(now.toLocalDate().plusDays(5), due())
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test fun `a timer sets one alarm, rings once, and can go on for a minute more`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        var t = 1_000_000L; val timers = Timers(app) { t }
        timers.add("Tea", 180_000); timers.add("Eggs", 60_000)
        assertEquals(1_060_000L, alarms.scheduledAlarms.single().triggerAtTime)
        val (tea, eggs) = timers.list.value.map { it.id }
        t += 30_000; timers.pause(eggs); assertEquals(30_000L, timers.list.value[1].left); assertEquals(1_180_000L, alarms.scheduledAlarms.single().triggerAtTime)
        t += 500_000; timers.due(); timers.due()
        assertEquals("Tea", notices.allNotifications.single().extras.getString(Notification.EXTRA_TITLE)); assertTrue(alarms.scheduledAlarms.isEmpty())
        assertTrue(notices.allNotifications.single().flags and Notification.FLAG_INSISTENT != 0)
        assertEquals(timers.list.value, Timers(app) { t }.list.value) // kept when the app is closed
        timers.minute(tea); assertEquals(0, notices.size()); assertEquals(t + 60_000, alarms.scheduledAlarms.single().triggerAtTime)
        timers.reset(tea); assertEquals(180_000L, timers.list.value[0].left); timers.start(eggs); assertEquals(t + 30_000, timers.list.value[1].endsAt)
        timers.watchStart(); t += 1500; timers.watchLap(); t += 500; timers.watchStop(); t += 9000; assertEquals(2000L, timers.watch.value.elapsed(t)); assertEquals(listOf(1500L), timers.watch.value.laps)
        assertEquals("1:02:03", Timers.show(3_723_000)); assertEquals("0:01", Timers.show(1)); assertEquals("0:02.0", Timers.showTenths(2000))
    }

    @Test fun `intervals announce each part once and end by themselves`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        var t = 1_000_000L; val timers = Timers(app) { t }
        fun said() = notices.allNotifications.singleOrNull()?.extras?.run { getString(Notification.EXTRA_TITLE) + " " + getString(Notification.EXTRA_TEXT) }
        timers.begin(IntervalPlan("Test", 20, 10, 2)); assertEquals(1_020_000L, alarms.scheduledAlarms.single().triggerAtTime); assertNull(said())
        t += 5000; timers.due(); assertNull(said()); assertEquals(1_020_000L, alarms.scheduledAlarms.single().triggerAtTime)
        t += 15_000; timers.due(); assertEquals("Rest 0:10, round 1 of 2", said()); assertEquals(1_030_000L, alarms.scheduledAlarms.single().triggerAtTime)
        assertEquals(timers.round.value, Timers(app) { t }.round.value)
        timers.roundPause(); assertTrue(alarms.scheduledAlarms.isEmpty()); t += 100_000; timers.due(); timers.roundResume(); assertEquals(t + 10_000, alarms.scheduledAlarms.single().triggerAtTime)
        timers.add("Tea", 4000); assertEquals(t + 4000, alarms.scheduledAlarms.single().triggerAtTime); timers.remove(timers.list.value.single().id)
        timers.roundSkip(); assertEquals(2, timers.round.value!!.at(t)!!.phase.round); assertEquals(t + 20_000, alarms.scheduledAlarms.single().triggerAtTime)
        t += 60_000; timers.due(); assertEquals("All done Test: 2 rounds", said()); assertNull(timers.round.value); assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun `a timer that ends is rung by its own service, and Stop takes sound and notice away`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val timers = (app as EverKitApp).timers
        timers.list.value.forEach { timers.remove(it.id) }
        timers.add("Tea", -1000); timers.add("Eggs", -1000); timers.due()
        assertEquals(2, timers.ringing().size); assertEquals(2, notices.size())
        assertNull("the notice itself has no sound, because Android drops it on vibrate", app.getSystemService(android.app.NotificationManager::class.java).getNotificationChannel("timer-ring").sound)
        val service = org.robolectric.Robolectric.buildService(RingService::class.java).create().startCommand(0, 1)
        val held = org.robolectric.Shadows.shadowOf(service.get()); assertEquals("Tea", held.lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE))
        timers.reset(timers.list.value[0].id); service.startCommand(0, 2)
        assertEquals("Eggs", held.lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE)); assertFalse(held.isStoppedBySelf)
        timers.reset(timers.list.value[1].id); assertTrue(held.isStoppedBySelf); assertEquals(0, notices.size())
        service.destroy(); assertNull(RingService.live)
        // Stopped before Android got round to starting it.
        val late = org.robolectric.Robolectric.buildService(RingService::class.java).create().startCommand(0, 1); assertTrue(org.robolectric.Shadows.shadowOf(late.get()).isStoppedBySelf); late.destroy()
        timers.list.value.forEach { timers.remove(it.id) }
    }
}
