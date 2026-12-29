package com.gillcentre;

import java.util.Arrays;
import java.util.Locale;

/** One reading on the dashboard: its latest values, the last few minutes, and running statistics. Plain Java, so it can be tested on a PC. */
final class Channel {
    static final long SECOND = 1_000_000_000L, HISTORY = 300 * SECOND;

    enum State {OFF, NO_PERMISSION, MISSING, BLOCKED, WAITING, LIVE, STALLED}

    interface Format {
        String of(double[] values);
    }

    // What it is
    final String id, group, title, unit, help;
    final String[] series;
    final int colour, shown; // the first few series are charted, the rest are only recorded
    final long period; // nanoseconds between readings
    int decimals = 1, headline;
    double minimumRange = 1;
    boolean onChange;  // only reports when something changes, so silence is normal
    boolean onDemand;  // stays off until asked for
    boolean wraps;     // an angle that jumps from 360 to 0
    String permission, hardware = "";
    Format format;

    // How it's going. Written by the hub.
    volatile boolean enabled = true;
    volatile State state = State.WAITING;
    volatile String note = "";

    // Readings. Guarded by this object's lock.
    final long[] times;
    final float[][] history;
    int start, count;
    private double[] latest;
    private long latestAt = Long.MIN_VALUE;
    private final double[] zero, low, high, sum;
    private long total;

    Channel(String id, String group, String title, String unit, int colour, long period, int shown, String help, String... series) {
        this.id = id;
        this.group = group;
        this.title = title;
        this.unit = unit;
        this.colour = colour;
        this.period = period;
        this.shown = shown;
        this.help = help;
        this.series = series;
        int size = (int) Math.min(45000, HISTORY / period * 3 / 2 + 2);
        times = new long[size];
        history = new float[shown][size];
        zero = new double[shown];
        low = new double[shown];
        high = new double[shown];
        sum = new double[shown];
        resetStatistics();
    }

    /** Adds a reading. Returns false if it was unusable or came too soon after the last. */
    synchronized boolean push(long time, double... values) {
        if (values.length < series.length) return false;
        for (int i = 0; i < shown; i++) if (Double.isNaN(values[i]) || Double.isInfinite(values[i])) return false;
        if (latest != null && time - latestAt < period / 2) return false;
        int at = (start + count) % times.length;
        if (count == times.length) start = (start + 1) % times.length;
        else count++;
        times[at] = time;
        for (int i = 0; i < shown; i++) {
            history[i][at] = (float) values[i];
            low[i] = Math.min(low[i], values[i]);
            high[i] = Math.max(high[i], values[i]);
            sum[i] += values[i];
        }
        total++;
        latest = Arrays.copyOf(values, series.length);
        latestAt = time;
        return true;
    }

    /** The latest readings, or null if there are none yet. */
    synchronized double[] latest() {
        return latest == null ? null : latest.clone();
    }

    synchronized long latestAt() {
        return latestAt;
    }

    /** Position of the first reading at or after this time, counting from the oldest. */
    int find(long time) {
        int lo = 0, hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (times[(start + mid) % times.length] < time) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** Readings per second over the last three seconds. */
    synchronized double rate(long now) {
        return (count - find(now - 3 * SECOND)) / 3.0;
    }

    synchronized double zero(int i) {
        return zero[i];
    }

    synchronized boolean zeroed() {
        for (double z : zero) if (z != 0) return true;
        return false;
    }

    /** Makes the current reading count as zero, or undoes that. Recordings keep the true values. */
    synchronized void toggleZero() {
        if (zeroed()) Arrays.fill(zero, 0);
        else if (latest != null) System.arraycopy(latest, 0, zero, 0, shown);
    }

    synchronized void resetStatistics() {
        Arrays.fill(low, Double.POSITIVE_INFINITY);
        Arrays.fill(high, Double.NEGATIVE_INFINITY);
        Arrays.fill(sum, 0);
        total = 0;
    }

    /** Lowest, average and highest of one series, or null before the first reading. */
    synchronized double[] statistics(int i) {
        return total == 0 ? null : new double[]{low[i] - zero[i], sum[i] / total - zero[i], high[i] - zero[i]};
    }

    synchronized void clear() {
        start = count = 0;
        latest = null;
        latestAt = Long.MIN_VALUE;
        resetStatistics();
    }

    String number(double v) {
        String s = String.format(Locale.US, "%." + decimals + "f", v);
        return s.matches("-0(\\.0*)?") ? s.substring(1) : s;
    }

    /** The main reading in words, or why there isn't one. */
    String text() {
        switch (state) {
            case OFF: return "Off";
            case NO_PERMISSION: return "Tap to allow";
            case MISSING: return "Not available";
            case BLOCKED: return note;
            case STALLED: return "No signal";
        }
        double[] v = latest();
        if (v == null) return onChange ? "No change yet" : "Waiting…";
        boolean zeroed = zeroed();
        if (format != null && !zeroed) return format.of(v);
        return number(v[headline] - (headline < shown ? zero(headline) : 0)) + (unit.isEmpty() ? "" : " " + unit);
    }
}
