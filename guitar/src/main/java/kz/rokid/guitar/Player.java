package kz.rokid.guitar;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/** Plays clicks and plucked notes by beats, or a recording. The position follows the sound card. */
final class Player {
    static final int CLICK = -1, CLICK_STRONG = -2;

    /** Events sorted by time. */
    static final class Seq {
        double[] beat = new double[64];
        int[] what = new int[64];
        float[] vol = new float[64];
        int n;
        double length; // beats, for the loop

        void add(double b, int w, float v) {
            if (n == beat.length) {
                beat = java.util.Arrays.copyOf(beat, n * 2);
                what = java.util.Arrays.copyOf(what, n * 2);
                vol = java.util.Arrays.copyOf(vol, n * 2);
            }
            int i = n++;
            while (i > 0 && beat[i - 1] > b) {
                beat[i] = beat[i - 1];
                what[i] = what[i - 1];
                vol[i] = vol[i - 1];
                i--;
            }
            beat[i] = b;
            what[i] = w;
            vol[i] = v;
        }
    }

    private static final int BLOCK = 441; // 20 ms
    private final Map<Integer, float[]> cache = new HashMap<Integer, float[]>();
    private volatile int session;
    private volatile AudioTrack track;
    private volatile boolean playing;
    private volatile double startBeat, beatsPerFrame, endBeat;
    double a4 = 440;
    private double cacheA4 = 440;

    boolean playing() {
        return playing;
    }

    /** Beat heard now. With a loop it keeps growing; take it modulo the length. */
    double beat() {
        AudioTrack t = track;
        long frames = 0;
        try {
            if (t != null) frames = t.getPlaybackHeadPosition() & 0xffffffffL;
        } catch (RuntimeException ignored) {
            // released just now
        }
        return startBeat + frames * beatsPerFrame;
    }

    void stop() {
        session++;
        playing = false;
    }

    private float[] voice(int what) {
        synchronized (cache) {
            if (cacheA4 != a4) {
                cache.clear();
                cacheA4 = a4;
            }
            float[] v = cache.get(what);
            if (v == null) {
                v = what < 0 ? Sound.click(what == CLICK_STRONG)
                        : Sound.pluck(Tuning.freq(what, a4), 1.8, Sound.RATE, what);
                cache.put(what, v);
            }
            return v;
        }
    }

    private static AudioTrack open(int rate) {
        int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(min, rate / 5 * 2)).build();
    }

    /** from may be negative: a count-in. loop = repeat the sequence from beat 0. */
    void play(final Seq q, final double from, final double bpm, final boolean loop) {
        final int id = ++session;
        prepare(from, bpm / 60 / Sound.RATE, loop ? Double.MAX_VALUE : q.length + 1);
        new Thread(new Runnable() {
            @Override public void run() {
                AudioTrack t = null;
                try {
                    // ready before the first beat: making a voice takes a few ms
                    for (int i = 0; i < q.n; i++) voice(q.what[i]);
                    t = begin(id, Sound.RATE);
                    if (t != null) render(id, t, q, from, loop);
                } catch (RuntimeException e) {
                    Log.w("GuitarPlayer", e);
                } finally {
                    finish(id, t);
                }
            }
        }, "guitar-play").start();
    }

    private void prepare(double from, double perFrame, double end) {
        track = null;
        startBeat = from;
        beatsPerFrame = perFrame;
        endBeat = end;
        playing = true;
    }

    private AudioTrack begin(int id, int rate) {
        AudioTrack t = open(rate);
        if (id != session) {
            t.release();
            return null;
        }
        track = t;
        t.play();
        return t;
    }

    private void finish(int id, AudioTrack t) {
        if (id == session) {
            playing = false;
            track = null;
        } else if (track == t) {
            track = null;
        }
        if (t == null) return;
        try {
            t.pause();
            t.flush();
        } catch (RuntimeException ignored) {
            // already gone
        }
        try {
            t.release();
        } catch (RuntimeException ignored) {
            // already gone
        }
    }

    private void render(int id, AudioTrack t, Seq q, double from, boolean loop) {
        float[][] v = new float[24][];
        int[] at = new int[24];
        float[] vol = new float[24];
        float[] mix = new float[BLOCK];
        short[] out = new short[BLOCK];
        long frame = 0;
        int next = 0;
        double base = 0;
        while (next < q.n && q.beat[next] < from - 1e-6) next++;
        while (id == session) {
            java.util.Arrays.fill(mix, 0);
            double endB = from + (frame + BLOCK) * beatsPerFrame;
            while (true) {
                if (next >= q.n) {
                    if (!loop || q.n == 0) break;
                    next = 0;
                    while (next < q.n && q.beat[next] < 0) next++; // the count-in plays once
                    base += q.length;
                }
                double b = base + q.beat[next];
                if (b >= endB) break;
                int off = (int) Math.max(0, (b - from) / beatsPerFrame - frame);
                int slot = 0;
                for (int i = 0; i < v.length; i++) {
                    if (v[i] == null) {
                        slot = i;
                        break;
                    }
                    if (at[i] > at[slot]) slot = i; // all busy: drop the oldest
                }
                v[slot] = voice(q.what[next]);
                at[slot] = -Math.min(off, BLOCK - 1);
                vol[slot] = q.vol[next];
                next++;
            }
            for (int s = 0; s < v.length; s++) {
                if (v[s] == null) continue;
                for (int i = 0; i < BLOCK; i++) {
                    int k = at[s] + i;
                    if (k >= 0 && k < v[s].length) mix[i] += v[s][k] * vol[s];
                }
                at[s] += BLOCK;
                if (at[s] >= v[s].length) v[s] = null;
            }
            for (int i = 0; i < BLOCK; i++) {
                double x = mix[i] * 0.8;
                out[i] = (short) (32000 * x / (1 + Math.abs(x) * 0.6)); // soft limit
            }
            if (t.write(out, 0, BLOCK) < 0) return;
            frame += BLOCK;
            if (beat() > endBeat) return;
        }
    }

    /** A recording already slowed down; time in the original's seconds = beats. */
    void playPcm(final short[] pcm, final double speed, final double from, final double to, final boolean loop) {
        final int id = ++session;
        final int a = clamp((int) (from / speed * Dsp.RATE), pcm.length);
        final int b = Math.max(a + 1, clamp((int) (to / speed * Dsp.RATE), pcm.length));
        prepare(from, speed / Dsp.RATE, loop ? Double.MAX_VALUE : to);
        new Thread(new Runnable() {
            @Override public void run() {
                AudioTrack t = null;
                try {
                    t = begin(id, Dsp.RATE);
                    int p = a;
                    while (t != null && id == session) {
                        int n = Math.min(320, b - p);
                        if (n > 0) {
                            if (t.write(pcm, p, n) < 0) break;
                            p += n;
                        } else if (loop && b - a > 1600) {
                            p = a;
                        } else {
                            long left = 2000;
                            while (beat() < endBeat - 0.02 && left > 0 && id == session) {
                                Thread.sleep(20);
                                left -= 20;
                            }
                            break;
                        }
                    }
                } catch (InterruptedException ignored) {
                    // stopped
                } catch (RuntimeException e) {
                    Log.w("GuitarPlayer", e);
                } finally {
                    finish(id, t);
                }
            }
        }, "guitar-pcm").start();
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }
}
