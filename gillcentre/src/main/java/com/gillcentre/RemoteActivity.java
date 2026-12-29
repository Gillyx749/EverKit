package com.gillcentre;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** Three Bluetooth remotes: a keyboard with trackpad, a TV remote, and gamepads. */
public class RemoteActivity extends Page {
    private Remote remote;
    private int modifiers; // held for the next key

    @Override protected void onCreate(Bundle state) {
        setup("Remotes", "Keyboard", "TV");
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        remote = Remote.get(this);
    }

    @Override protected void onStart() { super.onStart(); Remote.get(this).opened(); }
    @Override protected void onStop() { super.onStop(); Remote.get(this).closed(); }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        remote.begin();
        if (!remote.allowed()) remote.status = "Bluetooth needs the Nearby devices permission";
    }
    @Override protected void onActivityResult(int request, int result, Intent data) { remote.begin(); }

    @Override View show(int tab) {
        modifiers = 0;
        LinearLayout l = Ui.column(this);
        l.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 16));
        TextView status = Ui.text(this, remote.status, 14, Ui.DIM);
        status.setMaxLines(3);
        LinearLayout top = Ui.row(this);
        top.addView(status, Ui.fill());
        top.addView(Ui.plain(this, "Connect", () -> remote.choose(this)));
        l.addView(top, Ui.below(this, 10));
        pace = 500;
        live.add(() -> {
            Ui.set(status, remote.status);
            status.setTextColor(remote.connected() ? Ui.ACCENT : Ui.DIM);
        });
        if (tab == 0) keyboard(l);
        else if (tab == 1) tv(l);
        return tab == 2 ? scroll(l) : l;
    }

    // ---- Parts

    /** A button that stays down on the other device for as long as it's touched. */
    private View held(View v, Runnable down, Runnable up) {
        boolean[] on = {false};
        v.setOnClickListener(x -> { down.run(); up.run(); }); // only reached by screen readers
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN && !on[0]) {
                on[0] = true;
                x.setPressed(true);
                x.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                down.run();
            } else if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) && on[0]) {
                on[0] = false;
                x.setPressed(false);
                up.run();
            }
            return true;
        });
        return v;
    }

    private int taken() { // the held modifiers, which only apply once
        int m = modifiers;
        modifiers = 0;
        for (Runnable r : live) r.run();
        return m;
    }

    private View key(View v, int extra, int code) { return held(v, () -> remote.hold(taken() | extra, code), remote::release); }
    private View key(String label, int code) { return key(small(label, () -> remote.key(taken(), code)), 0, code); }
    private View media(View v, int code) { return held(v, () -> remote.holdMedia(code), remote::releaseMedia); }

    private TextView small(String label, Runnable tap) {
        TextView t = Ui.plain(this, label, tap);
        t.setTextSize(14);
        t.setSingleLine(true);
        t.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        return t;
    }

    private View picture(int icon, String label, Runnable tap) {
        View v = Ui.icon(this, icon, label, Ui.TEXT, tap);
        v.setBackground(Ui.ripple(this, Ui.RAISED, 14));
        return v;
    }

    private void line(LinearLayout l, int height, View... all) {
        LinearLayout r = new LinearLayout(this);
        for (int i = 0; i < all.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.dp(this, height), 1);
            if (i > 0) p.leftMargin = Ui.dp(this, 8);
            r.addView(all[i], p);
        }
        l.addView(r, Ui.below(this, 8));
    }

    // ---- Keyboard

    private void keyboard(LinearLayout l) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1);
        p.topMargin = p.bottomMargin = Ui.dp(this, 8);
        l.addView(new Trackpad(this), p);
        line(l, 52, held(small("Left click", () -> { remote.press(1, true); remote.press(1, false); }), () -> remote.press(1, true), () -> remote.press(1, false)),
                held(small("Right click", () -> { remote.press(2, true); remote.press(2, false); }), () -> remote.press(2, true), () -> remote.press(2, false)));

        String[] names = {"Ctrl", "Alt", "Shift", "Win"};
        int[] bits = {Reports.CTRL, Reports.ALT, Reports.SHIFT, Reports.WIN};
        View[] row = new View[4];
        for (int i = 0; i < 4; i++) {
            int bit = bits[i];
            TextView t = small(names[i], () -> { modifiers ^= bit; for (Runnable r : live) r.run(); });
            t.setOnLongClickListener(v -> { remote.key(modifiers | bit, 0); taken(); return true; }); // tapped by itself, which opens the Start menu
            live.add(() -> {
                boolean on = (modifiers & bit) != 0;
                if (t.isSelected() == on && t.getTag() != null) return;
                t.setTag(true);
                t.setSelected(on);
                t.setBackground(Ui.ripple(this, on ? Ui.ACCENT : Ui.RAISED, 14));
                t.setTextColor(on ? Ui.DARK : Ui.TEXT);
            });
            row[i] = t;
        }
        line(l, 44, row);
        line(l, 44, key("Esc", Reports.ESC), key("Tab", Reports.TAB), key("Del", Reports.DELETE), key("Enter", Reports.ENTER));
        line(l, 44, key(picture(R.drawable.gc_left, "Left", null), 0, Reports.LEFT), key(picture(R.drawable.gc_up, "Up", null), 0, Reports.UP), key(picture(R.drawable.gc_down, "Down", null), 0, Reports.DOWN), key(picture(R.drawable.gc_right, "Right", null), 0, Reports.RIGHT), small("More", this::more));

        EditText typing = Ui.field(this, "Type here to type there", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        typing.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        typing.setOnEditorActionListener((v, action, event) -> {
            if (event != null && event.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
            remote.key(taken(), Reports.ENTER);
            typing.setTag(true);
            typing.setText("");
            typing.setTag(null);
            return true;
        });
        typing.setOnKeyListener((v, code, e) -> { // backspace with nothing left here still works there
            if (code != android.view.KeyEvent.KEYCODE_DEL || e.getAction() != android.view.KeyEvent.ACTION_DOWN || typing.length() > 0) return false;
            remote.key(taken(), Reports.BACKSPACE);
            return true;
        });
        typing.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (typing.getTag() != null) return;
                for (int i = 0; i < before; i++) remote.key(0, Reports.BACKSPACE);
                for (int i = start; i < start + count; i++) remote.type(taken(), s.charAt(i));
            }
        });
        l.addView(typing);
    }

    private void more() {
        String[] names = {"Copy", "Paste", "Undo", "Select all", "Switch window (Alt+Tab)", "Close window (Alt+F4)", "Home", "End", "Page up", "Page down", "F1 to F12…"};
        int[][] keys = {{Reports.CTRL, 6}, {Reports.CTRL, 0x19}, {Reports.CTRL, 0x1D}, {Reports.CTRL, 4}, {Reports.ALT, Reports.TAB}, {Reports.ALT, Reports.F1 + 3},
                {0, Reports.HOME}, {0, Reports.END}, {0, Reports.PAGE_UP}, {0, Reports.PAGE_DOWN}};
        Ui.menu(this, "Send", names, i -> {
            if (i < keys.length) { remote.key(taken() | keys[i][0], keys[i][1]); return; }
            String[] f = new String[12];
            for (int n = 0; n < 12; n++) f[n] = "F" + (n + 1);
            Ui.menu(this, "Send", f, n -> remote.key(taken(), Reports.F1 + n));
        });
    }

    /** One finger moves and taps, two fingers scroll and right-click. */
    private final class Trackpad extends View {
        private float lastX, lastY, restX, restY, scroll, travelled;
        private int fingers;
        private long downAt;

        Trackpad(Context c) {
            super(c);
            setBackground(Ui.box(c, Ui.CARD, 18));
            setContentDescription("Trackpad. One finger moves, two fingers scroll.");
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(Ui.DIM);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            p.setTextSize(Ui.dp(getContext(), 13));
            c.drawText("One finger moves and taps, two scroll", getWidth() / 2f, getHeight() / 2f, p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downAt = e.getEventTime();
                    travelled = restX = restY = scroll = 0;
                    fingers = 1;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    fingers = Math.max(fingers, e.getPointerCount());
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getX() - lastX, dy = e.getY() - lastY;
                    travelled += Math.abs(dx) + Math.abs(dy);
                    if (fingers == 1) {
                        double speed = 0.6 + Math.min(1.6, Math.hypot(dx, dy) / Ui.dp(getContext(), 8)); // quick swipes go further
                        restX += dx * speed;
                        restY += dy * speed;
                        int x = clamp(restX), y = clamp(restY);
                        restX -= x;
                        restY -= y;
                        if (x != 0 || y != 0) remote.mouse(x, y, 0);
                    } else {
                        scroll += dy / Ui.dp(getContext(), 16);
                        int notches = clamp(scroll);
                        scroll -= notches;
                        if (notches != 0) remote.mouse(0, 0, notches);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (e.getEventTime() - downAt < 250 && travelled < Ui.dp(getContext(), 12)) {
                        int button = fingers == 1 ? 1 : 2;
                        remote.press(button, true);
                        remote.press(button, false);
                    }
                    break;
            }
            // Measure from the finger that will still be down next time.
            int first = e.getActionMasked() == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == 0 ? 1 : 0;
            lastX = e.getX(first);
            lastY = e.getY(first);
            return true;
        }

        private int clamp(float v) { return (int) Math.max(-127, Math.min(127, v)); }
    }

    // ---- TV

    private void tv(LinearLayout l) {
        JSONObject saved = Store.get(this, "remote");
        boolean kodi = saved.optInt("tv") == 0;
        l.addView(Ui.choice(this, new String[]{"Kodi", "Android TV and others"}, kodi ? 0 : 1, i -> {
            Store.save(this, "remote", Store.put(Store.get(this, "remote"), "tv", i));
            redraw();
        }), Ui.below(this, 12));
        // Kodi listens for keyboard keys, TVs for the buttons of a remote.
        if (kodi) line(l, 52, key("Home", Reports.ESC), key("Menu", 6), key("Info", 0x0C), key("Power menu", 0x16));
        else line(l, 52, media(small("Home", null), 0x223), media(small("Menu", null), 0x40), media(small("Power", null), 0x30));
        line(l, 76, new View(this), key(picture(R.drawable.gc_up, "Up", null), 0, Reports.UP), new View(this));
        TextView ok = Ui.main(this, "OK", null);
        line(l, 76, key(picture(R.drawable.gc_left, "Left", null), 0, Reports.LEFT), key(ok, 0, Reports.ENTER), key(picture(R.drawable.gc_right, "Right", null), 0, Reports.RIGHT));
        View back = kodi ? key("Back", Reports.BACKSPACE) : media(small("Back", null), 0x224);
        line(l, 76, back, key(picture(R.drawable.gc_down, "Down", null), 0, Reports.DOWN), kodi ? key("Subtitles", 0x17) : small("Type", () -> open(0)));
        int[] icons = {R.drawable.gc_prev, R.drawable.gc_rewind, R.drawable.gc_play, R.drawable.gc_forward, R.drawable.gc_next};
        String[] names = {"Previous", "Rewind", "Play or pause", "Fast forward", "Next"};
        int[] codes = {0xB6, 0xB4, 0xCD, 0xB3, 0xB5};
        View[] row = new View[5];
        for (int i = 0; i < 5; i++) row[i] = media(picture(icons[i], names[i], null), codes[i]);
        line(l, 56, row);
        line(l, 56, media(small("Volume −", null), 0xEA), media(small("Mute", null), 0xE2), media(small("Volume +", null), 0xE9), media(small("Stop", null), 0xB7));
        l.addView(Ui.text(this, kodi ? "To type in Kodi, use the Keyboard tab." : "If a button does nothing, that TV doesn't support it over Bluetooth.", 13, Ui.DIM));
    }

}
