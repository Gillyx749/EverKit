package com.gillcentre;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** The look of the app, and the small pieces every screen is made from. */
final class Ui {
    static final int BG = 0xFF0F1318, CARD = 0xFF1A2028, RAISED = 0xFF28313D, TEXT = 0xFFEEF1F4, DIM = 0xFF9FABB8,
            ACCENT = 0xFF5CC8B5, WARM = 0xFFF2B65A, BAD = 0xFFEF7672, DARK = 0xFF08221D;

    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static TextView text(Context c, CharSequence s, int size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    static TextView bold(Context c, CharSequence s, int size, int color) {
        TextView t = text(c, s, size, color);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    /** For numbers that change: every digit is the same width, so they don't jitter. */
    static TextView digits(Context c, int size, int color) {
        TextView t = text(c, "", size, color);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        t.setFontFeatureSettings("tnum");
        return t;
    }

    static void set(TextView t, CharSequence s) { if (!t.getText().toString().contentEquals(s)) t.setText(s); }

    static GradientDrawable box(Context c, int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    static RippleDrawable ripple(Context c, int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), box(c, color, radius), box(c, 0xFFFFFFFF, radius));
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c, View... views) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        for (View v : views) l.addView(v);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(box(c, CARD, 18));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout.LayoutParams below(Context c, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(c, gap);
        return p;
    }

    static LinearLayout.LayoutParams fill() { return new LinearLayout.LayoutParams(0, -2, 1); }

    private static TextView button(Context c, String label, int back, int front, Runnable action) {
        TextView b = bold(c, label, 15, front);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6));
        b.setBackground(ripple(c, back, 14));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    static TextView main(Context c, String label, Runnable action) { return button(c, label, ACCENT, DARK, action); }
    static TextView plain(Context c, String label, Runnable action) { return button(c, label, RAISED, TEXT, action); }

    static ImageButton icon(Context c, int icon, String label, int color, Runnable action) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(color));
        b.setBackground(ripple(c, 0, 24));
        b.setContentDescription(label);
        b.setTooltipText(label);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    /** Buttons side by side, sharing the width. */
    static LinearLayout buttons(Context c, View... views) {
        LinearLayout r = row(c);
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams p = fill();
            if (i > 0) p.leftMargin = dp(c, 8);
            r.addView(views[i], p);
        }
        return r;
    }

    static View choice(Context c, String[] names, int selected, IntConsumer pick) {
        LinearLayout r = row(c);
        r.setBackground(box(c, RAISED, 14));
        for (int i = 0; i < names.length; i++) {
            int n = i;
            TextView t = bold(c, names[i], 14, i == selected ? DARK : TEXT);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(c, 48));
            t.setBackground(ripple(c, i == selected ? ACCENT : 0, 14));
            t.setSelected(i == selected);
            t.setOnClickListener(v -> pick.accept(n));
            r.addView(t, fill());
        }
        return r;
    }

    static Switch toggle(Context c, String label, boolean on, Consumer<Boolean> change) {
        Switch s = new Switch(c);
        s.setText(label);
        s.setTextSize(15);
        s.setTextColor(TEXT);
        s.setMinHeight(dp(c, 48));
        s.setChecked(on);
        s.setOnCheckedChangeListener((b, v) -> change.accept(v));
        return s;
    }

    /** A labelled slider. The label updates while it moves, and the value is handed over as it changes. */
    static LinearLayout slider(Context c, IntFunction<String> label, int min, int max, int value, IntConsumer change) {
        LinearLayout l = column(c);
        TextView t = text(c, label.apply(value), 14, DIM);
        SeekBar bar = new SeekBar(c);
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        bar.setContentDescription(label.apply(value));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                t.setText(label.apply(v));
                if (user) change.accept(v);
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        l.addView(t);
        l.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    static EditText field(Context c, String hint, String value, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(16);
        e.setInputType(type);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        return e;
    }

    static final int WORDS = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, LONG_TEXT = WORDS | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            WEB = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, NUMBER = InputType.TYPE_CLASS_NUMBER, DECIMAL = NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;

    static AlertDialog form(Activity a, String title, String ok, Runnable done, View... views) {
        LinearLayout l = column(a);
        l.setPadding(dp(a, 24), dp(a, 8), dp(a, 24), 0);
        for (View v : views) l.addView(v, below(a, 8));
        android.widget.ScrollView s = new android.widget.ScrollView(a);
        s.addView(l);
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setView(s).setPositiveButton(ok, (x, w) -> done.run()).setNegativeButton("Cancel", null).create();
        if (views.length > 0 && views[0] instanceof EditText) {
            d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            views[0].requestFocus();
        }
        d.setCanceledOnTouchOutside(false); // a stray tap mustn't lose what was typed
        d.show();
        return d;
    }

    static void ask(Activity a, String title, String hint, String value, int type, Consumer<String> done) {
        EditText e = field(a, hint, value, type);
        e.setSelectAllOnFocus(true);
        form(a, title, "Save", () -> { if (!e.getText().toString().trim().isEmpty()) done.accept(e.getText().toString().trim()); }, e);
    }

    static void confirm(Activity a, String question, String yes, Runnable done) {
        new AlertDialog.Builder(a).setMessage(question).setPositiveButton(yes, (d, w) -> done.run()).setNegativeButton("Cancel", null).show();
    }

    static void menu(Activity a, String title, String[] items, IntConsumer pick) {
        new AlertDialog.Builder(a).setTitle(title).setItems(items, (d, i) -> pick.accept(i)).show();
    }

    static void pickTime(Activity a, int minutes, IntConsumer done) {
        new TimePickerDialog(a, (v, h, m) -> done.accept(h * 60 + m), minutes / 60, minutes % 60, DateFormat.is24HourFormat(a)).show();
    }

    static void pickDateTime(Activity a, long start, Consumer<Long> done) {
        ZonedDateTime z = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault());
        new DatePickerDialog(a, (v, y, m, d) -> pickTime(a, z.getHour() * 60 + z.getMinute(), t ->
                done.accept(java.time.LocalDate.of(y, m + 1, d).atTime(t / 60, t % 60).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())),
                z.getYear(), z.getMonthValue() - 1, z.getDayOfMonth()).show();
    }

    static String time(Context c, long at) { return time(c, at, ZoneId.systemDefault()); }

    static String time(Context c, long at, ZoneId zone) {
        return DateTimeFormatter.ofPattern(DateFormat.is24HourFormat(c) ? "HH:mm" : "h:mm a", Locale.getDefault()).format(Instant.ofEpochMilli(at).atZone(zone));
    }

    static String time(Context c, int minutes) {
        return DateTimeFormatter.ofPattern(DateFormat.is24HourFormat(c) ? "HH:mm" : "h:mm a", Locale.getDefault()).format(java.time.LocalTime.of(minutes / 60, minutes % 60));
    }

    static String day(long at) { return DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())); }

    static String when(Context c, long at) {
        java.time.LocalDate d = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate(), now = java.time.LocalDate.now();
        String day = d.equals(now) ? "Today" : d.equals(now.plusDays(1)) ? "Tomorrow" : d.getYear() == now.getYear() ? day(at) : day(at) + " " + d.getYear();
        return day + ", " + time(c, at);
    }

    /** 1:02:03 */
    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** Counts down to zero, rather than showing 0:00 for the last second. */
    static String left(long ms) { return clock(ms + 999); }

    /** 7 h 45 min */
    static String span(long ms) {
        long m = Math.max(0, ms) / 60000;
        if (m == 0) return ms >= 1000 ? ms / 1000 + " sec" : "0 min";
        return m < 60 ? m + " min" : m / 60 + " h" + (m % 60 == 0 ? "" : " " + m % 60 + " min");
    }

    static android.graphics.Bitmap qr(String text) {
        boolean[][] m = Qr.make(text);
        if (m == null) return null;
        int n = m.length + 8, unit = Math.max(4, 700 / n);
        int[] px = new int[n * unit * n * unit];
        for (int i = 0; i < px.length; i++) {
            int x = i % (n * unit) / unit - 4, y = i / (n * unit) / unit - 4;
            px[i] = x >= 0 && y >= 0 && x < m.length && y < m.length && m[y][x] ? 0xFF000000 : 0xFFFFFFFF;
        }
        return android.graphics.Bitmap.createBitmap(px, n * unit, n * unit, android.graphics.Bitmap.Config.ARGB_8888);
    }

    static String money(double v) { return String.format(Locale.getDefault(), "$%,.2f", v); }
}
