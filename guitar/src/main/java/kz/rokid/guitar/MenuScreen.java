package kz.rokid.guitar;

import java.util.ArrayList;
import java.util.List;

/** A list. Subclasses fill it in build() and act in pick(). */
abstract class MenuScreen extends Screen {
    private static final int ROW = 46, ROWS = 9;
    final List<String> items = new ArrayList<String>();
    final List<String> values = new ArrayList<String>();
    final List<Integer> ids = new ArrayList<Integer>();
    String title;
    int index;

    MenuScreen(MainActivity a, String title) {
        super(a);
        this.title = title;
    }

    abstract void build();

    abstract void pick(int id);

    void add(int id, String item, String value) {
        ids.add(id);
        items.add(item);
        values.add(value);
    }

    void refresh() {
        items.clear();
        values.clear();
        ids.clear();
        build();
        add(-1, Lang.t("‹ Назад", "‹ Back"), "");
        index = Math.max(0, Math.min(index, items.size() - 1));
    }

    @Override void enter() {
        refresh();
    }

    @Override void wheel(int dir) {
        index = (index + dir + items.size()) % items.size();
    }

    @Override void ok() {
        int id = ids.get(index);
        if (id == -1) {
            a.pop();
            return;
        }
        pick(id);
        if (a.top() == this) refresh();
    }

    @Override void draw(Ui u) {
        u.title(title, "");
        int first = Math.max(0, Math.min(index - ROWS / 2, items.size() - ROWS));
        for (int i = first; i < Math.min(items.size(), first + ROWS); i++) {
            float y = 94 + (i - first) * ROW;
            boolean on = i == index;
            if (on) u.frame(8, y - 32, Ui.W - 8, y + 11, 2.5f, 2);
            String v = values.get(i);
            float vw = v.length() == 0 ? 0 : Math.min(230, u.width(v, 23));
            u.text(items.get(i), 20, y, 26, on ? 2 : 1, Ui.LEFT, Ui.W - 52 - vw);
            if (vw > 0) u.text(v, Ui.W - 20, y, 23, on ? 2 : 1, Ui.RIGHT, 230);
        }
        if (first > 0) u.arrow(Ui.W - 24, 22, 44, -1, 3, 1);
        if (first + ROWS < items.size()) u.arrow(Ui.W - 24, Ui.BOTTOM - 24, Ui.BOTTOM - 2, 1, 3, 1);
    }
}
