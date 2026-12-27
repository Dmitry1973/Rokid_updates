package kz.rokid.navbridge;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import kz.rokid.navshared.AddressWords;
import kz.rokid.navshared.Geo;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Looks up a spoken place near the phone, nearest first:
 * 1. Aktau-style "7 микрорайон дом 10": OSM buildings with that house number whose address
 *    names the district, within 25 km (Overpass);
 * 2. Nominatim inside ~15 km, then ~150 km, then anywhere, with a few spellings of the words.
 * Far results stay possible, but the glasses ask for an explicit yes beyond 50 km.
 * Blocking; run off the main thread.
 */
final class PlaceFinder {

    static final int MAX = 3;
    private static final String TAG = "NavVoice";

    static final class Place {
        String name;
        String city;
        double lat;
        double lon;
        int dist;
    }

    /** Returns the places message for the glasses. */
    static NavMessage find(String query, double lat, double lon) {
        NavMessage m = new NavMessage(NavMessage.TYPE_PLACES);
        boolean havePos = !(lat == 0 && lon == 0);
        String norm = AddressWords.normalize(query);
        List<Place> found = new ArrayList<Place>();
        boolean netOk = false;
        try {
            String[] md = AddressWords.microdistrict(norm);
            if (md != null && havePos) {
                List<Place> a = microdistrict(md[0], md[1], lat, lon);
                if (a != null) {
                    netOk = true;
                    found.addAll(a);
                }
            }
            Set<String> variants = new LinkedHashSet<String>();
            if (md != null) {
                variants.add(md[0] + "-й микрорайон, " + md[1]);
                variants.add(md[0] + " микрорайон " + md[1]);
                variants.add(md[0] + " мкр " + md[1]);
            }
            variants.add(norm.replace(" дом ", " "));
            variants.add(query);
            double[] spans = havePos ? new double[] {0.15, 1.5, 0} : new double[] {0};
            for (double span : spans) {
                if (!found.isEmpty()) break;
                for (String v : variants) {
                    List<Place> r = nominatim(v, lat, lon, span, havePos);
                    if (r != null) netOk = true;
                    if (r != null) found.addAll(r);
                    if (!found.isEmpty()) break;
                }
            }
        } catch (Exception e) {
            Log.i(TAG, "find: " + e);
        }
        if (found.isEmpty() && !netOk) {
            return m.put(NavKeys.COUNT, 0).put(NavKeys.ERROR, "нет сети для поиска, можно искать в OsmAnd");
        }
        dedupe(found);
        if (havePos) {
            Collections.sort(found, new Comparator<Place>() {
                @Override
                public int compare(Place x, Place y) {
                    return x.dist - y.dist;
                }
            });
        }
        int n = Math.min(MAX, found.size());
        Log.i(TAG, "find «" + query + "» → «" + norm + "»: " + found.size() + " places");
        m.put(NavKeys.COUNT, n);
        for (int i = 0; i < n; i++) {
            Place p = found.get(i);
            Log.i(TAG, "  " + p.name + " / " + p.city + " / " + p.dist + " m");
            m.put(NavKeys.placeName(i), p.name).put(NavKeys.placeAddress(i), p.city == null ? "" : p.city)
                    .put(NavKeys.placeLat(i), Geo.e6(p.lat)).put(NavKeys.placeLon(i), Geo.e6(p.lon))
                    .put(NavKeys.placeDist(i), p.dist);
        }
        return m;
    }

    private static void dedupe(List<Place> list) {
        for (int i = 0; i < list.size(); i++) {
            for (int j = list.size() - 1; j > i; j--) {
                Place a = list.get(i);
                Place b = list.get(j);
                if (Geo.distance(a.lat, a.lon, b.lat, b.lon) < 40) list.remove(j);
            }
        }
    }

    /** OSM buildings / addresses with house number H whose address mentions district D. */
    private static List<Place> microdistrict(String d, String h, double lat, double lon) throws Exception {
        String around = String.format(Locale.US, "(around:25000,%.6f,%.6f)", lat, lon);
        String num = "(^|[^0-9])" + d + "([^0-9]|$)";
        StringBuilder q = new StringBuilder("[out:json][timeout:20];(");
        for (String key : new String[] {"addr:street", "addr:place", "addr:suburb", "addr:quarter",
                "addr:neighbourhood", "addr:district"}) {
            q.append("nwr[\"addr:housenumber\"~\"^").append(h).append("([^0-9]|$)\",i][\"").append(key)
                    .append("\"~\"").append(num).append("\"]").append(around).append(';');
        }
        q.append(");out center tags 20;");
        String json = MapFetcher.quickQuery(q.toString());
        if (json == null) return null;
        JSONArray els = new JSONObject(json).getJSONArray("elements");
        List<Place> out = new ArrayList<Place>();
        for (int i = 0; i < els.length(); i++) {
            JSONObject e = els.getJSONObject(i);
            JSONObject tags = e.optJSONObject("tags");
            if (tags == null) continue;
            double plat;
            double plon;
            if (e.has("lat")) {
                plat = e.getDouble("lat");
                plon = e.getDouble("lon");
            } else if (e.has("center")) {
                plat = e.getJSONObject("center").getDouble("lat");
                plon = e.getJSONObject("center").getDouble("lon");
            } else {
                continue;
            }
            Place p = new Place();
            String where = tags.optString("addr:street", tags.optString("addr:place",
                    tags.optString("addr:suburb", tags.optString("addr:quarter", d + " мкр"))));
            p.name = where + ", " + tags.optString("addr:housenumber", h);
            p.city = tags.optString("addr:city", "");
            p.lat = plat;
            p.lon = plon;
            p.dist = (int) Math.round(Geo.distance(lat, lon, plat, plon));
            out.add(p);
        }
        return out;
    }

    /** Nominatim search; span = half size of the bounding box in degrees, 0 = anywhere. */
    private static List<Place> nominatim(String query, double lat, double lon, double span, boolean havePos) {
        StringBuilder url = new StringBuilder("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5")
                .append("&addressdetails=1&accept-language=ru");
        HttpURLConnection c = null;
        try {
            url.append("&q=").append(URLEncoder.encode(query, "UTF-8"));
            if (span > 0) {
                double dLon = span / Math.max(0.2, Math.cos(Math.toRadians(lat)));
                url.append(String.format(Locale.US, "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=1",
                        lon - dLon, lat + span, lon + dLon, lat - span));
            }
            c = (HttpURLConnection) new URL(url.toString()).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.5");
            if (c.getResponseCode() != 200) return null;
            JSONArray arr = new JSONArray(MapFetcher.readAll(c.getInputStream()));
            List<Place> out = new ArrayList<Place>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Place p = new Place();
                p.lat = o.getDouble("lat");
                p.lon = o.getDouble("lon");
                JSONObject a = o.optJSONObject("address");
                String dn = o.optString("display_name", query);
                String[] parts = dn.split(",\\s*");
                String nm = o.optString("name", "");
                if (a != null && a.has("house_number")) {
                    String road = a.optString("road", a.optString("suburb", a.optString("quarter",
                            a.optString("neighbourhood", ""))));
                    p.name = (road.length() > 0 ? road + ", " : "") + a.optString("house_number");
                } else {
                    p.name = nm.length() > 0 ? nm : parts[0];
                }
                if (a != null) {
                    p.city = a.optString("city", a.optString("town", a.optString("village",
                            a.optString("state", ""))));
                }
                p.dist = havePos ? (int) Math.round(Geo.distance(lat, lon, p.lat, p.lon)) : -1;
                out.add(p);
            }
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
