package kz.rokid.guitar;

/** Plucked string (Karplus-Strong), metronome click, slow playback without pitch change. Pure Java. */
final class Sound {
    static final int RATE = 22050;

    private Sound() {}

    static float[] pluck(double freq, double seconds, int rate, long seed) {
        float[] out = new float[(int) (seconds * rate)];
        double period = rate / freq - 0.5;
        int n = (int) period;
        double frac = period - n, c = (1 - frac) / (1 + frac); // all-pass for the fractional part
        double[] line = new double[n];
        java.util.Random r = new java.util.Random(seed);
        double prev = 0;
        for (int i = 0; i < n; i++) {
            double v = r.nextDouble() * 2 - 1;
            prev += 0.45 * (v - prev); // softer attack
            line[i] = prev;
        }
        double last = 0, ax = 0, ay = 0, damp = Math.pow(0.001, 1 / (freq * 3.2));
        for (int i = 0, p = 0; i < out.length; i++) {
            double x = line[p], lp = 0.5 * (x + last) * damp;
            last = x;
            double y = c * lp + ax - c * ay;
            ax = lp;
            ay = y;
            line[p] = y;
            p = p + 1 == n ? 0 : p + 1;
            double fade = Math.min(1, (out.length - i) / (0.05 * rate));
            out[i] = (float) (x * fade);
        }
        return out;
    }

    /** 3.2 kHz: above what the ear listens to, so it does not spoil note detection. */
    static float[] click(boolean strong) {
        float[] o = new float[RATE / 40];
        for (int i = 0; i < o.length; i++) {
            o[i] = (float) (Math.sin(2 * Math.PI * (strong ? 4200 : 3200) * i / RATE) * Math.exp(-i / 90.0) * (strong ? 0.9 : 0.6));
        }
        return o;
    }

    /** WSOLA: speed 0.5 = twice as slow, same pitch. */
    static short[] stretch(short[] in, int len, double speed) {
        if (speed > 0.995) return java.util.Arrays.copyOf(in, len);
        int hop = 400, search = 240, win = hop * 2;
        int outLen = (int) (len / speed);
        float[] acc = new float[outLen + win];
        int prev = 0;
        for (int o = 0; o < outLen; o += hop) {
            int want = (int) (o * speed), at = want;
            if (o > 0) {
                double best = -1e30;
                for (int s = -search; s <= search; s += 4) {
                    double c = corr(in, len, want + s, prev + hop, hop);
                    if (c > best) {
                        best = c;
                        at = want + s;
                    }
                }
                int mid = at;
                for (int s = -3; s <= 3; s++) {
                    double c = corr(in, len, mid + s, prev + hop, hop);
                    if (c > best) {
                        best = c;
                        at = mid + s;
                    }
                }
            }
            for (int i = 0; i < win; i++) {
                int k = at + i;
                if (k < 0 || k >= len) continue;
                double w = o == 0 && i < hop ? 1 : 0.5 - 0.5 * Math.cos(Math.PI * i / hop);
                acc[o + i] += in[k] * w;
            }
            prev = at;
        }
        short[] out = new short[outLen];
        for (int i = 0; i < outLen; i++) out[i] = (short) Math.max(-32768, Math.min(32767, acc[i]));
        return out;
    }

    private static double corr(short[] x, int len, int a, int b, int n) {
        if (a < 0 || b < 0 || a + n > len || b + n > len) return -1e29;
        double ab = 0, aa = 1;
        for (int i = 0; i < n; i += 2) {
            ab += (double) x[a + i] * x[b + i];
            aa += (double) x[a + i] * x[a + i];
        }
        return ab / Math.sqrt(aa);
    }
}
