package com.gillcentre;

import java.util.Random;

/** The maths behind Synth: a tone for each ear plus rain or noise. Plain Java, so it can be measured on a PC. */
final class Sound {
    static final int RATE = 44100, FRAMES = 4096;

    private final Random random = new Random();
    private double phaseL, phaseR, l, r, tone, hiss;
    private final double[] brown = new double[2], soft = new double[2], drop = new double[2], dropPhase = new double[2], dropStep = new double[2];

    Sound(double left, double right) { l = left; r = right; }

    /** Fills a stereo buffer, gliding from the previous settings to these over its length. */
    void fill(short[] out, double left, double right, double toneTo, double hissTo, String kind) {
        double tone1 = step(tone, toneTo), hiss1 = step(hiss, hissTo);
        for (int i = 0; i < FRAMES; i++) {
            double k = i / (double) FRAMES;
            phaseL += (l + (left - l) * k) / RATE;
            phaseR += (r + (right - r) * k) / RATE;
            double tv = tone + (tone1 - tone) * k, hv = hiss + (hiss1 - hiss) * k;
            for (int ch = 0; ch < 2; ch++) {
                double v = Math.sin(2 * Math.PI * (ch == 0 ? phaseL : phaseR)) * tv * 0.5;
                if (hv > 0) v += noise(ch, kind) * hv * 0.7;
                out[i * 2 + ch] = (short) (Math.max(-1, Math.min(1, v)) * 32000);
            }
        }
        phaseL %= 1;
        phaseR %= 1;
        l = left; r = right; tone = tone1; hiss = hiss1;
    }

    private double noise(int ch, String kind) {
        double w = random.nextDouble() * 2 - 1;
        brown[ch] = (brown[ch] + 0.02 * w) / 1.02;
        if (kind.equals("brown")) return brown[ch] * 3.2;
        if (!kind.equals("rain")) return w * 0.4;
        soft[ch] += 0.35 * (w - soft[ch]);
        if (random.nextInt(2600) == 0) { // a drop landing close by
            drop[ch] = 0.15 + 0.35 * random.nextDouble();
            dropStep[ch] = (900 + 2600 * random.nextDouble()) / RATE;
            dropPhase[ch] = 0;
        }
        dropPhase[ch] += dropStep[ch];
        drop[ch] *= 0.9965;
        return soft[ch] * 0.45 + brown[ch] * 0.9 + Math.sin(2 * Math.PI * dropPhase[ch]) * drop[ch] * 0.35;
    }

    /** About a second from silence to full. */
    private static double step(double from, double to) { return from + Math.max(-0.1, Math.min(0.1, to - from)); }
}
