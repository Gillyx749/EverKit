package app.everkit.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.everkit.core.Kind
import app.everkit.core.Markdown
import app.everkit.core.Money
import app.everkit.core.Note
import app.everkit.core.Record
import app.everkit.core.Task
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** One project on A4 pages, laid out like the home contents report. Text is measured and wrapped, so nothing is cut off. */
class ProjectPdf(private val x: Content, private val o: Options, private val photo: (String, Int) -> Bitmap?) {
    /** Where pages are drawn. A test draws them as pictures, because the PDF writer only exists on a phone. */
    interface Paper { fun page(n: Int): Canvas; fun done() }
    class Options(val photos: Boolean = true, val notes: Boolean = true, val costs: Boolean = true)
    class Content(val project: Record, val parts: List<Record>, val todos: List<Task>, val notes: List<Note>, val things: List<Record>)
    companion object {
        /** The project with what is linked to it from either side. Trash is left out, and private notes cannot be linked at all. */
        fun of(s: VaultState.Open, p: Record): Content { fun near(id: String, links: List<String>) = id in p.links || p.id in links
            return Content(p, s.records.map { it.record }.filter { it.kind == Kind.PROJECT && it.parent == p.id && it.trashedAt == null }, s.tasks.map { it.task }.filter { it.trashedAt == null && near(it.id, it.links) }.sortedWith(compareBy({ it.done }, { it.due ?: LocalDate.MAX })),
                s.notes.filter { !it.inTrash && near(it.note.id, it.note.links) }.map { it.note }, s.records.map { it.record }.filter { it.kind != Kind.PROJECT && it.kind != Kind.PLACE && it.trashedAt == null && near(it.id, it.links) }) }
        private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")
        private val LocalDate.nice get() = format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }
    private val w = 595; private val h = 842; private val mx = 40f; private val top = 44f; private val bottom = h - 50f; private val cw = w - 2 * mx
    private val navy = Color.rgb(15, 27, 45); private val teal = Color.rgb(11, 122, 109); private val grey = Color.rgb(85, 95, 110); private val shade = Color.rgb(243, 245, 248)
    private val sans = Typeface.create("sans-serif", Typeface.NORMAL); private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private lateinit var paper: Paper; private var going = false; private lateinit var c: Canvas; private var y = 0f; private var n = 0; private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val pic = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun paint(size: Float, col: Int = navy, b: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = col; typeface = if (b) bold else sans }
    private fun lay(t: String, p: TextPaint, width: Float, right: Boolean = false) = StaticLayout.Builder.obtain(t, 0, t.length, p, maxOf(1, width.toInt())).setAlignment(if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.12f).setIncludePad(false).build()
    private fun put(l: StaticLayout, a: Float, b: Float) { c.save(); c.translate(a, b); l.draw(c); c.restore() }
    private fun box(col: Int, a: Float, b: Float, aa: Float, bb: Float) { fill.color = col; c.drawRect(a, b, aa, bb, fill) }
    private fun open() { close(); n++; c = paper.page(n); going = true; y = top }
    private fun close() { if (!going) return; put(lay(x.project.title.take(90), paint(7.5f, grey), cw - 60), mx, h - 32f); put(lay("Page $n", paint(7.5f, grey), 60f, true), w - mx - 60, h - 32f); paper.done(); going = false }
    private fun need(v: Float) { if (y + v > bottom) open() }
    /** Line by line, so a long text runs on over as many pages as it takes. */
    private fun text(t: String, p: TextPaint, gap: Float = 4f, left: Float = 0f) { if (t.isEmpty()) { y += gap; return }
        val l = lay(t, p, cw - left); for (i in 0 until l.lineCount) { val lh = (l.getLineBottom(i) - l.getLineTop(i)).toFloat(); need(lh); c.save(); c.clipRect(0f, y, w.toFloat(), y + lh); c.translate(mx + left, y - l.getLineTop(i)); l.draw(c); c.restore(); y += lh }; y += gap }
    private fun head(t: String) { y += 10f; need(60f); text(t, paint(13.5f, teal, true), 5f) }
    private fun rows(all: List<Pair<String, String>>, left: Float = .3f) = all.forEachIndexed { i, (a, b) -> val la = lay(a, paint(9.5f, grey), cw * left - 8); val lb = lay(b, paint(9.5f), cw * (1 - left) - 8)
        if (maxOf(la.height, lb.height) > bottom - top - 8) { text(a, paint(9.5f, grey), 2f); text(b, paint(9.5f), 6f) } else { val rh = maxOf(la.height, lb.height) + 7f; need(rh); if (i % 2 == 0) box(shade, mx, y, w - mx, y + rh); put(la, mx + 5, y + 3.5f); put(lb, mx + cw * left, y + 3.5f); y += rh } }

    /** Writes to a file. Photos are read one at a time. */
    fun render(to: File) {
        val doc = PdfDocument(); var page: PdfDocument.Page? = null
        draw(object : Paper { override fun page(n: Int): Canvas = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create()).also { page = it }.canvas; override fun done() = doc.finishPage(page) })
        to.outputStream().buffered().use { doc.writeTo(it) }; doc.close(); com.contentshq.Shrink.run(to)
    }
    fun draw(on: Paper) {
        paper = on
        val r = x.project; val kind = Kind.PROJECT.fields.associateBy { it.key }
        open(); val t = lay(r.title, paint(20f, Color.WHITE, true), cw); val band = 44f + minOf(t.height, 120); box(navy, 0f, 0f, w.toFloat(), band); box(teal, 0f, band, w.toFloat(), band + 3); put(lay("Project, ${LocalDate.now().nice}", paint(9.5f, Color.rgb(160, 225, 215), true), cw), mx, 16f); c.save(); c.clipRect(0f, 0f, w.toFloat(), band - 6); put(t, mx, 32f); c.restore(); y = band + 16f
        rows(listOfNotNull(r.fields["status"]?.let { "Status" to (kind.getValue("status").choices[it] ?: it) }, r.date("start")?.let { "Started" to it.nice }, r.date("deadline")?.let { "Deadline" to it.nice },
            r.money("budget")?.takeIf { o.costs }?.let { "Budget" to Money.show(it) }, r.spent.takeIf { it > 0 && o.costs }?.let { "Spent" to Money.show(it) }, x.todos.takeIf { it.isNotEmpty() }?.let { l -> "To-dos" to "${l.count { it.done }} of ${l.size} done" }) + r.custom.filter { it.second.isNotBlank() })
        r.fields["goal"]?.takeIf { it.isNotBlank() }?.let { head("Goal"); text(it, paint(10f)) }
        if (r.notes.isNotBlank()) { head("Notes"); text(r.notes, paint(10f)) }
        if (x.parts.isNotEmpty()) { head("Parts of this project"); rows(x.parts.map { it.title to (kind.getValue("status").choices[it.fields["status"]] ?: "") }, .7f) }
        if (x.todos.isNotEmpty()) { head("To-dos"); for (d in x.todos) { tick(d.done, d.title, paint(10f, b = !d.done), 0f)
            listOfNotNull(d.due?.takeIf { !d.done }?.let { "Due ${it.nice}" }, d.allocated?.let { "Allocated ${it.nice}" }, d.completed?.let { "Completed ${it.nice}" }).joinToString(", ").let { if (it.isNotEmpty()) text(it, paint(8.5f, grey), 2f, 16f) }
            if (d.details.isNotBlank()) text(Markdown.lines(d.details), paint(9f, grey), 2f, 16f); d.steps.forEach { tick(it.done, it.text, paint(9.5f), 16f) }; y += 3f } }
        val log = r.log.filter { o.costs || it.text.isNotBlank() }.sortedBy { it.date }
        if (log.isNotEmpty()) { head(if (o.costs) "Log and costs" else "Log"); rows(log.map { l -> l.date.nice to listOfNotNull(l.text.ifBlank { null }, l.amount?.takeIf { o.costs }?.let(Money::show)).joinToString("\n") } + if (o.costs && r.spent > 0) listOf("Total" to Money.show(r.spent)) else emptyList(), .2f) }
        if (x.things.isNotEmpty()) { head("Equipment and materials"); rows(x.things.map { i -> i.kind.label to listOfNotNull(i.title + if (i.qty != 1) " × ${i.qty}" else "", listOfNotNull(i.fields["brand"], i.fields["model"]).joinToString(" ").ifBlank { null }).joinToString("\n") }, .25f) }
        if (o.notes) for (note in x.notes) { head(note.title); val b = Markdown.lines(note.body); if (b.isNotBlank()) text(b, paint(10f)) }
        val files = (r.attachments + if (o.notes) x.notes.flatMap { it.attachments } else emptyList()).distinct(); val (shots, others) = files.partition { it.substringAfterLast('.').lowercase() in PICTURES }
        if (others.isNotEmpty()) { head("Other files"); others.forEach { text(it.substringAfterLast('/'), paint(9.5f), 3f) } }
        if (o.photos && shots.isNotEmpty()) { val gw = (cw - 14) / 2; val gh = 220f; need(gh + 40); head("Photos")
            shots.chunked(2).forEach { pair -> need(gh); pair.forEachIndexed { i, p -> shot(p, mx + i * (gw + 14), gw, gh - 10) }; y += gh } }
        close()
    }
    private fun tick(on: Boolean, t: String, p: TextPaint, left: Float) { need(14f); val s = 8f; val a = mx + left; fill.color = if (on) teal else grey; fill.style = if (on) Paint.Style.FILL else Paint.Style.STROKE; c.drawRect(a, y + 2, a + s, y + 2 + s, fill); fill.style = Paint.Style.FILL
        if (on) { val q = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 1.2f }; c.drawLine(a + 1.8f, y + 6, a + 3.4f, y + 8, q); c.drawLine(a + 3.4f, y + 8, a + 6.4f, y + 3.8f, q) }; text(t, p, 3f, left + 16f) }
    private fun shot(path: String, a: Float, cellW: Float, cellH: Float) { val b = photo(path, 900); val ph = cellH - 14; val name = path.substringAfterLast('/')
        if (b == null) { box(shade, a, y, a + cellW, y + ph); put(lay("This photo could not be opened", paint(9f, grey), cellW - 16), a + 8, y + 8) }
        else { val k = minOf(cellW / b.width, ph / b.height); c.drawBitmap(b, null, RectF(a, y, a + b.width * k, y + b.height * k), pic); val at = y + b.height * k + 3; put(lay(name.take(60), paint(7.5f, grey), cellW), a, at); b.recycle(); return }
        put(lay(name.take(60), paint(7.5f, grey), cellW), a, y + ph + 3) }
}
