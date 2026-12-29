package com.fileforge.pdf

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.fileforge.core.*
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.*
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.Writer

private fun add(id: String, name: String, about: String, params: List<Param>, batch: Boolean = false, run: suspend ToolContext.() -> Unit) =
    Forge.add(ToolSpec("pdf.$id", name, Category.PDF, about, PDF, "pdfbox", params, batch = batch, run = run))

internal fun secureTools() {
    add("protect", "Protect PDF", "Encrypt with AES-256. Restrictions on printing or copying are requests that some apps ignore; the opening password is real encryption.", listOf(
        TextP("open", "Password to open", secret = true, help = "There is no way to recover this if you forget it"),
        TextP("owner", "Password to change restrictions", secret = true, advanced = true, help = "Blank = a random one"),
        BoolP("print", "Allow printing", true), BoolP("copy", "Allow copying text", true), BoolP("edit", "Allow editing", true)), true) {
        val user = args.str("open")
        val all = args.bool("print") && args.bool("copy") && args.bool("edit")
        if (user.isEmpty() && all) fail("Enter a password, or turn off at least one permission.")
        if (user.isNotEmpty() && user == args.str("owner")) fail("Use two different passwords.")
        val owner = args.str("owner").ifEmpty { java.math.BigInteger(160, java.security.SecureRandom()).toString(36) }
        val out = edit().use { d ->
            val ap = AccessPermission().apply { setCanPrint(args.bool("print")); setCanPrintFaithful(args.bool("print")); setCanExtractContent(args.bool("copy"))
                setCanModify(args.bool("edit")); setCanModifyAnnotations(args.bool("edit")); setCanAssembleDocument(args.bool("edit")); setCanFillInForm(args.bool("edit")) }
            d.protect(StandardProtectionPolicy(owner, user, ap).apply { encryptionKeyLength = 256; isPreferAES = true }); save(d, " protected") }
        PDDocument.load(out, user, memory()).use { if (!it.isEncrypted) fail("Encryption could not be confirmed, so nothing was saved.") }
    }
    add("unlock", "Remove password", "Saves an unprotected copy. You need the correct password.", listOf(TextP("password", "Current password", secret = true)), true) {
        open(password = args.str("password")).use { d -> if (!d.isEncrypted) fail("This PDF is not protected.")
            if (!d.currentAccessPermission.isOwnerPermission) fail("This password opens the file, but its owner has restricted changes. Enter the owner password.")
            d.isAllSecurityToBeRemoved = true; save(d, " unlocked") }
    }
    add("sanitise", "Sanitise PDF", "Remove metadata, scripts, attachments and automatic actions before sharing.", listOf(BoolP("comments", "Remove comments too", true), BoolP("links", "Remove links")), true) {
        edit().use { d -> scrub(d)
            d.pages.forEach { p -> p.cosObject.removeItem(COSName.AA)
                p.annotations = p.annotations.filter { a -> a.cosObject.removeItem(COSName.AA)
                    val act = a.cosObject.getCOSDictionary(COSName.A)?.getNameAsString(COSName.S)
                    if (act != null && act !in setOf("URI", "GoTo")) a.cosObject.removeItem(COSName.A)
                    when (a) { is PDAnnotationWidget -> true; is PDAnnotationLink -> !args.bool("links"); is PDAnnotationFileAttachment -> false; else -> !args.bool("comments") } } }
            save(d, " clean") }
    }
    add("redact", "Redact permanently", "Destroys information. Affected pages are rebuilt as pictures with the area blacked out, so nothing remains underneath. Text on those pages can no longer be selected.", listOf(
        RegionP("area", "Areas to black out", multiple = true, required = false),
        TextP("words", "Words to find and black out", lines = 3, help = "One per line; capitals are ignored. Scanned pages cannot be searched."),
        NumP("dpi", "Page picture resolution (dpi)", "200", 100.0, 400.0, advanced = true))) {
        val words = args.str("words").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val boxes = HashMap<Int, MutableList<Region>>()
        Region.parse(args.str("area")).forEach { boxes.getOrPut(it.page - 1) { mutableListOf() } += it }
        if (words.isEmpty() && boxes.isEmpty()) fail("Draw an area or enter words to redact.")
        val flat = File(work, "flat.pdf")
        edit().use { d -> d.documentCatalog.acroForm?.let { it.xfa = null; it.flatten() }; d.save(flat) }
        open(flat).use { src ->
            boxes.keys.forEach { page(src, it) }
            val hits = words.associateWith { 0 }.toMutableMap()
            if (words.isNotEmpty()) for (i in 0 until src.numberOfPages) { progress(i / src.numberOfPages * .3f, "Searching page ${i + 1}")
                val t = PageText(src, i)
                words.forEach { w -> t.find(w).also { hits[w] = hits.getValue(w) + it.size }.forEach { r -> boxes.getOrPut(i) { mutableListOf() } += r } } }
            hits.filterValues { it == 0 }.keys.forEach { warn("\"$it\" was not found. If it appears in a scanned picture, draw over it instead.") }
            if (boxes.isEmpty()) fail("None of those words were found, so nothing was redacted.")
            // A brand-new document: only what is copied below can end up in the result.
            PDDocument(memory()).use { d -> Pages(flat).use { r ->
                for (i in 0 until src.numberOfPages) { progress(.3f + .6f * i / src.numberOfPages, "Page ${i + 1}")
                    val old = src.getPage(i); val area = boxes[i]
                    if (area == null) { val p = d.importPage(old); p.cosObject.removeItem(COSName.METADATA); p.cosObject.removeItem(COSName.getPDFName("PieceInfo")); p.cosObject.removeItem(COSName.AA); p.cosObject.removeItem(COSName.STRUCT_PARENTS); p.cosObject.removeItem(COSName.B)
                        p.resources = old.resources
                        val (links, rest) = old.annotations.partition { ((it as? PDAnnotationLink)?.action as? PDActionURI) != null }
                        if (rest.isNotEmpty()) warn("Comments, form fields and internal links were removed.")
                        p.annotations = links.map { l -> PDAnnotationLink().apply { rectangle = l.rectangle; action = PDActionURI().apply { uri = ((l as PDAnnotationLink).action as PDActionURI).uri }; borderStyle = PDBorderStyleDictionary().apply { width = 0f } } }
                    } else { val b = r.render(i, args.num("dpi").toFloat() / 72); val c = Canvas(b); val ink = Paint().apply { color = Color.BLACK }
                        area.forEach { g -> c.drawRect(g.x * b.width - 1, g.y * b.height - 1, (g.x + g.w) * b.width + 1, (g.y + g.h) * b.height + 1, ink) }
                        val v = View(old); val p = PDPage(PDRectangle(v.width, v.height)); d.addPage(p); b.setHasAlpha(false)
                        val img = JPEGFactory.createFromImage(d, b, .88f); PDPageContentStream(d, p).use { it.drawImage(img, 0f, 0f, v.width, v.height) }; b.recycle() } } }
                if (src.documentCatalog.documentOutline != null) warn("Bookmarks were removed because they can repeat redacted text.")
                val out = save(d, " redacted")
                progress(.95f, "Verifying")
                open(out).use { chk -> boxes.keys.forEach { i -> if (PDFTextStripper().apply { startPage = i + 1; endPage = i + 1 }.getText(chk).isNotBlank()) fail("Verification failed: text was still present on page ${i + 1}. Nothing was saved.") }
                    if (words.isNotEmpty()) for (i in 0 until chk.numberOfPages) { val t = PageText(chk, i); words.forEach { if (t.find(it).isNotEmpty()) fail("Verification failed: \"$it\" was still present. Nothing was saved.") } } }
            } }
    }
}

internal fun scrub(d: PDDocument) {
    stripMeta(d); val c = d.documentCatalog
    c.openAction = null; c.cosObject.removeItem(COSName.AA)
    c.names?.cosObject?.let { it.removeItem(COSName.EMBEDDED_FILES); it.removeItem(COSName.getPDFName("JavaScript")) }
    c.cosObject.removeItem(COSName.getPDFName("AF")); c.acroForm?.xfa = null
    c.acroForm?.fieldTree?.forEach { it.cosObject.removeItem(COSName.AA) }
}

/**
 * One page's text with a position for every character, so phrases can be located. Spacing is ignored on both sides:
 * sideways text is reported one letter per line, and missing a word would be far worse than blacking out too much.
 */
internal class PageText(d: PDDocument, index: Int) : PDFTextStripper() {
    private val chars = StringBuilder(); private val at = ArrayList<TextPosition>()
    private val view = View(d.getPage(index)); private val number = index + 1
    init { startPage = number; endPage = number; writeText(d, object : Writer() { override fun write(b: CharArray, o: Int, l: Int) {} override fun flush() {} override fun close() {} }) }
    override fun writeString(text: String, p: MutableList<TextPosition>) { p.forEach { t -> t.unicode.orEmpty().forEach { if (!it.isWhitespace()) { chars.append(it); at.add(t) } } } }
    fun find(what: String): List<Region> {
        val re = Regex(Regex.escape(what.filterNot { it.isWhitespace() }), RegexOption.IGNORE_CASE)
        return re.findAll(chars).flatMap { m -> m.range.map { at[it] }.distinct().map { t ->
            // Generous padding: glyphs can overhang their reported box.
            val h = maxOf(t.height, t.fontSizeInPt * .8f, 4f)
            // Upright on the displayed page, or not? Turned letters get a square that covers them in any direction.
            val up = ((t.dir - view.turned) % 360 + 360) % 360 == 0f
            val x = if (up) t.x - h * .15f else t.x - h * 1.6f; val y = if (up) t.y - h * 1.15f else t.y - h * 1.6f
            val w = if (up) maxOf(t.width, h * .3f) + h * .3f else h * 3.2f; val z = if (up) h * 1.55f else h * 3.2f
            val l = (x / view.width).coerceIn(0f, .999f); val u = (y / view.height).coerceIn(0f, .999f)
            Region(number, l, u, (w / view.width).coerceIn(.001f, 1 - l), (z / view.height).coerceIn(.001f, 1 - u)) } }.toList()
    }
}
