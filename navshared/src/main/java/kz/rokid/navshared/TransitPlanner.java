package kz.rokid.navshared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Trips by one line, or by two lines with one change: walk to a stop, ride in the line's
 * direction, (walk to the second line's stop, ride on,) get off near the destination, walk on.
 * Each OSM route relation is one direction with its stops on its own side of the road, so the
 * right stop follows from the direction. Times are estimates: there is no published timetable.
 */
public final class TransitPlanner {

    public static final double MAX_WALK_M = 900;
    /** Second try when nothing is in reach: a geocoded airport or park is its middle, 1 km from the stops. */
    public static final double FAR_WALK_M = 1500;
    /** Walk between the two lines at a change. */
    public static final double MAX_CHANGE_M = 300;
    private static final double WALK_MS = 1.25, DETOUR = 1.3;
    /** A change costs this much on top of walking and waiting (finding the stop, crossing). */
    private static final double CHANGE_MIN = 2;

    public static final class Option {
        /** First line, boarding and exit stop indices. */
        public final TransitRoute route;
        public final int from, to;
        /** Second line after one change, or null. */
        public final TransitRoute route2;
        public final int from2, to2;
        /** Walks in metres: to the first stop, at the change, from the last stop; ride metres. */
        public final int walk1, walkX, walk2, ride, minutes;

        Option(TransitRoute route, int from, int to, TransitRoute route2, int from2, int to2,
               int walk1, int walkX, int walk2, int ride, int minutes) {
            this.route = route;
            this.from = from;
            this.to = to;
            this.route2 = route2;
            this.from2 = from2;
            this.to2 = to2;
            this.walk1 = walk1;
            this.walkX = walkX;
            this.walk2 = walk2;
            this.ride = ride;
            this.minutes = minutes;
        }

        /** Departure of the first ride by timetable ("17:45", local time there); null = no timetable. */
        public String depart;
        /** Minutes from now until the first ride leaves (timetable); -1 unknown. */
        public int waitMin = -1;

        /** An option from a timetable planner (Transitous); ride metres and minutes as given. */
        public static Option of(TransitRoute route, TransitRoute route2, int walk1, int walkX, int walk2, int ride,
                                int minutes, String depart) {
            Option o = new Option(route, 0, route.size() - 1, route2, 0, route2 == null ? 0 : route2.size() - 1,
                    walk1, walkX, walk2, ride, minutes);
            o.depart = depart;
            return o;
        }

        public boolean change() {
            return route2 != null;
        }

        /** Stops of the first line. */
        public int stops() {
            return to - from;
        }

        /** One short line for the choice list. */
        public String label() {
            // the trip's own time: MOTIS duration runs from leaving the start, the wait is not in
            // it (12-29: «ждать 37 мин · 62 мин» was a 94-minute trip)
            int travel = minutes;
            String time = depart != null
                    ? Lang.t("отпр. ", "dep. ") + depart + (waitMin > 30 ? Lang.t(" (ждать ", " (wait ") + Fmt.duration(waitMin * 60) + ")" : "") + " · " + travel + Lang.t("\u00a0мин", "\u00a0min")
                    : "~" + minutes + Lang.t("\u00a0мин", "\u00a0min");
            if (depart != null) {
                // timetable: the time first, so a long line name can't push it out of sight
                return time + " · " + route.title() + (route2 != null ? " → " + route2.title() : "")
                        + Lang.t(" · пешком ", " · walk ") + Fmt.distance(walk1 + walkX + walk2);
            }
            if (route2 != null) {
                return route.title() + " → " + route2.title() + Lang.t(" · пересадка «", " · change «") + route.name(to) + "» · " + time;
            }
            return route.title() + (route.to.isEmpty() ? "" : " → " + route.to) + " · " + time + Lang.t(" · пешком ", " · walk ")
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

    private static double walkMin(double straightM) {
        return straightM * DETOUR / WALK_MS / 60;
    }

    /** Minutes on foot for the whole way (to compare with). */
    public static int walkMinutes(double sLat, double sLon, double dLat, double dLon) {
        return (int) Math.round(walkMin(Geo.distance(sLat, sLon, dLat, dLon)));
    }

    private static double[] cumulative(TransitRoute r) {
        double[] c = new double[r.size()];
        for (int i = 1; i < c.length; i++) c[i] = c[i - 1] + Geo.distance(r.lat(i - 1), r.lon(i - 1), r.lat(i), r.lon(i));
        return c;
    }

    /** Minutes from the first stop: long gaps between stops are express or suburban road, faster. */
    private static double[] cumulativeMin(TransitRoute r, double[] cum) {
        double[] t = new double[cum.length];
        double v = speed(r);
        for (int i = 1; i < t.length; i++) {
            double gap = cum[i] - cum[i - 1];
            t[i] = t[i - 1] + gap / (gap > 2000 && !r.metro() ? 11 : v) / 60;
        }
        return t;
    }

    /**
     * Up to {@code max} options, only those faster than walking: direct lines first (fastest
     * first), then trips with one change; a change trip clearly faster than every direct one
     * (or when there is no direct line) is always among them.
     */
    public static List<Option> plan(List<TransitRoute> routes, double sLat, double sLon, double dLat, double dLon, int max) {
        return plan(routes, sLat, sLon, dLat, dLon, max, System.currentTimeMillis());
    }

    /** As above at time {@code now}: closed sections (TransitClosures) are never ridden. */
    public static List<Option> plan(List<TransitRoute> all, double sLat, double sLon, double dLat, double dLon, int max, long now) {
        List<TransitRoute> routes = TransitClosures.apply(all, now);
        List<Option> o = plan(routes, sLat, sLon, dLat, dLon, max, MAX_WALK_M);
        return o.isEmpty() ? plan(routes, sLat, sLon, dLat, dLon, max, FAR_WALK_M) : o;
    }

    private static List<Option> plan(List<TransitRoute> routes, double sLat, double sLon, double dLat, double dLon, int max,
                                     double maxWalk) {
        int walkAll = walkMinutes(sLat, sLon, dLat, dLon);
        int n = routes.size();
        double[][] dS = new double[n][], dD = new double[n][], cum = new double[n][], cumT = new double[n][];
        for (int a = 0; a < n; a++) {
            TransitRoute r = routes.get(a);
            int m = r.size();
            dS[a] = new double[m];
            dD[a] = new double[m];
            for (int i = 0; i < m; i++) {
                dS[a][i] = Geo.distance(sLat, sLon, r.lat(i), r.lon(i));
                dD[a][i] = Geo.distance(dLat, dLon, r.lat(i), r.lon(i));
            }
            cum[a] = cumulative(r);
            cumT[a] = cumulativeMin(r, cum[a]);
        }
        List<Option> direct = new ArrayList<Option>();
        for (int a = 0; a < n; a++) {
            TransitRoute r = routes.get(a);
            int m = r.size();
            Option o = null;
            for (int i = 0; i < m - 1; i++) {
                if (dS[a][i] > maxWalk) continue;
                for (int j = i + 1; j < m; j++) {
                    double ride = cum[a][j] - cum[a][i];
                    if (dD[a][j] > maxWalk || ride < 300) continue;
                    int min = (int) Math.round(walkMin(dS[a][i] + dD[a][j]) + waitMin(r) + cumT[a][j] - cumT[a][i]);
                    if (o == null || min < o.minutes) {
                        o = new Option(r, i, j, null, -1, -1, (int) Math.round(dS[a][i] * DETOUR), 0,
                                (int) Math.round(dD[a][j] * DETOUR), (int) Math.round(ride), min);
                    }
                }
            }
            if (o != null && o.minutes < walkAll) direct.add(o);
        }
        List<Option> changes = changes(routes, dS, dD, cum, cumT, walkAll, maxWalk);
        Comparator<Option> fastest = new Comparator<Option>() {
            @Override
            public int compare(Option a, Option b) {
                return a.minutes - b.minutes;
            }
        };
        Collections.sort(direct, fastest);
        Collections.sort(changes, fastest);
        List<Option> out = new ArrayList<Option>();
        for (Option o : direct) {
            boolean dup = false;
            for (Option p : out) dup |= p.route.title().equals(o.route.title());
            if (!dup && out.size() < max) out.add(o);
        }
        int fastestDirect = out.isEmpty() ? Integer.MAX_VALUE : out.get(0).minutes;
        if (!changes.isEmpty() && out.size() >= max && changes.get(0).minutes + 5 < fastestDirect) {
            out.remove(out.size() - 1); // keep room for a much faster change trip
        }
        for (Option o : changes) {
            if (out.size() >= max) break;
            if (!direct.isEmpty() && o.minutes + 5 >= fastestDirect) break; // a direct line is as good
            // one per first line and kind of second (H1 → metro and H1 → bus, not H1 → 46/32/30)
            boolean dup = false;
            for (Option p : out) dup |= p.change() && p.route.title().equals(o.route.title()) && p.route2.metro() == o.route2.metro();
            if (!dup) out.add(o);
        }
        return out;
    }

    private static long cell(double lat, double lon) {
        return ((long) Math.floor(lat / 0.003)) * 1000003L + (long) Math.floor(lon / 0.004);
    }

    /** Best trip with one change for each pair of lines. */
    private static List<Option> changes(List<TransitRoute> routes, double[][] dS, double[][] dD, double[][] cum, double[][] cumT, int walkAll,
                                        double maxWalk) {
        int n = routes.size();
        // best "ride on from stop k, get off, walk" in minutes for each line and stop: suffix minimum
        double[][] tail = new double[n][];
        int[][] tailAt = new int[n][];
        for (int b = 0; b < n; b++) {
            TransitRoute r = routes.get(b);
            int m = r.size();
            tail[b] = new double[m + 1];
            tailAt[b] = new int[m + 1];
            tail[b][m] = Double.MAX_VALUE;
            tailAt[b][m] = -1;
            for (int l = m - 1; l >= 0; l--) {
                double t = dD[b][l] <= maxWalk ? cumT[b][l] + walkMin(dD[b][l]) : Double.MAX_VALUE;
                if (t < tail[b][l + 1]) {
                    tail[b][l] = t;
                    tailAt[b][l] = l;
                } else {
                    tail[b][l] = tail[b][l + 1];
                    tailAt[b][l] = tailAt[b][l + 1];
                }
            }
        }
        // stops on a ~330 m grid
        Map<Long, List<int[]>> grid = new HashMap<Long, List<int[]>>();
        for (int b = 0; b < n; b++) {
            if (tailAt[b][0] < 0) continue; // never near the destination
            TransitRoute r = routes.get(b);
            for (int k = 0; k < r.size() - 1; k++) {
                if (tailAt[b][k + 1] < 0) continue;
                long key = cell(r.lat(k), r.lon(k));
                List<int[]> l = grid.get(key);
                if (l == null) grid.put(key, l = new ArrayList<int[]>());
                l.add(new int[] {b, k});
            }
        }
        Map<String, Option> best = new HashMap<String, Option>();
        for (int a = 0; a < n; a++) {
            TransitRoute ra = routes.get(a);
            int m = ra.size();
            for (int i = 0; i < m - 1; i++) {
                if (dS[a][i] > maxWalk) continue;
                double tA0 = walkMin(dS[a][i]) + waitMin(ra);
                for (int j = i + 1; j < m; j++) {
                    double tA = tA0 + cumT[a][j] - cumT[a][i];
                    if (tA >= walkAll) break;
                    long c0 = cell(ra.lat(j), ra.lon(j));
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            List<int[]> l = grid.get(c0 + dy * 1000003L + dx);
                            if (l == null) continue;
                            for (int[] bk : l) {
                                int b = bk[0], k = bk[1];
                                if (b == a) continue;
                                TransitRoute rb = routes.get(b);
                                if (rb.title().equals(ra.title())) continue; // the same line back
                                double w = Geo.distance(ra.lat(j), ra.lon(j), rb.lat(k), rb.lon(k));
                                if (w > MAX_CHANGE_M) continue;
                                int lEnd = tailAt[b][k + 1];
                                double t = tA + walkMin(w) + CHANGE_MIN + waitMin(rb)
                                        + tail[b][k + 1] - cumT[b][k];
                                if (t >= walkAll) continue;
                                String key = ra.title() + "|" + rb.title();
                                Option o = best.get(key);
                                int min = (int) Math.round(t);
                                if (o == null || min < o.minutes) {
                                    int ride = (int) Math.round(cum[a][j] - cum[a][i] + cum[b][lEnd] - cum[b][k]);
                                    best.put(key, new Option(ra, i, j, rb, k, lEnd, (int) Math.round(dS[a][i] * DETOUR),
                                            (int) Math.round(w * DETOUR), (int) Math.round(dD[b][lEnd] * DETOUR), ride, min));
                                }
                            }
                        }
                    }
                }
            }
        }
        return new ArrayList<Option>(best.values());
    }

    /**
     * Riding from stop {@code from} to {@code to}: how many stops are still ahead of the
     * position (the exit stop counts as one). Uses the closest point on the stop line.
     */
    public static int stopsLeft(TransitRoute r, int from, int to, double lat, double lon) {
        double[] line = r.straight(from, to); // vertices = stops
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
