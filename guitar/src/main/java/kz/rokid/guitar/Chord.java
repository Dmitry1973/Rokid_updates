package kz.rokid.guitar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Chord types, fingerings for any tuning, and "is this chord sounding". Pure Java. */
final class Chord {
    static final String[] TYPES = {"", "m", "7", "m7", "maj7", "5", "sus2", "sus4", "add9", "6", "dim", "aug"};
    /** Intervals; the first is the root. */
    private static final int[][] TONES = {
            {0, 4, 7}, {0, 3, 7}, {0, 4, 10, 7}, {0, 3, 10, 7}, {0, 4, 11, 7}, {0, 7}, {0, 2, 7}, {0, 5, 7},
            {0, 4, 2, 7}, {0, 4, 9, 7}, {0, 3, 6}, {0, 4, 8}};

    static String name(int root, int type) {
        return Tuning.NOTE[root] + TYPES[type];
    }

    /** One fingering: fret per string (-1 = muted), finger per string (0 = open / muted). */
    static final class Shape {
        final int[] fret;
        final int[] finger = new int[6];
        int barreFret, barreFrom = -1, barreTo = -1; // strings low..high
        double cost;

        Shape(int... fret) {
            this.fret = fret.clone();
        }

        int lowest() {
            int m = 99;
            for (int f : fret) if (f > 0 && f < m) m = f;
            return m == 99 ? 0 : m;
        }

        int highest() {
            int m = 0;
            for (int f : fret) if (f > m) m = f;
            return m;
        }

        String text() {
            StringBuilder sb = new StringBuilder();
            for (int f : fret) sb.append(f < 0 ? "x" : f > 9 ? "(" + f + ")" : "" + f);
            return sb.toString();
        }
    }

    // usual open shapes in the standard tuning: {name, frets, fingers}
    private static final String[][] OPEN = {
            {"C", "x32010", "032010"}, {"D", "xx0232", "000132"}, {"E", "022100", "023100"},
            {"F", "133211", "134211"}, {"G", "320003", "210003"}, {"A", "x02220", "001230"},
            {"B", "x24442", "012341"}, {"Am", "x02210", "002310"}, {"Dm", "xx0231", "000231"},
            {"Em", "022000", "023000"}, {"Bm", "x24432", "013421"}, {"F#m", "244222", "134111"},
            {"A7", "x02020", "002030"}, {"B7", "x21202", "021304"}, {"C7", "x32310", "032410"},
            {"D7", "xx0212", "000213"}, {"E7", "020100", "020100"}, {"G7", "320001", "320001"},
            {"Am7", "x02010", "002010"}, {"Dm7", "xx0211", "000211"}, {"Em7", "020000", "020000"},
            {"Cmaj7", "x32000", "032000"}, {"Fmaj7", "xx3210", "003210"}, {"Amaj7", "x02120", "002130"},
            {"Dmaj7", "xx0222", "000111"}, {"Asus2", "x02200", "001200"}, {"Asus4", "x02230", "001240"},
            {"Dsus2", "xx0230", "000130"}, {"Dsus4", "xx0233", "000134"}, {"Esus4", "022200", "023400"},
            {"Cadd9", "x32030", "021030"},
    };

    /** Up to max fingerings, easiest first, for a chord in a tuning. */
    static List<Shape> shapes(int root, int type, Tuning t, int max) {
        List<Shape> all = new ArrayList<Shape>();
        int[] cur = new int[6];
        for (int base = 1; base <= 9; base++) search(root, TONES[type], t, base, 0, cur, all);
        Collections.sort(all, new Comparator<Shape>() {
            @Override public int compare(Shape a, Shape b) {
                return Double.compare(a.cost, b.cost);
            }
        });
        List<Shape> out = new ArrayList<Shape>();
        if (t.same(Tuning.STANDARD)) {
            String n = name(root, type);
            for (String[] o : OPEN) if (o[0].equals(n)) out.add(known(o));
        }
        for (Shape s : all) {
            if (out.size() >= max) break;
            boolean close = false;
            for (Shape o : out) if (similar(o, s)) close = true;
            if (!close) out.add(s);
        }
        return out;
    }

    private static Shape known(String[] o) {
        Shape s = new Shape(0, 0, 0, 0, 0, 0);
        for (int i = 0; i < 6; i++) {
            char c = o[1].charAt(i);
            s.fret[i] = c == 'x' ? -1 : c - '0';
            s.finger[i] = o[2].charAt(i) - '0';
        }
        // one finger on several strings of one fret = barre
        for (int i = 0; i < 6; i++) {
            if (s.finger[i] != 1) continue;
            if (s.barreFrom < 0) s.barreFrom = i;
            s.barreTo = i;
            s.barreFret = s.fret[i];
        }
        if (s.barreFrom == s.barreTo) s.barreFrom = s.barreTo = -1;
        return s;
    }

    /** Same place on the neck: one of them is enough. */
    private static boolean similar(Shape a, Shape b) {
        int diff = 0;
        for (int i = 0; i < 6; i++) if (a.fret[i] != b.fret[i]) diff++;
        return diff <= 2 || Math.abs(a.lowest() - b.lowest()) < 2 && Math.abs(a.highest() - b.highest()) < 2;
    }

    private static void search(int root, int[] tones, Tuning t, int base, int string, int[] cur, List<Shape> out) {
        if (string == 6) {
            Shape s = judge(root, tones, t, base, cur);
            if (s != null) out.add(s);
            return;
        }
        boolean started = false;
        for (int i = 0; i < string; i++) if (cur[i] >= 0) started = true;
        // muted strings only below the bass or at the thin end
        cur[string] = -1;
        search(root, tones, t, base, string + 1, cur, out);
        if (started && cur[string - 1] < 0) return;
        for (int f = 0; f <= 4; f++) {
            int fret = f == 0 ? 0 : base + f - 1;
            int iv = Tuning.pc(t.midi[string] + fret - root);
            if (!started && iv != 0) continue; // the bass is the root
            for (int x : tones) {
                if (x == iv) {
                    cur[string] = fret;
                    search(root, tones, t, base, string + 1, cur, out);
                    break;
                }
            }
        }
        cur[string] = -1;
    }

    private static Shape judge(int root, int[] tones, Tuning t, int base, int[] cur) {
        int sounding = 0, open = 0, low = 99, high = 0;
        boolean[] have = new boolean[12];
        for (int i = 0; i < 6; i++) {
            if (cur[i] < 0) continue;
            sounding++;
            have[Tuning.pc(t.midi[i] + cur[i] - root)] = true;
            if (cur[i] == 0) open++;
            else {
                low = Math.min(low, cur[i]);
                high = Math.max(high, cur[i]);
            }
        }
        if (low == 99) low = 0;
        if (low != 0 && low != base) return null; // found again from its own base
        if (low == 0 && base != 1) return null;
        int need = tones.length > 3 ? 3 : tones.length; // the fifth of a four-note chord may be missing
        for (int i = 0; i < need; i++) if (!have[tones[i]]) return null;
        if (sounding < (tones.length == 2 ? 2 : Math.min(4, tones.length + 1))) return null;
        if (tones.length == 2 && sounding > 3 && open == 0) return null;
        Shape s = new Shape(cur);
        int fingers = assign(s, open);
        if (fingers > 4) return null;
        if (open > 0 && low > 4) return null; // open strings with a far hand: rarely wanted
        s.cost = low * 0.9 + (high - low) * 0.8 + fingers * 0.5 + (6 - sounding) * (tones.length == 2 ? 0.2 : 1.1)
                + (s.barreFrom >= 0 ? 1.2 : 0) + (low > 2 ? open * 1.5 : 0) + (cur[5] < 0 && tones.length > 2 ? 1 : 0);
        return s;
    }

    /** Fills fingers and the barre; returns how many fingers the shape takes. */
    private static int assign(Shape s, int open) {
        int low = s.lowest(), atLow = 0, fretted = 0, from = -1, to = -1;
        if (low == 0) return 0;
        for (int i = 0; i < 6; i++) {
            if (s.fret[i] > 0) fretted++;
            if (s.fret[i] == low) {
                atLow++;
                if (from < 0) from = i;
                to = i;
            }
        }
        boolean barre = atLow > 1 && (fretted > 4 || open == 0);
        for (int i = from; barre && i <= to; i++) if (s.fret[i] == 0) barre = false;
        int next = 1;
        if (barre) {
            s.barreFret = low;
            s.barreFrom = from;
            s.barreTo = to;
            next = 2;
        }
        for (int f = low; f <= low + 3; f++) {
            for (int i = 0; i < 6; i++) {
                if (s.fret[i] != f) continue;
                if (barre && f == low) s.finger[i] = 1;
                else s.finger[i] = next++;
            }
        }
        return next - 1;
    }

    // ---- listening -----------------------------------------------------------------------

    static final int EAR_LEN = 8192; // 0.5 s

    /** 12 pitch-class levels (max = 1) of the last half second. */
    static void chroma(double[] mag, int fftSize, double a4, double[] out) {
        double bin = (double) Dsp.RATE / fftSize, top = 0;
        for (int i = 0; i < 12; i++) out[i] = 0;
        for (int k = (int) (60 / bin); k < 1100 / bin && k + 1 < mag.length; k++) {
            if (mag[k] < mag[k - 1] || mag[k] < mag[k + 1]) continue;
            double a = mag[k - 1], b = mag[k], c = mag[k + 1], den = a - 2 * b + c;
            double f = (k + (Math.abs(den) < 1e-12 ? 0 : 0.5 * (a - c) / den)) * bin;
            double m = Tuning.midiOf(f, a4);
            int n = (int) Math.round(m);
            double off = Math.abs(m - n);
            out[Tuning.pc(n)] += Math.sqrt(b) * (off > 0.35 ? 0.3 : 1);
        }
        for (int i = 0; i < 12; i++) top = Math.max(top, out[i]);
        if (top > 0) for (int i = 0; i < 12; i++) out[i] /= top;
    }

    /** Expected levels of a chord: its tones plus their 2nd..5th harmonics. */
    private static double[] template(int root, int[] tones) {
        double[] t = new double[12];
        int[] h = {0, 12, 19, 24, 28};
        double[] w = {1, 0.7, 0.45, 0.35, 0.2};
        for (int iv : tones) for (int i = 0; i < h.length; i++) t[(root + iv + h[i]) % 12] += w[i];
        return t;
    }

    static double match(double[] chroma, int root, int type) {
        double[] t = template(root, TONES[type]);
        double ab = 0, aa = 0, bb = 0;
        for (int i = 0; i < 12; i++) {
            ab += chroma[i] * t[i];
            aa += chroma[i] * chroma[i];
            bb += t[i] * t[i];
        }
        return aa == 0 ? 0 : ab / Math.sqrt(aa * bb);
    }

    /** The chord is the best explanation among all major and minor ones, and none of its tones is missing. */
    static boolean heard(double[] chroma, int root, int type) {
        double own = match(chroma, root, type);
        if (own < 0.8) return false;
        for (int i = 0; i < TONES[type].length && i < 3; i++) {
            if (chroma[(root + TONES[type][i]) % 12] < 0.22) return false;
        }
        if (TONES[type].length == 2) return true;
        for (int r = 0; r < 12; r++) for (int k = 0; k < 2; k++) {
            if (r == root && k == type) continue;
            // the plain triad inside a richer chord is no contradiction
            if (r == root && type > 1) continue;
            if (match(chroma, r, k) > own + (type > 1 ? 0.06 : 0)) return false;
        }
        return true;
    }

    /** Most likely major / minor chord, {root, type}. */
    static int[] guess(double[] chroma) {
        int[] best = {0, 0};
        double top = -1;
        for (int r = 0; r < 12; r++) for (int k = 0; k < 2; k++) {
            double m = match(chroma, r, k);
            if (m > top) {
                top = m;
                best = new int[] {r, k};
            }
        }
        return best;
    }
}
