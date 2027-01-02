package kz.rokid.navshared;

/**
 * OsmAnd turn types (net.osmand.router.TurnType) mapped to a Russian phrase and an arrow shape.
 */
public final class Maneuver {
    private Maneuver() {
    }

    public static final int C = 1;
    public static final int TL = 2;
    public static final int TSLL = 3;
    public static final int TSHL = 4;
    public static final int TR = 5;
    public static final int TSLR = 6;
    public static final int TSHR = 7;
    public static final int KL = 8;
    public static final int KR = 9;
    public static final int TU = 10;
    public static final int TRU = 11;
    public static final int OFFR = 12;
    public static final int RNDB = 13;
    public static final int RNLB = 14;

    /** Arrow shapes the HUD can draw. */
    public enum Arrow { STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, SHARP_LEFT, SHARP_RIGHT,
        KEEP_LEFT, KEEP_RIGHT, UTURN_LEFT, UTURN_RIGHT, ROUNDABOUT, OFF_ROUTE, FINISH }

    public static Arrow arrow(int turnType) {
        switch (turnType) {
            case TL: return Arrow.LEFT;
            case TR: return Arrow.RIGHT;
            case TSLL: return Arrow.SLIGHT_LEFT;
            case TSLR: return Arrow.SLIGHT_RIGHT;
            case TSHL: return Arrow.SHARP_LEFT;
            case TSHR: return Arrow.SHARP_RIGHT;
            case KL: return Arrow.KEEP_LEFT;
            case KR: return Arrow.KEEP_RIGHT;
            case TU: return Arrow.UTURN_LEFT;
            case TRU: return Arrow.UTURN_RIGHT;
            case RNDB:
            case RNLB: return Arrow.ROUNDABOUT;
            case OFFR: return Arrow.OFF_ROUTE;
            default: return Arrow.STRAIGHT;
        }
    }

    /** Short phrase for the maneuver in the current language, e.g. "направо" or "круг, 2-й съезд". */
    public static String text(int turnType, int exit) {
        switch (turnType) {
            case TL: return Lang.t("налево", "left");
            case TR: return Lang.t("направо", "right");
            case TSLL: return Lang.t("плавно налево", "slight left");
            case TSLR: return Lang.t("плавно направо", "slight right");
            case TSHL: return Lang.t("резко налево", "sharp left");
            case TSHR: return Lang.t("резко направо", "sharp right");
            case KL: return Lang.t("держитесь левее", "keep left");
            case KR: return Lang.t("держитесь правее", "keep right");
            case TU:
            case TRU: return Lang.t("разворот", "U-turn");
            case RNDB:
            case RNLB: return exit > 0 ? Lang.t("круг, ", "roundabout, exit ") + exit + Lang.t("-й съезд", "") : Lang.t("круговое движение", "roundabout");
            case OFFR: return Lang.t("вне маршрута", "off route");
            default: return Lang.t("прямо", "straight");
        }
    }

    /**
     * Parses OsmAnd's TurnType.toXmlString(): "C", "TL", "TSLR", ..., "RNDB3", "RNLB2".
     * Returns {turnType, exit}; unknown strings give straight ahead.
     */
    public static int[] parseXml(String s) {
        if (s == null) return new int[] {C, 0};
        s = s.trim();
        String[] names = {"C", "TL", "TSLL", "TSHL", "TR", "TSLR", "TSHR", "KL", "KR", "TU", "TRU", "OFFR"};
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(s)) return new int[] {i + 1, 0};
        }
        if (s.startsWith("RNDB") || s.startsWith("RNLB")) {
            int exit = 0;
            try {
                exit = Integer.parseInt(s.substring(4));
            } catch (NumberFormatException ignored) {
                // no exit number
            }
            return new int[] {s.startsWith("RNDB") ? RNDB : RNLB, exit};
        }
        return new int[] {C, 0};
    }

    /** Short arrow glyph for one-line hints such as "затем ← налево". */
    public static String glyph(int turnType) {
        switch (arrow(turnType)) {
            case LEFT:
            case SHARP_LEFT:
            case UTURN_LEFT: return "←";
            case RIGHT:
            case SHARP_RIGHT:
            case UTURN_RIGHT: return "→";
            case SLIGHT_LEFT:
            case KEEP_LEFT: return "↖";
            case SLIGHT_RIGHT:
            case KEEP_RIGHT: return "↗";
            case ROUNDABOUT: return "↻";
            default: return "↑";
        }
    }
}
