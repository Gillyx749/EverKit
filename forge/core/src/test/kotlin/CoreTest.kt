package com.fileforge.core

import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun pageSpec() {
        assertEquals(listOf(0, 1, 2, 6), PageSpec.parse("1-3, 7", 9))
        assertEquals(listOf(7, 8), PageSpec.parse("8-", 9))
        assertEquals(listOf(0, 1), PageSpec.parse("-2", 9))
        assertEquals(listOf(2, 1, 0), PageSpec.parse("3-1", 3))
        assertEquals(3, PageSpec.parse("", 3).size)
        assertNotNull(PageSpec.syntaxError("1,,2"))
        assertNotNull(PageSpec.syntaxError("a-b"))
        assertThrows(ToolException::class.java) { PageSpec.parse("4", 3) }
        assertThrows(ToolException::class.java) { PageSpec.parse("0", 3) }
    }
    @Test fun timeRange() {
        assertEquals(TimeRange(10.0, 85.5), TimeRange.parse("0:10-1:25.5"))
        assertEquals(TimeRange(5.0, null), TimeRange.parse("5-"))
        assertEquals(3661.0, TimeRange.seconds("1:01:01"), 0.0)
        for (bad in listOf("10-5", "x-3", "5", "NaN-3")) assertThrows(ToolException::class.java) { TimeRange.parse(bad) }
    }
    @Test fun names() {
        assertEquals("etc_passwd", Names.safe("../etc/passwd").trimStart('_', '.'))
        assertFalse(Names.safe("a/b\\c:d").contains(Regex("[/\\\\:]")))
        assertEquals("file", Names.safe(".."))
        assertEquals("gz", Names.ext("a.tar.GZ"))
    }
    @Test fun regions() {
        val r = Region(2, .1f, .2f, .3f, .4f)
        assertEquals(listOf(r, r), Region.parse("$r|$r"))
        assertTrue(runCatching { Region.parse("1;0;0;2;1") }.isFailure)
    }
    @Test fun params() {
        val n = NumP("n", "N", "5", 1.0, 10.0)
        assertNull(n.check("10")); assertNotNull(n.check("11")); assertNotNull(n.check("NaN")); assertNotNull(n.check("1;rm"))
    }
}
