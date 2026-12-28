package kz.rokid.navbridge;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

import kz.rokid.navshared.Geo;
import kz.rokid.navshared.MapFeature;

/**
 * Main roads of all Baku shipped in the APK (res/raw/baku_roads: motorway … unclassified with
 * links, from the Geofabrik extract of 2026-12-27, © OpenStreetMap contributors, ODbL), for the
 * whole-route overview without Overpass. One way per line: "lat,lon;lat,lon;…".
 */
final class BakuRoads {

    private static List<double[]> ways;
    static final double S = 39.5, W = 49.2, N = 40.82, E = 51.2;

    private BakuRoads() {
    }

    static boolean covers(double latMin, double lonMin, double latMax, double lonMax) {
        return latMin >= S && latMax <= N && lonMin >= W && lonMax <= E;
    }

    private static synchronized List<double[]> load(Context c) {
        if (ways != null) return ways;
        List<double[]> out = new ArrayList<double[]>();
        try {
            InputStream in = new BufferedInputStream(c.getResources().openRawResource(R.raw.baku_roads), 65536);
            in.mark(4);
            int b0 = in.read(), b1 = in.read();
            in.reset();
            if (b0 == 0x1f && b1 == 0x8b) in = new GZIPInputStream(in, 65536);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                String[] pts = line.split(";");
                double[] ll = new double[pts.length * 2];
                for (int i = 0; i < pts.length; i++) {
                    int k = pts[i].indexOf(',');
                    ll[2 * i] = Double.parseDouble(pts[i].substring(0, k));
                    ll[2 * i + 1] = Double.parseDouble(pts[i].substring(k + 1));
                }
                out.add(ll);
            }
            r.close();
        } catch (Exception e) {
            Log.i("NavRoute", "shipped roads: " + e);
        }
        Log.i("NavRoute", "shipped roads: " + out.size());
        ways = out;
        return out;
    }

    /** Roads touching the box, in metres around (lat0, lon0); null if nothing is shipped there. */
    static List<MapFeature> cut(Context c, double latMin, double lonMin, double latMax, double lonMax, double lat0, double lon0) {
        if (!covers(latMin, lonMin, latMax, lonMax)) return null;
        List<double[]> all = load(c);
        if (all.isEmpty()) return null;
        List<MapFeature> out = new ArrayList<MapFeature>();
        for (double[] ll : all) {
            boolean in = false;
            for (int i = 0; i + 1 < ll.length && !in; i += 2) {
                in = ll[i] >= latMin && ll[i] <= latMax && ll[i + 1] >= lonMin && ll[i + 1] <= lonMax;
            }
            if (!in) continue;
            double[] xy = new double[ll.length];
            for (int i = 0; i + 1 < ll.length; i += 2) {
                xy[i] = Geo.east(lat0, lon0, ll[i + 1]);
                xy[i + 1] = Geo.north(lat0, ll[i]);
            }
            out.add(new MapFeature(MapFeature.STREET, null, 0, MapFeature.simplify(xy, 15)));
            if (out.size() > 2500) break;
        }
        return out;
    }
}
