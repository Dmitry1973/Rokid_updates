package kz.rokid.guitar;

import java.util.Locale;

/** Tuner for any tuning: finds the string by itself, or holds the one chosen with the wheel. */
final class TunerScreen extends ControlScreen {
    private int hold = -1; // -1 = auto
    private int string = -1;
    private double cents;
    private double hz;
    private long heardAt;
    private long goodSince;
    private final boolean[] done = new boolean[6];
    private final double[] last = new double[5];
    private int lastN;

    TunerScreen(MainActivity a) {
        super(a);
    }

    @Override void enter() {
        a.listen(null);
    }

    @Override void leave() {
        a.ear.stop();
        a.player.stop();
    }

    @Override boolean moving() {
        return true;
    }

    private void update() {
        double f = a.ear.freq;
        long now = System.currentTimeMillis();
        if (f <= 0) {
            if (now - heardAt > 2500) string = hold;
            if (now - heardAt > 400) lastN = 0;
            goodSince = 0;
            return;
        }
        // median of the last frames: a single jump must not move the needle
        if (lastN > 0 && Math.abs(Tuning.midiOf(f, a.a4) - Tuning.midiOf(last[(lastN - 1) % 5], a.a4)) > 0.8) lastN = 0;
        last[lastN++ % 5] = f;
        int n = Math.min(5, lastN);
        double[] s = java.util.Arrays.copyOf(last, n);
        java.util.Arrays.sort(s);
        if (n < 3) return;
        hz = s[n / 2];
        heardAt = now;
        double m = Tuning.midiOf(hz, a.a4);
        int near = hold;
        if (near < 0) {
            near = 0;
            for (int i = 1; i < 6; i++) {
                if (Math.abs(m - a.tuning.midi[i]) < Math.abs(m - a.tuning.midi[near])) near = i;
            }
        }
        if (near != string) goodSince = 0;
        string = near;
        cents = 100 * (m - a.tuning.midi[near]);
        if (Math.abs(cents) <= 4) {
            if (goodSince == 0) goodSince = now;
            if (now - goodSince > 500) done[near] = true;
        } else {
            goodSince = 0;
            if (Math.abs(cents) > 12) done[near] = false;
        }
    }

    @Override void draw(Ui u) {
        update();
        u.title(Lang.t("Тюнер", "Tuner"), a.tuning.title());
        boolean fresh = System.currentTimeMillis() - heardAt < 2500 && string >= 0 && hz > 0;
        if (string >= 0) {
            u.text(Tuning.noteName(a.tuning.midi[string]), 240, 180, 120, 2, Ui.CENTER);
            u.text(Lang.t((6 - string) + "-я струна", "string " + (6 - string)), 240, 218, 24, 1, Ui.CENTER);
        } else {
            u.text(Lang.t("Сыграйте струну", "Play a string"), 240, 160, 34, 2, Ui.CENTER);
        }
        float y = 290;
        u.line(40, y, 440, y, 2, 0);
        for (int i = -5; i <= 5; i++) u.line(240 + i * 40, y - (i == 0 ? 26 : 10), 240 + i * 40, y + (i == 0 ? 26 : 10), i == 0 ? 4 : 2, i == 0 ? 2 : 0);
        if (fresh) {
            float x = 240 + (float) Math.max(-50, Math.min(50, cents)) * 4;
            boolean ok = Math.abs(cents) <= 4;
            u.dot(x, y, ok ? 17 : 13, 2);
            String s = ok ? Lang.t("ТОЧНО", "IN TUNE") : cents < 0 ? Lang.t("Подтяните", "Tighten") : Lang.t("Ослабьте", "Loosen");
            u.text(s, 240, 358, 34, 2, Ui.CENTER);
            String d = Math.abs(cents) >= 100 ? String.format(Locale.US, Lang.t("%+.1f полутона", "%+.1f semitones"), cents / 100)
                    : String.format(Locale.US, Lang.t("%+.0f центов", "%+.0f cents"), cents);
            u.text(d + String.format(Locale.US, Lang.t("  ·  %.1f Гц", "  ·  %.1f Hz"), hz), 240, 390, 21, 1, Ui.CENTER);
        } else {
            a.earState(u, 358);
        }
        for (int i = 0; i < 6; i++) {
            float x = 50 + i * 76;
            boolean on = i == string;
            if (on) u.frame(x - 30, 414, x + 30, 478, hold >= 0 ? 4 : 2, 2);
            u.text(Tuning.noteName(a.tuning.midi[i]), x, 447, 29, on || done[i] ? 2 : 1, Ui.CENTER);
            if (done[i]) u.tick(x, 471, 18, 2);
            else u.text("" + (6 - i), x, 471, 18, 1, Ui.CENTER);
        }
        bottom(u, hold < 0 ? Lang.t("колесо: струна · нажать: звук · меню: строй", "wheel: string · press: sound · menu: tuning") : Lang.t("струна закреплена · нажать: её звук", "string held · press: its sound"));
    }

    @Override void wheel(int dir) {
        hold += dir;
        if (hold > 5) hold = -1;
        if (hold < -1) hold = 5;
        string = hold;
        hz = 0;
        lastN = 0;
    }

    @Override void ok() {
        if (string < 0) {
            a.flash(Lang.t("Сначала выберите струну", "Choose a string first"));
            return;
        }
        Player.Seq q = new Player.Seq();
        q.add(0, a.tuning.midi[string], 1);
        q.length = 2;
        a.ear.deafUntil = System.currentTimeMillis() + 2300;
        a.player.play(q, 0, 60, false);
    }

    @Override String[] controls() {
        return new String[] {Lang.t("Звук", "Sound"), Lang.t("Струна", "String"), Lang.t("Меню", "Menu")};
    }

    @Override boolean adjustable(int i) {
        return i == 1;
    }

    @Override void run(int i) {
        if (i == 0) ok();
        else menu();
    }

    @Override void menu() {
        a.push(new MenuScreen(a, Lang.t("Тюнер", "Tuner")) {
            @Override void build() {
                add(0, Lang.t("Строй", "Tuning"), a.tuning.title());
                add(1, Lang.t("Эталон ля (A4)", "Reference A4"), Math.round(a.a4) + Lang.t(" Гц", " Hz"));
                add(2, Lang.t("Выйти из тюнера", "Leave the tuner"), "");
            }

            @Override void pick(int id) {
                if (id == 0) {
                    java.util.Arrays.fill(done, false);
                    hold = string = -1;
                    a.chooseTuning();
                } else if (id == 1) {
                    a.a4 = a.a4 >= 446 ? 432 : a.a4 + 1;
                    a.save();
                } else {
                    a.pop();
                    a.pop();
                }
            }
        });
    }
}
