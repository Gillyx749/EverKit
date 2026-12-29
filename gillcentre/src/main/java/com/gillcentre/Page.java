package com.gillcentre;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** A screen with a title, optional tabs, and parts that update as time passes. */
abstract class Page extends Activity {
    /** Runs every second (or faster, see pace) while the screen is showing. */
    final List<Runnable> live = new ArrayList<>();
    final Handler handler = new Handler(Looper.getMainLooper());
    int tab, pace = 1000;
    private String title;
    private String[] names;
    private LinearLayout strip;
    private FrameLayout content;
    private ScrollView scroller;
    private boolean shownRing;

    abstract View show(int tab);

    void setup(String title, String... names) {
        this.title = title;
        this.names = names;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(Ui.BG);
        page.setFitsSystemWindows(true); // newer Android draws under the status bar
        page.setFocusableInTouchMode(true);
        page.setDefaultFocusHighlightEnabled(false);
        if (title != null) {
            TextView t = Ui.bold(this, title, 22, Ui.TEXT);
            LinearLayout top = Ui.row(this, Ui.icon(this, R.drawable.gc_back, "Back", Ui.TEXT, this::finish), t,
                    Ui.icon(this, R.drawable.gc_feedback, "Feedback about this page", Ui.TEXT, () -> Features.feedback(this, names != null && names.length > 1 ? title + ", " + names[tab] : title)));
            t.setLayoutParams(Ui.fill());
            top.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            page.addView(top);
        }
        if (names != null && names.length > 1) {
            strip = Ui.row(this);
            strip.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 8));
            HorizontalScrollView h = new HorizontalScrollView(this);
            h.setHorizontalScrollBarEnabled(false);
            h.addView(strip);
            page.addView(h);
        }
        content = new FrameLayout(this);
        page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);
        tab = state != null ? state.getInt("tab") : getIntent().getIntExtra("tab", 0);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        tab = i.getIntExtra("tab", tab);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (RingService.ringing && !shownRing) startActivity(new Intent(Page.this, RingActivity.class)); // easier to stop than a notification
            shownRing = RingService.ringing;
            for (Runnable r : new ArrayList<>(live)) r.run();
            handler.postDelayed(this, pace - System.currentTimeMillis() % pace);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        redraw();
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    void open(int tab) {
        this.tab = tab;
        scroller = null;
        redraw();
    }

    /** Rebuilds the screen from what's stored, keeping the scroll position. */
    void redraw() {
        int y = scroller == null ? 0 : scroller.getScrollY();
        live.clear();
        pace = 1000;
        scroller = null;
        content.removeAllViews();
        if (strip != null) {
            strip.removeAllViews();
            for (int i = 0; i < names.length; i++) {
                int n = i;
                TextView t = Ui.bold(this, names[i], 14, i == tab ? Ui.DARK : Ui.TEXT);
                t.setGravity(android.view.Gravity.CENTER);
                t.setMinHeight(Ui.dp(this, 40));
                t.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
                t.setBackground(Ui.ripple(this, i == tab ? Ui.ACCENT : Ui.CARD, 20));
                t.setSelected(i == tab);
                t.setOnClickListener(v -> open(n));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
                p.rightMargin = Ui.dp(this, 8);
                strip.addView(t, p);
            }
            LinearLayout tabs = strip;
            tabs.post(() -> { // bring the open tab into view
                View t = tabs.getChildAt(tab), h = (View) tabs.getParent();
                if (t != null && (t.getLeft() < h.getScrollX() || t.getRight() > h.getScrollX() + h.getWidth())) h.scrollTo(t.getRight() - h.getWidth() / 2, 0);
            });
        }
        content.addView(show(tab), new FrameLayout.LayoutParams(-1, -1));
        if (scroller != null && y > 0) {
            ScrollView s = scroller;
            s.post(() -> s.scrollTo(0, y));
        }
        handler.removeCallbacks(tick);
        tick.run();
    }

    ScrollView scroll(LinearLayout inside) {
        int p = Ui.dp(this, 16);
        inside.setPadding(p, Ui.dp(this, 4), p, Ui.dp(this, 32));
        scroller = new ScrollView(this);
        scroller.addView(inside, new ViewGroup.LayoutParams(-1, -2));
        return scroller;
    }
}
