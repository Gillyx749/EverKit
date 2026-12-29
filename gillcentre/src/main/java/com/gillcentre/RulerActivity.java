package com.gillcentre;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/** A ruler down the left edge of the screen, with a line to drag. */
public class RulerActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(new Ruler(this));
    }

    private static final class Ruler extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float millimetre;
        private float marker = -1;

        Ruler(Activity a) {
            super(a);
            DisplayMetrics m = new DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
            millimetre = m.ydpi / 25.4f; // already allows for the S10 drawing at a lower resolution
            paint.setTextSize(Ui.dp(a, 18));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (marker < 0) marker = millimetre * 50;
            paint.setColor(Ui.TEXT);
            paint.setStrokeWidth(Ui.dp(getContext(), 1));
            for (int i = 0; i * millimetre < getHeight(); i++) {
                float y = i * millimetre, length = i % 10 == 0 ? 72 : i % 5 == 0 ? 48 : 28;
                canvas.drawLine(0, y, Ui.dp(getContext(), length), y, paint);
                if (i % 10 == 0 && i > 0) canvas.drawText(String.valueOf(i / 10), Ui.dp(getContext(), 80), y + paint.getTextSize() / 3, paint);
            }
            paint.setColor(Ui.WARM);
            paint.setStrokeWidth(Ui.dp(getContext(), 2));
            canvas.drawLine(0, marker, getWidth(), marker, paint);
            float size = paint.getTextSize();
            paint.setTextSize(size * 2);
            canvas.drawText(String.format(Locale.US, "%.1f cm", marker / millimetre / 10), getWidth() - Ui.dp(getContext(), 140),
                    Math.max(marker - Ui.dp(getContext(), 8), size * 2), paint);
            paint.setTextSize(size);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            marker = Math.max(0, Math.min(getHeight(), e.getY()));
            invalidate();
            return true;
        }
    }
}
