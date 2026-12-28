package kz.rokid.navbridge;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import kz.rokid.navshared.*;

/** Real bridge code for a far preview; returns the exact text lines it puts on the link. */
public final class BridgeSide {
    static Context c;
    static MapFetcher mf;
    public static List<PreviewStages.Stage> stages;

    public static void init(String rawDir) throws Exception {
        Context.raw.put(R.raw.baku_map, rawDir + "/baku_map.bin");
        Context.raw.put(R.raw.baku_roads, rawDir + "/baku_roads.bin");
        Context.raw.put(R.raw.transit_baku, rawDir + "/transit_baku.bin");
        Context.raw.put(R.raw.transit_shapes, rawDir + "/transit_shapes.bin");
        c = new Context();
        long t0 = System.currentTimeMillis();
        BakuMap.installAsync(c);
        while (c.getSharedPreferences("bakuMap", 0).getInt("installed", 0) == 0) Thread.sleep(100);
        System.out.println("Baku map installed in " + (System.currentTimeMillis() - t0) + " ms");
        mf = new MapFetcher(c, AreaStore.get(c));
    }

    static void out(List<String> link, NavMessage m) {
        synchronized (link) {
            link.add(m.encode());
        }
    }

    static List<NavMessage> overview(double[] line) {
        double latMin = 90, latMax = -90, lonMin = 180, lonMax = -180;
        for (int i = 0; i + 1 < line.length; i += 2) {
            latMin = Math.min(latMin, line[i]); latMax = Math.max(latMax, line[i]);
            lonMin = Math.min(lonMin, line[i + 1]); lonMax = Math.max(lonMax, line[i + 1]);
        }
        latMin -= 0.003; latMax += 0.003; lonMin -= 0.003; lonMax += 0.003;
        double lat0 = (latMin + latMax) / 2, lon0 = (lonMin + lonMax) / 2;
        List<MapFeature> roads = BakuRoads.cut(c, latMin, lonMin, latMax, lonMax, lat0, lon0);
        if (roads == null) roads = MapFetcher.mainRoads(latMin, lonMin, latMax, lonMax, lat0, lon0);
        System.out.println("  bridge: overview roads " + (roads == null ? "FAILED" : roads.size()));
        if (roads == null) roads = new ArrayList<MapFeature>();
        return BridgeService.mapMessages("ov:1", lat0, lon0, roads);
    }

    /** Same order as BridgeService.showPreview: go result, line, roads, stage cells ahead. */
    static void showPreview(final List<String> link, final double[] line, List<double[]> dashed, String req, double sLat, double sLon,
                            double dLat, double dLon, String text, List<PreviewStages.Stage> st, String why, boolean twoThreads) throws Exception {
        stages = st;
        out(link, new NavMessage(NavMessage.TYPE_GO_RESULT).put(NavKeys.OK, true).put(NavKeys.TEXT, text)
                .put(NavKeys.REQUEST, req).put(NavKeys.PREVIEW, true)
                .put(NavKeys.STAGES, PreviewStages.encode(st)).put(NavKeys.PREVIEW_WHY, why)
                .put(NavKeys.LAT, Geo.e6(sLat)).put(NavKeys.LON, Geo.e6(sLon)));
        out(link, BridgeService.routeMessage(line, dLat, dLon, true, dashed));
        final List<NavMessage> ov = overview(line);
        Thread bg = null;
        if (twoThreads) {
            // the background thread sends the roads while the map thread sends cells: messages interleave
            bg = new Thread(new Runnable() {
                public void run() {
                    for (NavMessage m : ov) { out(link, m); Thread.yield(); }
                }
            });
            bg.start();
        } else {
            for (NavMessage m : ov) out(link, m);
        }
        for (int i = 0; i < st.size(); i++) cell(link, st.get(i).lat, st.get(i).lon, i < 3);
        if (bg != null) bg.join();
    }

    static java.util.Set<String> sent = new java.util.HashSet<String>();

    public static void cell(List<String> link, double lat, double lon, boolean download) {
        String id = MapFetcher.cellId(lat, lon);
        if (sent.contains(id)) return;
        MapFetcher.Region r = mf.load(id, 1000, download);
        if (r == null) return;
        sent.add(id);
        List<NavMessage> ms = BridgeService.mapMessages(r.id, r.lat0, r.lon0, BridgeService.previewSlim(r.features));
        ms.get(0).put(NavKeys.PREVIEW, true);
        long bytes = 0;
        for (NavMessage m : ms) { out(link, m); bytes += m.encode().length() + 1; }
        System.out.println("  bridge: cell " + id + " " + r.features.size() + " features → " + (ms.size() - 2) + " sent, " + bytes / 1024 + " KB");
    }

    /** The map around him, as mapWork sends it (not a preview cell). */
    public static void home(List<String> link, double lat, double lon) {
        MapFetcher.Region r = mf.load(MapFetcher.cellId(lat, lon));
        for (NavMessage m : BridgeService.mapMessages(r.id, r.lat0, r.lon0, r.features)) out(link, m);
    }

    public static void car(List<String> link, double[] line, String sName, String dName, double dLat, double dLon, boolean two) throws Exception {
        double len = 0;
        for (int i = 0; i + 3 < line.length; i += 2) len += Geo.distance(line[i], line[i + 1], line[i + 2], line[i + 3]);
        String text = "От «" + sName + "» до «" + dName + "»: " + Fmt.distance((int) Math.round(len)) + ", ~" + Fmt.duration((int) Math.round(len / 11));
        sent.clear();
        showPreview(link, line, null, "1", line[0], line[1], dLat, dLon, text,
                BridgeService.lineStages(mf, line, null, sName, dName, true), "Просмотр: вы далеко от начала", two);
    }

    public static void shared(List<String> link, String gpx) throws Exception {
        OsmAndGpx g = OsmAndGpx.parse(gpx);
        double[] ll = g.line;
        sent.clear();
        showPreview(link, ll, null, BridgeService.SHARE_REQUEST, ll[0], ll[1], ll[ll.length - 2], ll[ll.length - 1],
                "Маршрут OsmAnd: " + g.turns.size() + " поворотов",
                PreviewStages.forTurns(ll, g.turns, "начало маршрута", g.destName, true), "Маршрут OsmAnd", true);
    }

    public static void transit(List<String> link, double sLat, double sLon, String sName, double dLat, double dLon, String dName) throws Exception {
        double[] t = TransitData.terminalStop(c, sLat, sLon);
        if (t != null) { System.out.println("  bridge: airport → terminal stop " + Math.round(Geo.distance(sLat, sLon, t[0], t[1])) + " m"); sLat = t[0]; sLon = t[1]; }
        List<TransitRoute> net = TransitData.around(c, sLat, sLon, dLat, dLon);
        List<TransitPlanner.Option> opts = TransitPlanner.plan(net, sLat, sLon, dLat, dLon, 3);
        TransitPlanner.Option o = opts.get(0);
        System.out.println("  bridge: " + net.size() + " lines, first option " + o.label());
        List<double[]> dashed = new ArrayList<double[]>();
        double[] line = BridgeService.transitLine(new RouteFetcher(), o, sLat, sLon, dLat, dLon, dashed);
        sent.clear();
        showPreview(link, line, dashed, "2", sLat, sLon, dLat, dLon, BridgeService.transitPreviewText(o),
                PreviewStages.forTransit(o, sLat, sLon, sName, dLat, dLon, dName), "Просмотр: вы далеко от начала", true);
    }
}
