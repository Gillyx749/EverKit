package com.gillcentre;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.time.ZoneId;
import org.json.JSONArray;
import org.json.JSONObject;

/** Plays the night's sounds. The alarm doesn't depend on it: Android itself sets that off. */
public class SleepService extends Service {
    static volatile boolean running;
    static volatile String playing = "";
    private static final int ID = 104;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Synth synth = new Synth();
    private AudioManager audio;
    private AudioFocusRequest focus;
    private PowerManager.WakeLock lock;
    private MediaPlayer player;
    private int interval = -1, track = -1, failures;
    private float volume;
    private boolean paused, ended, pulledOut; // headphones pulled out: only the Resume button may start sound again

    static void start(Context c) { c.startForegroundService(new Intent(c, SleepService.class)); }
    static void stop(Context c) {
        JSONObject s = Store.get(c, "sleep");
        Store.save(c, "sleep", Store.put(s, "until", 0));
        c.stopService(new Intent(c, SleepService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        Alarms.channels(this);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, SleepService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent resume = PendingIntent.getService(this, 0, new Intent(this, SleepService.class).setAction("resume"), PendingIntent.FLAG_IMMUTABLE);
        startForeground(ID, new Notification.Builder(this, Alarms.QUIET).setSmallIcon(R.drawable.gc_moon).setContentTitle("Sleep Mode")
                .setContentText("Playing until your alarm").setOngoing(true).setContentIntent(Alarms.open(this, SleepActivity.class, 0))
                .addAction(new Notification.Action.Builder(null, "Resume", resume).build())
                .addAction(new Notification.Action.Builder(null, "Stop sounds", stop).build()).build());
        String action = i == null ? null : i.getAction();
        if ("stop".equals(action) || Store.get(this, "sleep").optLong("until") <= System.currentTimeMillis()) {
            stop(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) begin();
        else if ("resume".equals(action)) { pulledOut = false; setPaused(false); }
        return START_STICKY;
    }

    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pulledOut = true; setPaused(true); } // don't switch to the speaker at 3 am
    };

    private void begin() {
        running = true;
        audio = getSystemService(AudioManager.class);
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "everkit:sleep");
        lock.acquire(Store.get(this, "sleep").optLong("until") - System.currentTimeMillis() + 60000);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener(change -> {
                    if (change == AudioManager.AUDIOFOCUS_GAIN) { if (!pulledOut) setPaused(false); }
                    else if (change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) setPaused(true);
                }, handler).build();
        audio.requestAudioFocus(focus);
        registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        synth.start(AudioAttributes.USAGE_MEDIA);
        handler.post(tick);
    }

    private void setPaused(boolean on) {
        if (paused && !on) audio.requestAudioFocus(focus);
        paused = on;
        try { if (player != null) { if (on) player.pause(); else player.start(); } } catch (IllegalStateException ignored) {}
        if (on) synth.toneVolume = synth.noiseVolume = 0;
    }

    /** Sliders are even steps to the ear, which isn't how amplitude works. */
    static float loudness(int percent) { return percent * percent / 10000f; }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            JSONObject s = Store.get(SleepService.this, "sleep"); // read every time, so moving a slider works right away
            long now = System.currentTimeMillis(), until = s.optLong("until");
            if (now >= until) {
                SleepService.stop(SleepService.this);
                return;
            }
            JSONArray intervals = Store.array(s, "intervals"), tracks = Store.array(s, "tracks");
            long[] starts = SleepPlan.starts(s.optLong("from"), until, SleepActivity.chosen(intervals), ZoneId.systemDefault());
            int at = SleepPlan.active(starts, now);
            JSONObject in = intervals.optJSONObject(at);
            if (at != interval) {
                boolean first = interval == -1;
                interval = at;
                int wanted = index(tracks, in.optString("track"));
                if (wanted >= 0) play(tracks, wanted);
                else if (first && tracks.length() > 0) play(tracks, 0);
            }
            if (ended && s.optBoolean("loop", true) && tracks.length() > 0 && failures < tracks.length()) play(tracks, 0);

            if (!paused) {
                float target = loudness(in.optInt("volume", 50));
                volume += Math.max(-0.05f, Math.min(0.05f, target - volume));
                if (player != null) player.setVolume(volume, volume);
                synth.noiseVolume = synth.noise.isEmpty() ? 0 : volume;
                String mode = s.optString("tones", "off");
                JSONObject t = mode.equals("each") ? in : s;
                synth.left = t.optDouble("left", 200);
                synth.right = t.optDouble("right", 206);
                synth.toneVolume = mode.equals("off") ? 0 : loudness(t.optInt("toneVolume", 30));
            }
            handler.postDelayed(this, 500);
        }
    };

    private static int index(JSONArray tracks, String uri) {
        for (int i = 0; i < tracks.length(); i++) if (!uri.isEmpty() && tracks.optJSONObject(i).optString("uri").equals(uri)) return i;
        return -1;
    }

    private void play(JSONArray tracks, int n) {
        if (player != null) player.release();
        player = null;
        ended = false;
        track = n;
        JSONObject t = tracks.optJSONObject(n);
        playing = t.optString("name");
        String uri = t.optString("uri");
        if (uri.startsWith("noise:")) { // never runs out
            synth.noise = uri.substring(6);
            failures = 0;
            return;
        }
        synth.noise = "";
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            p.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            p.setDataSource(this, Uri.parse(uri));
            p.setOnPreparedListener(x -> {
                failures = 0;
                x.setVolume(volume, volume);
                if (!paused) x.start();
            });
            p.setOnCompletionListener(x -> next());
            p.setOnErrorListener((x, a, b) -> { failures++; next(); return true; });
            p.prepareAsync();
            player = p;
        } catch (Exception e) { // moved or deleted
            p.release();
            failures++;
            next();
        }
    }

    private void next() {
        JSONArray tracks = Store.array(Store.get(this, "sleep"), "tracks");
        if (failures >= Math.max(1, tracks.length())) { // nothing in the list will play
            if (player != null) player.release();
            player = null;
            playing = "Couldn't play these files";
        } else if (track + 1 < tracks.length()) {
            handler.post(() -> play(tracks, track + 1)); // not from inside the player's own callback
        } else {
            ended = true;
            playing = "";
        }
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (running) {
            unregisterReceiver(unplugged);
            audio.abandonAudioFocusRequest(focus);
            if (lock.isHeld()) lock.release();
        }
        if (player != null) player.release();
        synth.stop();
        running = false;
        playing = "";
        super.onDestroy();
    }
}
