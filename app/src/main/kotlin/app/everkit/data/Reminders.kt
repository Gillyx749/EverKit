package app.everkit.data

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import app.everkit.EverKitApp
import app.everkit.MainActivity
import app.everkit.R
import app.everkit.core.TaskFile
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Shows reminders at their time. Keeps its own short list of what is coming up, so that an alarm
 * works without opening the vault. One Android alarm is set, for whichever reminder is next.
 */
class Reminders(private val context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notices = context.getSystemService(NotificationManager::class.java)

    private data class Item(val id: String, val title: String, val at: LocalDateTime, val shown: Boolean, val snoozed: Long)

    private fun load(): List<Item> = runCatching {
        val a = JSONArray(prefs.getString("items", "[]"))
        List(a.length()) { i -> a.getJSONObject(i).run { Item(getString("id"), getString("title"), LocalDateTime.parse(getString("at")), getBoolean("shown"), getLong("snoozed")) } }
    }.getOrDefault(emptyList())

    private fun store(items: List<Item>) = prefs.edit().putString("items", JSONArray(items.map {
        JSONObject().put("id", it.id).put("title", it.title).put("at", it.at.toString()).put("shown", it.shown).put("snoozed", it.snoozed)
    }).toString()).commit()

    private fun millis(i: Item) = if (i.snoozed > 0) i.snoozed else i.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun waiting(i: Item) = !i.shown || i.snoozed > 0

    fun sync(tasks: List<TaskFile>, silencePast: Boolean = false) = synchronized(LOCK) {
        val old = load().associateBy { it.id }
        val now = clock()
        val items = tasks.mapNotNull { f ->
            val at = f.task.reminderAt ?: return@mapNotNull null
            val was = old[f.task.id]?.takeIf { it.at == at }
            val item = Item(f.task.id, f.task.title, at, was?.shown ?: false, was?.snoozed ?: 0)
            // A reminder first seen well after its time was set in the past, so a notice right after saving would only confuse.
            if (was == null && millis(item) <= now - (if (silencePast) 0 else 60_000)) item.copy(shown = true) else item
        }
        // Ticked, moved or deleted: a notice still on screen would be out of date.
        for ((id, o) in old) if (o.shown && items.none { it.id == id && it.at == o.at }) notices.cancel(id, 1)
        store(items)
        due()
    }

    /** Shows whatever has come due, then sets the alarm for the next one. */
    fun due() = synchronized(LOCK) {
        val now = clock()
        val items = load().map { i -> if (waiting(i) && millis(i) <= now) { show(i); i.copy(shown = true, snoozed = 0) } else i }
        store(items)
        val next = items.filter(::waiting).minOfOrNull(::millis)
        val intent = broadcast(DUE, null)
        when {
            next == null -> alarms.cancel(intent)
            exact(context) -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
        }
    }

    fun snooze(id: String) = synchronized(LOCK) {
        notices.cancel(id, 1)
        store(load().map { if (it.id == id) it.copy(snoozed = clock() + 10 * 60_000) else it })
        due()
    }

    private fun show(i: Item) {
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "To-do reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).setAction("$OPEN_TASK:${i.id}")
            .putExtra(ID, i.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)
        fun action(label: String, what: String) = Notification.Action.Builder(null, label, broadcast(what, i.id)).build()
        notices.notify(i.id, 1, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_mark).setContentTitle(i.title)
            .setContentText("Reminder").setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true)
            .addAction(action("Done", DONE)).addAction(action("In 10 minutes", SNOOZE)).build())
    }

    private fun broadcast(what: String, id: String?) = broadcast(context, what, id)

    companion object {
        private val LOCK = Any()
        private const val CHANNEL = "todo"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        const val DUE = "due"; const val DONE = "done"; const val SNOOZE = "snooze"
        const val WHAT = "what"; const val ID = "id"; const val OPEN_TASK = "open-task"

        private fun broadcast(c: Context, what: String, id: String?) = PendingIntent.getBroadcast(c, 0,
            Intent(c, ReminderReceiver::class.java).setAction(if (id == null) what else "$what:$id").putExtra(WHAT, what).putExtra(ID, id), FLAGS)
        /** Ticks a to-do without opening the app. */
        fun doneIntent(c: Context, id: String): PendingIntent = broadcast(c, DONE, id)

        fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        fun canShow(c: Context) = (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }
}

/** Runs when an alarm goes off, a reminder button is tapped, or the phone or clock restarts. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = Reminders(context)
        val timers = (context.applicationContext as EverKitApp).timers
        val id = intent.getStringExtra(Reminders.ID)
        when (intent.getStringExtra(Reminders.WHAT)) {
            Reminders.SNOOZE -> if (id != null) reminders.snooze(id)
            Reminders.DONE -> if (id != null) {
                val repo = (context.applicationContext as EverKitApp).repository
                val pending = goAsync()
                repo.scope.launch {
                    // If the vault cannot be opened the notice stays, so the to-do is not wrongly taken as done.
                    try { repo.start(); repo.tick(id) } catch (_: Exception) {} finally { pending?.finish() }
                }
            }
            Timers.DUE -> timers.due()
            Timers.STOP -> if (id != null) timers.reset(id)
            Timers.MORE -> if (id != null) timers.minute(id)
            else -> { reminders.due(); timers.due() }
        }
    }
}
