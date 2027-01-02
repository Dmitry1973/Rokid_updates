package kz.rokid.guitar;

/** On-screen language, Russian (default) or English. */
final class Lang {
    static volatile boolean english;

    private Lang() {}

    static String t(String russian, String en) {
        return english ? en : russian;
    }

    /** Named in both languages, so it can be found whichever one is on. */
    static String menuLabel() {
        return english ? "Language / Язык" : "Язык / Language";
    }

    static String current() {
        return english ? "English" : "русский";
    }
}
