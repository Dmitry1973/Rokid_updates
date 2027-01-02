package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Downloads a saved offline area: a square of ±radius around a point (the phone or a city
 * found by name through Nominatim), in blocks of MapFetcher.BLOCK² tiles, one request at a
 * time. Tiles already on disk are skipped, so an interrupted download resumes.
 */
final class AreaDownloader {

    static volatile String status = "";
    static volatile boolean busy;
    private static volatile boolean cancel;

    static void cancel() {
        cancel = true;
    }

    /** Nominatim search: returns {lat, lon} and the display name in name[0], or null. Blocking. */
    static double[] geocode(String query, String[] name) {
        HttpURLConnection c = null;
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&accept-language=ru&q="
                    + URLEncoder.encode(query, "UTF-8");
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.3");
            if (c.getResponseCode() != 200) return null;
            JSONArray arr = new JSONArray(MapFetcher.readAll(c.getInputStream()));
            if (arr.length() == 0) return null;
            JSONObject o = arr.getJSONObject(0);
            String dn = o.optString("display_name", query);
            int comma = dn.indexOf(',');
            name[0] = comma > 0 ? dn.substring(0, comma) : dn;
            return new double[] {o.getDouble("lat"), o.getDouble("lon")};
        } catch (IOException e) {
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Number of tiles in an area; used for the size hint before downloading. */
    static int tileCount(double lat, double lon, int radiusKm) {
        return MapFetcher.tilesAround(lat, lon, radiusKm * 1000.0).size();
    }

    /** Runs the download on the calling thread. */
    static void run(MapFetcher fetcher, AreaStore store, String existingId, String name, double lat, double lon,
                    int radiusKm) {
        busy = true;
        cancel = false;
        List<long[]> tiles = MapFetcher.tilesAround(lat, lon, radiusKm * 1000.0);
        List<String> ids = new ArrayList<String>();
        for (long[] t : tiles) ids.add(MapFetcher.tileId(t[0], t[1]));
        String areaId = existingId != null ? existingId : Long.toString(System.currentTimeMillis());
        long created = System.currentTimeMillis();
        // register first (incomplete) so its tiles are pinned while downloading
        store.put(new AreaStore.Area(areaId, name, lat, lon, radiusKm, created, ids, false));

        // group missing tiles into BLOCK×BLOCK requests; failed blocks are retried by themselves
        // with growing pauses until the area is complete or the user stops it
        int total = ids.size();
        Set<String> want = new HashSet<String>(ids);
        long[] pauses = {60000, 120000, 300000, 600000, 900000};
        int round = 0;
        int missing = total;
        while (!cancel) {
            Set<String> done = new HashSet<String>();
            missing = 0;
            for (String id : ids) if (!fetcher.hasTile(id)) missing++;
            if (missing == 0) break;
            int failed = 0;
            for (long[] t : tiles) {
                if (cancel) break;
                String id = MapFetcher.tileId(t[0], t[1]);
                if (done.contains(id) || fetcher.hasTile(id)) continue;
                long a = t[0];
                long b = t[1];
                status = "«" + name + "»: " + (total - missing) + Lang.t(" из ", " of ") + total + Lang.t(" км², не хватает ", " km², missing ") + missing
                        + (round > 0 ? Lang.t(" (докачка, попытка ", " (resuming, try ") + (round + 1) + ")" : "") + "…";
                boolean got = fetcher.downloadTiles(a, b, MapFetcher.BLOCK, null);
                for (long i = a; i < a + MapFetcher.BLOCK; i++) {
                    for (long j = b; j < b + MapFetcher.BLOCK; j++) {
                        String bid = MapFetcher.tileId(i, j);
                        if (want.contains(bid) && done.add(bid)) {
                            if (got) missing--;
                            else failed++;
                        }
                    }
                }
                MapFetcher.sleep(1500); // be gentle with the public Overpass servers
            }
            if (cancel || failed == 0) continue; // re-count at the top
            long pause = pauses[Math.min(round, pauses.length - 1)];
            round++;
            String err = MapFetcher.lastError.length() > 0 ? MapFetcher.lastError : Lang.t("серверы не ответили", "servers didn't answer");
            android.util.Log.i("NavMap", "area " + name + ": " + failed + " km² missing after round " + round + " (" + err + "), retry in " + pause / 1000 + " s");
            for (long w = 0; w < pause && !cancel; w += 5000) {
                status = "«" + name + Lang.t("»: есть ", "»: have ") + (total - failed) + Lang.t(" из ", " of ") + total + Lang.t(" км², не хватает ", " km², missing ") + failed
                        + ". " + err + Lang.t(". Повторю сам через ", ". Will retry in ") + Math.max(1, (pause - w + 59999) / 60000) + Lang.t(" мин", " min");
                MapFetcher.sleep(5000);
            }
        }
        boolean complete = !cancel && missing == 0;
        store.put(new AreaStore.Area(areaId, name, lat, lon, radiusKm, created, ids, complete));
        if (complete) status = "«" + name + Lang.t("» сохранён: ", "» saved: ") + total + Lang.t(" км²", " km²");
        else status = "«" + name + Lang.t("»: остановлено, есть ", "»: stopped, have ") + (total - missing) + Lang.t(" из ", " of ") + total + Lang.t(" км² (можно докачать)", " km² (can resume)");
        busy = false;
    }
}
