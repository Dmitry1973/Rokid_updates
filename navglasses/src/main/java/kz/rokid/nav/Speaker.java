package kz.rokid.nav;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/**
 * Speaks short prompts through the glasses speaker. Without a Russian TTS engine it only beeps;
 * the prompt is always on the screen too. "done" runs on the main thread once the prompt ended,
 * so the microphone does not hear it.
 */
final class Speaker {

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ready;
    private Runnable pending;
    private ToneGenerator tone;

    Speaker(Context context) {
        try {
            tts = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status != TextToSpeech.SUCCESS) return;
                    // navigation guidance, not media: no media focus games with other players
                    tts.setAudioAttributes(new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                    int r = tts.setLanguage(new Locale("ru", "RU"));
                    ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                }
            });
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { finished(); }
                @Override public void onError(String id) { finished(); }
            });
        } catch (RuntimeException e) {
            tts = null;
        }
        try {
            tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70);
        } catch (RuntimeException e) {
            tone = null;
        }
    }

    boolean hasVoice() {
        return ready;
    }

    void say(String text, Runnable done) {
        main.removeCallbacksAndMessages(null);
        pending = done;
        if (ready && tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "p");
            main.postDelayed(new Runnable() { // safety net if onDone never comes
                @Override
                public void run() {
                    finished();
                }
            }, 8000);
        } else {
            if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    finished();
                }
            }, 300);
        }
    }

    void stop() {
        pending = null;
        main.removeCallbacksAndMessages(null);
        if (tts != null) tts.stop();
    }

    void release() {
        stop();
        if (tts != null) tts.shutdown();
        if (tone != null) tone.release();
    }

    private void finished() {
        main.post(new Runnable() {
            @Override
            public void run() {
                Runnable r = pending;
                pending = null;
                if (r != null) r.run();
            }
        });
    }
}
