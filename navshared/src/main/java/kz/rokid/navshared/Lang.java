package kz.rokid.navshared;

/**
 * Language of the navigation texts, Russian (default) or English. One switch in the glasses menu
 * sets both apps: the glasses send it to the bridge with every request and mode message.
 */
public final class Lang {
    /** Set from the saved setting at start, by the glasses menu, and on the bridge from the glasses. */
    public static volatile boolean english;

    private Lang() {
    }

    public static String t(String russian, String en) {
        return english ? en : russian;
    }

    /** Named in both languages, so it can be found whichever one is on. */
    public static String menuLabel() {
        return english ? "Language / Язык: English" : "Язык / Language: русский";
    }

    /** Speech recognition / synthesis language tag. */
    public static String speechTag() {
        return english ? "en-US" : "ru-RU";
    }
}
