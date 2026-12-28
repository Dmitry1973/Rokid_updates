package kz.rokid.navshared;

/** Distance along a route line {lat0, lon0, lat1, lon1, …}: length, point at, projection. */
public final class Polyline {

    private Polyline() {
    }

    public static double length(double[] r) {
        double s = 0;
        for (int i = 2; i + 1 < r.length; i += 2) s += Geo.distance(r[i - 2], r[i - 1], r[i], r[i + 1]);
        return s;
    }

    /** {lat, lon, bearing°} at distance {@code along} from the start (clamped to the line). */
    public static double[] pointAt(double[] r, double along) {
        if (r.length < 4) return new double[] {r[0], r[1], -1};
        double left = Math.max(0, along);
        for (int i = 2; i + 1 < r.length; i += 2) {
            double seg = Geo.distance(r[i - 2], r[i - 1], r[i], r[i + 1]);
            if (left <= seg || i + 3 >= r.length) {
                double f = seg <= 0 ? 1 : Math.min(1, left / seg);
                double lat = r[i - 2] + (r[i] - r[i - 2]) * f;
                double lon = r[i - 1] + (r[i + 1] - r[i - 1]) * f;
                double e = Geo.east(r[i - 2], r[i - 1], r[i + 1]);
                double n = Geo.north(r[i - 2], r[i]);
                double brg = (Math.toDegrees(Math.atan2(e, n)) + 360) % 360;
                return new double[] {lat, lon, brg};
            }
            left -= seg;
        }
        return new double[] {r[r.length - 2], r[r.length - 1], -1};
    }

    /** Distance along the line of the point on it closest to (lat, lon). */
    public static double project(double[] r, double lat, double lon) {
        double best = Double.MAX_VALUE;
        double bestAlong = 0;
        double along = 0;
        for (int i = 2; i + 1 < r.length; i += 2) {
            double ax = 0, ay = 0;
            double bx = Geo.east(r[i - 2], r[i - 1], r[i + 1]);
            double by = Geo.north(r[i - 2], r[i]);
            double px = Geo.east(r[i - 2], r[i - 1], lon);
            double py = Geo.north(r[i - 2], lat);
            double len2 = bx * bx + by * by;
            double t = len2 <= 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * bx + (py - ay) * by) / len2));
            double dx = px - t * bx, dy = py - t * by;
            double d = Math.sqrt(dx * dx + dy * dy);
            double seg = Math.sqrt(len2);
            if (d < best) {
                best = d;
                bestAlong = along + t * seg;
            }
            along += seg;
        }
        return bestAlong;
    }
}
