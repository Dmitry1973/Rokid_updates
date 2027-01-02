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

    private static final Pattern HOUSE = Pattern.compile("(?:^|\\s)дом\\s+(\\d+[а-я]?(?:/\\d+)?)(?=\\s|$)");
    private static final Pattern DISTRICT = Pattern.compile(
            "(?:^|\\s)(\\d+)\\s*микрорайон(?=\\s|$)|(?:^|\\s)микрорайон\\s+(\\d+)(?=\\s|$)");

    /** {district, house} for "7 микрорайон дом 20", "микрорайон 7 дом 20" or "7-20"; else null. */
    public static String[] microdistrict(String normalized) {
        // an explicit «дом N» wins, in any order and with other words (a city) around:
        // «дом 38 микрорайон 14 алматы», «алматы дом 38 14 микрорайон»
        Matcher h = HOUSE.matcher(normalized);
        if (h.find()) {
            String rest = (normalized.substring(0, h.start()) + " " + normalized.substring(h.end())).trim();
            Matcher d = DISTRICT.matcher(rest);
            if (d.find()) return new String[] {d.group(1) != null ? d.group(1) : d.group(2), h.group(1)};
        }
        Matcher m = MICRO.matcher(normalized);
        if (!m.find()) return null;
        for (int g = 1; g <= 5; g += 2) {
            if (m.group(g) != null) return new String[] {m.group(g), m.group(g + 1)};
        }
        return null;
    }

    private static final String FROM = "(?:от|из|изо|с|со|from)";
    private static final Pattern FROM_TO = Pattern.compile(
            "^(.*?)(?:^|\\s)" + FROM + "\\s+(.+?)\\s+(?:до|к|ко|to)\\s+(.+?)\\s*$", Pattern.UNICODE_CASE);
    private static final Pattern FROM_TO_LOOSE = Pattern.compile(
            "^(.*?)(?:^|\\s)" + FROM + "\\s+(.+?)\\s+(?:в|во|на|into|towards)\\s+(.+?)\\s*$", Pattern.UNICODE_CASE);
    private static final Pattern TO_FROM = Pattern.compile(
            "^(.*?)(?:^|\\s)(?:до|к|ко|to)\\s+(.+?)\\s+" + FROM + "\\s+(.+?)\\s*$", Pattern.UNICODE_CASE);
    private static final Pattern CITY_TAIL = Pattern.compile("^(.+?)\\s+(?:в городе|город|г\\.?|in)\\s+(\\S+)$");

    /**
     * A from-to phrase: {from, to, city}. "баку из аэропорта до гостиницы ирбис" →
     * {"аэропорт", "гостиница ирбис", "баку"}; city is "" when none was said. Words before the
     * phrase name the city for both points. Null if the phrase has no start.
     */
    public static String[] fromTo(String query) {
        if (query == null) return null;
        String q = query.toLowerCase(java.util.Locale.ROOT).replace('ё', 'е')
                .replaceAll("[,.!?]", " ").replaceAll("\\s+", " ").trim();
        q = q.replaceFirst("^(?:маршрут|построй маршрут|проложи маршрут|поехали|пешком|на машине|на велосипеде"
                + "|route|navigate|take me|go|on foot|by car|by bike)\\s+", "");
        String from = null, to = null, city = "";
        Matcher m = FROM_TO.matcher(q);
        if (m.find()) {
            city = m.group(1);
            from = m.group(2);
            to = m.group(3);
        } else if ((m = TO_FROM.matcher(q)).find()) {
            city = m.group(1);
            to = m.group(2);
            from = m.group(3);
        } else if ((m = FROM_TO_LOOSE.matcher(q)).find()) {
            city = m.group(1);
            from = m.group(2);
            to = m.group(3);
        } else {
            return null;
        }
        city = city.replaceFirst("^(?:в городе|город|в|in)\\s+", "").trim();
        from = from.replaceFirst("^the\\s+", "");
        to = to.replaceFirst("^the\\s+", "");
        Matcher t = CITY_TAIL.matcher(to);
        if (city.length() == 0 && t.find()) {
            to = t.group(1);
            city = t.group(2);
        }
        return new String[] {nominative(from.trim()), nominative(to.trim()), city};
    }

    private static final String[][] CASES = {
            {"аэропорта", "аэропорт"}, {"вокзала", "вокзал"}, {"гостиницы", "гостиница"}, {"отеля", "отель"},
            {"площади", "площадь"}, {"улицы", "улица"}, {"проспекта", "проспект"}, {"парка", "парк"},
            {"рынка", "рынок"}, {"базара", "базар"}, {"станции", "станция"}, {"центра", "центр"},
            {"торгового", "торговый"}, {"микрорайона", "микрорайон"}, {"дома", "дом"}, {"кафе", "кафе"},
            {"ресторана", "ресторан"}, {"музея", "музей"}, {"театра", "театр"}, {"больницы", "больница"},
            {"аптеки", "аптека"}, {"магазина", "магазин"}, {"порта", "порт"}, {"пляжа", "пляж"},
            {"набережной", "набережная"}, {"бульвара", "бульвар"}, {"старого", "старый"}, {"города", "город"},
            {"башни", "башня"}, {"мечети", "мечеть"}, {"метро", "метро"}, {"моря", "море"}, {"school", "school"}};

    /** Puts the usual place words of a "от X до Y" phrase back into the nominative case. */
    public static String nominative(String s) {
        String[] w = s.split(" ");
        StringBuilder b = new StringBuilder();
        for (String x : w) {
            String y = x;
            for (String[] c : CASES) {
                if (x.equals(c[0])) {
                    y = c[1];
                    break;
                }
            }
            if (b.length() > 0) b.append(' ');
            b.append(y);
        }
        return b.toString();
    }

    /**
     * Likely nominative forms of a name said in the genitive ("девичьей башни" → "девичья башня",
     * "приморского бульвара" → "приморский бульвар", "площади фонтанов" → "площадь фонтанов").
     * Only the first two words change (the rest is usually a name in its own case). The input
     * itself comes first; at most 4 forms.
     */
    public static java.util.List<String> nominativeForms(String s) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        out.add(s);
        String[] w = s.split(" ");
        if (w.length == 0) return out;
        java.util.List<String> a = wordForms(w[0]);
        java.util.List<String> b = w.length > 1 ? wordForms(w[1]) : java.util.Collections.singletonList("");
        StringBuilder rest = new StringBuilder();
        for (int i = 2; i < w.length; i++) rest.append(' ').append(w[i]);
        for (String x : a) {
            for (String y : b) {
                String f = (x + (y.length() > 0 ? " " + y : "") + rest).trim();
                if (!out.contains(f) && out.size() < 4) out.add(f);
            }
        }
        return out;
    }

    private static java.util.List<String> wordForms(String w) {
        java.util.List<String> f = new java.util.ArrayList<String>();
        String n = nominative(w);
        if (!n.equals(w)) {
            f.add(n);
            return f;
        }
        int l = w.length();
        if (l >= 5 && w.matches(".*[а-я]")) {
            if (w.endsWith("ьей")) f.add(w.substring(0, l - 3) + "ья");          // девичьей → девичья
            else if (w.endsWith("ей")) f.add(w.substring(0, l - 2) + "яя");      // синей → синяя
            else if (w.endsWith("ой")) f.add(w.substring(0, l - 2) + "ая");      // приморской → приморская
            else if (w.endsWith("ого")) f.add(w.substring(0, l - 3) + (w.matches(".*[кгхжшчщ]ого") ? "ий" : "ый"));
            else if (w.endsWith("его")) f.add(w.substring(0, l - 3) + "ий");
            else if (w.endsWith("ии")) f.add(w.substring(0, l - 1) + "я");       // станции → станция
            else if (w.endsWith("ни") || w.endsWith("ли") || w.endsWith("ри")) {
                f.add(w.substring(0, l - 1) + "я");                              // башни → башня
                f.add(w.substring(0, l - 1) + "ь");                              // площади-like
            } else if (w.endsWith("ди") || w.endsWith("ти") || w.endsWith("си")) {
                f.add(w.substring(0, l - 1) + "ь");                              // площади → площадь
            } else if (w.endsWith("ы")) f.add(w.substring(0, l - 1) + "а");      // улицы → улица
            else if (w.endsWith("ки") || w.endsWith("ги") || w.endsWith("хи")) f.add(w.substring(0, l - 1) + "а");
            else if (w.endsWith("ея")) f.add(w.substring(0, l - 1) + "й");       // музея → музей
            else if (w.endsWith("а") && !w.endsWith("ая")) f.add(w.substring(0, l - 1)); // бульвара → бульвар
        }
        if (f.isEmpty()) f.add(w);
        return f;
    }

    private static final String[][] LATIN = {
            {"дж", "j"}, {"щ", "shch"}, {"ш", "sh"}, {"ч", "ch"}, {"ж", "zh"}, {"х", "kh"}, {"ц", "ts"},
            {"ю", "yu"}, {"я", "ya"}, {"ё", "yo"}, {"й", "y"}, {"ы", "y"}, {"э", "e"}, {"ъ", ""}, {"ь", ""},
            {"а", "a"}, {"б", "b"}, {"в", "v"}, {"г", "g"}, {"д", "d"}, {"е", "e"}, {"з", "z"}, {"и", "i"},
            {"к", "k"}, {"л", "l"}, {"м", "m"}, {"н", "n"}, {"о", "o"}, {"п", "p"}, {"р", "r"}, {"с", "s"},
            {"т", "t"}, {"у", "u"}, {"ф", "f"}};

    /** Words that are written in Latin letters in place names («молл» is «mall»). */
    private static final String[][] LATIN_WORDS = {{"молл", "mall"}, {"плаза", "plaza"}, {"сити", "city"},
            {"парк", "park"}, {"тауэр", "tower"}, {"хаус", "house"}};

    /**
     * Latin spellings of a name said or typed in Cyrillic, for names that OSM keeps only in Latin
     * letters («ибис» → «ibis»). The second form spells «дж» as «c» and «ч» as «c», as
     * Azerbaijani and Turkish do («генджлик молл» → «genclik mall»). Empty if nothing changes.
     */
    public static java.util.List<String> latinForms(String s) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        String low = s.toLowerCase(java.util.Locale.ROOT).replace('ё', 'е');
        if (!low.matches(".*[а-я].*")) return out;
        StringBuilder w = new StringBuilder();
        for (String word : low.split(" ")) {
            String t = word;
            for (String[] lw : LATIN_WORDS) if (t.equals(lw[0])) t = lw[1];
            w.append(w.length() > 0 ? " " : "").append(t);
        }
        String a = w.toString();
        String b = a.replace("дж", "c").replace("ч", "c").replace("ш", "s");
        out.add(translit(a));
        String tb = translit(b);
        if (!out.contains(tb)) out.add(tb);
        // Azerbaijani «ə» is heard as «е»/«я» and written «a» in English names
        // («генджлик», «гянджлик» → «ganjlik mall»)
        String tc = translit(a.replace("я", "а").replace("е", "а"));
        if (!out.contains(tc)) out.add(tc);
        return out;
    }

    private static String translit(String s) {
        String r = s;
        for (String[] p : LATIN) r = r.replace(p[0], p[1]);
        return r;
    }
}
