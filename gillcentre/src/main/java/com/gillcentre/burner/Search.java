package com.gillcentre.burner;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/** Turns the detailed search form into what a search engine understands. Plain Java, so it can be tested on a PC. */
final class Search {
    String words = "", exact = "", any = "", without = "", site = "", notSite = "", title = "", address = "", type = "";
    String when = "", from = "", to = ""; // when: d, w, m, y, or range with from and to as 2026-12-27
    boolean australia, google;

    private static String clean(String s) { return s.trim().replaceAll("\\s+", " "); }
    private static String[] list(String s) { return clean(s).isEmpty() ? new String[0] : clean(s).split(" ?, ?| "); }
    private static String quote(String s) { return "\"" + clean(s).replace("\"", "") + "\""; }
    /** One word stays as it is. More need quotes to stay together. */
    private static String tie(String s) { return clean(s).contains(" ") ? quote(s) : clean(s).replace("\"", ""); }

    /** Takes a pasted web address down to what site: accepts. */
    static String site(String s) {
        return s.trim().toLowerCase().replaceFirst("^[a-z]+://", "").replaceFirst("^www\\.", "").replaceFirst("[?#].*$", "").replaceFirst("/+$", "").replaceFirst("^\\*?\\.", "");
    }

    /** Splits "one, two words, three" at commas if there are any, otherwise at spaces. */
    private static String[] items(String s) { return s.contains(",") ? clean(s).split(" ?, ?") : list(s); }

    private static void add(StringBuilder q, String s) { if (!s.isEmpty()) q.append(q.length() == 0 ? "" : " ").append(s); }

    private static String either(String[] all) {
        return all.length == 0 ? "" : all.length == 1 ? all[0] : "(" + String.join(" OR ", all) + ")";
    }

    String query() {
        StringBuilder q = new StringBuilder();
        add(q, clean(words));
        if (!clean(exact).isEmpty()) add(q, quote(exact));
        String[] a = filled(items(any));
        for (int i = 0; i < a.length; i++) a[i] = tie(a[i]);
        add(q, either(a));
        for (String w : filled(items(without))) add(q, "-" + tie(w.replaceFirst("^-+", "")));
        for (String w : filled(items(title))) add(q, "intitle:" + tie(w));
        for (String w : filled(items(address))) add(q, "inurl:" + tie(w));
        String[] s = filled(list(site));
        for (int i = 0; i < s.length; i++) s[i] = "site:" + site(s[i]);
        add(q, either(s));
        for (String w : filled(list(notSite))) add(q, "-site:" + site(w));
        if (!type.isEmpty()) add(q, "filetype:" + type);
        return q.toString();
    }

    private static String[] filled(String[] all) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String s : all) if (!s.trim().isEmpty() && !site(s).isEmpty()) out.add(s.trim());
        return out.toArray(new String[0]);
    }

    private static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new AssertionError(e); }
    }

    private static String us(String day) { return Integer.parseInt(day.substring(5, 7)) + "/" + Integer.parseInt(day.substring(8, 10)) + "/" + day.substring(0, 4); }

    /** The page to open for a query, which may have been edited by hand. */
    String url(String query) {
        boolean range = when.equals("range") && !from.isEmpty() && !to.isEmpty();
        String a = from, b = to;
        if (range && a.compareTo(b) > 0) { a = to; b = from; }
        if (google) {
            String tbs = range ? "cdr:1,cd_min:" + us(a) + ",cd_max:" + us(b) : when.matches("[dwmy]") ? "qdr:" + when : "";
            return "https://www.google.com/search?q=" + encode(query) + (tbs.isEmpty() ? "" : "&tbs=" + encode(tbs)) + (australia ? "&gl=au&cr=countryAU" : "");
        }
        String df = range ? a + ".." + b : when.matches("[dwmy]") ? when : "";
        return "https://duckduckgo.com/?q=" + encode(query) + (df.isEmpty() ? "" : "&df=" + df) + (australia ? "&kl=au-en" : "");
    }
}
