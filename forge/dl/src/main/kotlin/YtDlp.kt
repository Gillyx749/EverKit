package com.fileforge.dl

import android.content.Context
import android.system.Os
import com.fileforge.core.*
import com.fileforge.media.FFmpegEngine
import com.fileforge.media.runProgram
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Pure rules, kept apart from Android so they can be unit-tested. */
object UpdateRules {
    private val hosts = setOf("github.com", "api.github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
    val tag = Regex("""\d{4}\.\d{2}\.\d{2}(\.\d{1,6})?""")
    fun trusted(u: URL) = u.protocol == "https" && u.host.lowercase() in hosts && u.userInfo == null
    fun packHost(u: URL) = u.protocol == "https" && u.host.lowercase() == "raw.githubusercontent.com" && u.userInfo == null && u.path.startsWith("/tesseract-ocr/tessdata_fast/")
    fun sumFor(sums: String, name: String): String? = sums.lineSequence().map { it.trim().split(Regex("\\s+\\*?"), 2) }.firstOrNull { it.size == 2 && it[1] == name }?.get(0)?.lowercase()?.takeIf { Regex("[0-9a-f]{64}").matches(it) }
    /** The official build is a Python zip application: a "#!" line followed by a ZIP archive. */
    fun looksRight(f: File): Boolean { if (f.length() !in 500_000..60_000_000) return false
        val h = f.inputStream().use { s -> ByteArray(256).also { s.read(it) } }; val n = h.indexOf('\n'.code.toByte())
        return h[0] == '#'.code.toByte() && h[1] == '!'.code.toByte() && n in 2..200 && h[n + 1] == 'P'.code.toByte() && h[n + 2] == 'K'.code.toByte() }
    fun compare(a: String, b: String): Int { val x = a.split('.').map { it.toLongOrNull() ?: 0 }; val y = b.split('.').map { it.toLongOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (c != 0) return c }; return 0 }
    fun sha256(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
}

/**
 * yt-dlp as an independently updated engine. Each version lives in its own folder and a small text file names the
 * active one, so switching is a single atomic rename and a failed update cannot damage the version in use.
 */
object YtDlp : Engine, EngineUpdater {
    override val id = "ytdlp"
    override val name = "yt-dlp"
    override val licence = "Unlicense (yt-dlp); GPL-3.0 (Android wrapper); PSF (Python)"
    override val source = "https://github.com/yt-dlp/yt-dlp"
    override val about = "Downloads media from websites. Sites change often, so it updates separately from the app. Includes Python and the QuickJS runtime."
    override val updater get() = this
    override val channels = listOf("stable", "nightly")

    private val prefs get() = Forge.app.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)
    private val root get() = File(Forge.app.noBackupFilesDir, "ytdlp").apply { mkdirs() }
    private fun bin(v: String) = File(root, "versions/$v/yt-dlp")
    private val logFile get() = File(root, "update.log")
    private val lock = Mutex()
    private const val BUNDLED = "bundled"

    override var channel: String
        get() = prefs.getString("channel", "stable")!!
        set(v) { require(v in channels); prefs.edit().putString("channel", v).apply() }
    override val lastCheck get() = prefs.getLong("check", 0)
    override val active: String get() = pointer("active")?.takeIf { bin(it).exists() } ?: BUNDLED
    override val previous: String? get() = pointer("previous")?.takeIf { bin(it).exists() && it != active }
    private fun pointer(n: String) = File(root, n).takeIf { it.exists() }?.readText()?.trim()?.takeIf { it == BUNDLED || UpdateRules.tag.matches(it) }
    private fun point(n: String, v: String) { val t = File(root, "$n.tmp"); t.writeText(v); Os.rename(t.path, File(root, n).path) }
    private fun note(s: String) { if (logFile.length() > 200_000) logFile.delete(); logFile.appendText("${java.time.Instant.now().toString().take(19)}  $s\n") }
    override fun log() = if (logFile.exists()) logFile.readText().lines().takeLast(60).joinToString("\n") else ""

    private val runtime by lazy { YoutubeDL.getInstance().init(Forge.app); true }
    private suspend fun prepare() = withContext(Dispatchers.IO) {
        FFmpegEngine.prepare()
        try { runtime } catch (e: Exception) { throw ToolException("The downloader could not be unpacked. Free some storage and try again.", e) }
        // Program names yt-dlp looks for. The library folder moves on every app update, so refresh the links.
        val links = File(root, "bin").apply { mkdirs() }
        mapOf("ffmpeg" to "libffmpeg.so", "ffprobe" to "libffprobe.so", "qjs" to "libqjs.so").forEach { (n, l) -> val f = File(links, n); val t = "${FFmpegEngine.libs}/$l"
            if (runCatching { Os.readlink(f.path) }.getOrNull() != t) { f.delete(); Os.symlink(t, f.path) } }
        if (!bin(BUNDLED).exists()) { val t = File(root, "bundled.tmp"); Forge.app.resources.openRawResource(com.yausername.youtubedl_android.R.raw.ytdlp).use { i -> t.outputStream().use { i.copyTo(it) } }
            bin(BUNDLED).parentFile!!.mkdirs(); Os.rename(t.path, bin(BUNDLED).path) }
    }

    private suspend fun exec(script: File, args: List<String>, dir: File, onLine: (String) -> Unit = {}): Pair<Int, String> {
        val py = "${Forge.app.noBackupFilesDir}/youtubedl-android/packages/python/usr"
        val env = FFmpegEngine.env + mapOf("LD_LIBRARY_PATH" to "$py/lib:${FFmpegEngine.env["LD_LIBRARY_PATH"]}", "PYTHONHOME" to py, "SSL_CERT_FILE" to "$py/etc/tls/cert.pem", "PATH" to "$root/bin:${System.getenv("PATH")}", "PYTHONDONTWRITEBYTECODE" to "1", "TMPDIR" to dir.path)
        return runProgram(listOf("${FFmpegEngine.libs}/libpython.so", script.path, "--ignore-config", "--no-cache-dir") + args, env, dir, onLine)
    }
    suspend fun run(args: List<String>, dir: File, onLine: (String) -> Unit = {}): Pair<Int, String> { prepare()
        return exec(bin(active), listOf("--ffmpeg-location", "$root/bin", "--js-runtimes", "quickjs:$root/bin/qjs") + args, dir, onLine) }

    private suspend fun versionOf(f: File): String { val b = StringBuffer(); val (c, e) = exec(f, listOf("--version"), Forge.app.cacheDir) { b.append(it) }
        if (c != 0) throw ToolException("yt-dlp did not start.", Exception(e)); return b.toString().trim() }
    /** Starts the program and loads every site module: catches wrong Python versions and broken packages. */
    private suspend fun test(f: File): String { val v = versionOf(f); var n = 0; val (c, e) = exec(f, listOf("--list-extractors"), Forge.app.cacheDir) { n++ }
        if (c != 0 || n < 100) throw ToolException("yt-dlp started but could not load its site modules.", Exception(e)); return "$v, $n site modules" }

    override suspend fun version(): String { prepare(); return versionOf(bin(active)) }
    override suspend fun health(): Health { prepare(); val t = test(bin(active)); val b = StringBuffer()
        val js = File(Forge.app.cacheDir, "t.js").apply { writeText("console.log(6*7)") }
        val (c, e) = runProgram(listOf("$root/bin/qjs", js.path), FFmpegEngine.env, Forge.app.cacheDir) { b.append(it) }; js.delete()
        return if (c == 0 && b.toString().trim() == "42") Health(true, "Version $t; JavaScript runtime works") else Health(false, "Version $t, but the JavaScript runtime failed: ${e.take(200)}") }

    private fun open(url: String, trusted: (URL) -> Boolean = UpdateRules::trusted): HttpURLConnection { var u = URL(url)
        repeat(6) { if (!trusted(u)) fail("The update server redirected to an untrusted address (${u.host}).")
            val c = (u.openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = false; setRequestProperty("User-Agent", "EverKit"); setRequestProperty("Accept", if (u.host == "api.github.com") "application/vnd.github+json" else "*/*") }
            when (c.responseCode) { 200 -> return c; 301, 302, 303, 307, 308 -> { u = URL(u, c.getHeaderField("Location")); c.disconnect() }; 403, 429 -> { c.disconnect(); fail("GitHub is limiting requests from this network. Try again in an hour.") }; else -> { val k = c.responseCode; c.disconnect(); fail("The update server answered with error $k.") } } }
        fail("The update server redirected too many times.") }
    /** Downloads a language pack from the official Tesseract repository. The caller verifies the file. */
    suspend fun languagePack(url: String, to: File, limit: Long, progress: (Float) -> Unit) = try { withContext(Dispatchers.IO) { val c = open(url, UpdateRules::packHost); try { save(c, to, limit) { got, len -> if (len > 0) progress(got.toFloat() / len) } } finally { c.disconnect() } } } catch (e: java.io.IOException) { throw ToolException("The language could not be downloaded. Check your connection.", e) }
    private suspend fun save(c: HttpURLConnection, f: File, limit: Long, step: (Long, Long) -> Unit) { val len = c.contentLengthLong; var got = 0L
        c.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { currentCoroutineContext().ensureActive(); val n = i.read(b); if (n < 0) break; got += n; if (got > limit) fail("The download is larger than expected."); o.write(b, 0, n); step(got, len) } } } }
    private suspend fun text(url: String): String = net { open(url).run { try { inputStream.use { it.readBytes().decodeToString() } } finally { disconnect() } } }
    private suspend fun <T> net(f: suspend () -> T): T = withContext(Dispatchers.IO) { try { f() } catch (e: java.io.IOException) { throw ToolException("Could not reach the update server. Check your connection. The installed version still works.", e) } }

    override suspend fun releases(): List<Release> { val ch = channel; val repo = if (ch == "nightly") "yt-dlp/yt-dlp-nightly-builds" else "yt-dlp/yt-dlp"
        val a = JSONArray(text("https://api.github.com/repos/$repo/releases?per_page=12")); prefs.edit().putLong("check", System.currentTimeMillis()).apply()
        return (0 until a.length()).mapNotNull { i -> val r = a.getJSONObject(i); val t = r.getString("tag_name"); val s = r.getJSONArray("assets")
            val m = (0 until s.length()).associate { s.getJSONObject(it).let { x -> x.getString("name") to x.getString("browser_download_url") } }
            if (!UpdateRules.tag.matches(t) || "yt-dlp" !in m || "SHA2-256SUMS" !in m) null else Release(t, ch, m.getValue("yt-dlp"), m.getValue("SHA2-256SUMS"), r.optString("body").take(6000)) } }

    override suspend fun install(release: Release, progress: (Float, String) -> Unit) = lock.withLock {
        require(UpdateRules.tag.matches(release.version)); prepare(); val before = active; val tmp = File(root, "incoming").apply { deleteRecursively(); mkdirs() }; val f = File(tmp, "yt-dlp")
        try {
            note("Installing ${release.version} (${release.channel}); active is $before"); progress(0f, "Getting checksums")
            val want = UpdateRules.sumFor(text(release.sumsUrl), "yt-dlp") ?: fail("The release has no checksum, so it was not installed.")
            net { val c = open(release.url); try { save(c, f, 60_000_000) { got, len -> progress(if (len > 0) got.toFloat() / len * .8f else 0f, "Downloading") } } finally { c.disconnect() } }
            progress(.85f, "Verifying"); val sha = withContext(Dispatchers.IO) { UpdateRules.sha256(f) }; if (sha != want) fail("The download does not match its published checksum, so it was not installed.")
            if (!UpdateRules.looksRight(f)) fail("The download is not a valid yt-dlp package."); progress(.9f, "Testing the new version")
            val t = test(f); if (!t.startsWith("${release.version},")) fail("The download reports a different version ($t).")
            activate(release.version, f); note("Verified sha256 $sha; test passed: $t; activated"); progress(1f, "Updated to ${release.version}")
        } catch (e: Throwable) { note("Not installed, still on $before: ${if (e is CancellationException) "cancelled" else e.message}"); throw e } finally { tmp.deleteRecursively() }
    }
    /** For tests and offline use: the same checks as [install], with a local file and an expected checksum. */
    internal suspend fun installLocal(f: File, version: String, want: String) = lock.withLock { prepare(); if (UpdateRules.sha256(f) != want) fail("The file does not match its checksum."); if (!UpdateRules.looksRight(f)) fail("Not a valid yt-dlp package."); if (!test(f).startsWith("$version,")) fail("Different version."); activate(version, f) }

    private fun activate(v: String, from: File) { val old = active; bin(v).parentFile!!.mkdirs(); val t = File(bin(v).parentFile, "new"); from.copyTo(t, true); Os.rename(t.path, bin(v).path)
        if (old != v) point("previous", old); point("active", v); File(root, "versions").listFiles()?.filter { it.name !in setOf(v, old, BUNDLED) }?.forEach { it.deleteRecursively() } }
    override suspend fun rollback() = lock.withLock { prepare(); val p = previous ?: fail("There is no previous version to go back to."); val now = active; test(bin(p)); point("active", p); point("previous", now); note("Rolled back from $now to $p") }
    override suspend fun reset() = lock.withLock { prepare(); val now = active; bin(BUNDLED).delete(); prepare(); test(bin(BUNDLED)); point("active", BUNDLED); if (now != BUNDLED) point("previous", now); note("Restored the version that came with the app") }

    data class Info(val title: String, val by: String, val seconds: Int, val site: String, val heights: List<Int>, val count: Int)
    suspend fun info(url: String): Info { val dir = File(Forge.app.cacheDir, "info").apply { mkdirs() }; val b = StringBuffer()
        val (c, e) = run(listOf("-J", "--flat-playlist", "--no-warnings", "--socket-timeout", "20", "--", Links.check(url)), dir) { b.append(it) }; if (c != 0) throw ToolException(Links.explain(e), Exception(e))
        val j = JSONObject(b.toString()); val f = j.optJSONArray("formats"); return Info(j.optString("title", "Untitled"), j.optString("uploader", j.optString("channel")).takeIf { it != "null" }.orEmpty(), j.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() }, j.optString("extractor_key"),
            (0 until (f?.length() ?: 0)).map { f!!.getJSONObject(it).optInt("height") }.filter { it > 0 }.distinct().sortedDescending(), j.optJSONArray("entries")?.length() ?: 0) }
}

object Links {
    fun check(s: String): String { val t = s.trim(); val u = runCatching { java.net.URI(t) }.getOrNull(); if (u?.scheme?.lowercase() !in setOf("http", "https") || u?.host.isNullOrBlank() || t.any { it.isWhitespace() || it.isISOControl() }) fail("\"${t.take(80)}\" is not a web address."); return t }
    fun find(s: String) = Regex("https?://\\S+").find(s)?.value?.trimEnd('.', ',', ')', '"')
    fun explain(e: String): String { val l = e.lines().lastOrNull { it.startsWith("ERROR") } ?: e.lines().lastOrNull { it.isNotBlank() }.orEmpty(); return when {
        "DRM" in l -> "This item is protected by DRM and cannot be downloaded."
        "Unsupported URL" in l -> "This website or page is not supported by yt-dlp."
        "Private video" in l || "members-only" in l || "login" in l.lowercase() || "Sign in" in l -> "The site only offers this item to signed-in users, or it is refusing automated access."
        "Unable to download" in l && ("resolve" in l || "Errno" in l || "timed out" in l) -> "The website could not be reached. Check your connection."
        "Requested format is not available" in l -> "That quality is not available for this item. Choose \"Best quality\"."
        "ostprocessing" in l -> "The file was downloaded but could not be changed to the type you asked for. Choose MKV as the video container, or turn off artwork, and try again."
        else -> "The download failed: ${l.removePrefix("ERROR: ").replace(Regex("/data/\\S*/"), "").take(260)}\nIf this site used to work, tap Update to newest on the Download media page." } }
}

object DownloadModule {
    fun register() {
        Forge.add(YtDlp)
        Forge.add(ToolSpec("dl.media", "Download media", Category.DOWNLOAD, "Save video or audio from a web address. Only download what you own or have permission to save.", emptySet(), "ytdlp", listOf(
            TextP("url", "Web address", required = true, lines = 2, rule = { v -> v.lines().filter { it.isNotBlank() }.firstNotNullOfOrNull { runCatching { Links.check(it) }.exceptionOrNull()?.message } }, help = "Several addresses: one per line"),
            ChoiceP("preset", "Save as", listOf("best" to "Best quality video", "1080" to "Video up to 1080p", "720" to "Video up to 720p", "480" to "Video up to 480p (saves data)", "mp3" to "MP3 audio", "m4a" to "M4A audio", "opus" to "OPUS audio", "flac" to "FLAC audio (larger, not better than the source)")),
            ChoiceP("box", "Video container", listOf("mp4" to "MP4", "mkv" to "MKV (accepts everything)"), advanced = true), BoolP("meta", "Embed title, artist and chapters", true), BoolP("thumb", "Embed artwork", true), BoolP("subs", "Download and embed subtitles"),
            TextP("lang", "Subtitle languages", "en.*", "e.g. en.*,de", true, rule = { if (Regex("[A-Za-z0-9.*,_-]{1,100}").matches(it)) null else "Use language codes separated by commas" }), BoolP("list", "Download the whole playlist or channel"),
            TextP("items", "Playlist items", "", "e.g. 1-5,8. Blank = all", true, rule = { if (Regex("[0-9,:-]{1,200}").matches(it)) null else "Use numbers such as 1-5,8" }), BoolP("json", "Also save details and description", advanced = true), NumP("limit", "Speed limit (KB/s, 0 = none)", "0", 0.0, 1e6, advanced = true)), 0, 0, network = true) { download() })
    }
    private suspend fun ToolContext.download() {
        val urls = args.str("url").lines().filter { it.isNotBlank() }.map(Links::check); val p = args.str("preset"); val sound = p in setOf("mp3", "m4a", "opus", "flac"); val box = args.str("box")
        val o = buildList { addAll(listOf("--newline", "--no-mtime", "--windows-filenames", "--trim-filenames", "120", "--retries", "5", "--fragment-retries", "10", "--continue", "--socket-timeout", "30", "--max-filesize", "${app.cacheDir.usableSpace / 2}", "--progress-template", "download:FF|%(progress._percent_str)s|%(progress._speed_str)s|%(progress._eta_str)s", "-P", adoptDir.path, "-P", "temp:${work.path}"))
            if (sound) addAll(listOf("-f", if (p == "m4a") "ba[ext=m4a]/ba/b" else "ba/b", "-x", "--audio-format", p, "--audio-quality", "0")) else { val h = p.toIntOrNull(); val l = if (h != null) "[height<=$h]" else ""
                addAll(listOf("-f", (if (box == "mp4") "bv*$l[vcodec^=avc1]+ba[ext=m4a]/" else "").takeIf { h != null }.orEmpty() + "bv*$l+ba/b$l", "--merge-output-format", box, "--remux-video", if (box == "mp4") "ogg>mkv/ogv>mkv/webm>mkv/avi>mkv/wmv>mkv/mp4" else box)) } // MP4 cannot hold what those files usually have inside
            if (args.bool("meta")) add("--embed-metadata"); if (args.bool("thumb")) addAll(listOf("--embed-thumbnail", "--convert-thumbnails", "jpg")); if (args.bool("subs") && !sound) addAll(listOf("--write-subs", "--embed-subs", "--sub-langs", args.str("lang")))
            if (args.bool("json")) addAll(listOf("--write-info-json", "--write-description")); if (args.num("limit") > 0) addAll(listOf("-r", "${args.int("limit")}K"))
            if (args.bool("list")) { addAll(listOf("--yes-playlist", "-i", "-o", "%(playlist_index&{} - |)s%(title)s.%(ext)s")); if (args.str("items").isNotBlank()) addAll(listOf("-I", args.str("items"))) } else addAll(listOf("--no-playlist", "-o", "%(title)s.%(ext)s")) }
        urls.forEachIndexed { i, u -> val base = i / urls.size.toFloat(); progress(base, "Finding media")
            val (c, e) = YtDlp.run(o + listOf("--", u), work) { l -> if (l.startsWith("FF|")) { val f = l.split('|').map { it.trim() }; tick(base + (f[1].removeSuffix("%").toFloatOrNull() ?: 0f) / 100 / urls.size, "${f[1]} at ${f[2]}, ${f[3]} left") } else if (l.startsWith("[ExtractAudio]") || l.startsWith("[Merger]") || l.startsWith("[Embed") || l.startsWith("[VideoRemuxer]")) tick(base + .99f / urls.size, "Finishing file") }
            if (c != 0) { val any = adoptDir.walk().any { it.isFile }; if (any && (urls.size > 1 || args.bool("list"))) warn("Some items failed. ${Links.explain(e)}") else throw ToolException(Links.explain(e), Exception(e)) } }
        adopt(adoptDir); if (outputs.isEmpty()) fail("Nothing was downloaded. The item may be larger than the free storage allows.")
    }
}
