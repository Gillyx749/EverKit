package com.fileforge.ocr

import kotlin.math.*

/** Finds a sheet of paper in a small greyscale picture. Plain arithmetic, so it can be tested on a PC. */
object Edges {
    private class Line(val a: Double, val r: Double) { val c = cos(a); val s = sin(a) }

    /** Shrinks a camera frame to about 256 pixels and turns it clockwise by [t] degrees, to match the screen. */
    fun frame(at: (Int) -> Int, fw: Int, fh: Int, rowStride: Int, pixelStride: Int, t: Int): Triple<ByteArray, Int, Int> {
        val step = (max(fw, fh) + 255) / 256; val w = fw / step; val h = fh / step; val ow = if (t % 180 == 0) w else h; val oh = if (t % 180 == 0) h else w; val o = ByteArray(w * h)
        for (r in 0 until h) for (c in 0 until w) { var s = 0; for (j in 0 until step) for (i in 0 until step) s += at((r * step + j) * rowStride + (c * step + i) * pixelStride)
            o[when (t) { 90 -> c * ow + (ow - 1 - r); 180 -> (oh - 1 - r) * ow + (ow - 1 - c); 270 -> (oh - 1 - c) * ow + r; else -> r * ow + c }] = (s / (step * step)).toByte() }
        return Triple(o, ow, oh)
    }

    /** Returns eight fractions clockwise from the top left, or null when no convincing page is visible. */
    fun find(luma: ByteArray, w: Int, h: Int): List<Float>? {
        if (w < 40 || h < 40) return null
        val g = blur(FloatArray(w * h) { (luma[it].toInt() and 255).toFloat() }, w, h)
        val gx = FloatArray(w * h); val gy = FloatArray(w * h); val mag = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            gx[i] = (g[i + 1 - w] + 2 * g[i + 1] + g[i + 1 + w] - g[i - 1 - w] - 2 * g[i - 1] - g[i - 1 + w]) / 8
            gy[i] = (g[i + w - 1] + 2 * g[i + w] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - w] - g[i - w + 1]) / 8
            mag[i] = hypot(gx[i], gy[i])
        }
        val floor = max(1.6f, mag.sortedArray()[(mag.size * .80).toInt()] * .7f)
        val lines = lines(gx, gy, mag, floor, w, h)

        // Pairs of roughly parallel lines, then pairs of those pairs.
        val pairs = ArrayList<Pair<Line, Line>>()
        for (i in lines.indices) for (j in i + 1 until lines.size) if (between(lines[i], lines[j]) < 40) pairs += lines[i] to lines[j]
        var best: DoubleArray? = null; var top = .52
        for (i in pairs.indices) for (j in i + 1 until pairs.size) {
            val (a, b) = pairs[i]; val (c, d) = pairs[j]
            if (between(a, c) < 45 || between(b, d) < 45 || between(a, d) < 45 || between(b, c) < 45) continue
            val q = DoubleArray(8)
            if (!cross(a, c, q, 0) || !cross(a, d, q, 2) || !cross(b, d, q, 4) || !cross(b, c, q, 6)) continue
            if ((0..3).any { q[it * 2] !in -.03 * w..1.03 * w || q[it * 2 + 1] !in -.03 * h..1.03 * h }) continue
            val area = abs((0..3).sumOf { val n = (it + 1) % 4; q[it * 2] * q[n * 2 + 1] - q[n * 2] * q[it * 2 + 1] }) / 2 / (w * h)
            if (area < .1 || !convex(q)) continue
            val s = support(q, gx, gy, mag, floor, w, h) * (.62 + .38 * sqrt(area))
            if (s > top) { top = s; best = q }
        }
        val q = best ?: return null
        return order(FloatArray(8) { (q[it] / if (it % 2 == 0) w - 1 else h - 1).toFloat().coerceIn(0f, 1f) }.toList())
    }

    /** Clockwise, starting with the corner nearest the picture's top left. */
    fun order(p: List<Float>): List<Float> {
        val c = (0..3).map { p[it * 2] to p[it * 2 + 1] }; val mx = c.map { it.first }.average(); val my = c.map { it.second }.average()
        val s = c.sortedBy { atan2(it.second - my, it.first - mx) }
        val k = s.indices.minBy { s[it].first + s[it].second }
        return (0..3).flatMap { s[(k + it) % 4].toList() }
    }

    private fun lines(gx: FloatArray, gy: FloatArray, mag: FloatArray, floor: Float, w: Int, h: Int): List<Line> {
        val turns = 180; val reach = hypot(w.toDouble(), h.toDouble()).toInt() + 2; val votes = Array(turns) { FloatArray(reach * 2) }
        val cos = DoubleArray(turns) { cos(Math.toRadians(it.toDouble())) }; val sin = DoubleArray(turns) { sin(Math.toRadians(it.toDouble())) }
        val cap = floor * 3
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; val m = mag[i]; if (m < floor) continue
            // A line's normal points along the gradient, so each point votes for a few angles only.
            val t = Math.toDegrees(atan2(gy[i], gx[i]).toDouble()).roundToInt()
            for (k in t - 4..t + 4) { val a = Math.floorMod(k, 180); votes[a][(x * cos[a] + y * sin[a]).roundToInt() + reach] += min(m, cap) }
        }
        val out = ArrayList<Line>(); val sum = Array(turns) { a -> FloatArray(reach * 2) { r -> votes[a][r] + (if (r > 0) votes[a][r - 1] else 0f) + (if (r < reach * 2 - 1) votes[a][r + 1] else 0f) } }
        repeat(18) {
            var b = 0f; var ba = 0; var br = 0
            for (a in 0 until turns) for (r in sum[a].indices) if (sum[a][r] > b) { b = sum[a][r]; ba = a; br = r }
            if (b < floor * min(w, h) * .16f) return out
            // Weighted centre for accuracy finer than one step.
            var wa = 0.0; var wr = 0.0; var t = 0.0
            for (da in -2..2) for (dr in -2..2) { val a = ba + da; if (a !in 0 until turns || br + dr !in 0 until reach * 2) continue; val v = votes[a][br + dr].toDouble(); wa += v * a; wr += v * (br + dr); t += v }
            out += Line(Math.toRadians(if (t > 0) wa / t else ba.toDouble()), (if (t > 0) wr / t else br.toDouble()) - reach)
            for (da in -7..7) { val a = Math.floorMod(ba + da, 180); val c = if (ba + da in 0 until 180) br else 2 * reach - br
                for (dr in -6..6) if (c + dr in 0 until reach * 2) sum[a][c + dr] = 0f }
        }
        return out
    }

    private fun between(a: Line, b: Line): Double { val d = abs(Math.toDegrees(a.a - b.a)) % 180; return min(d, 180 - d) }
    private fun cross(a: Line, b: Line, q: DoubleArray, at: Int): Boolean { val d = a.c * b.s - b.c * a.s; if (abs(d) < 1e-6) return false
        q[at] = (a.r * b.s - b.r * a.s) / d; q[at + 1] = (a.c * b.r - b.c * a.r) / d; return true }
    private fun convex(q: DoubleArray): Boolean { var sign = 0.0
        for (i in 0..3) { val j = (i + 1) % 4; val k = (i + 2) % 4; val z = (q[j * 2] - q[i * 2]) * (q[k * 2 + 1] - q[j * 2 + 1]) - (q[j * 2 + 1] - q[i * 2 + 1]) * (q[k * 2] - q[j * 2])
            if (abs(z) < 1e-6 || z * sign < 0) return false; sign = z }; return true }

    /** How much of the outline really is an edge. Paper is lighter (or darker) than its surroundings all the way round. */
    private fun support(q: DoubleArray, gx: FloatArray, gy: FloatArray, mag: FloatArray, floor: Float, w: Int, h: Int): Double {
        val mx = (q[0] + q[2] + q[4] + q[6]) / 4; val my = (q[1] + q[3] + q[5] + q[7]) / 4; var light = 0.0; var dark = 0.0; var worstL = 1.0; var worstD = 1.0
        for (i in 0..3) { val j = (i + 1) % 4; val dx = q[j * 2] - q[i * 2]; val dy = q[j * 2 + 1] - q[i * 2 + 1]; val len = hypot(dx, dy); if (len < 12) return 0.0
            var nx = -dy / len; var ny = dx / len; if ((mx - q[i * 2]) * nx + (my - q[i * 2 + 1]) * ny < 0) { nx = -nx; ny = -ny }
            val n = (len / 2).toInt().coerceIn(12, 90); var l = 0; var d = 0; var seen = 0
            for (k in 1 until n) { val x = q[i * 2] + dx * k / n; val y = q[i * 2 + 1] + dy * k / n; var hi = 0.0; var lo = 0.0; var inside = false
                for (o in -2..2) { val px = (x + nx * o).roundToInt(); val py = (y + ny * o).roundToInt(); if (px < 1 || py < 1 || px >= w - 1 || py >= h - 1) continue
                    inside = true; val at = py * w + px; if (mag[at] < floor) continue; val v = gx[at] * nx + gy[at] * ny; if (abs(v) < mag[at] * .85) continue; if (v > hi) hi = v; if (v < lo) lo = v }
                if (!inside) continue; seen++; if (hi > 0) l++; if (lo < 0) d++ }
            // A side that runs along the picture's own border cannot be seen; give it modest credit.
            val a = if (seen < n / 3) .5 else l / seen.toDouble(); val b = if (seen < n / 3) .5 else d / seen.toDouble()
            light += a / 4; dark += b / 4; worstL = min(worstL, a); worstD = min(worstD, b) }
        return max(if (worstL < .4) 0.0 else .6 * light + .4 * worstL, if (worstD < .4) 0.0 else .6 * dark + .4 * worstD)
    }

    private fun blur(s: FloatArray, w: Int, h: Int): FloatArray { val t = FloatArray(w * h); val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) { val r = y * w; t[r + x] = (s[r + max(0, x - 2)] + 4 * s[r + max(0, x - 1)] + 6 * s[r + x] + 4 * s[r + min(w - 1, x + 1)] + s[r + min(w - 1, x + 2)]) / 16 }
        for (y in 0 until h) for (x in 0 until w) o[y * w + x] = (t[max(0, y - 2) * w + x] + 4 * t[max(0, y - 1) * w + x] + 6 * t[y * w + x] + 4 * t[min(h - 1, y + 1) * w + x] + t[min(h - 1, y + 2) * w + x]) / 16
        return o }

    /**
     * True width / height of the sheet, undoing perspective (Zhang and He, "Whiteboard scanning"). [p] is in pixels, clockwise from
     * the top left. When the lens cannot be worked out from the corners, a typical phone lens is assumed.
     */
    fun ratio(p: DoubleArray, w: Double, h: Double): Double {
        fun v(i: Int) = doubleArrayOf(p[i * 2] - w / 2, p[i * 2 + 1] - h / 2, 1.0)
        fun x(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        val m1 = v(0); val m2 = v(1); val m4 = v(2); val m3 = v(3)
        val k2 = dot(x(m1, m4), m3) / dot(x(m2, m4), m3); val k3 = dot(x(m1, m4), m2) / dot(x(m3, m4), m2)
        val n2 = DoubleArray(3) { k2 * m2[it] - m1[it] }; val n3 = DoubleArray(3) { k3 * m3[it] - m1[it] }; val long = max(w, h)
        val f2 = -(n2[0] * n3[0] + n2[1] * n3[1]) / (n2[2] * n3[2]); val f = if (f2.isFinite() && f2 > 0 && sqrt(f2) in long * .6..long * 1.1 && min(abs(n2[2]), abs(n3[2])) > .08) f2 else (long * .75).pow(2)
        fun size(n: DoubleArray) = sqrt((n[0] * n[0] + n[1] * n[1]) / f + n[2] * n[2])
        return (size(n2) / size(n3)).takeIf { it.isFinite() && it in .05..20.0 } ?: 1.0
    }

    /** Standard paper (A series, US Letter) within 4%, otherwise unchanged. */
    fun snap(r: Double): Double { val a = if (r < 1) 1 / r else r; val s = listOf(sqrt(2.0), 11 / 8.5).minBy { abs(it - a) }; return if (abs(a / s - 1) > .04) r else if (r < 1) 1 / s else s }
}
