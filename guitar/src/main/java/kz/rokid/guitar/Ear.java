package kz.rokid.guitar;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * The glasses microphone: live pitch, note attacks, chord levels and recording.
 * The RV101 cannot start a mono capture, so formats are tried in the order found for Navigation
 * (docs/NAVIGATION.md): 8 channels first; channel 0 = main mic, channel 6 = what the glasses play.
 */
final class Ear {
    interface Listener {
        /** A new note was played (main thread). */
        void onNote(int midi);
    }

    private static final String TAG = "GuitarEar";
    private static final int HOP = 512; // 32 ms
    static final int MAX_SECONDS = 90;
    private static final int[][] FORMATS = {
            {MediaRecorder.AudioSource.MIC, 0x6000fc, 0},
            {MediaRecorder.AudioSource.MIC, 0xff, 1},
            {MediaRecorder.AudioSource.VOICE_RECOGNITION, 0x6000fc, 0},
            {MediaRecorder.AudioSource.MIC, 0x0f, 1},
            {MediaRecorder.AudioSource.MIC, AudioFormat.CHANNEL_IN_STEREO, 0},
            {MediaRecorder.AudioSource.VOICE_RECOGNITION, AudioFormat.CHANNEL_IN_MONO, 0},
            {MediaRecorder.AudioSource.MIC, AudioFormat.CHANNEL_IN_MONO, 0},
    };
    private static int goodFormat = -1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int session;
    private Thread thread;

    volatile Listener listener;
    volatile double a4 = 440;
    /** Live state for the screens. */
    volatile double freq;
    volatile double level; // 0..1, for the bar
    volatile boolean working;
    volatile String error;
    volatile int channels;
    final double[] chroma = new double[12];
    volatile double chromaLevel;
    /** Ignore the microphone until this moment (our own sound is playing). */
    volatile long deafUntil;

    // recording
    private short[] rec;
    private volatile int recLen;
    private volatile int recChannel = -1; // -1 = off

    void start() {
        if (thread != null && working) return;
        final int id = ++session;
        final Thread previous = thread;
        error = null;
        freq = 0;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                if (previous != null) {
                    try {
                        previous.join(3000); // the microphone is shared: let the old capture close
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (id == session) loop(id);
            }
        }, "guitar-ear");
        thread.start();
    }

    void stop() {
        session++;
        working = false;
        recChannel = -1;
        freq = 0;
        level = 0;
    }

    /** True if the capture has the channel with the sound the glasses play. */
    boolean hasPlayback() {
        return channels >= 8;
    }

    void startRecording(boolean playback) {
        rec = new short[MAX_SECONDS * Dsp.RATE];
        recLen = 0;
        recChannel = playback ? 6 : 0;
    }

    short[] stopRecording() {
        recChannel = -1;
        return rec == null ? new short[0] : java.util.Arrays.copyOf(rec, recLen);
    }

    double recordedSeconds() {
        return recLen / (double) Dsp.RATE;
    }

    boolean recordingFull() {
        return recChannel >= 0 && rec != null && recLen >= rec.length;
    }

    private AudioRecord open(int id) {
        for (int k = -1; k < FORMATS.length; k++) {
            int i = k < 0 ? goodFormat : k;
            if (i < 0 || (k >= 0 && i == goodFormat)) continue;
            AudioRecord r = null;
            try {
                int[] f = FORMATS[i];
                AudioFormat.Builder b = new AudioFormat.Builder().setSampleRate(Dsp.RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT);
                if (f[2] == 1) b.setChannelIndexMask(f[1]);
                else b.setChannelMask(f[1]);
                AudioFormat fmt = b.build();
                int ch = Math.max(1, fmt.getChannelCount());
                r = new AudioRecord.Builder().setAudioSource(f[0]).setAudioFormat(fmt)
                        .setBufferSizeInBytes(Dsp.RATE * 2 * ch).build();
                if (r.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("not initialized");
                r.startRecording();
                short[] probe = new short[Dsp.RATE * 3 / 10 * ch];
                int got = 0;
                boolean sound = false;
                while (got < probe.length && id == session) {
                    int n = r.read(probe, got, probe.length - got);
                    if (n <= 0) break;
                    for (int j = got; j < got + n; j++) if (probe[j] != 0) sound = true;
                    got += n;
                }
                Log.i(TAG, "format " + i + ", channels " + ch + ", sound " + sound);
                if (sound && id == session) {
                    goodFormat = i;
                    channels = ch;
                    return r;
                }
            } catch (RuntimeException e) {
                Log.i(TAG, "format " + i + ": " + e);
            }
            close(r);
            if (id != session) return null;
        }
        return null;
    }

    private static void close(AudioRecord r) {
        if (r == null) return;
        try {
            r.stop();
        } catch (RuntimeException ignored) {
            // not started
        }
        r.release();
    }

    private void loop(int id) {
        AudioRecord r = open(id);
        if (r == null) {
            if (id == session) error = Lang.t("Микрофон не запустился", "Microphone didn't start");
            return;
        }
        working = true;
        int ch = channels;
        short[] in = new short[HOP * ch];
        float[] ring = new float[Chord.EAR_LEN];
        double[] yinBuf = Dsp.yinBuffer(), mag = new double[Chord.EAR_LEN / 2], c12 = new double[12];
        Dsp.Pitch p = new Dsp.Pitch();
        Dsp.Fft fft = new Dsp.Fft(Chord.EAR_LEN);
        Dsp.LowPass lp = new Dsp.LowPass(1300);
        NoteGate gate = new NoteGate();
        int tick = 0;
        double[] sum = new double[ch];
        int logged = 0;
        try {
            while (id == session) {
                int got = 0;
                while (got < in.length && id == session) {
                    int n = r.read(in, got, in.length - got);
                    if (n <= 0) {
                        if (id == session) error = Lang.t("Микрофон отключился", "Microphone stopped");
                        return;
                    }
                    got += n;
                }
                for (int i = 0; i < in.length; i++) sum[i % ch] += (double) in[i] * in[i];
                if (++logged % 31 == 0) { // once a second: level of every channel
                    StringBuilder sb = new StringBuilder("rms");
                    for (int i = 0; i < ch; i++) {
                        sb.append(' ').append(Math.round(Math.sqrt(sum[i] / (31.0 * HOP))));
                        sum[i] = 0;
                    }
                    Log.i(TAG, sb + " | Hz " + Math.round(freq * 10) / 10.0);
                }
                int rc = recChannel;
                if (rc >= 0 && rec != null) {
                    int c = Math.min(rc, ch - 1), at = recLen;
                    for (int i = 0; i < HOP && at < rec.length; i++) rec[at++] = in[i * ch + c];
                    recLen = at;
                }
                int src = rc >= 0 ? Math.min(rc, ch - 1) : 0;
                System.arraycopy(ring, HOP, ring, 0, ring.length - HOP);
                for (int i = 0; i < HOP; i++) ring[ring.length - HOP + i] = (float) lp.step(in[i * ch + src]);
                double rms = Dsp.rms(ring, ring.length - HOP, HOP);
                level = Math.max(0, Math.min(1, (20 * Math.log10(rms + 1) - 20) / 55));
                if (System.currentTimeMillis() < deafUntil) {
                    freq = 0;
                    chromaLevel = 0;
                    gate.reset();
                    continue;
                }
                Dsp.yin(ring, ring.length - Dsp.YIN_LEN, yinBuf, p);
                boolean voiced = p.freq > 0 && p.clarity > 0.75 && gate.loud(rms);
                freq = voiced ? p.freq : 0;
                final int note = gate.step(rms, voiced ? (int) Math.round(Tuning.midiOf(p.freq, a4)) : -1);
                if (note >= 0) {
                    Log.i(TAG, "note " + Tuning.noteOctave(note));
                    main.post(new Runnable() {
                        @Override public void run() {
                            Listener l = listener;
                            if (l != null) l.onNote(note);
                        }
                    });
                }
                if (++tick % 4 == 0) {
                    fft.magnitude(ring, 0, ring.length, mag);
                    Chord.chroma(mag, ring.length, a4, c12);
                    synchronized (chroma) {
                        System.arraycopy(c12, 0, chroma, 0, 12);
                    }
                    chromaLevel = gate.loud(rms) ? level : 0;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, e);
            if (id == session) error = Lang.t("Ошибка микрофона", "Microphone error");
        } finally {
            close(r);
            if (id == session) working = false;
        }
    }

    double[] chromaNow() {
        synchronized (chroma) {
            return chroma.clone();
        }
    }
}
