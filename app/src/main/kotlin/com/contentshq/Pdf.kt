package com.contentshq

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/** Lays out a [Report] on A4. Text is measured and wrapped, so nothing is clipped. */
class ReportPdf(private val r: Report, private val photo: (String, Int) -> Bitmap?) {
    private val w = 595; private val h = 842; private val mx = 36f; private val top = 40f; private val bottom = h - 46f; private val cw = w - 2 * mx
    private val navy = Color.rgb(15, 27, 45); private val teal = Color.rgb(11, 122, 109); private val grey = Color.rgb(85, 95, 110); private val rule = Color.rgb(200, 206, 214); private val shade = Color.rgb(243, 245, 248); private val amber = Color.rgb(150, 80, 0)
    private val sans = Typeface.create("sans-serif", Typeface.NORMAL); private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val doc = PdfDocument(); private var page: PdfDocument.Page? = null; private lateinit var c: Canvas; private var y = 0f; private var n = 0; private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val pic = Paint(Paint.FILTER_BITMAP_FLAG)
    private val edge = Paint().apply { style = Paint.Style.STROKE; strokeWidth = .5f; color = 0xFFC5CBD5.toInt() }
    private val claim = r.event.kind == EventKind.CLAIM; private val move = r.event.kind == EventKind.MOVE

    private fun paint(s: Float, col: Int = navy, b: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = s; color = col; typeface = if (b) bold else sans }
    private fun lay(s: String, p: TextPaint, width: Float, right: Boolean = false) = StaticLayout.Builder.obtain(s, 0, s.length, p, maxOf(1, width.toInt())).setAlignment(if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.08f).setIncludePad(false).setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
    private fun put(l: StaticLayout, x: Float, yy: Float) { c.save(); c.translate(x, yy); l.draw(c); c.restore() }
    private fun box(col: Int, x: Float, a: Float, xx: Float, b: Float) { fill.color = col; c.drawRect(x, a, xx, b, fill) }
    private fun open() { close(); n++; page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create()); c = page!!.canvas; y = top }
    private fun close() { val p = page ?: return; box(rule, mx, h - 36f, w - mx, h - 35.4f); val foot = r.event.name + (if (r.event.reference.isNotBlank()) "  ·  ${r.event.reference}" else "") + "  ·  Prepared ${r.on.nice}"
        put(lay(if (foot.length > 110) foot.take(109) + "…" else foot, paint(7.5f, grey), cw - 60), mx, h - 30f); put(lay("Page $n", paint(7.5f, grey), 60f, true), w - mx - 60, h - 30f); doc.finishPage(p); page = null }
    private fun need(v: Float) { if (y + v > bottom) open() }
    private fun text(s: String, p: TextPaint, gap: Float) { for (para in s.split("\n")) { val l = lay(para, p, cw); if (l.height <= bottom - top) { need(l.height.toFloat()); put(l, mx, y); y += l.height } else for (i in 0 until l.lineCount) text(para.substring(l.getLineStart(i), l.getLineEnd(i)).trimEnd(), p, 0f) }; y += gap }
    private fun head(s: String, room: Float = 80f) { y += 10f; need(room); text(s, paint(13.5f, teal, true), 5f) }
    private fun facts(l: List<Pair<String, String>>) { l.forEachIndexed { i, (k, v) -> val a = lay(k, paint(9.5f, grey), cw * .4f); val z = lay(v, paint(9.5f, navy, true), cw * .56f, true); val rh = maxOf(a.height, z.height) + 7f; need(rh); if (i % 2 == 0) box(shade, mx, y, w - mx, y + rh); put(a, mx + 5, y + 3.5f); put(z, w - mx - cw * .56f - 5, y + 3.5f); y += rh }; y += 7f }

    private class Col(val title: String, val weight: Float, val right: Boolean = false)
    private fun table(cols: List<Col>, rows: List<List<String>>, total: List<String>?) {
        val tw = cols.sumOf { it.weight.toDouble() }.toFloat(); val ws = cols.map { it.weight / tw * cw }
        fun row(cells: List<String>, p: TextPaint, bg: Int?, draw: Boolean, line: Boolean = false): Float { val ls = cells.mapIndexed { i, s -> lay(s, p, ws[i] - 7, cols[i].right) }; val rh = ls.maxOf { it.height } + 7f
            if (draw) { bg?.let { box(it, mx, y, w - mx, y + rh) }; if (line) box(navy, mx, y, w - mx, y + .9f); var x = mx; ls.forEachIndexed { i, l -> put(l, x + 3.5f, y + 3.5f); x += ws[i] }; y += rh }; return rh }
        val hp = paint(8.2f, Color.WHITE, true); val bp = paint(8.2f); val tp = paint(8.6f, navy, true); fun top() { row(cols.map { it.title }, hp, navy, true) }
        need(row(cols.map { it.title }, hp, null, false) + 34); top()
        rows.forEachIndexed { i, s -> val keep = if (i == rows.lastIndex && total != null) row(total, tp, null, false) else 0f; if (y + row(s, bp, null, false) + keep > bottom) { open(); top() }; row(s, bp, if (i % 2 == 1) shade else null, true) }
        if (total != null) row(total, tp, null, true, true); y += 8f
    }

    private fun source(i: Item) = when { i.unit == null -> "Not priced"; else -> listOfNotNull((i.source ?: Source.ESTIMATE).label, i.shop.ifBlank { null }, i.pricedOn?.nice).joinToString("\n") }
    private fun describe(x: Row) = buildList { val i = x.item; add(i.name.ifBlank { "Unnamed item" }); listOf(i.brand, i.model).filter { it.isNotBlank() }.joinToString(" ").let { if (it.isNotBlank()) add(it) }; if (r.options.serials && i.serial.isNotBlank()) add("Serial ${i.serial}"); if (i.condition.isNotBlank()) add("Condition: ${i.condition}"); if (r.options.paid) listOfNotNull(i.paid?.let { "Paid ${it.money} each" }, i.bought.ifBlank { null }?.let { "bought $it" }).joinToString(", ").let { if (it.isNotEmpty()) add(it) }
        x.extra?.let { e -> if (claim && e.damage.isNotBlank()) add("Damage: ${e.damage}"); if (claim && e.outcome != Outcome.UNDECIDED) add("Requested: ${e.outcome.label.lowercase()}"); if (move && e.box.isNotBlank()) add("Box ${e.box}") } }.joinToString("\n")

    /** Writes to a file, because a whole house of photos is too much to hold in memory. */
    fun render(to: java.io.File) {
        open(); box(navy, 0f, 0f, w.toFloat(), 78f); box(teal, 0f, 78f, w.toFloat(), 81f)
        put(lay(r.event.kind.label, paint(10f, Color.rgb(160, 225, 215), true), 260f), mx, 18f); val t = lay(r.event.name, paint(19f, Color.WHITE, true), cw); put(if (t.lineCount == 1) t else lay(r.event.name.take(110), paint(12f, Color.WHITE, true), cw), mx, 36f); y = 94f
        facts(listOfNotNull(r.owner.name.ifBlank { null }?.let { "Name" to it }, r.owner.address.ifBlank { null }?.takeIf { r.options.address }?.let { "Address" to it }, r.owner.contact.ifBlank { null }?.let { "Contact" to it }, r.event.reference.ifBlank { null }?.let { (if (claim) "Claim or policy number" else "Reference") to it }, (when (r.event.kind) { EventKind.CLAIM -> "Date of event"; EventKind.MOVE -> "Move date"; else -> "Inventory date" }) to r.event.date.nice))
        if (r.event.details.isNotBlank()) text(r.event.details, paint(9.5f), 6f)
        head("Summary"); val part = if (r.total > 0) (r.backed * 100 / r.total).toInt() else 0
        facts(listOfNotNull("Total cost to replace as new" to r.total.money, "Schedule lines" to "${r.rows.size}, covering ${r.count} items", "Backed by a quote, shop price or valuer, with proof attached or linked" to "${r.backed.money} ($part%)", "Estimated or without proof" to (r.total - r.backed).money, if (r.unpriced > 0) "Not priced yet, so not in the total" to "${r.unpriced} ${if (r.unpriced == 1) "line" else "lines"}" else null))
        if (r.rooms.size > 1) table(listOf(Col("Room", 3f), Col("Items", 1f, true), Col("Replacement cost", 1.6f, true)), r.rooms.map { x -> listOf(x.place, x.rows.sumOf { it.item.qty }.toString(), x.total.money) }, listOf("Total", r.count.toString(), r.total.money))
        text("Values are today's cost to buy the same or an equivalent item new, not the price originally paid.", paint(8f, grey), 4f)
        head("Item schedule", 110f)
        for (x in r.rooms) { need(70f); text(x.place, paint(10.5f, navy, true), 3f)
            table(listOf(Col("No.", .5f), Col("Item", 3.3f), Col("Qty", .55f, true), Col("Each", 1.05f, true), Col("Total", 1.15f, true), Col("Value from", 1.7f), Col("Evidence", 1f)), x.rows.map { a -> listOf("${a.no}", describe(a), "${a.item.qty}", a.item.unit?.money ?: "–", a.item.total?.money ?: "–", source(a.item), a.evidence.joinToString(", ").ifEmpty { "–" }) }, listOf("", "Total for ${x.place}", "${x.rows.sumOf { it.item.qty }}", "", x.total.money, "", "")) }
        val links = r.rows.filter { it.item.link.isNotBlank() }
        if (links.isNotEmpty()) { head("Price links"); table(listOf(Col("No.", .5f), Col("Item", 2.2f), Col("Link", 5f), Col("Checked", 1.1f)), links.map { listOf("${it.no}", it.item.name, it.item.link, it.item.pricedOn?.nice ?: "–") }, null) }
        val tech = r.rows.filter { claim && it.extra != null && (it.extra!!.techNeeded || it.extra!!.finding.isNotBlank()) }
        if (tech.isNotEmpty()) { head("Technician assessments"); table(listOf(Col("No.", .5f), Col("Item", 2f), Col("Assessed by", 1.8f), Col("Date", 1.1f), Col("Finding", 4f)), tech.map { val e = it.extra!!; listOf("${it.no}", it.item.name, e.tech.ifBlank { "–" }, e.techOn?.nice ?: "–", e.finding.ifBlank { "Still needed" }) }, null) }
        val missing = r.rows.filter { it.gaps.isNotEmpty() }
        if (r.options.gaps && missing.isNotEmpty()) { head("Still to confirm"); table(listOf(Col("No.", .5f), Col("Item", 2.5f), Col("What's missing", 5f)), missing.map { a -> listOf("${a.no}", a.item.name.ifBlank { "Unnamed item" }, a.gaps.joinToString(", ") { it.label }) }, null) }
        if (r.options.photos && r.evidence.isNotEmpty()) photos()
        close(); to.outputStream().buffered().use { doc.writeTo(it) }; doc.close(); Shrink.run(to)
    }

    /** Quotes and reports print large enough to read. Everything else goes six to a page. */
    private fun photos() {
        open(); text("Photos and evidence", paint(13.5f, teal, true), 6f); val names = r.rows.associate { it.no to it.item.name.ifBlank { "Unnamed item" } }
        fun caption(e: Evidence): String { val s = e.items.map { "${it}. ${names[it]}" }; return "${e.tag}  ${e.kind.label}\n" + if (s.size <= 4) s.joinToString(", ") else s.take(3).joinToString(", ") + " and ${s.size - 3} more (lines ${e.items.joinToString(", ")})" }
        val (docs, pics) = r.evidence.partition { it.kind == PhotoKind.PRICE || it.kind == PhotoKind.RECEIPT || it.kind == PhotoKind.TECH }
        fun draw(e: Evidence, x: Float, cellW: Float, cellH: Float, px: Int) { val cap = lay(caption(e), paint(8f, grey), cellW); val ph = cellH - minOf(cap.height, 60) - 8; val b = photo(e.photoId, px)
            if (b == null) { box(shade, x, y, x + cellW, y + ph); put(lay("Photo unavailable", paint(9f, amber), cellW - 16), x + 8, y + 8) } else { val k = minOf(cellW / b.width, ph / b.height); val dw = b.width * k; val dh = b.height * k; c.drawBitmap(b, null, RectF(x, y + ph - dh, x + dw, y + ph), pic); c.drawRect(RectF(x, y + ph - dh, x + dw, y + ph), edge); b.recycle() }
            c.save(); c.clipRect(x, y + ph + 3, x + cellW, y + cellH); put(cap, x, y + ph + 3); c.restore() }
        val gw = (cw - 14) / 2; val gh = 236f
        pics.chunked(2).forEach { pair -> need(gh); pair.forEachIndexed { i, e -> draw(e, mx + i * (gw + 14), gw, gh - 8, 640) }; y += gh }
        docs.forEach { e -> val hh = 370f; need(hh); draw(e, mx, cw, hh - 8, 1100); y += hh }
    }
}
