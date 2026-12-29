package com.gillcentre;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import java.util.Locale;

/** One reading up close, with its scale, statistics and the hardware behind it. */
public class SensorActivity extends Page {
    private static final int[] WINDOWS = {10, 60, 300};
    private Hub hub;
    private Channel channel;
    private boolean raw, own; // own: this screen turned it on, so it turns it off
    private long frozen; // the moment being looked at, or 0 for live
    private int window, frame;

    @Override protected void onCreate(Bundle state) {
        hub = Hub.get(this);
        int index = getIntent().getIntExtra("raw", -1);
        raw = index >= 0;
        channel = raw ? hub.raw(index) : hub.find(getIntent().getStringExtra("id"));
        String title = getIntent().getStringExtra("title");
        setup(title != null ? title : channel == null ? "Sensor" : channel.title);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (channel == null) finish();
        if (state != null) {
            frozen = state.getLong("frozen");
            window = state.getInt("window");
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (channel == null) return;
        if (raw || getIntent().getBooleanExtra("on", false) && !channel.enabled) {
            own = true;
            hub.set(channel, true);
        }
        hub.acquire();
    }

    @Override protected void onStop() {
        super.onStop();
        if (channel == null) return;
        if (own) hub.set(channel, false);
        own = false;
        hub.release();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putLong("frozen", frozen);
        state.putInt("window", window);
    }

    @Override View show(int tab) {
        LinearLayout l = Ui.column(this);
        if (channel == null) return scroll(l);
        TextView value = Ui.bold(this, "", 44, Ui.TEXT), status = Ui.text(this, "", 14, Ui.DIM);
        value.setMaxLines(1);
        value.setAutoSizeTextTypeUniformWithConfiguration(18, 44, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        l.addView(value, new LinearLayout.LayoutParams(-1, Ui.dp(this, 64)));
        l.addView(status);
        Graph graph = new Graph(this);
        LinearLayout.LayoutParams g = Ui.below(this, 16);
        g.height = Math.max(Ui.dp(this, 200), getResources().getDisplayMetrics().heightPixels * 2 / 5);
        l.addView(graph, g);
        l.addView(Ui.choice(this, new String[]{"10 seconds", "1 minute", "5 minutes"}, window, i -> { window = i; redraw(); }), Ui.below(this, 10));
        TextView pause = Ui.plain(this, "Pause", () -> frozen = frozen == 0 ? SystemClock.elapsedRealtimeNanos() : 0);
        TextView zero = Ui.plain(this, "Zero", () -> channel.toggleZero());
        l.addView(Ui.buttons(this, pause, zero, Ui.plain(this, "Reset", () -> channel.resetStatistics())), Ui.below(this, 10));
        TextView power = Ui.main(this, "", this::press);
        l.addView(power, Ui.below(this, 10));

        TableLayout table = new TableLayout(this);
        table.setStretchAllColumns(true);
        table.setPadding(0, Ui.dp(this, 16), 0, 0);
        TextView[][] cells = new TextView[channel.shown][4];
        table.addView(line("", Ui.DIM, null, "Now", "Low", "Average", "High"));
        for (int i = 0; i < channel.shown; i++) table.addView(line(channel.series[i], Chart.colour(channel, i), cells[i], "", "", "", ""));
        l.addView(table);
        l.addView(Ui.text(this, channel.help + (channel.hardware.isEmpty() ? "" : "\n\n" + channel.hardware), 14, Ui.DIM), Ui.below(this, 16));

        pace = 40;
        frame = 0;
        live.add(() -> {
            graph.invalidate();
            if (frame++ % 6 != 0) return;
            long now = SystemClock.elapsedRealtimeNanos();
            Channel.State s = channel.state;
            Ui.set(value, channel.text());
            String about = s == Channel.State.LIVE ? channel.onChange ? "Live, reports when it changes" : String.format(Locale.US, "Live, %.0f readings a second", channel.rate(now))
                    : s == Channel.State.WAITING ? "Waiting for the first reading" : s == Channel.State.STALLED ? "It went quiet, trying again"
                    : s == Channel.State.MISSING ? raw ? "Reserved for the maker's own apps, or not working" : "This phone doesn't have it" : "";
            if (!channel.note.isEmpty() && s != Channel.State.BLOCKED) about += (about.isEmpty() ? "" : ". ") + channel.note;
            Ui.set(status, about);
            Ui.set(pause, frozen == 0 ? "Pause" : "Resume");
            Ui.set(zero, channel.zeroed() ? "Undo zero" : "Zero");
            String job = s == Channel.State.NO_PERMISSION ? "Allow" : s == Channel.State.BLOCKED && channel.id.equals("gps") ? "Turn on location"
                    : channel.onDemand && !own ? channel.enabled ? "Turn off" : "Turn on" : "";
            power.setVisibility(job.isEmpty() ? View.GONE : View.VISIBLE);
            Ui.set(power, job);
            double[] v = channel.latest();
            for (int i = 0; i < cells.length; i++) {
                double[] range = channel.statistics(i);
                Ui.set(cells[i][0], v == null ? "–" : channel.number(v[i] - channel.zero(i)));
                for (int k = 0; k < 3; k++) Ui.set(cells[i][k + 1], range == null ? "–" : channel.number(range[k]));
            }
        });
        return scroll(l);
    }

    private TableRow line(String name, int colour, TextView[] keep, String... words) {
        TableRow row = new TableRow(this);
        row.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
        row.addView(Ui.bold(this, name, 14, colour));
        for (int i = 0; i < words.length; i++) {
            TextView t = Ui.text(this, words[i], 14, keep == null ? Ui.DIM : Ui.TEXT);
            t.setGravity(Gravity.END);
            t.setFontFeatureSettings("tnum");
            row.addView(t);
            if (keep != null) keep[i] = t;
        }
        return row;
    }

    /** The one button whose job depends on what the reading needs. */
    private void press() {
        if (channel.state == Channel.State.NO_PERMISSION) Permissions.ask(this, channel);
        else if (channel.state == Channel.State.BLOCKED && channel.id.equals("gps")) startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        else hub.set(channel, !channel.enabled);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) { Permissions.answered(this, names, results); }

    private final class Graph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Chart chart;

        Graph(Context c) {
            super(c);
            chart = new Chart(Ui.dp(c, 2));
            setBackground(Ui.box(c, Ui.CARD, 14));
            paint.setTextSize(12 * getResources().getDisplayMetrics().scaledDensity);
        }

        @Override protected void onDraw(Canvas canvas) {
            float pad = Ui.dp(getContext(), 12), top = pad * 1.5f, bottom = getHeight() - pad * 1.5f, right = getWidth() - pad;
            long end = frozen == 0 ? SystemClock.elapsedRealtimeNanos() : frozen;
            boolean drawn = channel.state != Channel.State.OFF && chart.draw(canvas, channel, channel.shown, pad, top, right, bottom, end, WINDOWS[window] * Channel.SECOND);
            for (int i = 0; i <= 4; i++) {
                float y = bottom - (bottom - top) * i / 4;
                paint.setColor(0x22FFFFFF);
                canvas.drawLine(pad, y, right, y, paint);
                if (!drawn) continue;
                paint.setColor(Ui.DIM);
                canvas.drawText(channel.number(chart.low + (chart.high - chart.low) * i / 4), pad, y - Ui.dp(getContext(), 3), paint);
            }
        }
    }
}
