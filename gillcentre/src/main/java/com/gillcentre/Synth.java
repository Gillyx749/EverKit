package com.gillcentre;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** Makes sound from scratch: a different tone for each ear, plus rain or noise. Every change glides, so nothing clicks. */
final class Synth {
    private static final int RATE = Sound.RATE, FRAMES = Sound.FRAMES;

    volatile double left = 200, right = 206; // hertz
    volatile float toneVolume, noiseVolume;  // 0 to 1
    volatile String noise = "";              // white, brown, rain
    private volatile boolean running;
    private Thread thread;

    void start(int usage) {
        if (running) return;
        running = true;
        thread = new Thread(() -> play(usage), "synth");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Fades out and ends. */
    void stop() { running = false; }

    private void play(int usage) {
        AudioTrack track;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(FRAMES * 4 * 4).build();
            track.play();
        } catch (RuntimeException e) {
            running = false;
            return;
        }
        short[] out = new short[FRAMES * 2];
        Sound sound = new Sound(left, right);
        for (boolean last = false; !last; ) {
            last = !running;
            sound.fill(out, left, right, last ? 0 : toneVolume, last ? 0 : noiseVolume, noise);
            if (track.write(out, 0, out.length) < 0) break;
        }
        running = false;
        try { track.stop(); } catch (IllegalStateException ignored) {}
        track.release();
    }
}
