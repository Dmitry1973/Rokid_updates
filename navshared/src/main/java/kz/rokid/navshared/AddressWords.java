package kz.rokid.navshared;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a spoken Russian address into search text: number words to digits, and the Aktau-style
 * "микрорайон + дом" form (no street) into its parts.
 */
public final class AddressWords {

    private AddressWords() {
    }

    private static final String[][] UNITS = {
            {"перв", "1"}, {"втор", "2"}, {"трет", "3"}, {"четверт", "4"}, {"пят", "5"}, {"шест", "6"},
            {"седьм", "7"}, {"восьм", "8"}, {"девят", "9"}, {"десят", "10"}, {"одиннадцат", "11"},
            {"двенадцат", "12"}, {"тринадцат", "13"}, {"четырнадцат", "14"}, {"пятнадцат", "15"},
            {"шестнадцат", "16"}, {"семнадцат", "17"}, {"восемнадцат", "18"}, {"девятнадцат", "19"},
            {"двадцат", "20"}, {"тридцат", "30"}, {"сороков", "40"}, {"пятидесят", "50"},
    };
    private static final String[][] CARDINALS = {
            {"один", "1"}, {"одна", "1"}, {"два", "2"}, {"две", "2"}, {"три", "3"}, {"четыре", "4"},
            {"пять", "5"}, {"шесть", "6"}, {"семь", "7"}, {"восемь", "8"}, {"девять", "9"}, {"десять", "10"},
            {"одиннадцать", "11"}, {"двенадцать", "12"}, {"тринадцать", "13"}, {"четырнадцать", "14"},
            {"пятнадцать", "15"}, {"шестнадцать", "16"}, {"семнадцать", "17"}, {"восемнадцать", "18"},
            {"девятнадцать", "19"}, {"двадцать", "20"}, {"тридцать", "30"}, {"сорок", "40"},
            {"пятьдесят", "50"}, {"шестьдесят", "60"}, {"семьдесят", "70"}, {"восемьдесят", "80"},
            {"девяносто", "90"}, {"сто", "100"},
    };

    /** Lower case, number words to digits ("двадцать пять" = 25), "мкр"/"мкрн" = микрорайон. */
    public static String normalize(String said) {
        if (said == null) return "";
        String s = said.toLowerCase(Locale.ROOT).replace('ё', 'е');
        s = s.replaceAll("[,.;:!?]+", " ");
        String[] w = s.trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < w.length; i++) {
            String num = number(w[i]);
            if (num != null && i + 1 < w.length) {
                // "двадцать пять" / "двадцать пятый"
                int tens = Integer.parseInt(num);
                String next = number(w[i + 1]);
                if (tens >= 20 && tens % 10 == 0 && tens < 100 && next != null && Integer.parseInt(next) < 10) {
                    num = Integer.toString(tens + Integer.parseInt(next));
                    i++;
                }
            }
            String word = num != null ? num : w[i];
            if (word.equals("мкр") || word.equals("мкрн") || word.startsWith("микрорайон")) word = "микрорайон";
            if (out.length() > 0) out.append(' ');
            out.append(word);
        }
        // "7-й" -> "7", "7-10" stays
        return out.toString().replaceAll("(\\d+)-?(й|я|е|ой|ый|ий|го|му)(?=\\s|$)", "$1");
    }

    /** Digits for a number word (cardinal or ordinal in any case), else null. */
    static String number(String w) {
        if (w.matches("\\d+")) return w;
        for (String[] c : CARDINALS) if (w.equals(c[0])) return c[1];
        // ordinal endings: седьмой, седьмого, седьмом, седьмая …
        if (w.matches(".*(ой|ый|ий|ого|его|ом|ем|ая|ую|ое|ым|ом)$")) {
            for (String[] u : UNITS) {
                if (w.startsWith(u[0]) && w.length() - u[0].length() <= 3) return u[1];
            }
        }
        return null;
    }

    private static final Pattern MICRO = Pattern.compile(
            "(?:^|\\s)(\\d+)\\s*микрорайон(?:\\s+дом)?\\s+(\\d+[а-я]?)(?:\\s|$)|"
                    + "(?:^|\\s)микрорайон\\s+(\\d+)(?:\\s+дом)?\\s+(\\d+[а-я]?)(?:\\s|$)|"
                    + "^(\\d+)\\s*-\\s*(\\d+[а-я]?)$");

    /** {district, house} for "7 микрорайон дом 10", "микрорайон 7 дом 10" or "7-10"; else null. */
    public static String[] microdistrict(String normalized) {
        Matcher m = MICRO.matcher(normalized);
        if (!m.find()) return null;
        for (int g = 1; g <= 5; g += 2) {
            if (m.group(g) != null) return new String[] {m.group(g), m.group(g + 1)};
        }
        return null;
    }

    private static final Pattern FROM_TO = Pattern.compile(
            "^\\s*(?:от|из|с)\\s+(.+?)\\s+(?:до|в сторону)\\s+(.+?)\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** "от вокзала до отеля Хилтон" → {"вокзала", "отеля Хилтон"}; null if not a from-to phrase. */
    public static String[] fromTo(String query) {
        if (query == null) return null;
        Matcher m = FROM_TO.matcher(query);
        if (!m.find()) return null;
        return new String[] {m.group(1), m.group(2)};
    }
}
