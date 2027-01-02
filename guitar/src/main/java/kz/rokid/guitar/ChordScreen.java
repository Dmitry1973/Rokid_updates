package kz.rokid.guitar;

import java.util.List;

/** Chord book for the current tuning; the microphone says whether the chord sounds. */
final class ChordScreen extends Screen {
    private int field; // 0 root, 1 type, 2 fingering
    private int root, type, variant;
    private List<Chord.Shape> shapes;
    private Tuning shapesFor;
    private long heardAt;

    ChordScreen(MainActivity a) {
        super(a);
        root = a.prefs.getInt("root", 9);
        type = Math.min(a.prefs.getInt("type", 1), Chord.TYPES.length - 1);
    }

    @Override void enter() {
        if (shapesFor != a.tuning) find();
        a.listen(null);
    }

    @Override void leave() {
        a.ear.stop();
        a.player.stop();
        a.prefs.edit().putInt("root", root).putInt("type", type).apply();
    }

    @Override boolean moving() {
        return true;
    }

    private void find() {
        shapesFor = a.tuning;
        shapes = Chord.shapes(root, type, a.tuning, 6);
        variant = 0;
        heardAt = 0;
    }

    @Override void wheel(int dir) {
        if (field == 0) root = (root + dir + 12) % 12;
        else if (field == 1) type = (type + dir + Chord.TYPES.length) % Chord.TYPES.length;
        else if (!shapes.isEmpty()) {
            variant = (variant + dir + shapes.size()) % shapes.size();
            heardAt = 0;
            return;
        }
        find();
    }

    @Override void ok() {
        field = (field + 1) % 3;
    }

    private void play() {
        if (shapes.isEmpty()) return;
        Chord.Shape s = shapes.get(variant);
        Player.Seq q = new Player.Seq();
        int k = 0;
        for (int i = 0; i < 6; i++) if (s.fret[i] >= 0) q.add(k++ * 0.25, a.tuning.midi[i] + s.fret[i], 0.7f);
        for (int i = 0; i < 6; i++) if (s.fret[i] >= 0) q.add(2.5 + i * 0.03, a.tuning.midi[i] + s.fret[i], 0.5f);
        q.length = 4.5;
        a.ear.deafUntil = System.currentTimeMillis() + 5000;
        a.player.play(q, 0, 80, false);
    }

    @Override void draw(Ui u) {
        long now = System.currentTimeMillis();
        u.title("Аккорды", a.tuning.name);
        String[] f = {Tuning.NOTE[root], type == 0 ? "maj" : Chord.TYPES[type],
                shapes.isEmpty() ? "–" : (variant + 1) + " из " + shapes.size()};
        float[] x = {70, 210, 380};
        for (int i = 0; i < 3; i++) {
            float w = Math.max(60, u.width(f[i], 34) + 30);
            if (i == field) u.frame(x[i] - w / 2, 64, x[i] + w / 2, 110, 2.5f, 2);
            u.text(f[i], x[i], 99, 34, i == field ? 2 : 1, Ui.CENTER);
        }
        if (shapes.isEmpty()) {
            u.text("В этом строе удобной", 240, 260, 26, 2, Ui.CENTER);
            u.text("аппликатуры не нашлось", 240, 294, 26, 2, Ui.CENTER);
        } else {
            u.chord(shapes.get(variant), a.tuning, 120, 158, 240, 250, a.lefty, true);
        }
        double[] c = a.ear.chromaNow();
        boolean sound = a.ear.working && a.ear.chromaLevel > 0.15;
        if (sound && Chord.heard(c, root, type)) heardAt = now;
        if (now - heardAt < 1500) {
            String s = Chord.name(root, type) + " звучит";
            u.text(s, 256, 480, 30, 2, Ui.CENTER);
            u.tick(236 - u.width(s, 30) / 2, 478, 28, 2);
        } else if (sound) {
            int[] g = Chord.guess(c);
            u.text("похоже на " + Chord.name(g[0], g[1]), 240, 480, 24, 1, Ui.CENTER);
        } else {
            a.earState(u, 478);
        }
        u.hint("колесо: сменить · нажать: нота/тип/вариант");
    }

    @Override void menu() {
        a.push(new MenuScreen(a, Chord.name(root, type)) {
            @Override void build() {
                add(0, "Послушать", "");
                add(1, "Строй", a.tuning.name);
                add(2, "Схемы для левши", a.lefty ? "да" : "нет");
                add(3, "Выйти из аккордов", "");
            }

            @Override void pick(int id) {
                if (id == 0) {
                    a.pop();
                    play();
                } else if (id == 1) {
                    a.chooseTuning();
                } else if (id == 2) {
                    a.lefty = !a.lefty;
                    a.save();
                } else {
                    a.pop();
                    a.pop();
                }
            }
        });
    }
}
