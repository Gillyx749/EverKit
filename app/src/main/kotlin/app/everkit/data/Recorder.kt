package app.everkit.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import app.everkit.EverKitApp
import app.everkit.MainActivity
import app.everkit.R
import app.everkit.core.Tool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** A recording under way. [startedAt] is 0 while it is paused. Times are in milliseconds, and [marks] are counted from its start. */
data class Recording(val file: File, val startedAt: Long, val before: Long = 0, val marks: List<Long> = emptyList()) {
    fun length(now: Long) = before + if (startedAt > 0) (now - startedAt).coerceAtLeast(0) else 0
}

/** Talks to [RecordService], which does the recording. A recording is kept in the app's own files until it is safely in the vault. */
class Recorder(private val context: Context) {
    private val dir get() = File(context.filesDir, "recordings").apply { mkdirs() }
    internal val live = MutableStateFlow<Recording?>(null)
    internal val told = MutableStateFlow<String?>(null)
    val now: StateFlow<Recording?> = live
    /** Something to tell the user, once. */
    val news: StateFlow<String?> = told
    fun heard() { told.value = null }

    fun start(high: Boolean) = send(RecordService.START) { putExtra(RecordService.HIGH, high) }
    fun send(what: String, more: Intent.() -> Unit = {}) { context.startForegroundService(Intent(context, RecordService::class.java).setAction(what).apply(more)) }
    fun mark() { live.value = live.value?.let { it.copy(marks = it.marks + it.length(System.currentTimeMillis())) } }
    /** Left behind when the phone stopped, or when no vault was open. */
    fun unsaved(): List<File> = dir.listFiles().orEmpty().filter { it != live.value?.file }.sortedBy { it.name }
    internal fun newFile(): File = File(dir, "Recording ${DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss").format(LocalDateTime.now())}.m4a")
}

/** Keeps recording with the screen off or another app open. Android shows its notice the whole time. */
class RecordService : Service() {
    private var recorder: MediaRecorder? = null
    private val hub get() = (application as EverKitApp).recorder
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val what = intent?.action
        try { show() } catch (e: RuntimeException) { hub.told.value = "Android did not allow the recording to start. Open EverKit and try again."; stopSelf(); return START_NOT_STICKY }
        when (what) {
            START -> if (recorder == null) begin(intent.getBooleanExtra(HIGH, false))
            PAUSE -> hub.live.value?.takeIf { it.startedAt > 0 }?.let { r -> recorder?.pause(); hub.live.value = r.copy(startedAt = 0, before = r.length(System.currentTimeMillis())); show() }
            RESUME -> hub.live.value?.takeIf { it.startedAt == 0L }?.let { r -> recorder?.resume(); hub.live.value = r.copy(startedAt = System.currentTimeMillis()); show() }
            STOP -> finish(save = true)
        }
        if (recorder == null && what != STOP) stopSelf()
        return START_NOT_STICKY
    }

    private fun begin(high: Boolean) {
        val file = hub.newFile()
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44_100)
            r.setAudioChannels(if (high) 2 else 1)
            r.setAudioEncodingBitRate(if (high) 192_000 else 64_000)
            r.setOutputFile(file)
            r.setOnErrorListener { _, _, _ -> hub.told.value = "The recording was stopped by the phone. What there was has been kept."; finish(save = true) }
            r.prepare(); r.start()
            recorder = r
            hub.live.value = Recording(file, System.currentTimeMillis())
            show()
        } catch (e: Exception) {
            r.release(); file.delete()
            hub.told.value = "The microphone could not be used. Another app may have it."
        }
    }

    private fun finish(save: Boolean) {
        val done = hub.live.value
        val r = recorder
        recorder = null
        if (r != null) {
            val good = runCatching { r.stop() }.isSuccess // fails if it was stopped before any sound arrived
            r.release()
            if (!good) { done?.file?.delete(); hub.told.value = "That was too short to keep." }
        }
        hub.live.value = null
        val app = application as EverKitApp
        if (!save || done == null || !done.file.exists()) { stopSelf(); return }
        val body = done.marks.mapIndexed { i, t -> "- Mark ${i + 1} at ${Timers.show(t)}" }.joinToString("\n")
        app.repository.scope.launch {
            try { app.repository.saveRecording(done.file, body); hub.told.value = "Saved to your inbox." }
            catch (e: Exception) { hub.told.value = e.message ?: "The recording is kept, but could not be put in your vault yet." }
            finally { stopSelf() }
        }
    }
    /** Android is closing EverKit. The sound so far is finished off properly and offered the next time. */
    override fun onDestroy() { if (recorder != null) finish(save = false); super.onDestroy() }

    private fun show() {
        val notices = getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel("recorder", "Voice recorder", NotificationManager.IMPORTANCE_LOW))
        fun action(label: String, what: String) = Notification.Action.Builder(null, label, PendingIntent.getForegroundService(this, 0, Intent(this, RecordService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)).build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction("${Reminders.OPEN_TASK}:${Tool.RECORDER.id}").putExtra(Reminders.ID, Tool.RECORDER.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val r = hub.live.value
        val paused = r != null && r.startedAt == 0L
        val n = Notification.Builder(this, "recorder").setSmallIcon(R.drawable.ic_mark).setContentTitle(if (paused) "Recording paused" else "Recording").setOngoing(true).setContentIntent(open)
            .setUsesChronometer(r != null && !paused).setWhen(System.currentTimeMillis() - (r?.length(System.currentTimeMillis()) ?: 0)).addAction(if (paused) action("Carry on", RESUME) else action("Pause", PAUSE)).addAction(action("Stop and save", STOP)).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(5, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(5, n)
    }
    companion object { const val START = "record-start"; const val PAUSE = "record-pause"; const val RESUME = "record-resume"; const val STOP = "record-stop"; const val HIGH = "high" }
}
