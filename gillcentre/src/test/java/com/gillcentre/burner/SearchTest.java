package com.gillcentre.burner;

public class SearchTest {
    static int bad;
    static void is(String what, String got, String want) {
        boolean ok = got.equals(want);
        if (!ok) bad++;
        System.out.println((ok ? "ok    " : "FAIL  ") + what + (ok ? "" : "\n   got  " + got + "\n   want " + want));
    }
    @org.junit.Test public void works() {
        Search s = new Search();
        is("empty", s.query(), "");
        s.words = "  bosch   dishwasher "; is("words", s.query(), "bosch dishwasher");
        s.exact = "error \"E24\""; is("exact", s.query(), "bosch dishwasher \"error E24\"");
        s = new Search(); s.any = "ute, pickup truck, van"; is("any", s.query(), "(ute OR \"pickup truck\" OR van)");
        s = new Search(); s.any = "ute"; is("any of one", s.query(), "ute");
        s = new Search(); s.words = "jaguar"; s.without = "car, football club"; is("without", s.query(), "jaguar -car -\"football club\"");
        s.without = "-car football"; is("without, typed with a minus", s.query(), "jaguar -car -football");
        s = new Search(); s.words = "tax"; s.site = "https://www.ATO.gov.au/individuals/?x=1"; is("pasted address", s.query(), "tax site:ato.gov.au/individuals");
        s.site = ".gov.au"; is("whole ending", s.query(), "tax site:gov.au");
        s.site = "reddit.com, ozbargain.com.au"; is("two sites", s.query(), "tax (site:reddit.com OR site:ozbargain.com.au)");
        s.site = ""; s.notSite = "pinterest.com quora.com"; is("not sites", s.query(), "tax -site:pinterest.com -site:quora.com");
        s = new Search(); s.words = "manual"; s.type = "pdf"; s.title = "service manual"; is("title words and type", s.query(), "manual intitle:service intitle:manual filetype:pdf");
        s.title = "service manual,"; is("title phrase", s.query(), "manual intitle:\"service manual\" filetype:pdf");
        s = new Search(); s.address = "forum"; s.site = " , "; is("address, stray comma", s.query(), "inurl:forum");
        s = new Search(); s.any = "C++, C#"; is("symbols survive", s.query(), "(C++ OR C#)");
        is("plain address", s.url("a b&c"), "https://duckduckgo.com/?q=a+b%26c");
        s.when = "w"; s.australia = true; is("week, Australia", s.url("x"), "https://duckduckgo.com/?q=x&df=w&kl=au-en");
        s.google = true; is("the same on Google", s.url("x"), "https://www.google.com/search?q=x&tbs=qdr%3Aw&gl=au&cr=countryAU");
        s.australia = false; s.when = "range"; s.from = "2026-03-09"; s.to = "2025-01-31";
        is("dates the wrong way round", s.url("x"), "https://www.google.com/search?q=x&tbs=cdr%3A1%2Ccd_min%3A1%2F31%2F2025%2Ccd_max%3A3%2F9%2F2026");
        s.google = false; is("dates", s.url("x"), "https://duckduckgo.com/?q=x&df=2025-01-31..2026-03-09");
        s.to = ""; is("half a range is ignored", s.url("x"), "https://duckduckgo.com/?q=x");
        if (bad > 0) throw new AssertionError(bad + " failed");
    }
}
