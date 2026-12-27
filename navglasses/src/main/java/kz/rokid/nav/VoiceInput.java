package kz.rokid.nav;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import java.util.ArrayList;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * One spoken phrase from the glasses microphone.
 *
 * If the glasses have an Android speech recognizer, it is used directly. Otherwise (or after it
 * fails) the phrase is recorded here as 16 kHz mono PCM, streamed to the phone bridge, and the
 * phone's recognizer turns it into text. Both paths report on the main thread.
 */
final class VoiceInput {

    interface Listener {
        void onHeard(String text);

        void onVoiceError(String message);
    }

    private static final int RATE = 16000;
    private static final int FRAME = RATE / 50; // 20 ms
    private static final int CHUNK_FRAMES = 5; // 100 ms per message
    private static final long MAX_MS = 10000;
    private static final long NO_SPEECH_MS = 6000;
    private static final long END_SILENCE_MS = 1000;

    private final Context context;
    private final PhoneLink link;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private SpeechRecognizer local;
    /**
     * The glasses' own recognizer is off: on the Rokid it may be the stock assistant, which
     * opens its UI and acts on the words. Recording here and recognizing on the phone is
     * predictable.
     */
    private static final boolean USE_GLASSES_RECOGNIZER = false;
    private boolean localBroken = !USE_GLASSES_RECOGNIZER;
    private volatile boolean recording;
    private volatile boolean waitingPhone;
    /** Bumped on every new phrase, so an old recorder thread stops for good. */
    private volatile int session;
    private Thread recorder;
    /** Which path the last phrase took, for the screen: "очки" or "телефон". */
    String path = "";

    VoiceInput(Context context, PhoneLink link) {
        this.context = context;
        this.link = link;
    }

    void listen(Listener l) {
        cancel();
        listener = l;
        if (!localBroken && SpeechRecognizer.isRecognitionAvailable(context)) {
            listenLocal();
        } else {
            listenViaPhone();
        }
    }

    void cancel() {
        listener = null;
        session++;
        if (local != null) {
            try {
                local.cancel();
                local.destroy();
            } catch (RuntimeException ignored) {
                // recognizer already gone
            }
            local = null;
        }
        if (recording) {
            recording = false;
            link.send(new NavMessage(NavMessage.TYPE_ASR_END).put(NavKeys.CANCEL, true));
        }
        waitingPhone = false;
    }

    /** Phone answered a streamed phrase. */
    void onPhoneResult(NavMessage m) {
        if (!waitingPhone) return;
        waitingPhone = false;
        recording = false; // an early error (e.g. no permission on the phone) ends the recording
        String err = m.get(NavKeys.ERROR);
        if (err != null) fail(err);
        else heard(m.get(NavKeys.TEXT, ""));
    }

    // ---- recognizer on the glasses --------------------------------------------------------

    private void listenLocal() {
        path = "очки";
        try {
            local = SpeechRecognizer.createSpeechRecognizer(context);
        } catch (RuntimeException e) {
            localBroken = true;
            listenViaPhone();
            return;
        }
        local.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onResults(Bundle results) {
                ArrayList<String> list = results == null ? null
                        : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                destroyLocal();
                heard(list == null || list.isEmpty() ? "" : list.get(0));
            }

            @Override
            public void onError(int error) {
                destroyLocal();
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    fail("Не расслышал");
                } else {
                    // the glasses recognizer does not work here: use the phone from now on
                    localBroken = true;
                    Listener l = listener;
                    if (l != null) listenViaPhone();
                }
            }

            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle partialResults) { }
            @Override public void onEvent(int eventType, Bundle params) { }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            local.startListening(i);
        } catch (RuntimeException e) {
            destroyLocal();
            localBroken = true;
            listenViaPhone();
        }
    }

    private void destroyLocal() {
        if (local == null) return;
        try {
            local.destroy();
        } catch (RuntimeException ignored) {
            // nothing to free
        }
        local = null;
    }

    // ---- record here, recognize on the phone ----------------------------------------------

    private void listenViaPhone() {
        path = "телефон";
        recording = true;
        waitingPhone = true;
        final int id = ++session;
        recorder = new Thread(new Runnable() {
            @Override
            public void run() {
                record(id);
            }
        }, "voice-rec");
        recorder.start();
    }

    private void record(final int id) {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("init");
            rec.startRecording();
        } catch (RuntimeException e) {
            recording = false;
            postFail("Микрофон очков недоступен");
            return;
        }
        if (!link.send(new NavMessage(NavMessage.TYPE_ASR_START).put("r", RATE))) {
            rec.release();
            recording = false;
            postFail("Нет связи с телефоном");
            return;
        }
        short[] frame = new short[FRAME];
        byte[] chunk = new byte[FRAME * 2 * CHUNK_FRAMES];
        int inChunk = 0;
        long start = System.currentTimeMillis();
        long lastVoice = 0;
        double noise = -1;
        int loudFrames = 0;
        boolean speech = false;
        boolean silent = true; // all-zero input = microphone taken by another app
        try {
            while (recording && id == session) {
                int n = rec.read(frame, 0, FRAME);
                if (n <= 0) break;
                double sum = 0;
                for (int i = 0; i < n; i++) {
                    sum += (double) frame[i] * frame[i];
                    if (frame[i] != 0) silent = false;
                    chunk[inChunk++] = (byte) frame[i];
                    chunk[inChunk++] = (byte) (frame[i] >> 8);
                }
                if (inChunk >= chunk.length) {
                    link.send(new NavMessage(NavMessage.TYPE_ASR_DATA)
                            .put(NavKeys.AUDIO, Base64.encodeToString(chunk, 0, inChunk, Base64.NO_WRAP)));
                    inChunk = 0;
                }
                double rms = Math.sqrt(sum / n);
                long now = System.currentTimeMillis();
                if (now - start < 300) {
                    noise = noise < 0 ? rms : (noise * 0.8 + rms * 0.2);
                    continue;
                }
                double thr = Math.max(400, noise * 3);
                if (rms > thr) {
                    if (++loudFrames >= 3) {
                        speech = true;
                        lastVoice = now;
                    }
                } else {
                    loudFrames = 0;
                }
                if (speech && now - lastVoice > END_SILENCE_MS) break;
                if (!speech && now - start > NO_SPEECH_MS) break;
                if (now - start > MAX_MS) break;
            }
        } finally {
            try {
                rec.stop();
            } catch (RuntimeException ignored) {
                // already stopped
            }
            rec.release();
        }
        if (!recording || id != session) return; // cancelled or answered early
        recording = false;
        if (inChunk > 0) {
            link.send(new NavMessage(NavMessage.TYPE_ASR_DATA)
                    .put(NavKeys.AUDIO, Base64.encodeToString(chunk, 0, inChunk, Base64.NO_WRAP)));
        }
        if (!speech) {
            link.send(new NavMessage(NavMessage.TYPE_ASR_END).put(NavKeys.CANCEL, true));
            postFail(silent ? "Микрофон занят (Hi Rokid?)" : "Не слышу речь");
            return;
        }
        link.send(new NavMessage(NavMessage.TYPE_ASR_END));
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (waitingPhone && id == session) {
                    waitingPhone = false;
                    fail("Телефон не ответил");
                }
            }
        }, 15000);
    }

    private void postFail(final String msg) {
        waitingPhone = false;
        main.post(new Runnable() {
            @Override
            public void run() {
                fail(msg);
            }
        });
    }

    private void heard(String text) {
        Listener l = listener;
        listener = null;
        if (l == null) return;
        if (text == null || text.trim().isEmpty()) l.onVoiceError("Не расслышал");
        else l.onHeard(text.trim());
    }

    private void fail(String msg) {
        Listener l = listener;
        listener = null;
        if (l != null) l.onVoiceError(msg);
    }
}
