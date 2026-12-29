package com.contentshq

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.InflaterInputStream

/**
 * Android's PDF writer stores every photo losslessly, which makes reports many times larger than they need to be.
 * This rewrites each photo inside the finished PDF as a JPEG and rebuilds the file's index. Anything unexpected keeps the original file.
 */
object Shrink {
    fun pages(f: File): Int = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfRenderer(it).use { r -> r.pageCount } }

    fun run(f: File) { val out = File(f.path + ".small")
        try { val n = pages(f); rewrite(f, out); if (out.length() in 1 until f.length() && pages(out) == n) check(out.renameTo(f)) } catch (e: Exception) { android.util.Log.w("EverKit", "Kept the larger PDF", e) } finally { out.delete() } }

    private fun MappedByteBuffer.str(at: Int, n: Int): String { val l = minOf(n, limit() - at); val b = ByteArray(l); duplicate().apply { position(at) }.get(b); return String(b, Charsets.ISO_8859_1) }

    private fun rewrite(f: File, out: File) = RandomAccessFile(f, "r").use { r -> val m = r.channel.map(FileChannel.MapMode.READ_ONLY, 0, r.length()); val size = m.limit()
        val tail = m.str(maxOf(0, size - 128), 128); val xref = Regex("startxref\\s+(\\d+)").find(tail)!!.groupValues[1].toInt(); val h = Regex("^xref\\s+0 (\\d+)\\s*?\\n").find(m.str(xref, 64))!!; val count = h.groupValues[1].toInt(); val first = xref + h.value.length
        val table = m.str(first, count * 20); val at = IntArray(count) { table.substring(it * 20, it * 20 + 10).toInt() }; val used = (1 until count).filter { table[it * 20 + 17] == 'n' }.sortedBy { at[it] }; val trailer = m.str(first + count * 20, size - first - count * 20).substringBefore("startxref"); check(trailer.startsWith("trailer"))
        out.outputStream().buffered().use { o -> var pos = 0L; fun put(b: ByteArray) { o.write(b); pos += b.size }; fun copy(a: Int, b: Int) { val d = m.duplicate().apply { position(a); limit(b) }; val buf = ByteArray(65536); while (d.hasRemaining()) { val n = minOf(buf.size, d.remaining()); d.get(buf, 0, n); o.write(buf, 0, n); pos += n } }
            copy(0, at[used.first()]); val now = LongArray(count)
            used.forEachIndexed { k, i -> val a = at[i]; val b = if (k + 1 < used.size) at[used[k + 1]] else xref; now[i] = pos; val new = image(m, a, b); if (new != null) put(new) else copy(a, b) }
            val start = pos; put("xref\n0 $count\n0000000000 65535 f \n".toByteArray()); for (i in 1 until count) put((if (now[i] > 0) "%010d 00000 n \n".format(now[i]) else "0000000000 65535 f \n").toByteArray()); put((trailer + "startxref\n$start\n%%EOF").toByteArray(Charsets.ISO_8859_1)) } }

    private fun image(m: MappedByteBuffer, a: Int, b: Int): ByteArray? {
        val s = m.str(a, minOf(1200, b - a)); val cut = Regex("stream\\r?\\n").find(s) ?: return null; val head = s.substring(0, cut.range.first)
        if ("/Subtype /Image" !in head || "/DeviceRGB" !in head || "/FlateDecode" !in head || "/DecodeParms" in head) return null
        fun num(k: String) = Regex("/$k (\\d+)(?! \\d+ R)\\b").find(head)?.groupValues?.get(1)?.toInt()
        val w = num("Width") ?: return null; val h = num("Height") ?: return null; val len = num("Length") ?: return null; if (num("BitsPerComponent") != 8 || w.toLong() * h > 16_000_000) return null
        val data = ByteArray(len); m.duplicate().apply { position(a + cut.range.last + 1) }.get(data); val z = java.io.DataInputStream(InflaterInputStream(ByteArrayInputStream(data), java.util.zip.Inflater(), 65536)); val row = ByteArray(w * 3); val px = IntArray(w); val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) { z.readFully(row); for (x in 0 until w) px[x] = (0xFF shl 24) or ((row[x * 3].toInt() and 255) shl 16) or ((row[x * 3 + 1].toInt() and 255) shl 8) or (row[x * 3 + 2].toInt() and 255); bmp.setPixels(px, 0, w, 0, y, w, 1) }
        val j = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray(); bmp.recycle(); if (j.size >= len) return null
        return head.replace("/FlateDecode", "/DCTDecode").replace(Regex("/Length \\d+"), "/Length ${j.size}").toByteArray(Charsets.ISO_8859_1) + "stream\n".toByteArray() + j + "\nendstream\nendobj\n".toByteArray()
    }
}
