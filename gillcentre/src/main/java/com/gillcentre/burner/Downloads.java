package com.gillcentre.burner;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Downloads live in private app storage and vanish with it, unless the user keeps one. */
final class Downloads {
    enum State { RUNNING, DONE, KEEPING, KEPT, FAILED }

    static final class Item {
        final long id = IDS.incrementAndGet();
        final String name, mime;
        final File file;
        volatile long done, total = -1;
        volatile State state = State.RUNNING;
        volatile boolean cancelled;
        volatile String error = "";

        Item(Context c, String name, String mime) {
            this.name = name;
            this.mime = mime;
            File dir = new File(Wiper.downloads(c), "downloads");
            dir.mkdirs();
            file = new File(dir, Long.toString(id)); // the site's file name never touches the path
        }

        boolean finished() { return state == State.DONE || state == State.KEEPING || state == State.KEPT; }

        void fail(String why) {
            error = why;
            state = State.FAILED;
            file.delete();
        }
    }

    private static final AtomicLong IDS = new AtomicLong();
    static final List<Item> items = new CopyOnWriteArrayList<>();

    private Downloads() {}

    static boolean busy() {
        for (Item d : items) if (d.state == State.RUNNING || d.state == State.KEEPING) return true;
        return false;
    }

    /** Files that would be lost if everything were erased now. */
    static int unsaved() {
        int n = 0;
        for (Item d : items) if (d.state != State.KEPT && d.state != State.FAILED) n++;
        return n;
    }

    static String fileName(String url, String disposition, String mime) {
        String from = url.startsWith("http") ? url : "https://x/download";
        // Android swaps the extension to match the type the server claims, which is often wrong,
        // so trust the site's own name unless it says nothing about the file.
        String n = URLUtil.guessFileName(from, disposition, null);
        boolean typed = mime != null && !mime.isEmpty() && !mime.startsWith("application/octet-stream");
        if (typed && n.matches("(?i).*\\.(bin|php|aspx?|jsp|cgi|html?)")) n = URLUtil.guessFileName(from, disposition, mime);
        n = n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\u202A-\\u202E\\u2066-\\u2069]", "_").replaceAll("^\\.+", "");
        if (n.length() > 100) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 12 ? n.substring(dot) : "";
            n = n.substring(0, 100 - ext.length()) + ext;
        }
        return n.isEmpty() ? "download" : n;
    }

    static String mimeFor(String name, String mime) {
        if (mime != null && !mime.isEmpty() && !mime.equals("application/octet-stream")) return mime.split(";")[0].trim();
        int dot = name.lastIndexOf('.');
        String m = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase());
        return m == null ? "application/octet-stream" : m;
    }

    static Item add(Context c, String name, String mime) {
        Item d = new Item(c.getApplicationContext(), name, mimeFor(name, mime));
        items.add(0, d);
        return d;
    }

    static void fetch(Item d, String url, String userAgent, String referer) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = open(url, userAgent, referer);
                d.total = conn.getContentLengthLong();
                try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(d.file)) {
                    byte[] buf = new byte[64 * 1024];
                    for (int n; (n = in.read(buf)) > 0; ) {
                        if (d.cancelled) throw new IOException("Cancelled");
                        if (Guard.offline()) throw new IOException("Stopped: VPN is off");
                        out.write(buf, 0, n);
                        d.done += n;
                    }
                }
                if (d.total >= 0 && d.done < d.total) throw new IOException("Connection dropped");
                if (d.cancelled) throw new IOException("Cancelled");
                d.state = State.DONE;
            } catch (Exception e) {
                d.fail(e.getMessage() == null ? "Download failed" : e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "download").start();
    }

    /** Follows redirects by hand so each site only ever receives its own cookies. */
    private static HttpURLConnection open(String start, String userAgent, String referer) throws IOException {
        URL url = new URL(start);
        for (int hop = 0; hop < 10; hop++) {
            if (Guard.offline()) throw new IOException("Paused: VPN is off");
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", userAgent);
            c.setRequestProperty("Accept-Encoding", "identity");
            if (referer != null) c.setRequestProperty("Referer", referer);
            String cookies = CookieManager.getInstance().getCookie(url.toString());
            if (cookies != null) c.setRequestProperty("Cookie", cookies);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String next = c.getHeaderField("Location");
                c.disconnect();
                if (next == null) throw new IOException("Bad redirect");
                URL to = new URL(url, next);
                if (!to.getProtocol().equals("https") && !(to.getProtocol().equals("http") && url.getProtocol().equals("http")))
                    throw new IOException("Blocked an insecure redirect");
                url = to;
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("Server said " + code);
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    static void saveDataUrl(Item d, String url) {
        new Thread(() -> {
            try (OutputStream out = new FileOutputStream(d.file)) {
                int comma = url.indexOf(',');
                String head = url.substring(0, comma), body = Uri.decode(url.substring(comma + 1));
                byte[] bytes = head.endsWith(";base64") ? Base64.decode(body, Base64.DEFAULT) : body.getBytes("UTF-8");
                out.write(bytes);
                d.done = d.total = bytes.length;
                d.state = State.DONE;
            } catch (Exception e) {
                d.fail("Could not read this file");
            }
        }, "download").start();
    }

    /** Copies a finished file to the phone's Downloads folder, where it outlives the app. */
    static void keep(Context context, Item d) {
        if (d.state != State.DONE) return;
        d.state = State.KEEPING;
        ContentResolver cr = context.getApplicationContext().getContentResolver();
        new Thread(() -> {
            Uri uri = null;
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, d.name);
                v.put(MediaStore.Downloads.MIME_TYPE, d.mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IOException();
                try (InputStream in = new FileInputStream(d.file); OutputStream out = cr.openOutputStream(uri)) {
                    byte[] buf = new byte[64 * 1024];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(uri, ready, null, null);
                d.state = State.KEPT;
            } catch (Exception e) {
                if (uri != null) try { cr.delete(uri, null, null); } catch (RuntimeException ignored) {}
                d.error = "Could not save. Is storage full?";
                d.state = State.DONE;
            }
        }, "keep").start();
    }

    static void remove(Item d) {
        d.cancelled = true;
        items.remove(d);
        d.file.delete();
    }
}
