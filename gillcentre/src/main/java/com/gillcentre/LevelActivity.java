package com.gillcentre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import java.util.Locale;

/** A bubble level that works flat or on edge, and a compass. */
public class LevelActivity extends Page implements SensorEventListener {
    private SensorManager sensors;
    private View dial;
    private float x, y, z = 9.8f, heading, zeroX, zeroY;
    private int accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;

    @Override protected void onCreate(Bundle state) {
        setup("Level and compass", "Level", "Compass");
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sensors = getSystemService(SensorManager.class);
    }

    @Override protected void onResume() {
        super.onResume();
        for (int type : new int[]{Sensor.TYPE_GRAVITY, Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_MAGNETIC_FIELD}) {
            Sensor s = sensors.getDefaultSensor(type);
            if (s != null) sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_UI);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        sensors.unregisterListener(this);
    }

    @Override View show(int tab) {
        LinearLayout l = Ui.column(this);
        dial = tab == 0 ? new Level(this) : new Compass(this);
        l.addView(dial, new LinearLayout.LayoutParams(-1, 0, 1));
        if (tab == 0) {
            int p = Ui.dp(this, 16);
            l.setPadding(p, 0, p, p);
            boolean set = zeroX != 0 || zeroY != 0;
            l.addView(Ui.plain(this, set ? "Undo zero" : "Zero here", () -> {
                zeroX = set ? 0 : x;
                zeroY = set ? 0 : y;
                redraw();
            }));
        }
        return l;
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_GRAVITY) {
            x += (e.values[0] - x) * 0.5f;
            y += (e.values[1] - y) * 0.5f;
            z = e.values[2];
        } else if (e.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            float[] rotation = new float[9], angles = new float[3];
            SensorManager.getRotationMatrixFromVector(rotation, e.values);
            SensorManager.getOrientation(rotation, angles);
            heading = (float) (Math.toDegrees(angles[0]) + 360) % 360;
        }
        dial.invalidate();
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { if (s.getType() == Sensor.TYPE_MAGNETIC_FIELD) accuracy = a; }

    private abstract static class Dial extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;

        Dial(Context c) {
            super(c);
            d = Ui.dp(c, 1);
            paint.setTextAlign(Paint.Align.CENTER);
        }

        void text(Canvas canvas, String s, float size, float x, float y, int colour) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(size * d);
            paint.setColor(colour);
            canvas.drawText(s, x, y, paint);
        }
    }

    private final class Level extends Dial {
        Level(Context c) { super(c); }

        @Override protected void onDraw(Canvas canvas) {
            boolean flat = Math.abs(z) > 7;
            float ax = flat ? x - zeroX : x, ay = flat ? y - zeroY : y;
            double angle = flat ? Math.toDegrees(Math.atan2(Math.hypot(ax, ay), Math.abs(z)))
                    : Math.abs(Math.toDegrees(Math.abs(y) > Math.abs(x) ? Math.atan(x / y) : Math.atan(y / x)));
            int colour = angle < 0.5 ? Ui.ACCENT : Ui.WARM;
            float cx = getWidth() / 2f, r = Math.min(getWidth() * 0.4f, getHeight() * 0.32f), cy = r + 24 * d;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * d);
            paint.setColor(0xFF45505E);
            if (flat) {
                canvas.drawCircle(cx, cy, r, paint);
                canvas.drawCircle(cx, cy, 30 * d, paint);
                float reach = (r - 24 * d) / 3f; // the edge is about 18 degrees
                double size = Math.hypot(ax, ay), scale = Math.min(size, 3) / Math.max(size, 1e-6);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(colour);
                canvas.drawCircle(cx + (float) (ax * scale) * reach, cy - (float) (ay * scale) * reach, 24 * d, paint);
            } else {
                canvas.drawLine(cx - r, cy, cx + r, cy, paint);
                paint.setColor(colour);
                paint.setStrokeWidth(4 * d);
                double tilt = Math.atan2(x, y); // stays level with the ground as the phone turns
                float dx = (float) Math.cos(tilt) * r, dy = (float) Math.sin(tilt) * r;
                canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, paint);
            }
            text(canvas, String.format(Locale.US, "%.1f°", angle), 48, cx, cy + r + 66 * d, colour);
            text(canvas, flat ? angle < 0.5 ? "Level" : "Lying flat" : angle < 0.5 ? "Straight" : "On edge", 16, cx, cy + r + 94 * d, Ui.DIM);
        }
    }

    private final class Compass extends Dial {
        private final Path needle = new Path();

        Compass(Context c) { super(c); }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, r = Math.min(getWidth() * 0.42f, getHeight() * 0.34f), cy = r + 32 * d;
            needle.rewind();
            needle.moveTo(cx, cy - r - 4 * d);
            needle.lineTo(cx - 9 * d, cy - r - 20 * d);
            needle.lineTo(cx + 9 * d, cy - r - 20 * d);
            needle.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.ACCENT);
            canvas.drawPath(needle, paint);
            canvas.save();
            canvas.rotate(-heading, cx, cy);
            for (int a = 0; a < 360; a += 5) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth((a % 90 == 0 ? 3 : 1.5f) * d);
                paint.setColor(a % 30 == 0 ? Ui.TEXT : 0xFF5A6675);
                canvas.drawLine(cx, cy - r, cx, cy - r + (a % 30 == 0 ? 16 : 9) * d, paint);
                if (a % 45 == 0) {
                    paint.setTypeface(Typeface.DEFAULT_BOLD);
                    text(canvas, Hub.POINTS[a / 45], a % 90 == 0 ? 24 : 15, cx, cy - r + 44 * d, a == 0 ? Ui.BAD : a % 90 == 0 ? Ui.TEXT : Ui.DIM);
                    paint.setTypeface(Typeface.DEFAULT);
                }
                canvas.rotate(5, cx, cy);
            }
            canvas.restore();
            text(canvas, String.format(Locale.US, "%d°", Math.round(heading) % 360), 44, cx, cy + 8 * d, Ui.TEXT);
            text(canvas, Hub.POINTS[Math.round(heading / 45) % 8], 18, cx, cy + 34 * d, Ui.DIM);
            boolean poor = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW;
            text(canvas, poor ? "Move the phone in a figure of eight to set it right" : "Hold the phone flat", 15, cx, cy + r + 40 * d, poor ? Ui.WARM : Ui.TEXT);
            text(canvas, "Magnetic north. Keep away from metal and magnets.", 13, cx, cy + r + 64 * d, Ui.DIM);
        }
    }
}
