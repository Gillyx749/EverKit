package com.fileforge.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix as AMatrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.fileforge.core.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.util.Matrix
import java.io.File

object PdfEngine : Engine {
    override val id = "pdfbox"
    override val name = "PDFBox + Android PdfRenderer"
    override val licence = "Apache-2.0"
    override val source = "https://github.com/TomRoush/PdfBox-Android"
    override val about = "Reads, edits and writes PDF structure. Page previews use Android's own renderer."
    override suspend fun version() = "2.0.27.0"
    override suspend fun health(): Health {
        val f = File.createTempFile("health", ".pdf", Forge.app.cacheDir)
        return try {
            PDDocument().use { d -> d.addPage(PDPage(PDRectangle.A4)); d.save(f) }
            val w = Pages(f).use { it.size(0).first }
            Health(w == 595, "Created and rendered a test page")
        } finally { f.delete() }
    }
}

/** Android's renderer; pages come out as displayed, with rotation applied. Not thread-safe. */
class Pages(file: File) : AutoCloseable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val r = try { PdfRenderer(fd) } catch (e: Exception) {
        fd.close()
        throw ToolException(if (e is SecurityException) "This PDF is password protected. Use \"Remove password\" first."
            else "This PDF is damaged or not a valid PDF.", e)
    }
    val count get() = r.pageCount
    private val shapes = java.util.concurrent.ConcurrentHashMap<Int, Float>()
    /** Width over height, as last seen, so that a list of pages does not jump. */
    fun shape(i: Int): Float = shapes[i] ?: shapes.values.firstOrNull() ?: 0.707f
    @Synchronized fun size(i: Int): Pair<Int, Int> = r.openPage(i).use { shapes[i] = it.width / it.height.toFloat(); it.width to it.height }
    @Synchronized fun render(i: Int, scale: Float, maxPixels: Long = 24_000_000): Bitmap = r.openPage(i).use { p ->
        val s = minOf(scale.toDouble(), Math.sqrt(maxPixels / (p.width.toDouble() * p.height)))
        val b = Bitmap.createBitmap((p.width * s).toInt().coerceAtLeast(1), (p.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        p.render(b, null, AMatrix().apply { setScale(b.width / p.width.toFloat(), b.height / p.height.toFloat()) }, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        b
    }
    @Synchronized override fun close() { r.close(); fd.close() }
}

fun ToolContext.memory(): MemoryUsageSetting = MemoryUsageSetting.setupMixed(48L shl 20).setTempDir(work)

fun ToolContext.open(f: File = input, password: String = ""): PDDocument = try {
    PDDocument.load(f, password, memory())
} catch (e: InvalidPasswordException) {
    throw ToolException(if (password.isEmpty()) "\"${f.name}\" is password protected. Use \"Remove password\" first." else "The password is not correct.", e)
} catch (e: java.io.IOException) {
    throw ToolException("\"${f.name}\" is damaged or is not a valid PDF. \"Repair PDF\" may help.", e)
}

/** Opens for modification, honouring owner restrictions and warning about signatures. */
fun ToolContext.edit(f: File = input): PDDocument = open(f).also { d ->
    if (d.isEncrypted) {
        d.close(); fail("\"${f.name}\" is encrypted. Use \"Remove password\" first, then protect the result again.")
    }
    if (d.signatureDictionaries.isNotEmpty()) warn("This PDF had a digital signature. Changing the file makes that signature invalid.")
}

fun ToolContext.save(d: PDDocument, suffix: String, single: Boolean = true): File =
    output("${Names.stem(input.name)}$suffix", "pdf", single).also { d.save(it) }

val PDPage.box: PDRectangle get() = cropBox
val PDPage.turned get() = ((rotation % 360) + 360) % 360

/** Page size as the reader sees it, plus the matrix from that space (origin bottom-left) into page space. */
class View(page: PDPage) {
    private val b = page.box
    private val r = page.turned
    val turned get() = r
    val width = if (r % 180 == 0) b.width else b.height
    val height = if (r % 180 == 0) b.height else b.width
    val matrix: Matrix = when (r) {
        90 -> Matrix(0f, 1f, -1f, 0f, b.lowerLeftX + b.width, b.lowerLeftY)
        180 -> Matrix(-1f, 0f, 0f, -1f, b.lowerLeftX + b.width, b.lowerLeftY + b.height)
        270 -> Matrix(0f, -1f, 1f, 0f, b.lowerLeftX, b.lowerLeftY + b.height)
        else -> Matrix(1f, 0f, 0f, 1f, b.lowerLeftX, b.lowerLeftY)
    }
    /** Page-space rectangle for a region drawn on the displayed page. */
    fun rect(g: Region): PDRectangle {
        val a = matrix.transformPoint(g.x * width, (1 - g.y) * height)
        val c = matrix.transformPoint((g.x + g.w).coerceAtMost(1f) * width, (1 - (g.y + g.h).coerceAtMost(1f)) * height)
        return PDRectangle(minOf(a.x, c.x), minOf(a.y, c.y), Math.abs(a.x - c.x), Math.abs(a.y - c.y))
    }
}

/** Draws on top of (or underneath) a page in displayed coordinates. */
inline fun PDDocument.overlay(page: PDPage, under: Boolean = false, draw: PDPageContentStream.(View) -> Unit) {
    val v = View(page)
    PDPageContentStream(this, page, if (under) AppendMode.PREPEND else AppendMode.APPEND, true, !under).use {
        it.saveGraphicsState(); it.transform(v.matrix); it.draw(v); it.restoreGraphicsState()
    }
}

/** Embedded Liberation Sans: covers Latin, Greek and Cyrillic. Other characters are replaced, with a warning. */
class Face(private val c: ToolContext, d: PDDocument) {
    val font: PDType0Font = PDType0Font.load(d, c.app.assets.open("com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf"))
    private val ok = HashMap<Int, Boolean>()
    fun clean(s: String): String = buildString {
        s.replace("\t", "    ").codePoints().forEach { cp ->
            val t = String(Character.toChars(cp))
            if (ok.getOrPut(cp) { runCatching { font.encode(t) }.isSuccess }) append(t)
            else if (!Character.isISOControl(cp)) { append('?'); c.warn("Some characters are not in the built-in font and were replaced with \"?\".") }
        }
    }
    fun width(s: String, size: Float) = font.getStringWidth(s) / 1000f * size
}

fun ToolContext.pages(d: PDDocument, id: String = "pages") = PageSpec.parse(args.str(id), d.numberOfPages)

fun hex(s: String): FloatArray = s.removePrefix("#").toInt(16).let {
    floatArrayOf((it shr 16 and 255) / 255f, (it shr 8 and 255) / 255f, (it and 255) / 255f) }

const val MM = 72f / 25.4f
val SIZES = mapOf("a3" to (842f to 1191f), "a4" to (595.28f to 841.89f), "a5" to (420f to 595.28f), "letter" to (612f to 792f), "legal" to (612f to 1008f))

/** Loads a picture upright and no larger than needed. */
fun picture(f: File, maxSide: Int): Bitmap = try {
    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(f)) { dec, info, _ ->
        dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        val m = maxOf(info.size.width, info.size.height)
        if (m > maxSide) dec.setTargetSize((info.size.width.toLong() * maxSide / m).toInt().coerceAtLeast(1), (info.size.height.toLong() * maxSide / m).toInt().coerceAtLeast(1))
    }
} catch (e: Exception) { throw ToolException("\"${f.name}\" is not a picture this device can read.", e) }

fun Bitmap.opaque(): Bitmap = if (!hasAlpha()) this else Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
    it.eraseColor(Color.WHITE); Canvas(it).drawBitmap(this, 0f, 0f, null); it.setHasAlpha(false) }

object PdfModule {
    fun register() {
        PDFBoxResourceLoader.init(Forge.app)
        Forge.add(PdfEngine)
        Forge.validators["pdf"] = { f ->
            try { PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly()).use { if (it.numberOfPages == 0) fail("The resulting PDF has no pages.") } }
            catch (e: InvalidPasswordException) { /* protected on purpose; Protect PDF checks it with the password */ }
        }
        organiseTools(); contentTools(); secureTools()
    }
    val ACROFORM: COSName = COSName.ACRO_FORM
}

/** Whether the PDF has any words at all, and the pages that hold [words]. [step] may stop it by throwing. */
fun pagesWith(file: File, words: String, step: () -> Unit): Pair<Boolean, List<Int>> {
    PDFBoxResourceLoader.init(Forge.app)
    fun plain(s: String) = s.replace(Regex("\\s+"), " ")
    return PDDocument.load(file, MemoryUsageSetting.setupMixed(48L shl 20).setTempDir(Forge.app.cacheDir)).use { d ->
        var any = false
        val hits = (0 until d.numberOfPages).filter { i ->
            step(); val t = plain(com.tom_roush.pdfbox.text.PDFTextStripper().apply { startPage = i + 1; endPage = i + 1 }.getText(d)); if (t.isNotBlank()) any = true
            t.contains(plain(words), true)
        }
        any to hits
    }
}
