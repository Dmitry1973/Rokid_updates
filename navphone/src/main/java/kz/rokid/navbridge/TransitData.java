package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import kz.rokid.navshared.TransitOsm;
import kz.rokid.navshared.TransitRoute;

/**
 * Public transport lines of an area from OSM (route relations with their stops/platforms in
 * order), downloaded once per area (Baku: ~5 MB from Overpass) and kept on the phone only,
 * compact and gzipped (files/transit). No timetables exist; OSM "interval" is kept when present (shown as approximate).
 */
final class TransitData {

    private static final String TAG = "NavTransit";
    /** Areas are 0.5° cells (about 55 × 42 km at Baku): one file each. */
    private static final double CELL = 0.5;
    static volatile String status = "";
    static volatile boolean busy;
    private static volatile String partInfo = "";

    /** Central Baku and the airport (GYD lies in the next cell). */
    static final double[][] BAKU = {{40.4093, 49.8671}, {40.4675, 50.0467}};
    /** Lines of central Baku shipped in the APK (Overpass 2026-12-28; © OpenStreetMap contributors, ODbL). */
    static final String BUNDLED_KEY = "40.0_49.5";
    /** The airport cell holds the same shipped file (west + east answers merged, de-duplicated by relation id). */
    static final String BUNDLED_EAST = "40.0_50.0";
    static final String BUNDLED_DATE = "28.12.2026";

    /**
     * Button «Обновить линии Баку»: fetches both cells again; a failed part keeps what is there
     * (a good file is replaced only by a good download).
     */
    static void updateBaku(final Context c) {
        if (busy) return;
        busy = true;
        status = Lang.t("обновляю линии Баку…", "updating Baku lines…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                Context a = c.getApplicationContext();
                StringBuilder out = new StringBuilder();
                try {
                    String[] keys = {key(BAKU[0][0], BAKU[0][1]), key(BAKU[1][0], BAKU[1][1])};
                    for (int i = 0; i < keys.length; i++) {
                        partInfo = Lang.t(" (часть ", " (part ") + (i + 1) + Lang.t(" из ", " of ") + keys.length + ")";
                        int n = fetch(a, keys[i]);
                        String part = Lang.t("Часть ", "Part ") + (i + 1) + ": ";
                        if (n >= 0) {
                            out.append(part).append(Lang.t("обновлено, ", "updated, ")).append(n).append(Lang.t(" линий. ", " lines. "));
                        } else {
                            boolean have = isBundled(keys[i]) || okMark(a, keys[i]).exists();
                            out.append(part).append(Lang.t("не скачалось (", "not downloaded (")).append(MapFetcher.lastError.length() > 0
                                    ? MapFetcher.lastError : Lang.t("нет ответа", "no answer")).append(")").append(have ? Lang.t(", прежние данные остались. ", ", old data kept. ") : ". ");
                        }
                    }
                    partInfo = "";
                    status = out.toString().trim();
                } finally {
                    busy = false;
                }
            }
        }, "transit-baku").start();
    }

    /** A point inside the shipped Baku cells. */
    static boolean covered(double lat, double lon) {
        return isBundled(key(lat, lon));
    }

    /**
     * An airport place (its point often lies on the airfield): the nearest shipped stop within
     * 3 km named like a terminal, or null. Cars are routed to it too (the terminal road).
     */
    static double[] terminalStop(Context c, double lat, double lon) {
        if (!covered(lat, lon)) return null;
        List<TransitRoute> b = readBundled(c);
        double best = 3000;
        double[] out = null;
        for (TransitRoute t : b) {
            for (int i = 0; i < t.size(); i++) {
                String n = t.names[i] == null ? "" : t.names[i].toLowerCase(Locale.ROOT);
                if (!n.matches(".*(terminal|терминал|аэропорт|airport|hava liman|aeroport).*")) continue;
                double d = kz.rokid.navshared.Geo.distance(lat, lon, t.lat(i), t.lon(i));
                if (d < best) {
                    best = d;
                    out = new double[] {t.lat(i), t.lon(i)};
                }
            }
        }
        return out;
    }

    static boolean isBundled(String k) {
        return BUNDLED_KEY.equals(k) || BUNDLED_EAST.equals(k);
    }

    private static volatile List<TransitRoute> bundled;
    private static volatile boolean reading;

    /** The lines shipped in the APK (both Baku cells), read once. Never null. */
    private static synchronized List<TransitRoute> readBundled(Context c) {
        if (bundled != null) return bundled;
        try {
            java.io.InputStream in = c.getResources().openRawResource(R.raw.transit_baku);
            byte[] head = new byte[2];
            java.io.BufferedInputStream bin = new java.io.BufferedInputStream(in);
            bin.mark(4);
            int n = bin.read(head);
            bin.reset();
            // aapt may store a .gz raw resource unpacked
            boolean gz = n == 2 && (head[0] & 0xff) == 0x1f && (head[1] & 0xff) == 0x8b;
            java.io.InputStream src = gz ? new GZIPInputStream(bin) : bin;
            List<TransitRoute> b = TransitOsm.read(src);
            src.close();
            attachShapes(c, b);
            bundled = b;
        } catch (Exception e) {
            Log.i(TAG, "bundled lines: " + e);
            bundled = new ArrayList<TransitRoute>();
        }
        Log.i(TAG, "bundled lines: " + bundled.size());
        return bundled;
    }

    private static volatile Map<Long, double[]> shapes;

    /** Street geometry of the shipped lines (OSM way members), by relation id. */
    private static synchronized Map<Long, double[]> shapes(Context c) {
        if (shapes != null) return shapes;
        Map<Long, double[]> m = new HashMap<Long, double[]>();
        try {
            java.io.BufferedInputStream bin = new java.io.BufferedInputStream(c.getResources().openRawResource(R.raw.transit_shapes), 65536);
            bin.mark(4);
            int b0 = bin.read(), b1 = bin.read();
            bin.reset();
            java.io.InputStream in = b0 == 0x1f && b1 == 0x8b ? new GZIPInputStream(bin, 65536) : bin;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab < 0) continue;
                String[] pts = line.substring(tab + 1).split(";");
                double[] ll = new double[pts.length * 2];
                for (int i = 0; i < pts.length; i++) {
                    int k = pts[i].indexOf(',');
                    ll[2 * i] = Double.parseDouble(pts[i].substring(0, k));
                    ll[2 * i + 1] = Double.parseDouble(pts[i].substring(k + 1));
                }
                m.put(Long.parseLong(line.substring(0, tab)), ll);
            }
            r.close();
        } catch (Exception e) {
            Log.i(TAG, "shapes: " + e);
        }
        Log.i(TAG, "line shapes: " + m.size());
        shapes = m;
        return m;
    }

    /** Lines follow their streets where the shipped shapes know them. */
    /**
     * The streets of one line (its way members) from Overpass, for a line without a shipped
     * shape (any city outside the shipped data). Blocking; false if offline or none.
     */
    /**
     * Timetable options from Transitous (one request, 20 s at most); null when it can't be asked
     * or failed, empty when it has no trip with one ride or one change.
     */
    /** Minutes on foot from Transitous's last answer (its direct walk), -1 if none. */
    static volatile int lastWalkMin = -1;

    static java.util.List<kz.rokid.navshared.TransitPlanner.Option> transitous(double sLat, double sLon,
            double dLat, double dLon, String userAgent) {
        long t0 = System.currentTimeMillis();
        lastWalkMin = -1;
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(kz.rokid.navshared.Transitous.url(sLat, sLon, dLat, dLon)).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", userAgent);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code != 200) {
                android.util.Log.i("NavTransit", "transitous: HTTP " + code + " in " + (System.currentTimeMillis() - t0) + " ms");
                return null;
            }
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            String body = new String(bo.toByteArray(), "UTF-8");
            java.util.List<kz.rokid.navshared.TransitPlanner.Option> o = kz.rokid.navshared.Transitous.parse(body, 3);
            lastWalkMin = kz.rokid.navshared.Transitous.walkMinutes(body);
            android.util.Log.i("NavTransit", "transitous: " + o.size() + " options, " + bo.size() / 1024 + " KB in "
                    + (System.currentTimeMillis() - t0) + " ms");
            return o;
        } catch (Exception e) {
            android.util.Log.i("NavTransit", "transitous failed: " + e);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static boolean fetchShape(TransitRoute r) {
        if (r == null || r.id == 0 || r.shape != null && r.hasShape()) return r != null && r.hasShape();
        long t0 = System.currentTimeMillis();
        String json = MapFetcher.quickQuery("[out:json][timeout:25];rel(" + r.id + ");out body;way(r);out geom;");
        if (json == null) return false;
        try {
            org.json.JSONArray els = new org.json.JSONObject(json).getJSONArray("elements");
            Map<Long, double[]> geo = new HashMap<Long, double[]>();
            org.json.JSONArray members = null;
            for (int i = 0; i < els.length(); i++) {
                org.json.JSONObject e = els.getJSONObject(i);
                if ("relation".equals(e.optString("type"))) members = e.optJSONArray("members");
                org.json.JSONArray g = e.optJSONArray("geometry");
                if (!"way".equals(e.optString("type")) || g == null) continue;
                double[] ll = new double[g.length() * 2];
                for (int j = 0; j < g.length(); j++) {
                    ll[2 * j] = g.getJSONObject(j).getDouble("lat");
                    ll[2 * j + 1] = g.getJSONObject(j).getDouble("lon");
                }
                geo.put(e.getLong("id"), ll);
            }
            if (members == null) return false;
            List<double[]> ways = new ArrayList<double[]>();
            for (int i = 0; i < members.length(); i++) {
                org.json.JSONObject m = members.getJSONObject(i);
                String role = m.optString("role", "");
                if (!"way".equals(m.optString("type")) || role.startsWith("platform") || role.equals("stop")) continue;
                double[] w = geo.get(m.getLong("ref"));
                if (w != null) ways.add(w);
            }
            r.shape = kz.rokid.navshared.RouteShape.chain(ways);
            boolean ok = r.hasShape();
            Log.i(TAG, "shape of line " + r.id + ": " + ways.size() + " ways, " + (ok ? "stops placed" : "unusable")
                    + ", " + (System.currentTimeMillis() - t0) + " ms");
            if (!ok) r.shape = null;
            return ok;
        } catch (Exception e) {
            Log.i(TAG, "shape of line " + r.id + ": " + e);
            return false;
        }
    }

    private static void attachShapes(Context c, List<TransitRoute> rs) {
        Map<Long, double[]> m = shapes(c);
        for (TransitRoute t : rs) if (t.shape == null && t.id != 0) t.shape = m.get(t.id);
    }

    /** Marks a cell file written by a complete download of 0.6.5 or later (older files are ignored). */
    private static File okMark(Context c, String k) {
        return new File(dir(c), "transit_" + k + ".ok");
    }

    /** "данные OSM от …" for the screen. */
    static String dataInfo(Context c) {
        if (bundled == null && !reading) {
            reading = true;
            final Context a = c.getApplicationContext();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    readBundled(a);
                }
            }, "transit-bundled").start();
        }
        File ok = okMark(c, BUNDLED_KEY);
        String upd = ok.exists() ? Lang.t(", обновлены ", ", updated ") + new java.text.SimpleDateFormat("dd.MM.yyyy", Locale.US)
                .format(new java.util.Date(ok.lastModified())) : "";
        if (bundled == null) return Lang.t("Линии Баку: проверяю встроенные данные…", "Baku lines: checking built-in data…");
        if (bundled.isEmpty()) return Lang.t("Встроенные линии Баку не прочитались. Остались только скачанные", "Built-in Baku lines unreadable. Only downloaded ones remain");
        return Lang.t("Линии Баку встроены: ", "Built-in Baku lines: ") + bundled.size() + Lang.t(" (данные OSM от ", " (OSM data of ") + BUNDLED_DATE + upd + Lang.t("). © участники OpenStreetMap, ODbL", "). © OpenStreetMap contributors, ODbL");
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
        status = Lang.t("скачанные обновления удалены, встроенные линии Баку остались", "downloaded updates deleted, built-in Baku lines kept");
    }

    private static final Map<String, List<TransitRoute>> cache = new HashMap<String, List<TransitRoute>>();

    private static String key(double lat, double lon) {
        return String.format(Locale.US, "%.1f_%.1f", Math.floor(lat / CELL) * CELL, Math.floor(lon / CELL) * CELL);
    }

    /** Lines of the cells holding both points (downloads missing cells; blocking). Null if offline. */
    static List<TransitRoute> around(Context c, double sLat, double sLon, double dLat, double dLon) {
        if (!isBundled(key(sLat, sLon)) && !isBundled(key(dLat, dLon))) {
            // any other city: only the lines that stop near the start or the destination (Istanbul's
            // whole 0.5° cell was 226 lines, 13.5 MB), cached on the phone for offline use
            return nearPoints(c, sLat, sLon, dLat, dLon);
        }
        List<TransitRoute> all = new ArrayList<TransitRoute>();
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<String>();
        keys.add(key(sLat, sLon));
        keys.add(key(dLat, dLon));
        java.util.HashSet<Long> seen = new java.util.HashSet<Long>();
        int part = 0, failed = 0;
        for (String k : keys) {
            part++;
            partInfo = keys.size() > 1 ? Lang.t(" (часть ", " (part ") + part + Lang.t(" из ", " of ") + keys.size() + ")" : "";
            List<TransitRoute> r = cell(c, k);
            if (r == null) {
                failed++;
                continue; // the other cell may hold the lines (central Baku is shipped with the app)
            }
            for (TransitRoute t : r) if (t.id == 0 || seen.add(t.id)) all.add(t); // a line in both cells once
        }
        if (failed == keys.size()) return null;
        if (failed > 0) Log.i(TAG, failed + " of " + keys.size() + " cells missing, planning with the rest");
        return all;
    }

    /** Cells overlap by this much, so a stop just over the edge (GYD at 50.05°) is in both. */
    private static final double MARGIN = 0.1;

    private static final Map<String, Long> failedAt = new HashMap<String, Long>();

    private static synchronized List<TransitRoute> cell(Context c, String k) {
        List<TransitRoute> r = cache.get(k);
        if (r != null) return r;
        File f = new File(dir(c), "transit_" + k + ".txt.gz");
        boolean have = f.exists() && okMark(c, k).exists();
        if (f.exists() && !have && isBundled(k) && !readBundled(c).isEmpty() && f.delete()) {
            // only once the shipped lines were read: until then the old file is all he has
            Log.i(TAG, "old cell file " + k + " dropped (before 0.6.5, maybe partial)");
        }
        if (isBundled(k)) {
            // the shipped lines are the base; a complete newer download adds lines or replaces them by id
            List<TransitRoute> base = readBundled(c);
            if (base.isEmpty() && f.exists() && !have) {
                List<TransitRoute> old = readFile(f); // the shipped data failed: the old file still helps
                if (old != null) {
                    cache.put(k, old);
                    return old;
                }
            }
            if (!have) {
                cache.put(k, base);
                status = Lang.t("линии транспорта (встроены): ", "transit lines (built-in): ") + base.size();
                return base;
            }
            List<TransitRoute> got = readFile(f);
            if (got == null) return base;
            attachShapes(c, got);
            java.util.LinkedHashMap<Long, TransitRoute> m = new java.util.LinkedHashMap<Long, TransitRoute>();
            List<TransitRoute> noId = new ArrayList<TransitRoute>();
            for (TransitRoute t : base) if (t.id != 0) m.put(t.id, t); else noId.add(t);
            for (TransitRoute t : got) if (t.id != 0) m.put(t.id, t); else noId.add(t);
            r = new ArrayList<TransitRoute>(m.values());
            r.addAll(noId);
            cache.put(k, r);
            status = Lang.t("линии транспорта: ", "transit lines: ") + r.size() + Lang.t(" (встроенные + обновление)", " (built-in + update)");
            return r;
        }
        Long fa = failedAt.get(k);
        if (!have && fa != null && System.currentTimeMillis() - fa < 10 * 60000) {
            return null; // failed a moment ago: don't make every trip wait for the servers again
        }
        if (!have && fetch(c, k) < 0) {
            failedAt.put(k, System.currentTimeMillis());
            String e = MapFetcher.lastError;
            status = Lang.t("Линии не скачались", "Lines not downloaded") + partInfo + ": " + (e.length() > 0 ? e : Lang.t("нет ответа", "no answer")) + ". Повторите позже, лучше по Wi-Fi";
            return null;
        }
        r = readFile(f);
        if (r != null) {
            cache.put(k, r);
            status = Lang.t("линии транспорта: ", "transit lines: ") + r.size() + ", " + (f.length() / 1024) + Lang.t(" КБ", " KB");
        }
        return r;
    }

    private static List<TransitRoute> readFile(File f) {
        try {
            GZIPInputStream in = new GZIPInputStream(new FileInputStream(f));
            List<TransitRoute> r = TransitOsm.read(in);
            in.close();
            Log.i(TAG, f.getName() + ": " + r.size() + " lines, " + f.length() + " B");
            return r;
        } catch (Exception e) {
            Log.i(TAG, f.getName() + ": " + e);
            return null;
        }
    }

    /**
     * Downloads one cell; the file is replaced only after a complete, parsed answer.
     * Returns the number of lines, or -1 (old file untouched).
     */
    /** Walk radius around each end for the lines of a trip outside the shipped data. */
    static final int NEAR_M = 800;

    static String nearQuery(double sLat, double sLon, double dLat, double dLon) {
        String a = String.format(Locale.US, "(around:%d,%.5f,%.5f)", NEAR_M, sLat, sLon);
        String b = String.format(Locale.US, "(around:%d,%.5f,%.5f)", NEAR_M, dLat, dLon);
        String rt = "[type=route][route~\"^(bus|trolleybus|tram|subway|light_rail|minibus|share_taxi|train)$\"]";
        return "[out:json][timeout:90];"
                + "(node" + a + "[public_transport];way" + a + "[public_transport=platform];"
                + "node" + b + "[public_transport];way" + b + "[public_transport=platform];)->.p;"
                + "(rel(bn.p)" + rt + ";rel(bw.p)" + rt + ";)->.r;"
                + ".r out body;"
                + "node(r.r);out body qt;"
                + "(way(r.r:\"platform\");way(r.r:\"platform_entry_only\");way(r.r:\"platform_exit_only\"););out center tags qt;";
    }

    private static List<TransitRoute> nearPoints(Context c, double sLat, double sLon, double dLat, double dLon) {
        String k = String.format(Locale.US, "p%.3f_%.3f_%.3f_%.3f", sLat, sLon, dLat, dLon);
        List<TransitRoute> r = cache.get(k);
        if (r != null) return r;
        File f = new File(dir(c), "transit_" + k + ".txt.gz");
        if (f.exists()) {
            r = readFile(f);
            if (r != null) {
                cache.put(k, r);
                return r;
            }
        }
        long t0 = System.currentTimeMillis();
        status = Lang.t("скачиваю линии у начала и конца…", "downloading lines near the start and end…");
        try {
            String json = MapFetcher.query(nearQuery(sLat, sLon, dLat, dLon), 100000);
            if (json == null) {
                status = Lang.t("Линии не скачались: ", "Lines not downloaded: ") + MapFetcher.lastError;
                return null;
            }
            List<TransitRoute> parsed = TransitOsm.parse(json);
            GZIPOutputStream os = new GZIPOutputStream(new FileOutputStream(f));
            TransitOsm.write(parsed, os);
            os.close();
            Log.i(TAG, "lines near both ends: " + parsed.size() + ", " + json.length() / 1024 + " KB in "
                    + (System.currentTimeMillis() - t0) + " ms");
            cache.put(k, parsed);
            status = Lang.t("линии транспорта: ", "transit lines: ") + parsed.size();
            return parsed;
        } catch (Exception e) {
            Log.i(TAG, "lines near both ends: " + e);
            return null;
        }
    }

    private static synchronized int fetch(Context c, String k) {
        String[] ll = k.split("_");
        double s = Double.parseDouble(ll[0]), w = Double.parseDouble(ll[1]);
        status = Lang.t("скачиваю линии транспорта (~5 МБ)", "downloading transit lines (~5 MB)") + partInfo + "…";
        long t0 = System.currentTimeMillis();
        try {
            String json = MapFetcher.query(TransitOsm.query(s - MARGIN, w - MARGIN, s + CELL + MARGIN, w + CELL + MARGIN), 150000);
            if (json == null) {
                Log.i(TAG, "cell " + k + " failed after " + (System.currentTimeMillis() - t0) + " ms: " + MapFetcher.lastError);
                return -1;
            }
            List<TransitRoute> parsed = TransitOsm.parse(json);
            if (parsed.isEmpty()) {
                MapFetcher.lastError = Lang.t("пустой ответ сервера", "empty server answer");
                return -1;
            }
            File tmp = new File(dir(c), "transit_" + k + ".tmp");
            GZIPOutputStream os = new GZIPOutputStream(new FileOutputStream(tmp));
            TransitOsm.write(parsed, os);
            os.close();
            File f = new File(dir(c), "transit_" + k + ".txt.gz");
            if (!tmp.renameTo(f)) return -1;
            okMark(c, k).delete();
            okMark(c, k).createNewFile();
            cache.remove(k);
            Log.i(TAG, "overpass cell " + k + ": " + json.length() + " B in " + (System.currentTimeMillis() - t0)
                    + " ms, " + parsed.size() + " lines");
            return parsed.size();
        } catch (Exception e) {
            MapFetcher.lastError = e.getClass().getSimpleName();
            Log.i(TAG, "cell " + k + ": " + e);
            return -1;
        }
    }
}
