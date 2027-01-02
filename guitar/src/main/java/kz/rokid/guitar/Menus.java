package kz.rokid.guitar;

/** Start menu, tuning choice and other lists. */
final class Menus {
    private Menus() {}

    static final class Home extends MenuScreen {
        Home(MainActivity a) {
            super(a, "Гитара");
        }

        @Override void build() {
            add(0, "Тюнер", a.tuning.name);
            add(1, "Аккорды", "");
            add(2, "Бой и смена аккордов", "");
            add(3, "Табы", "");
            add(4, "Снять мелодию / соло", "");
            add(5, "Загрузить таб", "");
            add(6, "Настройки", "");
        }

        @Override void refresh() {
            super.refresh();
            items.set(items.size() - 1, "Выход");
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
            super(a, "Строй");
            this.now = now;
            this.target = target;
            for (int i = 0; i < Tuning.ALL.length; i++) if (Tuning.ALL[i].same(now)) index = i;
        }

        @Override void build() {
            for (int i = 0; i < Tuning.ALL.length; i++) add(i, Tuning.ALL[i].name, Tuning.ALL[i].letters());
            add(100, "Свой строй…", "");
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
            super(a, "Свой строй");
            m = from.midi.clone();
            this.target = target;
        }

        @Override void build() {
            for (int i = 0; i < 6; i++) {
                String v = Tuning.noteOctave(m[i]);
                add(i, (6 - i) + "-я струна", change && i == index ? "‹ " + v + " ›" : v);
            }
            add(10, "Готово", "");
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
            super(a, "Настройки");
        }

        @Override void build() {
            add(0, "Строй", a.tuning.name);
            add(1, "Эталон ля (A4)", Math.round(a.a4) + " Гц");
            add(2, "Схемы для левши", a.lefty ? "да" : "нет");
        }

        @Override void pick(int id) {
            if (id == 0) {
                a.chooseTuning();
            } else if (id == 1) {
                a.a4 = a.a4 >= 446 ? 432 : a.a4 + 1;
                a.save();
            } else {
                a.lefty = !a.lefty;
                a.save();
            }
        }
    }

    static final class Tabs extends MenuScreen {
        private java.util.List<Store.Entry> list;

        Tabs(MainActivity a) {
            super(a, "Табы");
        }

        @Override void build() {
            list = a.store.list();
            for (int i = 0; i < list.size(); i++) add(i, list.get(i).title, "");
        }

        @Override void pick(int id) {
            Store.Entry e = list.get(id);
            Tab t = a.store.load(e);
            if (t == null) a.flash("Таб не читается");
            else a.push(new TabScreen(a, t, e.file));
        }
    }

    static final String[] RANGE = {"весь гриф", "соло от A3", "соло от E4", "соло от A4"};
    static final int[] RANGE_MIDI = {0, 57, 64, 69};

    static final class RecordMenu extends MenuScreen {
        RecordMenu(MainActivity a) {
            super(a, "Снять мелодию / соло");
        }

        @Override void build() {
            add(0, "Начать запись", "");
            add(1, "Слушать", a.recordPlayback ? "звук в очках" : "микрофон");
            add(2, "Искать", RANGE[a.recordRange]);
            add(3, "Строй", a.tuning.name);
        }

        @Override void pick(int id) {
            if (id == 0) a.push(new RecordScreen(a));
            else if (id == 1) a.recordPlayback = !a.recordPlayback;
            else if (id == 2) a.recordRange = (a.recordRange + 1) % RANGE.length;
            else a.chooseTuning();
            a.save();
        }

        @Override void draw(Ui u) {
            super.draw(u);
            u.text("До 90 секунд. Лучше всего снимается", 20, 370, 21, 1, Ui.LEFT);
            u.text("одиночная мелодия без аккордов.", 20, 398, 21, 1, Ui.LEFT);
            u.text("Соло поверх группы: «соло от…»,", 20, 434, 21, 1, Ui.LEFT);
            u.text("это черновик, его можно править.", 20, 462, 21, 1, Ui.LEFT);
        }
    }
}
