package com.gillcentre;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** Draws a channel's recent history. */
final class Chart {
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    double low, high; // the scale used by the last drawing

    /** The first series takes the channel's own colour, the rest are told apart by these. */
    static int colour(Channel c, int i) {
        return i == 0 ? c.colour : new int[]{0xFFEF4444, 0xFF22C55E, 0xFF3B82F6, 0xFFF59E0B, 0xFFA855F7}[(i - 1) % 5];
    }

    Chart(float width) {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeWidth(width);
    }

    /** Returns false if there was nothing to draw. */
    boolean draw(Canvas canvas, Channel c, int series, float left, float top, float right, float bottom, long end, long window) {
        synchronized (c) {
            int from = c.find(end - window), to = c.find(end + 1), size = c.times.length;
            if (c.onChange && from > 0) from--; // the value held at the left edge
            if (from >= to) return false;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (int s = 0; s < series; s++) {
                double zero = c.zero(s);
                for (int i = from; i < to; i++) {
                    double v = c.history[s][(c.start + i) % size] - zero;
                    if (v < lo) lo = v;
                    if (v > hi) hi = v;
                }
            }
            double spare = Math.max(0, c.minimumRange - (hi - lo)) / 2 + (hi - lo) * 0.06;
            low = lo - spare;
            high = hi + spare;
            float width = right - left, tall = bottom - top;
            long gap = Math.max(Channel.SECOND, 4 * c.period);
            for (int s = series - 1; s >= 0; s--) {
                double zero = c.zero(s);
                float lastY = 0, lastX = 0, minimum = 0, maximum = 0;
                long before = 0;
                int column = Integer.MIN_VALUE;
                path.rewind();
                for (int i = from; i < to; i++) {
                    int at = (c.start + i) % size;
                    long t = c.times[at];
                    float x = Math.max(left, left + width * (float) ((double) (t - (end - window)) / window));
                    float y = bottom - tall * (float) ((c.history[s][at] - zero - low) / (high - low));
                    boolean fresh = i == from || !c.onChange && t - before > gap || c.wraps && Math.abs(c.history[s][at] - c.history[s][(at + size - 1) % size]) > 180;
                    if (fresh) path.moveTo(x, y);
                    else if (c.onChange) {
                        path.lineTo(x, lastY);
                        path.lineTo(x, y);
                    } else if ((int) x != column) {
                        path.lineTo(x, y);
                        minimum = maximum = y;
                    } else { // several readings share this column of pixels: show their full spread
                        if (y < minimum) path.lineTo(x, minimum = y);
                        if (y > maximum) path.lineTo(x, maximum = y);
                    }
                    if (fresh) minimum = maximum = y;
                    column = (int) x;
                    lastX = x;
                    lastY = y;
                    before = t;
                }
                if (c.onChange && lastX < right) path.lineTo(right, lastY);
                line.setColor(colour(c, s));
                canvas.drawPath(path, line);
            }
            return true;
        }
    }
}
