package com.gillcentre.burner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/** Runs in EverKit's process, to finish erasing once Burner's has ended. */
public class Sweeper extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        PendingResult done = goAsync();
        new Thread(() -> {
            for (int n = 0; n < 30 && Wiper.running(c); n++) SystemClock.sleep(100);
            Wiper.sweep(c); // if it was opened again, it already wiped itself while starting
            done.finish();
        }, "sweeper").start();
    }
}
