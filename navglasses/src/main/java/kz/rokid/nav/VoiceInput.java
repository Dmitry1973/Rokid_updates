package kz.rokid.nav;

import kz.rokid.navshared.Lang;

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
import android.util.Log;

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
    /** Silence before giving up on this listen (the «Откуда» step uses 5 s). */
    volatile long noSpeechMs = NO_SPEECH_MS;
    /** Whether the last listen heard any voice at all (silence vs. not understood). */
    volatile boolean hadSpeech;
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
    /** Which path the last phrase took, for the screen: Lang.t("очки", "glasses") or Lang.t("телефон", "phone"). */
    String path = "";

    VoiceInput(Context context, PhoneLink link) {
        this.context = context;
        this.link = link;
    }

    void listen(Listener l) {
        cancel();
        listener = l;
        hadSpeech = false;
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
        path = Lang.t("очки", "glasses");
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
                    fail(Lang.t("Не расслышал", "Didn't catch that"));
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
        path = Lang.t("телефон", "phone");
        recording = true;
        waitingPhone = true;
        final int id = ++session;
        final Thread previous = recorder;
        recorder = new Thread(new Runnable() {
            @Override
            public void run() {
                // the microphone is shared: a capture still opening for a cancelled phrase got the
                // sound and the new one near silence (12-29: level under 60, «Не расслышал»)
                if (previous != null && previous.isAlive()) {
                    try {
                        previous.join(4000);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    Log.i(TAG, "previous capture closed first");
                }
                if (id != session) return;
                record(id);
            }
        }, "voice-rec");
        recorder.start();
    }

    /** Capture formats to try, best first: {source, mask, maskIsIndex(1/0)}. */
    private static final int[][] FORMATS = {
            // what the stock assistant uses: MIC, 8 channels (positional mask 0x6000fc)
            {MediaRecorder.AudioSource.MIC, 0x6000fc, 0},
            {MediaRecorder.AudioSource.MIC, 0xff, 1},
            {MediaRecorder.AudioSource.VOICE_RECOGNITION, 0x6000fc, 0},
            {MediaRecorder.AudioSource.MIC, 0x0f, 1},
            {MediaRecorder.AudioSource.MIC, AudioFormat.CHANNEL_IN_STEREO, 0},
            {MediaRecorder.AudioSource.VOICE_RECOGNITION, AudioFormat.CHANNEL_IN_MONO, 0},
            {MediaRecorder.AudioSource.MIC, AudioFormat.CHANNEL_IN_MONO, 0},
    };
    private static final String TAG = "NavVoice";
    /** Index of the format that delivered sound last time; tried first. */
    private static int goodFormat = -1;

    /** An open capture that delivers real (non-zero) samples, with its first audio. */
    private static final class Capture {
        AudioRecord rec;
        int channels;
        String name;
        short[] first;
        int firstLen;
    }

    private static AudioRecord build(int[] f) {
        AudioFormat.Builder fb = new AudioFormat.Builder()
                .setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT);
        if (f[2] == 1) fb.setChannelIndexMask(f[1]);
        else fb.setChannelMask(f[1]);
        AudioFormat fmt = fb.build();
        int channels = fmt.getChannelCount();
        return new AudioRecord.Builder()
                .setAudioSource(f[0])
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(RATE * 2 * Math.max(1, channels)) // 1 s, sized by hand
                .build();
    }

    /** Tries the formats until one gives non-zero samples in its first ~300 ms. */
    private Capture open(int id) {
        int n = FORMATS.length;
        for (int k = -1; k < n; k++) {
            int i = k < 0 ? goodFormat : k;
            if (i < 0 || (k >= 0 && i == goodFormat)) continue;
            int[] f = FORMATS[i];
            String name = "src " + f[0] + (f[2] == 1 ? " idx 0x" : " mask 0x") + Integer.toHexString(f[1]);
            AudioRecord rec = null;
            try {
                rec = build(f);
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("not initialized");
                rec.startRecording();
                int ch = Math.max(1, rec.getChannelCount());
                short[] probe = new short[RATE * 3 / 10 * ch];
                int got = 0;
                boolean nonZero = false;
                long until = System.currentTimeMillis() + 600;
                while (got < probe.length && System.currentTimeMillis() < until && id == session) {
                    int r = rec.read(probe, got, probe.length - got);
                    if (r <= 0) break;
                    for (int j = got; j < got + r; j++) if (probe[j] != 0) nonZero = true;
                    got += r;
                }
                Log.i(TAG, name + ": channels " + ch + ", read " + got + ", sound " + nonZero);
                if (nonZero) {
                    goodFormat = i;
                    Capture c = new Capture();
                    c.rec = rec;
                    c.channels = ch;
                    c.name = name + " x" + ch;
                    c.first = probe;
                    c.firstLen = got;
                    return c;
                }
            } catch (RuntimeException e) {
                Log.i(TAG, name + ": " + e);
            }
            if (rec != null) {
                try {
                    rec.stop();
                } catch (RuntimeException ignored) {
                    // not started
                }
                rec.release();
            }
            if (id != session) return null;
        }
        return null;
    }

    private void record(final int id) {
        Capture cap = open(id);
        if (cap == null) {
            recording = false;
            postFail(id == session ? Lang.t("Микрофон не запустился", "Microphone didn't start") : Lang.t("Отменено", "Cancelled"));
            return;
        }
        AudioRecord rec = cap.rec;
        int ch = cap.channels;
        if (id != session) {
            // cancelled while the microphone was opening (a tap on «Моё местоположение»): no
            // START, or the phone kept an empty phrase open until the next one (12-29: «pipe
            // closed after 0 B», then error 11)
            Log.i(TAG, "capture opened after cancel: dropped");
            try {
                rec.stop();
            } catch (RuntimeException ignored) {
                // not started
            }
            rec.release();
            return;
        }
        path = Lang.t("телефон, ", "phone, ") + cap.name;
        Log.i(TAG, "capture " + cap.name);
        if (!link.send(new NavMessage(NavMessage.TYPE_ASR_START).put("r", RATE))) {
            rec.stop();
            rec.release();
            recording = false;
            postFail(Lang.t("Нет связи с телефоном", "No link to the phone"));
            return;
        }
        if (id != session) {
            // cancelled between the check and the START: its cancel may have gone first
            link.send(new NavMessage(NavMessage.TYPE_ASR_END).put(NavKeys.CANCEL, true));
            try {
                rec.stop();
            } catch (RuntimeException ignored) {
                // not started
            }
            rec.release();
            return;
        }
        short[] frame = new short[FRAME * ch];
        byte[] chunk = new byte[FRAME * 2 * CHUNK_FRAMES];
        int inChunk = 0;
        double[] energy = new double[ch]; // per channel, smoothed
        double[] report = new double[ch]; // per channel, summed for the 500 ms log line
        int reportFrames = 0;
        long reportAt = System.currentTimeMillis();
        int pick = -1;
        boolean locked = false; // the channel is fixed once speech starts
        long start = System.currentTimeMillis();
        long lastVoice = 0;
        double noise = Double.MAX_VALUE; // quietest 20 ms frame in the first 300 ms
        double thr = 0;
        int loudFrames = 0;
        boolean speech = false;
        int sentBytes = 0;
        short[] pending = cap.first;
        int pendingLen = cap.firstLen;
        try {
            while (recording && id == session) {
                short[] buf;
                int n;
                if (pending != null) {
                    buf = pending;
                    n = pendingLen;
                    pending = null;
                } else {
                    buf = frame;
                    n = rec.read(frame, 0, frame.length);
                    if (n <= 0) break;
                }
                int frames = n / ch;
                // work in 20 ms steps so the probe audio is judged like live audio
                for (int f0 = 0; f0 < frames; f0 += FRAME) {
                    int f1 = Math.min(frames, f0 + FRAME);
                    int len = f1 - f0;
                    if (len <= 0) break;
                    double loudest = 0;
                    int best = 0;
                    for (int c = 0; c < ch; c++) {
                        double e = 0;
                        for (int f = f0; f < f1; f++) {
                            double v = buf[f * ch + c];
                            e += v * v;
                        }
                        e /= len;
                        report[c] += e;
                        energy[c] = energy[c] * 0.7 + e * 0.3;
                        if (energy[c] > energy[best]) best = c;
                        if (c == 0) loudest = Math.sqrt(e); // VAD on the mic channel only
                    }
                    reportFrames++;
                    // device logs: ch0/ch1 = main mic (loudest), ch6/ch7 = playback reference
                    pick = 0;
                    for (int f = f0; f < f1; f++) {
                        short v = buf[f * ch + pick];
                        chunk[inChunk++] = (byte) v;
                        chunk[inChunk++] = (byte) (v >> 8);
                        if (inChunk >= chunk.length) {
                            link.send(new NavMessage(NavMessage.TYPE_ASR_DATA)
                                    .put(NavKeys.AUDIO, Base64.encodeToString(chunk, 0, inChunk, Base64.NO_WRAP)));
                            sentBytes += inChunk;
                            inChunk = 0;
                        }
                    }
                    long now = System.currentTimeMillis();
                    if (now - reportAt >= 500 && reportFrames > 0) {
                        StringBuilder sb = new StringBuilder("rms");
                        for (int c = 0; c < ch; c++) {
                            sb.append(' ').append(Math.round(Math.sqrt(report[c] / reportFrames)));
                            report[c] = 0;
                        }
                        Log.i(TAG, sb + " | pick " + pick + (locked ? " locked" : "") + ", thr " + Math.round(thr)
                                + ", speech " + speech);
                        reportFrames = 0;
                        reportAt = now;
                    }
                    if (now - start < 300) {
                        noise = Math.min(noise, loudest);
                        continue;
                    }
                    if (noise == Double.MAX_VALUE) noise = loudest;
                    // VAD on the loudest channel; capped so a loud start cannot deafen it
                    thr = Math.max(150, Math.min(noise * 3, 900));
                    if (loudest > thr) {
                        if (++loudFrames >= 3) {
                            if (!speech) locked = true;
                            speech = true;
                            lastVoice = now;
                        }
                    } else {
                        loudFrames = 0;
                    }
                }
                long now = System.currentTimeMillis();
                if (speech && now - lastVoice > END_SILENCE_MS) break;
                if (!speech && now - start > noSpeechMs) break;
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
        hadSpeech = speech;
        Log.i(TAG, "end: speech " + speech + ", channel " + pick + "/" + ch + ", noise " + Math.round(noise)
                + ", sent " + sentBytes + " B");
        if (!recording || id != session) return; // cancelled or answered early
        recording = false;
        if (inChunk > 0) {
            link.send(new NavMessage(NavMessage.TYPE_ASR_DATA)
                    .put(NavKeys.AUDIO, Base64.encodeToString(chunk, 0, inChunk, Base64.NO_WRAP)));
        }
        // the phone's recognizer decides whether there was speech; our VAD only ends the phrase
        link.send(new NavMessage(NavMessage.TYPE_ASR_END));
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (waitingPhone && id == session) {
                    waitingPhone = false;
                    fail(Lang.t("Телефон не ответил", "The phone didn't answer"));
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
        if (text == null || text.trim().isEmpty()) l.onVoiceError(Lang.t("Не расслышал", "Didn't catch that"));
        else l.onHeard(text.trim());
    }

    private void fail(String msg) {
        Listener l = listener;
        listener = null;
        if (l != null) l.onVoiceError(msg);
    }
}
