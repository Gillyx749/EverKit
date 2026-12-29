package com.fileforge.pdf

import android.graphics.Bitmap
import android.os.Build
import com.fileforge.core.*
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.action.*
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.*
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.*
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

private fun add(id: String, name: String, about: String, params: List<Param> = emptyList(), accepts: Set<String> = PDF,
                min: Int = 1, max: Int = 1, batch: Boolean = false, run: suspend ToolContext.() -> Unit) =
    Forge.add(ToolSpec("pdf.$id", name, Category.PDF, about, accepts, "pdfbox", params, min, max, batch = batch, run = run))

internal val COLOUR = { v: String -> if (Regex("#?[0-9a-fA-F]{6}").matches(v)) null else "Use a colour like #CC3300" }
private fun colour(default: String = "#000000", advanced: Boolean = true) = TextP("colour", "Colour", default, "Hex, e.g. #CC3300", advanced, rule = COLOUR)

private fun PDPageContentStream.ink(c: FloatArray, alpha: Float) {
    setNonStrokingColor(c[0], c[1], c[2]); setStrokingColor(c[0], c[1], c[2])
    if (alpha < 1f) setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = alpha; strokingAlphaConstant = alpha })
}

/** The PDF first, then everything else, whatever order they were picked in. */
private fun ToolContext.pdfAndRest(): Pair<File, List<File>> {
    val pdf = inputs.firstOrNull { Names.ext(it.name) == "pdf" } ?: fail("Include a PDF in the selection.")
    return pdf to inputs.filter { it !== pdf }
}

/** All attachments, including nested name-tree nodes. */
internal fun attachments(d: PDDocument): Map<String, PDComplexFileSpecification> {
    val out = linkedMapOf<String, PDComplexFileSpecification>()
    fun walk(n: com.tom_roush.pdfbox.pdmodel.common.PDNameTreeNode<PDComplexFileSpecification>, depth: Int) {
        if (depth > 32) return
        n.names?.let { out.putAll(it) }; n.kids?.forEach { walk(it, depth + 1) }
    }
    d.documentCatalog.names?.embeddedFiles?.let { walk(it, 0) }
    return out
}
private fun setAttachments(d: PDDocument, m: Map<String, PDComplexFileSpecification>) {
    val names = d.documentCatalog.names ?: PDDocumentNameDictionary(d.documentCatalog).also { d.documentCatalog.names = it }
    names.embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { this.names = m.toSortedMap() }
}
private fun PDComplexFileSpecification.data() = embeddedFileUnicode ?: embeddedFile

internal fun contentTools() {
    add("text", "Add text", "Place text anywhere on the pages. This adds a new layer; it does not edit existing words.", listOf(
        TextP("text", "Text", required = true, lines = 3), RegionP("area", "Where to put it", "The text starts at the top-left and wraps to the width"),
        NumP("size", "Font size", "12", 4.0, 300.0), colour(advanced = false), PagesP("pages", "Pages", help = "Blank = only the page you drew on"))) {
        val g = Region.parse(args.str("area")).first(); val z = args.num("size").toFloat()
        edit().use { d -> val face = Face(this, d)
            val todo = if (args.str("pages").isBlank()) listOf(g.page - 1) else pages(d)
            todo.toSet().forEach { i -> d.overlay(page(d, i)) { v ->
                ink(hex(args.str("colour")), 1f); beginText(); setFont(face.font, z); setLeading(z * 1.25f)
                newLineAtOffset(g.x * v.width, (1 - g.y) * v.height - z)
                args.str("text").lines().flatMap { wrap(face, face.clean(it), z, g.w * v.width) }.forEach { if (it.isNotEmpty()) showText(it); newLine() }
                endText() } }
            save(d, " text") }
    }
    add("stamp", "Add image or signature", "Place a picture on a PDF: a logo, stamp or drawn signature. This is a visual signature, not a certificate-based one.", listOf(
        RegionP("area", "Where to put it"), NumP("alpha", "Opacity (%)", "100", 1.0, 100.0),
        BoolP("white", "Make white background transparent", help = "Good for photographed signatures"),
        PagesP("pages", "Pages", help = "Blank = only the page you drew on"), BoolP("under", "Place behind the content", advanced = true)),
        accepts = PDF + PICS, min = 2, max = 2) {
        val (pdf, rest) = pdfAndRest(); val g = Region.parse(args.str("area")).first()
        edit(pdf).use { d ->
            var b = picture(rest.first(), 2000)
            if (args.bool("white")) b = b.copy(Bitmap.Config.ARGB_8888, true).also { m -> m.setHasAlpha(true)
                val px = IntArray(m.width * m.height); m.getPixels(px, 0, m.width, 0, 0, m.width, m.height)
                for (i in px.indices) { val c = px[i]; val lum = minOf(c shr 16 and 255, c shr 8 and 255, c and 255)
                    if (lum > 170) px[i] = (c and 0xFFFFFF) or ((((255 - lum) * 3).coerceAtMost(255) * (c ushr 24) / 255) shl 24) }
                m.setPixels(px, 0, m.width, 0, 0, m.width, m.height) }
            val img = LosslessFactory.createFromImage(d, b)
            (if (args.str("pages").isBlank()) listOf(g.page - 1) else pages(d)).toSet().forEach { i ->
                d.overlay(page(d, i), args.bool("under")) { v ->
                    val a = args.num("alpha").toFloat() / 100
                    if (a < 1) setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = a })
                    val s = minOf(g.w * v.width / b.width, g.h * v.height / b.height); val w = b.width * s; val h = b.height * s
                    drawImage(img, g.x * v.width + (g.w * v.width - w) / 2, (1 - g.y - g.h) * v.height + (g.h * v.height - h) / 2, w, h) } }
            output("${Names.stem(pdf.name)} stamped", "pdf").also { d.save(it) } }
    }
    add("watermark", "Watermark", "Diagonal or horizontal text across every page.", listOf(
        TextP("text", "Text", "CONFIDENTIAL", required = true), NumP("alpha", "Opacity (%)", "18", 1.0, 100.0),
        NumP("angle", "Angle", "45", -180.0, 180.0), colour("#808080"), BoolP("under", "Behind the content", advanced = true), PagesP("pages", "Pages", advanced = true)), batch = true) {
        edit().use { d -> val face = Face(this, d); val t = face.clean(args.str("text").replace("\n", " "))
            pages(d).toSet().forEach { i -> d.overlay(d.getPage(i), args.bool("under")) { v ->
                val a = Math.toRadians(args.num("angle")); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
                val per = face.width(t, 1f); val room = minOf(v.width / maxOf(Math.abs(c), .01f), v.height / maxOf(Math.abs(s), .01f)) * .8f
                val z = minOf(room / per, v.height * .25f)
                ink(hex(args.str("colour")), args.num("alpha").toFloat() / 100); beginText(); setFont(face.font, z)
                setTextMatrix(Matrix(c, s, -s, c, v.width / 2 - c * per * z / 2 + s * z * .35f, v.height / 2 - s * per * z / 2 - c * z * .35f))
                showText(t); endText() } }
            save(d, " watermarked") }
    }
    add("number", "Headers, footers and page numbers", "Page numbers, Bates numbers or any repeating text.", listOf(
        TextP("text", "Text", "{page} / {pages}", "{page} {pages} {date} {name} and {bates} are filled in", required = true),
        ChoiceP("pos", "Position", listOf("bc" to "Bottom centre", "bl" to "Bottom left", "br" to "Bottom right", "tc" to "Top centre", "tl" to "Top left", "tr" to "Top right")),
        NumP("size", "Font size", "10", 4.0, 72.0), NumP("start", "First number", "1", 0.0, 999_999_999.0),
        NumP("digits", "Bates digits", "6", 1.0, 12.0, advanced = true), NumP("margin", "Distance from edge (mm)", "10", 0.0, 100.0, advanced = true),
        colour(), PagesP("pages", "Pages", advanced = true)), batch = true) {
        edit().use { d -> val face = Face(this, d); val z = args.num("size").toFloat(); val m = args.num("margin").toFloat() * MM; val pos = args.str("pos")
            pages(d).distinct().forEachIndexed { k, i -> val n = args.int("start") + k
                val t = face.clean(args.str("text").replace("{pages}", "${d.numberOfPages}").replace("{page}", "$n").replace("{bates}", "$n".padStart(args.int("digits"), '0'))
                    .replace("{date}", java.time.LocalDate.now().toString()).replace("{name}", Names.stem(input.name)).replace("\n", " "))
                d.overlay(d.getPage(i)) { v -> val w = face.width(t, z)
                    ink(hex(args.str("colour")), 1f); beginText(); setFont(face.font, z)
                    newLineAtOffset(when (pos[1]) { 'l' -> m; 'r' -> v.width - m - w; else -> (v.width - w) / 2 }, if (pos[0] == 'b') m else v.height - m - z); showText(t); endText() } }
            save(d, " numbered") }
    }
    add("mark", "Highlight, box or underline an area", "Adds a standard annotation that other PDF apps can edit or remove.", listOf(
        ChoiceP("kind", "Kind", listOf("highlight" to "Highlight", "underline" to "Underline", "strike" to "Strikethrough", "box" to "Rectangle", "oval" to "Oval", "note" to "Sticky note")),
        RegionP("area", "Area", multiple = true), TextP("note", "Comment", lines = 2), colour("#FFD400", false))) {
        edit().use { d -> val c = PDColor(hex(args.str("colour")), PDDeviceRGB.INSTANCE)
            Region.parse(args.str("area")).forEach { g -> val p = page(d, g.page - 1); val r = View(p).rect(g)
                val a: PDAnnotationMarkup = when (args.str("kind")) {
                    "box" -> PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_SQUARE)
                    "oval" -> PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_CIRCLE)
                    "note" -> PDAnnotationText()
                    else -> PDAnnotationTextMarkup(when (args.str("kind")) { "underline" -> PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE; "strike" -> PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT; else -> PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT }).apply {
                        quadPoints = floatArrayOf(r.lowerLeftX, r.upperRightY, r.upperRightX, r.upperRightY, r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.lowerLeftY) }
                }
                a.rectangle = r; a.color = c; a.contents = args.str("note"); a.page = p; a.isPrinted = true
                a.creationDate = Calendar.getInstance()
                appearance(d, a, args.str("kind"), r, hex(args.str("colour")))
                p.annotations = p.annotations + a }
            save(d, " marked") }
    }
    add("clearmarks", "Remove or flatten annotations", "Delete comments and highlights, or make them a permanent part of the page.", listOf(
        ChoiceP("mode", "Do this", listOf("flatten" to "Flatten into the page", "remove" to "Delete")), BoolP("links", "Include links (delete only)")), batch = true) {
        edit().use { d -> var n = 0
            d.pages.forEach { p -> val (hit, stay) = p.annotations.partition { it !is PDAnnotationWidget && (it !is PDAnnotationLink || (args.bool("links") && args.str("mode") == "remove")) }
                if (args.str("mode") == "flatten") { val (can, cannot) = hit.partition { it.normalAppearanceStream != null && it.rectangle != null }
                    if (cannot.any { it !is PDAnnotationPopup }) warn("Some annotations have no printable appearance and were left as they are.")
                    can.filter { !it.isHidden }.forEach { a -> paste(d, p, a) }; n += can.size; p.annotations = stay + cannot }
                else { n += hit.size; p.annotations = stay } }
            if (n == 0) fail("There are no annotations to change in this PDF.")
            save(d, " annotations ${if (args.str("mode") == "flatten") "flattened" else "removed"}") }
    }
    add("link", "Add link", "Make an area of a page clickable: a website, an email address or another page.", listOf(
        RegionP("area", "Clickable area", multiple = true),
        ChoiceP("kind", "Goes to", listOf("web" to "Website", "mail" to "Email address", "page" to "Page in this PDF")),
        TextP("to", "Address or page number", required = true), BoolP("border", "Show a border"))) {
        edit().use { d -> val to = args.str("to").trim()
            val target: PDAction = when (args.str("kind")) {
                "page" -> { val n = to.toIntOrNull() ?: fail("Enter a page number."); PDActionGoTo().apply { destination = PDPageFitWidthDestination().apply { page = page(d, n - 1); top = page(d, n - 1).box.upperRightY.toInt() } } }
                "mail" -> { if (!Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(to)) fail("That is not a valid email address."); PDActionURI().apply { uri = "mailto:$to" } }
                else -> PDActionURI().apply { uri = webUrl(to) } }
            Region.parse(args.str("area")).forEach { g -> val p = page(d, g.page - 1)
                p.annotations = p.annotations + PDAnnotationLink().apply { rectangle = View(p).rect(g); action = target; this.page = p
                    borderStyle = PDBorderStyleDictionary().apply { width = if (args.bool("border")) 1f else 0f }; color = PDColor(floatArrayOf(0f, .3f, .8f), PDDeviceRGB.INSTANCE) } }
            save(d, " linked") }
    }
    add("links", "Remove or list links", "See every link in a PDF, or strip them out.", listOf(
        ChoiceP("mode", "Do this", listOf("list" to "Export a list (CSV)", "remove" to "Remove all links", "web" to "Remove only web and email links"))), batch = true) {
        edit().use { d -> val rows = mutableListOf("page,type,target"); var n = 0
            d.pages.forEachIndexed { i, p -> val (l, o) = p.annotations.partition { it is PDAnnotationLink }
                val stay = l.filter { a -> val u = (a as PDAnnotationLink).action as? PDActionURI
                    val dest = runCatching { (a.destination ?: (a.action as? PDActionGoTo)?.destination) as? PDPageDestination }.getOrNull()
                    rows += "${i + 1}," + if (u != null) "web,${csv(u.uri.orEmpty())}" else "page,${dest?.retrievePageNumber()?.plus(1) ?: "unknown"}"
                    args.str("mode") == "web" && u == null }
                n += l.size; if (args.str("mode") != "list") p.annotations = o + stay }
            if (n == 0) fail("This PDF has no links.")
            if (args.str("mode") == "list") output("${Names.stem(input.name)} links", "csv").writeText(rows.joinToString("\n")) else save(d, " links removed") }
    }
    add("bookmarks", "Bookmarks", "Add a navigation outline. Indent with spaces to nest.", listOf(
        TextP("list", "Bookmarks", required = true, lines = 6, help = "One per line: page, then title. Example:\n1 Introduction\n  3 Background\n7 Results"),
        BoolP("replace", "Replace existing bookmarks", true))) {
        edit().use { d -> val root = d.documentCatalog.documentOutline?.takeIf { !args.bool("replace") } ?: PDDocumentOutline().also { d.documentCatalog.documentOutline = it }
            val stack = ArrayDeque<Pair<Int, PDOutlineNode>>().apply { add(-1 to root) }
            args.str("list").lines().filter { it.isNotBlank() }.forEach { line ->
                val m = Regex("""^(\s*)(\d+)\s+(.+)$""").find(line) ?: fail("Cannot read \"$line\". Start each line with a page number.")
                val depth = m.groupValues[1].length; val n = m.groupValues[2].toInt()
                while (stack.last().first >= depth) stack.removeLast()
                val item = PDOutlineItem().apply { title = m.groupValues[3].trim(); destination = PDPageFitWidthDestination().apply { page = page(d, n - 1); top = page(d, n - 1).box.upperRightY.toInt() } }
                stack.last().second.addLast(item); stack.addLast(depth to item) }
            d.documentCatalog.pageMode = PageMode.USE_OUTLINES; save(d, " bookmarked") }
    }
    add("attach", "Embed files in a PDF", "Attach any files inside a PDF. Pick the PDF and the files together.", listOf(TextP("about", "Description", advanced = true)), accepts = setOf("*"), min = 2, max = 100) {
        val pdf = inputs.first().takeIf { Names.ext(it.name) == "pdf" } ?: pdfAndRest().first
        edit(pdf).use { d -> val all = attachments(d).toMutableMap()
            inputs.filter { it !== pdf }.forEach { f ->
                val name = generateSequence(0) { it + 1 }.map { if (it == 0) f.name else "${Names.stem(f.name)} ($it).${Names.ext(f.name)}" }.first { it !in all }
                f.inputStream().use { s -> val e = PDEmbeddedFile(d, s, COSName.FLATE_DECODE).apply { subtype = Storage.mime(f.name); size = f.length().toInt(); creationDate = Calendar.getInstance() }
                    all[name] = PDComplexFileSpecification().apply { file = name; fileUnicode = name; embeddedFile = e; embeddedFileUnicode = e; fileDescription = args.str("about").ifBlank { null } } } }
            setAttachments(d, all); d.documentCatalog.pageMode = PageMode.USE_ATTACHMENTS
            if (d.version < 1.7f) d.version = 1.7f
            output("${Names.stem(pdf.name)} with attachments", "pdf").also { d.save(it) } }
    }
    add("detach", "Extract or remove attachments", "Get embedded files out of a PDF, or delete them from it.", listOf(
        ChoiceP("mode", "Do this", listOf("extract" to "Extract all", "remove" to "Remove all")))) {
        if (args.str("mode") == "extract") open().use { d -> val all = attachments(d); if (all.isEmpty()) fail("This PDF has no attachments.")
            all.forEach { (k, s) -> val n = Names.safe((s.fileUnicode ?: s.file ?: k).substringAfterLast('/').substringAfterLast('\\'))
                val e = s.data() ?: return@forEach warn("\"$n\" is only a reference, not an embedded file.")
                output(Names.stem(n), Names.ext(n), false).outputStream().use { o -> e.createInputStream().use { it.copyTo(o) } } } }
        else edit().use { d -> if (attachments(d).isEmpty()) fail("This PDF has no attachments."); d.documentCatalog.names?.cosObject?.removeItem(COSName.EMBEDDED_FILES); save(d, " without attachments") }
    }
    add("toimages", "PDF to images", "Save pages as JPG, PNG or WebP.", listOf(
        ChoiceP("fmt", "Format", listOf("jpg" to "JPG", "png" to "PNG", "webp" to "WebP")), NumP("dpi", "Resolution (dpi)", "150", 36.0, 600.0),
        NumP("q", "Quality", "90", 10.0, 100.0, "JPG and WebP"), PagesP("pages", "Pages"))) {
        Pages(input).use { r -> val todo = PageSpec.parse(args.str("pages"), r.count).distinct()
            todo.forEachIndexed { k, i -> progress(k / todo.size.toFloat(), "Page ${i + 1}")
                val (w, h) = r.size(i); val z = args.num("dpi").toFloat() / 72; if (w * h * z * z > 24_000_000f) warn("Very large pages were limited to 24 megapixels.")
                val b = r.render(i, z); output("${Names.stem(input.name)} p${i + 1}", args.str("fmt"), todo.size == 1).outputStream().use { b.compress(format(args.str("fmt")), args.int("q"), it) }; b.recycle() } }
    }
    add("totext", "PDF to text", "Extract the text layer. For scanned pages, use the tool that reads text from pictures.", listOf(BoolP("sort", "Sort by position", help = "Helps with columns that come out jumbled"), PagesP("pages", "Pages")), batch = true) {
        open().use { d -> if (!d.currentAccessPermission.canExtractContent()) fail("The author of this PDF has not allowed copying text.")
            val out = output(Names.stem(input.name), "txt"); var any = false
            out.bufferedWriter().use { w -> val todo = pages(d); todo.forEachIndexed { k, i -> progress(k / todo.size.toFloat(), "Page ${i + 1}")
                val t = PDFTextStripper().apply { sortByPosition = args.bool("sort"); startPage = i + 1; endPage = i + 1 }.getText(d); if (t.isNotBlank()) any = true; w.write(t); w.write("\n") } }
            if (!any) fail("There is no text in this PDF; its pages are probably scans.") }
    }
    add("images", "Extract pictures", "Save the original pictures embedded in a PDF.", listOf(NumP("min", "Skip pictures smaller than (pixels)", "32", 1.0, 5000.0))) {
        open().use { d -> val seen = HashSet<Any>(); var k = 0; val min = args.int("min")
            suspend fun visit(res: PDResources?, depth: Int) { if (res == null || depth > 6) return
                for (n in res.xObjectNames) { val o = runCatching { res.getXObject(n) }.getOrNull() ?: continue; if (!seen.add(o.cosObject)) continue
                    if (o is PDFormXObject) visit(o.resources, depth + 1) else if (o is PDImageXObject && o.width >= min && o.height >= min) {
                        progress(0f, "Picture ${++k}")
                        val jpeg = o.cosObject.filters.let { it == COSName.DCT_DECODE } && o.softMask == null
                        val f = output("${Names.stem(input.name)} image $k", if (jpeg) "jpg" else "png", false)
                        try { if (jpeg) f.outputStream().use { s -> o.stream.cosObject.createRawInputStream().use { it.copyTo(s) } } else f.outputStream().use { o.image.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                        catch (e: Exception) { f.delete(); outputs -= f; warn("A picture in an unsupported format was skipped.") } } } }
            d.pages.forEach { visit(it.resources, 0) }
            if (outputs.isEmpty()) fail("No pictures were found in this PDF.") }
    }
    add("fill", "Fill in form", "Fill a PDF form. Run \"Export form data\" first to see the field names.", listOf(
        TextP("data", "Values", required = true, lines = 6, help = "One per line: field name = value. Tick boxes take yes or no."), BoolP("flat", "Lock the answers (flatten)"))) {
        edit().use { d -> val form = d.documentCatalog.acroForm ?: fail("This PDF has no fillable form.")
            if (form.hasXFA()) warn("This form also has an XFA layer, which only Adobe apps use. It was removed so the answers show correctly everywhere.").also { form.xfa = null }
            args.str("data").lines().filter { it.isNotBlank() }.forEach { l -> val k = l.substringBefore('=').trim(); val v = l.substringAfter('=', "").trim()
                val f = form.getField(k) ?: fail("There is no field called \"$k\".")
                try { if (f is com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox) { if (v.lowercase() in setOf("yes", "true", "on", "1", "x")) f.check() else f.unCheck() } else f.setValue(v) }
                catch (e: IllegalArgumentException) { throw ToolException("\"$v\" cannot be used in the field \"$k\".", e) } }
            if (args.bool("flat")) form.flatten(); save(d, " filled") }
    }
    add("formdata", "Export or flatten form", "Save form answers as JSON, or make them permanent.", listOf(ChoiceP("mode", "Do this", listOf("json" to "Export form data (JSON)", "flatten" to "Flatten form")))) {
        edit().use { d -> val form = d.documentCatalog.acroForm ?: fail("This PDF has no fillable form.")
            if (args.str("mode") == "flatten") { form.flatten(); save(d, " flattened") } else {
                val o = JSONObject(); form.fieldTree.filter { it is com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField }.forEach { o.put(it.fullyQualifiedName, it.valueAsString) }
                output("${Names.stem(input.name)} form", "json").writeText(o.toString(2)) } }
    }
    add("meta", "Edit document details", "Title, author, subject and keywords. Blank fields are cleared.", listOf(TextP("title", "Title"), TextP("author", "Author"), TextP("subject", "Subject"), TextP("keywords", "Keywords"))) {
        edit().use { d -> d.documentInformation.apply { title = args.str("title").ifBlank { null }; author = args.str("author").ifBlank { null }; subject = args.str("subject").ifBlank { null }; keywords = args.str("keywords").ifBlank { null }; modificationDate = Calendar.getInstance() }
            if (d.documentCatalog.metadata != null) { d.documentCatalog.metadata = null; warn("The old XMP metadata was removed because it would have contradicted the new details.") }
            save(d, " details") }
    }
    add("inspect", "Inspect PDF", "A report on pages, fonts, security, links, attachments and metadata.") {
        open().use { d -> val i = d.documentInformation
            val fonts = sortedSetOf<String>(); d.pages.forEach { p -> p.resources?.let { r -> r.fontNames.forEach { n -> runCatching { r.getFont(n) }.getOrNull()?.let { fonts += "${it.name} (${if (it.isEmbedded) "embedded" else "not embedded"})" } } } }
            val j = JSONObject().put("file", input.name).put("bytes", input.length()).put("pdfVersion", d.version.toDouble()).put("pages", d.numberOfPages)
                .put("pageSizesMm", JSONArray(d.pages.map { View(it).let { v -> "%.0f x %.0f".format(v.width / MM, v.height / MM) } }.distinct()))
                .put("encrypted", d.isEncrypted).put("signatures", JSONArray(d.signatureDictionaries.map { it.name ?: "unnamed" }))
                .put("form", d.documentCatalog.acroForm != null).put("attachments", JSONArray(attachments(d).keys)).put("fonts", JSONArray(fonts))
                .put("links", d.pages.sumOf { p -> p.annotations.count { it is PDAnnotationLink } }).put("annotations", d.pages.sumOf { p -> p.annotations.count { it !is PDAnnotationLink && it !is PDAnnotationWidget } })
                .put("bookmarks", d.documentCatalog.documentOutline?.children()?.count() ?: 0)
                .put("activeContent", d.documentCatalog.names?.javaScript != null || d.documentCatalog.openAction is PDActionJavaScript)
                .put("info", JSONObject().apply { i.metadataKeys.forEach { k -> put(k, i.getPropertyStringValue(k)?.toString()) } })
            output("${Names.stem(input.name)} report", "json").writeText(j.toString(2)) }
    }
}

internal fun page(d: PDDocument, i: Int): PDPage { if (i !in 0 until d.numberOfPages) fail("Page ${i + 1} does not exist; this document has ${d.numberOfPages} pages."); return d.getPage(i) }
internal fun csv(s: String) = (if (s.firstOrNull() in setOf('=', '+', '-', '@')) "'$s" else s).let { if (it.any { c -> c in ",\"\n\r" }) "\"${it.replace("\"", "\"\"")}\"" else it }
internal fun webUrl(s: String): String { val u = if ("://" in s) s else "https://$s"
    val p = runCatching { java.net.URI(u) }.getOrNull(); if (p == null || p.scheme?.lowercase() !in setOf("http", "https") || p.host.isNullOrBlank()) fail("\"$s\" is not a valid web address."); return u }
@Suppress("DEPRECATION")
internal fun format(ext: String) = when (ext) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }

private fun appearance(d: PDDocument, a: PDAnnotation, kind: String, r: PDRectangle, c: FloatArray) {
    if (kind == "note") return // viewers draw their own icon
    val s = PDAppearanceStream(d).apply { bBox = r; resources = PDResources() }
    PDPageContentStream(d, s).use { p ->
        p.setStrokingColor(c[0], c[1], c[2]); p.setNonStrokingColor(c[0], c[1], c[2]); p.setLineWidth(1.5f)
        when (kind) {
            "highlight" -> { p.setGraphicsStateParameters(PDExtendedGraphicsState().apply { setBlendMode(BlendMode.MULTIPLY) }); p.addRect(r.lowerLeftX, r.lowerLeftY, r.width, r.height); p.fill() }
            "underline", "strike" -> { val y = r.lowerLeftY + if (kind == "strike") r.height / 2 else 1f; p.moveTo(r.lowerLeftX, y); p.lineTo(r.upperRightX, y); p.stroke() }
            "box" -> { p.addRect(r.lowerLeftX + 1, r.lowerLeftY + 1, r.width - 2, r.height - 2); p.stroke() }
            "oval" -> { val k = .5523f; val rx = r.width / 2 - 1; val ry = r.height / 2 - 1; val x = r.lowerLeftX + r.width / 2; val y = r.lowerLeftY + r.height / 2
                p.moveTo(x + rx, y); p.curveTo(x + rx, y + k * ry, x + k * rx, y + ry, x, y + ry); p.curveTo(x - k * rx, y + ry, x - rx, y + k * ry, x - rx, y)
                p.curveTo(x - rx, y - k * ry, x - k * rx, y - ry, x, y - ry); p.curveTo(x + k * rx, y - ry, x + rx, y - k * ry, x + rx, y); p.stroke() }
        }
    }
    a.appearance = PDAppearanceDictionary().apply { setNormalAppearance(s) }
}

/** Draws an annotation's appearance into the page, following the matrix rules in ISO 32000 section 12.5.5. */
private fun paste(d: PDDocument, p: PDPage, a: PDAnnotation) {
    val s = a.normalAppearanceStream; val b = s.bBox ?: return; val r = a.rectangle; val m = s.matrix
    val q = listOf(b.lowerLeftX to b.lowerLeftY, b.upperRightX to b.lowerLeftY, b.lowerLeftX to b.upperRightY, b.upperRightX to b.upperRightY).map { m.transformPoint(it.first, it.second) }
    val x = q.minOf { it.x }; val y = q.minOf { it.y }; val w = q.maxOf { it.x } - x; val h = q.maxOf { it.y } - y
    if (w <= 0 || h <= 0) return
    val sx = r.width / w; val sy = r.height / h
    PDPageContentStream(d, p, PDPageContentStream.AppendMode.APPEND, true, true).use { it.saveGraphicsState(); it.transform(Matrix(sx, 0f, 0f, sy, r.lowerLeftX - x * sx, r.lowerLeftY - y * sy)); it.drawForm(PDFormXObject(s.cosObject)); it.restoreGraphicsState() }
}
