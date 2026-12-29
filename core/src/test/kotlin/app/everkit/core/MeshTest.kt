package app.everkit.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.*

class MeshTest {
    private val box = """v 0 0 0
v 20 0 0
v 20 10 0
v 0 10 0
v 0 0 5
v 20 0 5
v 20 10 5
v 0 10 5
f 4 3 2 1
f 5/1/1 6/2/1 7/3/1 8/4/1
f 1 2 6 5
f 2 3 7 6
f 3 4 8 7
f -8 -4 -1 -5
""".toByteArray()
    private fun check(m: Mesh, by: Double = 1.0) { assertEquals(12, m.triangles); assertEquals(24, m.corners.size); m.size.zip(listOf(20.0, 10.0, 5.0)).forEach { (a, b) -> assertEquals(b * by, a, 1e-3) } }
    /** From the signed volume, so a triangle turned inside out would show. */
    private fun volume(m: Mesh): Double { var v = 0.0; for (t in m.faces.toList().chunked(3)) { val (a, b, c) = t.map { i -> List(3) { m.corners[i * 3 + it].toDouble() } }; v += (a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])) / 6 }; return v }

    @Test fun `a box keeps its size and sides through every kind of file`() {
        val m = Mesh.read(box); check(m); assertEquals(1000.0, volume(m), 1e-6)
        for (a in Mesh.Type.entries) for (b in Mesh.Type.entries) { val x = Mesh.read(Mesh.read(m.write(a)).write(b)); check(x); assertEquals("$a $b", 1000.0, volume(x), 1e-3) }
        check(Mesh.read(m.scaled(25.4).write(Mesh.Type.STL)), 25.4)
        check(Mesh.read(("solid x\n" + m.faces.toList().chunked(3).joinToString("") { t -> "facet normal 0 0 0\nouter loop\n" + t.joinToString("") { i -> "vertex ${m.corners[i * 3]} ${m.corners[i * 3 + 1]} ${m.corners[i * 3 + 2]}\n" } + "endloop\nendfacet\n" } + "endsolid").toByteArray()))
    }
    private fun zip(model: String) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { it.putNextEntry(ZipEntry("3D/3dmodel.model")); it.write(model.toByteArray()) } }.toByteArray()
    private val tri = "<object id=\"1\"><mesh><vertices><vertex x=\"0\" y=\"0\" z=\"0\"/><vertex x=\"1\" y=\"0\" z=\"0\"/><vertex x=\"0\" y=\"2\" z=\"0\"/></vertices><triangles><triangle v1=\"0\" v2=\"1\" v3=\"2\"/></triangles></mesh></object>"
    @Test fun `parts, positions and units in a 3MF are followed`() {
        val m = Mesh.read(zip("<model unit=\"inch\"><resources>$tri<object id=\"2\"><components><component objectid=\"1\"/><component objectid=\"1\" transform=\"1 0 0 0 1 0 0 0 1 9 0 0\"/></components></object></resources><build><item objectid=\"2\" transform=\"2 0 0 0 1 0 0 0 1 0 0 3\"/></build></model>"))
        assertEquals(2, m.triangles); assertEquals(20 * 25.4, m.size[0], 1e-3); assertEquals(2 * 25.4, m.size[1], 1e-3); assertEquals(3 * 25.4f, m.corners[2], 1e-3f)
    }
    @Test fun `damaged and strange files are refused with a reason`() {
        val stl = Mesh.read(box).write(Mesh.Type.STL)
        for (b in listOf(ByteArray(0), "hello".toByteArray(), stl.copyOf(300), "v 0 0 0\nf 1 2 3".toByteArray(), "v 0 x 0\nf 1 1 1".toByteArray(), "v 0 0 0".toByteArray(), "PKxxxxxx".toByteArray(), zip("<model><"), zip("<!DOCTYPE a><model/>"), zip("<model><object id=\"1\"><mesh><vertices><vertex x=\"0\"/></vertices></mesh></object></model>"),
            zip("<model><object id=\"1\"><components><component objectid=\"1\"/></components></object><build><item objectid=\"1\"/></build></model>"), zip("<model xmlns:p=\"p\"><object id=\"1\"><components><component p:path=\"/x\" objectid=\"1\"/></components></object><build><item objectid=\"1\"/></build></model>")))
            assertThrows(InputError::class.java) { Mesh.read(b) }
    }
}
