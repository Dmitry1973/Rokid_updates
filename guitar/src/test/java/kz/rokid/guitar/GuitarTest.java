package kz.rokid.guitar;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** The listening and tab code on a synthesized guitar (no Android classes). */
public class GuitarTest {
    private static short[] play(int[] midi, double step, double tail) {
        float[] a = new float[(int) ((0.3 + midi.length * step + tail) * Dsp.RATE)];
        for (int i = 0; i < midi.length; i++) {
            float[] p = Sound.pluck(Tuning.freq(midi[i], 440), step, Dsp.RATE, i + 1);
            int o = (int) ((0.3 + i * step) * Dsp.RATE);
            for (int k = 0; k < p.length && o + k < a.length; k++) a[o + k] += p[k] * 5000;
        }
        short[] s = new short[a.length];
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < s.length; i++) s[i] = (short) (a[i] + r.nextGaussian() * 10);
        return s;
    }

    private static int[] midi(Tab t) {
        int[] m = new int[t.notes.size()];
        for (int i = 0; i < m.length; i++) m[i] = t.midi(t.notes.get(i));
        return m;
    }

    @Test public void pitchOfEveryTuning() {
        for (Tuning t : Tuning.ALL) for (int m : t.midi) {
            float[] w = new float[Dsp.YIN_LEN];
            double f = Tuning.freq(m, 440);
            for (int i = 0; i < w.length; i++) for (int h = 1; h < 6; h++) w[i] += Math.sin(2 * Math.PI * f * h * i / Dsp.RATE) / h;
            Dsp.Pitch p = new Dsp.Pitch();
            Dsp.yin(w, 0, Dsp.yinBuffer(), p);
            assertEquals(t.name, m, Tuning.midiOf(p.freq, 440), 0.02);
        }
    }

    @Test public void transcribesMelody() {
        int[] m = {69, 72, 74, 76, 79, 76, 74, 72, 69, 67, 69, 69};
        short[] s = play(m, 0.25, 0.2);
        assertArrayEquals(m, midi(Transcriber.transcribe(s, s.length, Tuning.STANDARD, 440, 0)));
    }

    @Test public void slowDownKeepsPitch() {
        int[] m = {64, 67, 69};
        short[] s = Sound.stretch(play(m, 0.4, 0.2), (int) (1.7 * Dsp.RATE), 0.5);
        assertArrayEquals(m, midi(Transcriber.transcribe(s, s.length, Tuning.STANDARD, 440, 0)));
    }

    @Test public void chordShapes() {
        assertEquals("x02210", Chord.shapes(9, 1, Tuning.STANDARD, 3).get(0).text());
        assertEquals("000", Chord.shapes(0, 5, Tuning.ALL[8], 3).get(0).text().substring(0, 3)); // drop C power chord
        for (int r = 0; r < 12; r++) for (int k = 0; k < 4; k++) {
            List<Chord.Shape> l = Chord.shapes(r, k, Tuning.STANDARD, 5);
            assertFalse(l.isEmpty());
            for (Chord.Shape s : l) for (int f : s.fret) assertTrue(f <= 12);
        }
    }

    @Test public void asciiTab() {
        Tab t = Tab.parseAscii("x", "  Am\nd|-0--10-| x2\nA|------|\nF|------|\nC|------|\nG|------|\nC|-0----|\n", Tuning.STANDARD);
        assertEquals("Drop C", t.tuning.name);
        assertArrayEquals(new int[] {36, 62, 72}, midi(t));
        assertEquals("Am", t.labels.get(0).text);
        assertEquals(t.encode(), Tab.decode(t.encode()).encode());
        assertNull(Tab.parseAscii("x", "just - a - text\n\n\n\n\n\n\n", Tuning.STANDARD));
    }

    @Test public void everyTuningHasAnEnglishName() {
        try {
            for (Tuning t : Tuning.ALL) {
                Lang.english = true;
                assertFalse(t.title(), t.title().equals("Custom tuning") || t.title().matches(".*[\\u0400-\\u04ff].*"));
                // the saved form stays the same whichever language is on
                assertTrue(t.encode().startsWith(t.name + ";"));
                Lang.english = false;
                assertEquals(t.name, t.title());
            }
        } finally {
            Lang.english = false;
        }
    }

    @Test public void movedKeepsMusic() {
        for (Tab t : Library.all()) {
            Tab m = t.moved(0, Tuning.ALL[6]);
            assertArrayEquals(midi(t), midi(m));
        }
    }
}
