package kz.rokid.guitar;

import java.io.IOException;

/** Shows the address of the page that takes tabs from a phone or computer. */
final class LoadScreen extends Screen {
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
                Tab t = Tab.parseAscii(name.length() == 0 ? "Таб" : name, text, a.tuning);
                if (t == null) return "Не нашёл таба: нужны 6 строк подряд с дефисами и цифрами.";
                try {
                    a.store.save(t, null);
                } catch (IOException e) {
                    return "Не сохранилось: на очках нет места?";
                }
                last = t.name;
                return "Готово: «" + t.name + "», нот: " + t.notes.size() + ", строй " + t.tuning.letters() + ".";
            }
        });
        try {
            server.start();
            address = server.address();
        } catch (IOException e) {
            error = "Порт занят, перезапустите приложение";
        }
    }

    @Override void leave() {
        if (server != null) server.stop();
        server = null;
    }

    @Override void ok() {
        address = server == null ? null : server.address();
    }

    @Override void draw(Ui u) {
        u.title("Загрузить таб", "");
        if (error != null) {
            u.text(error, 240, 200, 24, 2, Ui.CENTER);
        } else if (address == null) {
            u.text("Очки не в Wi-Fi", 240, 150, 34, 2, Ui.CENTER);
            u.text("Подключите их к той же сети,", 240, 210, 24, 1, Ui.CENTER);
            u.text("что и телефон, и нажмите колесо", 240, 242, 24, 1, Ui.CENTER);
        } else {
            u.text("Откройте на телефоне:", 240, 110, 25, 1, Ui.CENTER);
            u.text(address, 240, 165, 38, 2, Ui.CENTER);
            u.text("Телефон и очки в одной сети Wi-Fi.", 240, 230, 22, 1, Ui.CENTER);
            u.text("Вставьте текст таба и отправьте.", 240, 260, 22, 1, Ui.CENTER);
            if (last.length() > 0) {
                u.text("Получен:", 240, 340, 26, 2, Ui.CENTER);
                u.text(last, 240, 376, 26, 2, Ui.CENTER);
            }
        }
        u.hint("работает, пока открыт этот экран");
    }

    @Override boolean moving() {
        return last.length() == 0;
    }
}
