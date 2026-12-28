package kz.rokid.navbridge;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import kz.rokid.navshared.Geo;
import kz.rokid.navshared.TransitRoute;

/**
 * Public transport lines of an area from OSM (route relations with their stops/platforms in
 * order), downloaded once per area and kept on the phone only (files/transit, a few hundred KB
 * for Baku). No timetables exist; OSM "interval" is kept when present (shown as approximate).
 */
final class TransitData {

    private static final String TAG = "NavTransit";
    /** Areas are 0.5° cells (about 55 × 42 km at Baku): one file each. */
    private static final double CELL = 0.5;
    static volatile String status = "";

    private TransitData() {
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "transit");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static long bytes(Context c) {
        long b = 0;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) b += f.length();
        return b;
    }

    static void deleteAll(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) f.delete();
        cache.clear();
        status = "данные транспорта удалены";
    }

    private static final Map<String, List<TransitRoute>> cache = new HashMap<String, List<TransitRoute>>();

    private static String key(double lat, double lon) {
        return String.format(Locale.US, "%.1f_%.1f", Math.floor(lat / CELL) * CELL, Math.floor(lon / CELL) * CELL);
    }

    /** Lines of the cells holding both points (downloads missing cells; blocking). Null if offline. */
    static List<TransitRoute> around(Context c, double sLat, double sLon, double dLat, double dLon) {
        List<TransitRoute> all = new ArrayList<TransitRoute>();
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<String>();
        keys.add(key(sLat, sLon));
        keys.add(key(dLat, dLon));
        for (String k : keys) {
            List<TransitRoute> r = cell(c, k);
            if (r == null) return null;
            all.addAll(r);
        }
        return all;
    }

    private static synchronized List<TransitRoute> cell(Context c, String k) {
        List<TransitRoute> r = cache.get(k);
        if (r != null) return r;
        File f = new File(dir(c), "transit_" + k + ".json");
        try {
            if (!f.exists()) {
                String[] ll = k.split("_");
                double s = Double.parseDouble(ll[0]), w = Double.parseDouble(ll[1]);
                status = "скачиваю линии транспорта…";
                String json = download(s, w, s + CELL, w + CELL);
                if (json == null) {
                    status = "линии транспорта: нет сети";
                    return null;
                }
                FileOutputStream os = new FileOutputStream(f);
                os.write(json.getBytes("UTF-8"));
                os.close();
            }
            FileInputStream in = new FileInputStream(f);
            r = parseCompact(MapFetcher.readAll(in));
            in.close();
            cache.put(k, r);
            status = "линии транспорта: " + r.size() + ", " + (f.length() / 1024) + " КБ";
            Log.i(TAG, "cell " + k + ": " + r.size() + " lines, " + f.length() + " B");
            return r;
        } catch (Exception e) {
            Log.i(TAG, "cell " + k + ": " + e);
            f.delete();
            return null;
        }
    }

    /** Overpass → our compact JSON (routes with ordered stops), or null. */
    private static String download(double s, double w, double n, double e) throws Exception {
        String bb = String.format(Locale.US, "(%.4f,%.4f,%.4f,%.4f)", s, w, n, e);
        String q = "[out:json][timeout:120];"
                + "rel[type=route][route~\"^(bus|trolleybus|tram|subway|light_rail|minibus|share_taxi|train)$\"]" + bb + "->.r;"
                + ".r out body;"
                + "node(r.r);out body qt;"
                + "(way(r.r:\"platform\");way(r.r:\"platform_entry_only\");way(r.r:\"platform_exit_only\"););out center tags qt;";
        long t0 = System.currentTimeMillis();
        String json = MapFetcher.query(q, 150000);
        if (json == null) return null;
        Log.i(TAG, "overpass " + bb + ": " + json.length() + " B in " + (System.currentTimeMillis() - t0) + " ms");
        JSONArray els = new JSONObject(json).getJSONArray("elements");
        Map<Long, double[]> nodes = new HashMap<Long, double[]>();
        Map<Long, double[]> ways = new HashMap<Long, double[]>();
        Map<Long, String> nodeName = new HashMap<Long, String>();
        Map<Long, String> wayName = new HashMap<Long, String>();
        List<JSONObject> rels = new ArrayList<JSONObject>();
        for (int i = 0; i < els.length(); i++) {
            JSONObject o = els.getJSONObject(i);
            String type = o.optString("type");
            JSONObject tags = o.optJSONObject("tags");
            String nm = tags == null ? "" : tags.optString("name:ru", tags.optString("name", ""));
            if ("node".equals(type)) {
                nodes.put(o.getLong("id"), new double[] {o.getDouble("lat"), o.getDouble("lon")});
                if (nm.length() > 0) nodeName.put(o.getLong("id"), nm);
            } else if ("way".equals(type) && o.has("center")) {
                JSONObject cc = o.getJSONObject("center");
                ways.put(o.getLong("id"), new double[] {cc.getDouble("lat"), cc.getDouble("lon")});
                if (nm.length() > 0) wayName.put(o.getLong("id"), nm);
            } else if ("relation".equals(type)) {
                rels.add(o);
            }
        }
        JSONArray out = new JSONArray();
        for (JSONObject rel : rels) {
            JSONObject tags = rel.optJSONObject("tags");
            JSONArray mem = rel.optJSONArray("members");
            if (tags == null || mem == null) continue;
            List<double[]> plat = new ArrayList<double[]>(), stop = new ArrayList<double[]>();
            List<String> platN = new ArrayList<String>(), stopN = new ArrayList<String>();
            for (int i = 0; i < mem.length(); i++) {
                JSONObject m = mem.getJSONObject(i);
                String role = m.optString("role", "");
                long id = m.optLong("ref");
                boolean isNode = "node".equals(m.optString("type"));
                double[] p = isNode ? nodes.get(id) : ways.get(id);
                if (p == null) continue;
                String nm = isNode ? nodeName.get(id) : wayName.get(id);
                if (role.startsWith("platform")) {
                    plat.add(p);
                    platN.add(nm == null ? "" : nm);
                } else if (role.startsWith("stop")) {
                    stop.add(p);
                    stopN.add(nm == null ? "" : nm);
                }
            }
            // platforms stand on the side of the road the vehicle stops at; else stop positions
            List<double[]> pts = plat.size() >= 2 ? plat : stop;
            List<String> names = plat.size() >= 2 ? platN : stopN;
            if (plat.size() >= 2) {
                // a platform without a name takes the name of the stop position at the same place
                for (int i = 0; i < names.size(); i++) {
                    if (names.get(i).length() > 0) continue;
                    for (int j = 0; j < stop.size(); j++) {
                        if (stopN.get(j).length() > 0 && Geo.distance(pts.get(i)[0], pts.get(i)[1], stop.get(j)[0], stop.get(j)[1]) < 60) {
                            names.set(i, stopN.get(j));
                            break;
                        }
                    }
                }
            }
            if (pts.size() < 2) continue;
            JSONArray sa = new JSONArray();
            JSONArray na = new JSONArray();
            double[] prev = null;
            for (int i = 0; i < pts.size(); i++) {
                double[] p = pts.get(i);
                if (prev != null && Geo.distance(prev[0], prev[1], p[0], p[1]) < 15) continue; // stop + platform twice
                sa.put(Math.round(p[0] * 1e5) / 1e5);
                sa.put(Math.round(p[1] * 1e5) / 1e5);
                na.put(names.get(i));
                prev = p;
            }
            if (na.length() < 2) continue;
            String to = tags.optString("to", "");
            if (to.length() == 0 && na.length() > 0) to = na.getString(na.length() - 1);
            JSONObject r = new JSONObject();
            r.put("r", tags.optString("ref", tags.optString("name", "")));
            r.put("m", tags.optString("route"));
            r.put("t", to);
            r.put("i", interval(tags.optString("interval", "")));
            r.put("s", sa);
            r.put("n", na);
            out.put(r);
        }
        Log.i(TAG, "lines kept: " + out.length() + " of " + rels.size());
        return new JSONObject().put("routes", out).toString();
    }

    /** OSM interval "10", "00:10", "10:00" (mm:ss would be rare) → minutes; -1 if unknown. */
    static int interval(String v) {
        try {
            v = v.trim();
            if (v.isEmpty()) return -1;
            if (v.contains(":")) {
                String[] p = v.split(":");
                int h = Integer.parseInt(p[0]), m = Integer.parseInt(p[1]);
                return p.length == 3 || h > 0 ? h * 60 + m : m;
            }
            return Integer.parseInt(v.replaceAll("[^0-9].*$", ""));
        } catch (Exception e) {
            return -1;
        }
    }

    private static List<TransitRoute> parseCompact(String json) throws Exception {
        JSONArray a = new JSONObject(json).getJSONArray("routes");
        List<TransitRoute> out = new ArrayList<TransitRoute>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.getJSONObject(i);
            JSONArray s = r.getJSONArray("s");
            JSONArray n = r.getJSONArray("n");
            double[] st = new double[s.length()];
            for (int j = 0; j < st.length; j++) st[j] = s.getDouble(j);
            String[] nm = new String[n.length()];
            for (int j = 0; j < nm.length; j++) nm[j] = n.optString(j, "");
            out.add(new TransitRoute(r.optString("r"), r.optString("m"), r.optString("t"), r.optInt("i", -1), st, nm));
        }
        return out;
    }
}
