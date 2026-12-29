package com.gillcentre;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Rings for the wake-up alarm and finished timers until someone stops it. */
public class RingService extends Service {
    static volatile String kind = "", title = "", text = "";
    static volatile boolean ringing;
    private static final int ID = 103, SNOOZE = 9, GIVE_UP = 15 * 60000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private Synth fallback;
    private PowerManager.WakeLock lock;
    private float volume;

    static void ring(Context c, String kind, String title, String text) {
        c.startForegroundService(new Intent(c, RingService.class).putExtra("kind", kind).putExtra("title", title).putExtra("text", text));
    }

    static void act(Context c, String action) { c.startService(new Intent(c, RingService.class).setAction(action)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String action = i == null ? "stop" : i.getAction();
        if (action != null) {
            if (action.equals("snooze") && ringing && kind.equals("wake")) Alarms.setWake(this, System.currentTimeMillis() + SNOOZE * 60000L);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean keepWake = ringing && kind.equals("wake"); // a timer mustn't take over the alarm
        if (!keepWake) {
            kind = i.getStringExtra("kind");
            title = i.getStringExtra("title");
            text = i.getStringExtra("text");
        }
        Alarms.channels(this);
        PendingIntent screen = PendingIntent.getActivity(this, 0, new Intent(this, RingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, Alarms.RING).setSmallIcon(R.drawable.gc_time).setContentTitle(title).setContentText(text)
                .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true)
                .setContentIntent(screen).setFullScreenIntent(screen, true).addAction(button("Stop", "stop"));
        if (kind.equals("wake")) b.addAction(button("Snooze " + SNOOZE + " min", "snooze"));
        startForeground(ID, b.build());
        if (ringing && player == null && fallback == null) ringing = false;
        if (!ringing) begin();
        return START_NOT_STICKY;
    }

    private Notification.Action button(String label, String action) {
        return new Notification.Action.Builder(null, label, PendingIntent.getService(this, 0,
                new Intent(this, RingService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE)).build();
    }

    private void begin() {
        ringing = true;
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "everkit:ring");
        lock.acquire(GIVE_UP + 10000);
        boolean wake = kind.equals("wake");
        String chosen = wake ? Store.get(this, "wake").optString("sound") : "";
        volume = wake ? 0.08f : 0.8f;
        if (!(!chosen.isEmpty() && play(Uri.parse(chosen))) && !play(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))) {
            fallback = new Synth(); // no usable sound file, but it must still wake you
            fallback.left = 880;
            fallback.right = 660;
            fallback.toneVolume = volume;
            fallback.start(AudioAttributes.USAGE_ALARM);
        }
        getSystemService(Vibrator.class).vibrate(VibrationEffect.createWaveform(new long[]{0, 500, 900}, 0),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        handler.postDelayed(louder, 1000);
        handler.postDelayed(this::stopSelf, GIVE_UP);
    }

    private boolean play(Uri uri) {
        if (uri == null) return false;
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            p.setDataSource(this, uri);
            p.setLooping(true);
            p.setVolume(volume, volume);
            p.prepare();
            p.start();
            player = p;
            return true;
        } catch (Exception e) { // moved, deleted or no longer allowed
            p.release();
            return false;
        }
    }

    /** Reaches full volume in about 45 seconds. */
    private final Runnable louder = new Runnable() {
        @Override public void run() {
            volume = Math.min(1, volume + 0.02f);
            if (player != null) player.setVolume(volume, volume);
            if (fallback != null) fallback.toneVolume = volume;
            if (volume < 1) handler.postDelayed(this, 1000);
        }
    };

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) player.release();
        if (fallback != null) fallback.stop();
        getSystemService(Vibrator.class).cancel();
        if (lock != null && lock.isHeld()) lock.release();
        ringing = false;
        super.onDestroy();
    }
}
