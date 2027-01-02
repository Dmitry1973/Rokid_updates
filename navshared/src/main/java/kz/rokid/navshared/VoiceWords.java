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
        boolean walk = has(s, "пешк", "пеший", "пешеход", "иду", "ногами", "пройд", "прогул");
        boolean transit = has(s, "транспорт", "автобус", "метро", "трамва", "троллейбус", "маршрутк", "электричк", "общ");
        boolean bike = has(s, "велосипед", "велик", "вело", "байк");
        boolean car = has(s, "машин", "автомоб", "такси", "рул", "колес") || word(s, "авто")
                || (!bike && has(s, "еду", "поеду"));
        // more than one mode = an echo of our own question («пешком, на машине или…»): no answer
        int count = (walk ? 1 : 0) + (transit ? 1 : 0) + (car ? 1 : 0) + (bike ? 1 : 0);
        if (count != 1) return null;
        return walk ? NavKeys.PROFILE_WALK : transit ? NavKeys.PROFILE_TRANSIT : bike ? NavKeys.PROFILE_BIKE
                : NavKeys.PROFILE_CAR;
    }

    /** True if the heard text is mostly our own spoken prompt (the glasses mic hears the speaker). */
    public static boolean isEcho(String heard, String prompt) {
        String h = norm(heard).trim();
        String p = norm(prompt).trim();
        if (h.isEmpty() || p.isEmpty()) return false;
        int content = 0;
        int inPrompt = 0;
        for (String w : h.split(" ")) {
            if (w.length() <= 2) continue;
            content++;
            if ((" " + p + " ").contains(" " + w + " ")) inPrompt++;
        }
        return inPrompt >= 3 && inPrompt * 2 >= content;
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
        else if (word(s, "да", "ага", "правильно", "ок", "окей", "подходит", "поехали", "пошли"))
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

    /** "отсюда", "с места", "моё местоположение", "здесь", "от меня" → the current position. */
    public static boolean isHere(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(java.util.Locale.ROOT).replace('ё', 'е').replaceAll("[^а-яa-z ]", " ").trim();
        return t.matches("(?:.*\\s)?(?:отсюда|здесь|тут|с места|от меня|мое местоположение|местоположение|где я|с текущего|текущее)(?:\\s.*)?");
    }

    private static final String LEAD_VERBS = "(?:построй маршрут|проложи маршрут|маршрут|поехали|поеду|поедем|едем|еду|иду|пойду|пойдем|хочу)";
    private static final String[][] MODE_PHRASES = {
            {NavKeys.PROFILE_WALK, "пешком|пешочком|на своих двоих"},
            {NavKeys.PROFILE_BIKE, "на велосипеде|на велике|на велосипед"},
            {NavKeys.PROFILE_CAR, "на машине|на автомобиле|на авто|на такси|машиной|на машину"},
            {NavKeys.PROFILE_TRANSIT, "на общественном транспорте|общественным транспортом|на транспорте|транспортом"
                    + "|на автобусе|автобусом|на метро|на трамвае|трамваем|на троллейбусе|троллейбусом"
                    + "|на маршрутке|маршруткой|на электричке|электричкой|на поезде|поездом"},
    };

    /**
     * A travel mode said as part of a whole command, at its start or end («на машине до гостиницы
     * ибис», «из аэропорта до ибиса на автобусе»): {profile, the phrase without it}; null if none.
     * Only whole phrases at the edges count, so a place like «автовокзал» or «станция метро
     * 28 мая» keeps its words.
     */
    public static String[] splitMode(String said) {
        if (said == null) return null;
        String s = said.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[,.!?]", " ").replaceAll("\\s+", " ").trim();
        s = s.replaceFirst("^" + LEAD_VERBS + "\\s+", "");
        for (String[] m : MODE_PHRASES) {
            java.util.regex.Matcher a = java.util.regex.Pattern.compile("^(?:" + m[1] + ")(?:\\s+|$)").matcher(s);
            if (a.find()) return new String[] {m[0], bare(s.substring(a.end()).replaceFirst("^" + LEAD_VERBS + "\\s+", ""))};
            java.util.regex.Matcher z = java.util.regex.Pattern.compile("(?:^|\\s+)(?:" + m[1] + ")$").matcher(s);
            if (z.find()) return new String[] {m[0], bare(s.substring(0, z.start()))};
        }
        return null;
    }

    /** A lone preposition left over («пешком до», the rest cut off by the recognizer) is nothing. */
    private static String bare(String rest) {
        String r = rest.trim();
        return r.matches("(?:до|в|во|к|ко|на|из|от)") ? "" : r;
    }

    /**
     * The destination of a phrase that names only where to go: «до гостиницы ибис» → «гостиница
     * ибис». With a mode said ({@code modeSaid}) «в аэропорт», «к морю» count too. Null otherwise.
     */
    public static String destinationOnly(String phrase, boolean modeSaid) {
        if (phrase == null) return null;
        String s = phrase.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[,.!?]", " ").replaceAll("\\s+", " ").trim();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(modeSaid ? "^(?:до|ко|к|в|во|на)\\s+(.+)$" : "^(?:до)\\s+(.+)$").matcher(s);
        if (!m.find()) return null;
        String to = m.group(1).trim();
        if (to.matches(".*\\s(?:от|из|с)\\s.*")) return null; // «до X от Y»: a whole trip, fromTo reads it
        return AddressWords.nominative(to);
    }

    /**
     * The mode for the route: one said in the command wins over a button pressed on the phone
     * (the words are the more deliberate choice); null = ask.
     */
    public static String chooseProfile(String pressed, String spoken) {
        return spoken != null ? spoken : pressed;
    }
}
