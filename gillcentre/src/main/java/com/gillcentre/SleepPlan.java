package com.gillcentre;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Splits the night into intervals. */
final class SleepPlan {
    private SleepPlan() {}

    /** The next time the clock shows this many minutes past midnight. */
    static long next(long now, int minutes, ZoneId zone) {
        ZonedDateTime z = Instant.ofEpochMilli(now).atZone(zone);
        long t = z.toLocalDate().atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli();
        return t > now ? t : z.toLocalDate().plusDays(1).atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli();
    }

    /** Start times: spread evenly, except where a clock time was chosen (-1 means none). The first always starts now. */
    static long[] starts(long from, long to, int[] chosen, ZoneId zone) {
        long[] s = new long[chosen.length];
        for (int i = 0; i < s.length; i++) {
            s[i] = from + (to - from) * i / s.length;
            if (i > 0 && chosen[i] >= 0) {
                long t = next(from, chosen[i], zone);
                if (t < to) s[i] = t;
            }
        }
        return s;
    }

    static int active(long[] starts, long now) {
        int best = 0;
        for (int i = 1; i < starts.length; i++)
            if (starts[i] <= now && starts[i] >= starts[best]) best = i;
        return best;
    }

    static long endOf(long[] starts, int i, long to) {
        long end = to;
        for (int j = 0; j < starts.length; j++)
            if (starts[j] > starts[i] || (starts[j] == starts[i] && j > i)) end = Math.min(end, starts[j]);
        return end;
    }
}
