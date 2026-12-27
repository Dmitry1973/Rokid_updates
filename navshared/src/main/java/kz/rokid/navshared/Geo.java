package kz.rokid.navshared;

/** Small-area geometry: local east/north meters around an origin (equirectangular). */
public final class Geo {
    private Geo() {
    }

    public static final double M_PER_DEG_LAT = 111320.0;

    /** East offset in meters of lon from lon0 at latitude lat0. */
    public static double east(double lat0, double lon0, double lon) {
        return (lon - lon0) * M_PER_DEG_LAT * Math.cos(Math.toRadians(lat0));
    }

    /** North offset in meters of lat from lat0. */
    public static double north(double lat0, double lat) {
        return (lat - lat0) * M_PER_DEG_LAT;
    }

    public static double distance(double lat1, double lon1, double lat2, double lon2) {
        double e = east(lat1, lon1, lon2);
        double n = north(lat1, lat2);
        return Math.sqrt(e * e + n * n);
    }

    /** Degrees as micro-degrees for the wire. */
    public static int e6(double deg) {
        return (int) Math.round(deg * 1e6);
    }

    public static double fromE6(int v) {
        return v / 1e6;
    }

    /** Distance from point (px,py) to segment (ax,ay)-(bx,by). */
    public static double pointSegment(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : ((px - ax) * dx + (py - ay) * dy) / len2;
        if (t < 0) t = 0;
        else if (t > 1) t = 1;
        double cx = ax + t * dx - px;
        double cy = ay + t * dy - py;
        return Math.sqrt(cx * cx + cy * cy);
    }
}
