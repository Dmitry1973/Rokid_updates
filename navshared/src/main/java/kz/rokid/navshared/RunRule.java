package kz.rokid.navshared;

/**
 * What a named start («от X до Y», «Откуда») means. Dmitry 12-28: no runs (simulated trips),
 * the real GPS is never overridden. Near the real position = an ordinary route from GPS; far,
 * or no GPS fix = only a still preview of the route on the glasses, OsmAnd gets nothing.
 */
public final class RunRule {

    public static final int HERE = 0, FAR = 1, NO_FIX = 2;
    /** A start this close is "here" (an airport or a park is large; a geocoded point is its middle). */
    public static final double NEAR_M = 2000;
    /** A GPS fix older than this does not say where he is. */
    public static final long FIX_MAX_AGE_MS = 120000;

    private RunRule() {
    }

    /** {@code fixAt} ≤ 0 = no fix at all. */
    public static int decide(double startLat, double startLon, double gpsLat, double gpsLon, long fixAt, long now) {
        if (fixAt <= 0 || now - fixAt > FIX_MAX_AGE_MS || Double.isNaN(gpsLat)) return NO_FIX;
        return Geo.distance(startLat, startLon, gpsLat, gpsLon) <= NEAR_M ? HERE : FAR;
    }
}
