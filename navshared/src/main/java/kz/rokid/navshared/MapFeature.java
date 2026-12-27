package kz.rokid.navshared;

/**
 * One map shape in local integer meters (x = east, y = north) relative to the map origin.
 * Streets are open polylines, buildings closed rings (last point not repeated).
 */
public final class MapFeature {

    public static final char STREET = 's';
    /** Footway, path, steps: drawn thinner. */
    public static final char PATH = 'p';
    public static final char BUILDING = 'b';

    public final char kind;
    /** Street name or house number, may be null. */
    public final String label;
    /** Building height in meters, 0 for streets. */
    public final int height;
    /** x0, y0, x1, y1, ... */
    public final int[] xy;

    public MapFeature(char kind, String label, int height, int[] xy) {
        this.kind = kind;
        this.label = label;
        this.height = height;
        this.xy = xy;
    }

    public int points() {
        return xy.length / 2;
    }

    /** Wire form: "k=s\tl=ул. Абая\tp=1,2 3,4" as a NavMessage of type "mf". */
    public NavMessage toMessage() {
        NavMessage m = new NavMessage("mf");
        m.put("k", String.valueOf(kind));
        if (label != null && label.length() > 0) m.put("l", label);
        if (height > 0) m.put("h", height);
        m.put("p", encodePoints(xy));
        return m;
    }

    public static MapFeature fromMessage(NavMessage m) {
        String k = m.get("k", "s");
        int[] xy = decodePoints(m.get("p", ""));
        if (xy.length < 4) return null;
        return new MapFeature(k.length() > 0 ? k.charAt(0) : STREET, m.get("l"), m.getInt("h", 0), xy);
    }

    public static String encodePoints(int[] xy) {
        StringBuilder sb = new StringBuilder(xy.length * 4);
        for (int i = 0; i + 1 < xy.length; i += 2) {
            if (i > 0) sb.append(' ');
            sb.append(xy[i]).append(',').append(xy[i + 1]);
        }
        return sb.toString();
    }

    public static int[] decodePoints(String s) {
        if (s == null || s.length() == 0) return new int[0];
        String[] pairs = s.trim().split(" ");
        int[] out = new int[pairs.length * 2];
        int n = 0;
        for (String p : pairs) {
            int c = p.indexOf(',');
            if (c <= 0) continue;
            try {
                out[n] = Integer.parseInt(p.substring(0, c));
                out[n + 1] = Integer.parseInt(p.substring(c + 1));
                n += 2;
            } catch (NumberFormatException ignored) {
                // skip a broken pair
            }
        }
        if (n == out.length) return out;
        int[] t = new int[n];
        System.arraycopy(out, 0, t, 0, n);
        return t;
    }

    /** Douglas-Peucker simplification of a polyline in meters. */
    public static int[] simplify(double[] xy, double tolerance) {
        int n = xy.length / 2;
        if (n <= 2) return round(xy);
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        dp(xy, 0, n - 1, tolerance, keep);
        int count = 0;
        for (boolean k : keep) if (k) count++;
        int[] out = new int[count * 2];
        int j = 0;
        for (int i = 0; i < n; i++) {
            if (!keep[i]) continue;
            out[j++] = (int) Math.round(xy[2 * i]);
            out[j++] = (int) Math.round(xy[2 * i + 1]);
        }
        return out;
    }

    private static void dp(double[] xy, int a, int b, double tol, boolean[] keep) {
        if (b <= a + 1) return;
        double max = -1;
        int idx = -1;
        for (int i = a + 1; i < b; i++) {
            double d = Geo.pointSegment(xy[2 * i], xy[2 * i + 1], xy[2 * a], xy[2 * a + 1], xy[2 * b], xy[2 * b + 1]);
            if (d > max) {
                max = d;
                idx = i;
            }
        }
        if (max > tol) {
            keep[idx] = true;
            dp(xy, a, idx, tol, keep);
            dp(xy, idx, b, tol, keep);
        }
    }

    private static int[] round(double[] xy) {
        int[] out = new int[xy.length];
        for (int i = 0; i < xy.length; i++) out[i] = (int) Math.round(xy[i]);
        return out;
    }
}
