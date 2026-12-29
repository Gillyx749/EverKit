package com.gillcentre;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Runs the llama.cpp engine as a separate process and talks to it. It listens only on this phone,
 * behind a random key, and is started with its own network features turned off.
 */
final class Ai {
    interface Reply {
        /** Called with each new piece of text. Return false to stop. */
        boolean piece(String text);
    }

    private static final int CONTEXT = 4096;
    private static final long KEEP_LOADED_MILLIS = 10 * 60 * 1000;
    private static Ai instance;

    static synchronized Ai get(Context c) {
        if (instance == null) instance = new Ai(c.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable unload = () -> new Thread(this::stop).start();
    private volatile Process process;
    private volatile boolean awake;
    private int port;
    private String key;
    private File loaded;

    private Ai(Context context) {
        this.context = context;
    }

    void keepLoaded() {
        handler.removeCallbacks(unload);
    }

    /** Whether a model is in memory and ready to answer. */
    boolean loaded() { Process p = process; return awake && p != null && p.isAlive(); }

    void unloadLater() {
        handler.removeCallbacks(unload);
        handler.postDelayed(unload, KEEP_LOADED_MILLIS);
    }

    /** Not synchronized, so it can interrupt a model that's still loading. */
    void stop() {
        Process p = process;
        process = null;
        awake = false;
        if (p != null) p.destroy();
    }

    /** Starts the engine if needed and waits until the model is loaded. */
    synchronized void ready() throws IOException, InterruptedException {
        File model = Models.chosen(context);
        if (model == null) throw new IOException("No AI model yet. See the Models tab.");
        if (process != null && process.isAlive() && model.equals(loaded)) return;
        if (!fastEnough()) throw new IOException("The AI engine needs a newer processor than this phone has.");
        stop();
        loaded = model;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = free.getLocalPort();
        }
        key = UUID.randomUUID().toString();
        String libs = context.getApplicationInfo().nativeLibraryDir;
        ProcessBuilder builder = new ProcessBuilder(libs + "/libllama-server.so", "-m", model.getPath(),
                "--host", "127.0.0.1", "--port", String.valueOf(port), "--offline", "--no-ui", "--no-slots",
                "-c", String.valueOf(CONTEXT), "-np", "1", "--cache-ram", "0", "--reasoning", "off", 
                // Measured on the S10: its two fastest cores write quickest, and four read quickest.
                "-t", "2", "-C", "0xC0", "--cpu-strict", "1", "-tb", "4", "-Cb", "0xF0", "--cpu-strict-batch", "1");
        builder.environment().put("LD_LIBRARY_PATH", libs);
        builder.environment().put("LLAMA_API_KEY", key);
        builder.environment().put("HOME", context.getCacheDir().getPath());
        builder.redirectErrorStream(true);
        Process started = builder.start();
        process = started;
        new Thread(() -> log(started), "ai log").start();
        long giveUp = SystemClock.elapsedRealtime() + 120000;
        while (SystemClock.elapsedRealtime() < giveUp) {
            if (!started.isAlive()) break;
            try {
                HttpURLConnection c = open("/health");
                int code = c.getResponseCode();
                c.disconnect();
                if (code == 200) { awake = process == started; return; }
            } catch (IOException notYet) {
                // Still starting.
            }
            Thread.sleep(300);
        }
        stop();
        throw new IOException("This model couldn't start. It may be too big for this phone, or need a newer version of the app.");
    }

    /** The engine is built for processors from about 2018 on, and would only crash on an older one. */
    private static boolean fastEnough() {
        try {
            String about = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/proc/cpuinfo")), StandardCharsets.UTF_8);
            return !about.contains("Features") || about.contains("asimddp");
        } catch (IOException e) { return true; }
    }

    private static void log(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String line; (line = r.readLine()) != null; ) Log.i("EverKitAI", line);
        } catch (IOException e) {
            // The engine stopped.
        }
    }

    private HttpURLConnection open(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setConnectTimeout(3000);
        c.setReadTimeout(180000);
        return c;
    }

    /**
     * Sends a conversation, dropping the oldest messages when it's too long, and streams the answer.
     * Returns whether the answer was cut off by the limit.
     */
    boolean ask(String system, JSONArray chat, int limit, double temperature, Reply reply) throws IOException, InterruptedException, JSONException {
        ready();
        int room = (CONTEXT - limit - 100) * 3 - system.length(); // about three letters to a token, to be safe
        int from = 0;
        // Drops several at a time, so the engine doesn't have to re-read everything on every message.
        while (from < chat.length() - 1 && size(chat, from) > room) from = Math.min(from + 6, chat.length() - 1);
        while (from < chat.length() - 1 && !chat.getJSONObject(from).getString("role").equals("user")) from++;
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "system").put("content", system));
        for (int i = from; i < chat.length(); i++) messages.put(new JSONObject().put("role", chat.getJSONObject(i).getString("role")).put("content", chat.getJSONObject(i).getString("content")));
        byte[] body = new JSONObject().put("messages", messages).put("stream", true).put("max_tokens", limit).put("temperature", temperature)
                .toString().getBytes(StandardCharsets.UTF_8);
        boolean cut = false;
        HttpURLConnection c = open("/v1/chat/completions");
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            if (c.getResponseCode() != 200) throw new IOException(c.getResponseCode() == 400 ? "That message is too long" : "The AI had a problem");
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (!line.startsWith("data: ") || line.equals("data: [DONE]")) continue;
                    JSONArray choices = new JSONObject(line.substring(6)).optJSONArray("choices");
                    JSONObject delta = choices == null || choices.length() == 0 ? null : choices.getJSONObject(0).optJSONObject("delta");
                    if (choices != null && choices.length() > 0 && choices.getJSONObject(0).optString("finish_reason").equals("length")) cut = true;
                    if (delta != null && !delta.isNull("content") && !reply.piece(delta.getString("content"))) return false;
                }
            }
        } finally {
            c.disconnect(); // also tells the engine to stop
        }
        return cut;
    }

    private static int size(JSONArray chat, int from) throws JSONException {
        int n = 0;
        for (int i = from; i < chat.length(); i++) n += chat.getJSONObject(i).getString("content").length() + 20;
        return n;
    }
}
