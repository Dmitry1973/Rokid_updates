package kz.rokid.guitar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** A tab: notes on strings over time (beats). Text form, ASCII import and export. Pure Java. */
final class Tab {
    static final class Note {
        double t, dur;
        int string; // 0 = thick
        int fret;   // -1 = dead note
        String mark = "";

        Note(double t, double dur, int string, int fret) {
            this.t = t;
            this.dur = dur;
            this.string = string;
            this.fret = fret;
        }
    }

    static final class Label {
        final double t;
        final String text;

        Label(double t, String text) {
            this.t = t;
            this.text = text;
        }
    }

    String name = "";
    Tuning tuning = Tuning.STANDARD;
    int bpm = 80;
    /** Beats in a bar, 0 = no bar lines (a transcription). */
    int bar = 4;
    /** Recorded sound next to the tab; time is then seconds (60 bpm). */
    boolean recorded;
    final List<Note> notes = new ArrayList<Note>();
    final List<Label> labels = new ArrayList<Label>();

    int midi(Note n) {
        return tuning.midi[n.string] + Math.max(0, n.fret);
    }

    double length() {
        double e = 0;
        for (Note n : notes) e = Math.max(e, n.t + n.dur);
        return bar > 0 ? Math.ceil(e / bar - 1e-6) * bar : e;
    }

    void sort() {
        Collections.sort(notes, new Comparator<Note>() {
            @Override public int compare(Note a, Note b) {
                return a.t != b.t ? Double.compare(a.t, b.t) : a.string - b.string;
            }
        });
    }

    // ---- file form -----------------------------------------------------------------------

    String encode() {
        StringBuilder sb = new StringBuilder("gtab1\n");
        sb.append(name.replace('\n', ' ')).append('\n').append(tuning.encode()).append('\n');
        sb.append(bpm).append(' ').append(bar).append(' ').append(recorded ? 1 : 0).append('\n');
        for (Note n : notes) {
            sb.append(String.format(Locale.US, "n %.4f %.4f %d %d %s\n", n.t, n.dur, n.string, n.fret, n.mark));
        }
        for (Label l : labels) sb.append(String.format(Locale.US, "l %.4f %s\n", l.t, l.text));
        return sb.toString();
    }

    static Tab decode(String s) {
        String[] l = s.split("\n");
        if (l.length < 4 || !l[0].equals("gtab1")) return null;
        try {
            Tab t = new Tab();
            t.name = l[1];
            t.tuning = Tuning.decode(l[2]);
            String[] h = l[3].split(" ");
            t.bpm = Integer.parseInt(h[0]);
            t.bar = Integer.parseInt(h[1]);
            t.recorded = h[2].equals("1");
            for (int i = 4; i < l.length; i++) {
                String[] p = l[i].split(" ", 6);
                if (p[0].equals("n")) {
                    Note n = new Note(Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                            Integer.parseInt(p[3]), Integer.parseInt(p[4]));
                    if (p.length > 5) n.mark = p[5];
                    t.notes.add(n);
                } else if (p[0].equals("l")) {
                    String[] q = l[i].split(" ", 3);
                    t.labels.add(new Label(Double.parseDouble(q[1]), q[2]));
                }
            }
            return t;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- ASCII -----------------------------------------------------------------------------

    private static final java.util.regex.Pattern LINE =
            java.util.regex.Pattern.compile("^\\s*([A-Ha-h][#b]?)?\\s*[|:]?[-\\d|hpbrxX/\\\\~sStTvV()<>^*=.:\\s]*$");
    private static final java.util.regex.Pattern CHORD =
            java.util.regex.Pattern.compile("[A-H][#b]?(m|maj|min|dim|aug|sus|add|\\d)*(/[A-H][#b]?)?");

    private static boolean tabLine(String s) {
        int dash = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '-') dash++;
        return dash >= 2 && LINE.matcher(s).matches();
    }

    /** Ordinary text tab from the web. Dashes carry no rhythm, so one column = a sixteenth. Null = no tab in it. */
    static Tab parseAscii(String name, String text, Tuning fallback) {
        String[] l = text.replace("\r", "").replace('—', '-').replace('–', '-').replace("\t", "    ").split("\n");
        for (int i = 0; i < l.length; i++) {
            // remarks after the last bar line: "|  x2", "| (repeat)"
            int bar = l[i].lastIndexOf('|');
            if (bar > 3 && l[i].indexOf("--") >= 0) l[i] = l[i].substring(0, bar + 1);
        }
        Tab tab = new Tab();
        tab.name = name;
        tab.tuning = fallback;
        tab.bar = 0;
        double t0 = 0;
        boolean found = false;
        for (int i = 0; i + 5 < l.length; i++) {
            boolean six = true;
            for (int k = 0; k < 6 && six; k++) six = tabLine(l[i + k]);
            if (!six) continue;
            String[] row = new String[6];
            int[] start = new int[6];
            String[] tag = new String[6];
            int width = 0, min = 999;
            for (int k = 0; k < 6; k++) {
                String s = l[i + k];
                int p = 0;
                while (p < s.length() && s.charAt(p) == ' ') p++;
                int q = p;
                while (q < s.length() && (Character.isLetter(s.charAt(q)) || s.charAt(q) == '#')) q++;
                tag[k] = s.substring(p, q);
                start[k] = q;
                row[k] = s;
                min = Math.min(min, q);
            }
            for (int k = 0; k < 6; k++) width = Math.max(width, row[k].length());
            if (!found) tab.tuning = tuningOf(tag, fallback);
            found = true;
            // how much time each column takes: bar lines take none
            double[] at = new double[width + 2];
            double t = t0;
            for (int c = min; c <= width; c++) {
                at[c] = t;
                int bars = 0;
                boolean second = true;
                for (int k = 0; k < 6; k++) {
                    char ch = c < row[k].length() ? row[k].charAt(c) : ' ';
                    if (ch == '|') bars++;
                }
                // the second digit of 10..24 takes no time of its own when every digit there is one
                boolean any = false;
                for (int k = 0; k < 6; k++) {
                    char ch = c < row[k].length() ? row[k].charAt(c) : ' ';
                    if (Character.isDigit(ch)) {
                        any = true;
                        if (!twoDigit(row[k], c - 1)) second = false;
                    }
                }
                if (bars < 3 && !(any && second)) t += 0.25;
            }
            at[width + 1] = t;
            for (int k = 0; k < 6; k++) {
                int string = 5 - k;
                for (int c = start[k]; c < row[k].length(); c++) {
                    char ch = row[k].charAt(c);
                    Note n = null;
                    int used = 1;
                    if (Character.isDigit(ch)) {
                        int fret = ch - '0';
                        if (twoDigit(row[k], c)) {
                            fret = fret * 10 + row[k].charAt(c + 1) - '0';
                            used = 2;
                        }
                        n = new Note(at[c], 0.5, string, fret);
                    } else if (ch == 'x' || ch == 'X') {
                        n = new Note(at[c], 0.25, string, -1);
                    }
                    if (n == null) continue;
                    int q = c + used;
                    if (q < row[k].length() && "hpbr/\\~s".indexOf(row[k].charAt(q)) >= 0) n.mark = "" + row[k].charAt(q);
                    tab.notes.add(n);
                    c += used - 1;
                }
            }
            if (i > 0) chordRow(l[i - 1], at, width, tab);
            t0 = t;
            i += 5;
        }
        if (!found || tab.notes.isEmpty()) return null;
        tab.sort();
        squeeze(tab);
        return tab;
    }

    private static boolean twoDigit(String s, int c) {
        if (c < 0 || c + 1 >= s.length() || !Character.isDigit(s.charAt(c)) || !Character.isDigit(s.charAt(c + 1))) return false;
        int v = (s.charAt(c) - '0') * 10 + s.charAt(c + 1) - '0';
        // not the middle of a longer number
        return v >= 10 && v <= 24 && (c == 0 || !Character.isDigit(s.charAt(c - 1)));
    }

    private static void chordRow(String s, double[] at, int width, Tab tab) {
        String[] w = s.trim().split("\\s+");
        if (s.trim().length() == 0) return;
        for (String x : w) if (!CHORD.matcher(x).matches()) return;
        int from = 0;
        for (String x : w) {
            int c = s.indexOf(x, from);
            from = c + x.length();
            tab.labels.add(new Label(at[Math.min(c, width)], x));
        }
    }

    /** Names at the line starts (thin string first) give the tuning. */
    private static Tuning tuningOf(String[] tag, Tuning fallback) {
        int[] m = new int[6];
        for (int k = 0; k < 6; k++) {
            if (tag[k].length() == 0) return fallback;
            int pc = pcOf(tag[k]);
            if (pc < 0) return fallback;
            int near = Tuning.STANDARD.midi[5 - k], d = Tuning.pc(pc - near);
            // tunings mostly go down; up to a whole tone up (open E, open A)
            m[5 - k] = d <= 2 ? near + d : near + d - 12;
        }
        return Tuning.named(m);
    }

    private static int pcOf(String s) {
        int i = "C D EF G A B".indexOf(Character.toUpperCase(s.charAt(0)));
        if (Character.toUpperCase(s.charAt(0)) == 'H') i = 11;
        if (i < 0) return -1;
        if (s.length() > 1) i += s.charAt(1) == '#' ? 1 : s.charAt(1) == 'b' ? -1 : 0;
        return Tuning.pc(i);
    }

    /** Starts at zero and gives each note the time up to the next one. */
    private static void squeeze(Tab tab) {
        double t0 = tab.notes.get(0).t;
        for (Label l : tab.labels) t0 = Math.min(t0, l.t);
        List<Label> moved = new ArrayList<Label>();
        for (Label l : tab.labels) moved.add(new Label(l.t - t0, l.text));
        tab.labels.clear();
        tab.labels.addAll(moved);
        for (int i = 0; i < tab.notes.size(); i++) tab.notes.get(i).t -= t0;
        for (int i = 0; i < tab.notes.size(); i++) {
            Note n = tab.notes.get(i);
            double next = n.t + 2;
            for (int j = i + 1; j < tab.notes.size(); j++) {
                if (tab.notes.get(j).t > n.t + 1e-6) {
                    next = Math.min(next, tab.notes.get(j).t);
                    break;
                }
            }
            n.dur = next - n.t;
        }
    }

    /** Text tab, 80 columns or so per line. */
    String toAscii() {
        double unit = 0.25;
        if (recorded) unit = 0.12;
        StringBuilder out = new StringBuilder(name + "\n" + tuning.title() + ": " + tuning.letters() + "\n\n");
        StringBuilder[] r = new StringBuilder[6];
        for (int k = 0; k < 6; k++) r[k] = new StringBuilder();
        double last = -1, t = 0;
        for (int i = 0; i < notes.size(); ) {
            int j = i;
            while (j < notes.size() && Math.abs(notes.get(j).t - notes.get(i).t) < 1e-3) j++;
            t = notes.get(i).t;
            int gap = last < 0 ? 1 : Math.max(1, Math.min(12, (int) Math.round((t - last) / unit) - 1));
            for (int k = 0; k < 6; k++) for (int q = 0; q < gap; q++) r[k].append('-');
            int w = 1;
            for (int q = i; q < j; q++) w = Math.max(w, ("" + notes.get(q).fret).length());
            for (int k = 0; k < 6; k++) {
                String s = "";
                for (int q = i; q < j; q++) if (notes.get(q).string == 5 - k) s = notes.get(q).fret < 0 ? "x" : "" + notes.get(q).fret;
                while (s.length() < w) s += "-";
                r[k].append(s);
            }
            last = t;
            i = j;
            if (r[0].length() > 70 || i >= notes.size()) {
                for (int k = 0; k < 6; k++) {
                    String n = Tuning.noteName(tuning.midi[5 - k]);
                    out.append(n).append(n.length() < 2 ? " |" : "|").append(r[k]).append("-|\n");
                    r[k].setLength(0);
                }
                out.append('\n');
            }
        }
        return out.toString();
    }

    // ---- fingering -------------------------------------------------------------------------

    /**
     * Puts a one-voice melody on the strings with the least hand movement. A candidate is a string,
     * a fret and the hand position (fret of the first finger); open strings keep the position.
     */
    static void finger(List<Note> notes, int[] midi, Tuning t) {
        int n = midi.length;
        if (n == 0) return;
        int[][][] cand = new int[n][][];
        double[][] cost = new double[n][];
        int[][] from = new int[n][];
        for (int i = 0; i < n; i++) {
            List<int[]> c = new ArrayList<int[]>();
            for (int s = 0; s < 6; s++) {
                int fret = midi[i] - t.midi[s];
                if (fret < 0 || fret > 22) continue;
                if (fret == 0) for (int p = 1; p <= 12; p++) c.add(new int[] {s, 0, p});
                else for (int p = Math.max(1, fret - 3); p <= fret; p++) c.add(new int[] {s, fret, p});
            }
            if (c.isEmpty()) c.add(new int[] {0, 0, 1}); // off the neck: cannot happen in range
            cand[i] = c.toArray(new int[0][]);
            cost[i] = new double[cand[i].length];
            from[i] = new int[cand[i].length];
            for (int k = 0; k < cand[i].length; k++) {
                int[] x = cand[i][k];
                double own = x[2] * 0.03 + (x[1] == 0 && x[2] > 3 ? 0.8 : 0) + (x[1] > 15 ? 0.3 : 0);
                if (i == 0) {
                    cost[i][k] = own;
                    continue;
                }
                double best = 1e18;
                for (int q = 0; q < cand[i - 1].length; q++) {
                    int[] y = cand[i - 1][q];
                    int move = Math.abs(x[2] - y[2]);
                    double c2 = cost[i - 1][q] + (move == 0 ? 0 : 0.6 + 0.35 * move) + Math.abs(x[0] - y[0]) * 0.12;
                    if (c2 < best) {
                        best = c2;
                        from[i][k] = q;
                    }
                }
                cost[i][k] = best + own;
            }
        }
        int best = 0;
        for (int k = 0; k < cost[n - 1].length; k++) if (cost[n - 1][k] < cost[n - 1][best]) best = k;
        for (int i = n - 1; i >= 0; i--) {
            notes.get(i).string = cand[i][best][0];
            notes.get(i).fret = cand[i][best][1];
            best = from[i][best];
        }
    }

    /** Same music in another key and / or tuning. Null = some note is off the neck. Chords keep their shape logic out. */
    Tab moved(int semitones, Tuning to) {
        Tab r = new Tab();
        r.name = name;
        r.tuning = to;
        r.bpm = bpm;
        r.bar = bar;
        r.recorded = recorded;
        boolean single = true;
        int lo = to.midi[0], hi = to.midi[5] + 22;
        int[] m = new int[notes.size()];
        for (int i = 0; i < notes.size(); i++) {
            Note o = notes.get(i), c = new Note(o.t, o.dur, o.string, o.fret);
            c.mark = o.mark;
            m[i] = midi(o) + semitones;
            if (o.fret < 0) single = false;
            if (i > 0 && o.t - notes.get(i - 1).t < 1e-3) single = false;
            if (m[i] < lo || m[i] > hi) return null;
            r.notes.add(c);
        }
        if (single) finger(r.notes, m, to);
        else for (int i = 0; i < m.length; i++) {
            Note c = r.notes.get(i);
            if (c.fret < 0) continue;
            c.fret = m[i] - to.midi[c.string];
            if (c.fret < 0 || c.fret > 24) return null; // no safe automatic refingering for chords
        }
        for (Label l : labels) r.labels.add(new Label(l.t, moveName(l.text, semitones)));
        return r;
    }

    private static String moveName(String s, int semi) {
        if (semi == 0) return s;
        int n = s.length() > 1 && (s.charAt(1) == '#' || s.charAt(1) == 'b') ? 2 : 1;
        int pc = pcOf(s.substring(0, n));
        int slash = s.indexOf('/');
        String tail = slash < 0 ? s.substring(n) : s.substring(n, slash) + "/" + moveName(s.substring(slash + 1), semi);
        return pc < 0 ? s : Tuning.NOTE[Tuning.pc(pc + semi)] + tail;
    }
}
