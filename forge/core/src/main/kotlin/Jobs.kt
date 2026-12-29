package com.fileforge.core

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object Jobs {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = ConcurrentHashMap<Long, Job>()
    /** Passwords stay in memory only and are never written to the database. */
    private val secrets = ConcurrentHashMap<Long, Map<String, String>>()
    private val dao get() = Forge.db.jobs()
    private lateinit var recovered: Job

    /** Marks work left over from a killed process and removes its temporary files. */
    fun recover() {
        recovered = scope.launch(Dispatchers.IO) {
            dao.interruptAll("EverKit was closed before this job finished. Your original files were not changed. Run it again.", System.currentTimeMillis())
            Storage.jobsDir.deleteRecursively(); Storage.scansDir.deleteRecursively()
        }
    }

    suspend fun enqueue(tool: ToolSpec, uris: List<Uri>, values: Map<String, String>, outName: String = ""): List<Long> {
        recovered.join()
        tool.problems(values).values.firstOrNull()?.let { fail(it) }
        val infos = uris.map(Storage::info)
        if (uris.size < tool.minInputs) fail("Choose at least ${tool.minInputs} file(s).")
        if (!tool.batch && uris.size > tool.maxInputs) fail("This tool takes at most ${tool.maxInputs} file(s).")
        infos.firstOrNull { !tool.accepts(it.first) }?.let { if (tool.accepts.isNotEmpty()) fail("${tool.name} does not accept \"${it.first}\".") }
        val hidden = tool.params.filter { it is TextP && it.secret }.map { it.id }.toSet()
        val groups = if (tool.batch && uris.size > 1) uris.indices.map { listOf(it) } else listOf(uris.indices.toList())
        val ids = groups.map { g ->
            uris.slice(g).forEach { u -> runCatching {
                Forge.app.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            // Inserted as INTERRUPTED so no worker can claim it before its secrets are in place.
            val row = JobRow(tool = tool.id, inputs = uris.slice(g).map(Uri::toString), inputNames = infos.slice(g).map { it.first },
                args = tool.defaults() + values - hidden, outName = if (groups.size == 1) outName else "",
                inSize = infos.slice(g).sumOf { it.second.coerceAtLeast(0) }, state = JobState.INTERRUPTED)
            val id = dao.add(row)
            secrets[id] = values.filterKeys { it in hidden }
            dao.update(row.copy(id = id, state = JobState.PENDING))
            id
        }
        ContextCompat.startForegroundService(Forge.app, Intent(Forge.app, ForgeService::class.java))
        return ids
    }

    suspend fun cancel(id: Long) {
        if (dao.cancelPending(id, System.currentTimeMillis()) == 0) running[id]?.cancel()
        secrets.remove(id)
    }
    fun cancelRunning() = running.values.forEach { it.cancel() }

    internal suspend fun claim(): JobRow? {
        while (true) {
            val j = dao.next() ?: return null
            if (dao.claim(j.id, System.currentTimeMillis()) == 1) return dao.get(j.id)
        }
    }

    internal suspend fun execute(row: JobRow, notify: (String, Float) -> Unit) = supervisorScope {
        val dir = File(Storage.jobsDir, "${row.id}")
        val updates = Channel<Pair<Float, String>>(Channel.CONFLATED)
        val ticker = launch { for ((p, m) in updates) { dao.progress(row.id, p, m); notify(m, p); delay(250) } }
        val warnings = mutableListOf<String>(); val notes = mutableListOf<String>()
        val work = async(Dispatchers.IO) {
            val tool = Forge.tool(row.tool) ?: fail("This tool is not part of this edition of EverKit.")
            Storage.requireSpace(row.inSize * 2)
            updates.trySend(0f to "Reading input")
            val inputs = row.inputs.mapIndexed { i, u -> Storage.copyIn(Uri.parse(u), row.inputNames[i], File(dir, "in/$i")) }
            val scratch = File(dir, "tmp").apply { mkdirs() }
            val out = File(dir, "out").apply { mkdirs() }
            val ctx = ToolContext(Forge.app, inputs, Args(row.args + secrets[row.id].orEmpty()), scratch, out, row.outName) { p, m -> updates.trySend(p to m) }
            val version = runCatching { Forge.engine(tool.engine)!!.version() }.getOrDefault("unknown")
            tool.run(ctx)
            ensureActive()
            if (ctx.outputs.isEmpty()) fail("The operation finished but produced no files.")
            updates.trySend(1f to "Checking result")
            ctx.outputs.forEach { f ->
                if (!f.isFile || f.length() == 0L) fail("The result \"${f.name}\" is empty, so it was not saved.")
                Forge.validators[Names.ext(f.name)]?.invoke(f)
            }
            updates.trySend(1f to "Saving")
            val sub = if (ctx.outputs.size > 1) Names.safe("${tool.name} ${row.id}") else null
            val saved = ctx.outputs.map { ensureActive(); Storage.publish(it, sub) }
            warnings += ctx.warnings; notes += ctx.notes
            row.copy(outputs = saved.map { it.first.toString() }, outputNames = saved.map { it.second },
                outSize = ctx.outputs.sumOf { it.length() }, engineVersion = version)
        }
        running[row.id] = work
        val now = { System.currentTimeMillis() }
        val result = try {
            val r = work.await()
            r.copy(state = if (warnings.isEmpty()) JobState.COMPLETED else JobState.WARNINGS, message = (notes + warnings).joinToString("\n"), progress = 1f, finished = now())
        } catch (e: CancellationException) {
            row.copy(state = JobState.CANCELLED, message = "Cancelled. Your original files were not changed.", finished = now())
        } catch (e: Throwable) {
            Log.e("EverKit", "Job ${row.id} ${row.tool} failed", e)
            val msg = when (e) {
                is ToolException -> e.message!!
                is OutOfMemoryError -> "This file needs more memory than the device can give the app."
                else -> "The operation failed: ${e.message ?: e.javaClass.simpleName}"
            }
            row.copy(state = JobState.FAILED, error = "${msg.trimEnd('.')}.\nYour original files were not changed and no partial result was saved.",
                detail = e.stackTraceToString().take(6000), finished = now())
        }
        withContext(NonCancellable) {
            updates.close(); ticker.cancelAndJoin()
            running.remove(row.id); secrets.remove(row.id)
            dao.update(result)
            withContext(Dispatchers.IO) { dir.deleteRecursively()
                if (result.state == JobState.COMPLETED || result.state == JobState.WARNINGS) row.inputs.map(Uri::parse).filter { it.scheme == "file" }.map { File(it.path!!) }.filter { it.parentFile == Storage.scansDir }.forEach { it.delete() } }
        }
    }
}

/** Runs queued jobs in the foreground, two at a time, and stops when the queue is empty. */
class ForgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var workers = 0
    private var lastStart = 0 // also tells a finishing worker that new work was announced

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTE, note("Preparing", 0f), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (intent?.action == CANCEL) Jobs.cancelRunning()
        synchronized(this) {
            lastStart = startId
            while (workers < 2) { workers++; scope.launch { work() } }
        }
        return START_NOT_STICKY
    }

    private suspend fun work() {
        while (true) {
            val seen = synchronized(this) { lastStart }
            val job = Jobs.claim()
            if (job == null) {
                // Leave only if nothing was queued since we looked; otherwise that job would wait for ever.
                val leave = synchronized(this) { (seen == lastStart).also { if (it && --workers == 0) stopSelf(lastStart) } }
                if (leave) return
                continue
            }
            try {
                val name = Forge.tool(job.tool)?.name ?: job.tool
                Jobs.execute(job) { m, p ->
                    getSystemService(NotificationManager::class.java).notify(NOTE, note("$name: $m", p))
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.e("EverKit", "Queue error in job ${job.id}", e)
            }
        }
    }

    // Android 15+ limits dataSync services to six hours a day.
    override fun onTimeout(startId: Int, fgsType: Int) { Jobs.cancelRunning(); stopSelf() }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun note(text: String, p: Float): Notification {
        val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(CHANNEL, "Processing", NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("EverKit").setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100, (p * 100).toInt(), p <= 0f)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Cancel", PendingIntent.getService(this, 1, Intent(this, ForgeService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    private companion object { const val NOTE = 7; const val CHANNEL = "jobs"; const val CANCEL = "cancel" }
}
