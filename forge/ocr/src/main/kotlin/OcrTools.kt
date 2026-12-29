package com.fileforge.ocr

import android.graphics.*
import com.fileforge.core.*
import com.fileforge.core.Shape
import com.fileforge.pdf.*
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.*
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.DeflaterOutputStream
import kotlin.math.*

private val PICS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif", "avif")

/** Cutting out, straightening and cleaning a page. Shared by the job and the on-screen preview. */
object Scan {
    val MODES = listOf("color" to "Colour", "gray" to "Greyscale", "bw" to "Black and white", "photo" to "As photographed")
    fun load(f: java.io.File, maxSide: Int) = picture(f, maxSide).opaque()

    fun corners(b: Bitmap): List<Float>? { val z = 256f / max(b.width, b.height); val w = (b.width * z).toInt(); val h = (b.height * z).toInt()
        // Halve repeatedly first: one big reduction would skip pixels and turn texture into noise.
        var s = b; while (s.width > w * 2) { val n = Bitmap.createScaledBitmap(s, s.width / 2, s.height / 2, true); if (s !== b) s.recycle(); s = n }
        val t = Bitmap.createScaledBitmap(s, w, h, true); val px = IntArray(w * h); t.getPixels(px, 0, w, 0, 0, w, h); if (t !== b) t.recycle(); if (s !== b && s !== t) s.recycle()
        return Edges.find(ByteArray(w * h) { val c = px[it]; (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8).toByte() }, w, h)?.let { c ->
        // Pull in by half a percent so no sliver of desk remains along the edges.
        val mx = (0..3).sumOf { c[it * 2].toDouble() } / 4; val my = (0..3).sumOf { c[it * 2 + 1].toDouble() } / 4; c.mapIndexed { i, v -> (v + ((if (i % 2 == 0) mx else my) - v) * .01).toFloat() } } }

    /** The four corners must form an outline that does not cross itself or collapse. */
    fun usable(c: List<Float>): Boolean { var sign = 0f; for (i in 0..3) { val j = (i + 1) % 4; val k = (i + 2) % 4; val z = (c[j * 2] - c[i * 2]) * (c[k * 2 + 1] - c[j * 2 + 1]) - (c[j * 2 + 1] - c[i * 2 + 1]) * (c[k * 2] - c[j * 2]); if (abs(z) < 1e-4f || z * sign < 0) return false; sign = z }; return true }

    /** Straightens the area inside [corners]. [longest] is the length of the result's longer side in pixels. */
    fun flatten(b: Bitmap, corners: List<Float>, turn: Int, longest: Int, snap: Boolean = true): Bitmap { if (!usable(corners)) fail("The page corners do not form a usable shape."); val p = DoubleArray(8) { corners[it] * (if (it % 2 == 0) b.width else b.height).toDouble() }
        val whole = corners == Shape.FULL; var r = if (whole) b.width / b.height.toDouble() else Edges.ratio(p, b.width.toDouble(), b.height.toDouble()); if (snap && !whole) r = Edges.snap(r)
        // Do not enlarge beyond the detail that was captured.
        fun side(i: Int, j: Int) = hypot(p[i * 2] - p[j * 2], p[i * 2 + 1] - p[j * 2 + 1])
        val seen = maxOf(side(0, 1), side(2, 3), side(1, 2), side(3, 0)); val long = min(longest.toDouble(), seen * 1.1)
        var w = max(8, (if (r >= 1) long else long * r).roundToInt()); var h = max(8, (if (r >= 1) long / r else long).roundToInt()); if (turn % 180 != 0) { val t = w; w = h; h = t }
        val from = FloatArray(8) { p[(it + 8 - turn / 90 * 2) % 8].toFloat() }; val to = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
        val m = Matrix(); if (!m.setPolyToPoly(from, 0, to, 0, 4)) fail("The page corners do not form a usable shape.")
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { o -> o.eraseColor(Color.WHITE); Canvas(o).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)); o.setHasAlpha(false) } }

    fun clean(b: Bitmap, mode: String, shadows: Boolean = true, sharpen: Boolean = true) { if (mode == "photo" && !sharpen) return
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); Clean.run(px, b.width, b.height, mode, shadows, sharpen); b.setPixels(px, 0, b.width, 0, 0, b.width, b.height) }

    /** Dark screens and photographs would be harmed by paper clean-up. */
    fun looksLikePaper(b: Bitmap): Boolean { val s = Bitmap.createScaledBitmap(b, 48, 48, true); val px = IntArray(48 * 48); s.getPixels(px, 0, 48, 0, 0, 48, 48); if (s !== b) s.recycle(); return px.map { (it shr 8) and 255 }.sorted()[px.size / 2] > 110 }
}

/** An invisible text layer. Uses Tesseract's empty-glyph font, so any script works and no visible font is embedded. */
class TextLayer(private val c: ToolContext, private val d: PDDocument) {
    private val name = COSName.getPDFName("FFread")
    private fun stream(b: ByteArray) = d.document.createCOSStream().apply { createOutputStream(COSName.FLATE_DECODE).use { it.write(b) } }
    private fun dict(vararg e: Pair<String, COSBase>) = COSDictionary().apply { e.forEach { (k, v) -> setItem(COSName.getPDFName(k), v) } }
    private fun n(s: String) = COSName.getPDFName(s)
    private fun i(v: Int) = COSInteger.get(v.toLong())
    private val font: COSDictionary by lazy {
        val file = c.app.assets.open("ghost.ttf").use { it.readBytes() }
        val desc = dict("Type" to n("FontDescriptor"), "FontName" to n("GlyphLessFont"), "Flags" to i(5), "ItalicAngle" to i(0), "Ascent" to i(1000), "Descent" to i(-1), "CapHeight" to i(1000), "StemV" to i(80),
            "FontBBox" to COSArray().apply { listOf(0, 0, 500, 1000).forEach { add(i(it)) } }, "FontFile2" to stream(file).apply { setInt(COSName.LENGTH1, file.size) })
        val cid = dict("Type" to n("Font"), "Subtype" to n("CIDFontType2"), "BaseFont" to n("GlyphLessFont"), "FontDescriptor" to desc, "DW" to i(500), "CIDToGIDMap" to stream(ByteArray(131072) { (it and 1).toByte() }),
            "CIDSystemInfo" to dict("Ordering" to COSString("Identity"), "Registry" to COSString("Adobe"), "Supplement" to i(0)))
        // Every code is the UTF-16 value itself. Ranges stay within one high byte, as the PDF specification asks.
        val map = buildString { append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
            (0..255).chunked(100).forEach { g -> append("${g.size} beginbfrange\n"); g.forEach { append("<%02X00> <%02XFF> <%02X00>\n".format(Locale.ROOT, it, it, it)) }; append("endbfrange\n") }; append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n") }
        dict("Type" to n("Font"), "Subtype" to n("Type0"), "BaseFont" to n("GlyphLessFont"), "Encoding" to n("Identity-H"), "DescendantFonts" to COSArray().apply { add(cid) }, "ToUnicode" to stream(map.toByteArray()))
    }

    @Suppress("DEPRECATION") fun add(page: PDPage, r: Reading) { if (r.words.isEmpty()) return
        val res = page.resources ?: PDResources().also { page.resources = it }; val fonts = res.cosObject.getDictionaryObject(COSName.FONT) as? COSDictionary ?: COSDictionary().also { res.cosObject.setItem(COSName.FONT, it) }; fonts.setItem(name, font)
        d.overlay(page) { v -> val kx = v.width / r.width; val ky = v.height / r.height; val s = StringBuilder("BT 3 Tr\n")
            r.words.forEachIndexed { k, w -> if (w.sideways) { // Placed reading upwards, the usual direction for margin text.
                    val size = (w.box.width() * kx).coerceIn(1f, 400f); val z = (w.box.height() * ky / (w.text.length * .5f * size) * 100).coerceIn(1f, 2000f)
                    s.append("/FFread %.2f Tf %.2f Tz 0 1 -1 0 %.2f %.2f Tm <".format(Locale.ROOT, size, z, w.box.right * kx, v.height - w.box.bottom * ky)); "${w.text} ".forEach { s.append("%04X".format(Locale.ROOT, it.code)) }; s.append("> Tj\n"); return@forEachIndexed }
                val size = (w.row.height() * ky).coerceIn(1f, 400f); val t = w.text; val z = (w.box.width() * kx / (t.length * .5f * size) * 100).coerceIn(1f, 2000f)
                val y = v.height - min(w.row.bottom.toFloat(), w.box.bottom + w.row.height() * .25f) * ky; val next = r.words.getOrNull(k + 1)
                s.append("/FFread %.2f Tf %.2f Tz 1 0 0 1 %.2f %.2f Tm <".format(Locale.ROOT, size, z, w.box.left * kx, y)); (if (next != null && next.line == w.line && Reading.spaced(w, next)) "$t " else t).forEach { s.append("%04X".format(Locale.ROOT, it.code)) }; s.append("> Tj\n") }
            appendRawCommands(s.append("ET\n").toString()) } }
}

object OcrModule {
    fun register() { Forge.add(OcrEngine); val L = LangP("lang", "Languages in the document"); val S = Category.SCAN
        Forge.add(ToolSpec("scan.document", "Scan documents", S, "Turn camera pictures into a clean PDF: finds the page, straightens it, removes shadows and makes the text searchable.", PICS, "tesseract", listOf(
            ShapesP("shapes", "Pages"), ChoiceP("mode", "Look", Scan.MODES), BoolP("shadows", "Remove shadows and whiten the paper", true), BoolP("sharpen", "Sharpen", true), BoolP("read", "Make the text searchable", true), L,
            BoolP("turn", "Turn pages upright automatically", true), ChoiceP("fmt", "Save as", listOf("pdf" to "PDF", "jpg" to "JPG pictures")), ChoiceP("dpi", "Scan quality", listOf("200" to "Standard", "300" to "High", "150" to "Small file"), "200"),
            ChoiceP("size", "Page size", listOf("auto" to "Match the page", "a4" to "A4", "letter" to "US Letter")), BoolP("keep", "Also save the original pictures"), NumP("q", "Picture quality", "80", 20.0, 100.0, advanced = true)), 1, 200) { scan() })
        Forge.add(ToolSpec("ocr.pdf", "Make PDF searchable", S, "Read scanned pages and add an invisible text layer, so you can search, select and copy. The pages look the same.", setOf("pdf"), "tesseract", listOf(PagesP("pages", "Pages"), L,
            BoolP("turn", "Turn sideways pages upright", true), BoolP("again", "Also read pages that already have text", help = "May make text appear twice when copied"), NumP("dpi", "Reading detail (DPI)", "300", 100.0, 500.0, advanced = true)), batch = true) { searchable() })
        Forge.add(ToolSpec("ocr.text", "Read text from pictures", S, "Get the words out of photos, screenshots and scanned PDFs as text you can edit and copy.", PICS + "pdf", "tesseract", listOf(L, ChoiceP("fmt", "Result", listOf("plain" to "Text", "layout" to "Text in columns, as laid out", "csv" to "Word list with confidence (CSV)")),
            RegionP("area", "Only read part of the page", "Optional. Applies to the first file.", multiple = true, required = false), PagesP("pages", "PDF pages", advanced = true), BoolP("turn", "Turn sideways pages upright", true), BoolP("clean", "Straighten and clean photographed pages", true, advanced = true)), 1, 200) { text() })
    }

    private suspend fun ToolContext.scan() { val shapes = args.str("shapes").ifBlank { null }?.split('|')?.map(Shape::parse); val mode = args.str("mode"); val pdf = args.str("fmt") == "pdf"; val long = args.int("dpi") * 297 * 10 / 254; val read = pdf && args.bool("read")
        val stem = if (inputs.size == 1 && !input.name.startsWith("scan-")) "${Names.stem(input.name)} scan" else "Scan ${java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm"))}"
        val reader = if (read || args.bool("turn")) Reader(args.str("lang")) else null; var words = 0; var sure = 0.0; var missed = 0; val out = if (pdf) output(stem, "pdf", !args.bool("keep")) else null
        try { PDDocument(memory()).use { d -> val layer = TextLayer(this, d)
            inputs.forEachIndexed { i, f -> val at = i / inputs.size.toFloat(); val part = 1f / inputs.size; val label = "Page ${i + 1} of ${inputs.size}"; progress(at, label); val s = shapes?.getOrNull(i) ?: Shape(null, null)
                val photo = Scan.load(f, 4200); val c = s.corners ?: Scan.corners(photo) ?: Shape.FULL.also { missed++ }; var b = Scan.flatten(photo, c, s.turn ?: 0, long); photo.recycle(); progress(at + part * .15f, "$label: cleaning")
                if (s.turn == null && reader != null && args.bool("turn")) { val t = reader.upright(b); if (t != 0) { val n = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(t.toFloat()) }, true); b.recycle(); b = n } }
                Scan.clean(b, mode, args.bool("shadows"), args.bool("sharpen"))
                if (!pdf) { output("$stem ${i + 1}", "jpg", inputs.size == 1 && !args.bool("keep")).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, args.int("q"), it) }; b.recycle(); return@forEachIndexed }
                val r = if (read) { progress(at + part * .4f, "$label: reading text"); reader!!.read(b) { p -> tick(at + part * (.4f + p * .005f), "$label: reading text") } } else null
                val (w, h) = sheet(b, args.str("size")); val z = min(w / b.width, h / b.height); val p = PDPage(PDRectangle(w, h)); d.addPage(p); val img = if (mode == "bw") oneBit(d, b) else JPEGFactory.createFromImage(d, b, args.num("q").toFloat() / 100)
                PDPageContentStream(d, p).use { it.drawImage(img, (w - b.width * z) / 2, (h - b.height * z) / 2, b.width * z, b.height * z) }
                if (r != null && r.words.isNotEmpty()) { layer.add(p, centred(r, w / z, h / z)); words += r.words.size; sure += r.sure * r.words.size.toDouble() }; b.recycle() }
            if (out != null) d.save(out) } } finally { reader?.close() }
        if (args.bool("keep")) inputs.forEachIndexed { i, f -> f.copyTo(output("$stem original ${i + 1}", Names.ext(f.name), false)) }
        if (missed > 0) notes += if (missed == inputs.size && missed == 1) "No page edges were found, so the whole picture was used." else "No page edges were found in $missed of ${inputs.size} pictures; those were used whole."
        if (read) report(words, sure) }

    /** Moves word positions when the picture does not fill the page. */
    private fun centred(r: Reading, w: Float, h: Float): Reading { val dx = ((w - r.width) / 2).toInt(); val dy = ((h - r.height) / 2).toInt(); if (dx == 0 && dy == 0) return r
        return Reading(r.words.map { x -> Word(x.text, x.sure, Rect(x.box).apply { offset(dx, dy) }, x.line, x.para, Rect(x.row).apply { offset(dx, dy) }) }, w.roundToInt(), h.roundToInt()) }

    private fun sheet(b: Bitmap, size: String): Pair<Float, Float> { val r = b.width / b.height.toDouble(); val wide = r > 1; val a = if (wide) r else 1 / r
        val s = SIZES[size] ?: when { abs(a - sqrt(2.0)) < .006 -> SIZES["a4"]!!; abs(a - 11 / 8.5) < .006 -> SIZES["letter"]!!; else -> (842 / a).toFloat() to 842f }; return if (wide) s.second to s.first else s }

    /** Black and white pages at one bit per pixel are far smaller than JPEG and stay crisp. */
    private fun oneBit(d: PDDocument, b: Bitmap): PDImageXObject { val px = IntArray(b.width); val row = ByteArray((b.width + 7) / 8); val o = ByteArrayOutputStream()
        DeflaterOutputStream(o, java.util.zip.Deflater(9)).use { z -> for (y in 0 until b.height) { b.getPixels(px, 0, b.width, 0, y, b.width, 1); row.fill(0); for (x in px.indices) if (px[x] and 255 > 127) row[x shr 3] = (row[x shr 3].toInt() or (128 shr (x and 7))).toByte(); z.write(row) } }
        return PDImageXObject(d, o.toByteArray().inputStream(), COSName.FLATE_DECODE, b.width, b.height, 1, PDDeviceGray.INSTANCE) }

    private fun ToolContext.report(words: Int, sure: Double) { if (words == 0) warn("No text was recognised. Check the language and that the picture is sharp.") else { val s = (sure / words).roundToInt(); notes += "Read $words words with $s% average confidence."; if (s < 70) warn("Much of the text was hard to read, so expect mistakes. A sharper, closer picture or the right language usually helps.") } }

    private suspend fun ToolContext.searchable() = edit().use { d -> val list = pages(d).distinct(); var words = 0; var sure = 0.0; var had = 0; val layer = TextLayer(this, d); val todo = if (args.bool("again")) list else list.filter { i -> val t = PDFTextStripper().apply { startPage = i + 1; endPage = i + 1 }.getText(d); (t.count(Char::isLetterOrDigit) < 12).also { if (!it) had++ } }
        if (todo.isEmpty()) fail("Every chosen page already has searchable text. To read them anyway, turn on \"Also read pages that already have text\".")
        Reader(args.str("lang")).use { rd -> Pages(input).use { pg -> todo.forEachIndexed { k, i -> val at = k / todo.size.toFloat(); val label = "Page ${i + 1}"; progress(at, "$label: reading"); val scale = args.num("dpi").toFloat() / 72; var b = pg.render(i, scale, 20_000_000)
            if (args.bool("turn")) { val t = rd.upright(b); if (t != 0) { d.getPage(i).let { it.rotation = (it.turned + t) % 360 }; val n = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(t.toFloat()) }, true); b.recycle(); b = n } }
            val r = rd.read(b) { p -> tick(at + p / 100f / todo.size, "$label: reading") }; b.recycle(); layer.add(d.getPage(i), r); words += r.words.size; sure += r.sure * r.words.size.toDouble() } } }
        if (words == 0) fail("No text was found on these pages. Check that the right language is chosen."); if (had > 0) notes += "$had pages already had text and were left as they were."; report(words, sure); save(d, " searchable") }

    private suspend fun ToolContext.text() { val areas = args.str("area").ifBlank { null }?.let(Region::parse); val fmt = args.str("fmt"); val out = StringBuilder(); var words = 0; var sure = 0.0; if (fmt == "csv") out.append("file,page,line,left,top,width,height,confidence,word\n")
        Reader(args.str("lang")).use { rd -> inputs.forEachIndexed { k, f -> val here = if (k == 0) areas else null; val pdf = Names.ext(f.name) == "pdf"; val pg = if (pdf) Pages(f) else null
            try { val list = if (pg == null) listOf(0) else here?.map { it.page - 1 }?.distinct()?.onEach { if (it >= pg.count) fail("The chosen area is on page ${it + 1}, which does not exist.") } ?: PageSpec.parse(args.str("pages"), pg.count)
                if (inputs.size > 1 && fmt != "csv") out.append("${if (k > 0) "\n\n" else ""}=== ${f.name} ===\n\n")
                list.forEachIndexed { n, i -> val at = (k + n / list.size.toFloat()) / inputs.size; val label = if (pg != null) "Page ${i + 1}" else f.name; progress(at, "$label: reading"); val full = pg?.render(i, 300 / 72f, 20_000_000) ?: Scan.load(f, 4000); if (n > 0 && fmt != "csv") out.append("\n\n")
                    val crops = here?.filter { it.page == i + 1 }?.map { a -> Rect((a.x * full.width).toInt(), (a.y * full.height).toInt(), ceil((a.x + a.w) * full.width).toInt().coerceAtMost(full.width), ceil((a.y + a.h) * full.height).toInt().coerceAtMost(full.height)) } ?: listOf(Rect(0, 0, full.width, full.height))
                    crops.forEachIndexed { m, c -> var b = Bitmap.createBitmap(full, c.left, c.top, c.width().coerceAtLeast(1), c.height().coerceAtLeast(1)).copy(Bitmap.Config.ARGB_8888, true)
                        // A page photographed at an angle: also try it straightened, and keep whichever attempt read more.
                        val c2 = if (args.bool("clean") && !pdf && here == null) Scan.corners(b) else null; var flat = c2?.let { Scan.flatten(b, it, 0, 3300) }
                        // Small print and low-resolution screenshots read much better enlarged.
                        if (max(b.width, b.height) < 1600) { val z = min(3f, 1800f / max(b.width, b.height)); val s = Bitmap.createScaledBitmap(b, (b.width * z).toInt(), (b.height * z).toInt(), true); b.recycle(); b = s }
                        if (args.bool("turn") && here == null) { val t = rd.upright(b); if (t != 0) { val s = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(t.toFloat()) }, true); b.recycle(); b = s } }
                        if (args.bool("clean") && !pdf && Scan.looksLikePaper(b)) { if (!b.isMutable) b = b.copy(Bitmap.Config.ARGB_8888, true); Scan.clean(b, "gray", sharpen = false) }
                        var r = rd.read(b) { p -> tick(at + p / 100f / list.size / inputs.size, "$label: reading") }; b.recycle()
                        if (flat != null) { if (args.bool("turn")) { val t = rd.upright(flat); if (t != 0) { val s = Bitmap.createBitmap(flat, 0, 0, flat.width, flat.height, Matrix().apply { postRotate(t.toFloat()) }, true); flat.recycle(); flat = s.copy(Bitmap.Config.ARGB_8888, true) } }; Scan.clean(flat, "gray", sharpen = false); val o = rd.read(flat); flat.recycle(); if (o.score > r.score) r = o }
                        words += r.words.size; sure += r.sure * r.words.size.toDouble(); if (m > 0 && fmt != "csv") out.append("\n\n")
                        when (fmt) { "plain" -> out.append(r.plain()); "layout" -> out.append(r.layout()); else -> r.words.forEach { w -> val q = { s: String -> "\"${s.replace("\"", "\"\"")}\"" }; out.append("${q(f.name)},${i + 1},${w.line + 1},${w.box.left},${w.box.top},${w.box.width()},${w.box.height()},${w.sure.roundToInt()},${q(w.text)}\n") } } }; full.recycle() }
            } finally { pg?.close() } } }
        if (words == 0) fail("No text was found. Check the language, and that the picture is sharp and close enough."); report(words, sure)
        output(if (inputs.size == 1) "${Names.stem(input.name)} text" else "Text from ${inputs.size} files", if (fmt == "csv") "csv" else "txt").writeText(out.toString().trim() + "\n") }
}
