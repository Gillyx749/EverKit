package com.fileforge.media

import com.fileforge.core.*
import com.yausername.ffmpeg.FFmpeg
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs a bundled program with structured arguments; no shell is involved. Cancelling the coroutine kills it. */
suspend fun runProgram(command: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit = {}): Pair<Int, String> = coroutineScope {
    val p = withContext(Dispatchers.IO) { ProcessBuilder(command).directory(dir).also { it.environment().putAll(env) }.start() }
    val tail = ArrayDeque<String>()
    try {
        p.outputStream.close()
        val err = launch(Dispatchers.IO) { runCatching { p.errorStream.bufferedReader().forEachLine { synchronized(tail) { tail.addLast(it.take(500)); if (tail.size > 60) tail.removeFirst() } } } }
        val out = launch(Dispatchers.IO) { runCatching { p.inputStream.bufferedReader().forEachLine(onLine) } }
        while (p.isAlive) { ensureActive(); withContext(Dispatchers.IO) { p.waitFor(150, TimeUnit.MILLISECONDS) } }
        out.join(); err.join()
        p.exitValue() to synchronized(tail) { tail.joinToString("\n") }
    } finally { if (p.isAlive) { p.destroy(); withContext(NonCancellable + Dispatchers.IO) { if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) p.destroyForcibly() } } }
}

data class Probe(val duration: Double, val format: String, val streams: List<JSONObject>, val json: JSONObject) {
    fun of(kind: String) = streams.filter { it.optString("codec_type") == kind && it.optJSONObject("disposition")?.optInt("attached_pic") != 1 }
    val audio get() = of("audio"); val video get() = of("video"); val subs get() = of("subtitle")
}

object FFmpegEngine : Engine {
    override val id = "ffmpeg"
    override val name = "FFmpeg + FFprobe"
    override val licence = "GPL-3.0 (build includes x264, x265 and other GPL parts)"
    override val source = "https://github.com/JunkFood02/youtubedl-android"
    override val about = "Decodes, edits and encodes audio and video. Updated together with the app."

    private val packages get() = File(Forge.app.noBackupFilesDir, "youtubedl-android/packages")
    val libs get() = File(Forge.app.applicationInfo.nativeLibraryDir)
    val env get() = mapOf("LD_LIBRARY_PATH" to "$packages/ffmpeg/usr/lib:$extra", "TMPDIR" to Forge.app.cacheDir.path, "HOME" to Forge.app.filesDir.path)
    /** Libraries FFmpeg needs but its package omits; see native.py. Unpacked beside it, then renamed into place. */
    private val extra get() = File(Forge.app.noBackupFilesDir, "ffextra-${File(libs, "libffextra.zip.so").length()}")
    private fun unpackExtra() {
        if (extra.isDirectory) return
        val t = File(extra.path + ".tmp").apply { deleteRecursively(); mkdirs() }
        java.util.zip.ZipFile(File(libs, "libffextra.zip.so")).use { z -> z.entries().asSequence().forEach { e -> z.getInputStream(e).use { i -> File(t, File(e.name).name).outputStream().use { i.copyTo(it) } } } }
        Forge.app.noBackupFilesDir.listFiles()?.filter { it.name.startsWith("ffextra-") && it != t }?.forEach { it.deleteRecursively() }
        if (!t.renameTo(extra)) throw java.io.IOException("Could not unpack FFmpeg libraries")
    }
    private val ready by lazy { unpackExtra(); FFmpeg.getInstance().init(Forge.app); true }
    suspend fun prepare() = withContext(Dispatchers.IO) { try { ready } catch (e: Exception) { throw ToolException("The media engine could not be unpacked. Free some storage and try again.", e) } }

    suspend fun ffmpeg(args: List<String>, dir: File, onLine: (String) -> Unit = {}): Pair<Int, String> {
        prepare(); return runProgram(listOf("$libs/libffmpeg.so", "-hide_banner", "-nostdin", "-y") + args, env, dir, onLine)
    }
    suspend fun query(vararg args: String): String { prepare(); val b = StringBuffer()
        val (c, e) = runProgram(listOf("$libs/libffmpeg.so", "-hide_banner") + args, env, Forge.app.cacheDir) { b.append(it).append('\n') }
        if (c != 0) throw ToolException("FFmpeg did not start: ${e.takeLast(300)}"); return b.toString() }

    suspend fun probe(f: File): Probe {
        prepare(); val b = StringBuffer()
        val (code, err) = runProgram(listOf("$libs/libffprobe.so", "-v", "error", "-show_format", "-show_streams", "-show_chapters", "-of", "json", f.path), env, f.parentFile!!) { b.append(it).append('\n') }
        if (code != 0) throw ToolException("\"${f.name}\" is damaged or is not a supported media file.", Exception(err))
        val j = JSONObject(b.toString()); val s = j.optJSONArray("streams"); val fm = j.optJSONObject("format") ?: JSONObject()
        fm.remove("filename")
        return Probe(fm.optString("duration").toDoubleOrNull() ?: 0.0, fm.optString("format_name"), List(s?.length() ?: 0) { s!!.getJSONObject(it) }, j)
    }
    override suspend fun version() = query("-version").lineSequence().first().substringAfter("version ").substringBefore(' ')
    override suspend fun health(): Health {
        val f = File.createTempFile("health", ".m4a", Forge.app.cacheDir)
        return try {
            val (c, e) = ffmpeg(listOf("-f", "lavfi", "-i", "sine=d=1", f.path), Forge.app.cacheDir)
            if (c != 0) Health(false, e.takeLast(300)) else Health(probe(f).duration in .9..1.2, "Encoded and measured a one-second test tone")
        } finally { f.delete() }
    }

    /** Peak level per bucket, 0..1. Streams through the file, so length does not matter. */
    suspend fun waveform(f: File, buckets: Int): Pair<Double, FloatArray> {
        val d = probe(f).duration; if (d <= 0) return 0.0 to FloatArray(buckets)
        val rate = 8000; val pcm = File.createTempFile("wave", ".raw", Forge.app.cacheDir)
        try {
            // Long files are sampled at a lower rate to bound the temporary file.
            val r = if (d > 1800) 1000 else rate
            val (c, _) = ffmpeg(listOf("-i", f.path, "-map", "0:a:0", "-ac", "1", "-ar", "$r", "-f", "u8", pcm.path), Forge.app.cacheDir)
            if (c != 0) return d to FloatArray(buckets)
            val out = FloatArray(buckets); val n = pcm.length().coerceAtLeast(1); var i = 0L; val buf = ByteArray(1 shl 16)
            pcm.inputStream().use { s -> while (true) { val k = s.read(buf); if (k < 0) break; currentCoroutineContext().ensureActive()
                for (j in 0 until k) { val v = Math.abs((buf[j].toInt() and 255) - 128) / 128f; val b = (i++ * buckets / n).toInt().coerceAtMost(buckets - 1); if (v > out[b]) out[b] = v } } }
            return d to out
        } finally { pcm.delete() }
    }
}

/** Runs FFmpeg for a job, reporting progress against the expected output length. */
internal suspend fun ToolContext.ff(vararg args: Any, seconds: Double, from: Float = 0f, to: Float = 1f, label: String = "Processing") {
    val flat = args.flatMap { if (it is List<*>) it.map(Any?::toString) else listOf(it.toString()) }
    progress(from, label); val ctx = currentCoroutineContext()
    val (code, err) = FFmpegEngine.ffmpeg(listOf("-loglevel", "error", "-progress", "pipe:1", "-stats_period", "0.5") + flat, work) { l ->
        if (l.startsWith("out_time_us=")) l.substringAfter('=').toLongOrNull()?.let { us -> if (seconds > 0 && ctx.isActive) tick(from + (to - from) * (us / 1e6 / seconds).toFloat().coerceIn(0f, 1f), label) } }
    currentCoroutineContext().ensureActive()
    if (code != 0) throw ToolException(explain(err), Exception(err))
}

internal fun explain(err: String): String = when {
    "No space left" in err -> "The device ran out of storage."
    "matches no streams" in err || "does not contain any stream" in err -> "The file does not contain the kind of track this tool needs."
    "Invalid data found" in err || "moov atom not found" in err -> "The file is damaged or incomplete."
    "Unknown encoder" in err -> "This format cannot be written by the installed media engine."
    "Could not write header" in err || "not currently supported in container" in err -> "The chosen format cannot hold this kind of audio, video or subtitle. Try another format, or turn off \"copy without re-encoding\"."
    else -> "The media engine reported: ${err.lines().lastOrNull { it.isNotBlank() }?.replace(Regex("/data/\\S*/"), "")?.take(240) ?: "an unknown error"}"
}
