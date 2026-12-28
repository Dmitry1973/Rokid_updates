package kz.rokid.navshared;

/**
 * OsmAnd's API (getAppInfo) reports a route as soon as one is calculated, also a route that is
 * only planned (route preview, «Старт» not pressed) and one planned from another place. It has
 * no flag for following. A route he follows starts where he is, so its length left can never
 * be shorter than the straight distance from him to the destination. A route that is shorter
 * than that starts somewhere else: it is a plan, and the glasses show none of it.
 */
public final class OsmAndPlanRule {
    private OsmAndPlanRule() {
    }

    /** True if a route of {@code left} meters to (dLat, dLon) can start at (lat, lon). */
    public static boolean startsHere(double lat, double lon, double dLat, double dLon, int left) {
        if (Double.isNaN(lat) || Double.isNaN(dLat) || left <= 0) return true; // nothing to compare
        double straight = Geo.distance(lat, lon, dLat, dLon);
        return straight <= left * 1.1 + 500;
    }
}
