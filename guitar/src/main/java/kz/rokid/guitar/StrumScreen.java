package kz.rokid.guitar;

import java.util.List;

/** Chord changes with a strumming or picking pattern and a metronome. */
final class StrumScreen extends ControlScreen {
    // root:type pairs, one bar each
    private static final int[][] PROG = {
            {4, 1, 9, 1}, {9, 1, 2, 1, 4, 0, 9, 1}, {7, 0, 4, 1, 0, 0, 2, 0}, {9, 1, 5, 0, 0, 0, 7, 0},
            {0, 0, 9, 1, 5, 0, 7, 0}, {2, 0, 9, 0, 11, 1, 7, 0}, {4, 1, 0, 0, 7, 0, 2, 0}, {9, 1, 7, 0, 5, 0, 4, 0},
            {4, 5, 7, 5, 9, 5, 7, 5},
            {9, 2, 9, 2, 9, 2, 9, 2, 2, 2, 2, 2, 9, 2, 9, 2, 4, 2, 2, 2, 9, 2, 4, 2}};
    /** Eight eighths: D down, U up, B bass string, 1-3 string, '.' pause. */
    private static final String[] PATTERN = {"D.D.D.D.", "D.DUDUDU", "D.DU.UDU", "DDDDDDDD", "B3231323"};

    private int prog, pattern, key, bpm;
    private boolean guitar;
    private Chord.Shape[] shape;
    private int[] chordRoot, chordType;
    private Tuning shapesFor;
    private int lastBar = -1, good, bars;
    private boolean heardInBar;

    StrumScreen(MainActivity a) {
        super(a);
        prog = Math.min(a.prefs.getInt("prog", 0), PROG.length - 1);
        pattern = Math.min(a.prefs.getInt("pattern", 0), PATTERN.length - 1);
        bpm = a.prefs.getInt("bpm", 60);
    }

    @Override void enter() {
        if (shapesFor != a.tuning) find();
        a.listen(null);
    }

    @Override void leave() {
        a.player.stop();
        a.ear.stop();
        a.prefs.edit().putInt("prog", prog).putInt("pattern", pattern).putInt("bpm", bpm).apply();
    }

    @Override boolean moving() {
        return true;
    }

    private void find() {
        shapesFor = a.tuning;
        int n = PROG[prog].length / 2;
        shape = new Chord.Shape[n];
        chordRoot = new int[n];
        chordType = new int[n];
        for (int i = 0; i < n; i++) {
            chordRoot[i] = (PROG[prog][2 * i] + key) % 12;
            chordType[i] = PROG[prog][2 * i + 1];
            for (int j = 0; j < i; j++) {
                if (chordRoot[j] == chordRoot[i] && chordType[j] == chordType[i]) shape[i] = shape[j];
            }
            if (shape[i] != null) continue;
            List<Chord.Shape> l = Chord.shapes(chordRoot[i], chordType[i], a.tuning, 1);
            if (!l.isEmpty()) shape[i] = l.get(0);
        }
        good = bars = 0;
    }

    private String patternName() {
        switch (pattern) {
            case 0: return Lang.t("Бой вниз", "Down strums");
            case 1: return Lang.t("Восьмёрка", "Pattern of 8");
            case 2: return Lang.t("Шестёрка", "Pattern of 6");
            case 3: return Lang.t("Восьмые вниз", "Down eighths");
            default: return Lang.t("Перебор", "Picking");
        }
    }

    private String progName() {
        StringBuilder sb = new StringBuilder();
        int n = PROG[prog].length / 2;
        if (n > 8) return Lang.t("Блюз 12 тактов, ", "12-bar blues, ") + Tuning.NOTE[(9 + key) % 12];
        for (int i = 0; i < n; i++) {
            sb.append(i > 0 ? " " : "").append(Chord.name((PROG[prog][2 * i] + key) % 12, PROG[prog][2 * i + 1]));
        }
        return sb.toString();
    }

    private void start() {
        Player.Seq q = new Player.Seq();
        int n = shape.length;
        for (int i = -4; i < 4 * n; i++) q.add(i, i % 4 == 0 ? Player.CLICK_STRONG : Player.CLICK, guitar ? 0.5f : 0.8f);
        for (int b = 0; guitar && b < n; b++) {
            if (shape[b] == null) continue;
            for (int s = 0; s < 8; s++) {
                char c = PATTERN[pattern].charAt(s);
                double t = b * 4 + s * 0.5;
                if (c == 'D' || c == 'U') {
                    int k = 0;
                    for (int i = 0; i < 6; i++) {
                        int str = c == 'D' ? i : 5 - i;
                        if (shape[b].fret[str] < 0 || c == 'U' && str < 2) continue;
                        q.add(t + k++ * 0.012, a.tuning.midi[str] + shape[b].fret[str], c == 'D' ? 0.38f : 0.28f);
                    }
                } else if (c != '.') {
                    int str = string(shape[b], c);
                    if (str >= 0) q.add(t, a.tuning.midi[str] + shape[b].fret[str], 0.7f);
                }
            }
        }
        q.length = 4 * n;
        lastBar = -1;
        good = bars = 0;
        heardInBar = false;
        a.player.play(q, -4, bpm, true);
    }

    private static int string(Chord.Shape s, char c) {
        if (c == 'B') {
            for (int i = 0; i < 6; i++) if (s.fret[i] >= 0) return i;
            return -1;
        }
        int str = 6 - (c - '0');
        return s.fret[str] >= 0 ? str : -1;
    }

    @Override void ok() {
        if (a.player.playing()) a.player.stop();
        else start();
    }

    @Override void wheel(int dir) {
        bpm = Math.max(30, Math.min(200, bpm + 2 * dir));
        if (a.player.playing()) start();
    }

    @Override void draw(Ui u) {
        int n = shape.length;
        boolean on = a.player.playing();
        double beat = on ? a.player.beat() : 0;
        int bar = (int) Math.floor(beat / 4), cur = ((bar % n) + n) % n, next = (cur + 1) % n;
        if (beat < 0) {
            cur = 0;
            next = 1 % n;
        }
        // judged on the second half of a bar: the first one still holds the previous chord
        if (on && !guitar && beat >= 0 && a.ear.working) {
            if (bar != lastBar) {
                if (lastBar >= 0) {
                    bars++;
                    if (heardInBar) good++;
                }
                lastBar = bar;
                heardInBar = false;
            }
            if (beat - bar * 4 > 1.5 && a.ear.chromaLevel > 0.15
                    && Chord.heard(a.ear.chromaNow(), chordRoot[cur], chordType[cur])) heardInBar = true;
        }
        u.title(progName(), bpm + Lang.t(" уд/мин", " bpm"));
        u.text(Chord.name(chordRoot[cur], chordType[cur]), 145, 112, 50, 2, Ui.CENTER, 230);
        if (shape[cur] != null) u.chord(shape[cur], a.tuning, 50, 150, 190, 205, a.lefty, true);
        u.text(Lang.t("дальше", "next"), 375, 92, 19, 1, Ui.CENTER);
        u.text(Chord.name(chordRoot[next], chordType[next]), 375, 130, 34, 1, Ui.CENTER, 160);
        if (shape[next] != null) u.chord(shape[next], a.tuning, 315, 164, 120, 130, a.lefty, false);
        if (heardInBar) u.tick(285, 112, 40, 2);
        if (on && beat < 0) {
            u.text("" + (int) Math.ceil(-beat), 375, 372, 60, 2, Ui.CENTER);
        } else if (!guitar && bars > 0) {
            u.text(Lang.t("чисто " + good + " из " + bars, "clean " + good + " of " + bars), 375, 350, 22, 1, Ui.CENTER);
        }
        int slot = on && beat >= 0 ? (int) Math.floor((beat - bar * 4) * 2) : -1;
        String p = PATTERN[pattern];
        for (int i = 0; i < 8; i++) {
            float x = 48 + i * 55;
            boolean now = i == slot;
            char c = p.charAt(i);
            if (now) u.frame(x - 24, 400, x + 24, 484, 2.5f, 2);
            if (c == 'D' || c == 'U') u.arrow(x, 410, 452, c == 'D' ? 1 : -1, now ? 6 : 4, now ? 2 : 1);
            else if (c == '.') u.dot(x, 432, 3, 0);
            else {
                int s = shape[cur] == null ? -1 : string(shape[cur], c);
                u.text(s < 0 ? "–" : "" + (6 - s), x, 444, 34, now ? 2 : 1, Ui.CENTER);
            }
            u.text(i % 2 == 0 ? "" + (i / 2 + 1) : Lang.t("и", "&"), x, 477, 17, now ? 2 : 1, Ui.CENTER);
        }
        bottom(u, Lang.t("нажать: ", "press: ") + (on ? Lang.t("стоп", "stop") : Lang.t("старт", "start")) + Lang.t(" · колесо: темп · меню: аккорды, бой", " · wheel: tempo · menu: chords, strum"));
    }

    @Override String[] controls() {
        return new String[] {a.player.playing() ? Lang.t("Стоп", "Stop") : Lang.t("Старт", "Start"), Lang.t("Темп", "Tempo"),
                Lang.t("Меню", "Menu")};
    }

    @Override boolean adjustable(int i) {
        return i == 1;
    }

    @Override void run(int i) {
        if (i == 0) ok();
        else menu();
    }

    @Override void menu() {
        a.push(new MenuScreen(a, Lang.t("Бой и смена", "Strumming")) {
            @Override void build() {
                add(0, Lang.t("Аккорды", "Chords"), progName());
                add(1, Lang.t("Рисунок", "Pattern"), patternName());
                add(2, Lang.t("Тональность", "Key"), key == 0 ? Lang.t("исходная", "original") : "+" + key + Lang.t(" полутон.", " semit."));
                add(3, Lang.t("Звук гитары", "Guitar sound"), guitar ? Lang.t("да", "yes") : Lang.t("нет, слушать меня", "no, listen to me"));
                add(4, Lang.t("Строй", "Tuning"), a.tuning.title());
                add(5, Lang.t("Выйти", "Leave"), "");
            }

            @Override void pick(int id) {
                if (id == 0) prog = (prog + 1) % PROG.length;
                else if (id == 1) pattern = (pattern + 1) % PATTERN.length;
                else if (id == 2) key = (key + 1) % 12;
                else if (id == 3) guitar = !guitar;
                else if (id == 4) a.chooseTuning();
                else {
                    a.pop();
                    a.pop();
                    return;
                }
                find();
            }
        });
    }
}
