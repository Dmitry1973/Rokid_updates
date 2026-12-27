package kz.rokid.navshared;

import java.util.Locale;

/** Understands the short Russian answers of the voice route dialog. */
public final class VoiceWords {

    /** parseChoice result: the user wants to stop. */
    public static final int CANCEL = -2;
    /** parseChoice result: not understood. */
    public static final int UNKNOWN = -1;

    private VoiceWords() {
    }

    /** Travel mode from an answer like "пешком", "на машине", "на автобусе"; null if unclear. */
    public static String parseMode(String said) {
        String s = norm(said);
        if (s.isEmpty()) return null;
        if (has(s, "пешк", "пеший", "пешеход", "иду", "ногами", "пройд", "прогул")) return NavKeys.PROFILE_WALK;
        if (has(s, "транспорт", "автобус", "метро", "трамва", "троллейбус", "маршрутк", "электричк", "общ"))
            return NavKeys.PROFILE_TRANSIT;
        if (has(s, "машин", "авто", "такси", "рул", "еду", "поеду", "колес")) return NavKeys.PROFILE_CAR;
        return null;
    }

    /**
     * Choice among n listed places: "да" / "первый" = 0, "второй" = 1, "третий" = 2,
     * "нет" / "отмена" = CANCEL, else UNKNOWN.
     */
    public static int parseChoice(String said, int n) {
        String s = norm(said);
        if (s.isEmpty()) return UNKNOWN;
        if (has(s, "отмен", "стоп", "не надо", "выход", "нет")) return CANCEL;
        int i = UNKNOWN;
        if (has(s, "перв", "один") || word(s, "1")) i = 0;
        else if (has(s, "втор") || word(s, "два", "2")) i = 1;
        else if (has(s, "трет") || word(s, "три", "3")) i = 2;
        else if (word(s, "да", "ага", "верно", "правильно", "точно", "ок", "окей", "подходит", "туда", "поехали", "пошли"))
            i = 0;
        return i < n ? i : UNKNOWN;
    }

    /** True if s contains one of the words as a whole word. */
    private static boolean word(String s, String... words) {
        for (String w : words) {
            if (s.contains(" " + w + " ")) return true;
        }
        return false;
    }

    private static String norm(String s) {
        if (s == null) return "";
        return " " + s.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }

    /** True if any word of s starts with one of the stems (multi-word stems match as a phrase). */
    private static boolean has(String s, String... stems) {
        for (String st : stems) {
            if (s.contains(" " + st)) return true;
        }
        return false;
    }
}
