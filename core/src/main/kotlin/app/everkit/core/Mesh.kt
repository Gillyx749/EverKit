package app.everkit.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The shape in a 3D printing file: corners as x, y, z, and three corner numbers for each triangle. Sizes are in millimetres. */
class Mesh(val corners: FloatArray, val faces: IntArray) {
    val triangles get() = faces.size / 3
    /** Width, depth and height. */
    val size: List<Double> get() = (0..2).map { a -> var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE; for (i in faces) { val v = corners[i * 3 + a]; if (v < lo) lo = v; if (v > hi) hi = v }; (hi - lo).toDouble() }
    fun scaled(by: Double) = Mesh(FloatArray(corners.size) { (corners[it] * by).toFloat() }, faces)

    fun write(type: Type): ByteArray = when (type) { Type.STL -> stl(); Type.OBJ -> obj(); Type.THREE_MF -> threeMf() }
    private fun stl(): ByteArray {
        val b = ByteBuffer.allocate(84 + triangles * 50).order(ByteOrder.LITTLE_ENDIAN); b.put("Made by EverKit, sizes in mm".toByteArray()); b.position(80); b.putInt(triangles)
        for (t in 0 until triangles) {
            val p = Array(3) { c -> FloatArray(3) { corners[faces[t * 3 + c] * 3 + it] } }; val u = FloatArray(3) { p[1][it] - p[0][it] }; val v = FloatArray(3) { p[2][it] - p[0][it] }
            val n = floatArrayOf(u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]); val l = kotlin.math.sqrt(n.sumOf { it.toDouble() * it }).toFloat()
            n.forEach { b.putFloat(if (l > 0) it / l else 0f) }; p.forEach { q -> q.forEach(b::putFloat) }; b.putShort(0)
        }
        return b.array()
    }
    private fun obj() = buildString { append("# Made by EverKit, sizes in mm\n"); for (i in corners.indices step 3) append("v ${corners[i]} ${corners[i + 1]} ${corners[i + 2]}\n"); for (i in faces.indices step 3) append("f ${faces[i] + 1} ${faces[i + 1] + 1} ${faces[i + 2] + 1}\n") }.toByteArray()
    private fun threeMf(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>""")
            put(MODEL, buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources><object id="1" type="model"><mesh><vertices>""")
                for (i in corners.indices step 3) append("<vertex x=\"${corners[i]}\" y=\"${corners[i + 1]}\" z=\"${corners[i + 2]}\"/>")
                append("</vertices><triangles>"); for (i in faces.indices step 3) append("<triangle v1=\"${faces[i]}\" v2=\"${faces[i + 1]}\" v3=\"${faces[i + 2]}\"/>")
                append("""</triangles></mesh></object></resources><build><item objectid="1"/></build></model>""")
            })
        }
        return out.toByteArray()
    }

    enum class Type(val label: String, val ending: String) { STL("STL", "stl"), OBJ("OBJ", "obj"), THREE_MF("3MF", "3mf") }

    /** Joins corners that are the same, and leaves out triangles with no area because two corners are one. */
    private class Maker {
        private var xyz = FloatArray(3000); private var n = 0; private var f = IntArray(3000); private var m = 0; private val seen = HashMap<Triple<Float, Float, Float>, Int>()
        fun corner(x: Float, y: Float, z: Float): Int {
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) throw InputError("This file has a corner with no real position, so it is damaged.")
            return seen.getOrPut(Triple(x + 0f, y + 0f, z + 0f)) { if (n * 3 == xyz.size) xyz = xyz.copyOf(n * 6); xyz[n * 3] = x; xyz[n * 3 + 1] = y; xyz[n * 3 + 2] = z; n++ }
        }
        fun face(a: Int, b: Int, c: Int) { if (a == b || b == c || a == c) return; if (m + 3 > f.size) f = f.copyOf(f.size * 2); if (m / 3 >= MOST) throw InputError("This shape has over ${MOST / 1_000_000} million triangles, which is too many for this page."); f[m++] = a; f[m++] = b; f[m++] = c }
        fun done(): Mesh { if (m == 0) throw InputError("There is no shape in this file."); return Mesh(xyz.copyOf(n * 3), f.copyOf(m)) }
    }

    companion object {
        private const val MODEL = "3D/3dmodel.model"; private const val MOST = 1_000_000
        const val LARGEST = 100_000_000L

        fun read(b: ByteArray): Mesh = try {
            when {
                b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() -> readThreeMf(b)
                b.size >= 84 && ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(80).let { it > 0 && it * 50L + 84 == b.size.toLong() } -> readStl(b)
                else -> { val s = b.decodeToString(); if (s.trimStart().startsWith("solid") && "facet" in s) readText(s) else if (Regex("(?m)^\\s*v\\s").containsMatchIn(s)) readObj(s) else throw InputError("This is not an STL, OBJ or 3MF file.") }
            }
        } catch (e: NumberFormatException) { throw InputError("A number in this file cannot be read, so it is damaged.") } catch (e: IndexOutOfBoundsException) { throw InputError("This file is damaged or cut short.") }

        private fun readStl(b: ByteArray): Mesh { val d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); val n = d.getInt(80); val m = Maker(); for (t in 0 until n) { d.position(84 + t * 50 + 12); val c = IntArray(3) { m.corner(d.getFloat(), d.getFloat(), d.getFloat()) }; m.face(c[0], c[1], c[2]) }; return m.done() }
        private fun readText(s: String): Mesh { val m = Maker(); val c = ArrayList<Int>(3); for (l in s.lineSequence()) { val w = l.trim(); if (w.startsWith("vertex")) { val p = w.split(Regex("\\s+")); c += m.corner(p[1].toFloat(), p[2].toFloat(), p[3].toFloat()) } else if (w.startsWith("endloop")) { m.face(c[0], c[1], c[2]); c.clear() } }; return m.done() }
        private fun readObj(s: String): Mesh {
            val m = Maker(); val v = ArrayList<Int>()
            for (l in s.lineSequence()) { val p = l.trim().split(Regex("\\s+"))
                when (p[0]) { "v" -> v += m.corner(p[1].toFloat(), p[2].toFloat(), p[3].toFloat())
                    // Faces with more than three corners are cut into triangles. A number below zero counts back from the latest corner.
                    "f" -> { val c = p.drop(1).map { it.substringBefore('/').toInt().let { i -> v[if (i < 0) v.size + i else i - 1] } }; for (i in 1 until c.size - 1) m.face(c[0], c[i], c[i + 1]) } } }
            return m.done()
        }

        private class Part { val xyz = ArrayList<Float>(); val tri = ArrayList<Int>(); val uses = ArrayList<Pair<String, FloatArray>>() }
        private val SAME = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
        private fun readThreeMf(b: ByteArray): Mesh {
            var model: ByteArray? = null
            ZipInputStream(ByteArrayInputStream(b)).use { z -> while (model == null) { val e = z.nextEntry ?: break; if (e.name.trimStart('/').equals(MODEL, true)) { val o = ByteArrayOutputStream(); val buf = ByteArray(65536); while (true) { val n = z.read(buf); if (n < 0) break; o.write(buf, 0, n); if (o.size() > LARGEST) throw InputError("This shape is too large for this page.") }; model = o.toByteArray() } } }
            val x = model ?: throw InputError("There is no 3D model in this file."); if ("<!DOCTYPE" in String(x, 0, minOf(x.size, 4000), Charsets.ISO_8859_1)) throw InputError("This is not an ordinary 3MF file.")
            val parts = HashMap<String, Part>(); val build = ArrayList<Pair<String, FloatArray>>(); var unit = 1f; var now = Part(); var elsewhere = false
            val h = object : DefaultHandler() {
                override fun startElement(u: String?, l: String?, q: String?, a: Attributes) {
                    fun move() = a.getValue("transform")?.trim()?.split(Regex("\\s+"))?.map { it.toFloat() }?.toFloatArray()?.also { if (it.size != 12) throw InputError("A position in this file is damaged.") } ?: SAME
                    fun use() { if ((0 until a.length).any { a.getQName(it).endsWith(":path") }) elsewhere = true }
                    when ((l?.ifEmpty { null } ?: q.orEmpty()).substringAfterLast(':')) {
                        "model" -> unit = when (a.getValue("unit")) { "micron" -> .001f; "centimeter" -> 10f; "inch" -> 25.4f; "foot" -> 304.8f; "meter" -> 1000f; else -> 1f }
                        "object" -> { now = Part(); parts[a.getValue("id").orEmpty()] = now }
                        "vertex" -> for (k in listOf("x", "y", "z")) now.xyz += a.getValue(k).toFloat()
                        "triangle" -> for (k in listOf("v1", "v2", "v3")) now.tri += a.getValue(k).toInt()
                        "component" -> { use(); now.uses += a.getValue("objectid").orEmpty() to move() }
                        "item" -> { use(); build += a.getValue("objectid").orEmpty() to move() }
                    }
                }
                override fun resolveEntity(p: String?, s: String?) = InputSource(java.io.StringReader(""))
            }
            try { javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().parse(ByteArrayInputStream(x), h) } catch (e: org.xml.sax.SAXException) { (e.exception as? InputError)?.let { throw it }; throw InputError("The model in this file is damaged.") } catch (e: NullPointerException) { throw InputError("The model in this file is damaged.") }
            if (elsewhere) throw InputError("This 3MF keeps its shapes in several files, as some slicers do. Export it as STL from the slicer instead.")
            val m = Maker()
            fun add(id: String, moves: List<FloatArray>) {
                if (moves.size > 16) throw InputError("The parts in this file go in a circle."); val p = parts[id] ?: throw InputError("A part of this shape is missing from the file.")
                val c = IntArray(p.xyz.size / 3) { i -> var x0 = p.xyz[i * 3]; var y0 = p.xyz[i * 3 + 1]; var z0 = p.xyz[i * 3 + 2]
                    for (t in moves) { val x1 = x0 * t[0] + y0 * t[3] + z0 * t[6] + t[9]; val y1 = x0 * t[1] + y0 * t[4] + z0 * t[7] + t[10]; z0 = x0 * t[2] + y0 * t[5] + z0 * t[8] + t[11]; x0 = x1; y0 = y1 }
                    m.corner(x0 * unit, y0 * unit, z0 * unit) }
                for (i in p.tri.indices step 3) m.face(c[p.tri[i]], c[p.tri[i + 1]], c[p.tri[i + 2]])
                for ((o, t) in p.uses) add(o, listOf(t) + moves)
            }
            build.forEach { (id, t) -> add(id, listOf(t)) }; return m.done()
        }
    }
}
