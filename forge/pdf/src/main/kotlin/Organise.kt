package com.fileforge.pdf

import android.graphics.Bitmap
import android.graphics.Color
import com.fileforge.core.*
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.*
import com.tom_roush.pdfbox.util.Matrix
import java.io.File

internal val PDF = setOf("pdf")
internal val PICS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif", "avif")

private fun add(id: String, name: String, about: String, params: List<Param> = emptyList(), accepts: Set<String> = PDF,
                min: Int = 1, max: Int = 1, batch: Boolean = false, run: suspend ToolContext.() -> Unit) =
    Forge.add(ToolSpec("pdf.$id", name, Category.PDF, about, accepts, "pdfbox", params, min, max, batch = batch, run = run))

/** Rebuilds the page tree in [order]; a page used twice is copied so later edits stay independent. */
internal fun PDDocument.arrange(order: List<Int>) {
    if (order.isEmpty()) fail("That would leave a PDF with no pages.")
    val all = pages.toList()
    val used = HashSet<Int>()
    val next = order.map { i -> if (used.add(i)) all[i] else PDPage(com.tom_roush.pdfbox.cos.COSDictionary(all[i].cosObject)) }
    // Resources, boxes and rotation may be inherited from tree nodes that are about to go away.
    all.forEach { p -> p.resources = p.resources ?: PDResources(); p.mediaBox = p.mediaBox; p.cropBox = p.cropBox; p.rotation = p.rotation }
    while (numberOfPages > 0) removePage(0)
    next.forEach { addPage(it) }
}

private suspend fun ToolContext.keep(order: List<Int>, suffix: String, single: Boolean = true) {
    edit().use { d -> dropDangling(d, order); d.arrange(order); save(d, suffix, single) }
}

/** Removes bookmarks and links that point at pages being dropped; they would keep the removed pages inside the file. */
internal fun ToolContext.dropDangling(d: PDDocument, keep: Collection<Int>) {
    if (keep.toSet().size == d.numberOfPages) return
    val c = d.documentCatalog
    if (c.documentOutline != null || c.structureTreeRoot != null)
        warn("Bookmarks and accessibility tags were removed because they referred to removed pages.")
    c.documentOutline = null; c.structureTreeRoot = null; c.openAction = null
    c.cosObject.removeItem(COSName.DESTS); c.cosObject.removeItem(COSName.getPDFName("Threads"))
    c.names?.cosObject?.removeItem(COSName.DESTS)
    val gone = d.pages.toList().filterIndexed { i, _ -> i !in keep }.map { it.cosObject }.toSet()
    keep.toSet().forEach { i ->
        val p = d.getPage(i)
        p.annotations = p.annotations.filter { a ->
            a.cosObject.removeItem(COSName.P)
            val dest = (a as? com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink)?.let { l ->
                runCatching { l.destination ?: (l.action as? com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo)?.destination }.getOrNull() }
            val target = (dest as? com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination)?.page
            target == null || target.cosObject !in gone
        }
    }
}

internal fun organiseTools() {
    add("merge", "Merge PDFs", "Combine PDFs into one, in the order you picked them.", min = 2, max = 200) {
        val out = output("Merged", "pdf")
        inputs.forEach { f -> open(f).use { if (it.isEncrypted) fail("\"${f.name}\" is encrypted. Use \"Remove password\" on it first.") } }
        progress(.2f, "Merging ${inputs.size} files")
        PDFMergerUtility().apply { inputs.forEach { addSource(it) }; destinationFileName = out.path }.mergeDocuments(memory())
    }
    add("split", "Split PDF", "Break a PDF into several files.", listOf(
        ChoiceP("mode", "Split", listOf("each" to "Into single pages", "every" to "Every N pages", "ranges" to "By page ranges", "oddeven" to "Odd and even pages")),
        NumP("n", "Pages per file", "2", 1.0, 5000.0, "Used by \"Every N pages\""),
        PagesP("ranges", "Ranges", help = "Each comma-separated range becomes one file, e.g. 1-3, 4-10. Used by \"By page ranges\""),
    )) {
        val n = open().use { it.numberOfPages }
        val parts: List<Pair<String, List<Int>>> = when (args.str("mode")) {
            "every" -> (0 until n).chunked(args.int("n"))
            "ranges" -> args.str("ranges").ifBlank { fail("Enter the page ranges to split by.") }.split(',').map { PageSpec.parse(it, n) }
            "oddeven" -> (0 until n).partition { it % 2 == 0 }.toList().filter { it.isNotEmpty() }
            else -> (0 until n).map { listOf(it) }
        }.map { p -> (if (p.size == 1) "p${p[0] + 1}" else "p${p.first() + 1}-${p.last() + 1}") to p }
        parts.forEachIndexed { i, (label, p) -> progress(i / parts.size.toFloat(), "Part ${i + 1} of ${parts.size}"); keep(p, " $label", parts.size == 1) }
    }
    add("organise", "Organise pages", "Reorder, extract or duplicate pages. The result contains exactly the pages listed, in that order.",
        listOf(PagesP("pages", "Pages to keep, in order", required = true, help = "e.g. 3, 1, 2, 5-9. Repeat a page to duplicate it."))) {
        val n = open().use { it.numberOfPages }
        keep(PageSpec.parse(args.str("pages"), n), " organised")
    }
    add("delete", "Delete pages", "Remove the selected pages.", listOf(PagesP("pages", "Pages to delete", required = true, help = "e.g. 2, 5-7"))) {
        val n = open().use { it.numberOfPages }
        keep((0 until n) - PageSpec.parse(args.str("pages"), n).toSet(), " trimmed")
    }
    add("reverse", "Reverse page order", "Last page first.") { keep(open().use { it.numberOfPages }.let { (it - 1 downTo 0).toList() }, " reversed") }
    add("interleave", "Interleave two PDFs", "Alternate pages from two PDFs, e.g. fronts and backs scanned separately.",
        listOf(BoolP("rev", "Second file is in reverse order", help = "Typical when a stack was flipped over to scan the backs")), min = 2, max = 2) {
        val merged = File(work, "m.pdf")
        val (a, b) = inputs.map { f -> edit(f).use { it.numberOfPages } }
        PDFMergerUtility().apply { inputs.forEach { addSource(it) }; destinationFileName = merged.path }.mergeDocuments(memory())
        val second = (a until a + b).toList().let { if (args.bool("rev")) it.reversed() else it }
        val order = (0 until maxOf(a, b)).flatMap { i -> listOfNotNull(if (i < a) i else null, second.getOrNull(i)) }
        if (a != b) warn("The files have $a and $b pages, so the extra pages are at the end.")
        edit(merged).use { it.arrange(order); save(it, " interleaved") }
    }
    add("blank", "Insert blank pages", "Add empty pages matching the neighbouring page size.", listOf(
        NumP("after", "After page (0 = at the start)", "0", 0.0, 99999.0), NumP("n", "How many", "1", 1.0, 500.0))) {
        edit().use { d ->
            val at = args.int("after"); if (at > d.numberOfPages) fail("This document has ${d.numberOfPages} pages.")
            val near = d.getPage((at - 1).coerceAtLeast(0)); val v = View(near)
            repeat(args.int("n")) {
                val p = PDPage(PDRectangle(v.width, v.height))
                if (at == 0) d.pages.insertBefore(p, d.getPage(0)) else d.pages.insertAfter(p, d.getPage(at - 1))
            }
            save(d, " with blanks")
        }
    }
    add("rotate", "Rotate pages", "Turn pages without re-encoding anything.", listOf(
        ChoiceP("deg", "Rotation", listOf("90" to "90° right", "180" to "180°", "270" to "90° left")), PagesP("pages", "Pages")), batch = true) {
        edit().use { d -> pages(d).toSet().forEach { i -> d.getPage(i).let { it.rotation = (it.turned + args.int("deg")) % 360 } }; save(d, " rotated") }
    }
    add("resize", "Resize pages", "Change the paper size. Contents can be scaled to fit or kept at their real size.", listOf(
        ChoiceP("size", "Paper", listOf("a4" to "A4", "a3" to "A3", "a5" to "A5", "letter" to "US Letter", "legal" to "US Legal", "custom" to "Custom")),
        NumP("w", "Custom width (mm)", "210", 10.0, 5000.0), NumP("h", "Custom height (mm)", "297", 10.0, 5000.0),
        ChoiceP("content", "Contents", listOf("fit" to "Scale to fit", "keep" to "Keep size, centre on page")),
        ChoiceP("orient", "Orientation", listOf("auto" to "Match each page", "portrait" to "Portrait", "landscape" to "Landscape")),
        NumP("margin", "Margin (mm)", "0", 0.0, 200.0, advanced = true), PagesP("pages", "Pages", advanced = true)), batch = true) {
        val base = SIZES[args.str("size")] ?: ((args.num("w") * MM).toFloat() to (args.num("h") * MM).toFloat())
        val m = args.num("margin").toFloat() * MM
        edit().use { d ->
            val todo = pages(d).toSet()
            todo.forEachIndexed { k, i ->
                progress(k / todo.size.toFloat(), "Page ${i + 1}")
                val p = d.getPage(i); val v = View(p)
                val short = minOf(base.first, base.second); val long = maxOf(base.first, base.second)
                val wide = when (args.str("orient")) { "portrait" -> false; "landscape" -> true
                    else -> if (args.str("size") == "custom") base.first > base.second else v.width > v.height }
                val tw = if (wide) long else short; val th = if (wide) short else long
                if (tw <= 2 * m || th <= 2 * m) fail("The margin leaves no room for the page.")
                val s = if (args.str("content") == "keep") 1f else minOf((tw - 2 * m) / v.width, (th - 2 * m) / v.height)
                if (s == 1f && (v.width > tw + 1 || v.height > th + 1)) warn("Some content is larger than the new page and is cut off at the edges.")
                // Page space is unrotated, so swap the target for sideways pages.
                val side = p.turned % 180 != 0
                val pw = if (side) th else tw; val ph = if (side) tw else th
                val b = p.box
                val t = Matrix(s, 0f, 0f, s, (pw - b.width * s) / 2 - b.lowerLeftX * s, (ph - b.height * s) / 2 - b.lowerLeftY * s)
                PDPageContentStream(d, p, AppendMode.PREPEND, true, false).use {
                    it.saveGraphicsState(); it.transform(t); it.addRect(b.lowerLeftX, b.lowerLeftY, b.width, b.height); it.clip() }
                PDPageContentStream(d, p, AppendMode.APPEND, true, false).use { it.restoreGraphicsState() }
                p.annotations.forEach { a ->
                    a.rectangle?.let { r -> a.rectangle = PDRectangle(r.lowerLeftX * s + t.translateX, r.lowerLeftY * s + t.translateY, r.width * s, r.height * s) }
                    a.cosObject.getCOSArray(COSName.QUADPOINTS)?.let { q ->
                        val f = q.toFloatArray(); for (j in f.indices) f[j] = f[j] * s + if (j % 2 == 0) t.translateX else t.translateY
                        q.setFloatArray(f) }
                }
                p.mediaBox = PDRectangle(pw, ph); p.cropBox = p.mediaBox
                listOf(COSName.TRIM_BOX, COSName.BLEED_BOX, COSName.ART_BOX).forEach { p.cosObject.removeItem(it) }
            }
            save(d, " resized")
        }
    }
    add("crop", "Crop pages", "Trim the visible area. Cropped content is hidden, not erased; use Redact to remove information.", listOf(
        ChoiceP("mode", "Crop", listOf("auto" to "Remove white margins", "draw" to "Area I draw")),
        RegionP("area", "Area to keep", "Used by \"Area I draw\"", required = false),
        NumP("pad", "Padding (mm)", "3", 0.0, 100.0, advanced = true), PagesP("pages", "Pages")), batch = true) {
        edit().use { d ->
            val todo = pages(d).toSet()
            val area = Region.parse(args.str("area")).firstOrNull()
            if (args.str("mode") == "draw" && area == null) fail("Draw the area to keep first.")
            val boxes = if (area != null && args.str("mode") == "draw") todo.associateWith { area } else Pages(input).use { r ->
                todo.withIndex().associate { (k, i) -> progress(k / todo.size.toFloat(), "Measuring page ${i + 1}"); i to inkBounds(r, i) } }
            val pad = args.num("pad").toFloat() * MM
            boxes.forEach { (i, g) ->
                if (g == null) { warn("Blank pages were left as they are."); return@forEach }
                val p = d.getPage(i); val r = View(p).rect(g); val b = p.box
                val e = if (args.str("mode") == "draw") 0f else pad
                val x = maxOf(b.lowerLeftX, r.lowerLeftX - e); val y = maxOf(b.lowerLeftY, r.lowerLeftY - e)
                p.cropBox = PDRectangle(x, y, minOf(b.upperRightX, r.upperRightX + e) - x, minOf(b.upperRightY, r.upperRightY + e) - y)
            }
            save(d, " cropped")
        }
    }
    add("nup", "Pages per sheet / booklet", "Print several pages on one sheet, or lay out a fold-over booklet.", listOf(
        ChoiceP("mode", "Layout", listOf("2" to "2 per sheet", "4" to "4 per sheet", "6" to "6 per sheet", "9" to "9 per sheet", "booklet" to "Booklet (print double-sided, flip on short edge)")),
        ChoiceP("size", "Paper", listOf("a4" to "A4", "a3" to "A3", "letter" to "US Letter"))), batch = true) {
        open().use { src ->
            PDDocument(memory()).use { d ->
                val n = src.numberOfPages; val booklet = args.str("mode") == "booklet"
                val per = if (booklet) 2 else args.int("mode")
                val (cols, rows) = when (per) { 2 -> 2 to 1; 4 -> 2 to 2; 6 -> 3 to 2; else -> 3 to 3 }
                val order: List<Int?> = if (!booklet) (0 until n).toList() else {
                    val t = (n + 3) / 4 * 4
                    (0 until t / 2).flatMap { s -> if (s % 2 == 0) listOf(t - 1 - s, s) else listOf(s, t - 1 - s) }.map { i -> i.takeIf { it < n } } }
                val (a, b) = SIZES.getValue(args.str("size"))
                val wide = per == 2 || per == 6
                val w = if (wide) b else a; val h = if (wide) a else b
                val lu = LayerUtility(d)
                order.chunked(per).forEachIndexed { s, sheet ->
                    progress(s * per / n.toFloat(), "Sheet ${s + 1}")
                    val p = PDPage(PDRectangle(w, h)); d.addPage(p)
                    PDPageContentStream(d, p).use { c -> sheet.forEachIndexed { k, i -> if (i != null) {
                        val v = View(src.getPage(i)); val cw = w / cols; val ch = h / rows
                        val z = minOf((cw - 12) / v.width, (ch - 12) / v.height)
                        c.saveGraphicsState()
                        c.transform(Matrix(z, 0f, 0f, z, k % cols * cw + (cw - v.width * z) / 2, h - (k / cols + 1) * ch + (ch - v.height * z) / 2))
                        c.drawForm(lu.importPageAsForm(src, i)); c.restoreGraphicsState()
                    } } }
                }
                warn("Links and form fields do not carry over to a print layout.")
                save(d, if (booklet) " booklet" else " $per-up")
            }
        }
    }
    add("compress", "Compress PDF", "Shrinks pictures inside the PDF. Text and vector graphics stay sharp and searchable.", listOf(
        ChoiceP("preset", "Preset", listOf("balanced" to "Balanced (150 dpi)", "print" to "Print quality (250 dpi)", "email" to "Email (110 dpi)", "max" to "Smallest (72 dpi)", "custom" to "Custom")),
        NumP("dpi", "Custom: picture resolution (dpi)", "150", 30.0, 600.0, advanced = true),
        NumP("q", "Custom: JPEG quality", "75", 10.0, 100.0, advanced = true),
        BoolP("gray", "Convert pictures to grayscale"), BoolP("meta", "Remove metadata", advanced = true),
        NumP("target", "Target size in KB (0 = off)", "0", 0.0, 10_000_000.0, "Best effort: lowers quality in steps until it fits", true)), batch = true) {
        val (dpi, q) = when (args.str("preset")) { "print" -> 250 to 85; "email" -> 110 to 65; "max" -> 72 to 45; "custom" -> args.int("dpi") to args.int("q"); else -> 150 to 75 }
        val goal = (args.num("target") * 1024).toLong()
        val steps = if (goal == 0L) listOf(dpi to q) else listOf(dpi to q, 130 to 65, 100 to 55, 80 to 45, 60 to 35, 45 to 25).filter { it.first <= dpi }
        var best: File? = null
        for ((k, st) in steps.withIndex()) {
            val f = File(work, "c$k.pdf")
            edit().use { d -> shrink(d, st.first, st.second / 100f, args.bool("gray"), k, steps.size)
                if (args.bool("meta")) stripMeta(d); d.save(f) }
            if (best == null || f.length() < best.length()) best = f
            if (goal in 1..Long.MAX_VALUE && best.length() <= goal) break
        }
        var r = best!!
        if (r.length() >= input.length()) { r = input; warn("This PDF is already well compressed; no smaller version was possible, so this is an unchanged copy.") }
        if (goal > 0 && r.length() > goal) warn("The target of ${bytes(goal)} could not be reached; ${bytes(r.length())} is the smallest result.")
        r.copyTo(output("${Names.stem(input.name)} compressed", "pdf"))
    }
    add("repair", "Repair PDF", "Rebuilds the file's internal index. Fixes many files other apps refuse to open.") {
        val d = try { com.tom_roush.pdfbox.pdmodel.PDDocument.load(input, memory()) } catch (e: Exception) {
            throw ToolException("This file is too damaged to rebuild.", e) }
        d.use { if (it.numberOfPages == 0) fail("No pages could be recovered from this file."); if (it.isEncrypted) fail("Remove the password first."); save(it, " repaired") }
    }
    add("fromimages", "Images to PDF", "Turn pictures into a PDF, one per page.", listOf(
        ChoiceP("size", "Page size", listOf("a4" to "A4", "letter" to "US Letter", "a3" to "A3", "a5" to "A5", "image" to "Same as picture")),
        NumP("margin", "Margin (mm)", "10", 0.0, 100.0), NumP("q", "Picture quality", "85", 10.0, 100.0, advanced = true),
        NumP("side", "Longest side (pixels)", "3000", 200.0, 8000.0, advanced = true)), accepts = PICS, max = 500) {
        PDDocument(memory()).use { d ->
            inputs.forEachIndexed { i, f ->
                progress(i / inputs.size.toFloat(), "Picture ${i + 1} of ${inputs.size}")
                val bmp = picture(f, args.int("side")).opaque()
                val img = JPEGFactory.createFromImage(d, bmp, args.num("q").toFloat() / 100)
                val m = args.num("margin").toFloat() * MM; val wide = bmp.width > bmp.height
                val (w, h) = SIZES[args.str("size")]?.let { if (wide) it.second to it.first else it } ?: (bmp.width * .48f + 2 * m to bmp.height * .48f + 2 * m)
                val z = minOf((w - 2 * m) / bmp.width, (h - 2 * m) / bmp.height)
                if (z <= 0) fail("The margin leaves no room for the picture.")
                val p = PDPage(PDRectangle(w, h)); d.addPage(p)
                PDPageContentStream(d, p).use { it.drawImage(img, (w - bmp.width * z) / 2, (h - bmp.height * z) / 2, bmp.width * z, bmp.height * z) }
                bmp.recycle()
            }
            output(if (inputs.size == 1) Names.stem(input.name) else "Images", "pdf").also { d.save(it) }
        }
    }
    add("fromtext", "Text to PDF", "Typeset a text file, or text you type here.", listOf(
        TextP("text", "Text", help = "Used when no file is chosen", lines = 6),
        ChoiceP("size", "Page size", listOf("a4" to "A4", "letter" to "US Letter", "a5" to "A5")),
        NumP("font", "Font size", "11", 5.0, 72.0), NumP("margin", "Margin (mm)", "20", 0.0, 60.0)),
        accepts = setOf("txt", "md", "log", "csv", "json", "xml"), min = 0) {
        val text = if (inputs.isEmpty()) args.str("text") else { if (input.length() > 20L shl 20) fail("Text files over 20 MB are not supported."); input.readText() }
        if (text.isBlank()) fail("There is no text to convert.")
        PDDocument(memory()).use { d ->
            val face = Face(this, d); val (w, h) = SIZES.getValue(args.str("size"))
            val z = args.num("font").toFloat(); val m = args.num("margin").toFloat() * MM; val lead = z * 1.4f
            val lines = text.lines().flatMap { wrap(face, face.clean(it), z, w - 2 * m) }
            val per = ((h - 2 * m) / lead).toInt().coerceAtLeast(1)
            lines.chunked(per).forEachIndexed { i, chunk ->
                progress(i * per / lines.size.toFloat(), "Page ${i + 1}")
                val p = PDPage(PDRectangle(w, h)); d.addPage(p)
                PDPageContentStream(d, p).use { c -> c.beginText(); c.setFont(face.font, z); c.setLeading(lead); c.newLineAtOffset(m, h - m - z)
                    chunk.forEach { if (it.isNotEmpty()) c.showText(it); c.newLine() }; c.endText() }
            }
            output(if (inputs.isEmpty()) "Text" else Names.stem(input.name), "pdf").also { d.save(it) }
        }
    }
}

internal fun wrap(face: Face, line: String, size: Float, width: Float): List<String> {
    if (face.width(line, size) <= width) return listOf(line)
    val out = mutableListOf<String>(); var cur = StringBuilder(); var curW = 0f
    for (word in line.split(Regex("(?<= )"))) {
        val ww = face.width(word, size)
        if (curW + ww <= width) { cur.append(word); curW += ww; continue }
        if (cur.isNotEmpty()) { out += cur.toString(); cur = StringBuilder(); curW = 0f }
        if (ww <= width) { cur.append(word); curW = ww } else for (ch in word) {
            val cw = face.width(ch.toString(), size)
            if (curW + cw > width && cur.isNotEmpty()) { out += cur.toString(); cur = StringBuilder(); curW = 0f }
            cur.append(ch); curW += cw
        }
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}

private fun inkBounds(r: Pages, i: Int): Region? {
    val b = r.render(i, 1f, 1_500_000); val px = IntArray(b.width * b.height)
    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    var l = b.width; var t = b.height; var rr = -1; var bb = -1
    for (y in 0 until b.height) for (x in 0 until b.width) { val c = px[y * b.width + x]
        if (Color.red(c) < 245 || Color.green(c) < 245 || Color.blue(c) < 245) { if (x < l) l = x; if (x > rr) rr = x; if (y < t) t = y; if (y > bb) bb = y } }
    val w = b.width.toFloat(); val h = b.height.toFloat(); b.recycle()
    return if (rr < 0) null else Region(i + 1, l / w, t / h, (rr - l + 1) / w, (bb - t + 1) / h)
}

/** Re-encodes embedded pictures. Resolution is judged against the page the picture sits on. */
private suspend fun ToolContext.shrink(d: PDDocument, dpi: Int, q: Float, gray: Boolean, pass: Int, passes: Int) {
    val seen = HashSet<Any>()
    val swapped = HashMap<Any, PDImageXObject>() // the same picture is often shared by many pages
    val n = d.numberOfPages
    suspend fun visit(res: PDResources?, inches: Float, depth: Int) {
        if (res == null || depth > 6) return
        for (name in res.xObjectNames.toList()) {
            progress((pass + 0f) / passes, "Compressing pictures")
            val o = try { res.getXObject(name) } catch (e: Exception) { warn("A damaged picture was left unchanged."); continue }
            if (o is PDFormXObject) { if (seen.add(o.cosObject)) visit(o.resources, inches, depth + 1); continue }
            swapped[o.cosObject]?.let { res.put(name, it); continue }
            if (o !is PDImageXObject || !seen.add(o.cosObject) || o.isStencil || o.width < 64 || o.height < 64) continue
            if (o.width.toLong() * o.height > 60_000_000) { warn("A very large picture was left unchanged."); continue }
            try {
                val had = o.cosObject.length
                val scale = minOf(1f, dpi * inches / maxOf(o.width, o.height))
                val mask = o.softMask != null || o.mask != null
                if (mask) continue // Transparency would be lost in a JPEG.
                var b = o.image ?: continue
                if (scale < .95f) b = Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true)
                if (gray) b = grayscale(b)
                val j = JPEGFactory.createFromImage(d, b.opaque(), q)
                if (j.cosObject.length < had || gray) { res.put(name, j); swapped[o.cosObject] = j }
            } catch (e: java.io.IOException) { warn("A picture in an unsupported format was left unchanged.") }
        }
    }
    d.pages.forEachIndexed { i, p ->
        progress((pass + i / n.toFloat()) / passes, "Page ${i + 1} of $n")
        visit(p.resources, maxOf(p.box.width, p.box.height) / 72f, 0)
    }
}

internal fun grayscale(b: Bitmap): Bitmap = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also {
    android.graphics.Canvas(it).drawBitmap(b, 0f, 0f, android.graphics.Paint().apply {
        colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) }) }) }

internal fun stripMeta(d: PDDocument) {
    d.documentInformation = PDDocumentInformation()
    d.documentCatalog.metadata = null
    d.document.trailer.removeItem(COSName.ID)
    d.pages.forEach { p -> p.cosObject.removeItem(COSName.METADATA); p.cosObject.removeItem(COSName.getPDFName("PieceInfo")) }
}
