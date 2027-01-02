package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * The offline map of all Baku shipped in the APK (res/raw/baku_map): the twelve raions of the
 * city from the Geofabrik Azerbaijan extract of 2026-12-27 (© OpenStreetMap contributors,
 * ODbL), cut into the bridge's own 1 km tiles. On first start it is unpacked into files/tiles
 * and registered as a saved area; no internet is needed. Once the user deletes it, it stays
 * deleted (until a newer pack ships).
 */
final class BakuMap {

    static final String AREA_ID = "baku-osm";
    static final String NAME = "Баку (весь город)";

    /** The built-in area's name on the screen (the stored name stays Russian). */
    static String shownName() {
        return Lang.t(NAME, "Baku (whole city)");
    }
    static final String DATE = "27.12.2026";
    static String credit() {
        return Lang.t("встроена, данные OSM от ", "built in, OSM data of ") + DATE + Lang.t(", © участники OpenStreetMap, ODbL", ", © OpenStreetMap contributors, ODbL");
    }
    /** Raise when a new pack ships. */
    private static final int PACK = 1;
    private static final String TAG = "NavMap";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    static volatile String status = "";
    private static boolean running;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("bakuMap", Context.MODE_PRIVATE);
    }

    /** Called by AreaStore when the area is deleted. */
    static void markDeleted(Context c) {
        prefs(c).edit().putInt("deleted", PACK).apply();
    }

    /** Unpacks the shipped map once, in the background. */
    static void installAsync(final Context context) {
        final Context c = context.getApplicationContext();
        SharedPreferences p = prefs(c);
        if (p.getInt("installed", 0) >= PACK || p.getInt("deleted", 0) >= PACK) return;
        synchronized (BakuMap.class) {
            if (running) return;
            running = true;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    install(c);
                } finally {
                    synchronized (BakuMap.class) {
                        running = false;
                    }
                }
            }
        }, "baku-map").start();
    }

    private static void install(Context c) {
        long t0 = System.currentTimeMillis();
        AreaStore store = AreaStore.get(c);
        File dir = new File(c.getFilesDir(), "tiles");
        dir.mkdirs();
        List<String> ids = new ArrayList<String>();
        BufferedReader r = null;
        Writer w = null;
        File tmp = null;
        File target = null;
        try {
            // pass 1: tile ids, so the area is pinned before any tile is written
            r = open(c);
            String line;
            while ((line = r.readLine()) != null) if (line.startsWith("#T ")) ids.add(line.substring(3).trim());
            r.close();
            long created = System.currentTimeMillis();
            AreaStore.Area area = new AreaStore.Area(AREA_ID, NAME, 40.4093, 49.8671, 0, created, ids, false);
            store.put(area);
            // pass 2: tiles
            r = open(c);
            int n = 0;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#T ")) {
                    if (w != null) {
                        w.close();
                        w = null;
                        finish(tmp, target);
                    }
                    String id = line.substring(3).trim();
                    target = new File(dir, "t_" + id + ".txt");
                    tmp = new File(dir, "t_" + id + ".txt.tmp");
                    w = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
                    if (++n % 200 == 0) status = Lang.t("карта Баку: распаковка ", "Baku map: unpacking ") + n + Lang.t(" из ", " of ") + ids.size() + Lang.t(" км²…", " km²…");
                } else if (w != null) {
                    w.write(line);
                    w.write('\n');
                }
            }
            if (w != null) {
                w.close();
                w = null;
                finish(tmp, target);
            }
            store.put(new AreaStore.Area(AREA_ID, NAME, 40.4093, 49.8671, 0, created, ids, true));
            prefs(c).edit().putInt("installed", PACK).apply();
            status = "";
            Log.i(TAG, "Baku map installed: " + ids.size() + " tiles in " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            status = Lang.t("карта Баку не распаковалась: ", "Baku map not unpacked: ") + e.getClass().getSimpleName() + Lang.t(" (повторю при следующем запуске)", " (will retry at next start)");
            Log.i(TAG, "Baku map: " + e);
        } finally {
            try {
                if (r != null) r.close();
                if (w != null) w.close();
            } catch (Exception ignored) {
                // closing
            }
        }
    }

    private static void finish(File tmp, File target) {
        if (!tmp.renameTo(target)) {
            target.delete();
            tmp.renameTo(target);
        }
    }

    private static BufferedReader open(Context c) throws java.io.IOException {
        InputStream in = new BufferedInputStream(c.getResources().openRawResource(R.raw.baku_map), 65536);
        in.mark(4);
        int b0 = in.read();
        int b1 = in.read();
        in.reset();
        if (b0 == 0x1f && b1 == 0x8b) in = new GZIPInputStream(in, 65536);
        return new BufferedReader(new InputStreamReader(in, UTF8), 65536);
    }
}
