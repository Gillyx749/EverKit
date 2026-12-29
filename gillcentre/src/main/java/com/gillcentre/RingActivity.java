package com.gillcentre;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Fills the screen, over the lock screen, while something rings. */
public class RingActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView time, title, text;
    private TextView snooze;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout l = Ui.column(this);
        l.setBackgroundColor(Ui.BG);
        l.setGravity(Gravity.CENTER);
        int p = Ui.dp(this, 24);
        l.setPadding(p, p, p, p);
        time = Ui.digits(this, 72, Ui.TEXT);
        title = Ui.bold(this, "", 24, Ui.ACCENT);
        text = Ui.text(this, "", 17, Ui.DIM);
        for (TextView t : new TextView[]{time, title, text}) {
            t.setGravity(Gravity.CENTER);
            l.addView(t, Ui.below(this, 8));
        }
        snooze = Ui.plain(this, "Snooze for 9 minutes", () -> { RingService.act(this, "snooze"); finish(); });
        TextView stop = Ui.main(this, "Stop", () -> { RingService.act(this, "stop"); finish(); });
        snooze.setMinHeight(Ui.dp(this, 72));
        stop.setMinHeight(Ui.dp(this, 72));
        l.addView(snooze, Ui.below(this, 56));
        l.addView(stop, Ui.below(this, 16));
        setContentView(l);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!RingService.ringing) { finish(); return; }
            Ui.set(time, Ui.time(RingActivity.this, System.currentTimeMillis()));
            Ui.set(title, RingService.title);
            Ui.set(text, RingService.text);
            snooze.setVisibility(RingService.kind.equals("wake") ? android.view.View.VISIBLE : android.view.View.GONE);
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }
    @Override public void onBackPressed() { /* choose Stop or Snooze, not an accidental swipe */ }
}
