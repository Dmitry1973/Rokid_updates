package kz.rokid.navshared;

/**
 * Decides when being away from the route line means a new line is needed.
 *
 * A line from the router starts on the nearest road, so a person standing in a yard, a mall or
 * a car park is already tens of metres off a fresh line. Renewing on a fixed distance then loops
 * forever (and OsmAnd speaks each time). So a renewal needs all of:
 * - the distance to the line clearly above the distance it had when the line was made
 *   (base + 40 m, at least 40 m); the base is the smallest distance since then, so after
 *   reaching the line leaving it by 40 m is enough,
 * - real movement: more than 40 m from where the line was made,
 * - the condition seen for at least 10 s,
 * - a pause since the last renewal that grows 30 s → 60 s → 120 s → 300 s and resets once the
 *   person has followed a line for 2 min.
 * Standing still therefore never renews.
 */
public final class OffRouteRule {

    public static final double MARGIN_M = 40;
    public static final double MOVE_M = 40;
    public static final long HOLD_MS = 10000;
    private static final long[] PAUSES = {30000, 60000, 120000, 300000};

    private Object line;
    private double baseOff;
    private double baseLat = Double.NaN, baseLon = Double.NaN;
    private long lineAt = -1;
    private long offSince;
    private long onSince;
    private int renewals;

    /**
     * Called on every position check. {@code currentLine} is any object identifying the line
     * (a new object = a new line). Returns true when a new line should be fetched now.
     */
    public boolean check(Object currentLine, long now, double lat, double lon, double offM) {
        if (currentLine != line) {
            line = currentLine;
            baseOff = offM;
            baseLat = lat;
            baseLon = lon;
            lineAt = now;
            offSince = 0;
            return false;
        }
        // following a line for 2 min: back to the short pause
        if (offM < 25) {
            if (onSince == 0) onSince = now;
            if (now - onSince >= 120000) renewals = 0;
        } else {
            onSince = 0;
        }
        if (offM < baseOff) baseOff = offM; // closest he has been to this line: reached it = 0
        boolean far = offM > Math.max(MARGIN_M, baseOff + MARGIN_M);
        boolean moved = Geo.distance(baseLat, baseLon, lat, lon) > MOVE_M;
        if (!far || !moved) {
            offSince = 0;
            return false;
        }
        if (offSince == 0) offSince = now;
        long pause = PAUSES[Math.min(renewals, PAUSES.length - 1)];
        if (now - offSince >= HOLD_MS && now - lineAt >= pause) {
            renewals++;
            offSince = 0;
            lineAt = now; // the next line resets the base anyway; this keeps the pause if fetching fails
            return true;
        }
        return false;
    }

    public String debug() {
        return "base " + Math.round(baseOff) + " m, renewals " + renewals;
    }
}
