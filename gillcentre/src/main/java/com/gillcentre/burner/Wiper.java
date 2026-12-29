package com.gillcentre.burner;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.Application;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.os.SystemClock;
import java.io.File;
import java.nio.file.Files;

/**
 * Erases what Burner leaves behind. Burner runs in a process of its own, but shares EverKit's private folder, where EverKit's settings,
 * file jobs and budget copies also are. So only places that belong to Burner or to Android's web engine are named here, and nothing else is ever touched.
 * No other part of EverKit may use a WebView.
 */
public final class Wiper {
    static final long BACKGROUND_LIMIT_MS = 30 * 60 * 1000L;
    /** The web engine's folders and settings files. One settings file is a record of the sites visited. */
    static final java.util.regex.Pattern ENGINE = java.util.regex.Pattern.compile("(?i:(app_)?webview.*|.*chromium.*)|Aw[A-Z].*|org\\.chromium.*");
    private static boolean burning;

    private Wiper() {}

    public static boolean inBurner() { return Application.getProcessName().endsWith(":burner"); }

    static File downloads(Context c) { return new File(c.getFilesDir(), "burner"); }

    /** Erases everything and ends Burner's process. */
    static synchronized void burn(Context c) {
        if (burning) return;
        burning = true;
        wipeFiles(c);
        // The web engine may still be writing, so EverKit's side sweeps again once this process is gone.
        c.sendBroadcast(new Intent(c, Sweeper.class));
        Process.killProcess(Process.myPid());
    }

    /** Cleans up after a Burner that was swiped away or killed. Does nothing while it's open. */
    public static void sweep(Context c) {
        if (!running(c)) wipeFiles(c);
    }

    static boolean running(Context c) {
        java.util.List<ActivityManager.RunningAppProcessInfo> all = c.getSystemService(ActivityManager.class).getRunningAppProcesses();
        if (all != null) for (ActivityManager.RunningAppProcessInfo p : all) if (p.processName.endsWith(":burner")) return true;
        return false;
    }

    public static void wipeFiles(Context c) {
        // Cookies, logins, history and site data, then the caches, then its settings files.
        for (File place : new File[]{c.getDataDir(), c.getCacheDir(), c.getCodeCacheDir(), c.getNoBackupFilesDir(), new File(c.getDataDir(), "shared_prefs")}) {
            File[] in = place.listFiles();
            if (in != null) for (File f : in) if (ENGINE.matcher(f.getName()).matches()) erase(f);
        }
        erase(downloads(c));
    }

    private static void erase(File f) {
        if (!Files.isSymbolicLink(f.toPath())) {
            File[] in = f.listFiles();
            if (in != null) for (File x : in) erase(x);
        }
        f.delete();
    }

    private static PendingIntent alarmIntent(Context c) {
        return PendingIntent.getBroadcast(c, 1, new Intent(c, WipeReceiver.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void scheduleBackgroundWipe(Context c) {
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + BACKGROUND_LIMIT_MS, alarmIntent(c));
    }

    static void cancelBackgroundWipe(Context c) { c.getSystemService(AlarmManager.class).cancel(alarmIntent(c)); }
}
