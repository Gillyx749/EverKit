package com.gillcentre.burner;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Decides what may load: ad blocking, and the "only browse with VPN" switch. Forgotten on close like all else. */
final class Guard {
    /** Change to true to start every session with "only browse with VPN" switched on. */
    static final boolean VPN_ONLY_DEFAULT = false;

    static volatile boolean vpnOn, vpnOnly = VPN_ONLY_DEFAULT;
    private static final Set<String> adsAllowed = ConcurrentHashMap.newKeySet();
    private static Blocklist list;

    private Guard() {}

    static boolean offline() { return vpnOnly && !vpnOn; }

    static boolean adsAllowed(String site) { return site != null && adsAllowed.contains(site); }

    static void setAdsAllowed(String site, boolean allowed) {
        if (allowed) adsAllowed.add(site); else adsAllowed.remove(site);
    }

    private static synchronized Blocklist list(Context c) {
        if (list == null) {
            try { list = new Blocklist(c.getAssets().open("blocklist.bin")); }
            catch (IOException e) { throw new IllegalStateException("Blocklist missing", e); }
        }
        return list;
    }

    /** Called on background threads for everything a page asks for. */
    static boolean isAd(Context c, String site, WebResourceRequest r) {
        if (r.isForMainFrame() || adsAllowed(site)) return false; // never block a page the user opened
        Uri u = r.getUrl();
        String scheme = u.getScheme();
        if (!"https".equals(scheme) && !"http".equals(scheme)) return false;
        Blocklist l = list(c);
        return l.contains(u.getHost()) && !l.contains(site); // a listed site may use its own files
    }

    static WebResourceResponse refusal() {
        return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked", Collections.emptyMap(),
                new ByteArrayInputStream(new byte[0]));
    }
}
