package app.everkit.data

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import app.everkit.MainActivity
import app.everkit.R
import app.everkit.core.IntervalPlan
import app.everkit.core.Tool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** [endsAt] is 0 unless it is running. [left] is what remains while it is paused. */
data class Countdown(val id: String, val name: String, val length: Long, val endsAt: Long, val left: Long, /** Rang and not reset yet. */ val rang: Boolean = false) {
    fun remaining(now: Long) = if (endsAt > 0) (endsAt - now).coerceAtLeast(0) else left
}
/** [startedAt] is 0 unless it is running. [before] is what it had counted when last stopped. */
data class Watch(val startedAt: Long = 0, val before: Long = 0, val laps: List<Long> = emptyList()) { fun elapsed(now: Long) = before + if (startedAt > 0) (now - startedAt).coerceAtLeast(0) else 0 }

/** Intervals under way. [told] is the part last announced, so that none is announced twice. */
data class Round(val plan: IntervalPlan, val startedAt: Long, val before: Long, val told: Int) {
    fun elapsed(now: Long) = before + if (startedAt > 0) (now - startedAt).coerceAtLeast(0) else 0
    fun at(now: Long) = plan.at(elapsed(now))
}

/** Timers, intervals and the stopwatch. They belong to this phone, so they are kept here and not in the vault. Android wakes EverKit when a timer ends, so nothing runs meanwhile. */
class Timers(private val context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("timers", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notices = context.getSystemService(NotificationManager::class.java)
    private val _list = MutableStateFlow(load())
    private val _watch = MutableStateFlow(loadWatch())
    private val _round = MutableStateFlow(loadRound())
    val list: StateFlow<List<Countdown>> = _list
    /** The intervals under way, if any. */
    val round: StateFlow<Round?> = _round
    val watch: StateFlow<Watch> = _watch
    fun now() = clock()

    private fun load(): List<Countdown> = runCatching {
        val a = JSONArray(prefs.getString("items", "[]"))
        List(a.length()) { i -> a.getJSONObject(i).run { Countdown(getString("id"), getString("name"), getLong("length"), getLong("endsAt"), getLong("left"), getBoolean("rang")) } }
    }.getOrDefault(emptyList())
    private fun loadWatch(): Watch = runCatching { JSONObject(prefs.getString("watch", "")!!).run { Watch(getLong("startedAt"), getLong("before"), getJSONArray("laps").let { a -> List(a.length()) { a.getLong(it) } }) } }.getOrDefault(Watch())

    @Synchronized private fun set(items: List<Countdown>) {
        _list.value = items
        prefs.edit().putString("items", JSONArray(items.map { JSONObject().put("id", it.id).put("name", it.name).put("length", it.length).put("endsAt", it.endsAt).put("left", it.left).put("rang", it.rang) }).toString()).commit()
        arm()
    }
    private fun arm() {
        val next = (_list.value.map { it.endsAt }.filter { it > 0 } + listOfNotNull(_round.value?.takeIf { it.startedAt > 0 }?.let { r -> val now = clock(); now + (r.at(now)?.left ?: 0) })).minOrNull()
        val wake = broadcast(DUE, null)
        when {
            next == null -> alarms.cancel(wake)
            Reminders.exact(context) -> alarms.setAlarmClock(AlarmManager.AlarmClockInfo(next, open()), wake)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, wake)
        }
    }
    private fun change(id: String, f: (Countdown) -> Countdown) = set(_list.value.map { if (it.id == id) f(it) else it })

    fun add(name: String, length: Long) = set(_list.value + Countdown(UUID.randomUUID().toString(), name.trim(), length, clock() + length, length))
    fun pause(id: String) = change(id) { it.copy(left = it.remaining(clock()), endsAt = 0) }
    /** Carries on from a pause, or from the beginning once it has rung. */
    fun start(id: String) { change(id) { val left = if (it.rang || it.left <= 0) it.length else it.left; it.copy(endsAt = clock() + left, left = left, rang = false) }; quiet(id) }
    fun reset(id: String) { change(id) { it.copy(endsAt = 0, left = it.length, rang = false) }; quiet(id) }
    fun minute(id: String) { change(id) { if (it.rang) it.copy(endsAt = clock() + 60_000, left = 60_000, rang = false) else if (it.endsAt > 0) it.copy(endsAt = it.endsAt + 60_000) else it.copy(left = it.left + 60_000) }; quiet(id) }
    fun remove(id: String) { set(_list.value.filter { it.id != id }); quiet(id) }
    private fun quiet(id: String) {
        if (RingService.live != null) sound() // first, because Android does not remove the notice a running service holds
        notices.cancel(noticeId(id))
    }

    /** Rings whatever has ended, then sets the alarm for the next one. */
    fun due() {
        val now = clock()
        val ended = _list.value.filter { it.endsAt in 1..now }.map { it.id }
        set(_list.value.map { if (it.id in ended) it.copy(endsAt = 0, left = 0, rang = true) else it })
        if (ended.isNotEmpty()) { _list.value.filter { it.id in ended }.forEach { post(it) }; sound() }
        val r = _round.value ?: return
        if (r.startedAt == 0L) return
        val at = r.at(now)
        if (at == null) { tell("All done", "${r.plan.name}: ${count(r.plan.rounds)}"); put(null) }
        else if (at.index != r.told) { tell(if (at.phase.work) "Go" else if (at.phase.long) "Long rest" else "Rest", "${show(at.phase.seconds * 1000L)}, round ${at.phase.round} of ${r.plan.rounds}"); put(r.copy(told = at.index)) }
        else arm()
    }
    private fun count(n: Int) = if (n == 1) "1 round" else "$n rounds"

    // Intervals: one set at a time.
    fun begin(p: IntervalPlan) = put(Round(p, clock(), 0, 0))
    fun roundPause() { _round.value?.let { put(it.copy(startedAt = 0, before = it.elapsed(clock()))) } }
    fun roundResume() { _round.value?.let { if (it.startedAt == 0L) put(it.copy(startedAt = clock())) } }
    /** On to the next part. */
    fun roundSkip() {
        val r = _round.value ?: return; val now = clock()
        val at = r.at(now) ?: return
        if (at.index == r.plan.phases.lastIndex) put(null) else put(Round(r.plan, if (r.startedAt > 0) now else 0, r.elapsed(now) + at.left, at.index + 1))
    }
    fun roundStop() { notices.cancel("intervals", 2); put(null) }
    @Synchronized private fun put(r: Round?) {
        _round.value = r
        prefs.edit().putString("round", r?.run { JSONObject().put("name", plan.name).put("lengths", JSONArray(listOf(plan.work, plan.rest, plan.rounds, plan.longRest, plan.longEvery))).put("startedAt", startedAt).put("before", before).put("told", told).toString() }).commit()
        arm()
    }
    private fun loadRound(): Round? = runCatching { JSONObject(prefs.getString("round", null)!!).run {
        val l = getJSONArray("lengths").let { a -> List(5) { a.getInt(it) } }
        Round(IntervalPlan(getString("name"), l[0], l[1], l[2], l[3], l[4]), getLong("startedAt"), getLong("before"), getInt("told"))
    } }.getOrNull()
    /** One sound and a buzz, not a ring that has to be stopped. */
    private fun tell(title: String, text: String) {
        notices.createNotificationChannel(NotificationChannel("intervals-buzz", "Intervals", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(true); vibrationPattern = longArrayOf(0, 400)
        })
        notices.deleteNotificationChannel("intervals") // up to 0.9.0, silent on vibrate
        Sounds.play(context, RingtoneManager.TYPE_NOTIFICATION)
        notices.notify("intervals", 2, Notification.Builder(context, "intervals-buzz").setSmallIcon(R.drawable.ic_mark).setContentTitle(title).setContentText(text).setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setContentIntent(open(Tool.INTERVALS)).build())
    }

    fun watchStart() = put(_watch.value.let { if (it.startedAt > 0) it else it.copy(startedAt = clock()) })
    fun watchStop() = put(_watch.value.let { it.copy(startedAt = 0, before = it.elapsed(clock())) })
    fun watchLap() = put(_watch.value.let { it.copy(laps = it.laps + it.elapsed(clock())) })
    fun watchReset() = put(Watch())
    private fun put(w: Watch) { _watch.value = w; prefs.edit().putString("watch", JSONObject().put("startedAt", w.startedAt).put("before", w.before).put("laps", JSONArray(w.laps)).toString()).commit() }

    /** Ended, and neither stopped nor started again. */
    fun ringing() = _list.value.filter { it.rang }
    internal fun noticeId(id: String) = id.hashCode().let { if (it in -9..9) it + 100 else it }
    /** The service holds a notice too, so it is told of every change. */
    private fun sound() {
        val t = ringing()
        if (t.isEmpty()) { RingService.live?.end(); return }
        try { context.startForegroundService(Intent(context, RingService::class.java)) } catch (e: IllegalStateException) { t.forEach(::loud) }
    }
    internal fun post(t: Countdown, again: Boolean = true) = notices.notify(noticeId(t.id), notice(t, false).also { if (!again) it.flags = it.flags and Notification.FLAG_INSISTENT.inv() })
    /** When Android does not let EverKit play it. This one is silent if the phone is on vibrate. */
    internal fun loud(t: Countdown) = notices.notify(noticeId(t.id), notice(t, true))

    internal fun notice(t: Countdown, sound: Boolean): Notification {
        val channel = if (sound) "timer" else "timer-ring"
        notices.createNotificationChannel(NotificationChannel(channel, if (sound) "Timers, if EverKit cannot ring" else "Timers", NotificationManager.IMPORTANCE_HIGH).apply {
            if (sound) setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            else setSound(null, null)
            enableVibration(true); vibrationPattern = longArrayOf(0, 500, 500)
        })
        fun action(label: String, what: String) = Notification.Action.Builder(null, label, broadcast(what, t.id)).build()
        val n = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_mark).setContentTitle(t.name.ifBlank { "Timer" }).setContentText("Time is up").setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(open()).setDeleteIntent(broadcast(STOP, t.id)).addAction(action("Stop", STOP)).addAction(action("1 more minute", MORE)).build()
        n.flags = n.flags or Notification.FLAG_INSISTENT // keeps buzzing until it is dealt with
        return n
    }
    private fun open(tool: Tool = Tool.TIMERS) = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).setAction("${Reminders.OPEN_TASK}:${tool.id}").putExtra(Reminders.ID, tool.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)
    private fun broadcast(what: String, id: String?) = PendingIntent.getBroadcast(context, 0,
        Intent(context, ReminderReceiver::class.java).setAction(if (id == null) what else "$what:$id").putExtra(Reminders.WHAT, what).putExtra(Reminders.ID, id), FLAGS)

    companion object {
        const val DUE = "timer-due"; const val STOP = "timer-stop"; const val MORE = "timer-more"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        /** 1:02:03, or 2:03. Rounded up, so that a timer shows 0:00 only when it is over. */
        fun show(ms: Long): String { val s = (ms + 999) / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
        fun showTenths(ms: Long): String { val s = ms / 1000; return (if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)) + "." + ms / 100 % 10 }
    }
}
