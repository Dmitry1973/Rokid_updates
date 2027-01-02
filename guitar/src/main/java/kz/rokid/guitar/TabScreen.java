package kz.rokid.guitar;

import java.io.File;
import java.io.IOException;


/**
 * Running tab. Three ways to play: wait for the right note, in time with the sound of a guitar,
 * or along the recording the tab was made from (slowed down, same pitch).
 */
final class TabScreen extends ControlScreen implements Ear.Listener {
    private static final int WAIT = 0, TEMPO = 1, ORIGINAL = 2;
    private static final float NOW_X = 130;

    private Tab tab;
    private Tab source; // before changes of key and tuning
    private int key;
    private File file;
    private int mode;
    private int speed = 100;
    private boolean sound = true;
    private double pos, shown;
    private double loopA = -1, loopB = -1;
    private boolean edit, editPitch;
    private short[] pcm, slow;
    private int slowFor;
    private boolean slowing, resume;
    private String heard = "";
    private long hitAt;

    TabScreen(MainActivity a, Tab tab, File file) {
        super(a);
        this.tab = tab;
        source = tab;
        this.file = file;
        mode = tab.recorded ? ORIGINAL : WAIT;
        pos = first();
        shown = pos;
    }

    private String modeName() {
        return mode == WAIT ? Lang.t("ждёт ноту", "waits for the note") : mode == TEMPO ? Lang.t("в темпе", "in tempo") : Lang.t("запись", "recording");
    }

    void setPcm(short[] p) {
        pcm = p;
    }

    @Override void enter() {
        if (tab.recorded && pcm == null && file != null) pcm = a.store.loadPcm(file);
        if (pcm == null && mode == ORIGINAL) mode = WAIT;
        sync();
    }

    /** The microphone is needed only to wait for notes. */
    private void sync() {
        if (mode == WAIT && !edit) a.listen(this);
        else a.ear.stop();
    }

    @Override void leave() {
        stop();
        a.ear.stop();
    }

    @Override boolean moving() {
        return true;
    }

    private double first() {
        return tab.notes.isEmpty() ? 0 : tab.notes.get(0).t;
    }

    private double from() {
        return loopA >= 0 ? loopA : 0;
    }

    private double to() {
        double end = pcm != null && tab.recorded ? pcm.length / (double) Dsp.RATE : tab.length();
        return loopB > from() ? loopB : end;
    }

    // ---- playing ---------------------------------------------------------------------------

    private void stop() {
        if (a.player.playing() && mode != WAIT && !edit) pos = nearest(now());
        resume = false;
        a.player.stop();
    }

    private double now() {
        double b = a.player.beat(), len = to() - from();
        if (mode == ORIGINAL) {
            if (b < to() || len <= 0) return b;
            return from() + (b - from()) % len;
        }
        return b < 0 ? from() + b : from() + (len > 0 ? b % len : 0);
    }

    private double nearest(double t) {
        double best = first();
        for (Tab.Note n : tab.notes) if (Math.abs(n.t - t) < Math.abs(best - t)) best = n.t;
        return best;
    }

    private void start() {
        if (mode == ORIGINAL) {
            playRecording();
            return;
        }
        double s = from(), e = to();
        Player.Seq q = new Player.Seq();
        double begin = pos > s + 1e-6 && pos < e ? pos - s : 0;
        if (tab.bar > 0) {
            for (int i = 0; i < e - s; i++) {
                double t = Math.ceil(s) + i;
                if (t < e) q.add(t - s, t % tab.bar == 0 ? Player.CLICK_STRONG : Player.CLICK, sound ? 0.4f : 0.8f);
            }
        }
        if (sound) {
            for (Tab.Note n : tab.notes) {
                if (n.t >= s - 1e-6 && n.t < e - 1e-6 && n.fret >= 0) q.add(n.t - s, tab.midi(n), 0.7f);
            }
        }
        q.length = e - s;
        if (begin == 0 && tab.bar > 0) for (int i = -tab.bar; i < 0; i++) q.add(i, Player.CLICK, 0.8f);
        if (q.length <= 0) return;
        a.player.play(q, begin == 0 && tab.bar > 0 ? -tab.bar : begin, tab.bpm * speed / 100.0, true);
    }

    private void playRecording() {
        if (pcm == null) return;
        if (slow != null && slowFor == speed) {
            double p = pos > from() && pos < to() - 0.1 ? pos : from();
            a.player.playPcm(slow, speed / 100.0, p, to(), false);
            resume = true;
            return;
        }
        if (slowing) return;
        slowing = true;
        final int want = speed;
        final short[] in = pcm;
        new Thread(new Runnable() {
            @Override public void run() {
                final short[] out = Sound.stretch(in, in.length, want / 100.0);
                a.handler.post(new Runnable() {
                    @Override public void run() {
                        slowing = false;
                        slow = out;
                        slowFor = want;
                        if (a.top() == TabScreen.this && mode == ORIGINAL) playRecording();
                    }
                });
            }
        }, "slow-down").start();
    }

    @Override void ok() {
        if (edit) {
            editPitch = !editPitch;
            return;
        }
        if (mode == WAIT) {
            playOne();
        } else if (a.player.playing()) {
            stop();
        } else {
            start();
        }
    }

    /** In the waiting mode: how this place should sound. */
    private void playOne() {
        Player.Seq q = new Player.Seq();
        for (Tab.Note n : tab.notes) if (Math.abs(n.t - pos) < 1e-3 && n.fret >= 0) q.add(0, tab.midi(n), 0.8f);
        q.length = 1;
        if (q.n == 0) return;
        a.ear.deafUntil = System.currentTimeMillis() + 1900;
        a.player.play(q, 0, 60, false);
    }

    @Override void wheel(int dir) {
        if (edit && editPitch) {
            shift(dir);
        } else if (!edit && mode != WAIT && a.player.playing()) {
            int s = Math.max(40, Math.min(mode == ORIGINAL ? 100 : 150, speed + 5 * dir));
            if (s == speed) return;
            stop();
            speed = s;
            start();
        } else {
            step(dir);
        }
    }

    private void step(int dir) {
        double best = -1;
        for (Tab.Note n : tab.notes) {
            if (dir > 0 && n.t > pos + 1e-3 && (best < 0 || n.t < best)) best = n.t;
            if (dir < 0 && n.t < pos - 1e-3 && n.t > best) best = n.t;
        }
        if (best >= 0) pos = best;
        heard = "";
    }

    @Override public void onNote(int midi) {
        if (mode != WAIT || edit) return;
        heard = Tuning.noteOctave(midi);
        boolean hit = false, any = false;
        for (Tab.Note n : tab.notes) {
            if (Math.abs(n.t - pos) > 1e-3) continue;
            any = true;
            int d = Math.abs(tab.midi(n) - midi);
            if (n.fret < 0 || d == 0 || d == 12) hit = true; // an octave slip of the detector is forgiven
        }
        if (!any || !hit) return;
        hitAt = System.currentTimeMillis();
        double was = pos;
        step(1);
        if (pos == was || loopB > 0 && pos >= loopB - 1e-6) {
            pos = loopA >= 0 ? nearest(loopA) : first();
            a.flash(Lang.t("Пройдено! Сначала", "Done! From the top"));
        }
    }

    // ---- editing ---------------------------------------------------------------------------

    private Tab.Note current() {
        for (Tab.Note n : tab.notes) if (Math.abs(n.t - pos) < 1e-3) return n;
        return null;
    }

    private void shift(int dir) {
        Tab.Note n = current();
        if (n == null || n.fret < 0) return;
        int f = n.fret + dir;
        if (f < 0 && n.string > 0) {
            int d = tab.tuning.midi[n.string] - tab.tuning.midi[n.string - 1];
            n.string--;
            f += d;
        }
        if (f < 0 || f > 24) return;
        n.fret = f;
        playOne();
        store();
    }

    private void store() {
        if (file == null) return;
        try {
            a.store.save(tab, file);
        } catch (IOException e) {
            a.flash(Lang.t("Не сохранилось: нет места?", "Not saved: out of space?"));
        }
    }

    private void change(int newKey, Tuning t) {
        Tab r = source.moved(newKey, t);
        if (r == null) {
            a.flash(Lang.t("На этот гриф не помещается", "Doesn't fit this neck"));
            return;
        }
        key = newKey;
        tab = r;
        pos = nearest(pos);
    }

    // ---- picture ---------------------------------------------------------------------------

    @Override void draw(Ui u) {
        boolean on = a.player.playing() && mode != WAIT && !edit;
        if (mode == ORIGINAL && resume && !a.player.playing()) {
            // the end of the loop or of the recording: again from its start
            pos = from();
            playRecording();
            on = true;
        }
        if (on) shown = now();
        else shown += (pos - shown) * 0.35;
        float scale = tab.recorded ? 190 : 84;
        u.title(tab.name, tab.tuning.title());

        Tab.Note cur = null;
        for (Tab.Note n : tab.notes) if (n.t <= shown + (on ? 0.02 : 0.4) && (cur == null || n.t > cur.t)) cur = n;
        if (!on) cur = current();
        if (cur != null && cur.fret >= 0) {
            u.text(Tuning.noteOctave(tab.midi(cur)), 14, 112, 44, 2, Ui.LEFT);
            u.text(Lang.t((6 - cur.string) + "-я струна, " + (cur.fret == 0 ? "открытая" : cur.fret + "-й лад"),
                    "string " + (6 - cur.string) + ", " + (cur.fret == 0 ? "open" : "fret " + cur.fret)), 130, 106, 24, 1, Ui.LEFT, 336);
        } else if (tab.notes.isEmpty()) {
            u.text(Lang.t("Нот нет, есть запись", "No notes, recording only"), 14, 108, 28, 2, Ui.LEFT);
        }
        float top = 190, gap = 40;
        for (int s = 0; s < 6; s++) {
            float y = top + (5 - s) * gap;
            u.line(34, y, Ui.W, y, 1.2f + (5 - s) * 0.35f, 0);
        }
        if (tab.bar > 0) {
            for (double b = Math.floor((shown - 2) / tab.bar) * tab.bar; (b - shown) * scale < 360; b += tab.bar) {
                float x = NOW_X + (float) (b - shown) * scale - 20;
                if (b >= 0 && x > 34) u.line(x, top, x, top + 5 * gap, 1.5f, 0);
            }
        }
        mark(u, loopA, "[", scale, top, gap);
        mark(u, loopB, "]", scale, top, gap);
        u.line(NOW_X, top - 22, NOW_X, top + 5 * gap + 22, 2, 1);
        for (Tab.Label l : tab.labels) {
            float x = NOW_X + (float) (l.t - shown) * scale;
            if (x > 30 && x < Ui.W) u.text(l.text, x, top - 28, 24, 2, Ui.CENTER);
        }
        float lastX = -99;
        double lastT = -9;
        for (Tab.Note n : tab.notes) {
            float x = NOW_X + (float) (n.t - shown) * scale;
            if (x < 40 || x > Ui.W + 10) continue;
            boolean here = on ? n.t <= shown + 0.02 && n.t + n.dur > shown : Math.abs(n.t - pos) < 1e-3;
            boolean tight = n.t != lastT && x - lastX < 24 && lastX > 0;
            float y = top + (5 - n.string) * gap;
            String s = n.fret < 0 ? "x" : "" + n.fret;
            float size = here ? 36 : tight ? 24 : 29, w = u.width(s, size);
            u.box(x - w / 2 - 3, y - 16, x + w / 2 + 3, y + 16, -1);
            if (here) u.frame(x - w / 2 - 7, y - 20, x + w / 2 + 7, y + 20, 2.5f, 2);
            u.text(s, x, y + size * 0.36f, size, x < NOW_X - 12 && !here ? 1 : 2, Ui.CENTER);
            if (n.mark.length() > 0) u.text(n.mark, x + w / 2 + 9, y - 8, 20, 1, Ui.CENTER);
            lastX = x;
            lastT = n.t;
        }
        // string names stay over the running notes
        u.box(0, top - 20, 32, top + 5 * gap + 20, -1);
        for (int s = 0; s < 6; s++) {
            u.text(Tuning.noteName(tab.tuning.midi[s]), 6, top + (5 - s) * gap + 7, 20, 1, Ui.LEFT, 27);
        }

        if (edit) {
            if (a.ringLast) {
                u.text(editPitch ? Lang.t("Колесо меняет высоту", "Wheel changes the pitch") : Lang.t("Колесо выбирает ноту", "Wheel picks the note"), 240, 455, 26, 2, Ui.CENTER);
            } else {
                u.text(!adjusting() ? Lang.t("Правка нот", "Editing notes") : editPitch ? Lang.t("Смахните: выше, ниже", "Swipe: higher, lower")
                        : Lang.t("Смахните: другая нота", "Swipe: another note"), 240, 455, 26, 2, Ui.CENTER);
            }
            bottom(u, Lang.t("нажать: ", "press: ") + (editPitch ? Lang.t("к выбору", "pick notes") : Lang.t("менять высоту", "change pitch")) + Lang.t(" · меню: удалить, готово", " · menu: delete, done"));
            return;
        }
        if (slowing) {
            u.text(Lang.t("Замедляю…", "Slowing down…"), 240, 455, 28, 2, Ui.CENTER);
        } else if (mode == WAIT) {
            if (!a.ear.working || a.ear.error != null) a.earState(u, 450);
            else if (System.currentTimeMillis() - hitAt < 500) u.tick(240, 462, 46, 2);
            else u.text(heard.length() > 0 ? Lang.t("слышу ", "I hear ") + heard : Lang.t("сыграйте ноту в рамке", "play the framed note"), 240, 455, 26, 1, Ui.CENTER);
        } else if (on && a.player.beat() < 0) {
            u.text("" + (int) Math.ceil(-a.player.beat()), 240, 465, 46, 2, Ui.CENTER);
        } else {
            u.text(modeName() + " · " + (tab.bar > 0 ? Math.round(tab.bpm * speed / 100f) + Lang.t(" уд/мин", " bpm") : speed + "%"),
                    240, 455, 28, 2, Ui.CENTER);
        }
        bottom(u, mode == WAIT ? Lang.t("колесо: по нотам · нажать: звук · меню", "wheel: notes · press: sound · menu")
                : on ? Lang.t("колесо: скорость · нажать: стоп", "wheel: speed · press: stop") : Lang.t("нажать: играть · колесо: по нотам · меню", "press: play · wheel: notes · menu"));
    }

    private void mark(Ui u, double t, String s, float scale, float top, float gap) {
        if (t < 0) return;
        float x = NOW_X + (float) (t - shown) * scale + (s.equals("[") ? -18 : -24);
        if (x < 36 || x > Ui.W) return;
        u.line(x, top - 8, x, top + 5 * gap + 8, 4, 2);
        float d = s.equals("[") ? 10 : -10;
        u.line(x, top - 8, x + d, top - 8, 4, 2);
        u.line(x, top + 5 * gap + 8, x + d, top + 5 * gap + 8, 4, 2);
    }

    // ---- menu ------------------------------------------------------------------------------

    private void cycleMode() {
        mode = (mode + 1) % 3;
        if (mode == ORIGINAL && pcm == null) mode = WAIT;
        if (mode == ORIGINAL && speed > 100) speed = 100;
    }

    @Override boolean back() {
        if (!edit) return false;
        edit = false;
        resetControls();
        sync();
        return true;
    }

    @Override String[] controls() {
        String menu = Lang.t("Меню", "Menu");
        if (edit) return new String[] {Lang.t("Нота", "Note"), Lang.t("Высота", "Pitch"), menu};
        boolean on = mode != WAIT && a.player.playing();
        return new String[] {mode == WAIT ? Lang.t("Звук", "Sound") : on ? Lang.t("Стоп", "Stop") : Lang.t("Играть", "Play"),
                on ? Lang.t("Скорость", "Speed") : Lang.t("По нотам", "Notes"), menu};
    }

    @Override boolean adjustable(int i) {
        return i == 1 || edit && i == 0;
    }

    @Override void focused(int i) {
        if (edit && i < 2) editPitch = i == 1;
    }

    @Override void run(int i) {
        if (i == 0) ok();
        else menu();
    }

    @Override void menu() {
        stop();
        if (edit) {
            a.push(new MenuScreen(a, Lang.t("Правка ноты", "Edit note")) {
                @Override void build() {
                    add(0, Lang.t("Готово", "Done"), "");
                    add(1, Lang.t("Удалить ноту", "Delete note"), "");
                    add(2, Lang.t("На струну толще", "To a thicker string"), "");
                    add(3, Lang.t("На струну тоньше", "To a thinner string"), "");
                }

                @Override void pick(int id) {
                    Tab.Note n = current();
                    if (id == 0) {
                        edit = false;
                        resetControls();
                    } else if (n != null && id == 1) {
                        tab.notes.remove(n);
                        pos = nearest(pos);
                        store();
                    } else if (n != null) {
                        int s = n.string + (id == 2 ? -1 : 1);
                        int f = s < 0 || s > 5 ? -1 : tab.midi(n) - tab.tuning.midi[s];
                        if (n.fret < 0 || f < 0 || f > 24) {
                            a.flash(Lang.t("Там этой ноты нет", "That string can't play it"));
                            return;
                        }
                        n.string = s;
                        n.fret = f;
                        store();
                    }
                    a.pop();
                }
            });
            return;
        }
        a.push(new MenuScreen(a, tab.name) {
            private boolean sure;

            @Override void build() {
                add(0, Lang.t("Режим", "Mode"), modeName());
                add(1, Lang.t("Скорость", "Speed"), speed + "%");
                if (mode == TEMPO) add(2, Lang.t("Звук гитары", "Guitar sound"), sound ? Lang.t("да", "yes") : Lang.t("нет", "no"));
                add(3, Lang.t("Начало петли здесь", "Loop starts here"), loopA >= 0 ? Lang.t("есть", "set") : "");
                add(4, Lang.t("Конец петли здесь", "Loop ends here"), loopB >= 0 ? Lang.t("есть", "set") : "");
                if (loopA >= 0 || loopB >= 0) add(5, Lang.t("Убрать петлю", "Remove the loop"), "");
                add(6, Lang.t("Тональность", "Key"), key == 0 ? Lang.t("исходная", "original") : (key > 0 ? "+" : "") + key + Lang.t(" полутон.", " semit."));
                add(7, Lang.t("Переложить на строй", "Move to tuning"), tab.tuning.title());
                if (pcm != null) add(8, Lang.t("Искать заново", "Transcribe again"), Menus.range(a.recordRange));
                if (file != null && !tab.notes.isEmpty()) add(9, Lang.t("Править ноты", "Edit notes"), "");
                if (file != null) add(10, sure ? Lang.t("Точно удалить?", "Really delete?") : Lang.t("Удалить таб", "Delete tab"), "");
                add(11, Lang.t("Выйти из таба", "Leave the tab"), "");
            }

            @Override void pick(int id) {
                if (id != 10) sure = false;
                switch (id) {
                    case 0: cycleMode(); break;
                    case 1:
                        speed = speed <= 40 ? 100 : speed - 10;
                        break;
                    case 2: sound = !sound; break;
                    case 3:
                        loopA = pos;
                        if (loopB <= loopA) loopB = -1;
                        a.pop();
                        break;
                    case 4:
                        Tab.Note n = current();
                        double end = pos + (n == null ? 0.5 : n.dur);
                        if (end > from()) loopB = end;
                        pos = nearest(from());
                        a.pop();
                        break;
                    case 5:
                        loopA = loopB = -1;
                        break;
                    case 6: change(key >= 6 ? -6 : key + 1, tab.tuning); break;
                    case 7:
                        a.push(new Menus.Tunings(a, tab.tuning, new Menus.OnTuning() {
                            @Override public void chosen(Tuning t) {
                                change(key, t);
                            }
                        }));
                        break;
                    case 8:
                        a.recordRange = (a.recordRange + 1) % Menus.RANGE_MIDI.length;
                        a.save();
                        again();
                        break;
                    case 9:
                        // what is edited is what is saved
                        source = tab;
                        key = 0;
                        edit = true;
                        editPitch = false;
                        resetControls();
                        store();
                        a.pop();
                        break;
                    case 10:
                        if (!sure) {
                            sure = true;
                            break;
                        }
                        a.store.delete(file);
                        a.pop();
                        a.pop();
                        break;
                    default:
                        a.pop();
                        a.pop();
                        break;
                }
            }
        });
    }

    /** The same recording with another range. Replaces the notes, hand corrections included. */
    private void again() {
        final short[] in = pcm;
        final Tuning t = tab.tuning;
        final int low = Menus.RANGE_MIDI[a.recordRange];
        final double a4 = a.a4;
        a.flash(Lang.t("Разбираю заново…", "Transcribing again…"));
        new Thread(new Runnable() {
            @Override public void run() {
                final Tab r = Transcriber.transcribe(in, in.length, t, a4, low);
                a.handler.post(new Runnable() {
                    @Override public void run() {
                        if (low != Menus.RANGE_MIDI[a.recordRange]) return; // changed once more meanwhile
                        r.name = tab.name;
                        tab = source = r;
                        key = 0;
                        pos = first();
                        store();
                        a.flash(Lang.t("Готово, нот: ", "Done, notes: ") + r.notes.size());
                    }
                });
            }
        }, "transcribe").start();
    }
}
