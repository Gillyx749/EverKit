package com.gillcentre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/** One reading on the dashboard: a light for its state, the number, and the last fifteen seconds. */
final class Tile extends View {
    final Channel channel;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Chart chart;

    Tile(Context c, Channel channel) {
        super(c);
        this.channel = channel;
        chart = new Chart(Ui.dp(c, 1.5f));
        setBackground(Ui.ripple(c, Ui.CARD, 14));
    }

    static int light(Channel c) {
        if (c.onChange && c.state == Channel.State.WAITING) return Ui.ACCENT; // working, with nothing to report
        switch (c.state) {
            case LIVE: return Ui.ACCENT;
            case STALLED: return Ui.BAD;
            case WAITING: case NO_PERMISSION: case BLOCKED: return Ui.WARM;
            default: return 0xFF55555E;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Context c = getContext();
        float pad = Ui.dp(c, 14), width = getWidth() - 2 * pad, sp = getResources().getDisplayMetrics().scaledDensity;
        text.setColor(light(channel));
        canvas.drawCircle(getWidth() - pad - Ui.dp(c, 3), pad + 6 * sp, Ui.dp(c, 3.5f), text);
        text.setColor(Ui.DIM);
        text.setTextSize(14 * sp);
        canvas.drawText(TextUtils.ellipsize(channel.title, text, width - Ui.dp(c, 14), TextUtils.TruncateAt.END).toString(), pad, pad + 11 * sp, text);
        String value = channel.text();
        boolean good = channel.state == Channel.State.LIVE;
        text.setColor(good ? Ui.TEXT : Ui.DIM);
        text.setTextSize((good ? 23 : 17) * sp);
        float wide = text.measureText(value);
        if (wide > width) text.setTextSize(text.getTextSize() * width / wide);
        canvas.drawText(value, pad, pad + 40 * sp, text);
        if (channel.state != Channel.State.OFF && channel.state != Channel.State.MISSING)
            chart.draw(canvas, channel, channel.series[0].equals("Total") ? 1 : channel.shown, pad, pad + 50 * sp, getWidth() - pad, getHeight() - pad, SystemClock.elapsedRealtimeNanos(), 15 * Channel.SECOND);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setText(channel.title + ", " + channel.text());
    }
}
