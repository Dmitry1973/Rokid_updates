package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Recognizes a phrase recorded by the glasses microphone with the phone's speech recognizer.
 * The audio arrives over Bluetooth (TYPE_ASR_START / DATA / END) and is fed to the recognizer
 * through a pipe (RecognizerIntent.EXTRA_AUDIO_SOURCE, Android 13+), so the phone's own
 * microphone is not used and the phone can stay in the pocket.
 */
final class PhoneAsr {

    interface Sink {
        void sendToGlasses(NavMessage m);

        /** Makes sure the service may use the microphone; returns how long to wait first, ms. */
        long prepareMic();
    }

    // RecognizerIntent constants from API 33; we compile against API 32.
    private static final String EXTRA_AUDIO_SOURCE = "android.speech.extra.AUDIO_SOURCE";
    private static final String EXTRA_AUDIO_SOURCE_CHANNEL_COUNT = "android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT";
    private static final String EXTRA_AUDIO_SOURCE_ENCODING = "android.speech.extra.AUDIO_SOURCE_ENCODING";
    private static final String EXTRA_AUDIO_SOURCE_SAMPLING_RATE = "android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE";
    private static final int ENCODING_PCM_16BIT = 2;

    /** Last outcome, for the phone status screen. */
    static volatile String status = "—";

    private final Context context;
    private final Handler main;
    private final Sink sink;

    // Bluetooth thread: writer of the current phrase. Writing goes through its own thread, so a
    // recognizer that does not read the pipe can never block the Bluetooth link.
    private volatile Writer writer;

    // main thread only
    private int session;
    private boolean answered = true;
    private SpeechRecognizer recognizer;
    private ParcelFileDescriptor pipeIn;
    /** Last non-blank text from partial or segment results of the current phrase. */
    private String lastText;
    /** The phrase's audio, for one retry with a fresh recognizer. */
    private final java.io.ByteArrayOutputStream phrase = new java.io.ByteArrayOutputStream();
    private volatile boolean audioEnded = true;
    private boolean retried;
    private int phraseRate = 16000;
    private long releasedAt = -100000;
    private static final long SETTLE_MS = 700;

    PhoneAsr(Context context, Handler main, Sink sink) {
        this.context = context;
        this.main = main;
        this.sink = sink;
    }

    /** Called on the Bluetooth thread for every audio message from the glasses. */
    void onGlassesMessage(final NavMessage m) {
        String t = m.type();
        if (NavMessage.TYPE_ASR_DATA.equals(t)) {
            Writer w = writer;
            try {
                byte[] b = Base64.decode(m.get(NavKeys.AUDIO, ""), Base64.NO_WRAP);
                if (w != null) w.add(b);
                if (audioEnded) return;
                synchronized (phrase) {
                    if (phrase.size() < 40 * 32000) phrase.write(b, 0, b.length); // kept for one retry
                }
            } catch (IllegalArgumentException ignored) {
                // broken chunk
            }
            return;
        }
        if (NavMessage.TYPE_ASR_START.equals(t)) {
            final int rate = m.getInt("r", 16000);
            synchronized (phrase) {
                phrase.reset();
            }
            audioEnded = false;
            // open the pipe right away, so the first audio chunks queue up in it
            ParcelFileDescriptor in = null;
            Writer old = writer;
            writer = null;
            if (old != null) old.finish();
            try {
                ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
                in = p[0];
                Writer w = new Writer(new ParcelFileDescriptor.AutoCloseOutputStream(p[1]));
                w.start();
                writer = w;
            } catch (IOException e) {
                in = null;
            }
            final ParcelFileDescriptor readEnd = in;
            main.post(new Runnable() {
                @Override
                public void run() {
                    retried = false;
                    phraseRate = rate;
                    long wait = sink.prepareMic();
                    if (wait <= 0) {
                        begin(rate, readEnd);
                        return;
                    }
                    Log.i("NavVoice", "waiting " + wait + " ms for microphone access");
                    main.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            begin(rate, readEnd);
                        }
                    }, wait); // audio keeps queueing in the pipe meanwhile
                }
            });
        } else if (NavMessage.TYPE_ASR_END.equals(t)) {
            final boolean cancelled = m.getBool(NavKeys.CANCEL);
            Writer w = writer;
            writer = null;
            audioEnded = true;
            if (w != null) {
                if (cancelled) w.finish();
                else w.finishAfterAll(); // end of stream lets the recognizer finish, with every chunk
            }
            main.post(new Runnable() {
                @Override
                public void run() {
                    end(cancelled);
                }
            });
        }
    }

    private static void closeOut(OutputStream o) {
        if (o == null) return;
        try {
            o.close();
        } catch (IOException ignored) {
            // already closed
        }
    }

    /** Main thread: a new phrase; any earlier one is dropped without an answer. */
    private void begin(final int rate, final ParcelFileDescriptor readEnd) {
        releaseSession();
        long since = android.os.SystemClock.uptimeMillis() - releasedAt;
        if (since < SETTLE_MS) {
            // a recognizer destroyed a moment ago is still unbinding from the service; a new one
            // started right away got ERROR_SERVER_DISCONNECTED (11) (12-29: tap «моё местоположение»,
            // then «Куда?» at once). The audio waits in the pipe.
            final int pending = ++session;
            answered = true;
            Log.i("NavVoice", "start waits " + (SETTLE_MS - since) + " ms for the old recognizer");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (pending == session) begin(rate, readEnd);
                }
            }, SETTLE_MS - since);
            return;
        }
        final int my = ++session;
        answered = false;
        lastText = null;
        pipeIn = readEnd;
        if (Build.VERSION.SDK_INT < 33) {
            fail(my, Lang.t("Нужен Android 13+ на телефоне", "The phone needs Android 13+"));
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail(my, Lang.t("Разрешите микрофон в «Мосте навигации»", "Allow the microphone for «Мост навигации»"));
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            fail(my, Lang.t("На телефоне нет распознавания речи", "No speech recognition on the phone"));
            return;
        }
        if (readEnd == null) {
            fail(my, Lang.t("Ошибка канала звука", "Audio link error"));
            return;
        }
        try {
            ComponentName google = googleService();
            recognizer = google != null ? SpeechRecognizer.createSpeechRecognizer(context, google)
                    : SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(new Listener(my));
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Lang.speechTag());
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(EXTRA_AUDIO_SOURCE, readEnd);
            i.putExtra(EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
            i.putExtra(EXTRA_AUDIO_SOURCE_ENCODING, ENCODING_PCM_16BIT);
            i.putExtra(EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate);
            recognizer.startListening(i);
            status = Lang.t("слушаю очки", "listening to the glasses") + (google != null ? " (Google)" : "") + "…";
            Log.i("NavVoice", "start #" + my + " rate " + rate + " service " + google);
        } catch (RuntimeException e) {
            fail(my, Lang.t("Распознавание не запустилось: ", "Recognition didn't start: ") + e.getClass().getSimpleName());
        }
        // the glasses stop after at most 10 s of audio; answer by 25 s whatever happens
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                fail(my, Lang.t("Распознавание не ответило", "Recognition didn't answer"));
            }
        }, 25000);
    }

    /** Main thread: the glasses stopped sending audio. */
    private void end(boolean cancelled) {
        Log.i("NavVoice", "audio end #" + session + (cancelled ? " (cancelled)" : ""));
        if (cancelled) {
            // also stops a retry that waits for the end of the audio
            session++;
            answered = true;
            releaseSession();
            status = Lang.t("отменено на очках", "cancelled on the glasses");
            return;
        }
        if (answered) return;
        // no stopListening(): the end of the pipe ends the stream, and stopping early can
        // drop the last segment. The 25 s timeout covers a recognizer that never answers.
    }

    /** Google's recognizer understands EXTRA_AUDIO_SOURCE; prefer it when installed. */
    private ComponentName googleService() {
        try {
            List<ResolveInfo> list = context.getPackageManager()
                    .queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0);
            for (ResolveInfo ri : list) {
                if (ri.serviceInfo != null && "com.google.android.googlequicksearchbox".equals(ri.serviceInfo.packageName)) {
                    return new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name);
                }
            }
        } catch (RuntimeException ignored) {
            // default recognizer
        }
        return null;
    }

    /** Frees the recognizer and our read end of the pipe. */
    private void releaseSession() {
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (RuntimeException ignored) {
                // gone
            }
            try {
                recognizer.destroy();
            } catch (RuntimeException ignored) {
                // gone
            }
            recognizer = null;
            releasedAt = android.os.SystemClock.uptimeMillis();
        }
        if (pipeIn != null) {
            try {
                pipeIn.close();
            } catch (IOException ignored) {
                // gone
            }
            pipeIn = null;
        }
    }

    void destroy() {
        answered = true;
        session++;
        releaseSession();
        Writer w = writer;
        writer = null;
        if (w != null) w.finish();
    }

    /** Feeds one phrase into the pipe on its own thread; closing it ends the stream. */
    private static final class Writer extends Thread {
        private static final byte[] END = new byte[0];
        private final java.util.concurrent.LinkedBlockingQueue<byte[]> queue =
                new java.util.concurrent.LinkedBlockingQueue<byte[]>(400); // ~40 s of audio
        private final OutputStream out;
        private long written;

        Writer(OutputStream out) {
            super("asr-writer");
            setDaemon(true);
            this.out = out;
        }

        void add(byte[] b) {
            queue.offer(b); // dropped if the recognizer stopped reading long ago
        }

        /** Ends the stream now, dropping what is still queued (cancel, a newer phrase). */
        void finish() {
            queue.clear();
            queue.offer(END);
        }

        /** Ends the stream after every queued chunk is written. */
        void finishAfterAll() {
            if (!queue.offer(END)) finish();
        }

        @Override
        public void run() {
            try {
                while (true) {
                    byte[] b = queue.take();
                    if (b == END) break;
                    out.write(b);
                    written += b.length;
                }
            } catch (IOException e) {
                Log.i("NavVoice", "pipe write: " + e.getMessage()); // recognizer closed its end
            } catch (InterruptedException ignored) {
                // stopping
            }
            Log.i("NavVoice", "pipe closed after " + written + " B");
            closeOut(out);
        }
    }

    private void result(int my, String text) {
        if (my != session || answered) return;
        answered = true;
        status = Lang.t("распознано: «", "recognized: «") + text + "»";
        Log.i("NavVoice", "result #" + my + ": " + text);
        sink.sendToGlasses(new NavMessage(NavMessage.TYPE_ASR_RESULT).put(NavKeys.TEXT, text));
        releaseSession();
    }

    private void fail(int my, String why) {
        if (my != session || answered) return;
        answered = true;
        status = Lang.t("ошибка: ", "error: ") + why;
        Log.i("NavVoice", "fail #" + my + ": " + why);
        sink.sendToGlasses(new NavMessage(NavMessage.TYPE_ASR_RESULT).put(NavKeys.ERROR, why));
        releaseSession();
    }

    /** The service dropped us, not the words: worth one more try with the same audio. */
    private static boolean retryable(int e) {
        return e == 11 // ERROR_SERVER_DISCONNECTED (API 31)
                || e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || e == SpeechRecognizer.ERROR_CLIENT
                || e == SpeechRecognizer.ERROR_SERVER;
    }

    /** Main thread: one more try with a fresh recognizer, fed the phrase recorded so far. */
    private void retry(final int my, int error) {
        retried = true;
        status = Lang.t("повторяю распознавание…", "retrying recognition…");
        Log.i("NavVoice", "retry #" + my + " after code " + error + " with a fresh recognizer");
        final Writer live = writer;
        writer = null; // the live chunks go to the replay buffer only; the replay starts at the end
        if (live != null) live.finish();
        releaseSession();
        final int wait = ++session;
        answered = true;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                replayWhenEnded(wait, 0);
            }
        }, SETTLE_MS);
    }

    private void replayWhenEnded(final int wait, final int waited) {
        if (wait != session) return;
        if (!audioEnded && waited < 12000) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    replayWhenEnded(wait, waited + 200);
                }
            }, 200);
            return;
        }
        byte[] audio;
        synchronized (phrase) {
            audio = phrase.toByteArray();
        }
        ParcelFileDescriptor in = null;
        try {
            ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
            in = p[0];
            Writer w = new Writer(new ParcelFileDescriptor.AutoCloseOutputStream(p[1]));
            for (int off = 0; off < audio.length; off += 3200) {
                int n = Math.min(3200, audio.length - off);
                byte[] c = new byte[n];
                System.arraycopy(audio, off, c, 0, n);
                w.add(c);
            }
            w.finishAfterAll();
            w.start();
        } catch (IOException e) {
            in = null;
        }
        Log.i("NavVoice", "replay " + audio.length + " B");
        begin(phraseRate, in);
    }

    private static String errorText(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return Lang.t("Не расслышал", "Didn't catch that");
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return Lang.t("Нет сети для распознавания", "No network for recognition");
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return Lang.t("Нет доступа к микрофону на телефоне: разрешите «Поверх других приложений» и «Микрофон» для моста", "No microphone access on the phone: allow «Display over other apps» and «Microphone» for the bridge");
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
            case 11: // ERROR_SERVER_DISCONNECTED (API 31)
                return Lang.t("Распознавание оборвалось, скажите ещё раз", "Recognition broke off, say it again");
            case 12: // ERROR_LANGUAGE_NOT_SUPPORTED (API 31)
            case 13: // ERROR_LANGUAGE_UNAVAILABLE (API 31)
                return Lang.t("Нет русского распознавания на телефоне", "No English recognition on the phone");
            default:
                Log.i("NavVoice", "recognizer error code " + e);
                return Lang.t("Распознавание не сработало, скажите ещё раз", "Recognition failed, say it again");
        }
    }

    private static String first(Bundle b) {
        if (b == null) return null;
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null) return null;
        for (String t : list) if (t != null && t.trim().length() > 0) return t.trim();
        return null;
    }

    private static String keys(Bundle b) {
        return b == null ? "null" : b.keySet().toString();
    }

    private final class Listener implements RecognitionListener {
        private final int my;

        Listener(int my) {
            this.my = my;
        }

        private void remember(String kind, Bundle b) {
            String t = first(b);
            Log.i("NavVoice", kind + " #" + my + " keys " + keys(b) + " text " + (t == null ? "-" : "«" + t + "»"));
            if (t != null && my == session) {
                // segments of one phrase add up; partials replace each other
                if ("segment".equals(kind) && lastText != null && !lastText.endsWith(t)) lastText = lastText + " " + t;
                else lastText = t;
            }
        }

        @Override
        public void onResults(Bundle results) {
            remember("results", results);
            String t = first(results);
            if (t == null && my == session) t = lastText;
            if (t == null) fail(my, Lang.t("Не расслышал", "Didn't catch that"));
            else result(my, t);
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            remember("partial", partialResults);
        }

        // API 33 callbacks; we compile against API 32, so no @Override
        public void onSegmentResults(Bundle segmentResults) {
            remember("segment", segmentResults);
        }

        public void onEndOfSegmentedSession() {
            Log.i("NavVoice", "end of segmented session #" + my);
            if (my == session && lastText != null) result(my, lastText);
        }

        @Override
        public void onError(int error) {
            Log.i("NavVoice", "error #" + my + " code " + error + (lastText != null ? ", have «" + lastText + "»" : ""));
            if (my == session && lastText != null
                    && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    || error == SpeechRecognizer.ERROR_CLIENT)) {
                result(my, lastText);
            } else if (my == session && !answered && !retried && retryable(error)) {
                retry(my, error);
            } else {
                fail(my, errorText(error));
            }
        }

        @Override public void onReadyForSpeech(Bundle params) { Log.i("NavVoice", "ready #" + my); }
        @Override public void onBeginningOfSpeech() { Log.i("NavVoice", "speech begins #" + my); }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { Log.i("NavVoice", "speech ends #" + my); }
        @Override public void onEvent(int eventType, Bundle params) { Log.i("NavVoice", "event #" + my + " " + eventType); }
    }
}
