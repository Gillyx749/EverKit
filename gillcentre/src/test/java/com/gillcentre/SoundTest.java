package com.gillcentre;

public class SoundTest {
    /** Strength of one frequency in one ear. */
    static double at(short[] s, int ch, double hz) {
        double a = 0, b = 0; int n = s.length / 2;
        for (int i = 0; i < n; i++) { double w = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / n), p = 2 * Math.PI * hz * i / Sound.RATE; a += w * s[i * 2 + ch] * Math.cos(p); b += w * s[i * 2 + ch] * Math.sin(p); }
        return Math.hypot(a, b) * 4 / n / 32000;
    }
    static short[] make(double l, double r, double t, double h, String kind, int blocks) {
        Sound s = new Sound(l, r); short[] all = new short[blocks * Sound.FRAMES * 2], one = new short[Sound.FRAMES * 2];
        for (int i = 0; i < 15; i++) s.fill(one, l, r, t, h, kind);
        for (int i = 0; i < blocks; i++) { s.fill(one, l, r, t, h, kind); System.arraycopy(one, 0, all, i * one.length, one.length); }
        return all;
    }
    @org.junit.Test public void works() {
        boolean ok = true;
        for (double[] f : new double[][]{{200, 206}, {432.5, 440}, {20, 1000}}) {
            short[] s = make(f[0], f[1], 1, 0, "", 108); // ten seconds
            double ll = at(s, 0, f[0]), lr = at(s, 0, f[1]), rr = at(s, 1, f[1]), rl = at(s, 1, f[0]);
            System.out.printf("left %.1f Hz: %.3f (other tone %.4f)   right %.1f Hz: %.3f (other tone %.4f)%n", f[0], ll, lr, f[1], rr, rl);
            ok &= Math.abs(ll - 0.5) < 0.01 && Math.abs(rr - 0.5) < 0.01 && lr < 0.001 && rl < 0.001;
            int jump = 0; for (int i = 2; i < s.length; i++) jump = Math.max(jump, Math.abs(s[i] - s[i - 2]));
            double most = 16000 * 2 * Math.PI * f[1] / Sound.RATE; ok &= jump < most * 1.02; // a click would be a bigger jump than the wave itself makes
        }
        for (String k : new String[]{"white", "brown", "rain"}) {
            short[] s = make(200, 206, 0, 1, k, 108); double sum = 0; int peak = 0, clipped = 0;
            for (short v : s) { sum += (double) v * v; peak = Math.max(peak, Math.abs(v)); if (Math.abs(v) >= 32000) clipped++; }
            System.out.printf("%s: loudness %.3f, peak %.2f, clipped %d%n", k, Math.sqrt(sum / s.length) / 32000, peak / 32000.0, clipped);
            ok &= clipped == 0 && sum > 0;
        }
        System.out.println(ok ? "PASS" : "FAIL"); if (!ok) throw new AssertionError("sound");
    }
}
