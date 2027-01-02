package kz.rokid.navshared;

/** One direction of a public transport line: its stops in order (OSM route relation). */
public final class TransitRoute {
    public final String ref;      // "65", "M1"
    public final String mode;     // bus, trolleybus, tram, subway, minibus, share_taxi, train
    public final String to;       // destination ("Хатаи")
    public final int intervalMin; // from OSM "interval", -1 if unknown; never a timetable
    public final double[] stops;  // lat0, lon0, lat1, lon1, …
    public final String[] names;
    /** OSM relation id (the same line comes from two neighbouring areas); 0 if unknown. */
    public long id;

    public TransitRoute(String ref, String mode, String to, int intervalMin, double[] stops, String[] names) {
        this.ref = ref;
        this.mode = mode;
        this.to = to;
        this.intervalMin = intervalMin;
        this.stops = stops;
        this.names = names;
    }

    public int size() {
        return stops.length / 2;
    }

    public double lat(int i) {
        return stops[2 * i];
    }

    public double lon(int i) {
        return stops[2 * i + 1];
    }

    public String name(int i) {
        return names[i] == null || names[i].isEmpty() ? Lang.t("остановка ", "stop ") + (i + 1) : names[i];
    }

    public boolean metro() {
        return "subway".equals(mode) || "light_rail".equals(mode) || "train".equals(mode);
    }

    /** "Автобус 65", "Метро M1", "Троллейбус 3", "Маршрутка 120". */
    public String title() {
        String r = ref == null ? "" : ref;
        if ("subway".equals(mode)) return Lang.t("Метро", "Metro") + (r.isEmpty() ? "" : " " + r);
        if ("trolleybus".equals(mode)) return Lang.t("Троллейбус ", "Trolleybus ") + r;
        if ("tram".equals(mode)) return Lang.t("Трамвай ", "Tram ") + r;
        if ("minibus".equals(mode) || "share_taxi".equals(mode)) return Lang.t("Маршрутка ", "Minibus ") + r;
        if ("train".equals(mode) || "light_rail".equals(mode)) return Lang.t("Поезд ", "Train ") + r;
        return Lang.t("Автобус ", "Bus ") + r;
    }

    /** The line along its streets / tracks {lat, lon, …} (OSM way members), or null. */
    public double[] shape;
    private int[] stopSeg;
    private double[] stopPt;

    /** True when {@link #line} follows the streets (not straight from stop to stop). */
    public boolean hasShape() {
        return shape != null && shape.length >= 4 && placeStops();
    }

    /**
     * Stops from..to as a line {lat, lon, …}: along the shape when there is one (each stop is
     * placed on it in order, so a loop or a street driven twice is cut right), else straight
     * from stop to stop.
     */
    public double[] line(int from, int to) {
        if (!hasShape()) return straight(from, to);
        int a = stopSeg[from], b = stopSeg[to];
        if (b < a) return straight(from, to);
        double[] out = new double[(b - a + 2) * 2];
        int k = 0;
        out[k++] = stopPt[2 * from];
        out[k++] = stopPt[2 * from + 1];
        for (int i = a + 1; i <= b; i++) {
            out[k++] = shape[2 * i];
            out[k++] = shape[2 * i + 1];
        }
        out[k++] = stopPt[2 * to];
        out[k++] = stopPt[2 * to + 1];
        return out;
    }

    /** Places every stop on the shape, never going back; false if one is over 150 m away. */
    private synchronized boolean placeStops() {
        if (stopSeg != null) return stopSeg.length > 0;
        int n = size(), segs = shape.length / 2 - 1;
        int[] seg = new int[n];
        double[] pt = new double[2 * n];
        int from = 0;
        for (int s = 0; s < n; s++) {
            double la = lat(s), lo = lon(s);
            int best = -1;
            double bestD = Double.MAX_VALUE, bt = 0;
            for (int i = from; i < segs; i++) {
                double ax = Geo.east(la, lo, shape[2 * i + 1]), ay = Geo.north(la, shape[2 * i]);
                double bx = Geo.east(la, lo, shape[2 * i + 3]), by = Geo.north(la, shape[2 * i + 2]);
                double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
                double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2));
                double d = Math.hypot(ax + t * dx, ay + t * dy);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                    bt = t;
                }
                if (bestD < 25 && d > 400) break; // the first close pass, not a later one
            }
            if (best < 0 || bestD > 150) {
                stopSeg = new int[0];
                return false;
            }
            seg[s] = best;
            pt[2 * s] = shape[2 * best] + bt * (shape[2 * best + 2] - shape[2 * best]);
            pt[2 * s + 1] = shape[2 * best + 1] + bt * (shape[2 * best + 3] - shape[2 * best + 1]);
            from = best;
        }
        stopSeg = seg;
        stopPt = pt;
        return true;
    }

    /** Stops from..to, straight. */
    public double[] straight(int from, int to) {
        double[] r = new double[(to - from + 1) * 2];
        System.arraycopy(stops, 2 * from, r, 0, r.length);
        return r;
    }
}
