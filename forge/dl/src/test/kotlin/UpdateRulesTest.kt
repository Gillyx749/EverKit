package com.fileforge.dl

import com.fileforge.core.ToolException
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.URL

class UpdateRulesTest {
    @Test fun checksums() { val h = "a".repeat(64)
        assertEquals(h, UpdateRules.sumFor("${"b".repeat(64)}  yt-dlp.exe\n$h  yt-dlp\n", "yt-dlp"))
        assertNull(UpdateRules.sumFor("$h  yt-dlp.exe\n", "yt-dlp")); assertNull(UpdateRules.sumFor("xyz  yt-dlp", "yt-dlp")) }
    @Test fun hosts() {
        assertTrue(UpdateRules.trusted(URL("https://github.com/yt-dlp/yt-dlp/releases")))
        for (bad in listOf("http://github.com/x", "https://github.com.evil.example/x", "https://evil.example/github.com", "https://github.com@evil.example/x")) assertFalse(bad, UpdateRules.trusted(URL(bad))) }
    @Test fun versions() { assertTrue(UpdateRules.compare("2026.12.12", "2026.09.30") > 0); assertTrue(UpdateRules.compare("2026.12.12.231500", "2026.12.12") > 0); assertEquals(0, UpdateRules.compare("2026.1.2", "2026.1.2"))
        assertFalse(UpdateRules.tag.matches("../../x")) }
    @Test fun packageShape() { val f = File.createTempFile("ytd", ""); try {
        f.writeBytes("#!/usr/bin/env python3\nPK".toByteArray() + ByteArray(600_000)); assertTrue(UpdateRules.looksRight(f))
        f.writeBytes("<html>\nPK".toByteArray() + ByteArray(600_000)); assertFalse(UpdateRules.looksRight(f)); f.writeText("#!/x\nPK"); assertFalse(UpdateRules.looksRight(f)) } finally { f.delete() } }
    @Test fun links() { assertEquals("https://a.example/v?x=1", Links.check(" https://a.example/v?x=1 ")); assertEquals("https://a.example/v", Links.find("Look: https://a.example/v."))
        for (bad in listOf("--exec=rm", "file:///etc/passwd", "https://a b", "javascript:1")) assertThrows(ToolException::class.java) { Links.check(bad) } }
}
