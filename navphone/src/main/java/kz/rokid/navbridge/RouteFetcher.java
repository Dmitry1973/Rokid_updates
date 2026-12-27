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

    /** Length in meters of the last route returned. */
    volatile double lastLength;
    /** Duration in seconds of the last route returned. */
    volatile double lastDuration;

    /**
     * Blocking; profile "foot" or "car". Returns {lat0, lon0, lat1, lon1, ...} or null.
     * With wantLength > 0 (OsmAnd's distance left) the alternative closest to it is taken.
     */
    double[] fetch(String profile, double fromLat, double fromLon, double toLat, double toLon, int wantLength) {
        return fetch(profile, fromLat, fromLon, toLat, toLon, wantLength, -1, 0, -1, 0);
    }

    /**
     * As above; with OsmAnd's next turn (distance, side -1/1) the alternative whose first turn
     * matches it wins, then the one closest in length. Every alternative is logged.
     */
    double[] fetch(String profile, double fromLat, double fromLon, double toLat, double toLon, int wantLength,
                   int turnDist, int turnSide, int turn2Dist, int turn2Side) {
        String host = "car".equals(profile) ? "routed-car" : "bike".equals(profile) ? "routed-bike" : "routed-foot";
        String url = String.format(Locale.US,
                "https://routing.openstreetmap.de/%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&alternatives=3",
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
            JSONArray routes = root.getJSONArray("routes");
            int pick = 0;
            double bestScore = Double.MAX_VALUE;
            double[] out = null;
            for (int k = 0; k < routes.length(); k++) {
                JSONObject rt = routes.getJSONObject(k);
                JSONArray coords = rt.getJSONObject("geometry").getJSONArray("coordinates");
                double[] line = new double[coords.length() * 2];
                for (int i = 0; i < coords.length(); i++) {
                    JSONArray p = coords.getJSONArray(i);
                    line[2 * i] = p.getDouble(1);
                    line[2 * i + 1] = p.getDouble(0);
                }
                double len = rt.optDouble("distance", -1);
                double[] t = kz.rokid.navshared.RouteShape.firstTurn(line, fromLat, fromLon, 35);
                boolean turnOk = kz.rokid.navshared.RouteShape.turnMatches(line, fromLat, fromLon,
                        turnDist, turnSide, turn2Dist, turn2Side);
                // match OsmAnd's own route (turn, then length); without it, the shortest
                double score = (turnOk ? 0 : 1e6) + (wantLength > 0 ? Math.abs(len - wantLength) : len);
                android.util.Log.i("NavRoute", "alternative " + k + ": " + Math.round(len) + " m, first turn "
                        + (t == null ? "none" : (t[1] > 0 ? "right" : "left") + " at " + Math.round(t[0]) + " m")
                        + (turnSide != 0 ? ", OsmAnd " + (turnSide > 0 ? "right" : "left") + " at " + turnDist + " m"
                        + (turn2Side != 0 ? " then " + (turn2Side > 0 ? "right" : "left") + " at " + turn2Dist + " m" : "") : "")
                        + ", " + Math.round(kz.rokid.navshared.RouteShape.distanceTo(line, fromLat, fromLon)) + " m to the line"
                        + (turnOk ? ", turns match" : ""));
                if (score < bestScore) {
                    bestScore = score;
                    pick = k;
                    out = line;
                }
            }
            lastLength = routes.getJSONObject(pick).optDouble("distance", -1);
            lastDuration = routes.getJSONObject(pick).optDouble("duration", -1);
            android.util.Log.i("NavRoute", "picked alternative " + pick);
            JSONArray coords = routes.getJSONObject(pick).getJSONObject("geometry").getJSONArray("coordinates");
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
