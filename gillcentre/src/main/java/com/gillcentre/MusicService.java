package com.gillcentre;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Plays music with the screen off, and answers to headphones, the lock screen and the notification. */
public class MusicService extends Service {
    static MusicService now; // null when there's nothing to play. Only used on the main thread.
    private static List<Media.Item> wanted = new ArrayList<>();
    private static int wantedAt;
    private static final int ID = 106;
    private static final long FORGET = 30 * 60000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable forget = this::stopSelf;
    private List<Media.Item> list = new ArrayList<>();
    private final List<Integer> order = new ArrayList<>(); // positions in the list, mixed up when shuffling
    private int at, failures;
    private MediaPlayer player;
    private boolean ready, playing, quiet;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private MediaSession session;

    static void play(Context c, List<Media.Item> items, int first) {
        wanted = new ArrayList<>(items);
        wantedAt = first;
        c.startForegroundService(new Intent(c, MusicService.class).setAction("new"));
    }

    Media.Item item() { return list.isEmpty() ? null : list.get(order.get(at)); }
    boolean playing() { return playing; }
    int position() { return ready ? player.getCurrentPosition() : 0; }
    int length() { return ready ? player.getDuration() : 0; }
    static boolean shuffle(Context c) { return Store.get(c, "music").optBoolean("shuffle"); }
    static boolean repeat(Context c) { return Store.get(c, "music").optBoolean("repeat"); }

    @Override public IBinder onBind(Intent i) { return null; }

    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        now = this;
        Alarms.channels(this);
        audio = getSystemService(AudioManager.class);
        AudioAttributes music = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(music).setOnAudioFocusChangeListener(change -> {
            if (change == AudioManager.AUDIOFOCUS_GAIN) { if (quiet) resume(); }
            else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { boolean was = playing; pause(); quiet = was; } // a call, say: carry on afterwards
            else if (change == AudioManager.AUDIOFOCUS_LOSS) pause();
        }, handler).build();
        registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        session = new MediaSession(this, "EverKit");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stopSelf(); }
            @Override public void onSkipToNext() { skip(1); }
            @Override public void onSkipToPrevious() { skip(-1); }
            @Override public void onSeekTo(long ms) { seek((int) ms); }
        }, handler);
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startForeground(ID, notification());
        String action = i == null || i.getAction() == null ? "" : i.getAction();
        switch (action) {
            case "new":
                list = wanted;
                at = 0;
                arrange(wantedAt);
                failures = 0;
                load(true);
                break;
            case "toggle": toggle(); break;
            case "next": skip(1); break;
            case "prev": skip(-1); break;
            default: stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** Puts the songs in playing order, with the given one current. */
    private void arrange(int current) {
        order.clear();
        for (int i = 0; i < list.size(); i++) order.add(i);
        at = current;
        if (!shuffle(this)) return;
        Collections.shuffle(order);
        order.remove((Integer) current);
        order.add(0, current);
        at = 0;
    }

    void setShuffle(boolean on) {
        Store.save(this, "music", Store.put(Store.get(this, "music"), "shuffle", on));
        if (!list.isEmpty()) arrange(order.get(at));
    }

    private void load(boolean start) {
        drop();
        Media.Item i = item();
        if (i == null) { stopSelf(); return; }
        playing = start;
        MediaPlayer p = player = new MediaPlayer();
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            p.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            p.setDataSource(this, i.uri);
            p.setOnPreparedListener(x -> {
                ready = true;
                failures = 0;
                if (playing) resume(); else tell();
            });
            p.setOnCompletionListener(x -> handler.post(this::ended));
            p.setOnErrorListener((x, a, b) -> { handler.post(this::failed); return true; });
            p.prepareAsync();
        } catch (Exception e) {
            handler.post(this::failed);
        }
        tell();
    }

    private void ended() {
        if (at + 1 < order.size()) { at++; load(true); }
        else { at = 0; load(repeat(this)); }
    }

    private void failed() {
        if (++failures >= Math.min(5, list.size())) {
            android.widget.Toast.makeText(this, "Couldn't play that", android.widget.Toast.LENGTH_LONG).show();
            stopSelf();
        } else ended();
    }

    void toggle() { if (playing) pause(); else resume(); }

    void resume() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { pause(); return; }
        quiet = false;
        playing = true;
        if (ready) player.start();
        tell();
    }

    void pause() {
        quiet = false;
        playing = false;
        if (ready && player.isPlaying()) player.pause();
        tell();
    }

    void skip(int by) {
        if (list.isEmpty()) return;
        if (by < 0 && position() > 4000) { seek(0); return; }
        at = Math.floorMod(at + by, order.size());
        load(playing);
    }

    void seek(int ms) {
        if (ready) player.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
        tell();
    }

    /** Keeps the lock screen, notification and headphones up to date. */
    private void tell() {
        handler.removeCallbacks(forget);
        if (!playing) handler.postDelayed(forget, FORGET);
        Media.Item i = item();
        if (i == null) return;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, i.title).putString(MediaMetadata.METADATA_KEY_ARTIST, i.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, i.album).putLong(MediaMetadata.METADATA_KEY_DURATION, i.ms).build());
        session.setPlaybackState(new PlaybackState.Builder().setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(), playing ? 1 : 0)
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO).build());
        getSystemService(NotificationManager.class).notify(ID, notification());
    }

    private Notification.Action action(int icon, String name, String what) {
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), name,
                PendingIntent.getService(this, 0, new Intent(this, MusicService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE)).build();
    }

    private Notification notification() {
        Media.Item i = item();
        return new Notification.Builder(this, Alarms.QUIET).setSmallIcon(R.drawable.gc_music).setContentTitle(i == null ? "Music" : i.title).setContentText(i == null ? "" : i.artist)
                .setContentIntent(Alarms.open(this, MediaActivity.class, 1)).setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(action(R.drawable.gc_prev, "Previous", "prev"))
                .addAction(action(playing ? R.drawable.gc_pause : R.drawable.gc_play, playing ? "Pause" : "Play", "toggle"))
                .addAction(action(R.drawable.gc_next, "Next", "next"))
                .addAction(action(R.drawable.gc_close, "Stop", "stop"))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2)).build();
    }

    private void drop() {
        ready = false;
        if (player != null) player.release();
        player = null;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(unplugged);
        audio.abandonAudioFocusRequest(focus);
        drop();
        session.release();
        list = new ArrayList<>();
        now = null;
        super.onDestroy();
    }
}
