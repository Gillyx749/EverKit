package com.budgethq.app

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.budgethq.core.*
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

enum class AlertKind(val label: String, val about: String?, val channel: String) {
    BILLS("Bills", "Due soon or overdue", "bills"), PAY("Paydays", null, "bills"), DEBTS("Debt repayments", null, "bills"),
    SHORT("Running short", "When the next two weeks dip below your safety buffer", "plans"), GOALS("Goals falling behind", "Mondays only", "plans"),
    OWN("My reminders", null, "own"),
}

object Reminders {
    data class Alert(val kind: AlertKind, val text: String)
    val channels = listOf("bills" to "Budget: bills and paydays", "plans" to "Budget: plans", "own" to "Budget: my reminders")

    /** Checks once a day at about the chosen hour. Android may run it later to save battery. */
    fun schedule(c: Context, s: Settings) {
        val wm = WorkManager.getInstance(c)
        if (!s.reminders) { wm.cancelUniqueWork("budget"); wm.cancelUniqueWork("budget-later"); return }
        // An exact time, not a delay: updating existing work counts a delay from when it was first booked. Each run books the next, which also handles daylight saving.
        val at = nextRun(LocalDateTime.now(), s.remindHour).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        wm.enqueueUniquePeriodicWork("budget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<ReminderWorker>(24, TimeUnit.HOURS).setNextScheduleTimeOverride(at).build())
    }
    fun nextRun(now: LocalDateTime, hour: Int): LocalDateTime = now.toLocalDate().atTime(hour, 0).let { if (it.isAfter(now)) it else it.plusDays(1) }
    fun later(c: Context, wait: Duration) { WorkManager.getInstance(c).enqueueUniqueWork("budget-later", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(wait).build()) }

    /** Null outside quiet hours, otherwise when they end. The same start and end means no quiet hours. */
    fun quietUntil(now: LocalDateTime, from: Int, to: Int): LocalDateTime? {
        val h = now.hour; val quiet = if (from <= to) h in from until to else h >= from || h < to; if (!quiet) return null
        val end = now.toLocalDate().atTime(to, 0); return if (end.isAfter(now)) end else end.plusDays(1)
    }

    private fun file(c: Context) = File(c.noBackupFilesDir, "budget-alerts.json")
    /** Works out the next two months of notices now, because the records may be locked when the time comes. Names and amounts are only left here if the owner chose to show them. */
    fun plan(c: Context, b: Books, s: Settings) {
        if (!s.reminders || b.self == null) { file(c).delete(); return }
        val today = LocalDate.now(); val o = JSONObject()
        for (n in 0L until 60) { val d = today.plusDays(n); val l = alerts(b, d, s); if (l.isNotEmpty()) o.put(d.toString(), JSONArray(l.map { JSONObject().put("channel", it.kind.channel).put("text", if (s.remindDetails) it.text else "") })) }
        file(c).writeText(o.toString())
    }
    fun planned(c: Context, day: LocalDate): List<Pair<String, String>> { val a = runCatching { JSONObject(file(c).readText()).optJSONArray(day.toString()) }.getOrNull() ?: return emptyList(); return (0 until a.length()).map { a.getJSONObject(it).run { getString("channel") to getString("text") } } }
    fun forget(c: Context) { file(c).delete() }

    fun alerts(b: Books, today: LocalDate, s: Settings): List<Alert> = buildList<Alert> {
        fun whenIs(d: LocalDate, late: String) = ChronoUnit.DAYS.between(today, d).let { n -> when { n < 0 -> "$late ${d.nice}"; n == 0L -> "is due today"; n == 1L -> "is due tomorrow"; else -> "is due in $n days" } }
        val until = today.plusDays(s.remindDays.toLong())
        for (u in CashFlow.upcoming(b, today, until)) if (u.expense.payerId == b.self?.id && !(u.confirmed && u.expense.autoPay && u.due.isBefore(today)))
            add(Alert(AlertKind.BILLS, "${u.expense.name} ${if (u.confirmed) "" else "(estimate) "}${u.amount.money} ${whenIs(u.due, if (u.confirmed) "was due" else "was expected")}"))
        b.incomes.filter { it.active && it.participantId == b.self?.id && !it.nextDate.isAfter(today) }.forEach { add(Alert(AlertKind.PAY, "${it.name}: payday. Confirm it when it arrives")) }
        for (d in b.debts) if (d.inForecast) b.accounts.firstOrNull { it.id == d.accountId && !it.archived }?.let { a -> Debts.repayments(b, d, today, until).forEach { r -> add(Alert(AlertKind.DEBTS, "${a.name} repayment ${r.payment.money} ${whenIs(r.date, "was due")}")) } }
        if (b.accounts.isNotEmpty()) CashFlow.safeToSpend(b, today, today.plusDays(14), Mode.EXPECTED, s.buffer).let { x -> if (x.amount < 0) add(Alert(AlertKind.SHORT, "Projected to be short by ${(-x.amount).money} on ${x.shortfallOn!!.nice}")) }
        if (today.dayOfWeek == java.time.DayOfWeek.MONDAY) Goals.all(b, today).filter { it.onTrack == false }.forEach { add(Alert(AlertKind.GOALS, "${it.bucket.name} is behind its target date")) }
        b.reminders.filter { !it.done && !it.date.isAfter(today) }.forEach { add(Alert(AlertKind.OWN, it.title + if (it.date.isBefore(today)) " (since ${it.date.nice})" else "")) }
    }.filter { it.kind.name !in s.remindOff }
}

/** "Remind me later" on a notification: clears it and checks again in three hours. */
class SnoozeReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { (1..3).forEach { NotificationManagerCompat.from(c).cancel("budget", it) }; Reminders.later(c, Duration.ofHours(3)) }
}

class ReminderWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext; val s = Prefs(c, false).now()
        if (!s.reminders) return Result.success()
        Reminders.schedule(c, s)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val now = LocalDateTime.now(); Reminders.quietUntil(now, s.quietFrom, s.quietTo)?.let { if (Duration.between(now, it) < Duration.ofHours(24)) Reminders.later(c, Duration.between(now, it)); return Result.success() }
        val open = PendingIntent.getActivity(c, 0, c.packageManager.getLaunchIntentForPackage(c.packageName)!!, PendingIntent.FLAG_IMMUTABLE); val snooze = PendingIntent.getBroadcast(c, 1, Intent(c, SnoozeReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val all = Reminders.planned(c, LocalDate.now()).groupBy({ it.first }, { it.second })
        Reminders.channels.forEachIndexed { id, (ch, name) -> val l = all[ch] ?: return@forEachIndexed
            val n = NotificationCompat.Builder(c, ch).setSmallIcon(R.drawable.budget_stat).setContentTitle(if (s.remindDetails) name else if (l.size == 1) "1 thing to look at" else "${l.size} things to look at").setContentIntent(open).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).addAction(0, "Remind me later", snooze)
            if (s.remindDetails) n.setContentText(l.first()).setStyle(NotificationCompat.BigTextStyle().bigText(l.take(8).joinToString("\n") + if (l.size > 8) "\nand ${l.size - 8} more" else "")) else n.setContentText("Open your budget in EverKit to see what's due")
            NotificationManagerCompat.from(c).notify("budget", id + 1, n.build()) }
        return Result.success()
    }
}
