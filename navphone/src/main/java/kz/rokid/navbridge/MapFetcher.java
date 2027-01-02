package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import kz.rokid.navshared.Geo;
import kz.rokid.navshared.MapFeature;
import kz.rokid.navshared.NavMessage;

/**
 * OpenStreetMap streets and building outlines from the Overpass API, stored on disk in
 * non-overlapping tiles of {@link #TILE_M} meters.
 *
 * Tiles are downloaded on demand around the phone (kept {@link #AUTO_TTL_MS}, refreshed after
 * that when online) or in bulk for a saved offline area ({@link AreaStore}), whose tiles never
 * expire. A bulk download asks Overpass for {@link #BLOCK}×{@link #BLOCK} tiles at once,
 * one request after another, to stay polite to the public server.
 *
 * The region sent to the glasses is the 400 m cell the phone is in plus a 600 m margin,
 * assembled from the tiles it touches; ways crossing tile borders are de-duplicated by OSM id.
 */
final class MapFetcher {

    static final double CELL_M = 400;
    static final double RADIUS_M = 600;
    static final double TILE_M = 1000;
    static final int BLOCK = 2;
    static final long AUTO_TTL_MS = 30L * 24 * 3600 * 1000;
    static final int MAX_OVERVIEW = 2500;
    static final long EMPTY_TTL_MS = 24L * 3600 * 1000;

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String[] SERVERS = {
            "https://overpass.private.coffee/api/interpreter", // allows any project
            "https://overpass-api.de/api/interpreter", // independent; fair use (well under 10k requests a day)
            "https://overpass.kumi.systems/api/interpreter", // likely the same backend as private.coffee
    };
    /** A busy server (504 «too busy» on 12-28 from both coffee and kumi) rests 2 min. */
    static final kz.rokid.navshared.ServerPicker PICKER = new kz.rokid.navshared.ServerPicker(SERVERS);

    /** A region for the glasses: origin and features in local meters around it. */
    static final class Region {
        final String id;
        final double lat0;
        final double lon0;
        final List<MapFeature> features;

        Region(String id, double lat0, double lon0, List<MapFeature> features) {
            this.id = id;
            this.lat0 = lat0;
            this.lon0 = lon0;
            this.features = features;
        }
    }

    /** A way as downloaded: OSM id, kind, label, height and lat/lon pairs. */
    static final class RawWay {
        final long id;
        final char kind;
        final String label;
        final int height;
        final double[] latLon;
        /** OSM highway value ("residential"…), "" for buildings. */
        String highway = "";
        double minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;

        RawWay(long id, char kind, String label, int height, double[] latLon) {
            this.id = id;
            this.kind = kind;
            this.label = label;
            this.height = height;
            this.latLon = latLon;
            for (int i = 0; i + 1 < latLon.length; i += 2) {
                minLat = Math.min(minLat, latLon[i]);
                maxLat = Math.max(maxLat, latLon[i]);
                minLon = Math.min(minLon, latLon[i + 1]);
                maxLon = Math.max(maxLon, latLon[i + 1]);
            }
        }
    }

    /** Reports bulk-download progress. */
    interface Progress {
        /** @return false to cancel */
        boolean onProgress(int done, int total);
    }

    private final File dir;
    private final AreaStore areas;
    volatile String status = "—";

    MapFetcher(Context context, AreaStore areas) {
        dir = new File(context.getFilesDir(), "tiles");
        dir.mkdirs();
        this.areas = areas;
        final File mark = new File(dir, ".recheck-0.6.21");
        if (!mark.exists()) {
            // tiles stored before 0.6.21 may hold a timed-out Overpass answer (partial or empty):
            // looked at again when next used; an old tile is still shown if the server can't answer
            new Thread(new Runnable() {
                @Override
                public void run() {
                    File[] fs = dir.listFiles();
                    int n = 0;
                    if (fs != null) {
                        for (File f : fs) {
                            String name = f.getName();
                            if (!name.startsWith("t_") || !name.endsWith(".txt")) continue;
                            if (MapFetcher.this.areas.isPinned(name.substring(2, name.length() - 4))) continue;
                            if (f.setLastModified(System.currentTimeMillis() - AUTO_TTL_MS - 60000)) n++;
                        }
                    }
                    try {
                        mark.createNewFile();
                    } catch (java.io.IOException ignored) {
                        // tried again at the next start
                    }
                    android.util.Log.i("NavMap", n + " stored tiles marked for a fresh look");
                }
            }, "tiles-recheck").start();
        }
        // the 0.2 per-cell cache overlapped heavily; drop it
        File old = new File(context.getFilesDir(), "map");
        File[] files = old.listFiles();
        if (files != null) for (File f : files) f.delete();
        old.delete();
    }

    // ---- grids -----------------------------------------------------------------------------

    static String cellId(double lat, double lon) {
        long a = (long) Math.floor(lat * Geo.M_PER_DEG_LAT / CELL_M);
        double cos = Math.cos(Math.toRadians(a * CELL_M / Geo.M_PER_DEG_LAT));
        long b = (long) Math.floor(lon * Geo.M_PER_DEG_LAT * cos / CELL_M);
        return a + "_" + b;
    }

    static double[] cellCenter(String id) {
        String[] p = id.split("_");
        long a = Long.parseLong(p[0]);
        long b = Long.parseLong(p[1]);
        double lat = (a + 0.5) * CELL_M / Geo.M_PER_DEG_LAT;
        double cos = Math.cos(Math.toRadians(a * CELL_M / Geo.M_PER_DEG_LAT));
        double lon = (b + 0.5) * CELL_M / (Geo.M_PER_DEG_LAT * cos);
        return new double[] {lat, lon};
    }

    private static double rowCos(long a) {
        return Math.cos(Math.toRadians((a + 0.5) * TILE_M / Geo.M_PER_DEG_LAT));
    }

    /** Tile bbox {minLat, minLon, maxLat, maxLon}. */
    static double[] tileBox(long a, long b) {
        double cos = rowCos(a);
        double latMin = a * TILE_M / Geo.M_PER_DEG_LAT;
        double lonMin = b * TILE_M / (Geo.M_PER_DEG_LAT * cos);
        return new double[] {latMin, lonMin, latMin + TILE_M / Geo.M_PER_DEG_LAT,
                lonMin + TILE_M / (Geo.M_PER_DEG_LAT * cos)};
    }

    static String tileId(long a, long b) {
        return a + "_" + b;
    }

    /** Tiles touching a square of half-size r meters around a point. */
    static List<long[]> tilesAround(double lat, double lon, double r) {
        double dLat = r / Geo.M_PER_DEG_LAT;
        long a0 = (long) Math.floor((lat - dLat) * Geo.M_PER_DEG_LAT / TILE_M);
        long a1 = (long) Math.floor((lat + dLat) * Geo.M_PER_DEG_LAT / TILE_M);
        List<long[]> out = new ArrayList<long[]>();
        for (long a = a0; a <= a1; a++) {
            double cos = rowCos(a);
            double dLon = r / (Geo.M_PER_DEG_LAT * cos);
            long b0 = (long) Math.floor((lon - dLon) * Geo.M_PER_DEG_LAT * cos / TILE_M);
            long b1 = (long) Math.floor((lon + dLon) * Geo.M_PER_DEG_LAT * cos / TILE_M);
            for (long b = b0; b <= b1; b++) out.add(new long[] {a, b});
        }
        return out;
    }

    private File tileFile(String id) {
        return new File(dir, "t_" + id + ".txt");
    }

    boolean hasTile(String id) {
        return tileFile(id).exists();
    }

    long tileBytes(String id) {
        return tileFile(id).length();
    }

    void deleteTile(String id) {
        tileFile(id).delete();
    }

    // ---- region for the glasses -------------------------------------------------------------

    /** Region for a 400 m cell from tiles, downloading missing tiles. Null on failure. Blocking. */
    Region load(String cellId) {
        return load(cellId, RADIUS_M);
    }

    /** As {@link #load(String)} with another radius (the preview looks wider around a stage). */
    Region load(String cellId, double radius) {
        return load(cellId, radius, true);
    }

    /** As above; without download, null unless every tile is on the phone already. */
    Region load(String cellId, double radius, boolean download) {
        double[] c = cellCenter(cellId);
        List<long[]> tiles = tilesAround(c[0], c[1], radius);
        Set<Long> seen = new HashSet<Long>();
        List<MapFeature> out = new ArrayList<MapFeature>();
        for (long[] t : tiles) {
            String id = tileId(t[0], t[1]);
            File f = tileFile(id);
            long age = System.currentTimeMillis() - f.lastModified();
            // an empty tile is looked at again after a day: real desert stays empty, a bad answer heals
            boolean stale = f.exists() && !areas.isPinned(id)
                    && (age > AUTO_TTL_MS || f.length() == 0 && age > EMPTY_TTL_MS);
            if (!f.exists() && !download) return null;
            if (!f.exists() && download) {
                status = Lang.t("загружаю карту OSM…", "loading the OSM map…");
                if (!downloadTiles(t[0], t[1], 1, null) && !f.exists()) return null;
            } else if (stale && download) {
                // the old tile is shown now; the fresh one comes in the background (a busy server
                // must not hold up the map around him)
                refreshLater(t[0], t[1]);
            }
            double[] box = tileBox(t[0], t[1]);
            double tLat = (box[0] + box[2]) / 2;
            double tLon = (box[1] + box[3]) / 2;
            double ox = Geo.east(c[0], c[1], tLon);
            double oy = Geo.north(c[0], tLat);
            readTile(f, seen, out, (int) Math.round(ox), (int) Math.round(oy));
        }
        status = Lang.t("карта: ", "map: ") + out.size() + Lang.t(" объектов", " features");
        return new Region(cellId, c[0], c[1], out);
    }

    /**
     * Name of the street passing within {@code maxM} of a point, from tiles already on the phone
     * (no download); null if none.
     */
    String streetName(double lat, double lon, double maxM) {
        String best = null;
        double bestD = maxM;
        for (long[] t : tilesAround(lat, lon, maxM)) {
            File f = tileFile(tileId(t[0], t[1]));
            if (!f.exists()) continue;
            double[] box = tileBox(t[0], t[1]);
            int ox = (int) Math.round(Geo.east(lat, lon, (box[1] + box[3]) / 2));
            int oy = (int) Math.round(Geo.north(lat, (box[0] + box[2]) / 2));
            List<MapFeature> fs = new ArrayList<MapFeature>();
            readTile(f, new HashSet<Long>(), fs, ox, oy);
            for (MapFeature mf : fs) {
                if (mf.kind != MapFeature.STREET || mf.label == null || mf.label.length() == 0) continue;
                for (int i = 0; i + 3 < mf.xy.length; i += 2) {
                    double d = Geo.pointSegment(0, 0, mf.xy[i], mf.xy[i + 1], mf.xy[i + 2], mf.xy[i + 3]);
                    if (d < bestD) {
                        bestD = d;
                        best = mf.label;
                    }
                }
            }
        }
        return best;
    }

    // ---- downloads ------------------------------------------------------------------------

    private final java.util.LinkedHashSet<String> refreshQueue = new java.util.LinkedHashSet<String>();
    private Thread refresher;

    /** Fetches a stale tile again on its own thread, one at a time; the old file stays until then. */
    private void refreshLater(long a, long b) {
        synchronized (refreshQueue) {
            refreshQueue.add(a + "," + b);
            if (refresher != null) return;
            refresher = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        String k;
                        synchronized (refreshQueue) {
                            java.util.Iterator<String> it = refreshQueue.iterator();
                            if (!it.hasNext()) {
                                refresher = null;
                                return;
                            }
                            k = it.next();
                            it.remove();
                        }
                        if (PICKER.available(System.currentTimeMillis()).isEmpty()) {
                            sleep(30000); // all servers rest: later, the old tiles stay meanwhile
                            synchronized (refreshQueue) {
                                refreshQueue.add(k);
                            }
                            continue;
                        }
                        String[] ab = k.split(",");
                        boolean ok = downloadTiles(Long.parseLong(ab[0]), Long.parseLong(ab[1]), 1, null);
                        android.util.Log.i("NavMap", "tile " + k + " refreshed: " + ok);
                        sleep(ok ? 1000 : 10000);
                    }
                }
            }, "tile-refresh");
            refresher.setDaemon(true);
            refresher.start();
        }
    }

    /**
     * Streets, paths and (room left) buildings of the tiles already on the phone along a line,
     * in meters around (lat0, lon0), for the whole-route view: the overview's main roads lack the
     * small streets of a microdistrict (12-29: half of the way to «Шум» showed only main roads).
     * No download. Empty if no tile is stored.
     */
    List<MapFeature> storedAlong(double[] line, double lat0, double lon0, int max) {
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<String>();
        java.util.Map<String, long[]> ab = new java.util.HashMap<String, long[]>();
        for (int i = 0; i + 1 < line.length; i += 2) {
            for (long[] t : tilesAround(line[i], line[i + 1], 300)) {
                String id = tileId(t[0], t[1]);
                if (ids.add(id)) ab.put(id, t);
            }
        }
        List<MapFeature> ways = new ArrayList<MapFeature>(), houses = new ArrayList<MapFeature>();
        Set<Long> seen = new HashSet<Long>();
        int tiles = 0;
        for (String id : ids) {
            File f = tileFile(id);
            if (!f.exists()) continue;
            tiles++;
            long[] t = ab.get(id);
            double[] box = tileBox(t[0], t[1]);
            int ox = (int) Math.round(Geo.east(lat0, lon0, (box[1] + box[3]) / 2));
            int oy = (int) Math.round(Geo.north(lat0, (box[0] + box[2]) / 2));
            List<MapFeature> fs = new ArrayList<MapFeature>();
            readTile(f, seen, fs, ox, oy);
            for (MapFeature mf : fs) (mf.kind == MapFeature.BUILDING ? houses : ways).add(mf);
        }
        List<MapFeature> out = new ArrayList<MapFeature>();
        for (MapFeature mf : ways) if (out.size() < max) out.add(mf);
        for (MapFeature mf : houses) if (out.size() < max) out.add(mf);
        android.util.Log.i("NavMap", "stored along the line: " + tiles + " of " + ids.size() + " tiles, "
                + ways.size() + " ways, " + houses.size() + " buildings, " + out.size() + " used");
        return out;
    }

    /**
     * Downloads an n×n block of tiles starting at (a, b) in one Overpass request and stores each
     * tile. Returns false on network or parse failure.
     */
    boolean downloadTiles(long a, long b, int n, Progress p) {
        double latMin = 90, lonMin = 180, latMax = -90, lonMax = -180;
        for (long i = a; i < a + n; i++) {
            for (long j = b; j < b + n; j++) {
                double[] box = tileBox(i, j);
                latMin = Math.min(latMin, box[0]);
                lonMin = Math.min(lonMin, box[1]);
                latMax = Math.max(latMax, box[2]);
                lonMax = Math.max(lonMax, box[3]);
            }
        }
        String json = query(latMin, lonMin, latMax, lonMax);
        if (json == null) return false;
        List<RawWay> ways;
        try {
            ways = parse(json);
        } catch (Exception e) {
            status = json.contains("\"remark\"") ? Lang.t("сервер карты не успел, попробую позже", "map server timed out, will retry") : Lang.t("ошибка разбора карты", "map parse error");
            return false;
        }
        for (long i = a; i < a + n; i++) {
            for (long j = b; j < b + n; j++) {
                writeTile(i, j, ways);
            }
        }
        return true;
    }

    /** Lets a caller stop its downloads between requests (a closed preview). */
    interface Abort {
        boolean stop();
    }

    /** The abort check of the current thread's work; null = never stops. */
    static final ThreadLocal<Abort> ABORT = new ThreadLocal<Abort>();

    static boolean aborted() {
        Abort a = ABORT.get();
        return a != null && a.stop();
    }

    private String query(double latMin, double lonMin, double latMax, double lonMax) {
        String bbox = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", latMin, lonMin, latMax, lonMax);
        String q = "[out:json][timeout:90];("
                + "way[\"highway\"](" + bbox + ");"
                + "way[\"building\"](" + bbox + ");"
                + ");out tags geom;";
        StringBuilder err = new StringBuilder();
        for (int attempt = 0; attempt < 2; attempt++) { // the area download retries whole rounds itself
            err.setLength(0);
            java.util.List<String> av = PICKER.available(System.currentTimeMillis());
            if (av.isEmpty()) {
                // every server refused lately: no request at all until one has rested
                lastError = Lang.t("серверы карты заняты", "map servers busy");
                status = Lang.t("серверы карты заняты, попробую позже", "map servers busy, will retry");
                return null;
            }
            for (String server : av) {
                if (aborted()) {
                    lastError = Lang.t("отменено", "cancelled");
                    return null;
                }
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(server).openConnection();
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(120000);
                    c.setDoOutput(true);
                    c.setRequestMethod("POST");
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    c.setRequestProperty("User-Agent", "RokidNavBridge/0.3");
                    OutputStream os = c.getOutputStream();
                    os.write(("data=" + URLEncoder.encode(q, "UTF-8")).getBytes(UTF8));
                    os.close();
                    int code = c.getResponseCode();
                    PICKER.result(server, code, System.currentTimeMillis());
                    if (code == 200) {
                        lastError = "";
                        android.util.Log.i("NavMap", "tiles from " + server.replaceAll("^https?://([^/]+).*$", "$1"));
                        return readAll(c.getInputStream());
                    }
                    if (err.length() > 0) err.append("; ");
                    err.append(server.replace("https://", "").replace("/api/interpreter", "")).append(": HTTP ").append(code);
                    android.util.Log.i("NavMap", "tiles: " + server + " HTTP " + code + ", attempt " + (attempt + 1));
                    status = Lang.t("сервер карты ответил ", "map server answered ") + code;
                    // busy: that server rests, the next one is asked at once (no sleep here)
                } catch (IOException e) {
                    PICKER.result(server, -1, System.currentTimeMillis());
                    android.util.Log.i("NavMap", "tiles: " + server + " " + e + ", attempt " + (attempt + 1));
                    status = Lang.t("нет интернета для карты", "no internet for the map");
                    if (err.length() > 0) err.append("; ");
                    err.append(server.replace("https://", "").replace("/api/interpreter", "")).append(": ").append(e instanceof java.net.SocketTimeoutException
                            ? Lang.t("нет ответа", "no answer") : e instanceof java.net.UnknownHostException ? Lang.t("нет интернета", "no internet") : e.getClass().getSimpleName());
                } finally {
                    if (c != null) c.disconnect();
                }
            }
            if (aborted()) break;
            sleep(5000);
            if (aborted()) break;
        }
        lastError = err.toString();
        return null;
    }

    /**
     * Main roads in a box, for the whole-route overview on the glasses: one Overpass request,
     * points in meters around (lat0, lon0), simplified to ~15 m. Null on failure. Blocking.
     */
    static List<MapFeature> mainRoads(double latMin, double lonMin, double latMax, double lonMax,
                                      double lat0, double lon0) {
        String bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", latMin, lonMin, latMax, lonMax);
        // a whole city needs no side streets, a trip between cities only the highways
        double diag = Geo.distance(latMin, lonMin, latMax, lonMax);
        String classes = diag < 8000 ? "motorway|trunk|primary|secondary|tertiary|unclassified|residential"
                : diag < 30000 ? "motorway|trunk|primary|secondary|tertiary"
                : diag < 120000 ? "motorway|trunk|primary" : "motorway|trunk";
        double tol = Math.max(15, diag / 2000);
        String json = query("[out:json][timeout:60];way[\"highway\"~\"^(" + classes + ")(_link)?$\"](" + bbox + ");out geom;", 70000);
        if (json == null) return null;
        try {
            List<MapFeature> out = new ArrayList<MapFeature>();
            List<RawWay> ways = parse(json);
            // too many for the glasses: drop whole classes, smallest first, so the map stays even.
            // Cutting the list (OSM id order) dropped the newer districts: half of an Aktau
            // overview towards «Шум» was empty (12-29).
            String[][] drop = {{"residential", "unclassified"}, {"tertiary"}, {"secondary"}};
            for (int d = 0; d < drop.length && ways.size() > MAX_OVERVIEW; d++) {
                List<RawWay> keep = new ArrayList<RawWay>();
                for (RawWay w : ways) {
                    boolean small = false;
                    for (String c : drop[d]) if (w.highway.equals(c) || w.highway.equals(c + "_link")) small = true;
                    if (!small) keep.add(w);
                }
                android.util.Log.i("NavMap", "overview: " + ways.size() + " roads, without " + drop[d][0] + ": " + keep.size());
                ways = keep;
            }
            for (RawWay w : ways) {
                double[] xy = new double[w.latLon.length];
                for (int i = 0; i + 1 < xy.length; i += 2) {
                    xy[i] = Geo.east(lat0, lon0, w.latLon[i + 1]);
                    xy[i + 1] = Geo.north(lat0, w.latLon[i]);
                }
                out.add(new MapFeature(MapFeature.STREET, null, 0, MapFeature.simplify(xy, tol)));
                if (out.size() > MAX_OVERVIEW) break; // only whole highways left: rare
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** One quick Overpass request (address search); null on failure. Blocking. */
    static String quickQuery(String q) {
        return query(q, 25000);
    }

    /** What the last {@link #query} got from each server (for the screen and the log). */
    static volatile String lastError = "";

    static String query(String q, int readTimeoutMs) {
        StringBuilder err = new StringBuilder();
        java.util.List<String> av = PICKER.available(System.currentTimeMillis());
        if (av.isEmpty()) {
            lastError = Lang.t("серверы заняты", "servers busy");
            android.util.Log.i("NavMap", "overpass: all servers busy, nothing asked");
            return null;
        }
        for (String server : av) {
            String host = server.replaceAll("^https?://([^/]+).*$", "$1");
            long t0 = System.currentTimeMillis();
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(server).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(readTimeoutMs);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.setRequestProperty("User-Agent", "RokidNavBridge/0.5");
                OutputStream os = c.getOutputStream();
                os.write(("data=" + URLEncoder.encode(q, "UTF-8")).getBytes(UTF8));
                os.close();
                int code = c.getResponseCode();
                PICKER.result(server, code, System.currentTimeMillis());
                if (code == 200) {
                    lastError = "";
                    String body = readAll(c.getInputStream());
                    android.util.Log.i("NavMap", "overpass " + host + ": 200, " + body.length() / 1024 + " KB in "
                            + (System.currentTimeMillis() - t0) + " ms");
                    return body;
                }
                String e = host + ": HTTP " + code + Lang.t(" за ", " in ") + (System.currentTimeMillis() - t0) / 1000 + Lang.t(" с", " s");
                android.util.Log.i("NavMap", "overpass " + e);
                err.append(err.length() > 0 ? "; " : "").append(e);
            } catch (IOException ex) {
                // next server
                PICKER.result(server, -1, System.currentTimeMillis());
                String e = host + ": " + (ex instanceof java.net.SocketTimeoutException ? Lang.t("нет ответа", "no answer")
                        : ex instanceof java.net.UnknownHostException ? Lang.t("нет интернета", "no internet") : ex.getClass().getSimpleName())
                        + Lang.t(" за ", " in ") + (System.currentTimeMillis() - t0) / 1000 + Lang.t(" с", " s");
                android.util.Log.i("NavMap", "overpass " + e + " (" + ex + ")");
                err.append(err.length() > 0 ? "; " : "").append(e);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        lastError = err.toString();
        return null;
    }

    static List<RawWay> parse(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        String remark = root.optString("remark", "");
        if (remark.length() > 0) {
            // Overpass answers 200 with a remark when the query timed out or ran out of memory;
            // the elements are then partial or none. Stored, such a tile stayed «desert» for 30
            // days (12-29, around «Шум» in Aktau). Not stored: the cell is missing and retried.
            android.util.Log.i("NavMap", "Overpass remark, answer dropped: " + remark);
            throw new java.io.IOException("Overpass: " + remark);
        }
        JSONArray els = root.getJSONArray("elements");
        List<RawWay> out = new ArrayList<RawWay>();
        for (int i = 0; i < els.length(); i++) {
            JSONObject e = els.getJSONObject(i);
            if (!"way".equals(e.optString("type"))) continue;
            JSONArray geom = e.optJSONArray("geometry");
            JSONObject tags = e.optJSONObject("tags");
            if (geom == null || tags == null || geom.length() < 2) continue;
            double[] ll = new double[geom.length() * 2];
            for (int j = 0; j < geom.length(); j++) {
                JSONObject p = geom.getJSONObject(j);
                ll[2 * j] = p.getDouble("lat");
                ll[2 * j + 1] = p.getDouble("lon");
            }
            long id = e.optLong("id");
            if (tags.has("building")) {
                int n = ll.length / 2;
                if (n > 3 && ll[0] == ll[2 * n - 2] && ll[1] == ll[2 * n - 1]) {
                    double[] t = new double[ll.length - 2];
                    System.arraycopy(ll, 0, t, 0, t.length);
                    ll = t;
                }
                int h = 0;
                String levels = tags.optString("building:levels", "");
                String height = tags.optString("height", "");
                try {
                    if (height.length() > 0) h = (int) Math.round(Double.parseDouble(height.replace("m", "").trim()));
                    else if (levels.length() > 0) h = (int) Math.round(Double.parseDouble(levels) * 3);
                } catch (NumberFormatException ignored) {
                    // default height on the glasses
                }
                out.add(new RawWay(id, MapFeature.BUILDING, tags.optString("addr:housenumber", null), h, ll));
            } else {
                String hw = tags.optString("highway");
                if ("proposed".equals(hw) || "construction".equals(hw) || "platform".equals(hw)) continue;
                boolean path = "footway".equals(hw) || "path".equals(hw) || "steps".equals(hw)
                        || "cycleway".equals(hw) || "pedestrian".equals(hw) || "track".equals(hw)
                        || "service".equals(hw) || "corridor".equals(hw);
                RawWay rw = new RawWay(id, path ? MapFeature.PATH : MapFeature.STREET, tags.optString("name", null), 0, ll);
                rw.highway = hw;
                out.add(rw);
            }
        }
        return out;
    }

    /** Stores the ways touching tile (a, b), in meters around the tile centre, with OSM ids. */
    private void writeTile(long a, long b, List<RawWay> ways) {
        double[] box = tileBox(a, b);
        double lat0 = (box[0] + box[2]) / 2;
        double lon0 = (box[1] + box[3]) / 2;
        File f = tileFile(tileId(a, b));
        File tmp = new File(f.getPath() + ".tmp");
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
            for (RawWay rw : ways) {
                if (rw.maxLat < box[0] || rw.minLat > box[2] || rw.maxLon < box[1] || rw.minLon > box[3]) continue;
                double[] xy = new double[rw.latLon.length];
                for (int i = 0; i + 1 < xy.length; i += 2) {
                    xy[i] = Geo.east(lat0, lon0, rw.latLon[i + 1]);
                    xy[i + 1] = Geo.north(lat0, rw.latLon[i]);
                }
                double tol = rw.kind == MapFeature.BUILDING ? 0.8 : 1.5;
                MapFeature mf = new MapFeature(rw.kind, rw.label, rw.height, MapFeature.simplify(xy, tol));
                w.write(mf.toMessage().put("w", Long.toString(rw.id)).encode());
                w.write('\n');
            }
            w.close();
            w = null;
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (IOException ignored) {
            tmp.delete();
        } finally {
            if (w != null) {
                try {
                    w.close();
                } catch (IOException ignored) {
                    // failed write
                }
            }
        }
    }

    /** Appends a tile's features shifted by (ox, oy) meters, skipping OSM ids already seen. */
    private static void readTile(File f, Set<Long> seen, List<MapFeature> out, int ox, int oy) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), UTF8));
            String line;
            while ((line = r.readLine()) != null) {
                NavMessage m = NavMessage.decode(line);
                if (m == null) continue;
                String w = m.get("w");
                if (w != null) {
                    try {
                        if (!seen.add(Long.parseLong(w))) continue;
                    } catch (NumberFormatException ignored) {
                        // keep it
                    }
                }
                MapFeature mf = MapFeature.fromMessage(m);
                if (mf == null) continue;
                int[] xy = mf.xy;
                for (int i = 0; i + 1 < xy.length; i += 2) {
                    xy[i] += ox;
                    xy[i + 1] += oy;
                }
                out.add(mf);
            }
        } catch (IOException ignored) {
            // partial tile is fine
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (IOException ignored) {
                    // read done
                }
            }
        }
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new String(bos.toByteArray(), UTF8);
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            // cancelled
        }
    }
}
