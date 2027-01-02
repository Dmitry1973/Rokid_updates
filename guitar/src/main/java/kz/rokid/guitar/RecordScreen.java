package kz.rokid.guitar;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Records a phrase, then turns it into a tab. */
final class RecordScreen extends Screen implements Ear.Listener {
    private boolean recording, busy, gone;
    private final StringBuilder heard = new StringBuilder();

    RecordScreen(MainActivity a) {
        super(a);
    }

    @Override void enter() {
        if (!busy) a.listen(this);
    }

    @Override void leave() {
        recording = false;
        a.ear.stop();
    }

    @Override void closed() {
        gone = true;
    }

    @Override boolean moving() {
        return true;
    }

    @Override public void onNote(int midi) {
        if (!recording) return;
        heard.append(heard.length() > 0 ? " " : "").append(Tuning.noteName(midi));
        while (heard.length() > 24) heard.delete(0, heard.indexOf(" ") + 1);
    }

    @Override void ok() {
        if (busy || !a.ear.working) return;
        if (recording) {
            finish();
            return;
        }
        if (a.recordPlayback && !a.ear.hasPlayback()) {
            a.flash("Звук очков недоступен, берите микрофон");
            return;
        }
        heard.setLength(0);
        a.ear.startRecording(a.recordPlayback);
        recording = true;
    }

    private void finish() {
        final short[] pcm = a.ear.stopRecording();
        recording = false;
        if (pcm.length < Dsp.RATE / 2) {
            a.flash("Слишком коротко");
            return;
        }
        busy = true;
        a.ear.stop();
        final Tuning t = a.tuning;
        final double a4 = a.a4;
        final int lowest = Menus.RANGE_MIDI[a.recordRange];
        new Thread(new Runnable() {
            @Override public void run() {
                final Tab tab = Transcriber.transcribe(pcm, pcm.length, t, a4, lowest);
                tab.name = "Снято " + new SimpleDateFormat("dd.MM HH:mm", Locale.US).format(new Date());
                File f = null;
                try {
                    // also kept without notes: the recording itself can be slowed down and looped
                    f = a.store.save(tab, null);
                    a.store.savePcm(f, pcm);
                } catch (IOException e) {
                    f = null;
                }
                final File file = f;
                a.handler.post(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        if (gone) return;
                        if (file == null) a.flash("Не сохранилось: нет места?");
                        else if (tab.notes.isEmpty()) a.flash("Нот не нашёл, но запись есть");
                        TabScreen s = new TabScreen(a, tab, file);
                        s.setPcm(pcm);
                        a.replace(s);
                    }
                });
            }
        }, "transcribe").start();
    }

    @Override void menu() {
        if (recording) ok();
        else a.pop();
    }

    @Override void draw(Ui u) {
        if (recording && a.ear.recordingFull()) finish();
        u.title("Снять мелодию", a.recordPlayback ? "звук в очках" : "микрофон");
        if (busy) {
            u.text("Разбираю на ноты…", 240, 230, 34, 2, Ui.CENTER);
            return;
        }
        if (recording) {
            double s = a.ear.recordedSeconds();
            u.dot(130, 150, 14, System.currentTimeMillis() / 500 % 2 == 0 ? 2 : 0);
            u.text(String.format(Locale.US, "%d:%04.1f", (int) s / 60, s % 60), 165, 168, 54, 2, Ui.LEFT);
            u.text(heard.toString(), 240, 290, 32, 2, Ui.CENTER);
            u.level(a.ear.level, 340);
            u.hint("нажать: стоп и разобрать");
            return;
        }
        u.text("Нажмите и играйте", 240, 160, 36, 2, Ui.CENTER);
        u.text(a.recordPlayback ? "Включите музыку на телефоне," : "Сыграйте сами или поднесите", 240, 230, 23, 1, Ui.CENTER);
        u.text(a.recordPlayback ? "звук должен идти через очки" : "очки к колонке", 240, 260, 23, 1, Ui.CENTER);
        a.earState(u, 340);
        u.hint("нажать: запись · назад: выйти");
    }
}
