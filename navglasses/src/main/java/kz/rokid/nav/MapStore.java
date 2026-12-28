package kz.rokid.nav;

import java.util.ArrayList;
import java.util.List;

import kz.rokid.navshared.Geo;
import kz.rokid.navshared.MapFeature;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Map data received from the phone: the current region (streets, buildings) and the route
 * line. Fed on the link thread, read on the UI thread: whole lists are swapped, never edited.
 */
final class MapStore {

    /** A feature with its bounding box, in meters relative to the region origin. */
    static final class Shape {
        final MapFeature f;
        final int minX;
        final int minY;
        final int maxX;
        final int maxY;
        final float cx;
        final float cy;

        Shape(MapFeature f) {
            this.f = f;
            int[] p = f.xy;
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
            long sx = 0, sy = 0;
            for (int i = 0; i + 1 < p.length; i += 2) {
                x0 = Math.min(x0, p[i]);
                x1 = Math.max(x1, p[i]);
                y0 = Math.min(y0, p[i + 1]);
                y1 = Math.max(y1, p[i + 1]);
                sx += p[i];
                sy += p[i + 1];
            }
            minX = x0;
            minY = y0;
            maxX = x1;
            maxY = y1;
            int n = Math.max(1, p.length / 2);
            cx = (float) sx / n;
            cy = (float) sy / n;
        }
    }

    /** Immutable snapshot of a region. */
    static final class Region {
        final double lat0;
        final double lon0;
        final List<Shape> shapes;

        Region(double lat0, double lon0, List<Shape> shapes) {
            this.lat0 = lat0;
            this.lon0 = lon0;
            this.shapes = shapes;
        }
    }

    /** Route line in the coordinates of its own origin. */
    static final class Route {
        final double lat0;
        final double lon0;
        /** Line points in meters east/north of (lat0, lon0); may be empty. */
        final int[] xy;
        /** The line matches OsmAnd's own route (by length); otherwise it is not shown. */
        final boolean agree;
        final double destLat;
        final double destLon;
        /** Parts drawn dashed (metro, a walk not along streets), same origin; may be empty. */
        int[][] dashed = new int[0][];

        Route(double lat0, double lon0, int[] xy, boolean agree, double destLat, double destLon) {
            this.lat0 = lat0;
            this.lon0 = lon0;
            this.xy = xy;
            this.agree = agree;
            this.destLat = destLat;
            this.destLon = destLon;
        }
    }

    volatile Region region;
    private int droppedFeatures;
    /** Main roads around the whole route, for the overview. */
    volatile Region overview;
    /** The overview being replaced, kept until the new one is complete (an empty one keeps it). */
    private volatile Region keptOverview;
    volatile Route route;
    /** When a route to a new destination arrived (the glasses show the overview then). */
    volatile long newDestAt;

    /** Maps being received, by id: an overview and a cell can arrive interleaved (two phone threads). */
    private final java.util.HashMap<String, Building> building = new java.util.HashMap<String, Building>();
    /** The last few cells, by id: preview stages are sent ahead and kept here. */
    private final java.util.LinkedHashMap<String, Region> recent = new java.util.LinkedHashMap<String, Region>();
    /** The last finished map transfer, for the log and the phone's check. */
    volatile String lastMapLog = "";

    private static final class Building {
        final double lat;
        final double lon;
        final long at = System.currentTimeMillis();
        final List<Shape> shapes = new ArrayList<Shape>();
        int received;
        boolean preview;

        Building(double lat, double lon) {
            this.lat = lat;
            this.lon = lon;
        }
    }

    /** The cell received nearest to a point, within maxM of its centre; null if none. */
    synchronized Region regionNear(double lat, double lon, double maxM) {
        Region best = null;
        double bd = maxM;
        for (Region r : recent.values()) {
            double d = Geo.distance(r.lat0, r.lon0, lat, lon);
            if (d <= bd) {
                bd = d;
                best = r;
            }
        }
        return best;
    }

    /** Handles map messages; returns true if the message was a map message. */
    boolean onMessage(NavMessage m) {
        String t = m.type();
        if (NavMessage.TYPE_MAP_BEGIN.equals(t)) {
            String id = m.get(NavKeys.MAP_ID, "");
            synchronized (this) {
                Building nb = new Building(Geo.fromE6(m.getInt(NavKeys.LAT, 0)), Geo.fromE6(m.getInt(NavKeys.LON, 0)));
                nb.preview = m.getBool(NavKeys.PREVIEW);
                building.put(id, nb);
            }
            if (id.startsWith("ov:")) {
                if (overview != null) keptOverview = overview;
                overview = null; // the old route's roads go
            }
            return true;
        }
        if (NavMessage.TYPE_MAP_FEATURE.equals(t)) {
            String id = m.get(NavKeys.MAP_ID, null);
            MapFeature f = MapFeature.fromMessage(m);
            synchronized (this) {
                Building b = id != null ? building.get(id) : building.size() == 1 ? building.values().iterator().next() : null;
                if (b != null) {
                    b.received++;
                    if (f != null) b.shapes.add(new Shape(f));
                } else {
                    droppedFeatures++;
                }
            }
            return true;
        }
        if (NavMessage.TYPE_MAP_END.equals(t)) {
            String id = m.get(NavKeys.MAP_ID, "");
            Building b;
            synchronized (this) {
                b = building.remove(id);
            }
            if (b == null) return true;
            int want = m.getInt(NavKeys.COUNT, -1);
            Region r = new Region(b.lat, b.lon, b.shapes);
            lastMapLog = "map " + id + ": " + b.received + (want >= 0 ? "/" + want : "") + " features, "
                    + (System.currentTimeMillis() - b.at) + " ms" + (droppedFeatures > 0 ? ", " + droppedFeatures + " without a map" : "");
            android.util.Log.i("NavMap", lastMapLog);
            if (want >= 0 && b.received < want) return true; // incomplete: the glasses ask again
            if (id.startsWith("ov:")) {
                Region kept = keptOverview;
                keptOverview = null;
                if (b.shapes.isEmpty() && kept != null && !kept.shapes.isEmpty()
                        && Geo.distance(kept.lat0, kept.lon0, b.lat, b.lon) < 3000) {
                    // an empty set (the phone's download failed) never replaces good roads of the same route
                    android.util.Log.i("NavMap", "empty overview ignored: the roads of this route stay");
                    overview = kept;
                } else {
                    overview = r;
                }
            } else {
                synchronized (this) {
                    recent.remove(id);
                    recent.put(id, r);
                    while (recent.size() > 16) recent.remove(recent.keySet().iterator().next());
                }
                // a preview stage's cell never replaces the map around him (no empty map after closing)
                if (!b.preview) region = r;
            }
            return true;
        }
        if (NavMessage.TYPE_ROUTE.equals(t)) {
            int[] xy = MapFeature.decodePoints(m.get("p", ""));
            if (xy.length < 4) xy = new int[0];
            boolean hasDest = m.has(NavKeys.DEST_LAT);
            if (xy.length == 0 && !hasDest) {
                route = null;
            } else {
                double dLat = hasDest ? Geo.fromE6(m.getInt(NavKeys.DEST_LAT, 0)) : Double.NaN;
                double dLon = hasDest ? Geo.fromE6(m.getInt(NavKeys.DEST_LON, 0)) : Double.NaN;
                // an older bridge sends no agreement flag: keep showing its line
                boolean agree = !m.has(NavKeys.AGREE) || m.getBool(NavKeys.AGREE);
                Route old = route;
                Route nr = new Route(Geo.fromE6(m.getInt(NavKeys.LAT, 0)), Geo.fromE6(m.getInt(NavKeys.LON, 0)), xy,
                        agree, dLat, dLon);
                int dn = m.getInt("pdn", 0);
                int[][] dp = new int[dn][];
                for (int k = 0; k < dn; k++) dp[k] = MapFeature.decodePoints(m.get("pd" + k, ""));
                nr.dashed = dp;
                route = nr;
                if (hasDest && (old == null || Double.isNaN(old.destLat)
                        || Geo.distance(old.destLat, old.destLon, dLat, dLon) > 20)) {
                    newDestAt = System.currentTimeMillis();
                }
            }
            return true;
        }
        return false;
    }
}
