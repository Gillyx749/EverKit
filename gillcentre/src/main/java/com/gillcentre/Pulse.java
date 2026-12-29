package com.gillcentre;

/**
 * Turns the heart-rate light's raw signal into a wave and beats per minute. It gives no number unless
 * the signal clearly repeats, so a missing finger or a moving one shows nothing rather than a guess.
 */
final class Pulse {
    private static final int SIZE = 700; // about seven seconds
    private final double[] wave = new double[SIZE];
    private final long[] times = new long[SIZE];
    private int n;
    private double slow = Double.NaN, smooth, candidate, bpm = Double.NaN;
    private long checkedAt;

    /** Returns {wave, bpm}. The rate is NaN until it's known. */
    double[] add(long time, double raw) {
        if (Double.isNaN(slow) || Math.abs(raw - slow) > Math.abs(slow) * 0.2 || n > 0 && time - times[(n - 1) % SIZE] > 500_000_000L) {
            slow = raw; // a finger arrived or left
            smooth = candidate = 0;
            bpm = Double.NaN;
            n = 0;
            checkedAt = time;
        }
        slow += (raw - slow) * 0.03;
        smooth += (slow - raw - smooth) * 0.3; // flipped, because blood absorbs light
        wave[n % SIZE] = smooth;
        times[n % SIZE] = time;
        n++;
        if (n >= SIZE && time - checkedAt >= 1_000_000_000L) {
            checkedAt = time;
            double found = measure();
            boolean steady = Math.abs(found - candidate) < candidate * 0.12;
            candidate = Double.isNaN(found) ? 0 : found;
            bpm = steady ? found : Double.NaN;
        }
        return new double[]{smooth, bpm};
    }

    /** Finds how far the wave must be shifted to line up with itself. */
    private double measure() {
        double[] w = new double[SIZE];
        double mean = 0;
        for (int i = 0; i < SIZE; i++) mean += w[i] = wave[(n + i) % SIZE];
        mean /= SIZE;
        for (int i = 0; i < SIZE; i++) w[i] -= mean;
        double step = (times[(n - 1) % SIZE] - times[n % SIZE]) / 1e9 / (SIZE - 1);
        if (step <= 0) return Double.NaN;
        int from = Math.max(2, (int) (60 / 200.0 / step)), to = Math.min(SIZE / 2, (int) (60 / 38.0 / step));
        double[] match = new double[to + 2];
        double best = 0;
        for (int lag = from - 1; lag <= to + 1; lag++) {
            double ab = 0, aa = 0, bb = 0;
            for (int i = 0; i + lag < SIZE; i++) {
                ab += w[i] * w[i + lag];
                aa += w[i] * w[i];
                bb += w[i + lag] * w[i + lag];
            }
            match[lag] = ab / Math.sqrt(aa * bb + 1e-12);
            if (lag >= from && lag <= to && match[lag] >= match[lag - 1]) best = Math.max(best, match[lag]);
        }
        if (best < 0.6) return Double.NaN;
        for (int lag = from; lag <= to; lag++) // the first good peak is one beat; later ones are two or three
            if (match[lag] > 0.85 * best && match[lag] >= match[lag - 1] && match[lag] >= match[lag + 1]) return 60 / (lag * step);
        return Double.NaN;
    }
}
