package com.fileforge.ocr

import android.content.Context
import android.graphics.*
import android.net.Uri
import com.fileforge.core.*
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.*
import com.googlecode.tesseract.android.TessBaseAPI.PageSegMode
import kotlinx.coroutines.*
import java.io.File
import java.security.MessageDigest
import kotlin.math.*

/** A language for text recognition. [sha] is the file's Git object id in the official repository at the pinned release. */
class Pack(val code: String, val name: String, val size: Long, val sha: String) {
    val url get() = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/$code.traineddata"
}

/** Language packs: some ship with the app, others can be added from a file or, in the Direct edition, downloaded. */
object Packs {
    private val prefs get() = Forge.app.getSharedPreferences("packs", Context.MODE_PRIVATE)
    /** Tesseract expects a folder of this name inside the path it is given. */
    internal val home get() = File(Forge.app.noBackupFilesDir, "ocr")
    private val dir get() = File(home, "tessdata")
    private val bundled by lazy { Forge.app.assets.list("tessdata")!!.map { it.removeSuffix(".traineddata") }.toSet() }
    val catalogue: List<Pack> by lazy { Forge.app.assets.open("packs.tsv").bufferedReader().readLines().map { it.split('\t') }.map { Pack(it[0], it[1], it[2].toLong(), it[3]) } }
    /** Set only by the edition that may use the internet. */
    var fetch: (suspend (url: String, to: File, limit: Long, progress: (Float) -> Unit) -> Unit)? = null

    /** Languages chosen last time. */
    var last: String get() = prefs.getString("last", null) ?: "eng"; set(v) = prefs.edit().putString("last", v).apply()

    fun name(code: String) = catalogue.firstOrNull { it.code == code }?.name ?: code

    @Synchronized fun prepare() {
        dir.mkdirs(); val gone = prefs.getStringSet("removed", emptySet())!!
        for (c in bundled - gone) { val f = File(dir, "$c.traineddata"); if (f.exists()) continue
            val t = File(home, "$c.tmp"); Forge.app.assets.open("tessdata/$c.traineddata").use { i -> t.outputStream().use { i.copyTo(it) } }; check(t.renameTo(f)) }
    }
    fun installed(): List<String> { prepare(); return dir.list().orEmpty().filter { it.endsWith(".traineddata") }.map { it.removeSuffix(".traineddata") }.sortedBy(::name) }

    fun remove(code: String) { if (installed().size == 1) fail("Keep at least one language.")
        File(dir, "$code.traineddata").delete(); if (code in bundled) prefs.edit().putStringSet("removed", prefs.getStringSet("removed", emptySet())!! + code).apply() }

    suspend fun download(p: Pack, progress: (Float) -> Unit) = withContext(Dispatchers.IO) { val t = File(home.apply { mkdirs() }, "incoming.tmp")
        try { if (p.code in bundled) Forge.app.assets.open("tessdata/${p.code}.traineddata").use { i -> t.outputStream().use { i.copyTo(it) } }
            else (fetch ?: fail("This edition cannot use the internet. Add the language from a file instead."))(p.url, t, p.size + 1024, progress)
            if (blobId(t) != p.sha) fail("The download does not match the official ${p.name} file, so it was not installed."); activate(t, p.code) } finally { t.delete() } }

    /** Installs a file the user picked, e.g. a more accurate "best" model. The file name gives the language code. */
    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) { val n = Storage.info(uri).first; val code = n.removeSuffix(".traineddata")
        if (!n.endsWith(".traineddata") || !Regex("[A-Za-z_]{3,14}").matches(code)) fail("Choose a Tesseract language file such as fra.traineddata.")
        val c = code.lowercase(); val box = File(home, "import").apply { deleteRecursively() }
        try { activate(Storage.copyIn(uri, "$c.traineddata", box), c); c } finally { box.deleteRecursively() } }

    fun canRestore(p: Pack) = p.code in bundled || fetch != null

    /** Loads the file before it replaces anything, so a damaged one is never activated. */
    private fun activate(f: File, code: String) { val box = File(home, "check/tessdata").apply { deleteRecursively(); mkdirs() }
        try { val t = File(box, "$code.traineddata"); f.copyTo(t); val api = TessBaseAPI(); val ok = try { api.init(box.parent!!, code, TessBaseAPI.OEM_LSTM_ONLY) } catch (_: RuntimeException) { false } finally { api.recycle() }
            if (!ok) fail("That file is not a working language pack for this version of Tesseract.")
            dir.mkdirs(); val to = File(dir, "$code.traineddata"); android.system.Os.rename(t.path, to.path) } finally { box.parentFile!!.deleteRecursively() }
        prefs.edit().putStringSet("removed", prefs.getStringSet("removed", emptySet())!! - code).apply() }

    internal fun blobId(f: File): String { val d = MessageDigest.getInstance("SHA-1"); d.update("blob ${f.length()}\u0000".toByteArray()); f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
}

object OcrEngine : Engine {
    override val id = "tesseract"
    override val name = "Tesseract OCR"
    override val licence = "Apache-2.0"
    override val source = "https://github.com/tesseract-ocr/tesseract"
    override val about = "Reads text in pictures and scans, entirely on this device."
    private val number by lazy { TessBaseAPI().run { try { version } finally { recycle() } } }
    override suspend fun version() = number
    override suspend fun health(): Health { val lang = Packs.installed().let { if ("eng" in it) "eng" else it.first() }
        val b = Bitmap.createBitmap(900, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); Canvas(this).drawText("7391 2846", 60f, 105f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 72f }) }
        val t = Reader(lang).use { it.read(b).plain() }; return Health("7391" in t && "2846" in t, "Read \"$t\" from a test picture; ${Packs.installed().size} languages installed") }
}

class Word(val text: String, val sure: Float, val box: Rect, val line: Int, val para: Int, val row: Rect) {
    /** Tesseract can also read words that run up or down the page. */
    val sideways get() = text.length >= 3 && box.height() > box.width() * 1.3
}

/** Everything read from one picture. */
class Reading(val words: List<Word>, val width: Int, val height: Int) {
    /** Amount of text read with confidence, for comparing two attempts at the same picture. */
    val score get() = words.sumOf { if (it.sure > 60) it.text.length else 0 }
    val sure get() = if (words.isEmpty()) 0f else (words.sumOf { it.sure.toDouble() * it.text.length } / words.sumOf { it.text.length }).toFloat()

    fun plain(): String { val lines = words.groupBy { it.line }.values.toList(); val step = lines.zipWithNext { a, b -> b[0].row.top - a[0].row.top }; val usual = step.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0 else it[(it.size - 1) / 2] }
        return buildString { lines.forEachIndexed { n, l -> l.forEachIndexed { i, w -> append(w.text); if (i < l.lastIndex && spaced(w, l[i + 1])) append(' ') }
            // Widely spaced lines are often reported as separate paragraphs; only a gap wider than usual is one.
            if (n < lines.lastIndex) append(if (lines[n + 1][0].para != l[0].para && step[n] !in 1..(usual * 1.3).toInt()) "\n\n" else "\n") } } }

    /** Keeps columns and indents by placing words on a character grid. */
    fun layout(): String { if (words.isEmpty()) return ""; val cw = words.map { it.box.width() / it.text.length.toFloat() }.sorted()[words.size / 2].coerceAtLeast(1f); val left = words.minOf { it.box.left }
        val rows = ArrayList<MutableList<Word>>(); words.groupBy { it.line }.values.sortedBy { l -> l[0].row.centerY() }.forEach { l -> val r = rows.lastOrNull(); val y = l[0].row
            if (r != null && r[0].row.let { min(it.bottom, y.bottom) - max(it.top, y.top) > min(it.height(), y.height()) * .55 }) r += l else rows += l.toMutableList() }
        val step = rows.zipWithNext { a, b -> b[0].row.top - a[0].row.top }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 1 else it[it.size / 3] }; val out = StringBuilder(); var last: Rect? = null
        for (r in rows) { last?.let { if (r[0].row.top - it.top > step * 1.8) out.append('\n') }; last = r[0].row; val s = StringBuilder()
            r.sortedBy { it.box.left }.forEach { w -> val at = ((w.box.left - left) / cw).roundToInt(); if (s.isNotEmpty() && s.length >= at) s.append(' '); while (s.length < at) s.append(' '); s.append(w.text) }; out.append(s).append('\n') }
        return out.toString().trimEnd() }

    companion object { // Chinese, Japanese and Thai do not put spaces between words.
        fun spaced(a: Word, b: Word): Boolean { fun tight(c: Int) = Character.UnicodeScript.of(c) in setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI, Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER)
            return !(tight(a.text.codePointBefore(a.text.length)) && tight(b.text.codePointAt(0))) } }
}

/** One loaded recogniser. Not thread-safe; reuse it for all pages of a job. */
class Reader(langs: String) : AutoCloseable {
    @Volatile private var percent: (Int) -> Boolean = { true }
    private lateinit var api: TessBaseAPI
    init { val have = Packs.installed(); langs.split('+').firstOrNull { it !in have }?.let { fail("The language \"${Packs.name(it)}\" is not installed. Add it in Engines.") }
        api = TessBaseAPI { if (!percent(it.percent)) api.stop() }
        if (!api.init(Packs.home.path, langs, TessBaseAPI.OEM_LSTM_ONLY)) { api.recycle(); fail("The text recogniser could not start with these languages.") }
        api.setVariable("user_defined_dpi", "300") }

    suspend fun read(b: Bitmap, sparse: Boolean = false, onPercent: (Int) -> Unit = {}): Reading = withContext(Dispatchers.IO) { val job = currentCoroutineContext()
        percent = { onPercent(it); job.isActive }
        api.pageSegMode = if (sparse) PageSegMode.PSM_SPARSE_TEXT else PageSegMode.PSM_AUTO
        val src = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        api.setImage(src); if (src !== b) src.recycle()
        api.getHOCRText(0) // The call that reports progress and can be stopped; the iterator below reuses its result.
        job.ensureActive(); val out = ArrayList<Word>(); val it = api.resultIterator
        if (it != null) { it.begin(); var line = -1; var para = -1; var row = Rect()
            do { if (it.isAtBeginningOf(RIL_PARA)) para++; if (it.isAtBeginningOf(RIL_TEXTLINE)) { line++; row = it.getBoundingRect(RIL_TEXTLINE) }
                val t = it.getUTF8Text(RIL_WORD)?.trim().orEmpty(); val c = it.confidence(RIL_WORD); val r = it.getBoundingRect(RIL_WORD)
                if (t.isNotEmpty() && c > 12 && r.width() > 0 && r.height() > 0) out += Word(t, c, r, line, para, row) } while (it.next(RIL_WORD)); it.delete() }
        api.clear(); Reading(out, b.width, b.height) }

    /** Clockwise turn that makes the text upright: tries reading each way and compares how much makes sense. */
    suspend fun upright(b: Bitmap): Int { val z = min(1f, 1500f / max(b.width, b.height)); var best = 0; var top = 0; var first = 0
        for (t in listOf(0, 180, 90, 270)) { val s = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { setScale(z, z); postRotate(t.toFloat()) }, true)
            val n = read(s).words.sumOf { w -> if (w.sure > 78 && !w.sideways && w.text.count(Char::isLetterOrDigit) >= 3) w.text.length else 0 }; if (s !== b) s.recycle()
            if (t == 0) { first = n; if (n > 120) return 0 }; if (n > top) { top = n; best = t }; if (n > 250) break }
        return if (top > first * 1.5 + 12) best else 0 }

    override fun close() = api.recycle()
}
