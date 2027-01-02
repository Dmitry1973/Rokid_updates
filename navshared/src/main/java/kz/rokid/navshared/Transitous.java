package kz.rokid.navshared;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Public transport plans by timetable from Transitous (https://transitous.org, MOTIS), for any
 * city it covers. Only trips with one ride, or two rides and one change, are kept: that is what
 * the glasses guide. Usage policy: open-source, non-commercial apps, a User-Agent with a contact,
 * light use (one request per transit search) and a visible link to {@link #SOURCES}.
 */
public final class Transitous {
    public static final String PLAN = "https://api.transitous.org/api/v5/plan";
    public static final String SOURCES = "https://transitous.org/sources/";
    public static String credit() {
        return Lang.t("Расписания: Transitous (transitous.org/sources)", "Timetables: Transitous (transitous.org/sources)");
    }

    private Transitous() {
    }

    /** The plan request: from start to destination, departing now, at most one change. */
    public static String url(double sLat, double sLon, double dLat, double dLon) {
        return String.format(Locale.US, "%s?fromPlace=%.6f,%.6f&toPlace=%.6f,%.6f&maxTransfers=1&numItineraries=5",
                PLAN, sLat, sLon, dLat, dLon);
    }

    /** Options from a plan answer, fastest first, at most {@code max}. */
    public static List<TransitPlanner.Option> parse(String json, int max) throws org.json.JSONException {
        return parse(json, max, System.currentTimeMillis());
    }

    /** Waiting longer than this for the first ride (the night's last bus is gone) drops a trip. */
    public static final int MAX_WAIT_MIN = 90;

    /**
     * As {@link #parse(String, int)} at time {@code now}: a trip whose first ride leaves more than
     * {@link #MAX_WAIT_MIN} from now (overnight) is dropped while sooner ones exist, otherwise
     * kept with its wait in the label.
     */
    public static List<TransitPlanner.Option> parse(String json, int max, long now) throws org.json.JSONException {
        List<TransitPlanner.Option> out = new ArrayList<TransitPlanner.Option>();
        List<TransitPlanner.Option> late = new ArrayList<TransitPlanner.Option>();
        JSONArray its = new JSONObject(json).optJSONArray("itineraries");
        if (its == null) return out;
        for (int i = 0; i < its.length(); i++) {
            JSONObject it = its.getJSONObject(i);
            JSONArray legs = it.getJSONArray("legs");
            List<TransitRoute> rides = new ArrayList<TransitRoute>();
            int[] walk = new int[3]; // before the first ride, between, after the last
            int ride = 0;
            String depart = null;
            long departAt = -1;
            boolean usable = true;
            for (int k = 0; k < legs.length(); k++) {
                JSONObject leg = legs.getJSONObject(k);
                String mode = leg.optString("mode", "");
                if (isWalk(mode)) {
                    int d = (int) Math.round(leg.optDouble("distance", Double.NaN));
                    if (d < 0 || leg.isNull("distance")) d = (int) Math.round(straight(leg));
                    walk[Math.min(rides.size(), 2)] += d;
                    continue;
                }
                if (!isTransit(mode) || rides.size() == 2) {
                    usable = false; // car, rental, a third ride: not something the glasses guide
                    break;
                }
                TransitRoute r = route(leg, mode);
                if (r == null) {
                    usable = false;
                    break;
                }
                if (rides.isEmpty()) {
                    depart = clock(leg.optJSONObject("from"));
                    departAt = millis(leg.optJSONObject("from"));
                }
                ride += (int) Math.round(length(r.shape != null ? r.shape : r.stops));
                rides.add(r);
            }
            if (!usable || rides.isEmpty()) continue;
            int minutes = (int) Math.round(it.optInt("duration", 0) / 60.0);
            TransitRoute r2 = rides.size() > 1 ? rides.get(1) : null;
            TransitPlanner.Option o = TransitPlanner.Option.of(rides.get(0), r2, walk[0], r2 != null ? walk[1] : 0,
                    r2 != null ? walk[2] : walk[1] + walk[2], ride, minutes, depart);
            o.waitMin = departAt > 0 ? (int) Math.max(0, (departAt - now) / 60000) : -1;
            if (o.waitMin > MAX_WAIT_MIN) late.add(o);
            else out.add(o);
            if (out.size() >= max) break;
        }
        if (out.isEmpty() && !late.isEmpty()) out.add(late.get(0)); // only a morning trip: shown, with its wait
        return out;
    }

    /** Minutes of the plain walk MOTIS offers next to the trips ("direct"), -1 if none. */
    public static int walkMinutes(String json) {
        try {
            JSONArray d = new JSONObject(json).optJSONArray("direct");
            if (d == null) return -1;
            for (int i = 0; i < d.length(); i++) {
                JSONObject it = d.getJSONObject(i);
                JSONArray legs = it.optJSONArray("legs");
                if (legs != null && legs.length() == 1 && isWalk(legs.getJSONObject(0).optString("mode", ""))) {
                    return (int) Math.round(it.optInt("duration", 0) / 60.0);
                }
            }
        } catch (org.json.JSONException e) {
            return -1;
        }
        return -1;
    }

    static boolean isWalk(String mode) {
        return "WALK".equals(mode);
    }

    static boolean isTransit(String mode) {
        return !mode.isEmpty() && !"WALK".equals(mode) && !"BIKE".equals(mode) && !"CAR".equals(mode)
                && !"RENTAL".equals(mode) && !mode.startsWith("CAR_") && !"ODM".equals(mode) && !"FLEX".equals(mode)
                && !"RIDE_SHARING".equals(mode) && !"HGV".equals(mode) && !"AIRPLANE".equals(mode);
    }

    /** Our line kind for a MOTIS mode. */
    static String kind(String mode, int routeType) {
        if ("SUBWAY".equals(mode) || "METRO".equals(mode)) return "subway";
        if ("TRAM".equals(mode) || "CABLE_CAR".equals(mode)) return "tram";
        if (mode.contains("RAIL") || "SUBURBAN".equals(mode) || "LONG_DISTANCE".equals(mode)) return "train";
        if ("FERRY".equals(mode)) return "ferry";
        if (routeType == 11 || routeType == 800) return "trolleybus";
        return "bus";
    }

    private static TransitRoute route(JSONObject leg, String mode) throws org.json.JSONException {
        JSONObject from = leg.optJSONObject("from");
        JSONObject to = leg.optJSONObject("to");
        if (from == null || to == null) return null;
        List<double[]> pts = new ArrayList<double[]>();
        List<String> names = new ArrayList<String>();
        pts.add(new double[] {from.getDouble("lat"), from.getDouble("lon")});
        names.add(from.optString("name", ""));
        JSONArray mid = leg.optJSONArray("intermediateStops");
        if (mid != null) {
            for (int j = 0; j < mid.length(); j++) {
                JSONObject p = mid.getJSONObject(j);
                pts.add(new double[] {p.getDouble("lat"), p.getDouble("lon")});
                names.add(p.optString("name", ""));
            }
        }
        pts.add(new double[] {to.getDouble("lat"), to.getDouble("lon")});
        names.add(to.optString("name", ""));
        double[] stops = new double[pts.size() * 2];
        for (int j = 0; j < pts.size(); j++) {
            stops[2 * j] = pts.get(j)[0];
            stops[2 * j + 1] = pts.get(j)[1];
        }
        String ref = leg.optString("routeShortName", "");
        if (ref.isEmpty() || ref.length() > 12) {
            String t = leg.optString("tripShortName", "");
            if (!t.isEmpty() && t.length() <= 12) ref = t;
        }
        if (ref.isEmpty()) ref = leg.optString("displayName", "");
        if (ref.length() > 14) ref = ref.substring(0, 13) + "…"; // a train's long name hid its time
        TransitRoute r = new TransitRoute(ref, kind(mode, leg.optInt("routeType", -1)), leg.optString("headsign", ""), -1,
                stops, names.toArray(new String[0]));
        JSONObject g = leg.optJSONObject("legGeometry");
        if (g != null && g.optString("points", "").length() > 0) {
            r.shape = decode(g.getString("points"), g.optInt("precision", 6));
        }
        return r;
    }

    /** Google encoded polyline → {lat, lon, …}. */
    public static double[] decode(String s, int precision) {
        double f = Math.pow(10, precision);
        List<Double> out = new ArrayList<Double>();
        int i = 0, lat = 0, lon = 0;
        while (i < s.length()) {
            int[] r = next(s, i);
            lat += r[0];
            i = r[1];
            r = next(s, i);
            lon += r[0];
            i = r[1];
            out.add(lat / f);
            out.add(lon / f);
        }
        double[] a = new double[out.size()];
        for (int k = 0; k < a.length; k++) a[k] = out.get(k);
        return a;
    }

    private static int[] next(String s, int i) {
        int shift = 0, result = 0, b;
        do {
            b = s.charAt(i++) - 63;
            result |= (b & 0x1f) << shift;
            shift += 5;
        } while (b >= 0x20 && i < s.length());
        return new int[] {(result & 1) != 0 ? ~(result >> 1) : (result >> 1), i};
    }

    private static double straight(JSONObject leg) {
        JSONObject a = leg.optJSONObject("from"), b = leg.optJSONObject("to");
        if (a == null || b == null) return 0;
        return Geo.distance(a.optDouble("lat"), a.optDouble("lon"), b.optDouble("lat"), b.optDouble("lon"));
    }

    private static double length(double[] l) {
        double sum = 0;
        for (int i = 0; i + 3 < l.length; i += 2) sum += Geo.distance(l[i], l[i + 1], l[i + 2], l[i + 3]);
        return sum;
    }

    private static long millis(JSONObject place) {
        if (place == null) return -1;
        String t = place.optString("departure", place.optString("scheduledDeparture", ""));
        if (t.length() < 16) return -1;
        try {
            return new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US).parse(t.replaceAll("\\.\\d+", "")).getTime();
        } catch (java.text.ParseException e) {
            return -1;
        }
    }

    /** "17:45" in the stop's own time zone (its tz, else the device's), from an ISO time. */
    static String clock(JSONObject place) {
        if (place == null) return null;
        String t = place.optString("departure", place.optString("scheduledDeparture", ""));
        if (t.length() < 16) return null;
        try {
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US);
            java.util.Date d = in.parse(t.replaceAll("\\.\\d+", ""));
            java.text.SimpleDateFormat outF = new java.text.SimpleDateFormat("HH:mm", Locale.US);
            String tz = place.optString("tz", "");
            if (tz.length() > 0) outF.setTimeZone(java.util.TimeZone.getTimeZone(tz));
            return outF.format(d);
        } catch (java.text.ParseException e) {
            return null;
        }
    }
}
