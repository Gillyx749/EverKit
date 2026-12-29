package com.gillcentre;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public class SleepActivity extends Page {
    private static final int FILES = 1, RINGTONE = 2;
    private static final String[] NOISE = {"rain", "white", "brown"}, NOISE_NAMES = {"Rain", "White noise", "Brown noise (deeper)"};
    private Synth test;

    @Override protected void onCreate(Bundle state) {
        setup("Sleep Mode");
        super.onCreate(state);
    }

    static int[] chosen(JSONArray intervals) {
        int[] c = new int[intervals.length()];
        for (int i = 0; i < c.length; i++) c[i] = intervals.optJSONObject(i).optInt("at", -1);
        return c;
    }

    private JSONObject load() {
        JSONObject s = Store.get(this, "sleep");
        if (Store.array(s, "intervals").length() == 0) resize(s, 3);
        return s;
    }

    private void save(JSONObject s) { Store.save(this, "sleep", s); }

    private void saveAndDraw(JSONObject s) { save(s); redraw(); }

    private static void resize(JSONObject s, int n) {
        JSONArray a = Store.array(s, "intervals");
        while (a.length() > n) a.remove(a.length() - 1);
        while (a.length() < n) a.put(Store.put(new JSONObject(), "volume", Math.max(10, 50 - 15 * a.length()))); // quieter as the night goes on
    }

    private boolean playing(JSONObject s) { return s.optLong("until") > System.currentTimeMillis(); }

    /** The night this screen describes: the one under way, or one starting now. */
    private long[] night(JSONObject s) {
        long now = System.currentTimeMillis();
        return playing(s) ? new long[]{s.optLong("from"), s.optLong("until")} : new long[]{now, SleepPlan.next(now, s.optInt("alarm", 390), ZoneId.systemDefault())};
    }

    @Override View show(int tab) {
        JSONObject s = load();
        LinearLayout l = Ui.column(this);
        alarm(l, s);
        sounds(l, s);
        intervals(l, s);
        tones(l, s);
        LinearLayout page = Ui.column(this), bar = Ui.column(this);
        page.addView(scroll(l), new LinearLayout.LayoutParams(-1, 0, 1));
        int p = Ui.dp(this, 16);
        bar.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 12));
        if (playing(s)) {
            TextView t = Ui.text(this, "", 14, Ui.ACCENT);
            t.setGravity(Gravity.CENTER);
            live.add(() -> Ui.set(t, SleepService.playing.isEmpty() ? "Sleep Mode is on" : "Playing " + SleepService.playing));
            bar.addView(t);
            bar.addView(Ui.plain(this, "Stop sounds, keep the alarm", () -> { SleepService.stop(this); redraw(); }), Ui.below(this, 8));
        } else bar.addView(Ui.main(this, "Start Sleep Mode", () -> start(load())));
        page.addView(bar);
        return page;
    }

    // ---- Alarm

    private void alarm(LinearLayout l, JSONObject s) {
        LinearLayout c = Ui.card(this);
        int minutes = s.optInt("alarm", 390);
        long set = Alarms.wakeAt(this);
        c.addView(Ui.text(this, set > 0 ? "Alarm is on" : "Wake me at", 15, set > 0 ? Ui.ACCENT : Ui.DIM));
        TextView time = Ui.digits(this, 56, Ui.TEXT), left = Ui.text(this, "", 16, Ui.WARM);
        time.setText(set > 0 ? Ui.time(this, set) : Ui.time(this, minutes));
        time.setBackground(Ui.ripple(this, 0, 14));
        time.setOnClickListener(v -> Ui.pickTime(this, minutes, m -> {
            Store.put(s, "alarm", m);
            long at = SleepPlan.next(System.currentTimeMillis(), m, ZoneId.systemDefault());
            if (set > 0 && permitted()) Alarms.setWake(this, at);
            if (playing(s)) Store.put(s, "until", at);
            saveAndDraw(s);
        }));
        c.addView(time);
        c.addView(left);
        live.add(() -> {
            long at = Alarms.wakeAt(this);
            if (at == 0 && set > 0) { handler.post(this::redraw); return; } // it just rang
            Ui.set(left, Ui.span((at > 0 ? at : SleepPlan.next(System.currentTimeMillis(), minutes, ZoneId.systemDefault())) - System.currentTimeMillis() + 59999) + " from now");
        });
        View toggle = set > 0 ? Ui.plain(this, "Turn alarm off", () -> { Alarms.setWake(this, 0); SleepService.stop(this); redraw(); })
                : Ui.plain(this, "Alarm only", () -> { if (setAlarm(s)) redraw(); });
        c.addView(Ui.buttons(this, toggle, Ui.plain(this, "Alarm sound", () -> {
            String now = Store.get(this, "wake").optString("sound");
            startActivityForResult(new Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, now.isEmpty() ? null : Uri.parse(now)), RINGTONE);
        })), Ui.below(this, 12));
        l.addView(c);
    }

    private boolean permitted() {
        if (Alarms.allowed(this)) return true;
        Toast.makeText(this, "Allow EverKit to set alarms, then try again", Toast.LENGTH_LONG).show();
        startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
        return false;
    }

    private boolean setAlarm(JSONObject s) {
        if (!permitted()) return false;
        Alarms.setWake(this, SleepPlan.next(System.currentTimeMillis(), s.optInt("alarm", 390), ZoneId.systemDefault()));
        return true;
    }

    // ---- Sounds

    /** Total length, or -1 if something in the list never ends. */
    private static long total(JSONArray tracks) {
        long ms = 0;
        for (int i = 0; i < tracks.length(); i++) {
            if (tracks.optJSONObject(i).optString("uri").startsWith("noise:")) return -1;
            ms += tracks.optJSONObject(i).optLong("ms");
        }
        return ms;
    }

    private void sounds(LinearLayout l, JSONObject s) {
        l.addView(Ui.bold(this, "Sounds", 16, Ui.TEXT), Ui.below(this, 20));
        LinearLayout c = Ui.card(this);
        JSONArray tracks = Store.array(s, "tracks");
        long[] night = night(s);
        long need = night[1] - night[0] + 59999, have = total(tracks); // rounds up, like the countdown above
        if (tracks.length() == 0) c.addView(Ui.text(this, "Choose audio to fill the " + Ui.span(need) + " until your alarm.", 15, Ui.DIM));
        for (int i = 0; i < tracks.length(); i++) {
            int n = i;
            JSONObject t = tracks.optJSONObject(i);
            LinearLayout r = Ui.row(this);
            TextView name = Ui.text(this, (i + 1) + ". " + t.optString("name"), 15, Ui.TEXT);
            name.setMaxLines(2);
            r.addView(name, Ui.fill());
            r.addView(Ui.text(this, t.optString("uri").startsWith("noise:") ? "all night" : Ui.clock(t.optLong("ms")), 14, Ui.DIM));
            if (i > 0) r.addView(Ui.icon(this, R.drawable.gc_up, "Move up", Ui.DIM, () -> {
                JSONArray moved = new JSONArray();
                for (int k = 0; k < tracks.length(); k++) moved.put(tracks.opt(k == n - 1 ? n : k == n ? n - 1 : k));
                saveAndDraw(Store.put(s, "tracks", moved));
            }));
            r.addView(Ui.icon(this, R.drawable.gc_close, "Remove", Ui.DIM, () -> { tracks.remove(n); saveAndDraw(s); }));
            c.addView(r);
        }
        if (tracks.length() > 0) {
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress(have < 0 ? 1000 : (int) Math.min(1000, have * 1000 / Math.max(1, need)));
            c.addView(bar, Ui.below(this, 8));
            boolean enough = have < 0 || have >= need, loop = s.optBoolean("loop", true);
            String line = have < 0 ? "Lasts until your alarm" : Ui.span(have) + " chosen of " + Ui.span(need) + (enough ? ". That's enough." : loop ? ". It will repeat to fill the rest." : ". " + Ui.span(need - have) + " still to fill.");
            c.addView(Ui.text(this, line, 14, enough || loop ? Ui.ACCENT : Ui.WARM));
            c.addView(Ui.toggle(this, "Repeat until the alarm", loop, on -> saveAndDraw(Store.put(s, "loop", on))), Ui.below(this, 4));
        }
        c.addView(Ui.buttons(this, Ui.plain(this, "Add audio files", this::addFiles), Ui.plain(this, "Add rain or noise", () ->
                Ui.menu(this, "Never runs out", NOISE_NAMES, i -> {
                    tracks.put(Store.put(Store.put(new JSONObject(), "uri", "noise:" + NOISE[i]), "name", NOISE_NAMES[i].replaceAll(" \\(.*", "")));
                    saveAndDraw(s);
                }))), Ui.below(this, 12));
        l.addView(c, Ui.below(this, 8));
    }

    private void addFiles() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), FILES);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (request == RINGTONE) {
            Uri u = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            boolean usual = u == null || RingtoneManager.isDefault(u);
            Store.save(this, "wake", Store.put(Store.get(this, "wake"), "sound", usual ? "" : u.toString()));
            return;
        }
        List<Uri> picked = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) picked.add(clip.getItemAt(i).getUri());
        else if (data.getData() != null) picked.add(data.getData());
        JSONObject s = load();
        JSONArray tracks = Store.array(s, "tracks");
        int bad = 0;
        for (Uri u : picked) {
            try (MediaMetadataRetriever m = new MediaMetadataRetriever()) {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                m.setDataSource(this, u);
                String ms = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                tracks.put(Store.put(Store.put(Store.put(new JSONObject(), "uri", u.toString()), "name", name(u)), "ms", ms == null ? 0 : Long.parseLong(ms)));
            } catch (Exception e) { bad++; }
        }
        save(s);
        if (bad > 0) Toast.makeText(this, bad + (bad == 1 ? " file" : " files") + " couldn't be read", Toast.LENGTH_LONG).show();
    }

    private String name(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0).replaceAll("\\.[A-Za-z0-9]{2,4}$", "");
        }
        return "Audio";
    }

    // ---- Intervals

    private void intervals(LinearLayout l, JSONObject s) {
        JSONArray all = Store.array(s, "intervals"), tracks = Store.array(s, "tracks");
        LinearLayout head = Ui.row(this);
        head.addView(Ui.bold(this, all.length() == 1 ? "1 interval" : all.length() + " intervals", 16, Ui.TEXT), Ui.fill());
        TextView less = Ui.plain(this, "−", () -> { resize(s, all.length() - 1); saveAndDraw(s); }), more = Ui.plain(this, "+", () -> { resize(s, all.length() + 1); saveAndDraw(s); });
        less.setContentDescription("Fewer intervals");
        more.setContentDescription("More intervals");
        less.setEnabled(all.length() > 1);
        more.setEnabled(all.length() < 12);
        less.setAlpha(all.length() > 1 ? 1 : 0.4f);
        more.setAlpha(all.length() < 12 ? 1 : 0.4f);
        head.addView(less, new LinearLayout.LayoutParams(Ui.dp(this, 56), -2));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(this, 56), -2);
        p.leftMargin = Ui.dp(this, 8);
        head.addView(more, p);
        l.addView(head, Ui.below(this, 20));

        long[] night = night(s), starts = SleepPlan.starts(night[0], night[1], chosen(all), ZoneId.systemDefault());
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < starts.length; i++) order.add(i);
        order.sort((a, b) -> Long.compare(starts[a], starts[b]));
        for (int i : order) {
            JSONObject in = all.optJSONObject(i);
            LinearLayout c = Ui.card(this), top = Ui.row(this);
            boolean now = playing(s) && SleepPlan.active(starts, System.currentTimeMillis()) == i;
            top.addView(Ui.bold(this, Ui.time(this, starts[i]) + " to " + Ui.time(this, SleepPlan.endOf(starts, i, night[1])) + (now ? ", now" : ""), 16, now ? Ui.ACCENT : Ui.TEXT), Ui.fill());
            if (i > 0) top.addView(Ui.plain(this, "Change start", () -> {
                if (in.optInt("at", -1) < 0) { pickStart(s, in, starts[i]); return; }
                Ui.menu(this, "Start of this interval", new String[]{"Choose a time", "Space evenly"}, k -> { if (k == 0) pickStart(s, in, starts[i]); else { Store.put(in, "at", -1); saveAndDraw(s); } });
            }));
            c.addView(top);
            c.addView(Ui.slider(this, v -> "Volume " + v + "%", 0, 100, in.optInt("volume", 50), v -> { Store.put(in, "volume", v); save(s); }), Ui.below(this, 8));
            if (tracks.length() > 0) {
                String track = in.optString("track"), label = i == 0 ? "Starts with the first sound" : "Carries on with what's playing";
                for (int k = 0; k < tracks.length(); k++) if (!track.isEmpty() && tracks.optJSONObject(k).optString("uri").equals(track)) label = "Starts with " + tracks.optJSONObject(k).optString("name");
                c.addView(Ui.plain(this, label, () -> {
                    String[] names = new String[tracks.length() + 1];
                    names[0] = i == 0 ? "The first sound" : "Carry on with what's playing";
                    for (int k = 0; k < tracks.length(); k++) names[k + 1] = tracks.optJSONObject(k).optString("name");
                    Ui.menu(this, "Start this interval with", names, k -> { Store.put(in, "track", k == 0 ? "" : tracks.optJSONObject(k - 1).optString("uri")); saveAndDraw(s); });
                }), Ui.below(this, 4));
            }
            if (s.optString("tones").equals("each")) toneSliders(c, s, in);
            l.addView(c, Ui.below(this, 8));
        }
    }

    private void pickStart(JSONObject s, JSONObject in, long now) {
        java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault());
        Ui.pickTime(this, z.getHour() * 60 + z.getMinute(), t -> {
            long[] n = night(s);
            if (SleepPlan.next(n[0], t, ZoneId.systemDefault()) >= n[1]) {
                Toast.makeText(this, "That isn't between now and your alarm", Toast.LENGTH_LONG).show();
                return;
            }
            Store.put(in, "at", t);
            saveAndDraw(s);
        });
    }

    // ---- Binaural tones

    private void tones(LinearLayout l, JSONObject s) {
        l.addView(Ui.bold(this, "Binaural tones", 16, Ui.TEXT), Ui.below(this, 20));
        LinearLayout c = Ui.card(this);
        String[] modes = {"off", "all", "each"};
        int now = java.util.Arrays.asList(modes).indexOf(s.optString("tones", "off"));
        c.addView(Ui.choice(this, new String[]{"Off", "All night", "Each interval"}, now, i -> saveAndDraw(Store.put(s, "tones", modes[i]))));
        c.addView(Ui.text(this, now == 2 ? "Set the tones in each interval above. Use stereo headphones." : "Each ear hears a different tone, so use stereo headphones.", 13, Ui.DIM), Ui.below(this, 8));
        if (now == 1) toneSliders(c, s, s);
        l.addView(c, Ui.below(this, 8));
    }

    private static String hertz(double v) { return v == Math.rint(v) ? String.valueOf((int) v) : String.format(Locale.US, "%.1f", v); }

    private void toneSliders(LinearLayout c, JSONObject s, JSONObject t) {
        TextView gap = Ui.text(this, "", 14, Ui.ACCENT);
        Runnable update = () -> gap.setText("Difference: " + hertz(Math.abs(t.optDouble("left", 200) - t.optDouble("right", 206))) + " Hz");
        for (String side : new String[]{"left", "right"}) {
            double now = t.optDouble(side, side.equals("left") ? 200 : 206);
            String name = side.equals("left") ? "Left ear " : "Right ear ";
            LinearLayout r = Ui.row(this);
            double[] exact = {now};
            r.addView(Ui.slider(this, v -> name + hertz(v == (int) exact[0] ? exact[0] : v) + " Hz", 20, 1000, (int) now, v -> {
                exact[0] = v;
                Store.put(t, side, (double) v);
                save(s);
                update.run();
            }), Ui.fill());
            r.addView(Ui.plain(this, "Type", () -> Ui.ask(this, name + "in Hz, 20 to 1000", "Hz", hertz(now), Ui.DECIMAL, v -> {
                try { Store.put(t, side, Math.max(20, Math.min(1000, Double.parseDouble(v)))); saveAndDraw(s); } catch (NumberFormatException ignored) {}
            })));
            c.addView(r, Ui.below(this, 8));
        }
        c.addView(Ui.slider(this, v -> "Tone volume " + v + "%", 0, 100, t.optInt("toneVolume", 30), v -> { Store.put(t, "toneVolume", v); save(s); }), Ui.below(this, 8));
        update.run();
        c.addView(gap);
        if (!SleepService.running) c.addView(Ui.plain(this, "Play for 10 seconds", () -> preview(t)), Ui.below(this, 8));
    }

    private void preview(JSONObject t) {
        if (test != null) test.stop();
        Synth x = test = new Synth();
        x.left = t.optDouble("left", 200);
        x.right = t.optDouble("right", 206);
        x.toneVolume = SleepService.loudness(t.optInt("toneVolume", 30));
        x.start(AudioAttributes.USAGE_MEDIA);
        handler.postDelayed(x::stop, 10000);
    }

    @Override protected void onPause() {
        if (test != null) test.stop();
        super.onPause();
    }

    // ---- Starting

    private void start(JSONObject s) {
        JSONArray tracks = Store.array(s, "tracks");
        boolean tones = !s.optString("tones", "off").equals("off");
        long[] night = night(s);
        long need = night[1] - night[0], have = total(tracks);
        if (tracks.length() == 0 && !tones) {
            Toast.makeText(this, "Add some sounds or binaural tones first, or use Alarm only", Toast.LENGTH_LONG).show();
        } else if (tracks.length() > 0 && have >= 0 && have < need && !s.optBoolean("loop", true)) {
            new AlertDialog.Builder(this).setTitle(Ui.span(need - have) + " short")
                    .setMessage("Your sounds last " + Ui.span(have) + " and your alarm is " + Ui.span(need) + " away.")
                    .setPositiveButton("Repeat them", (d, w) -> begin(Store.put(s, "loop", true)))
                    .setNeutralButton("Add more", (d, w) -> addFiles())
                    .setNegativeButton("Start anyway", (d, w) -> begin(s)).show();
        } else begin(s);
    }

    private void begin(JSONObject s) {
        if (!setAlarm(s)) return;
        if (test != null) test.stop();
        save(Store.put(Store.put(s, "from", System.currentTimeMillis()), "until", Alarms.wakeAt(this)));
        SleepService.start(this);
        if (getSystemService(AudioManager.class).getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
            Toast.makeText(this, "Your phone's media volume is off, so turn it up", Toast.LENGTH_LONG).show();
        redraw();
    }
}
