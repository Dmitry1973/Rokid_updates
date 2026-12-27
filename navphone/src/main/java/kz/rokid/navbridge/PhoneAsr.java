package kz.rokid.navbridge;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;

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
    private SpeechRecognizer recognizer;
    private volatile OutputStream pipeOut;
    private ParcelFileDescriptor pipeIn;
    private boolean answered;

    PhoneAsr(Context context, Handler main, Sink sink) {
        this.context = context;
        this.main = main;
        this.sink = sink;
    }

    /** Called on the Bluetooth thread for every audio message from the glasses. */
    void onGlassesMessage(final NavMessage m) {
        String t = m.type();
        if (NavMessage.TYPE_ASR_DATA.equals(t)) {
            OutputStream o = pipeOut;
            if (o == null) return;
            try {
                o.write(Base64.decode(m.get(NavKeys.AUDIO, ""), Base64.NO_WRAP));
            } catch (IOException e) {
                closePipe();
            } catch (IllegalArgumentException ignored) {
                // broken chunk
            }
            return;
        }
        final boolean start = NavMessage.TYPE_ASR_START.equals(t);
        final int rate = m.getInt("r", 16000);
        final boolean cancelled = m.getBool(NavKeys.CANCEL);
        if (start) {
            // open the pipe right away so no early audio chunk is lost
            openPipe();
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (start) begin(rate);
                else end(cancelled);
            }
        });
    }

    private synchronized void openPipe() {
        closePipe();
        try {
            ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
            pipeIn = p[0];
            pipeOut = new ParcelFileDescriptor.AutoCloseOutputStream(p[1]);
        } catch (IOException e) {
            pipeIn = null;
            pipeOut = null;
        }
    }

    private synchronized void closePipe() {
        OutputStream o = pipeOut;
        pipeOut = null;
        if (o != null) {
            try {
                o.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    private void begin(int rate) {
        destroy();
        answered = false;
        if (Build.VERSION.SDK_INT < 33) {
            fail("Нужен Android 13+ на телефоне");
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail("Разрешите микрофон в «Мосте навигации»");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            fail("На телефоне нет распознавания речи");
            return;
        }
        if (pipeIn == null) {
            fail("Ошибка канала звука");
            return;
        }
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(new Listener());
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            i.putExtra(EXTRA_AUDIO_SOURCE, pipeIn);
            i.putExtra(EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
            i.putExtra(EXTRA_AUDIO_SOURCE_ENCODING, ENCODING_PCM_16BIT);
            i.putExtra(EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate);
            recognizer.startListening(i);
            status = "слушаю очки…";
        } catch (RuntimeException e) {
            fail("Распознавание не запустилось: " + e.getClass().getSimpleName());
        }
    }

    private void end(boolean cancelled) {
        closePipe(); // end of stream lets the recognizer finish
        if (cancelled) {
            answered = true;
            destroy();
            return;
        }
        if (recognizer != null) {
            try {
                recognizer.stopListening();
            } catch (RuntimeException ignored) {
                // finishing anyway
            }
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!answered) fail("Распознавание не ответило");
            }
        }, 10000);
    }

    void destroy() {
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (RuntimeException ignored) {
                // gone
            }
            recognizer = null;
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

    private void result(String text) {
        if (answered) return;
        answered = true;
        status = "распознано: «" + text + "»";
        sink.sendToGlasses(new NavMessage(NavMessage.TYPE_ASR_RESULT).put(NavKeys.TEXT, text));
        destroy();
    }

    private void fail(String why) {
        if (answered) return;
        answered = true;
        status = "ошибка: " + why;
        sink.sendToGlasses(new NavMessage(NavMessage.TYPE_ASR_RESULT).put(NavKeys.ERROR, why));
        destroy();
    }

    private static String errorText(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "Не расслышал";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "Нет сети для распознавания";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Нет доступа к микрофону: откройте «Мост навигации» на телефоне";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "Распознавание занято";
            case 12: // ERROR_LANGUAGE_NOT_SUPPORTED (API 31)
            case 13: // ERROR_LANGUAGE_UNAVAILABLE (API 31)
                return "Нет русского распознавания на телефоне";
            default:
                return "Ошибка распознавания " + e;
        }
    }

    private final class Listener implements RecognitionListener {
        @Override
        public void onResults(Bundle results) {
            ArrayList<String> list = results == null ? null
                    : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (list == null || list.isEmpty() || list.get(0).trim().isEmpty()) fail("Не расслышал");
            else result(list.get(0).trim());
        }

        @Override
        public void onError(int error) {
            fail(errorText(error));
        }

        @Override public void onReadyForSpeech(Bundle params) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onPartialResults(Bundle partialResults) { }
        @Override public void onEvent(int eventType, Bundle params) { }
    }
}
