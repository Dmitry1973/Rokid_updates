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
        return names[i] == null || names[i].isEmpty() ? "остановка " + (i + 1) : names[i];
    }

    public boolean metro() {
        return "subway".equals(mode) || "light_rail".equals(mode) || "train".equals(mode);
    }

    /** "Автобус 65", "Метро M1", "Троллейбус 3", "Маршрутка 120". */
    public String title() {
        String r = ref == null ? "" : ref;
        if ("subway".equals(mode)) return "Метро" + (r.isEmpty() ? "" : " " + r);
        if ("trolleybus".equals(mode)) return "Троллейбус " + r;
        if ("tram".equals(mode)) return "Трамвай " + r;
        if ("minibus".equals(mode) || "share_taxi".equals(mode)) return "Маршрутка " + r;
        if ("train".equals(mode) || "light_rail".equals(mode)) return "Поезд " + r;
        return "Автобус " + r;
    }

    /** Stops from..to as a line {lat, lon, …}. */
    public double[] line(int from, int to) {
        double[] r = new double[(to - from + 1) * 2];
        System.arraycopy(stops, 2 * from, r, 0, r.length);
        return r;
    }
}
