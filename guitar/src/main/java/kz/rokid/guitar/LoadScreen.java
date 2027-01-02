package kz.rokid.guitar;

import java.io.IOException;

/** Shows the address of the page that takes tabs from a phone or computer. */
final class LoadScreen extends ControlScreen {
    private TabServer server;
    private String address, error;
    private String last = "";

    LoadScreen(MainActivity a) {
        super(a);
    }

    @Override void enter() {
        error = null;
        server = new TabServer(a.store, new TabServer.Listener() {
            @Override public String onTab(String name, String text) {
                Tab t = Tab.parseAscii(name.length() == 0 ? Lang.t("Таб", "Tab") : name, text, a.tuning);
                if (t == null) return Lang.t("Не нашёл таба: нужны 6 строк подряд с дефисами и цифрами.", "No tab found: it needs 6 lines in a row with dashes and numbers.");
                try {
                    a.store.save(t, null);
                } catch (IOException e) {
                    return Lang.t("Не сохранилось: на очках нет места?", "Not saved: are the glasses out of space?");
                }
                last = t.name;
                return Lang.t("Готово: «" + t.name + "», нот: " + t.notes.size() + ", строй ",
                        "Done: “" + t.name + "”, notes: " + t.notes.size() + ", tuning ") + t.tuning.letters() + ".";
            }
        });
        try {
            server.start();
            address = server.address();
        } catch (IOException e) {
            error = Lang.t("Порт занят, перезапустите приложение", "Port is busy, restart the app");
        }
    }

    @Override void leave() {
        if (server != null) server.stop();
        server = null;
    }

    @Override void ok() {
        address = server == null ? null : server.address();
    }

    @Override String[] controls() {
        return new String[] {Lang.t("Обновить", "Refresh"), Lang.t("Выйти", "Leave")};
    }

    @Override boolean adjustable(int i) {
        return false;
    }

    @Override void run(int i) {
        if (i == 0) ok();
        else a.pop();
    }

    @Override void draw(Ui u) {
        u.title(Lang.t("Загрузить таб", "Load a tab"), "");
        if (error != null) {
            u.text(error, 240, 200, 24, 2, Ui.CENTER);
        } else if (address == null) {
            u.text(Lang.t("Очки не в Wi-Fi", "No Wi-Fi on the glasses"), 240, 150, 34, 2, Ui.CENTER);
            u.text(Lang.t("Подключите их к той же сети,", "Connect them to the same network"), 240, 210, 24, 1, Ui.CENTER);
            u.text(Lang.t("что и телефон, и нажмите здесь", "as the phone, then press here"), 240, 242, 24, 1, Ui.CENTER);
        } else {
            u.text(Lang.t("Откройте на телефоне:", "Open on the phone:"), 240, 110, 25, 1, Ui.CENTER);
            u.text(address, 240, 165, 38, 2, Ui.CENTER);
            u.text(Lang.t("Телефон и очки в одной сети Wi-Fi.", "Phone and glasses on the same Wi-Fi."), 240, 230, 22, 1, Ui.CENTER);
            u.text(Lang.t("Вставьте текст таба и отправьте.", "Paste the tab text and send it."), 240, 260, 22, 1, Ui.CENTER);
            u.text(Lang.t("Работает, пока открыт этот экран.", "Works while this screen is open."), 240, 290, 22, 1, Ui.CENTER);
            if (last.length() > 0) {
                u.text(Lang.t("Получен:", "Received:"), 240, 340, 26, 2, Ui.CENTER);
                u.text(last, 240, 376, 26, 2, Ui.CENTER);
            }
        }
        bottom(u, Lang.t("нажать: обновить адрес · назад: выйти", "press: refresh the address · back: leave"));
    }

    @Override boolean moving() {
        return last.length() == 0;
    }
}
