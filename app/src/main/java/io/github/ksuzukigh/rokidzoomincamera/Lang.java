package io.github.ksuzukigh.rokidzoomincamera;

/** On-screen language, Russian (default) or English. Pure Java so labels can be unit tested. */
final class Lang {
    /** Set from the saved setting at start and by the menu item. */
    static volatile boolean english;

    private Lang() {}

    static String t(String russian, String en) {
        return english ? en : russian;
    }

    /** Named in both languages, so it can be found whichever one is on. */
    static String menuLabel() {
        return english ? "Language / Язык: English" : "Язык / Language: русский";
    }
}
