package kz.rokid.navbridge;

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
import java.util.List;
import java.util.Locale;

import kz.rokid.navshared.Geo;
import kz.rokid.navshared.MapFeature;
import kz.rokid.navshared.NavMessage;

/**
 * Downloads streets and building outlines from OpenStreetMap (Overpass API) around the phone,
 * in square cells of {@link #CELL_M} meters, and caches each cell on disk. A region sent to the
 * glasses is the cell the phone is in plus a margin, so the map reaches ~{@link #RADIUS_M} m.
 */
final class MapFetcher {

    static final double CELL_M = 400;
    static final double RADIUS_M = 600;

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String[] SERVERS = {
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
    };

    /** A downloaded region: origin and features in local meters around it. */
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

    private final File dir;
    volatile String status = "—";

    MapFetcher(Context context) {
        dir = new File(context.getFilesDir(), "map");
        dir.mkdirs();
    }

    /** Cell id for a position; the region centre is the cell centre. */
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

    /** Returns the region for the cell, from cache or the network; null on failure. Blocking. */
    Region load(String id) {
        double[] c = cellCenter(id);
        File f = new File(dir, "cell_" + id + ".txt");
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000) {
            List<MapFeature> cached = readCache(f);
            if (cached != null) {
                status = "из памяти: " + cached.size() + " объектов";
                return new Region(id, c[0], c[1], cached);
            }
        }
        status = "загружаю карту OSM…";
        String json = download(c[0], c[1]);
        if (json == null) return null;
        List<MapFeature> features;
        try {
            features = parse(json, c[0], c[1]);
        } catch (Exception e) {
            status = "ошибка разбора карты";
            return null;
        }
        writeCache(f, features);
        status = "загружено: " + features.size() + " объектов";
        return new Region(id, c[0], c[1], features);
    }

    private String download(double lat, double lon) {
        double dLat = RADIUS_M / Geo.M_PER_DEG_LAT;
        double dLon = RADIUS_M / (Geo.M_PER_DEG_LAT * Math.cos(Math.toRadians(lat)));
        String bbox = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", lat - dLat, lon - dLon, lat + dLat, lon + dLon);
        String query = "[out:json][timeout:40];("
                + "way[\"highway\"](" + bbox + ");"
                + "way[\"building\"](" + bbox + ");"
                + ");out tags geom;";
        for (String server : SERVERS) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(server).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.setRequestProperty("User-Agent", "RokidNavBridge/0.2");
                OutputStream os = c.getOutputStream();
                os.write(("data=" + URLEncoder.encode(query, "UTF-8")).getBytes(UTF8));
                os.close();
                if (c.getResponseCode() != 200) {
                    status = "сервер карты ответил " + c.getResponseCode();
                    continue;
                }
                return readAll(c.getInputStream());
            } catch (IOException e) {
                status = "нет интернета для карты";
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return null;
    }

    static List<MapFeature> parse(String json, double lat0, double lon0) throws Exception {
        JSONArray els = new JSONObject(json).getJSONArray("elements");
        List<MapFeature> out = new ArrayList<MapFeature>();
        for (int i = 0; i < els.length(); i++) {
            JSONObject e = els.getJSONObject(i);
            if (!"way".equals(e.optString("type"))) continue;
            JSONArray geom = e.optJSONArray("geometry");
            JSONObject tags = e.optJSONObject("tags");
            if (geom == null || tags == null || geom.length() < 2) continue;
            double[] xy = new double[geom.length() * 2];
            for (int j = 0; j < geom.length(); j++) {
                JSONObject p = geom.getJSONObject(j);
                xy[2 * j] = Geo.east(lat0, lon0, p.getDouble("lon"));
                xy[2 * j + 1] = Geo.north(lat0, p.getDouble("lat"));
            }
            if (tags.has("building")) {
                int n = xy.length / 2;
                if (n > 3 && xy[0] == xy[2 * n - 2] && xy[1] == xy[2 * n - 1]) {
                    double[] t = new double[xy.length - 2];
                    System.arraycopy(xy, 0, t, 0, t.length);
                    xy = t;
                }
                int h = 0;
                String levels = tags.optString("building:levels", "");
                String height = tags.optString("height", "");
                try {
                    if (height.length() > 0) h = (int) Math.round(Double.parseDouble(height.replace("m", "").trim()));
                    else if (levels.length() > 0) h = (int) Math.round(Double.parseDouble(levels) * 3);
                } catch (NumberFormatException ignored) {
                    // keep 0 = default height on the glasses
                }
                String num = tags.optString("addr:housenumber", null);
                out.add(new MapFeature(MapFeature.BUILDING, num, h, MapFeature.simplify(xy, 0.8)));
            } else {
                String hw = tags.optString("highway");
                if ("proposed".equals(hw) || "construction".equals(hw) || "platform".equals(hw)) continue;
                boolean path = "footway".equals(hw) || "path".equals(hw) || "steps".equals(hw)
                        || "cycleway".equals(hw) || "pedestrian".equals(hw) || "track".equals(hw)
                        || "service".equals(hw) || "corridor".equals(hw);
                String name = tags.optString("name", null);
                out.add(new MapFeature(path ? MapFeature.PATH : MapFeature.STREET, name, 0, MapFeature.simplify(xy, 1.5)));
            }
        }
        return out;
    }

    private static List<MapFeature> readCache(File f) {
        List<MapFeature> out = new ArrayList<MapFeature>();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), UTF8));
            String line;
            while ((line = r.readLine()) != null) {
                NavMessage m = NavMessage.decode(line);
                if (m == null) continue;
                MapFeature mf = MapFeature.fromMessage(m);
                if (mf != null) out.add(mf);
            }
            return out;
        } catch (IOException e) {
            return null;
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

    private static void writeCache(File f, List<MapFeature> features) {
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(f), UTF8);
            for (MapFeature mf : features) {
                w.write(mf.toMessage().encode());
                w.write('\n');
            }
        } catch (IOException ignored) {
            // cache is optional
        } finally {
            if (w != null) {
                try {
                    w.close();
                } catch (IOException ignored) {
                    // written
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
}
