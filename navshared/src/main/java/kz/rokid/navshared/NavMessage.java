package kz.rokid.navshared;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One line of the phone-to-glasses protocol.
 *
 * Wire format: UTF-8 text, one message per line, fields "key=value" separated by TAB.
 * Backslash, TAB and newline inside values are escaped as \\, \t and \n.
 * The first field is always "t=&lt;type&gt;". Unknown keys are ignored, so either side can be
 * updated on its own.
 */
public final class NavMessage {

    /** Phone to glasses: current guidance (sent on every change and every 2 s). */
    public static final String TYPE_NAV = "nav";
    /** Glasses to phone: hello after connecting, carries the protocol version. */
    public static final String TYPE_HELLO = "hello";
    /**
     * Glasses to phone: start a route with a profile ("p": pedestrian, car or transit), either to
     * coordinates (la/lo, name "nm") or to a free-text query ("q") that OsmAnd searches itself.
     */
    public static final String TYPE_GO = "go";

    /** Phone to glasses: a new map region starts (id, origin la/lo). Followed by "mf" lines. */
    public static final String TYPE_MAP_BEGIN = "mb";
    /** Phone to glasses: one map feature, see {@link MapFeature}. */
    public static final String TYPE_MAP_FEATURE = "mf";
    /** Phone to glasses: the map region is complete. */
    public static final String TYPE_MAP_END = "me";
    /** Phone to glasses: route polyline, origin la/lo, points p in local meters. */
    public static final String TYPE_ROUTE = "rt";
    /** Glasses to phone: walk or drive mode, so the phone picks the routing profile. */
    public static final String TYPE_MODE = "mode";
    /** Glasses → phone: the language switched (the value rides in every message as NavKeys.LANG). */
    public static final String TYPE_LANG = "lang";

    /** Glasses to phone: voice audio starts (16 kHz mono PCM16), phone recognizes it. */
    public static final String TYPE_ASR_START = "as";
    /** Glasses to phone: a chunk of voice audio, base64 in "au". */
    public static final String TYPE_ASR_DATA = "ad";
    /** Glasses to phone: voice audio ends ("x" = 1 when cancelled). */
    public static final String TYPE_ASR_END = "ae";
    /** Phone to glasses: recognized text "tx" or error "er". */
    public static final String TYPE_ASR_RESULT = "asr";
    /** Glasses to phone: look up a spoken place "q" near the phone. */
    public static final String TYPE_FIND = "find";
    /** Phone to glasses: places found for TYPE_FIND, "n" entries, see {@link NavKeys#placeName}. */
    public static final String TYPE_PLACES = "pl";
    /** Phone to glasses: outcome of TYPE_GO, "ok" flag and text "tx". */
    public static final String TYPE_GO_RESULT = "gr";

    /** Glasses to phone: speak "tx" for me (the glasses have no TTS engine), request "id". */
    public static final String TYPE_SAY = "say";
    /** Phone to glasses: synthesized speech for request "id": PCM16 mono "au" (base64) at rate "r". */
    public static final String TYPE_SAY_AUDIO = "sa";

    /** Phone to glasses: public transport choices for the chosen destination ("ol0".., count n). */
    public static final String TYPE_TRANSIT_OPTIONS = "to";

    /** Glasses to phone: start transport choice "i" (-1 = Google Maps on the phone). */
    public static final String TYPE_TRANSIT_GO = "tg";

    /** Glasses to phone: the still preview of a far start was closed (tap). */
    public static final String TYPE_END_PREVIEW = "re";
    /** Glasses → phone: the preview looks at this point (LAT/LON); send its map. */
    public static final String TYPE_PREVIEW_AT = "pa";
    /** Glasses → phone (or the phone's own button): drop the route everywhere, nothing brings it back. */
    public static final String TYPE_RESET_ROUTE = "rr";
    /**
     * Phone to glasses: words typed in the bridge's field ("q"), with the pressed mode ("pf",
     * optional). The glasses run them through the voice dialog as if spoken.
     */
    public static final String TYPE_TYPED = "ty";

    public static final int VERSION = 3;

    private final Map<String, String> fields = new LinkedHashMap<String, String>();

    public NavMessage(String type) {
        fields.put("t", type);
    }

    private NavMessage() {
    }

    public String type() {
        String t = fields.get("t");
        return t == null ? "" : t;
    }

    public NavMessage put(String key, String value) {
        if (value != null) fields.put(key, value);
        return this;
    }

    public NavMessage put(String key, int value) {
        fields.put(key, Integer.toString(value));
        return this;
    }

    public NavMessage put(String key, boolean value) {
        fields.put(key, value ? "1" : "0");
        return this;
    }

    public String get(String key) {
        return fields.get(key);
    }

    public String get(String key, String def) {
        String v = fields.get(key);
        return v == null ? def : v;
    }

    public int getInt(String key, int def) {
        String v = fields.get(key);
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public boolean getBool(String key) {
        return "1".equals(fields.get(key));
    }

    public boolean has(String key) {
        return fields.containsKey(key);
    }

    /** Encodes the message as one line, without the trailing newline. */
    public String encode() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            if (sb.length() > 0) sb.append('\t');
            sb.append(escape(e.getKey())).append('=').append(escape(e.getValue()));
        }
        return sb.toString();
    }

    /** Parses one line; returns null for an empty or malformed line. */
    public static NavMessage decode(String line) {
        if (line == null) return null;
        line = line.trim();
        if (line.length() == 0) return null;
        NavMessage m = new NavMessage();
        String[] parts = line.split("\t", -1);
        for (String part : parts) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            m.fields.put(unescape(part.substring(0, eq)), unescape(part.substring(eq + 1)));
        }
        if (!m.fields.containsKey("t")) return null;
        return m;
    }

    static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') sb.append("\\\\");
            else if (c == '\t') sb.append("\\t");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') continue;
            else sb.append(c);
        }
        return sb.toString();
    }

    static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 't') sb.append('\t');
                else if (n == 'n') sb.append('\n');
                else sb.append(n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
