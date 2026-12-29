package com.gillcentre;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads .srt subtitles, and turns them into the .vtt kind that web browsers want. */
final class Srt {
    private static final Pattern TIMES = Pattern.compile("(?:(\\d+):)?(\\d\\d):(\\d\\d)[,.](\\d{3})\\s*-->\\s*(?:(\\d+):)?(\\d\\d):(\\d\\d)[,.](\\d{3}).*");
    private final List<long[]> times = new ArrayList<>();
    private final List<String> words = new ArrayList<>();

    static String decode(byte[] raw) {
        boolean wide = raw.length > 1 && ((raw[0] == -1 && raw[1] == -2) || (raw[0] == -2 && raw[1] == -1));
        String s = new String(raw, wide ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
        if (s.indexOf('\uFFFD') >= 0) s = new String(raw, Charset.forName("windows-1252")); // older files
        return s.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
    }

    static String vtt(String srt) {
        return "WEBVTT\n\n" + srt.replaceAll("(\\d\\d:\\d\\d:\\d\\d),(\\d{3})", "$1.$2");
    }

    Srt(String text) {
        long[] at = null;
        StringBuilder say = new StringBuilder();
        for (String line : (text + "\n\n").split("\n", -1)) {
            Matcher m = TIMES.matcher(line.trim());
            if (m.matches()) {
                at = new long[]{ms(m, 1), ms(m, 5)};
                say.setLength(0);
            } else if (line.trim().isEmpty()) {
                if (at != null && say.length() > 0) {
                    times.add(at);
                    words.add(say.toString());
                }
                at = null;
            } else if (at != null) say.append(say.length() == 0 ? "" : "\n").append(line.trim().replaceAll("<[^>]*>|\\{\\\\[^}]*\\}", ""));
        }
    }

    private static long ms(Matcher m, int g) {
        long h = m.group(g) == null ? 0 : Long.parseLong(m.group(g));
        return ((h * 60 + Long.parseLong(m.group(g + 1))) * 60 + Long.parseLong(m.group(g + 2))) * 1000 + Long.parseLong(m.group(g + 3));
    }

    int size() { return words.size(); }

    String at(long ms) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < times.size(); i++) if (ms >= times.get(i)[0] && ms < times.get(i)[1]) s.append(s.length() == 0 ? "" : "\n").append(words.get(i));
        return s.toString();
    }
}
