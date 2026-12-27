package kz.rokid.navbridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Route line for the map from the FOSSGIS OSRM servers (OpenStreetMap data). OsmAnd's AIDL
 * API gives turns but no route geometry, so the line is computed separately and may differ
 * from OsmAnd's route at forks. Returns lat/lon pairs.
 */
final class RouteFetcher {

    volatile String status = "—";

    /** Blocking; profile "foot" or "car". Returns {lat0, lon0, lat1, lon1, ...} or null. */
    double[] fetch(String profile, double fromLat, double fromLon, double toLat, double toLon) {
        String host = "car".equals(profile) ? "routed-car" : "routed-foot";
        String url = String.format(Locale.US,
                "https://routing.openstreetmap.de/%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
                host, fromLon, fromLat, toLon, toLat);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.2");
            if (c.getResponseCode() != 200) {
                status = "сервер маршрута ответил " + c.getResponseCode();
                return null;
            }
            JSONObject root = new JSONObject(MapFetcher.readAll(c.getInputStream()));
            JSONArray coords = root.getJSONArray("routes").getJSONObject(0)
                    .getJSONObject("geometry").getJSONArray("coordinates");
            double[] out = new double[coords.length() * 2];
            for (int i = 0; i < coords.length(); i++) {
                JSONArray p = coords.getJSONArray(i);
                out[2 * i] = p.getDouble(1);
                out[2 * i + 1] = p.getDouble(0);
            }
            status = "линия маршрута: " + coords.length() + " точек";
            return out;
        } catch (IOException e) {
            status = "нет интернета для линии маршрута";
            return null;
        } catch (Exception e) {
            status = "ошибка линии маршрута";
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
