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

    /** Button «Скачать линии Баку»: loads both cells in the background (no voice trip needed). */
    static void downloadBaku(final Context c) {
        if (busy) return;
        busy = true;
        status = "скачиваю линии Баку…";
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<TransitRoute> r = around(c.getApplicationContext(), BAKU[0][0], BAKU[0][1], BAKU[1][0], BAKU[1][1]);
                    status = r == null ? "Ошибка: линии не скачались. Нет интернета или сервер OSM не ответил за 2,5 мин. Повторите позже, лучше по Wi-Fi."
                            : "Линии Баку скачаны: " + r.size() + " линий, " + (bytes(c) + 1023) / 1024 + " КБ на телефоне";
                } finally {
                    busy = false;
                }
            }
        }, "transit-baku").start();
    }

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
        java.util.HashSet<Long> seen = new java.util.HashSet<Long>();
        int part = 0;
        for (String k : keys) {
            part++;
            partInfo = keys.size() > 1 ? " (часть " + part + " из " + keys.size() + ")" : "";
            List<TransitRoute> r = cell(c, k);
            if (r == null) return null;
            for (TransitRoute t : r) if (t.id == 0 || seen.add(t.id)) all.add(t); // a line in both cells once
        }
        return all;
    }

    /** Cells overlap by this much, so a stop just over the edge (GYD at 50.05°) is in both. */
    private static final double MARGIN = 0.1;

    private static synchronized List<TransitRoute> cell(Context c, String k) {
        List<TransitRoute> r = cache.get(k);
        if (r != null) return r;
        File f = new File(dir(c), "transit_" + k + ".txt.gz");
        try {
            if (!f.exists()) {
                String[] ll = k.split("_");
                double s = Double.parseDouble(ll[0]), w = Double.parseDouble(ll[1]);
                status = "скачиваю линии транспорта (~5 МБ)" + partInfo + "…";
                long t0 = System.currentTimeMillis();
                String json = MapFetcher.query(TransitOsm.query(s - MARGIN, w - MARGIN, s + CELL + MARGIN, w + CELL + MARGIN), 150000);
                if (json == null) {
                    status = "линии транспорта: нет сети";
                    return null;
                }
                List<TransitRoute> parsed = TransitOsm.parse(json);
                Log.i(TAG, "overpass cell " + k + ": " + json.length() + " B in " + (System.currentTimeMillis() - t0)
                        + " ms, " + parsed.size() + " lines");
                File tmp = new File(dir(c), "transit_" + k + ".tmp");
                GZIPOutputStream os = new GZIPOutputStream(new FileOutputStream(tmp));
                TransitOsm.write(parsed, os);
                os.close();
                if (!tmp.renameTo(f)) throw new java.io.IOException("rename");
            }
            GZIPInputStream in = new GZIPInputStream(new FileInputStream(f));
            r = TransitOsm.read(in);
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
}
