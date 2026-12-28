package kz.rokid.navshared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Direct trips (no transfers) by one line: walk to a stop of the line, ride in its direction,
 * get off near the destination, walk on. Each OSM route relation is one direction with its
 * stops on its own side of the road, so the right stop follows from the direction.
 * Times are estimates: there is no published timetable.
 */
public final class TransitPlanner {

    public static final double MAX_WALK_M = 900;
    private static final double WALK_MS = 1.25, DETOUR = 1.3;

    public static final class Option {
        public final TransitRoute route;
        public final int from, to;
        public final int walk1, walk2, ride, minutes;

        Option(TransitRoute route, int from, int to, int walk1, int walk2, int ride, int minutes) {
            this.route = route;
            this.from = from;
            this.to = to;
            this.walk1 = walk1;
            this.walk2 = walk2;
            this.ride = ride;
            this.minutes = minutes;
        }

        public int stops() {
            return to - from;
        }

        /** One short line for the choice list: "Автобус 65 → Хатаи · ~25 мин · пешком 300 м". */
        public String label() {
            return route.title() + (route.to.isEmpty() ? "" : " → " + route.to) + " · ~" + minutes + " мин · пешком "
                    + Fmt.distance(walk1 + walk2);
        }
    }

    private TransitPlanner() {
    }

    static double speed(TransitRoute r) {
        if (r.metro()) return 10;
        if ("minibus".equals(r.mode) || "share_taxi".equals(r.mode)) return 6;
        return 5; // bus, trolleybus, tram in city traffic with stops
    }

    static double waitMin(TransitRoute r) {
        if (r.intervalMin > 0) return r.intervalMin / 2.0;
        return r.metro() ? 3 : 7;
    }

    /** Minutes on foot for the whole way (to compare with). */
    public static int walkMinutes(double sLat, double sLon, double dLat, double dLon) {
        return (int) Math.round(Geo.distance(sLat, sLon, dLat, dLon) * DETOUR / WALK_MS / 60);
    }

    /** Up to {@code max} options, fastest first; only those faster than walking. */
    public static List<Option> plan(List<TransitRoute> routes, double sLat, double sLon, double dLat, double dLon, int max) {
        List<Option> best = new ArrayList<Option>();
        int walkAll = walkMinutes(sLat, sLon, dLat, dLon);
        for (TransitRoute r : routes) {
            int n = r.size();
            if (n < 2) continue;
            double[] dS = new double[n], dD = new double[n];
            for (int i = 0; i < n; i++) {
                dS[i] = Geo.distance(sLat, sLon, r.lat(i), r.lon(i));
                dD[i] = Geo.distance(dLat, dLon, r.lat(i), r.lon(i));
            }
            Option o = null;
            for (int i = 0; i < n - 1; i++) {
                if (dS[i] > MAX_WALK_M) continue;
                double ride = 0;
                for (int j = i + 1; j < n; j++) {
                    ride += Geo.distance(r.lat(j - 1), r.lon(j - 1), r.lat(j), r.lon(j));
                    if (dD[j] > MAX_WALK_M || ride < 300) continue;
                    double walk = (dS[i] + dD[j]) * DETOUR;
                    int min = (int) Math.round(walk / WALK_MS / 60 + waitMin(r) + ride / speed(r) / 60);
                    if (o == null || min < o.minutes) {
                        o = new Option(r, i, j, (int) Math.round(dS[i] * DETOUR), (int) Math.round(dD[j] * DETOUR),
                                (int) Math.round(ride), min);
                    }
                }
            }
            if (o != null && o.minutes < walkAll) best.add(o);
        }
        Collections.sort(best, new Comparator<Option>() {
            @Override
            public int compare(Option a, Option b) {
                return a.minutes - b.minutes;
            }
        });
        // one option per line number and mode
        List<Option> out = new ArrayList<Option>();
        for (Option o : best) {
            boolean dup = false;
            for (Option p : out) dup |= p.route.title().equals(o.route.title());
            if (!dup) out.add(o);
            if (out.size() >= max) break;
        }
        return out;
    }

    /**
     * Riding from stop {@code from} to {@code to}: how many stops are still ahead of the
     * position (the exit stop counts as one). Uses the closest point on the stop line.
     */
    public static int stopsLeft(TransitRoute r, int from, int to, double lat, double lon) {
        double[] line = r.line(from, to);
        double along = Polyline.project(line, lat, lon);
        double acc = 0;
        int passed = 0;
        for (int k = 1; k < line.length / 2; k++) {
            acc += Geo.distance(line[2 * k - 2], line[2 * k - 1], line[2 * k], line[2 * k + 1]);
            if (along >= acc - 25) passed = k; // within 25 m of a stop = at it
        }
        return (to - from) - passed;
    }
}
