package kz.rokid.nav;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.util.Log;

import java.util.Locale;
import kz.rokid.navshared.Lang;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Speaks short prompts on the glasses speaker. The glasses have no TTS engine, so the phone
 * synthesizes the text and sends PCM back (TYPE_SAY / TYPE_SAY_AUDIO); a local engine is used if
 * one exists; without either it only beeps. The prompt is always on the screen too. "done" runs
 * on the main thread once the prompt ended, so the microphone does not hear it.
 */
final class Speaker {

    private static final String TAG = "NavVoice";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PhoneLink link;
    private TextToSpeech tts;
    private boolean ready;
    private Runnable pending;
    private ToneGenerator tone;
    private int requestId;
    private String waitingId;
    private AudioTrack track;

    Speaker(Context context, PhoneLink link) {
        this.link = link;
        try {
            tts = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status != TextToSpeech.SUCCESS) {
                        Log.i(TAG, "glasses TTS: none (" + status + "), phone speaks");
                        return;
                    }
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                    int r = tts.setLanguage(Lang.english ? Locale.US : new Locale("ru", "RU"));
                    ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                    Log.i(TAG, "glasses TTS ready " + ready);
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

    void say(String text, Runnable done) {
        android.util.Log.i("NavSay", "say: " + text);
        stopPlayback();
        main.removeCallbacksAndMessages(null);
        pending = done;
        if (ready && tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "p");
            safety(8000);
            return;
        }
        // ask the phone to speak it
        final String id = Integer.toString(++requestId);
        waitingId = id;
        if (link.send(new NavMessage(NavMessage.TYPE_SAY).put(NavKeys.TEXT, text).put(NavKeys.MAP_ID, id))) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (id.equals(waitingId)) { // phone too slow: beep and go on
                        waitingId = null;
                        beepThenFinish();
                    }
                }
            }, 3000);
        } else {
            beepThenFinish();
        }
    }

    /** Speech from the phone (Bluetooth thread). */
    void onPhoneAudio(final NavMessage m) {
        main.post(new Runnable() {
            @Override
            public void run() {
                String id = m.get(NavKeys.MAP_ID, "");
                if (!id.equals(waitingId)) return;
                waitingId = null;
                String err = m.get(NavKeys.ERROR);
                byte[] pcm = null;
                try {
                    pcm = err == null ? Base64.decode(m.get(NavKeys.AUDIO, ""), Base64.NO_WRAP) : null;
                } catch (IllegalArgumentException ignored) {
                    // broken
                }
                if (pcm == null || pcm.length < 2) {
                    Log.i(TAG, "phone speech: " + err);
                    beepThenFinish();
                    return;
                }
                play(pcm, m.getInt("r", 22050));
            }
        });
    }

    private void play(byte[] pcm, int rate) {
        try {
            stopPlayback();
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.length)
                    .build();
            track.write(pcm, 0, pcm.length);
            track.play();
            long ms = pcm.length / 2 * 1000L / rate;
            Log.i(TAG, "playing phone speech " + ms + " ms");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    stopPlayback();
                    finished();
                }
            }, ms + 150);
        } catch (RuntimeException e) {
            Log.i(TAG, "play: " + e);
            beepThenFinish();
        }
    }

    private void stopPlayback() {
        if (track != null) {
            try {
                track.stop();
            } catch (RuntimeException ignored) {
                // not playing
            }
            track.release();
            track = null;
        }
    }

    private void beepThenFinish() {
        if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                finished();
            }
        }, 300);
    }

    private void safety(long ms) {
        main.postDelayed(new Runnable() { // safety net if onDone never comes
            @Override
            public void run() {
                finished();
            }
        }, ms);
    }

    boolean hasVoice() {
        return ready;
    }

    void stop() {
        pending = null;
        waitingId = null;
        main.removeCallbacksAndMessages(null);
        stopPlayback();
        if (tts != null && ready) tts.stop();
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
