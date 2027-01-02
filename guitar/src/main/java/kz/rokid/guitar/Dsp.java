package kz.rokid.guitar;

/** Signal helpers at 16 kHz: low-pass, FFT, YIN pitch. Pure Java. */
final class Dsp {
    static final int RATE = 16000;

    private Dsp() {}

    /** 4th-order low-pass (two biquads): keeps the guitar, drops the 3.2 kHz metronome click. */
    static final class LowPass {
        private final double b0, b1, b2, a1, a2;
        private final double[] z = new double[4];

        LowPass(double hz) {
            double w = 2 * Math.PI * hz / RATE, al = Math.sin(w) / (2 * 0.7071), c = Math.cos(w), a0 = 1 + al;
            b0 = (1 - c) / 2 / a0;
            b1 = (1 - c) / a0;
            b2 = b0;
            a1 = -2 * c / a0;
            a2 = (1 - al) / a0;
        }

        double step(double x) {
            double y = b0 * x + z[0];
            z[0] = b1 * x - a1 * y + z[1];
            z[1] = b2 * x - a2 * y;
            double v = b0 * y + z[2];
            z[2] = b1 * y - a1 * v + z[3];
            z[3] = b2 * y - a2 * v;
            return v;
        }
    }

    static final class Fft {
        final int n;
        private final double[] cos, sin;
        private final double[] re, im;

        Fft(int n) {
            this.n = n;
            cos = new double[n / 2];
            sin = new double[n / 2];
            re = new double[n];
            im = new double[n];
            for (int i = 0; i < n / 2; i++) {
                cos[i] = Math.cos(2 * Math.PI * i / n);
                sin[i] = -Math.sin(2 * Math.PI * i / n);
            }
        }

        /** Hann-windowed magnitude of x[from..from+len), zero padded to n. */
        void magnitude(float[] x, int from, int len, double[] mag) {
            for (int i = 0; i < n; i++) {
                int k = from + i;
                double v = i < len && k >= 0 && k < x.length ? x[k] : 0;
                re[i] = i < len ? v * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / len)) : 0;
                im[i] = 0;
            }
            for (int i = 1, j = 0; i < n; i++) {
                int bit = n >> 1;
                for (; (j & bit) != 0; bit >>= 1) j ^= bit;
                j ^= bit;
                if (i < j) {
                    double t = re[i];
                    re[i] = re[j];
                    re[j] = t;
                }
            }
            for (int len2 = 2; len2 <= n; len2 <<= 1) {
                int h = len2 / 2, st = n / len2;
                for (int i = 0; i < n; i += len2) {
                    for (int k = 0; k < h; k++) {
                        double c = cos[k * st], s = sin[k * st];
                        int q = i + k + h, p = i + k;
                        double tr = re[q] * c - im[q] * s, ti = re[q] * s + im[q] * c;
                        re[q] = re[p] - tr;
                        im[q] = im[p] - ti;
                        re[p] += tr;
                        im[p] += ti;
                    }
                }
            }
            for (int i = 0; i < mag.length; i++) mag[i] = Math.sqrt(re[i] * re[i] + im[i] * im[i]) / len;
        }
    }

    static final int YIN_LEN = 2048;
    private static final int TAU_MAX = 340; // 47 Hz
    private static final int TAU_MIN = 11;  // 1450 Hz

    /** Result of {@link #yin}: freq 0 = no pitch; clarity 0..1. */
    static final class Pitch {
        double freq, clarity;
    }

    static void yin(float[] x, int from, double[] d, Pitch out) {
        int w = YIN_LEN - TAU_MAX;
        out.freq = 0;
        out.clarity = 0;
        double sum = 0;
        d[0] = 1;
        for (int tau = 1; tau < TAU_MAX; tau++) {
            double s = 0;
            for (int i = from; i < from + w; i++) {
                double v = x[i] - x[i + tau];
                s += v * v;
            }
            sum += s;
            d[tau] = sum > 0 ? s * tau / sum : 1;
        }
        int best = -1;
        for (int tau = TAU_MIN; tau < TAU_MAX - 1; tau++) {
            if (d[tau] < 0.15) {
                while (tau + 1 < TAU_MAX - 1 && d[tau + 1] < d[tau]) tau++;
                best = tau;
                break;
            }
        }
        if (best < 0) {
            best = TAU_MIN;
            for (int tau = TAU_MIN; tau < TAU_MAX - 1; tau++) if (d[tau] < d[best]) best = tau;
            if (d[best] > 0.4) return;
        }
        double a = d[best - 1], b = d[best], c = d[best + 1], den = a - 2 * b + c;
        double shift = Math.abs(den) < 1e-12 ? 0 : 0.5 * (a - c) / den;
        if (shift > 1 || shift < -1) shift = 0;
        out.freq = RATE / (best + shift);
        out.clarity = Math.max(0, 1 - b);
    }

    static double[] yinBuffer() {
        return new double[TAU_MAX];
    }

    static double rms(float[] x, int from, int len) {
        double s = 0;
        for (int i = from; i < from + len; i++) s += x[i] * x[i];
        return Math.sqrt(s / len);
    }
}
