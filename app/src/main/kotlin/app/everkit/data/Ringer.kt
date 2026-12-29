package app.everkit.data

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import app.everkit.EverKitApp

/** Plays with the alarm volume. A sound sent with a notice is dropped by Android when the phone is on vibrate, so EverKit plays its own. */
object Sounds {
    private val alarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    /** Null if this phone has no such sound. */
    fun play(context: Context, vararg kinds: Int, loop: Boolean = false): MediaPlayer? = kinds.asSequence().mapNotNull { kind ->
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(alarm); p.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(context, RingtoneManager.getDefaultUri(kind)); p.isLooping = loop
            if (!loop) p.setOnCompletionListener { it.release() }
            p.prepare(); p.start(); p
        } catch (e: Exception) { p.release(); null }
    }.firstOrNull()
}

/** Sounds while a timer that has ended waits to be stopped. Android closes sounds played without a service. */
class RingService : Service() {
    private var player: MediaPlayer? = null
    private var shown: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val timers get() = (application as EverKitApp).timers
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); live = this }
    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val t = timers.ringing().firstOrNull()
        if (t == null) {
            // It was stopped before this began. Android still wants a notice from a service it started, so one is shown and taken away at once.
            runCatching { show(timers.notice(Countdown("", "", 0, 0, 0), false), 7) }
            end(); return START_NOT_STICKY
        }
        try { show(timers.notice(t, false), timers.noticeId(t.id)) } catch (e: RuntimeException) { timers.loud(t); stopSelf(); return START_NOT_STICKY }
        // Another timer's notice was attached to the service. It is put back by itself, or it would go with this one.
        shown?.takeIf { it != t.id }?.let { old -> timers.ringing().firstOrNull { it.id == old }?.let(timers::post) }
        shown = t.id
        if (player == null) {
            player = Sounds.play(this, RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION, loop = true)
            main.postDelayed(::tired, LIMIT)
        }
        return START_NOT_STICKY
    }
    private fun show(n: Notification, id: Int) = if (Build.VERSION.SDK_INT >= 29) startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(id, n)
    /** Nobody came. The notices stay, without the noise. */
    private fun tired() { stopForeground(STOP_FOREGROUND_DETACH); timers.ringing().forEach { timers.post(it, again = false) }; stopSelf() }
    internal fun end() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { live = null; main.removeCallbacksAndMessages(null); player?.let { runCatching { it.stop() }; it.release() }; player = null; super.onDestroy() }

    companion object {
        private const val LIMIT = 10 * 60_000L
        /** Set while it runs. One that Android has yet to start must not be stopped from outside, or Android closes the app. It ends by itself. */
        internal var live: RingService? = null; private set
    }
}
