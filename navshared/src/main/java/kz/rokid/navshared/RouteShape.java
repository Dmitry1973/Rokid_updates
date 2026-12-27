package kz.rokid.navshared;

/** Geometry helpers for a route line given as {lat0, lon0, lat1, lon1, ...}. */
public final class RouteShape {
    private RouteShape() {
    }

    /**
     * First turn sharper than minAngle degrees ahead of the point on the line nearest to
     * (lat, lon): {distance along the line in meters, side (-1 left, 1 right)}, or null.
     * Legs shorter than 8 m are merged so that a kink in the drawing is not a turn.
     */
    public static double[] firstTurn(double[] r, double lat, double lon, double minAngle) {
        int n = r.length / 2;
        if (n < 3) return null;
        int start = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double d = Geo.distance(lat, lon, r[2 * i], r[2 * i + 1]);
            if (d < best) {
                best = d;
                start = i;
            }
        }
        double along = best;
        int a = start;
        double prevBearing = Double.NaN;
        double atVertex = along;
        int i = start + 1;
        while (i < n) {
            // extend the leg from a until it is at least 8 m long
            int b = i;
            while (b < n - 1 && Geo.distance(r[2 * a], r[2 * a + 1], r[2 * b], r[2 * b + 1]) < 8) b++;
            double len = Geo.distance(r[2 * a], r[2 * a + 1], r[2 * b], r[2 * b + 1]);
            if (len < 1) break;
            double bearing = bearing(r[2 * a], r[2 * a + 1], r[2 * b], r[2 * b + 1]);
            if (!Double.isNaN(prevBearing)) {
                double turn = wrap(bearing - prevBearing);
                if (Math.abs(turn) >= minAngle) return new double[] {atVertex, turn > 0 ? 1 : -1};
            }
            prevBearing = bearing;
            atVertex += len;
            a = b;
            i = b + 1;
        }
        return null;
    }

    static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double e = Geo.east(lat1, lon1, lon2);
        double nn = Geo.north(lat1, lat2);
        return Math.toDegrees(Math.atan2(e, nn));
    }

    static double wrap(double d) {
        d = d % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
