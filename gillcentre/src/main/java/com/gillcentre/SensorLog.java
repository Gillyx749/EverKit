package com.gillcentre;

import android.Manifest;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Saves every reading to a spreadsheet file in Download/EverKit sensors, with the screen off if need be.
 * The file is saved every second, so a flat battery loses almost nothing.
 */
public class SensorLog extends Service {
    static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/EverKit sensors/";
    private static final String STOP = "stop";
    private static final long SPARE = 500L << 20; // stop before the phone fills up
    static volatile boolean running;
    static volatile long rows;
    static volatile String error; // why it stopped by itself, until shown
    private static volatile long startedAt;
    private volatile Thread writer;

    static void start(Context c, int perSecond) {
        c.startForegroundService(new Intent(c, SensorLog.class).putExtra("speed", perSecond));
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, SensorLog.class));
    }

    static long seconds() {
        return (SystemClock.elapsedRealtime() - startedAt) / 1000;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(108, notification(), kinds());
        if (writer != null) return START_NOT_STICKY;
        int speed = intent == null ? 10 : intent.getIntExtra("speed", 10);
        startedAt = SystemClock.elapsedRealtime();
        rows = 0;
        error = null;
        running = true;
        writer = new Thread(() -> write(speed), "recorder");
        writer.start();
        return START_NOT_STICKY;
    }

    /** Only what is allowed now: newer Android refuses to start a service that names more. */
    private int kinds() {
        int k = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) k |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        if (Build.VERSION.SDK_INT >= 30 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) k |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        return k;
    }

    private Notification notification() {
        Alarms.channels(this);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, SensorLog.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, Alarms.QUIET).setSmallIcon(R.drawable.gc_tools).setContentTitle("Recording sensors").setUsesChronometer(true).setShowWhen(true)
                .setContentIntent(Alarms.open(this, SensorsActivity.class, 2)).addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build();
    }

    private void write(int speed) {
        Hub hub = Hub.get(this);
        PowerManager.WakeLock wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "everkit:sensors");
        wake.acquire();
        hub.acquire();
        ContentValues about = new ContentValues();
        about.put(MediaStore.Downloads.DISPLAY_NAME, new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(new Date()) + ".csv");
        about.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
        about.put(MediaStore.Downloads.RELATIVE_PATH, FOLDER);
        try {
            Uri file = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, about);
            OutputStream out = file == null ? null : getContentResolver().openOutputStream(file);
            if (out == null) throw new IOException("no file");
            try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 1 << 16)) {
                List<Channel> all = new ArrayList<>(hub.channels);
                w.write("\uFEFFTime,Seconds"); // the mark tells Excel how to read ° and µ
                for (Channel c : all) for (String s : c.series) {
                    boolean own = s.contains("(") || s.endsWith("tude") && c.id.equals("gps") || c.unit.isEmpty() || c.id.equals("pulse") && s.equals("Beat");
                    w.write("," + c.title + (c.series.length == 1 ? "" : " " + s) + (own ? "" : " (" + c.unit + ")"));
                }
                w.write("\r\n");
                SimpleDateFormat clock = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
                StatFs disk = new StatFs(Environment.getExternalStorageDirectory().getPath());
                long begin = SystemClock.elapsedRealtimeNanos(), step = Channel.SECOND / speed, next = begin;
                StringBuilder row = new StringBuilder();
                while (writer == Thread.currentThread()) {
                    long now = SystemClock.elapsedRealtimeNanos();
                    if (now < next) {
                        try {
                            Thread.sleep((next - now) / 1_000_000, (int) ((next - now) % 1_000_000));
                        } catch (InterruptedException e) {
                            // Asked to stop.
                        }
                        continue;
                    }
                    row.setLength(0);
                    row.append(clock.format(new Date())).append(String.format(Locale.US, ",%.3f", (now - begin) / 1e9));
                    for (Channel c : all) add(row, c, now);
                    w.write(row.append("\r\n").toString());
                    rows++;
                    next = Math.max(next + step, now - step); // catch up a little after a delay, but not forever
                    if (rows % speed == 0) {
                        w.flush();
                        disk.restat(Environment.getExternalStorageDirectory().getPath());
                        if (disk.getAvailableBytes() < SPARE) {
                            error = "The phone is nearly full. What was recorded so far is saved.";
                            break;
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.e("EverKit", "Recording failed", e);
            error = "The file couldn't be written. Anything recorded before that is saved.";
        } finally {
            hub.release();
            wake.release();
            running = false;
            stopSelf();
        }
    }

    /** Leaves a blank for anything that isn't working right now, rather than repeating an old number. */
    private static void add(StringBuilder row, Channel c, long now) {
        double[] v = c.latest();
        boolean good = v != null && c.enabled && (c.onChange ? c.state == Channel.State.LIVE : now - c.latestAt() < Math.max(Channel.SECOND, 3 * c.period));
        for (int i = 0; i < c.series.length; i++) {
            row.append(',');
            if (!good || Double.isNaN(v[i])) continue;
            row.append(String.format(Locale.US, i > 2 && c.id.equals("gps") ? "%.6f" : "%.3f", v[i]));
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Thread t = writer;
        writer = null;
        if (t != null) t.interrupt();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
