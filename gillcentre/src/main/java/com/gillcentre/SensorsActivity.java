package com.gillcentre;

import android.content.ActivityNotFoundException;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Every reading at a glance, every sensor in the phone, and saved recordings. */
public class SensorsActivity extends Page {
    private static final int[] SPEEDS = {1, 10, 50};
    private Hub hub;

    @Override protected void onCreate(Bundle state) {
        hub = Hub.get(this);
        setup("Sensors", "Readings", "All sensors", "Recordings");
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override protected void onStart() { super.onStart(); hub.acquire(); }
    @Override protected void onStop() { super.onStop(); hub.release(); }

    @Override View show(int tab) { return tab == 0 ? readings() : tab == 1 ? sensors() : recordings(); }

    private View readings() {
        LinearLayout l = Ui.column(this);
        TextView summary = Ui.text(this, "", 14, Ui.DIM);
        l.addView(summary);
        int columns = Math.max(2, getResources().getConfiguration().screenWidthDp / 185);
        String group = "";
        LinearLayout row = null;
        for (Channel c : hub.channels) {
            if (!c.group.equals(group)) {
                pad(row, columns);
                row = null;
                group = c.group;
                l.addView(Ui.bold(this, group, 16, Ui.TEXT), Ui.below(this, 20));
            }
            if (row == null || row.getChildCount() == columns) l.addView(row = new LinearLayout(this), Ui.below(this, 10));
            Tile tile = new Tile(this, c);
            tile.setOnClickListener(v -> {
                if (c.state == Channel.State.NO_PERMISSION) Permissions.ask(this, c);
                else startActivity(new Intent(this, SensorActivity.class).putExtra("id", c.id));
            });
            live.add(tile::invalidate);
            row.addView(tile, cell(row));
        }
        pad(row, columns);
        pace = 100;
        live.add(() -> {
            int working = 0, all = 0;
            for (Channel c : hub.channels) {
                if (!c.enabled || c.state == Channel.State.MISSING) continue;
                all++;
                if (c.state == Channel.State.LIVE || c.onChange && c.state == Channel.State.WAITING) working++;
            }
            Ui.set(summary, working + " of " + all + " working. Tap one to see more.");
        });
        return scroll(l);
    }

    private LinearLayout.LayoutParams cell(LinearLayout row) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, Ui.dp(this, 128), 1);
        if (row.getChildCount() > 0) l.leftMargin = Ui.dp(this, 10);
        return l;
    }

    private void pad(LinearLayout row, int columns) { while (row != null && row.getChildCount() < columns) row.addView(new View(this), cell(row)); }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) { Permissions.answered(this, names, results); }

    private View sensors() {
        LinearLayout l = Ui.column(this);
        List<Sensor> all = getSystemService(SensorManager.class).getSensorList(Sensor.TYPE_ALL);
        l.addView(Ui.text(this, all.size() + " in this phone. Tap one for its raw numbers.", 14, Ui.DIM));
        for (int i = 0; i < all.size(); i++) {
            int index = i;
            Sensor s = all.get(i);
            l.addView(item(s.getName().trim(), s.getStringType().trim() + "\n" + s.getVendor().trim(), () -> startActivity(new Intent(this, SensorActivity.class).putExtra("raw", index))), Ui.below(this, 8));
        }
        return scroll(l);
    }

    private View item(String name, String about, Runnable tap) {
        LinearLayout c = Ui.card(this);
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        c.setBackground(Ui.ripple(this, Ui.CARD, 14));
        c.addView(Ui.bold(this, name, 15, Ui.TEXT));
        c.addView(Ui.text(this, about, 13, Ui.DIM));
        c.setOnClickListener(v -> tap.run());
        return c;
    }

    private View recordings() {
        LinearLayout l = Ui.column(this);
        boolean on = SensorLog.running;
        l.addView(on ? Ui.plain(this, "Stop recording", () -> { SensorLog.stop(this); handler.postDelayed(this::redraw, 500); }) : Ui.main(this, "Record every sensor", () ->
                Ui.menu(this, "How often should it save?", new String[]{"Once a second, for hours or days", "10 times a second, for most things", "50 times a second, for fast movement"}, i -> {
                    SensorLog.start(this, SPEEDS[i]);
                    handler.postDelayed(this::redraw, 500);
                })));
        TextView going = Ui.text(this, "Saved as spreadsheets in Download, EverKit sensors. It carries on with the screen off. The microphone, GPS and pulse are only recorded if you've turned them on.", 14, Ui.DIM);
        l.addView(going, Ui.below(this, 12));
        live.add(() -> {
            if (SensorLog.running) Ui.set(going, "Recording for " + Ui.clock(SensorLog.seconds() * 1000) + ", " + SensorLog.rows + " rows saved");
            else if (on) redraw();
            String error = SensorLog.error;
            if (error != null) {
                SensorLog.error = null;
                new android.app.AlertDialog.Builder(this).setTitle("Recording stopped").setMessage(error).setPositiveButton("OK", null).show();
            }
        });
        String[] want = {"_id", "_display_name", "_size"};
        try (Cursor c = getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, want, "relative_path=?", new String[]{SensorLog.FOLDER}, "date_added DESC")) {
            while (c != null && c.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0));
                String name = c.getString(1);
                l.addView(item(name.replace(".csv", ""), Formatter.formatShortFileSize(this, c.getLong(2)), () -> options(uri, name)), Ui.below(this, 8));
            }
        }
        return scroll(l);
    }

    private void options(Uri uri, String name) {
        Ui.menu(this, name, new String[]{"Share", "Open", "Delete"}, i -> {
            if (i == 2) {
                if (SensorLog.running) Toast.makeText(this, "Stop recording first", Toast.LENGTH_SHORT).show();
                else Ui.confirm(this, "Delete " + name + "? It can't be undone.", "Delete", () -> { getContentResolver().delete(uri, null, null); redraw(); });
                return;
            }
            Intent x = i == 0 ? new Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri) : new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/csv");
            x.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivity(i == 0 ? Intent.createChooser(x, null) : x);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "No app on this phone opens spreadsheets", Toast.LENGTH_LONG).show();
            }
        });
    }
}
