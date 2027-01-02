package kz.rokid.guitar;

/** Start menu, tuning choice and other lists. */
final class Menus {
    private Menus() {}

    static final class Home extends MenuScreen {
        Home(MainActivity a) {
            super(a, "Guitar Muster");
        }

        @Override void build() {
            add(0, Lang.t("Тюнер", "Tuner"), a.tuning.title());
            add(1, Lang.t("Аккорды", "Chords"), "");
            add(2, Lang.t("Бой и смена аккордов", "Strumming and changes"), "");
            add(3, Lang.t("Табы", "Tabs"), "");
            add(4, Lang.t("Снять мелодию / соло", "Transcribe melody / solo"), "");
            add(5, Lang.t("Загрузить таб", "Load a tab"), "");
            add(6, Lang.t("Настройки", "Settings"), "");
        }

        @Override void refresh() {
            super.refresh();
            items.set(items.size() - 1, Lang.t("Выход", "Exit"));
        }

        @Override void pick(int id) {
            switch (id) {
                case 0: a.push(new TunerScreen(a)); break;
                case 1: a.push(new ChordScreen(a)); break;
                case 2: a.push(new StrumScreen(a)); break;
                case 3: a.push(new Tabs(a)); break;
                case 4: a.push(new RecordMenu(a)); break;
                case 5: a.push(new LoadScreen(a)); break;
                default: a.push(new Settings(a)); break;
            }
        }

        @Override void menu() {
            ok();
        }
    }

    interface OnTuning {
        void chosen(Tuning t);
    }

    static final class Tunings extends MenuScreen {
        private final OnTuning target;
        private final Tuning now;

        Tunings(MainActivity a, Tuning now, OnTuning target) {
            super(a, Lang.t("Строй", "Tuning"));
            this.now = now;
            this.target = target;
            for (int i = 0; i < Tuning.ALL.length; i++) if (Tuning.ALL[i].same(now)) index = i;
        }

        @Override void build() {
            for (int i = 0; i < Tuning.ALL.length; i++) add(i, Tuning.ALL[i].title(), Tuning.ALL[i].letters());
            add(100, Lang.t("Свой строй…", "Custom tuning…"), "");
        }

        @Override void pick(int id) {
            if (id == 100) {
                a.replace(new Custom(a, now, target));
                return;
            }
            a.pop();
            target.chosen(Tuning.ALL[id]);
        }
    }

    /** Any tuning: each string by semitones. */
    static final class Custom extends MenuScreen {
        private final int[] m;
        private final OnTuning target;
        private boolean change;

        Custom(MainActivity a, Tuning from, OnTuning target) {
            super(a, Lang.t("Свой строй", "Custom tuning"));
            m = from.midi.clone();
            this.target = target;
        }

        @Override void build() {
            for (int i = 0; i < 6; i++) {
                String v = Tuning.noteOctave(m[i]);
                add(i, Lang.t((6 - i) + "-я струна", "String " + (6 - i)), change && i == index ? "‹ " + v + " ›" : v);
            }
            add(10, Lang.t("Готово", "Done"), "");
        }

        @Override void wheel(int dir) {
            if (!change) {
                super.wheel(dir);
                return;
            }
            // not more than a whole tone above the standard: a string may snap
            int v = m[index] + dir, s = Tuning.STANDARD.midi[index];
            if (v >= s - 9 && v <= s + 2) m[index] = v;
            refresh();
        }

        @Override void pick(int id) {
            if (id == 10) {
                a.pop();
                target.chosen(Tuning.named(m));
            } else {
                change = !change;
            }
        }
    }

    static final class Settings extends MenuScreen {
        Settings(MainActivity a) {
            super(a, name());
        }

        private static String name() {
            return Lang.t("Настройки", "Settings");
        }

        @Override void build() {
            add(0, Lang.t("Строй", "Tuning"), a.tuning.title());
            add(1, Lang.t("Эталон ля (A4)", "Reference A4"), Math.round(a.a4) + Lang.t(" Гц", " Hz"));
            add(2, Lang.t("Схемы для левши", "Left-handed diagrams"), a.lefty ? Lang.t("да", "yes") : Lang.t("нет", "no"));
            add(3, Lang.menuLabel(), Lang.current());
        }

        @Override void pick(int id) {
            if (id == 0) {
                a.chooseTuning();
            } else if (id == 1) {
                a.a4 = a.a4 >= 446 ? 432 : a.a4 + 1;
                a.save();
            } else if (id == 2) {
                a.lefty = !a.lefty;
                a.save();
            } else {
                Lang.english = !Lang.english;
                a.save();
                title = name();
            }
        }
    }

    static final class Tabs extends MenuScreen {
        private java.util.List<Store.Entry> list;

        Tabs(MainActivity a) {
            super(a, Lang.t("Табы", "Tabs"));
        }

        @Override void build() {
            list = a.store.list();
            for (int i = 0; i < list.size(); i++) add(i, list.get(i).title, "");
        }

        @Override void pick(int id) {
            Store.Entry e = list.get(id);
            Tab t = a.store.load(e);
            if (t == null) a.flash(Lang.t("Таб не читается", "Can't read this tab"));
            else a.push(new TabScreen(a, t, e.file));
        }
    }

    static final int[] RANGE_MIDI = {0, 57, 64, 69};

    static String range(int i) {
        return i == 0 ? Lang.t("весь гриф", "whole neck") : Lang.t("соло от ", "solo from ") + Tuning.noteOctave(RANGE_MIDI[i]);
    }

    static final class RecordMenu extends MenuScreen {
        RecordMenu(MainActivity a) {
            super(a, Lang.t("Снять мелодию / соло", "Transcribe melody / solo"));
        }

        @Override void build() {
            add(0, Lang.t("Начать запись", "Start recording"), "");
            add(1, Lang.t("Слушать", "Listen to"), a.recordPlayback ? Lang.t("звук в очках", "glasses audio") : Lang.t("микрофон", "microphone"));
            add(2, Lang.t("Искать", "Look in"), range(a.recordRange));
            add(3, Lang.t("Строй", "Tuning"), a.tuning.title());
        }

        @Override void pick(int id) {
            if (id == 0) a.push(new RecordScreen(a));
            else if (id == 1) a.recordPlayback = !a.recordPlayback;
            else if (id == 2) a.recordRange = (a.recordRange + 1) % RANGE_MIDI.length;
            else a.chooseTuning();
            a.save();
        }

        @Override void draw(Ui u) {
            super.draw(u);
            u.text(Lang.t("До 90 секунд. Лучше всего снимается", "Up to 90 seconds. Works best with"), 20, 370, 21, 1, Ui.LEFT);
            u.text(Lang.t("одиночная мелодия без аккордов.", "a single melody, no chords."), 20, 398, 21, 1, Ui.LEFT);
            u.text(Lang.t("Соло поверх группы: «соло от…»,", "Solo over a band: “solo from…”,"), 20, 434, 21, 1, Ui.LEFT);
            u.text(Lang.t("это черновик, его можно править.", "gives a draft you can edit."), 20, 462, 21, 1, Ui.LEFT);
        }
    }
}
