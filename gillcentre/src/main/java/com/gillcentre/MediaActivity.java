package com.gillcentre;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Videos and music on this phone, and sharing them with other devices. */
public class MediaActivity extends Page {
    private static final LruCache<Uri, Bitmap> PICTURES = new LruCache<Uri, Bitmap>(24 << 20) {
        @Override protected int sizeOf(Uri u, Bitmap b) { return b.getByteCount(); }
    };
    private final ExecutorService loader = Executors.newFixedThreadPool(3);
    private String find = "";
    private String within; // the artist or album that's open
    private int by, sort, top, inset;
    private ListView list;
    private boolean dragging;

    @Override protected void onCreate(Bundle state) {
        setup("Media", "Videos", "Music", "Share");
        super.onCreate(state);
    }

    @Override void open(int tab) {
        find = "";
        within = null;
        top = 0;
        list = null;
        super.open(tab);
    }

    @Override void redraw() {
        if (list != null) {
            top = list.getFirstVisiblePosition();
            inset = list.getChildCount() > 0 ? list.getChildAt(0).getTop() : 0;
        }
        super.redraw();
    }

    @Override public void onBackPressed() {
        if (tab == 1 && within != null) { within = null; top = 0; list = null; redraw(); }
        else super.onBackPressed();
    }

    @Override View show(int tab) {
        list = null;
        if (tab == 2) return share();
        if (!Media.allowed(this)) return ask();
        return tab == 0 ? videos() : music();
    }

    private View ask() {
        LinearLayout l = Ui.column(this);
        TextView t = Ui.text(this, "EverKit needs your permission to find the videos and music on this phone.", 16, Ui.TEXT);
        l.addView(t, Ui.below(this, 24));
        l.addView(Ui.main(this, "Allow", () -> {
            if (Store.get(this, "asked").optBoolean("files") && !shouldShowRequestPermissionRationale(Media.NEEDS[0])) settings();
            else requestPermissions(Media.NEEDS, 1);
        }), Ui.below(this, 16));
        return scroll(l);
    }

    private void settings() { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))); }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (names.length > 0) Store.save(this, "asked", Store.put(Store.get(this, "asked"), "files", true));
        redraw();
    }

    // ---- Lists

    private EditText search(Runnable changed) {
        EditText e = Ui.field(this, "Search", find, android.text.InputType.TYPE_CLASS_TEXT);
        e.setSingleLine();
        e.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.gc_search, 0, 0, 0);
        e.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Ui.DIM));
        e.setCompoundDrawablePadding(Ui.dp(this, 12));
        e.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        e.setBackground(Ui.box(this, Ui.CARD, 14));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { find = s.toString(); changed.run(); }
        });
        return e;
    }

    private boolean matches(Media.Item i) {
        String all = (i.title + " " + i.artist + " " + i.album + " " + i.folder).toLowerCase(Locale.ROOT);
        for (String w : find.toLowerCase(Locale.ROOT).trim().split("\\s+")) if (!all.contains(w)) return false;
        return true;
    }

    private abstract class Rows<T> extends BaseAdapter {
        List<T> items = new ArrayList<>();
        abstract View row(T item, View old);
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup p) { return row(items.get(i), old); }
    }

    private LinearLayout page(View... head) {
        LinearLayout l = Ui.column(this);
        int p = Ui.dp(this, 16);
        l.setPadding(p, Ui.dp(this, 4), p, 0);
        for (View v : head) l.addView(v, Ui.below(this, l.getChildCount() == 0 ? 0 : 8));
        return l;
    }

    private void fill(LinearLayout l, Rows<?> rows, String none) {
        FrameLayout f = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 24));
        list.setAdapter(rows);
        TextView empty = Ui.text(this, none, 15, Ui.DIM);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, Ui.dp(this, 32), 0, 0);
        f.addView(list);
        f.addView(empty);
        list.setEmptyView(empty);
        l.addView(f, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setSelectionFromTop(top, inset);
    }

    // ---- Videos

    private org.json.JSONObject watched;

    private View videos() {
        watched = Store.get(this, "videos");
        List<Media.Item> all = Media.videos(this);
        Rows<Media.Item> rows = new Rows<Media.Item>() {
            @Override View row(Media.Item i, View old) { return video(i, old); }
        };
        Runnable pick = () -> {
            List<Media.Item> now = new ArrayList<>();
            for (Media.Item i : all) if (matches(i)) now.add(i);
            if (sort > 0) now.sort(sort == 1 ? Comparator.comparing((Media.Item i) -> i.title, String.CASE_INSENSITIVE_ORDER)
                    : Comparator.comparing((Media.Item i) -> i.folder, String.CASE_INSENSITIVE_ORDER).thenComparing(i -> i.title, String.CASE_INSENSITIVE_ORDER));
            rows.items = now;
            rows.notifyDataSetChanged();
        };
        pick.run();
        LinearLayout l = page(search(pick), Ui.choice(this, new String[]{"Newest", "Name", "Folder"}, sort, i -> { sort = i; top = 0; list = null; redraw(); }));
        fill(l, rows, all.isEmpty() ? "No videos on this phone yet." : "Nothing matches.");
        return l;
    }

    private View video(Media.Item i, View old) {
        LinearLayout r = (LinearLayout) old;
        if (r == null) {
            r = Ui.row(this);
            r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            r.setBackground(Ui.ripple(this, 0, 12));
            ImageView pic = new ImageView(this);
            pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pic.setBackground(Ui.box(this, Ui.CARD, 10));
            pic.setClipToOutline(true);
            r.addView(pic, new LinearLayout.LayoutParams(Ui.dp(this, 124), Ui.dp(this, 70)));
            LinearLayout words = Ui.column(this);
            words.setPadding(Ui.dp(this, 12), 0, 0, 0);
            TextView name = Ui.text(this, "", 15, Ui.TEXT);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            words.addView(name);
            words.addView(Ui.text(this, "", 13, Ui.DIM));
            r.addView(words, Ui.fill());
        }
        LinearLayout words = (LinearLayout) r.getChildAt(1);
        ((TextView) words.getChildAt(0)).setText(i.title);
        int seen = watched.optInt(i.uri.toString());
        ((TextView) words.getChildAt(1)).setText((seen > 0 ? Ui.clock(seen) + " of " : "") + Ui.clock(i.ms) + ", " + Formatter.formatShortFileSize(this, i.size));
        picture((ImageView) r.getChildAt(0), i.uri);
        r.setOnClickListener(v -> VideoActivity.open(this, i));
        return r;
    }

    private void picture(ImageView v, Uri uri) {
        v.setTag(uri);
        Bitmap known = PICTURES.get(uri);
        v.setImageBitmap(known);
        if (known != null) return;
        loader.execute(() -> {
            if (!uri.equals(v.getTag())) return; // already scrolled away
            try {
                Bitmap b = getContentResolver().loadThumbnail(uri, new Size(384, 216), null);
                PICTURES.put(uri, b);
                runOnUiThread(() -> { if (uri.equals(v.getTag())) v.setImageBitmap(b); });
            } catch (Exception ignored) {} // no picture for this one
        });
    }

    // ---- Music

    private View music() {
        List<Media.Item> all = Media.music(this);
        boolean groups = by > 0 && within == null;
        List<Media.Item> shown = new ArrayList<>();
        Rows<Media.Item> songs = new Rows<Media.Item>() {
            @Override View row(Media.Item i, View old) {
                Media.Item on = MusicService.now == null ? null : MusicService.now.item();
                return line(old, i.title, i.artist + ", " + Ui.clock(i.ms), on != null && on.uri.equals(i.uri), () -> {
                    MusicService.play(MediaActivity.this, items, items.indexOf(i));
                    handler.postDelayed(MediaActivity.this::redraw, 300);
                });
            }
        };
        Rows<String[]> names = new Rows<String[]>() {
            @Override View row(String[] g, View old) { return line(old, g[0], g[1], false, () -> { within = g[0]; find = ""; top = 0; list = null; redraw(); }); }
        };
        Runnable pick = () -> {
            shown.clear();
            for (Media.Item i : all) if (matches(i) && (within == null || within.equals(by == 1 ? i.album : i.artist))) shown.add(i);
            if (groups) {
                java.util.TreeMap<String, Integer> count = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (Media.Item i : shown) count.merge(by == 1 ? i.album : i.artist, 1, Integer::sum);
                names.items = new ArrayList<>();
                count.forEach((k, n) -> names.items.add(new String[]{k, n + (n == 1 ? " song" : " songs")}));
                names.notifyDataSetChanged();
            } else {
                songs.items = new ArrayList<>(shown);
                songs.notifyDataSetChanged();
            }
        };
        pick.run();
        LinearLayout l = page(search(pick), Ui.choice(this, new String[]{"Songs", "Albums", "Artists"}, by, i -> { by = i; within = null; top = 0; list = null; redraw(); }));
        if (within != null) {
            LinearLayout r = Ui.row(this, Ui.icon(this, R.drawable.gc_back, "All " + (by == 1 ? "albums" : "artists"), Ui.TEXT, this::onBackPressed));
            r.addView(Ui.bold(this, within, 16, Ui.TEXT), Ui.fill());
            l.addView(r);
        }
        fill(l, groups ? names : songs, all.isEmpty() ? "No music on this phone yet. Copy some to its Music folder." : "Nothing matches.");
        LinearLayout player = Ui.card(this);
        l.addView(player, Ui.below(this, 4));
        playing(player);
        View gap = new View(this);
        l.addView(gap, new LinearLayout.LayoutParams(-1, Ui.dp(this, 12)));
        return l;
    }

    private View line(View old, String title, String about, boolean on, Runnable tap) {
        LinearLayout r = (LinearLayout) old;
        if (r == null) {
            r = Ui.column(this);
            r.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
            r.setBackground(Ui.ripple(this, 0, 12));
            TextView name = Ui.text(this, "", 16, Ui.TEXT), under = Ui.text(this, "", 13, Ui.DIM);
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.END);
            under.setSingleLine();
            r.addView(name);
            r.addView(under);
        }
        ((TextView) r.getChildAt(0)).setText(title);
        ((TextView) r.getChildAt(0)).setTextColor(on ? Ui.ACCENT : Ui.TEXT);
        ((TextView) r.getChildAt(1)).setText(about);
        r.setOnClickListener(v -> tap.run());
        return r;
    }

    /** What's playing, at the bottom of the Music tab. */
    private void playing(LinearLayout card) {
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 4));
        TextView name = Ui.bold(this, "", 15, Ui.TEXT), at = Ui.digits(this, 13, Ui.DIM), end = Ui.digits(this, 13, Ui.DIM);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription("Position");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) at.setText(Ui.clock(v)); }
            @Override public void onStartTrackingTouch(SeekBar b) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar b) { dragging = false; if (MusicService.now != null) MusicService.now.seek(b.getProgress()); }
        });
        LinearLayout line = Ui.row(this, at);
        line.addView(bar, Ui.fill());
        line.addView(end);
        ImageButton mix = Ui.icon(this, R.drawable.gc_shuffle, "Shuffle", MusicService.shuffle(this) ? Ui.ACCENT : Ui.DIM, () -> {
            if (MusicService.now != null) MusicService.now.setShuffle(!MusicService.shuffle(this));
            redraw();
        });
        ImageButton again = Ui.icon(this, R.drawable.gc_repeat, "Repeat", MusicService.repeat(this) ? Ui.ACCENT : Ui.DIM, () -> {
            Store.save(this, "music", Store.put(Store.get(this, "music"), "repeat", !MusicService.repeat(this)));
            redraw();
        });
        ImageButton play = Ui.icon(this, R.drawable.gc_pause, "Pause", Ui.TEXT, () -> { if (MusicService.now != null) MusicService.now.toggle(); tick(live); });
        LinearLayout buttons = Ui.row(this);
        for (View v : new View[]{mix, Ui.icon(this, R.drawable.gc_prev, "Previous", Ui.TEXT, () -> move(-1)), play, Ui.icon(this, R.drawable.gc_next, "Next", Ui.TEXT, () -> move(1)), again}) {
            FrameLayout f = new FrameLayout(this);
            f.addView(v, new FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48), Gravity.CENTER));
            buttons.addView(f, Ui.fill());
        }
        card.addView(name);
        card.addView(line);
        card.addView(buttons);
        Media.Item[] was = {MusicService.now == null ? null : MusicService.now.item()};
        live.add(() -> {
            MusicService m = MusicService.now;
            Media.Item i = m == null ? null : m.item();
            card.setVisibility(i == null ? View.GONE : View.VISIBLE);
            if (i != was[0]) {
                was[0] = i;
                if (list != null) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
            }
            if (i == null) return;
            Ui.set(name, i.title + ", " + i.artist);
            if (!dragging) {
                bar.setMax(Math.max(1, m.length()));
                bar.setProgress(m.position());
                Ui.set(at, Ui.clock(m.position()));
            }
            Ui.set(end, Ui.clock(m.length()));
            play.setImageResource(m.playing() ? R.drawable.gc_pause : R.drawable.gc_play);
            play.setContentDescription(m.playing() ? "Pause" : "Play");
        });
    }

    private static void tick(List<Runnable> all) { for (Runnable r : new ArrayList<>(all)) r.run(); }

    private void move(int by) {
        if (MusicService.now != null) MusicService.now.skip(by);
        tick(live);
    }

    // ---- Sharing

    private View share() {
        LinearLayout l = Ui.column(this);
        l.addView(Ui.text(this, "Watch and download this phone's videos, music and files in the web browser of a computer, TV or tablet on the same Wi-Fi.", 15, Ui.DIM));
        boolean on = ServerService.started;
        l.addView(on ? Ui.plain(this, "Turn sharing off", () -> { ServerService.stop(this); handler.postDelayed(this::redraw, 300); })
                : Ui.main(this, "Turn sharing on", () -> { ServerService.start(this); handler.postDelayed(this::redraw, 300); }), Ui.below(this, 16));
        if (on) {
            LinearLayout c = Ui.card(this);
            TextView say = Ui.text(this, "", 14, Ui.DIM), where = Ui.bold(this, "", 22, Ui.ACCENT), pin = Ui.digits(this, 34, Ui.TEXT);
            where.setTextIsSelectable(true);
            pin.setLetterSpacing(0.12f);
            ImageView code = new ImageView(this);
            c.addView(say);
            c.addView(where, Ui.below(this, 4));
            c.addView(code, new LinearLayout.LayoutParams(Ui.dp(this, 168), Ui.dp(this, 168)));
            ((LinearLayout.LayoutParams) code.getLayoutParams()).topMargin = Ui.dp(this, 12);
            c.addView(Ui.text(this, "Then enter this PIN", 14, Ui.DIM), Ui.below(this, 12));
            c.addView(pin);
            l.addView(c, Ui.below(this, 12));
            live.add(() -> {
                String a = ServerService.address;
                Ui.set(say, a != null ? "On the other device, open this address or scan the code" : ServerService.problem.isEmpty() ? "Starting" : ServerService.problem);
                if (a != null && !a.contentEquals(where.getText())) code.setImageBitmap(Ui.qr(a));
                Ui.set(where, a == null ? "" : a);
                for (int i = 1; i < c.getChildCount(); i++) c.getChildAt(i).setVisibility(a == null ? View.GONE : View.VISIBLE);
                Ui.set(pin, ServerService.pin(this));
            });
        }
        l.addView(Ui.plain(this, "Change the PIN", () -> Ui.confirm(this, "Change the PIN? Devices that are signed in will have to enter the new one.", "Change", () -> {
            ServerService.newPin(this);
            if (!ServerService.started) { redraw(); return; }
            ServerService.stop(this);
            handler.postDelayed(() -> { ServerService.start(this); handler.postDelayed(this::redraw, 400); }, 400);
        })), Ui.below(this, 12));

        if (!Media.allowed(this)) l.addView(Ui.plain(this, "Allow videos and music", () -> open(0)), Ui.below(this, 12));
        boolean everything = android.os.Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
        if (!everything) {
            l.addView(Ui.text(this, "Android is only letting EverKit see videos, music and photos. To share every kind of file, use subtitle files, and receive files from other devices, allow access to all files.", 14, Ui.DIM), Ui.below(this, 20));
            l.addView(Ui.plain(this, "Allow all files", () -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())))), Ui.below(this, 8));
        }
        l.addView(Ui.text(this, "Everyone needs the PIN. Your vault is never shared. They can add files but can't change or delete any. Sharing stays on with the screen off, only works on the Wi-Fi you turned it on with, and turns off when the phone restarts. "
                + "It isn't encrypted, so use it on Wi-Fi you trust.", 14, Ui.DIM), Ui.below(this, 20));
        return scroll(l);
    }

    @Override protected void onDestroy() {
        loader.shutdownNow();
        super.onDestroy();
    }
}
