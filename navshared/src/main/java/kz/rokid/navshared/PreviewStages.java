package kz.rokid.navshared;

import java.util.ArrayList;
import java.util.List;

/**
 * Stops along a previewed route that he steps through himself (ring wheel / temple swipe):
 * the start, each real turn of the line (or for transit: boarding, change, exit), the finish.
 * Encoded into one message value: "latE6~lonE6~heading~label" joined by '|'.
 */
public final class PreviewStages {

    public static final class Stage {
        public final double lat, lon;
        /** Direction of the route right after the point, degrees from north. */
        public final int heading;
        public String label;
        /** Stop name to mark on the map (boarding, change, exit), or "". */
        public String stop = "";
        /** A point ~60 m after a turn: the street he turns into (not encoded). */
        public double probeLat = Double.NaN, probeLon = Double.NaN;
        /** A second probe ~350 m after the turn (a ramp is often unnamed). */
        public double probe2Lat = Double.NaN, probe2Lon = Double.NaN;

        public Stage(double lat, double lon, int heading, String label) {
            this.lat = lat;
            this.lon = lon;
            this.heading = heading;
            this.label = label;
        }

        Stage stop(String name) {
            stop = name == null ? "" : name;
            return this;
        }
    }

    private PreviewStages() {
    }

    /** At most this many turns (a long drive has hundreds of bends). */
    public static final int MAX_TURNS = 24;

    /**
     * Start, turns of at least 35° (measured over ~40 m before and after, so bends of a curved
     * road don't count), at least {@code minGapM} apart, then the finish.
     */
    public static List<Stage> forLine(double[] ll, String startName, String destName, boolean drive) {
        List<Stage> out = new ArrayList<Stage>();
        if (ll == null || ll.length < 4) return out;
        int n = ll.length / 2;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Geo.distance(ll[2 * i - 2], ll[2 * i - 1], ll[2 * i], ll[2 * i + 1]);
        double total = cum[n - 1];
        out.add(new Stage(ll[0], ll[1], headingAt(ll, cum, 0, 40), Lang.t("Старт: ", "Start: ") + startName + Lang.t(" · всего ", " · total ") + Fmt.distance((int) Math.round(total))));
        double minGap = drive ? 300 : 120;
        double lastAt = 0;
        List<Stage> turns = new ArrayList<Stage>();
        for (int i = 1; i < n - 1; i++) {
            if (cum[i] - lastAt < minGap || total - cum[i] < minGap / 2) continue;
            int hIn = headingBefore(ll, cum, i, 40);
            int hOut = headingAt(ll, cum, i, 40);
            int d = ((hOut - hIn) % 360 + 540) % 360 - 180; // -180..180, + = right
            if (Math.abs(d) < 35) continue;
            // the sharpest point of this bend within 80 m is the turn itself
            for (int j = i + 1; j < n - 1 && cum[j] - cum[i] < 80; j++) {
                int hi = headingBefore(ll, cum, j, 40), ho = headingAt(ll, cum, j, 40);
                int dj = ((ho - hi) % 360 + 540) % 360 - 180;
                if (Math.abs(dj) > Math.abs(d)) {
                    d = dj;
                    hOut = ho;
                    i = j;
                }
            }
            String what = Math.abs(d) > 150 ? Lang.t("Разворот", "U-turn") : d > 0 ? (d < 60 ? Lang.t("Плавно направо", "Slight right") : Lang.t("Направо", "Right")) : (d > -60 ? Lang.t("Плавно налево", "Slight left") : Lang.t("Налево", "Left"));
            Stage t = new Stage(ll[2 * i], ll[2 * i + 1], hOut, what + " · " + Fmt.distance((int) Math.round(cum[i])) + Lang.t(" от старта, осталось ", " from start, left ")
                    + Fmt.distance((int) Math.round(total - cum[i])));
            int q = i + 1;
            while (q < n - 1 && cum[q] - cum[i] < 60) q++;
            double f = cum[q] - cum[i] > 60 ? (60 - cum[q - 1] + cum[i]) / (cum[q] - cum[q - 1]) : 1;
            if (q - 1 < i) f = 1;
            t.probeLat = ll[2 * (q - 1)] + f * (ll[2 * q] - ll[2 * (q - 1)]);
            t.probeLon = ll[2 * (q - 1) + 1] + f * (ll[2 * q + 1] - ll[2 * (q - 1) + 1]);
            int q2 = i + 1;
            while (q2 < n - 1 && cum[q2] - cum[i] < 350) q2++;
            t.probe2Lat = ll[2 * q2];
            t.probe2Lon = ll[2 * q2 + 1];
            turns.add(t);
            lastAt = cum[i];
        }
        if (turns.size() > MAX_TURNS) { // keep them spread over the route
            List<Stage> keep = new ArrayList<Stage>();
            for (int k = 0; k < MAX_TURNS; k++) keep.add(turns.get((int) ((long) k * turns.size() / MAX_TURNS)));
            turns = keep;
        }
        out.addAll(turns);
        // the finish seen from ~150 m before it, so the approach and the flag are both ahead
        int f0 = n - 1;
        while (f0 > 0 && total - cum[f0] < 150) f0--;
        out.add(new Stage(ll[2 * f0], ll[2 * f0 + 1], bearing(ll[2 * f0], ll[2 * f0 + 1], ll[2 * n - 2], ll[2 * n - 1]),
                Lang.t("Финиш: ", "Finish: ") + destName + Lang.t(" · впереди ", " · ahead ") + Fmt.distance((int) Math.round(total - cum[f0]))));
        return out;
    }

    /**
     * Stages from known turns (OsmAnd's own, from a shared GPX, or a router's steps): start, each
     * turn with the street he turns into, the finish. Turns closer than {@code minGapM} to the
     * one before are merged away; at most {@link #MAX_TURNS}, spread over the route.
     */
    public static List<Stage> forTurns(double[] ll, List<OsmAndGpx.Turn> turns, String startName, String destName, boolean drive) {
        List<Stage> out = new ArrayList<Stage>();
        if (ll == null || ll.length < 4) return out;
        int n = ll.length / 2;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Geo.distance(ll[2 * i - 2], ll[2 * i - 1], ll[2 * i], ll[2 * i + 1]);
        double total = cum[n - 1];
        out.add(new Stage(ll[0], ll[1], headingAt(ll, cum, 0, 40), Lang.t("Старт: ", "Start: ") + startName + Lang.t(" · всего ", " · total ") + Fmt.distance((int) Math.round(total))));
        double minGap = drive ? 150 : 40;
        double lastAt = -1e9;
        List<Stage> ts = new ArrayList<Stage>();
        for (OsmAndGpx.Turn t : turns) {
            int i = t.index;
            if (i <= 0 || i >= n - 1 || cum[i] - lastAt < minGap) continue;
            String where = t.street.length() > 0 ? Lang.t(" на ", " on ") + t.street : "";
            ts.add(new Stage(ll[2 * i], ll[2 * i + 1], headingAt(ll, cum, i, 40), t.what + where + " · "
                    + Fmt.distance((int) Math.round(cum[i])) + Lang.t(" от старта, осталось ", " from start, left ") + Fmt.distance((int) Math.round(total - cum[i]))));
            lastAt = cum[i];
        }
        if (ts.size() > MAX_TURNS) {
            List<Stage> keep = new ArrayList<Stage>();
            for (int k = 0; k < MAX_TURNS; k++) keep.add(ts.get((int) ((long) k * ts.size() / MAX_TURNS)));
            ts = keep;
        }
        out.addAll(ts);
        int f0 = n - 1;
        while (f0 > 0 && total - cum[f0] < 150) f0--;
        out.add(new Stage(ll[2 * f0], ll[2 * f0 + 1], bearing(ll[2 * f0], ll[2 * f0 + 1], ll[2 * n - 2], ll[2 * n - 1]),
                Lang.t("Финиш: ", "Finish: ") + destName + Lang.t(" · впереди ", " · ahead ") + Fmt.distance((int) Math.round(total - cum[f0]))));
        return out;
    }

    /** Index of the line point nearest to (lat, lon). */
    public static int nearestIndex(double[] ll, double lat, double lon) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i + 1 < ll.length; i += 2) {
            double d = Geo.distance(ll[i], ll[i + 1], lat, lon);
            if (d < bd) {
                bd = d;
                best = i / 2;
            }
        }
        return best;
    }

    /** Transit: walk start, boarding, change (if any), exit, finish. */
    public static List<Stage> forTransit(TransitPlanner.Option o, double sLat, double sLon, String startName,
                                         double dLat, double dLon, String destName) {
        List<Stage> out = new ArrayList<Stage>();
        TransitRoute r = o.route;
        boolean atStop = o.walk1 < 30; // the start is the stop itself (an airport terminal)
        if (!atStop) {
            out.add(new Stage(sLat, sLon, bearing(sLat, sLon, r.lat(o.from), r.lon(o.from)),
                    Lang.t("Старт: ", "Start: ") + startName + Lang.t(" · пешком ", " · walk ") + Fmt.distance(o.walk1) + Lang.t(" до «", " to «") + r.name(o.from) + "»").stop(""));
        }
        double[] ride = r.line(o.from, o.to);
        int ahead = Math.min(ride.length / 2 - 1, 3);
        out.add(new Stage(r.lat(o.from), r.lon(o.from), bearing(ride[0], ride[1], ride[2 * ahead], ride[2 * ahead + 1]),
                (atStop ? Lang.t("Старт: ", "Start: ") + startName + ". " : "") + Lang.t("Сесть: ", "Board: ") + r.title() + (r.to.isEmpty() ? "" : " → " + r.to)
                        + " · «" + r.name(o.from) + "»").stop(r.name(o.from)));
        if (o.change()) {
            TransitRoute r2 = o.route2;
            out.add(new Stage(r.lat(o.to), r.lon(o.to), bearing(r.lat(o.to), r.lon(o.to), r2.lat(o.from2), r2.lon(o.from2)),
                    Lang.t("Выйти «", "Get off «") + r.name(o.to) + "» (" + (o.to - o.from) + Lang.t(" ост.), пересадка ", " stops), change ") + Fmt.distance(o.walkX)).stop(r.name(o.to)));
            out.add(new Stage(r2.lat(o.from2), r2.lon(o.from2), bearing(r2.lat(o.from2), r2.lon(o.from2),
                    r2.lat(Math.min(o.from2 + 1, r2.size() - 1)), r2.lon(Math.min(o.from2 + 1, r2.size() - 1))),
                    Lang.t("Сесть: ", "Board: ") + r2.title() + (r2.to.isEmpty() ? "" : " → " + r2.to) + " · «" + r2.name(o.from2) + "»").stop(r2.name(o.from2)));
            out.add(new Stage(r2.lat(o.to2), r2.lon(o.to2), bearing(r2.lat(o.to2), r2.lon(o.to2), dLat, dLon),
                    Lang.t("Выйти «", "Get off «") + r2.name(o.to2) + "» (" + (o.to2 - o.from2) + Lang.t(" ост.), пешком ", " stops), walk ") + Fmt.distance(o.walk2)).stop(r2.name(o.to2)));
        } else {
            out.add(new Stage(r.lat(o.to), r.lon(o.to), bearing(r.lat(o.to), r.lon(o.to), dLat, dLon),
                    Lang.t("Выйти «", "Get off «") + r.name(o.to) + "» (" + (o.to - o.from) + Lang.t(" ост.), пешком ", " stops), walk ") + Fmt.distance(o.walk2)).stop(r.name(o.to)));
        }
        // the finish seen from halfway along the last walk: the walk and the flag ahead
        Stage last = out.get(out.size() - 1);
        double mLat = (last.lat + dLat) / 2, mLon = (last.lon + dLon) / 2;
        out.add(new Stage(mLat, mLon, bearing(mLat, mLon, dLat, dLon), Lang.t("Финиш: ", "Finish: ") + destName));
        return out;
    }

    public static String encode(List<Stage> st) {
        StringBuilder b = new StringBuilder();
        for (Stage s : st) {
            if (b.length() > 0) b.append('|');
            b.append(Geo.e6(s.lat)).append('~').append(Geo.e6(s.lon)).append('~').append(s.heading).append('~')
                    .append(s.stop.replace('|', '/').replace('~', '-')).append('~')
                    .append(s.label.replace('|', '/').replace('~', '-'));
        }
        return b.toString();
    }

    public static List<Stage> decode(String v) {
        List<Stage> out = new ArrayList<Stage>();
        if (v == null || v.length() == 0) return out;
        for (String p : v.split("\\|")) {
            String[] f = p.split("~", 5);
            if (f.length < 5) continue;
            try {
                out.add(new Stage(Geo.fromE6(Integer.parseInt(f[0])), Geo.fromE6(Integer.parseInt(f[1])), Integer.parseInt(f[2]), f[4]).stop(f[3]));
            } catch (NumberFormatException ignored) {
                // skip a broken stage
            }
        }
        return out;
    }

    static int bearing(double lat1, double lon1, double lat2, double lon2) {
        double dx = Geo.east(lat1, lon1, lon2);
        double dy = Geo.north(lat1, lat2);
        if (Math.abs(dx) < 0.01 && Math.abs(dy) < 0.01) return 0;
        return (int) Math.round((Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360);
    }

    /** Direction from point i to the point about {@code m} metres further along. */
    private static int headingAt(double[] ll, double[] cum, int i, double m) {
        int n = cum.length;
        int j = i + 1;
        while (j < n - 1 && cum[j] - cum[i] < m) j++;
        if (j >= n) j = n - 1;
        return bearing(ll[2 * i], ll[2 * i + 1], ll[2 * j], ll[2 * j + 1]);
    }

    /** Direction from about {@code m} metres before point i to it. */
    private static int headingBefore(double[] ll, double[] cum, int i, double m) {
        int j = i - 1;
        while (j > 0 && cum[i] - cum[j] < m) j--;
        if (j < 0) j = 0;
        return bearing(ll[2 * j], ll[2 * j + 1], ll[2 * i], ll[2 * i + 1]);
    }
}
