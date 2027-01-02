package kz.rokid.navshared;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A route that OsmAnd shared as a GPX file (route details → «Поделиться» → «Поделиться файлом»).
 * OsmAnd writes it with RouteExporter: the line as track points, and its own route segments
 * (osmand:route / segment with startTrkptIdx, turnType, names → osmand:types t="name" v="…").
 * Plain GPX files from elsewhere work too (track or route points, no turns).
 */
public final class OsmAndGpx {

    public static final class Turn {
        /** Index of the point in the line (point, not coordinate). */
        public final int index;
        /** «Налево», «Плавно направо», «Круг, 2-й съезд», … */
        public final String what;
        /** Street he turns into, or "". */
        public final String street;

        public Turn(int index, String what, String street) {
            this.index = index;
            this.what = what;
            this.street = street == null ? "" : street;
        }
    }

    /** lat0, lon0, lat1, lon1, … */
    public final double[] line;
    public final List<Turn> turns;
    /** Destination name from the file's waypoints, or "". */
    public final String destName;
    /** True if the file came from OsmAnd's router (it has its turns). */
    public final boolean fromOsmAnd;

    private OsmAndGpx(double[] line, List<Turn> turns, String destName, boolean fromOsmAnd) {
        this.line = line;
        this.turns = turns;
        this.destName = destName;
        this.fromOsmAnd = fromOsmAnd;
    }

    private static final Pattern TRKPT = Pattern.compile("<(trkpt|rtept)\\b([^>]*)>");
    private static final Pattern LAT = Pattern.compile("\\blat\\s*=\\s*[\"']([-0-9.eE+]+)[\"']");
    private static final Pattern LON = Pattern.compile("\\blon\\s*=\\s*[\"']([-0-9.eE+]+)[\"']");
    private static final Pattern SEGMENT = Pattern.compile("<(?:osmand:)?segment\\b([^>]*)/?>");
    private static final Pattern TYPE = Pattern.compile("<(?:osmand:)?type\\b([^>]*)/?>");
    private static final Pattern WPT = Pattern.compile("<wpt\\b[^>]*>(.*?)</wpt>", Pattern.DOTALL);
    private static final Pattern NAME = Pattern.compile("<name>(.*?)</name>", Pattern.DOTALL);

    /** Null if the text holds no usable line (fewer than two points). */
    public static OsmAndGpx parse(String xml) {
        if (xml == null) return null;
        List<double[]> pts = new ArrayList<double[]>();
        String kindUsed = null;
        Matcher m = TRKPT.matcher(xml);
        while (m.find()) {
            String kind = m.group(1);
            if (kindUsed == null) kindUsed = kind;
            if (!kind.equals(kindUsed)) continue; // a track if there is one; route points otherwise
            Matcher a = LAT.matcher(m.group(2));
            Matcher o = LON.matcher(m.group(2));
            if (!a.find() || !o.find()) continue;
            try {
                pts.add(new double[] {Double.parseDouble(a.group(1)), Double.parseDouble(o.group(1))});
            } catch (NumberFormatException e) {
                // a broken point is skipped
            }
        }
        if (pts.size() < 2) return null;
        double[] line = new double[pts.size() * 2];
        for (int i = 0; i < pts.size(); i++) {
            line[2 * i] = pts.get(i)[0];
            line[2 * i + 1] = pts.get(i)[1];
        }
        // the rules table: names are given as indexes into it
        List<String[]> types = new ArrayList<String[]>();
        Matcher t = TYPE.matcher(xml);
        while (t.find()) types.add(new String[] {attr(t.group(1), "t"), attr(t.group(1), "v")});
        List<Turn> turns = new ArrayList<Turn>();
        Matcher s = SEGMENT.matcher(xml);
        boolean fromOsmAnd = false;
        while (s.find()) {
            fromOsmAnd = true;
            String a = s.group(1);
            String tt = attr(a, "turnType");
            if (tt.length() == 0 || "true".equals(attr(a, "skipTurn"))) continue;
            String what = turnWords(tt);
            if (what == null) continue;
            int idx;
            try {
                idx = Integer.parseInt(attr(a, "startTrkptIdx"));
            } catch (NumberFormatException e) {
                continue;
            }
            if (idx <= 0 || idx >= pts.size() - 1) continue;
            turns.add(new Turn(idx, what, nameOf(attr(a, "names"), types)));
        }
        String dest = "";
        Matcher w = WPT.matcher(xml);
        while (w.find()) {
            Matcher n = NAME.matcher(w.group(1));
            if (n.find()) dest = unescape(n.group(1).trim()); // the last waypoint is the destination
        }
        return new OsmAndGpx(line, turns, dest, fromOsmAnd);
    }

    private static String nameOf(String ids, List<String[]> types) {
        if (ids.length() == 0) return "";
        String ref = "";
        for (String id : ids.split(",")) {
            int k;
            try {
                k = Integer.parseInt(id.trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (k < 0 || k >= types.size()) continue;
            String tag = types.get(k)[0];
            if ("name".equals(tag)) return unescape(types.get(k)[1]);
            if ("ref".equals(tag) && ref.length() == 0) ref = unescape(types.get(k)[1]);
        }
        return ref;
    }

    /** OsmAnd TurnType.toXmlString → words; null for "go straight" (not a stage). */
    static String turnWords(String tt) {
        String u = tt.toUpperCase(java.util.Locale.ROOT);
        if (u.startsWith("RNDB") || u.startsWith("RNLB")) {
            String n = u.substring(4).replaceAll("[^0-9].*$", "");
            return n.length() > 0 ? Lang.t("Круг, ", "Roundabout, exit ") + n + Lang.t("-й съезд", "") : Lang.t("Круг", "Roundabout");
        }
        if (u.equals("C")) return null;
        if (u.equals("TL")) return Lang.t("Налево", "Left");
        if (u.equals("TSLL")) return Lang.t("Плавно налево", "Slight left");
        if (u.equals("TSHL")) return Lang.t("Резко налево", "Sharp left");
        if (u.equals("TR")) return Lang.t("Направо", "Right");
        if (u.equals("TSLR")) return Lang.t("Плавно направо", "Slight right");
        if (u.equals("TSHR")) return Lang.t("Резко направо", "Sharp right");
        if (u.equals("KL")) return Lang.t("Держитесь левее", "Keep left");
        if (u.equals("KR")) return Lang.t("Держитесь правее", "Keep right");
        if (u.equals("TU") || u.equals("TRU")) return Lang.t("Разворот", "U-turn");
        if (u.equals("OFFR")) return null;
        return null;
    }

    private static String attr(String attrs, String name) {
        Matcher m = Pattern.compile("\\b" + name + "\\s*=\\s*\"([^\"]*)\"").matcher(attrs);
        return m.find() ? unescape(m.group(1)) : "";
    }

    private static String unescape(String s) {
        return s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    /** A minimal GPX of a line (for OsmAnd to show as a track). */
    public static String toGpx(double[] ll, String name) {
        StringBuilder b = new StringBuilder(ll.length * 24 + 300);
        String n = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Rokid NavBridge\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        b.append("<trk><name>").append(n).append("</name><trkseg>\n");
        for (int i = 0; i + 1 < ll.length; i += 2) {
            b.append(String.format(java.util.Locale.US, "<trkpt lat=\"%.6f\" lon=\"%.6f\"/>\n", ll[i], ll[i + 1]));
        }
        b.append("</trkseg></trk>\n</gpx>\n");
        return b.toString();
    }
}
