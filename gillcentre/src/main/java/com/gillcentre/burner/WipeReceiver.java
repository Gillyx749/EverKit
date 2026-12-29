package com.gillcentre.burner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires, in Burner's process, when Burner has been left in the background too long. */
public class WipeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (MainActivity.visible) return;
        if (Downloads.busy()) Wiper.scheduleBackgroundWipe(c);
        else Wiper.burn(c);
    }
}
