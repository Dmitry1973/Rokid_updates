package kz.rokid.guitar;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Records a phrase, then turns it into a tab. */
final class RecordScreen extends ControlScreen implements Ear.Listener {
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
            a.flash(Lang.t("Звук очков недоступен, берите микрофон", "No glasses audio, use the microphone"));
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
            a.flash(Lang.t("Слишком коротко", "Too short"));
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
                tab.name = Lang.t("Снято ", "Recorded ") + new SimpleDateFormat("dd.MM HH:mm", Locale.US).format(new Date());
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
                        if (file == null) a.flash(Lang.t("Не сохранилось: нет места?", "Not saved: out of space?"));
                        else if (tab.notes.isEmpty()) a.flash(Lang.t("Нот не нашёл, но запись есть", "No notes found, recording kept"));
                        TabScreen s = new TabScreen(a, tab, file);
                        s.setPcm(pcm);
                        a.replace(s);
                    }
                });
            }
        }, "transcribe").start();
    }

    @Override String[] controls() {
        return new String[] {recording ? Lang.t("Стоп", "Stop") : Lang.t("Запись", "Record"), Lang.t("Выйти", "Leave")};
    }

    @Override boolean adjustable(int i) {
        return false;
    }

    @Override void run(int i) {
        if (i == 0) ok();
        else a.pop();
    }

    @Override void menu() {
        if (recording) ok();
        else a.pop();
    }

    @Override void draw(Ui u) {
        if (recording && a.ear.recordingFull()) finish();
        u.title(Lang.t("Снять мелодию", "Transcribe"), a.recordPlayback ? Lang.t("звук в очках", "glasses audio") : Lang.t("микрофон", "microphone"));
        if (busy) {
            u.text(Lang.t("Разбираю на ноты…", "Working out the notes…"), 240, 230, 34, 2, Ui.CENTER);
            return;
        }
        if (recording) {
            double s = a.ear.recordedSeconds();
            u.dot(130, 150, 14, System.currentTimeMillis() / 500 % 2 == 0 ? 2 : 0);
            u.text(String.format(Locale.US, "%d:%04.1f", (int) s / 60, s % 60), 165, 168, 54, 2, Ui.LEFT);
            u.text(heard.toString(), 240, 290, 32, 2, Ui.CENTER);
            u.level(a.ear.level, 340);
            bottom(u, Lang.t("нажать: стоп и разобрать", "press: stop and transcribe"));
            return;
        }
        u.text(Lang.t("Нажмите и играйте", "Press and play"), 240, 160, 36, 2, Ui.CENTER);
        u.text(a.recordPlayback ? Lang.t("Включите музыку на телефоне,", "Play music on the phone,") : Lang.t("Сыграйте сами или поднесите", "Play it yourself or bring"), 240, 230, 23, 1, Ui.CENTER);
        u.text(a.recordPlayback ? Lang.t("звук должен идти через очки", "with sound through the glasses") : Lang.t("очки к колонке", "the glasses to a speaker"), 240, 260, 23, 1, Ui.CENTER);
        a.earState(u, 340);
        bottom(u, Lang.t("нажать: запись · назад: выйти", "press: record · back: leave"));
    }
}
