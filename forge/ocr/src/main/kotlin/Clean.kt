package com.fileforge.ocr

import kotlin.math.*

/** Turns a photographed page into a clean scan. Works in place on ARGB pixels. */
object Clean {
    fun run(px: IntArray, w: Int, h: Int, mode: String, shadows: Boolean = true, sharpen: Boolean = true) {
        if (sharpen) sharpen(px, w, h)
        if (mode == "photo") return
        val cell = max(8, min(w, h) / 48); val gw = (w + cell - 1) / cell; val gh = (h + cell - 1) / cell
        val paper = if (shadows) paper(px, w, h, cell, gw, gh) else FloatArray(gw * gh * 3) { 255f }
        val lut = IntArray(256) { ((it - 24) * 255 / 204).coerceIn(0, 255) }; val hist = IntArray(256); val row = FloatArray(3)
        for (y in 0 until h) { val fy = ((y + .5f) / cell - .5f).coerceIn(0f, gh - 1f); val y0 = fy.toInt(); val y1 = min(gh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) { val fx = ((x + .5f) / cell - .5f).coerceIn(0f, gw - 1f); val x0 = fx.toInt(); val x1 = min(gw - 1, x0 + 1); val tx = fx - x0; val c = px[y * w + x]
                for (k in 0..2) { val a = paper[(y0 * gw + x0) * 3 + k]; val b = paper[(y0 * gw + x1) * 3 + k]; val d = paper[(y1 * gw + x0) * 3 + k]; val e = paper[(y1 * gw + x1) * 3 + k]
                    row[k] = (c shr (16 - 8 * k) and 255) * 255f / ((a + (b - a) * tx) * (1 - ty) + (d + (e - d) * tx) * ty) }
                val r = min(255, row[0].toInt()); val g = min(255, row[1].toInt()); val b = min(255, row[2].toInt())
                px[y * w + x] = if (mode == "color") (255 shl 24) or (lut[r] shl 16) or (lut[g] shl 8) or lut[b]
                    else { val l = (r * 77 + g * 150 + b * 29) shr 8; hist[l]++; if (mode == "bw") l else (255 shl 24) or (lut[l] * 0x010101) } } }
        if (mode == "bw") { val t = otsu(hist).coerceIn(130, 205); for (i in px.indices) px[i] = if (px[i] > t) -1 else 255 shl 24 }
    }

    /** Brightness and tint of the bare paper around each cell: a high percentile, so ink is ignored. */
    private fun paper(px: IntArray, w: Int, h: Int, cell: Int, gw: Int, gh: Int): FloatArray {
        val raw = FloatArray(gw * gh * 3); val hist = Array(3) { IntArray(256) }; val step = max(1, cell / 16)
        for (gy in 0 until gh) for (gx in 0 until gw) { hist.forEach { it.fill(0) }; var n = 0
            for (y in gy * cell until min(h, (gy + 1) * cell) step step) for (x in gx * cell until min(w, (gx + 1) * cell) step step) { val c = px[y * w + x]; hist[0][c shr 16 and 255]++; hist[1][c shr 8 and 255]++; hist[2][c and 255]++; n++ }
            for (k in 0..2) { var left = n / 10; var v = 255; while (v > 0 && left - hist[k][v] >= 0) left -= hist[k][v--]; raw[(gy * gw + gx) * 3 + k] = v.toFloat() } }
        // Letters larger than a cell would look like paper, so take the lightest neighbour, then smooth.
        val wide = FloatArray(raw.size); for (y in 0 until gh) for (x in 0 until gw) for (k in 0..2) { var m = 0f; for (v in max(0, y - 1)..min(gh - 1, y + 1)) for (u in max(0, x - 1)..min(gw - 1, x + 1)) m = max(m, raw[(v * gw + u) * 3 + k]); wide[(y * gw + x) * 3 + k] = m }
        val out = FloatArray(raw.size); for (k in 0..2) { val white = FloatArray(gw * gh) { wide[it * 3 + k] }.sortedArray()[(gw * gh * .9).toInt().coerceAtMost(gw * gh - 1)]
            // Dark photographs on the page are not shadows; limit how far they can be lifted.
            val low = max(40f, white * .42f)
            for (y in 0 until gh) for (x in 0 until gw) { var s = 0f; var n = 0; for (v in max(0, y - 1)..min(gh - 1, y + 1)) for (u in max(0, x - 1)..min(gw - 1, x + 1)) { s += max(low, wide[(v * gw + u) * 3 + k]); n++ }; out[(y * gw + x) * 3 + k] = s / n } }
        return out
    }

    private fun sharpen(px: IntArray, w: Int, h: Int) { if (w < 3 || h < 3) return; var up = px.copyOfRange(0, w); var now = px.copyOfRange(0, w)
        for (y in 1 until h - 1) { up = now; now = px.copyOfRange(y * w, (y + 1) * w); if (y == 1) up = px.copyOfRange(0, w); val down = (y + 1) * w
            for (x in 1 until w - 1) { var o = 255 shl 24; var s = 16
                while (s >= 0) { val c = now[x] shr s and 255; val m = ((up[x] shr s and 255) + (px[down + x] shr s and 255) + (now[x - 1] shr s and 255) + (now[x + 1] shr s and 255)) / 4; o = o or ((c + (c - m) * 7 / 10).coerceIn(0, 255) shl s); s -= 8 }
                px[y * w + x] = o } } }

    private fun otsu(h: IntArray): Int { val n = h.sum().toDouble(); val all = h.indices.sumOf { it * h[it].toDouble() }; var wb = 0.0; var sb = 0.0; var best = 0.0; var t = 128
        for (i in 0..255) { wb += h[i]; if (wb == 0.0 || wb == n) continue; sb += i * h[i].toDouble(); val d = sb / wb - (all - sb) / (n - wb); val v = wb * (n - wb) * d * d; if (v > best) { best = v; t = i } }; return t }
}
