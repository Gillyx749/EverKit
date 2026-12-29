package com.gillcentre;

import java.nio.charset.*;

public class SrtTest {
    static int bad;
    static void is(String what, Object got, Object want) { boolean ok = got.equals(want); if (!ok) bad++; System.out.println((ok ? "ok    " : "FAIL  ") + what + (ok ? "" : ": got " + got + ", want " + want)); }
    @org.junit.Test public void works() {
        Srt s = new Srt(Srt.decode("\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>Hello</i>\r\nthere\r\n\r\n2\r\n01:00:02,000 --> 01:00:04,000 X1:1\r\n{\\an8}Later\r\n\r\n3\r\n00:00:02,000 --> 00:00:05,000\r\nOverlap".getBytes(StandardCharsets.UTF_8)));
        is("count", s.size(), 3); is("before", s.at(1499), ""); is("start", s.at(1500), "Hello\nthere"); is("overlap", s.at(2500), "Hello\nthere\nOverlap");
        is("end", s.at(3000), "Overlap"); is("hours", s.at(3602000), "Later"); is("old encoding", Srt.decode("caf\u00e9".getBytes(Charset.forName("windows-1252"))), "caf\u00e9");
        is("web version", Srt.vtt("00:00:01,500 --> 00:00:03,000\nA, 1"), "WEBVTT\n\n00:00:01.500 --> 00:00:03.000\nA, 1"); is("rubbish", new Srt("not subtitles").size(), 0);
        if (bad > 0) throw new AssertionError(bad + " failed");
    }
}
