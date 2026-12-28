package kz.rokid.navbridge;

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
        status = "обновляю линии Баку…";
        new Thread(new Runnable() {
            @Override
            public void run() {
                Context a = c.getApplicationContext();
                StringBuilder out = new StringBuilder();
                try {
                    String[] keys = {key(BAKU[0][0], BAKU[0][1]), key(BAKU[1][0], BAKU[1][1])};
                    for (int i = 0; i < keys.length; i++) {
                        partInfo = " (часть " + (i + 1) + " из " + keys.length + ")";
                        int n = fetch(a, keys[i]);
                        String part = "Часть " + (i + 1) + ": ";
                        if (n >= 0) {
                            out.append(part).append("обновлено, ").append(n).append(" линий. ");
                        } else {
                            boolean have = new File(dir(a), "transit_" + keys[i] + ".txt.gz").exists() || installBundled(a, keys[i]);
                            out.append(part).append("не скачалось (").append(MapFetcher.lastError.length() > 0
                                    ? MapFetcher.lastError : "нет ответа").append(")").append(have ? ", прежние данные остались. " : ". ");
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

    /** Copies the shipped Baku lines into place if that cell has no file yet. */
    private static synchronized boolean installBundled(Context c, String k) {
        if (!BUNDLED_KEY.equals(k) && !BUNDLED_EAST.equals(k)) return false;
        File f = new File(dir(c), "transit_" + k + ".txt.gz");
        if (f.exists()) return true;
        try {
            java.io.InputStream in = c.getResources().openRawResource(R.raw.transit_baku);
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int r;
            while ((r = in.read(b)) > 0) all.write(b, 0, r);
            in.close();
            byte[] data = all.toByteArray();
            File tmp = new File(dir(c), "transit_" + k + ".tmp");
            // aapt unpacks a .gz raw resource into plain text: store it gzipped again
            boolean gz = data.length > 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b;
            java.io.OutputStream os = gz ? new FileOutputStream(tmp) : new GZIPOutputStream(new FileOutputStream(tmp));
            os.write(data);
            os.close();
            new File(dir(c), "transit_" + k + ".bundled").createNewFile();
            boolean ok = tmp.renameTo(f);
            Log.i(TAG, "bundled Baku lines installed: " + ok);
            return ok;
        } catch (Exception e) {
            Log.i(TAG, "bundled Baku lines: " + e);
            return false;
        }
    }

    /** "данные OSM от …" for the screen. */
    static String dataInfo(Context c) {
        File f = new File(dir(c), "transit_" + BUNDLED_KEY + ".txt.gz");
        if (!f.exists()) return "Линии Баку встроены (данные OSM от " + BUNDLED_DATE + "). © участники OpenStreetMap, ODbL";
        boolean bundled = new File(dir(c), "transit_" + BUNDLED_KEY + ".bundled").exists();
        String date = bundled ? BUNDLED_DATE
                : new java.text.SimpleDateFormat("dd.MM.yyyy", Locale.US).format(new java.util.Date(f.lastModified()));
        return "Линии Баку: данные OSM от " + date + (bundled ? " (встроены)" : "") + ". © участники OpenStreetMap, ODbL";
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
        java.util.HashSet<Long> seen = new java.util.HashSet<Long>();
        int part = 0, failed = 0;
        for (String k : keys) {
            part++;
            partInfo = keys.size() > 1 ? " (часть " + part + " из " + keys.size() + ")" : "";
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
        Long fa = failedAt.get(k);
        if (!f.exists() && !installBundled(c, k) && fa != null && System.currentTimeMillis() - fa < 10 * 60000) {
            return null; // failed a moment ago: don't make every trip wait for the servers again
        }
        if (!f.exists() && !installBundled(c, k) && fetch(c, k) < 0) {
            failedAt.put(k, System.currentTimeMillis());
            String e = MapFetcher.lastError;
            status = "Линии не скачались" + partInfo + ": " + (e.length() > 0 ? e : "нет ответа") + ". Повторите позже, лучше по Wi-Fi";
            return null;
        }
        try {
            GZIPInputStream in = new GZIPInputStream(new FileInputStream(f));
            r = TransitOsm.read(in);
            in.close();
            cache.put(k, r);
            status = "линии транспорта: " + r.size() + ", " + (f.length() / 1024) + " КБ";
            Log.i(TAG, "cell " + k + ": " + r.size() + " lines, " + f.length() + " B");
            return r;
        } catch (Exception e) {
            Log.i(TAG, "cell " + k + ": " + e);
            return null;
        }
    }

    /**
     * Downloads one cell; the file is replaced only after a complete, parsed answer.
     * Returns the number of lines, or -1 (old file untouched).
     */
    private static synchronized int fetch(Context c, String k) {
        String[] ll = k.split("_");
        double s = Double.parseDouble(ll[0]), w = Double.parseDouble(ll[1]);
        status = "скачиваю линии транспорта (~5 МБ)" + partInfo + "…";
        long t0 = System.currentTimeMillis();
        try {
            String json = MapFetcher.query(TransitOsm.query(s - MARGIN, w - MARGIN, s + CELL + MARGIN, w + CELL + MARGIN), 150000);
            if (json == null) {
                Log.i(TAG, "cell " + k + " failed after " + (System.currentTimeMillis() - t0) + " ms: " + MapFetcher.lastError);
                return -1;
            }
            List<TransitRoute> parsed = TransitOsm.parse(json);
            if (parsed.isEmpty()) {
                MapFetcher.lastError = "пустой ответ сервера";
                return -1;
            }
            File tmp = new File(dir(c), "transit_" + k + ".tmp");
            GZIPOutputStream os = new GZIPOutputStream(new FileOutputStream(tmp));
            TransitOsm.write(parsed, os);
            os.close();
            File f = new File(dir(c), "transit_" + k + ".txt.gz");
            if (!tmp.renameTo(f)) return -1;
            new File(dir(c), "transit_" + k + ".bundled").delete();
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
