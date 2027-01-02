package kz.rokid.guitar;

import java.util.ArrayList;
import java.util.List;

/**
 * "Снятие": finds the leading voice in a recording and writes it as a tab.
 * Per frame: how well each fretboard note explains the spectrum (harmonic sum) plus YIN; then the
 * best path through time (Viterbi), then repeated notes are split at their attacks. Pure Java.
 */
final class Transcriber {
    static final int HOP = 320; // 20 ms
    private static final int WIN = 2048, FFT = 4096;

    private Transcriber() {}

    /** lowest: notes below it are ignored (a solo over an accompaniment); 0 = the whole neck. */
    static Tab transcribe(short[] pcm, int len, Tuning tuning, double a4, int lowest) {
        float[] x = new float[len];
        for (int i = 0; i < len; i++) x[i] = pcm[i];
        int frames = Math.max(0, (len - WIN) / HOP);
        int lo = Math.max(lowest, tuning.midi[0]), n = tuning.midi[5] + 22 - lo + 1;
        double[][] sal = new double[frames][n + 1];
        double[] rms = new double[frames];
        double loud = 0;
        Dsp.Fft fft = new Dsp.Fft(FFT);
        double[] mag = new double[FFT / 2], pk = new double[FFT / 2], d = Dsp.yinBuffer();
        Dsp.Pitch yin = new Dsp.Pitch();
        double bin = (double) Dsp.RATE / FFT;
        for (int f = 0; f < frames; f++) {
            int at = f * HOP;
            rms[f] = Dsp.rms(x, at + WIN / 2 - 400, 800);
            loud = Math.max(loud, rms[f]);
            fft.magnitude(x, at, WIN, mag);
            for (int k = 1; k + 1 < pk.length; k++) {
                pk[k] = mag[k] >= mag[k - 1] && mag[k] > mag[k + 1] ? Math.sqrt(mag[k]) : 0;
            }
            double top = 1e-9;
            for (int i = 0; i < n; i++) {
                double f0 = Tuning.freq(lo + i, a4), s = 0, w = 1;
                for (int h = 1; h <= 9; h++, w *= 0.82) {
                    double c = f0 * h / bin, tol = Math.max(1.1, c * 0.02);
                    if (f0 * h > 4500) break;
                    double best = 0;
                    for (int k = (int) Math.ceil(c - tol); k <= c + tol && k < pk.length; k++) {
                        best = Math.max(best, pk[k] * (1 - 0.35 * Math.abs(k - c) / tol));
                    }
                    s += best * w;
                }
                sal[f][i] = s;
                top = Math.max(top, s);
            }
            Dsp.yin(x, at, d, yin);
            int y = yin.freq > 0 ? (int) Math.round(Tuning.midiOf(yin.freq, a4)) - lo : -1;
            for (int i = 0; i < n; i++) sal[f][i] = Math.pow(sal[f][i] / top, 2);
            if (y >= 0 && y < n && yin.clarity > 0.6) sal[f][y] += 0.9 * (yin.clarity - 0.5);
        }
        double[] sorted = rms.clone();
        java.util.Arrays.sort(sorted);
        double floor = frames > 0 ? sorted[frames / 20] : 0;
        double gate = Math.max(loud * 0.045, Math.min(floor * 2.5, loud * 0.15));
        for (int f = 0; f < frames; f++) sal[f][n] = rms[f] < gate ? 3 : 0.3;
        int[] path = viterbi(sal, n);

        Tab tab = new Tab();
        tab.tuning = tuning;
        tab.bpm = 60;
        tab.bar = 0;
        tab.recorded = true;
        List<Integer> midi = new ArrayList<Integer>();
        int f = 0;
        while (f < frames) {
            int s = path[f], e = f;
            if (s == n) {
                f++;
                continue;
            }
            while (e < frames && path[e] == s) e++;
            int start = f;
            for (int k = f + 4; k < e - 3; k++) {
                if (k - start >= 5 && attack(rms, k)) {
                    add(tab, midi, start, k, lo + s);
                    start = k;
                    k += 3;
                }
            }
            add(tab, midi, start, e, lo + s);
            f = e;
        }
        int[] m = new int[midi.size()];
        for (int i = 0; i < m.length; i++) m[i] = midi.get(i);
        Tab.finger(tab.notes, m, tuning);
        return tab;
    }

    /** Level jumps within 40-60 ms. */
    private static boolean attack(double[] rms, int k) {
        if (k < 2 || k + 2 >= rms.length) return false;
        double before = Math.min(rms[k - 1], rms[k - 2]), after = Math.max(rms[k + 1], rms[k + 2]);
        return after > before * 1.45 && rms[k + 1] > rms[k] * 0.98;
    }

    private static void add(Tab tab, List<Integer> midi, int from, int to, int note) {
        if (to - from < 4) return; // shorter than 80 ms: a slip between notes
        // the window is centred 64 ms after the frame start
        double shift = WIN / 2.0 / Dsp.RATE;
        double t = from * (double) HOP / Dsp.RATE + shift, d = (to - from) * (double) HOP / Dsp.RATE;
        tab.notes.add(new Tab.Note(t, d, 0, 0));
        midi.add(note);
    }

    private static int[] viterbi(double[][] e, int silent) {
        int t = e.length;
        int[] path = new int[t];
        if (t == 0) return path;
        int s = e[0].length;
        double[] v = e[0].clone();
        int[][] back = new int[t][s];
        for (int i = 1; i < t; i++) {
            int top = 0;
            for (int k = 0; k < s; k++) if (v[k] > v[top]) top = k;
            double[] w = new double[s];
            for (int k = 0; k < s; k++) {
                double stay = v[k], jump = v[top] - (k == silent || top == silent ? 0.8 : 1.6);
                back[i][k] = stay >= jump ? k : top;
                w[k] = Math.max(stay, jump) + e[i][k];
            }
            v = w;
        }
        int best = 0;
        for (int k = 0; k < s; k++) if (v[k] > v[best]) best = k;
        for (int i = t - 1; i >= 0; i--) {
            path[i] = best;
            best = back[i][best];
        }
        return path;
    }
}
