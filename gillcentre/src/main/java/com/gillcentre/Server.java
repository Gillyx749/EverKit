package com.gillcentre;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A small web server for the phone's shared storage. Everything but the page itself needs the PIN.
 * It can read files and add new ones, but never replaces or deletes any.
 */
final class Server {
    private static final class Refused extends IOException {
        final int code;

        Refused(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private final Context context;
    private final ServerSocket listener;
    private final String pin, token;
    private final File root;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 32, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private int wrongPins;
    private long lockedUntil;

    Server(Context context, InetAddress address, int port, String pin) throws IOException {
        this.context = context;
        this.pin = pin;
        root = Environment.getExternalStorageDirectory().getCanonicalFile();
        SharedPreferences prefs = context.getSharedPreferences("server", Context.MODE_PRIVATE);
        String saved = prefs.getString("token", null);
        if (saved == null) {
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            StringBuilder hex = new StringBuilder();
            for (byte b : random) hex.append(String.format("%02x", b));
            saved = hex.toString();
            prefs.edit().putString("token", saved).apply();
        }
        token = saved;
        listener = new ServerSocket(port, 50, address);
        new Thread(this::accept, "server").start();
    }

    void close() {
        try {
            listener.close();
        } catch (IOException e) {
            Log.w("EverKit", "Closing the server", e);
        }
        workers.shutdownNow();
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                try {
                    workers.execute(() -> serve(socket));
                } catch (RejectedExecutionException busy) {
                    socket.close();
                }
            } catch (IOException e) {
                if (!listener.isClosed()) Log.w("EverKit", "Connection failed", e);
            }
        }
    }

    private void serve(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 65536);
            OutputStream out = s.getOutputStream();
            String[] first = line(in).split(" ");
            if (first.length < 3) return;
            Map<String, String> headers = new HashMap<>();
            for (int i = 0; ; i++) {
                String h = line(in);
                if (h.isEmpty()) break;
                if (i > 100) return;
                int colon = h.indexOf(':');
                if (colon > 0) headers.put(h.substring(0, colon).toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
            }
            try {
                route(first[0], first[1], headers, in, out);
            } catch (Refused e) {
                json(out, e.code, new JSONObject().put("error", e.getMessage()));
            } catch (JSONException | IllegalArgumentException e) {
                json(out, 400, new JSONObject().put("error", "Bad request"));
            }
        } catch (IOException | JSONException e) {
            // The other side hung up, which players do all the time while seeking.
        } catch (RuntimeException e) {
            Log.e("EverKit", "Request failed", e);
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) throw new EOFException();
            if (b.size() > 8192) throw new IOException("Line too long");
            if (c != '\r') b.write(c);
        }
        return b.toString("UTF-8");
    }

    private void route(String method, String target, Map<String, String> headers, InputStream in, OutputStream out) throws IOException, JSONException {
        int q = target.indexOf('?');
        String path = q < 0 ? target : target.substring(0, q);
        Map<String, String> query = new HashMap<>();
        if (q >= 0) for (String part : target.substring(q + 1).split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0) query.put(part.substring(0, eq), URLDecoder.decode(part.substring(eq + 1), "UTF-8"));
        }
        boolean get = method.equals("GET") || method.equals("HEAD");
        if (get && path.equals("/")) {
            page(out);
            return;
        }
        if (method.equals("POST") && path.equals("/login")) {
            login(body(headers, in), out);
            return;
        }
        if (!signedIn(headers.get("cookie"))) throw new Refused(401, "Enter the PIN");

        if (get && path.equals("/api/list")) list(query.get("path"), out);
        else if (get && path.equals("/api/media")) media("music".equals(query.get("kind")), out);
        else if (get && path.equals("/thumb")) thumbnail(query.get("id"), out);
        else if (get && path.equals("/api/status")) status(out);
        else if (get && path.equals("/api/subs")) {
            JSONArray found = new JSONArray();
            for (File f : Subs.find(file(query.get("path")))) found.put(new JSONObject().put("name", f.getName()).put("path", relative(f)));
            json(out, 200, new JSONObject().put("subs", found));
        } else if (get && path.equals("/subs")) subtitles(file(query.get("path")), out);
        else if (get && path.equals("/file")) send(file(query.get("path")), headers.get("range"), query.containsKey("save"), method.equals("HEAD"), out);
        else if (method.equals("PUT") && path.equals("/upload")) upload(query.get("path"), query.get("name"), headers, in, out);
        else throw new Refused(404, "Not found");
    }

    // ---- Signing in

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private boolean signedIn(String cookies) {
        if (cookies != null) for (String c : cookies.split(";\\s*")) if (c.startsWith("centre=") && same(c.substring(7), token)) return true;
        return false;
    }

    private void login(JSONObject body, OutputStream out) throws IOException, JSONException {
        synchronized (this) {
            long now = SystemClock.elapsedRealtime();
            if (now < lockedUntil) throw new Refused(429, "Too many tries. Wait a minute.");
            if (!same(body.optString("pin"), pin)) {
                if (++wrongPins >= 5) {
                    wrongPins = 0;
                    lockedUntil = now + 60000;
                }
                throw new Refused(401, "That PIN isn't right");
            }
            wrongPins = 0;
        }
        byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);
        head(out, 200, "application/json", ok.length, "Set-Cookie: centre=" + token + "; HttpOnly; SameSite=Strict; Path=/; Max-Age=31536000");
        out.write(ok);
    }

    // ---- Files

    /** Finds a file in shared storage, refusing anything that leads outside it. */
    private File file(String path) throws IOException {
        File f = new File(root, path == null ? "" : path).getCanonicalFile();
        if (!f.equals(root) && !f.getPath().startsWith(root.getPath() + "/")) throw new Refused(403, "Not allowed");
        if (hidden(f)) throw new Refused(403, "The EverKit vault is not shared");
        if (!f.exists()) throw new Refused(404, "Not found");
        return f;
    }

    /** The vault is never shared: its notes and budget are not for everyone who has the PIN. */
    static void hide(Context c, File folder) {
        c.getSharedPreferences("server", Context.MODE_PRIVATE).edit().putString("vault", folder == null ? "" : folder.getPath()).commit();
    }

    /** The open vault, and any other vault, such as one restored from a backup. */
    private boolean hidden(File f) {
        if (within(f, context.getSharedPreferences("server", Context.MODE_PRIVATE).getString("vault", ""))) return true;
        for (File at = f; at != null && !at.equals(root); at = at.getParentFile()) if (new File(at, "everkit-vault.json").exists()) return true;
        return false;
    }

    /** The phone's storage pays no attention to capital letters, so neither does this. */
    static boolean within(File f, String folder) {
        return !folder.isEmpty() && (f.getPath().toLowerCase(Locale.ROOT) + "/").startsWith(folder.toLowerCase(Locale.ROOT) + "/");
    }

    private String relative(File f) {
        return f.equals(root) ? "" : f.getPath().substring(root.getPath().length() + 1);
    }

    private void list(String path, OutputStream out) throws IOException, JSONException {
        File folder = file(path);
        File[] files = folder.listFiles();
        if (files == null) throw new Refused(403, "Android doesn't allow that folder");
        Arrays.sort(files, (a, b) -> a.isDirectory() != b.isDirectory() ? (a.isDirectory() ? -1 : 1) : a.getName().compareToIgnoreCase(b.getName()));
        JSONArray items = new JSONArray();
        for (File f : files) {
            if (f.getName().startsWith(".") || hidden(f)) continue;
            items.put(new JSONObject().put("name", f.getName()).put("dir", f.isDirectory()).put("size", f.length()));
        }
        json(out, 200, new JSONObject().put("path", relative(folder)).put("items", items));
    }

    private static String type(String name) {
        switch (name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "mp4": case "m4v": return "video/mp4";
            case "mkv": return "video/x-matroska";
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "flac": return "audio/flac";
            case "wav": return "audio/wav";
            case "ogg": return "audio/ogg";
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            default: return null; // anything else is only ever downloaded, never opened as a page
        }
    }

    private void send(File f, String range, boolean save, boolean headOnly, OutputStream out) throws IOException {
        if (!f.isFile()) throw new Refused(404, "Not found");
        long size = f.length(), from = 0, to = size - 1;
        boolean part = false;
        if (range != null && range.matches("bytes=(\\d+-\\d*|-\\d+)")) {
            String[] ends = range.substring(6).split("-", -1);
            if (ends[0].isEmpty()) from = Math.max(0, size - Long.parseLong(ends[1]));
            else {
                from = Long.parseLong(ends[0]);
                if (!ends[1].isEmpty()) to = Math.min(to, Long.parseLong(ends[1]));
            }
            if (from > to) {
                head(out, 416, "text/plain", 0, "Content-Range: bytes */" + size);
                return;
            }
            part = true;
        }
        String type = type(f.getName());
        String name = "filename*=UTF-8''" + URLEncoder.encode(f.getName(), "UTF-8").replace("+", "%20");
        try (RandomAccessFile file = new RandomAccessFile(f, "r")) {
            file.seek(from);
            head(out, part ? 206 : 200, type == null ? "application/octet-stream" : type, to - from + 1, "Accept-Ranges: bytes",
                    "Content-Disposition: " + (save || type == null ? "attachment; " : "inline; ") + name,
                    part ? "Content-Range: bytes " + from + "-" + to + "/" + size : null);
            if (headOnly) return;
            byte[] buffer = new byte[262144];
            for (long left = to - from + 1; left > 0; ) {
                int n = file.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (n < 0) return;
                out.write(buffer, 0, n);
                left -= n;
            }
        } catch (FileNotFoundException e) {
            throw new Refused(403, "Can't open that file");
        }
    }

    /** Browsers want .vtt, which is nearly the same thing. */
    private void subtitles(File f, OutputStream out) throws IOException {
        if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".srt") || f.length() > 5000000) throw new Refused(404, "Not found");
        byte[] vtt = Srt.vtt(Srt.decode(Files.readAllBytes(f.toPath()))).getBytes(StandardCharsets.UTF_8);
        head(out, 200, "text/vtt; charset=utf-8", vtt.length);
        out.write(vtt);
    }

    private void media(boolean music, OutputStream out) throws IOException, JSONException {
        JSONArray items = new JSONArray();
        for (Media.Item i : music ? Media.music(context) : Media.videos(context)) {
            if (!i.path.startsWith(root.getPath() + "/") || hidden(new File(i.path))) continue;
            items.put(new JSONObject().put("id", ContentUris.parseId(i.uri)).put("name", i.title).put("artist", i.artist).put("album", i.album).put("folder", i.folder)
                    .put("path", i.path.substring(root.getPath().length() + 1)).put("ms", i.ms).put("size", i.size));
        }
        json(out, 200, new JSONObject().put("items", items));
    }

    private void thumbnail(String id, OutputStream out) throws IOException {
        if (id == null || !id.matches("\\d{1,18}")) throw new Refused(404, "Not found");
        Uri video = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id));
        try (Cursor q = context.getContentResolver().query(video, new String[]{"_data"}, null, null, null)) {
            if (q == null || !q.moveToFirst() || q.getString(0) == null || hidden(new File(q.getString(0)))) throw new Refused(404, "No picture");
        }
        Bitmap b;
        try {
            b = context.getContentResolver().loadThumbnail(video, new Size(320, 180), null);
        } catch (IOException e) {
            throw new Refused(404, "No picture");
        }
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
        head(out, 200, "image/jpeg", jpeg.size());
        jpeg.writeTo(out);
    }

    private void upload(String path, String name, Map<String, String> headers, InputStream in, OutputStream out) throws IOException, JSONException {
        File folder = file(path);
        if (!folder.isDirectory()) throw new Refused(404, "Not found");
        if (name == null || name.isEmpty() || name.startsWith(".") || name.matches("(?s).*[/\\\\\\x00-\\x1f].*")) throw new Refused(400, "That file name won't work");
        long size = Long.parseLong(headers.getOrDefault("content-length", "-1"));
        if (size < 0) throw new Refused(411, "Unknown size");
        if (size > folder.getUsableSpace() - 1000000000L) throw new Refused(507, "Not enough space on the phone");
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, end = dot > 0 ? name.substring(dot) : "";
        File temp = File.createTempFile("upload", ".part", context.getExternalCacheDir());
        try {
            try (OutputStream file = new FileOutputStream(temp)) {
                byte[] buffer = new byte[262144];
                for (long left = size; left > 0; ) {
                    int n = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                    if (n < 0) throw new EOFException();
                    file.write(buffer, 0, n);
                    left -= n;
                }
            }
            File target;
            synchronized (this) {
                target = new File(folder, name);
                for (int i = 2; target.exists(); i++) target = new File(folder, base + " (" + i + ")" + end);
                Files.move(temp.toPath(), target.toPath()); // fails rather than replacing anything
            }
            MediaScannerConnection.scanFile(context, new String[]{target.getPath()}, null, null);
            json(out, 200, new JSONObject().put("name", target.getName()));
        } finally {
            temp.delete();
        }
    }

    // ---- Everything else

    private void status(OutputStream out) throws IOException, JSONException {
        Intent b = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        StatFs disk = new StatFs(Environment.getDataDirectory().getPath());
        json(out, 200, new JSONObject().put("battery", b == null ? 0 : b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)))
                .put("charging", b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                .put("temp", b == null ? 0 : b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0).put("free", disk.getAvailableBytes()).put("total", disk.getTotalBytes()));
    }

    private void page(OutputStream out) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (InputStream in = context.getAssets().open("share.html")) {
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0; ) b.write(buffer, 0, n);
        }
        head(out, 200, "text/html; charset=utf-8", b.size());
        b.writeTo(out);
    }

    private static JSONObject body(Map<String, String> headers, InputStream in) throws IOException, JSONException {
        int size = Integer.parseInt(headers.getOrDefault("content-length", "0"));
        if (size < 0 || size > 65536) throw new Refused(413, "Too big");
        byte[] b = new byte[size];
        for (int at = 0; at < size; ) {
            int n = in.read(b, at, size - at);
            if (n < 0) throw new EOFException();
            at += n;
        }
        return new JSONObject(new String(b, StandardCharsets.UTF_8));
    }

    private static void json(OutputStream out, int code, JSONObject body) throws IOException {
        byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
        head(out, code, "application/json; charset=utf-8", b.length);
        out.write(b);
    }

    private static void head(OutputStream out, int code, String type, long length, String... more) throws IOException {
        StringBuilder h = new StringBuilder("HTTP/1.1 " + code + " Reply\r\nContent-Type: " + type + "\r\nContent-Length: " + length
                + "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n");
        for (String m : more) if (m != null) h.append(m).append("\r\n");
        out.write(h.append("\r\n").toString().getBytes(StandardCharsets.UTF_8));
    }
}