package com.gillcentre;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Woken by Android for the wake-up alarm and after a restart. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if ("wake".equals(i.getAction())) Alarms.wake(c);
        else Alarms.restore(c); // restarted, updated, or the clock or time zone changed
    }
}
