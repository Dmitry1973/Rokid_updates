package kz.rokid.guitar;

/** A tuning: six MIDI notes, index 0 = the thickest (6th) string. Pure Java. */
final class Tuning {
    static final String[] NOTE = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};

    /** Russian name; also the one written to files and settings. On screen: title(). */
    final String name;
    final int[] midi;

    Tuning(String name, int... midi) {
        this.name = name;
        this.midi = midi.clone();
    }

    static final Tuning STANDARD = new Tuning("Стандарт E", 40, 45, 50, 55, 59, 64);

    static final Tuning[] ALL = {
            STANDARD,
            new Tuning("Полтона вниз Eb", 39, 44, 49, 54, 58, 63),
            new Tuning("Тон вниз D", 38, 43, 48, 53, 57, 62),
            new Tuning("1,5 тона вниз C#", 37, 42, 47, 52, 56, 61),
            new Tuning("2 тона вниз C", 36, 41, 46, 51, 55, 60),
            new Tuning("Баритон B", 35, 40, 45, 50, 54, 59),
            new Tuning("Drop D", 38, 45, 50, 55, 59, 64),
            new Tuning("Drop C#", 37, 44, 49, 54, 58, 63),
            new Tuning("Drop C", 36, 43, 48, 53, 57, 62),
            new Tuning("Drop B", 35, 42, 47, 52, 56, 61),
            new Tuning("Drop A#", 34, 41, 46, 51, 55, 60),
            new Tuning("Drop A", 33, 40, 45, 50, 54, 59),
            new Tuning("Двойной Drop D", 38, 45, 50, 55, 59, 62),
            new Tuning("DADGAD", 38, 45, 50, 55, 57, 62),
            new Tuning("Open G", 38, 43, 50, 55, 59, 62),
            new Tuning("Open D", 38, 45, 50, 54, 57, 62),
            new Tuning("Open E", 40, 47, 52, 56, 59, 64),
            new Tuning("Open A", 40, 45, 52, 57, 61, 64),
            new Tuning("Open C", 36, 43, 48, 55, 60, 64),
    };

    /** In the order of ALL. */
    private static final String[] ENGLISH = {
            "Standard E", "Half step down Eb", "Whole step down D", "1.5 steps down C#", "2 steps down C", "Baritone B",
            "Drop D", "Drop C#", "Drop C", "Drop B", "Drop A#", "Drop A", "Double Drop D", "DADGAD",
            "Open G", "Open D", "Open E", "Open A", "Open C",
    };

    static int pc(int midi) {
        return ((midi % 12) + 12) % 12;
    }

    static String noteName(int midi) {
        return NOTE[pc(midi)];
    }

    static String noteOctave(int midi) {
        return noteName(midi) + (midi / 12 - 1);
    }

    static double freq(double midi, double a4) {
        return a4 * Math.pow(2, (midi - 69) / 12);
    }

    static double midiOf(double freq, double a4) {
        return 69 + 12 * Math.log(freq / a4) / Math.log(2);
    }

    boolean same(Tuning o) {
        return java.util.Arrays.equals(midi, o.midi);
    }

    /** "E A D G B E", thick to thin. */
    String letters() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) sb.append(i > 0 ? " " : "").append(noteName(midi[i]));
        return sb.toString();
    }

    /** Name in the current language. */
    String title() {
        if (!Lang.english) return name;
        for (int i = 0; i < ALL.length; i++) if (ALL[i].same(this)) return ENGLISH[i];
        return "Custom tuning";
    }

    String encode() {
        StringBuilder sb = new StringBuilder(name);
        for (int m : midi) sb.append(';').append(m);
        return sb.toString();
    }

    static Tuning decode(String s) {
        try {
            String[] p = s.split(";");
            int[] m = new int[6];
            for (int i = 0; i < 6; i++) m[i] = Integer.parseInt(p[i + 1]);
            return new Tuning(p[0], m);
        } catch (RuntimeException e) {
            return STANDARD;
        }
    }

    /** Known name for these notes, or "Свой строй". */
    static Tuning named(int[] midi) {
        for (Tuning t : ALL) if (java.util.Arrays.equals(t.midi, midi)) return t;
        return new Tuning("Свой строй", midi);
    }
}
