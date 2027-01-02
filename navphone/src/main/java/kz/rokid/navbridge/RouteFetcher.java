package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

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
    /** Turns of the last route returned, with the street names (OSRM steps); empty if none. */
    volatile java.util.List<Step> lastSteps = new java.util.ArrayList<Step>();

    /** A turn of the route: where, what (Russian words), the street taken. */
    static final class Step {
        final double lat, lon;
        final String what, street;

        Step(double lat, double lon, String what, String street) {
            this.lat = lat;
            this.lon = lon;
            this.what = what;
            this.street = street;
        }
    }

    /** OSRM maneuver → words; null for no stage (depart, arrive, a new name, straight on). */
    static String words(String type, String mod, int exit) {
        if (type.equals("depart") || type.equals("arrive") || type.equals("new name")) return null;
        if (type.equals("roundabout") || type.equals("rotary") || type.equals("roundabout turn")) {
            return exit > 0 ? Lang.t("Круг, ", "Roundabout, exit ") + exit + Lang.t("-й съезд", "") : Lang.t("Круг", "Roundabout");
        }
        if ("straight".equals(mod) || mod.length() == 0) return null;
        boolean keep = type.equals("fork") || type.equals("merge") || type.equals("off ramp") || type.equals("on ramp");
        if (mod.equals("uturn")) return Lang.t("Разворот", "U-turn");
        if (mod.equals("left")) return keep ? Lang.t("Держитесь левее", "Keep left") : Lang.t("Налево", "Left");
        if (mod.equals("right")) return keep ? Lang.t("Держитесь правее", "Keep right") : Lang.t("Направо", "Right");
        if (mod.equals("slight left")) return keep ? Lang.t("Держитесь левее", "Keep left") : Lang.t("Плавно налево", "Slight left");
        if (mod.equals("slight right")) return keep ? Lang.t("Держитесь правее", "Keep right") : Lang.t("Плавно направо", "Slight right");
        if (mod.equals("sharp left")) return Lang.t("Резко налево", "Sharp left");
        if (mod.equals("sharp right")) return Lang.t("Резко направо", "Sharp right");
        return null;
    }

    static java.util.List<Step> steps(JSONObject route) {
        java.util.List<Step> out = new java.util.ArrayList<Step>();
        JSONArray legs = route.optJSONArray("legs");
        if (legs == null) return out;
        for (int l = 0; l < legs.length(); l++) {
            JSONArray st = legs.optJSONObject(l) == null ? null : legs.optJSONObject(l).optJSONArray("steps");
            if (st == null) continue;
            for (int i = 0; i < st.length(); i++) {
                JSONObject s = st.optJSONObject(i);
                JSONObject m = s == null ? null : s.optJSONObject("maneuver");
                if (m == null) continue;
                String w = words(m.optString("type", ""), m.optString("modifier", ""), m.optInt("exit", 0));
                JSONArray loc = m.optJSONArray("location");
                if (w == null || loc == null || loc.length() < 2) continue;
                String name = s.optString("name", "");
                if (name.length() == 0) name = s.optString("ref", "");
                out.add(new Step(loc.optDouble(1), loc.optDouble(0), w, name));
            }
        }
        return out;
    }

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
                "https://routing.openstreetmap.de/%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&alternatives=3&steps=true",
                host, fromLon, fromLat, toLon, toLat);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.2");
            if (c.getResponseCode() != 200) {
                status = Lang.t("сервер маршрута ответил ", "routing server answered ") + c.getResponseCode();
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
            lastSteps = steps(routes.getJSONObject(pick));
            android.util.Log.i("NavRoute", "picked alternative " + pick);
            JSONArray coords = routes.getJSONObject(pick).getJSONObject("geometry").getJSONArray("coordinates");
            status = Lang.t("линия маршрута: ", "route line: ") + coords.length() + Lang.t(" точек", " points");
            return out;
        } catch (IOException e) {
            status = Lang.t("нет интернета для линии маршрута", "no internet for the route line");
            return null;
        } catch (Exception e) {
            status = Lang.t("ошибка линии маршрута", "route line error");
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
