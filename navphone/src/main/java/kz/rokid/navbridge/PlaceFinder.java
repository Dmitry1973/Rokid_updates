package kz.rokid.navbridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import kz.rokid.navshared.Geo;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Looks up a spoken place with Nominatim, nearest first: first inside ±~20 km of the phone,
 * then anywhere. Blocking; run off the main thread.
 */
final class PlaceFinder {

    static final int MAX = 3;

    static final class Place {
        String name;
        String address;
        double lat;
        double lon;
        int dist;
    }

    /** Returns the places message for the glasses. */
    static NavMessage find(String query, double lat, double lon) {
        NavMessage m = new NavMessage(NavMessage.TYPE_PLACES);
        List<Place> found;
        try {
            found = search(query, lat, lon, true);
            if (found.isEmpty()) found = search(query, lat, lon, false);
        } catch (Exception e) {
            return m.put(NavKeys.COUNT, 0).put(NavKeys.ERROR, "нет сети для поиска, можно искать в OsmAnd");
        }
        int n = Math.min(MAX, found.size());
        m.put(NavKeys.COUNT, n);
        for (int i = 0; i < n; i++) {
            Place p = found.get(i);
            m.put(NavKeys.placeName(i), p.name).put(NavKeys.placeAddress(i), p.address)
                    .put(NavKeys.placeLat(i), Geo.e6(p.lat)).put(NavKeys.placeLon(i), Geo.e6(p.lon))
                    .put(NavKeys.placeDist(i), p.dist);
        }
        return m;
    }

    private static List<Place> search(String query, final double lat, final double lon, boolean near) throws Exception {
        StringBuilder url = new StringBuilder("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6")
                .append("&accept-language=ru&q=").append(URLEncoder.encode(query, "UTF-8"));
        boolean havePos = !(lat == 0 && lon == 0);
        if (near && havePos) {
            double dLat = 0.2;
            double dLon = 0.2 / Math.max(0.2, Math.cos(Math.toRadians(lat)));
            url.append(String.format(Locale.US, "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=1",
                    lon - dLon, lat + dLat, lon + dLon, lat - dLat));
        } else if (near) {
            return new ArrayList<Place>();
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url.toString()).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.4");
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            JSONArray arr = new JSONArray(MapFetcher.readAll(c.getInputStream()));
            List<Place> out = new ArrayList<Place>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Place p = new Place();
                p.lat = o.getDouble("lat");
                p.lon = o.getDouble("lon");
                String dn = o.optString("display_name", query);
                String[] parts = dn.split(",\\s*");
                String nm = o.optString("name", "");
                p.name = nm.length() > 0 ? nm : parts[0];
                // house number first part, e.g. "10, проспект Абая": glue it to the street
                if (parts.length > 1 && parts[0].matches("\\d+[\\p{L}/]*") && nm.length() == 0) {
                    p.name = parts[1] + ", " + parts[0];
                }
                StringBuilder a = new StringBuilder();
                for (int k = 1; k < parts.length && k < 4; k++) {
                    if (a.length() > 0) a.append(", ");
                    a.append(parts[k]);
                }
                p.address = a.toString();
                p.dist = havePos ? (int) Math.round(Geo.distance(lat, lon, p.lat, p.lon)) : -1;
                out.add(p);
            }
            if (havePos) {
                Collections.sort(out, new Comparator<Place>() {
                    @Override
                    public int compare(Place x, Place y) {
                        return x.dist - y.dist;
                    }
                });
            }
            return out;
        } finally {
            c.disconnect();
        }
    }
}
