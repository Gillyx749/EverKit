package com.gillcentre;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** The wake-up alarm, and the notices that these screens share. EverKit keeps its own reminders and timers. */
final class Alarms {
    static final String QUIET = "gc-quiet", RING = "gc-ring";
    private static final int IMMUTABLE = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

    private Alarms() {}

    static void channels(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(QUIET, "Sounds, sharing and sensors", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel ring = new NotificationChannel(RING, "Wake-up alarm", NotificationManager.IMPORTANCE_HIGH);
        ring.setSound(null, null); // the app plays the sound itself
        ring.setBypassDnd(true);
        m.createNotificationChannel(ring);
    }

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    private static PendingIntent intent(Context c, String action) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, AlarmReceiver.class).setAction(action), IMMUTABLE);
    }

    static PendingIntent open(Context c, Class<?> page, int tab) {
        Intent i = new Intent(c, page).setAction("tab" + tab).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 0, i, IMMUTABLE);
    }

    // ---- The wake-up alarm

    static long wakeAt(Context c) { return Store.get(c, "wake").optLong("at"); }

    static void setWake(Context c, long at) {
        Store.save(c, "wake", Store.put(Store.get(c, "wake"), "at", at));
        AlarmManager m = c.getSystemService(AlarmManager.class);
        PendingIntent p = intent(c, "wake");
        if (at == 0) m.cancel(p);
        else m.setAlarmClock(new AlarmManager.AlarmClockInfo(at, open(c, SleepActivity.class, 0)), p);
    }

    static void wake(Context c) {
        Store.save(c, "wake", Store.put(Store.get(c, "wake"), "at", 0));
        RingService.ring(c, "wake", "Good morning", "Time to wake up");
    }

    /** Android forgets alarms when it restarts. */
    static void restore(Context c) {
        long at = wakeAt(c), now = System.currentTimeMillis();
        if (at > now) setWake(c, at);
        else if (at > now - 60 * 60000L) wake(c); // missed while the phone was off: late is better than never
        else if (at != 0) setWake(c, 0);
    }
}
