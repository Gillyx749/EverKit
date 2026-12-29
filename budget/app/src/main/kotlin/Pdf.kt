package com.budgethq.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.budgethq.core.*
import java.io.ByteArrayOutputStream

/** Lays out a [Report] on A4 with Android's own PDF writer. Measured text wraps, so nothing is clipped or runs off the page. */
class ReportPdf(private val r: Report) {
    private val w = 595; private val h = 842; private val mx = 40f; private val top = 44f; private val bottom = h - 48f; private val cw = w - 2 * mx
    private val navy = Color.rgb(15, 27, 45); private val teal = Color.rgb(11, 122, 109); private val grey = Color.rgb(90, 100, 115); private val rule = Color.rgb(200, 206, 214); private val shade = Color.rgb(243, 245, 248)
    private val sans = Typeface.create("sans-serif", Typeface.NORMAL); private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val doc = PdfDocument(); private var page: PdfDocument.Page? = null; private lateinit var c: Canvas; private var y = 0f; private var n = 0
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun paint(size: Float, color: Int = navy, b: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (b) bold else sans }
    private fun layout(s: String, p: TextPaint, width: Float, right: Boolean = false) =
        StaticLayout.Builder.obtain(s, 0, s.length, p, maxOf(1, width.toInt())).setAlignment(if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.08f).setIncludePad(false).build()
    private fun put(l: StaticLayout, x: Float, yy: Float) { c.save(); c.translate(x, yy); l.draw(c); c.restore() }

    private fun newPage() { finishPage(); n++; page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create()); c = page!!.canvas; y = top }
    private fun finishPage() {
        val p = page ?: return
        fill.color = rule; c.drawRect(mx, h - 38f, w - mx, h - 37.4f, fill)
        put(layout("EverKit  ·  ${r.title}" + if (r.reference.isNotBlank()) "  ·  ${r.reference}" else "", paint(7.5f, grey), cw - 60), mx, h - 32f)
        put(layout("Page $n", paint(7.5f, grey), 60f, true), w - mx - 60, h - 32f)
        doc.finishPage(p); page = null
    }
    private fun need(v: Float) { if (y + v > bottom) newPage() }

    /** Paragraphs longer than a page are split by line. */
    private fun text(s: String, p: TextPaint, gap: Float, x: Float = mx, width: Float = cw) {
        for (para in s.split("\n")) { val l = layout(para, p, width)
            if (l.height <= bottom - top) { need(l.height.toFloat()); put(l, x, y); y += l.height }
            else for (i in 0 until l.lineCount) text(para.substring(l.getLineStart(i), l.getLineEnd(i)).trimEnd(), p, 0f, x, width) }
        y += gap
    }

    fun render(): ByteArray {
        newPage()
        fill.color = navy; c.drawRect(0f, 0f, w.toFloat(), 78f, fill); fill.color = teal; c.drawRect(0f, 78f, w.toFloat(), 81f, fill)
        put(layout("EverKit", paint(10f, Color.rgb(160, 225, 215), true), 200f), mx, 20f)
        put(layout(r.title, paint(20f, Color.WHITE, true), cw - 110), mx, 36f)
        if (r.reference.isNotBlank()) put(layout(r.reference, paint(8.5f, Color.WHITE), 110f, true), w - mx - 110, 21f)
        y = 94f
        r.header.chunked(2).forEach { row -> val hs = row.map { layout("${it.first}: ${it.second}", paint(9f, grey), cw / 2 - 8) }; hs.forEachIndexed { i, l -> put(l, mx + i * cw / 2, y) }; y += hs.maxOf { it.height } + 2f }
        y += 6f
        r.blocks.forEachIndexed { i, b -> block(b, r.blocks.getOrNull(i + 1)) }
        finishPage()
        return ByteArrayOutputStream().also { doc.writeTo(it); doc.close() }.toByteArray()
    }

    private fun block(b: Block, next: Block?) {
        when (b) {
            is Block.Heading -> { y += 10f; need(if (next is Block.Bars) 170f else 74f); text(b.text, paint(13.5f, teal, true), 5f) }
            is Block.Sub -> { y += 4f; need(60f); text(b.text, paint(10.5f, navy, true), 3f) }
            is Block.Para -> text(b.text, if (b.small) paint(8f, grey) else paint(9.5f), 5f)
            is Block.Callout -> { val l = layout(b.text, paint(10.5f, navy, true), cw - 24); need(l.height + 16f)
                fill.color = shade; c.drawRect(mx, y, w - mx, y + l.height + 12, fill); fill.color = teal; c.drawRect(mx, y, mx + 3, y + l.height + 12, fill); put(l, mx + 14, y + 6); y += l.height + 17 }
            is Block.Facts -> { b.rows.forEachIndexed { i, (k, v) -> val a = layout(k, paint(9.5f), cw * .5f); val z = layout(v.text, paint(9.5f, navy, true), cw * .46f, true); val rh = maxOf(a.height, z.height) + 7f
                need(rh); if (i % 2 == 0) { fill.color = shade; c.drawRect(mx, y, w - mx, y + rh, fill) }; put(a, mx + 5, y + 3.5f); put(z, w - mx - cw * .46f - 5, y + 3.5f); y += rh }; y += 7f }
            is Block.Table -> table(b)
            is Block.Bars -> bars(b)
        }
    }

    private fun table(t: Block.Table) {
        val size = when { t.cols.size <= 5 -> 9f; t.cols.size <= 7 -> 8f; else -> 7.2f }; val tw = t.cols.sumOf { it.weight.toDouble() }.toFloat(); val ws = t.cols.map { it.weight / tw * cw }
        fun row(cells: List<String>, p: TextPaint, bg: Int?, draw: Boolean, line: Boolean = false): Float {
            val ls = cells.mapIndexed { i, s -> layout(s, p, ws[i] - 7, t.cols[i].right) }; val rh = ls.maxOf { it.height } + 7f
            if (draw) { bg?.let { fill.color = it; c.drawRect(mx, y, w - mx, y + rh, fill) }; if (line) { fill.color = navy; c.drawRect(mx, y, w - mx, y + .9f, fill) }
                var x = mx; ls.forEachIndexed { i, l -> put(l, x + 3.5f, y + 3.5f); x += ws[i] }; y += rh }
            return rh
        }
        val hp = paint(size, Color.WHITE, true); val bp = paint(size); val tp = paint(size, navy, true)
        fun head() { row(t.cols.map { it.title }, hp, navy, true) }
        need(row(t.cols.map { it.title }, hp, null, false) + 34); head()
        t.rows.forEachIndexed { i, r -> val s = r.map { it.text }; val keep = if (i == t.rows.lastIndex && t.total != null) row(t.total!!.map { it.text }, tp, null, false) else 0f
            if (y + row(s, bp, null, false) + keep > bottom) { newPage(); head() }; row(s, bp, if (i % 2 == 1) shade else null, true) }
        t.total?.let { row(it.map { x -> x.text }, tp, null, true, true) }
        y += 8f
    }

    private fun bars(b: Block.Bars) {
        val ch = 96f; need(ch + 44); text(b.title, paint(9.5f, navy, true), 12f); val max = b.bars.maxOf { it.second }.coerceAtLeast(1); val slot = cw / b.bars.size; val bw = minOf(slot * .62f, 42f)
        val vals = b.bars.size <= 12
        b.bars.forEachIndexed { i, (l, v) -> val bh = ch * v / max; val x = mx + slot * i + (slot - bw) / 2; fill.color = teal; c.drawRect(x, y + ch - bh, x + bw, y + ch, fill)
            fun mid(s: String, yy: Float, sz: Float, col: Int) { val p = paint(sz, col); val s2 = if (p.measureText(s) > slot - 1 && s.length > 8) s.take(7) + "…" else s; c.drawText(s2, mx + slot * i + (slot - p.measureText(s2)) / 2, yy, p) }
            if (vals) mid(v.money.dropLast(3), y + ch - bh - 3, 7f, navy)
            if (b.bars.size <= 12 || i % 2 == 0) mid(l, y + ch + 10, if (b.bars.size > 8) 6.3f else 7.5f, grey) }
        fill.color = rule; c.drawRect(mx, y + ch, w - mx, y + ch + .8f, fill); y += ch + 20
    }
}
