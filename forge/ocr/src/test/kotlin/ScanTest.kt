package com.fileforge.ocr

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

class ScanTest {
    /** Renders a photographed sheet: textured desk, uneven light, noise and lines of text. */
    private fun scene(r: Random, w: Int, h: Int, q: DoubleArray, paper: Double, desk: Double): ByteArray { val out = ByteArray(w * h); val lx = r.nextDouble() - .5; val ly = r.nextDouble() - .5; val grain = r.nextDouble() * 14
        val m = homography(q)
        for (y in 0 until h) for (x in 0 until w) { val d = m[6] * x + m[7] * y + 1; val u = (m[0] * x + m[1] * y + m[2]) / d; val v = (m[3] * x + m[4] * y + m[5]) / d
            var c = if (u in 0.0..1.0 && v in 0.0..1.0) { val line = v in .1..(.9) && u in .1..(.9) && (v * 34).toInt() % 2 == 0 && sin(u * 160 + (v * 34).toInt() * 7) > -.3; if (line) paper * .45 else paper } else desk + sin(x * .22 + y * .03) * grain
            c *= 1 + (lx * (x / w.toDouble() - .5) + ly * (y / h.toDouble() - .5)) * .5; out[y * w + x] = (c + r.nextGaussian() * 4).coerceIn(0.0, 255.0).toInt().toByte() }
        return out }
    /** Picture to unit-square mapping for a quadrilateral, solved with plain elimination. */
    private fun homography(q: DoubleArray): DoubleArray { val t = doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0); val a = Array(8) { DoubleArray(9) }
        for (i in 0..3) { val x = q[i * 2]; val y = q[i * 2 + 1]; val u = t[i * 2]; val v = t[i * 2 + 1]; a[i * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u); a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v) }
        for (c in 0..7) { val p = (c..7).maxBy { abs(a[it][c]) }; val s = a[c]; a[c] = a[p]; a[p] = s; for (r in 0..7) if (r != c) { val f = a[r][c] / a[c][c]; for (k in c..8) a[r][k] -= f * a[c][k] } }
        return DoubleArray(8) { a[it][8] / a[it][it] } }

    @Test fun findsPages() { val r = Random(7); val w = 192; val h = 256; var good = 0; var worst = 0.0; val bad = StringBuilder(); val n = 200
        repeat(n) { i -> val a = Math.toRadians((r.nextDouble() - .5) * 50); val s = .30 + r.nextDouble() * .12; val cx = w * (.5 + (r.nextDouble() - .5) * .08); val cy = h * (.5 + (r.nextDouble() - .5) * .08)
            val q = DoubleArray(8); val base = arrayOf(-1.0 to -1.38, 1.0 to -1.38, 1.0 to 1.38, -1.0 to 1.38)
            base.forEachIndexed { k, (x, y) -> val jx = x * (1 + (r.nextDouble() - .5) * .2); val jy = y * (1 + (r.nextDouble() - .5) * .2); q[k * 2] = (cx + (jx * cos(a) - jy * sin(a)) * s * w * .82).coerceIn(4.0, w - 5.0); q[k * 2 + 1] = (cy + (jx * sin(a) + jy * cos(a)) * s * w * .82).coerceIn(4.0, h - 5.0) }
            val paper = 150 + r.nextDouble() * 95; val desk = if (r.nextInt(6) == 0 && paper < 190) paper + 45 else paper - 28 - r.nextDouble() * 90
            val f = Edges.find(scene(r, w, h, q, paper, desk), w, h); val want = Edges.order(q.mapIndexed { k, v -> (v / if (k % 2 == 0) w - 1 else h - 1).toFloat() })
            val e = if (f == null) 9.0 else (0..3).maxOf { hypot((f[it * 2] - want[it * 2]).toDouble(), (f[it * 2 + 1] - want[it * 2 + 1]).toDouble()) }
            if (e < .03) { good++; worst = max(worst, e) } else bad.append("#$i err=${"%.2f".format(e)} paper=${paper.toInt()} desk=${desk.toInt()} deg=${Math.toDegrees(a).toInt()}\n") }
        println("found $good of $n, worst accepted error $worst\n$bad"); assertTrue("found only $good of $n\n$bad", good >= n * .93) }

    @Test fun turnsCameraFrames() { val w = 640; val h = 480; val row = 704 // Bright spot in the sensor's top left; padded rows, as on real cameras.
        val f = { i: Int -> if (i % row < 60 && i / row < 60) 200 else 10 }
        for ((t, spot) in mapOf(0 to (.05f to .05f), 90 to (.95f to .05f), 180 to (.95f to .95f), 270 to (.05f to .95f))) { val (b, ow, oh) = Edges.frame(f, w, h, row, 1, t); assertEquals("$t", if (t % 180 == 0) 213 to 160 else 160 to 213, ow to oh)
            for (cx in listOf(.05f, .95f)) for (cy in listOf(.05f, .95f)) assertEquals("$t $cx $cy", if (cx to cy == spot) 200 else 10, b[(cy * oh).toInt() * ow + (cx * ow).toInt()].toInt() and 255) } }

    @Test fun seesNoPageOnEmptyDesk() { val r = Random(3); var wrong = 0
        repeat(60) { val w = 192; val h = 256; val g = r.nextDouble() * 16; val b = ByteArray(w * h) { i -> (120 + sin((i % w) * .2 + (i / w) * .05) * g + r.nextGaussian() * 5).toInt().toByte() }; if (Edges.find(b, w, h) != null) wrong++ }
        assertTrue("$wrong false pages", wrong <= 1) }

    @Test fun recoversPaperShape() { // An A4 sheet seen by a phone-like lens from many angles.
        val r = Random(5); repeat(300) { val f = 3000.0; val ax = Math.toRadians((r.nextDouble() - .5) * 70); val ay = Math.toRadians((r.nextDouble() - .5) * 50); val p = DoubleArray(8)
            listOf(-105.0 to -148.5, 105.0 to -148.5, 105.0 to 148.5, -105.0 to 148.5).forEachIndexed { i, (x, y) -> val y1 = y * cos(ax); val z1 = y * sin(ax); val x2 = x * cos(ay) + z1 * sin(ay); val z2 = -x * sin(ay) + z1 * cos(ay) + 450; p[i * 2] = 1500 + f * x2 / z2; p[i * 2 + 1] = 2000 + f * y1 / z2 }
            assertEquals(210 / 297.0, Edges.ratio(p, 3000.0, 4000.0), .03); assertEquals(1 / sqrt(2.0), Edges.snap(Edges.ratio(p, 3000.0, 4000.0)), .001) }
        assertEquals(2.5, Edges.snap(2.5), 0.0) }

    @Test fun removesShadows() { val w = 600; val h = 800; val ink = BooleanArray(w * h) { val x = it % w; val y = it / w; y % 24 in 4..9 && x % 14 in 0..5 && x in 60..540 && y in 60..740 }
        val src = IntArray(w * h) { val light = 235 - 130.0 * (it % w) / w - (if (it / w > 500) 25 else 0); val v = (if (ink[it]) light * .35 else light).toInt(); (255 shl 24) or (v shl 16) or ((v * .96).toInt() shl 8) or (v * .85).toInt() }
        for (m in listOf("color", "gray", "bw")) { val p = src.copyOf(); Clean.run(p, w, h, m); var paper = 0; var white = 0; var letters = 0; var dark = 0
            for (i in p.indices) { val v = p[i] and 255; if (ink[i]) { letters++; if (v < 110) dark++ } else { paper++; if (v > 235) white++ } }
            assertTrue("$m paper ${white * 100 / paper}%", white > paper * .97); assertTrue("$m ink ${dark * 100 / letters}%", dark > letters * .97) }
        val same = src.copyOf(); Clean.run(same, w, h, "photo", sharpen = false); assertArrayEquals(src, same) }
}
