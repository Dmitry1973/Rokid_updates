package kz.rokid.navshared;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OSM public transport lines: the Overpass query for an area, its answer turned into
 * {@link TransitRoute}s (stops in member order, platforms preferred: they stand on the side of
 * the road the vehicle stops at), and a compact text form to keep them on the phone.
 * Data © OpenStreetMap contributors, ODbL.
 */
public final class TransitOsm {

    private TransitOsm() {
    }

    public static String query(double s, double w, double n, double e) {
        String bb = String.format(Locale.US, "(%.4f,%.4f,%.4f,%.4f)", s, w, n, e);
        return "[out:json][timeout:120];"
                + "rel[type=route][route~\"^(bus|trolleybus|tram|subway|light_rail|minibus|share_taxi|train)$\"]" + bb + "->.r;"
                + ".r out body;"
                + "node(r.r);out body qt;"
                + "(way(r.r:\"platform\");way(r.r:\"platform_entry_only\");way(r.r:\"platform_exit_only\"););out center tags qt;";
    }

    private static String name(JSONObject tags) {
        if (tags == null) return "";
        return tags.optString("name:ru", tags.optString("name", "")).trim();
    }

    /** Overpass JSON → lines with at least two stops. */
    public static List<TransitRoute> parse(String overpassJson) throws Exception {
        JSONArray els = new JSONObject(overpassJson).getJSONArray("elements");
        Map<Long, double[]> nodes = new HashMap<Long, double[]>();
        Map<Long, double[]> ways = new HashMap<Long, double[]>();
        Map<Long, String> nodeName = new HashMap<Long, String>();
        Map<Long, String> wayName = new HashMap<Long, String>();
        List<JSONObject> rels = new ArrayList<JSONObject>();
        for (int i = 0; i < els.length(); i++) {
            JSONObject o = els.getJSONObject(i);
            String type = o.optString("type");
            String nm = name(o.optJSONObject("tags"));
            if ("node".equals(type)) {
                nodes.put(o.getLong("id"), new double[] {o.getDouble("lat"), o.getDouble("lon")});
                if (nm.length() > 0) nodeName.put(o.getLong("id"), nm);
            } else if ("way".equals(type) && o.has("center")) {
                JSONObject cc = o.getJSONObject("center");
                ways.put(o.getLong("id"), new double[] {cc.getDouble("lat"), cc.getDouble("lon")});
                if (nm.length() > 0) wayName.put(o.getLong("id"), nm);
            } else if ("relation".equals(type)) {
                rels.add(o);
            }
        }
        List<TransitRoute> out = new ArrayList<TransitRoute>();
        for (JSONObject rel : rels) {
            JSONObject tags = rel.optJSONObject("tags");
            JSONArray mem = rel.optJSONArray("members");
            if (tags == null || mem == null) continue;
            List<double[]> plat = new ArrayList<double[]>(), stop = new ArrayList<double[]>();
            List<String> platN = new ArrayList<String>(), stopN = new ArrayList<String>();
            for (int i = 0; i < mem.length(); i++) {
                JSONObject m = mem.getJSONObject(i);
                String role = m.optString("role", "");
                long id = m.optLong("ref");
                boolean isNode = "node".equals(m.optString("type"));
                double[] p = isNode ? nodes.get(id) : ways.get(id);
                if (p == null) continue;
                String nm = isNode ? nodeName.get(id) : wayName.get(id);
                if (role.startsWith("platform")) {
                    plat.add(p);
                    platN.add(nm == null ? "" : nm);
                } else if (role.startsWith("stop")) {
                    stop.add(p);
                    stopN.add(nm == null ? "" : nm);
                }
            }
            boolean usePlat = plat.size() >= 2;
            List<double[]> pts = usePlat ? plat : stop;
            List<String> names = usePlat ? platN : stopN;
            if (usePlat) {
                // a platform without a name takes the name of the stop position next to it
                for (int i = 0; i < names.size(); i++) {
                    if (names.get(i).length() > 0) continue;
                    for (int j = 0; j < stop.size(); j++) {
                        if (stopN.get(j).length() > 0 && Geo.distance(pts.get(i)[0], pts.get(i)[1], stop.get(j)[0], stop.get(j)[1]) < 60) {
                            names.set(i, stopN.get(j));
                            break;
                        }
                    }
                }
            }
            List<Double> st = new ArrayList<Double>();
            List<String> nm = new ArrayList<String>();
            double[] prev = null;
            for (int i = 0; i < pts.size(); i++) {
                double[] p = pts.get(i);
                if (prev != null && Geo.distance(prev[0], prev[1], p[0], p[1]) < 15) continue; // listed twice
                st.add(Math.round(p[0] * 1e5) / 1e5);
                st.add(Math.round(p[1] * 1e5) / 1e5);
                nm.add(names.get(i));
                prev = p;
            }
            if (nm.size() < 2) continue;
            double[] sa = new double[st.size()];
            for (int i = 0; i < sa.length; i++) sa[i] = st.get(i);
            String to = tags.optString("to", "").trim();
            if (to.length() == 0) to = nm.get(nm.size() - 1);
            TransitRoute r = new TransitRoute(tags.optString("ref", tags.optString("name", "")).trim(), tags.optString("route"),
                    to, interval(tags.optString("interval", "")), sa, nm.toArray(new String[0]));
            r.id = rel.optLong("id");
            out.add(r);
        }
        return out;
    }

    /** OSM interval "10", "00:10", "1:00" → minutes; -1 if unknown. */
    public static int interval(String v) {
        try {
            v = v.trim();
            if (v.isEmpty()) return -1;
            if (v.contains(":")) {
                String[] p = v.split(":");
                return Integer.parseInt(p[0].trim()) * 60 + Integer.parseInt(p[1].trim());
            }
            return Integer.parseInt(v.replaceAll("[^0-9].*$", ""));
        } catch (Exception e) {
            return -1;
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('|', '/');
    }

    /** One line per route: id, ref, mode, to, interval, coordinates, names (tab separated). */
    public static void write(List<TransitRoute> routes, OutputStream os) throws IOException {
        Writer w = new OutputStreamWriter(os, "UTF-8");
        StringBuilder b = new StringBuilder();
        for (TransitRoute r : routes) {
            b.setLength(0);
            b.append(r.id).append('\t').append(clean(r.ref)).append('\t').append(clean(r.mode)).append('\t')
                    .append(clean(r.to)).append('\t').append(r.intervalMin).append('\t');
            for (int i = 0; i < r.stops.length; i++) {
                if (i > 0) b.append(',');
                b.append(String.format(Locale.US, "%.5f", r.stops[i]));
            }
            b.append('\t');
            for (int i = 0; i < r.names.length; i++) {
                if (i > 0) b.append('|');
                b.append(clean(r.names[i]));
            }
            b.append('\n');
            w.write(b.toString());
        }
        w.flush();
    }

    public static List<TransitRoute> read(InputStream in) throws IOException {
        BufferedReader rd = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        List<TransitRoute> out = new ArrayList<TransitRoute>();
        String line;
        while ((line = rd.readLine()) != null) {
            String[] f = line.split("\t", -1);
            if (f.length < 7) continue;
            String[] c = f[5].split(",");
            double[] st = new double[c.length];
            for (int i = 0; i < c.length; i++) st[i] = Double.parseDouble(c[i]);
            String[] nm = f[6].split("\\|", -1);
            if (nm.length * 2 != st.length) continue;
            TransitRoute r = new TransitRoute(f[1], f[2], f[3], Integer.parseInt(f[4]), st, nm);
            r.id = Long.parseLong(f[0]);
            out.add(r);
        }
        return out;
    }
}
