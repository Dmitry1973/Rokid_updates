package kz.rokid.guitar;

/** Built-in tabs: exercises and melodies in the public domain. Pure Java. */
final class Library {
    private Library() {}

    private static Tab tab(String name, int bpm, int bar, String notes) {
        Tab t = new Tab();
        t.name = name;
        t.bpm = bpm;
        t.bar = bar;
        double at = 0;
        // "string.fret" (string 1 = thin), optional ":beats" (default 1)
        for (String w : notes.trim().split("\\s+")) {
            String[] p = w.split(":");
            double d = p.length > 1 ? Double.parseDouble(p[1]) : 1;
            if (p[0].equals("r")) { // rest
                at += d;
                continue;
            }
            String[] s = p[0].split("\\.");
            t.notes.add(new Tab.Note(at, d, 6 - Integer.parseInt(s[0]), Integer.parseInt(s[1])));
            at += d;
        }
        return t;
    }

    static Tab[] all() {
        StringBuilder warm = new StringBuilder();
        for (int s = 6; s >= 1; s--) for (int f = 1; f <= 4; f++) warm.append(s).append('.').append(f).append(":0.5 ");
        return new Tab[] {
                tab(Lang.t("Разминка 1-2-3-4", "Warm-up 1-2-3-4"), 60, 4, warm.toString()),
                tab(Lang.t("Ода к радости (Бетховен)", "Ode to Joy (Beethoven)"), 80, 4,
                        "1.0 1.0 1.1 1.3 1.3 1.1 1.0 2.3 2.1 2.1 2.3 1.0 1.0:1.5 2.3:0.5 2.3:2 "
                        + "1.0 1.0 1.1 1.3 1.3 1.1 1.0 2.3 2.1 2.1 2.3 1.0 2.3:1.5 2.1:0.5 2.1:2"),
                tab(Lang.t("Jingle Bells, припев (Пьерпонт)", "Jingle Bells, chorus (Pierpont)"), 90, 4,
                        "1.0 1.0 1.0:2 1.0 1.0 1.0:2 1.0 1.3 2.1:1.5 2.3:0.5 1.0:4 "
                        + "1.1 1.1 1.1:1.5 1.1:0.5 1.1 1.0 1.0 1.0:0.5 1.0:0.5 1.0 2.3 2.3 1.0 2.3:2 1.3:2"),
                tab(Lang.t("Greensleeves (народная)", "Greensleeves (traditional)"), 100, 3,
                        "r:2 3.2 2.1:2 2.3 1.0:1.5 1.1:0.5 1.0 2.3:2 2.0 3.0:1.5 3.2:0.5 2.0 2.1:2 3.2 "
                        + "3.2:1.5 3.1:0.5 3.2 2.0:2 3.1 4.2:2"),
                tab(Lang.t("Ля-минорная пентатоника", "A minor pentatonic"), 70, 4,
                        "6.5:0.5 6.8:0.5 5.5:0.5 5.7:0.5 4.5:0.5 4.7:0.5 3.5:0.5 3.7:0.5 2.5:0.5 2.8:0.5 1.5:0.5 1.8:0.5 "
                        + "1.5:0.5 2.8:0.5 2.5:0.5 3.7:0.5 3.5:0.5 4.7:0.5 4.5:0.5 5.7:0.5 5.5:0.5 6.8:0.5 6.5"),
        };
    }
}
