package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Speaks for the glasses: they have no TTS engine, so the phone synthesizes the prompt to a WAV
 * file and sends the PCM over Bluetooth; the glasses play it on their speaker. Results are
 * cached by text, the prompts repeat.
 */
final class SpeechOut {

    interface Sink {
        void sendToGlasses(NavMessage m);
    }

    private final Context context;
    private final Sink sink;
    private TextToSpeech tts;
    private volatile boolean ready;
    private final Map<String, NavMessage> cache = new HashMap<String, NavMessage>();
    private final Map<String, String[]> pending = new HashMap<String, String[]>(); // utterance -> {text, id}

    SpeechOut(Context context, Sink sink) {
        this.context = context;
        this.sink = sink;
        tts = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS) {
                    Log.i("NavVoice", "phone TTS init failed " + status);
                    return;
                }
                ready = setLang(Lang.english);
                Log.i("NavVoice", "phone TTS ready " + ready);
            }
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String u) { }

            @Override
            public void onDone(String u) {
                finished(u, true);
            }

            @Override
            public void onError(String u) {
                finished(u, false);
            }
        });
    }

    private volatile boolean voiceEnglish;

    /** Voice in the language set on the glasses; false if the phone has no such voice. */
    private boolean setLang(boolean en) {
        int r = tts.setLanguage(en ? Locale.US : new Locale("ru", "RU"));
        voiceEnglish = en;
        return r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
    }

    /** Request from the glasses (Bluetooth thread). */
    void say(String text, String id) {
        if (text == null || text.length() == 0) return;
        NavMessage cached;
        synchronized (cache) {
            cached = cache.get(text);
        }
        if (cached != null) {
            sink.sendToGlasses(copyWithId(cached, id));
            return;
        }
        if (ready && voiceEnglish != Lang.english) {
            ready = setLang(Lang.english);
            Log.i("NavVoice", "phone TTS language " + (Lang.english ? "en" : "ru") + " ready " + ready);
            if (!ready) ready = setLang(!Lang.english); // keep the other voice rather than none
        }
        if (!ready) {
            sink.sendToGlasses(new NavMessage(NavMessage.TYPE_SAY_AUDIO).put(NavKeys.MAP_ID, id)
                    .put(NavKeys.ERROR, Lang.t("нет голоса на телефоне", "no voice on the phone")));
            return;
        }
        String u = "say" + System.nanoTime();
        synchronized (pending) {
            pending.put(u, new String[] {text, id});
        }
        File f = new File(context.getCacheDir(), u + ".wav");
        int r = tts.synthesizeToFile(text, new Bundle(), f, u);
        if (r != TextToSpeech.SUCCESS) finished(u, false);
    }

    private static NavMessage copyWithId(NavMessage m, String id) {
        return new NavMessage(NavMessage.TYPE_SAY_AUDIO).put(NavKeys.MAP_ID, id)
                .put("r", m.get("r")).put(NavKeys.AUDIO, m.get(NavKeys.AUDIO));
    }

    private void finished(String u, boolean ok) {
        String[] req;
        synchronized (pending) {
            req = pending.remove(u);
        }
        if (req == null) return;
        File f = new File(context.getCacheDir(), u + ".wav");
        NavMessage out = null;
        if (ok) {
            try {
                out = fromWav(f);
            } catch (IOException e) {
                Log.i("NavVoice", "wav: " + e);
            }
        }
        f.delete();
        if (out == null) {
            sink.sendToGlasses(new NavMessage(NavMessage.TYPE_SAY_AUDIO).put(NavKeys.MAP_ID, req[1])
                    .put(NavKeys.ERROR, Lang.t("синтез не удался", "speech synthesis failed")));
            return;
        }
        synchronized (cache) {
            if (cache.size() > 30) cache.clear();
            cache.put(req[0], out);
        }
        sink.sendToGlasses(copyWithId(out, req[1]));
    }

    /** PCM16 WAV -> message with mono samples (stereo is mixed down). */
    private static NavMessage fromWav(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try {
            int got = 0;
            while (got < b.length) {
                int n = in.read(b, got, b.length - got);
                if (n <= 0) break;
                got += n;
            }
        } finally {
            in.close();
        }
        int rate = 0;
        int channels = 1;
        int bits = 16;
        int pos = 12;
        while (pos + 8 <= b.length) {
            String id = new String(b, pos, 4, "US-ASCII");
            int len = le32(b, pos + 4);
            if (id.equals("fmt ")) {
                channels = le16(b, pos + 10);
                rate = le32(b, pos + 12);
                bits = le16(b, pos + 22);
            } else if (id.equals("data")) {
                if (bits != 16 || rate <= 0) throw new IOException("format " + bits + " bit " + rate + " Hz");
                int start = pos + 8;
                int end = Math.min(b.length, start + (len < 0 ? b.length : len));
                byte[] pcm;
                if (channels == 1) {
                    pcm = new byte[end - start];
                    System.arraycopy(b, start, pcm, 0, pcm.length);
                } else {
                    int frames = (end - start) / (2 * channels);
                    pcm = new byte[frames * 2];
                    for (int i = 0; i < frames; i++) {
                        int o = start + i * 2 * channels;
                        int v = (short) le16(b, o);
                        pcm[2 * i] = (byte) v;
                        pcm[2 * i + 1] = (byte) (v >> 8);
                    }
                }
                return new NavMessage(NavMessage.TYPE_SAY_AUDIO).put("r", rate)
                        .put(NavKeys.AUDIO, Base64.encodeToString(pcm, Base64.NO_WRAP));
            }
            pos += 8 + len + (len & 1);
        }
        throw new IOException("no data chunk");
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8);
    }

    private static int le32(byte[] b, int o) {
        return le16(b, o) | (le16(b, o + 2) << 16);
    }

    void shutdown() {
        if (tts != null) tts.shutdown();
    }
}
