package kz.rokid.navshared;

/** Russian formatting for distances and durations on the HUD. */
public final class Fmt {
    private Fmt() {
    }

    /**
     * Distance to the next maneuver: rounded like a navigator does
     * (10 m steps under 300 m, 50 m steps under 1 km, then 0.1 km, whole km from 10 km).
     */
    public static String distance(int meters) {
        if (meters < 0) return "—";
        if (meters < 300) return (Math.round(meters / 10f) * 10) + " м";
        if (meters < 1000) {
            int r = Math.round(meters / 50f) * 50;
            if (r >= 1000) return "1 км";
            return r + " м";
        }
        if (meters < 10000) {
            int tenths = Math.round(meters / 100f);
            int whole = tenths / 10;
            int frac = tenths % 10;
            return frac == 0 ? whole + " км" : whole + "," + frac + " км";
        }
        return Math.round(meters / 1000f) + " км";
    }

    /** Duration: "45 с" is never shown; under a minute is "1 мин", then "14 мин", "1 ч 05 мин". */
    public static String duration(int seconds) {
        if (seconds < 0) return "—";
        int min = (seconds + 59) / 60;
        if (min < 60) return Math.max(1, min) + " мин";
        int h = min / 60;
        int m = min % 60;
        return h + " ч " + (m < 10 ? "0" : "") + m + " мин";
    }
}
