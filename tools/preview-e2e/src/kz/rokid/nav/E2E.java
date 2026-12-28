package kz.rokid.nav;

import android.graphics.Canvas;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import kz.rokid.navbridge.BridgeSide;
import kz.rokid.navshared.*;

/** Bridge code → text lines → glasses code; pictures from what the glasses received. */
public class E2E {
    static int fails;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) fails++;
    }

    static void receive(NavView v, List<String> link) {
        List<NavMessage> ui = new ArrayList<NavMessage>();
        for (String l : link) {
            NavMessage m = NavMessage.decode(l);
            if (m == null) { check(false, "line decodes"); continue; }
            if (v.store.onMessage(m)) continue;
            if (NavMessage.TYPE_GO_RESULT.equals(m.type())) ui.add(m); // main thread runs it later
        }
        link.clear();
        for (NavMessage m : ui) {
            v.startPreview(Geo.fromE6(m.getInt(NavKeys.LAT, 0)), Geo.fromE6(m.getInt(NavKeys.LON, 0)), m.get(NavKeys.TEXT, ""),
                    m.get(NavKeys.STAGES, ""), m.get(NavKeys.PREVIEW_WHY, ""));
        }
    }

    static BufferedImage draw(NavView v) {
        BufferedImage im = new BufferedImage(480, 640, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        v.onDraw(new Canvas(g));
        return im;
    }

    /** Runs one preview through, steps every stage, writes the pictures in rows of four. */
    static void run(String name, List<String> link, String out, boolean drive) throws Exception {
        System.out.println(name + ":");
        NavView v = new NavView(new android.content.Context());
        v.mode = drive ? NavView.MODE_DRIVE : NavView.MODE_WALK;
        v.linked = true;
        v.last = new NavMessage("st");
        BridgeSide.home(link, 40.4093, 49.8671); // his own cell first
        receive(v, link);
        MapStore.Region home = v.store.region;
        check(v.previewOn, "preview opened");
        check(v.store.overview != null && !v.store.overview.shapes.isEmpty(), "main roads arrived (" + v.store.lastMapLog + ")");
        check(v.store.route != null && v.store.route.xy.length > 4, "route line arrived");
        List<BufferedImage> pics = new ArrayList<BufferedImage>();
        pics.add(draw(v));
        int n = v.previewStages.size();
        for (int k = 1; k <= n; k++) {
            NavMessage at = v.stepPreview(1, System.currentTimeMillis());
            PreviewStages.Stage st = v.previewStages.get(k - 1);
            if (v.store.regionNear(st.lat, st.lon, 450) == null) {
                // not sent ahead: the glasses ask, the bridge answers (and sends the next one)
                BridgeSide.cell(link, Geo.fromE6(at.getInt(NavKeys.LAT, 0)), Geo.fromE6(at.getInt(NavKeys.LON, 0)), true);
                receive(v, link);
            }
            check(v.store.regionNear(st.lat, st.lon, 450) != null, "stage " + k + "/" + n + " map: " + st.label);
            pics.add(draw(v));
        }
        // a press closes it: his own map at once, no leftover overview of the preview
        v.endPreview();
        v.last = new NavMessage("st").put(NavKeys.LAT, Geo.e6(40.41)).put(NavKeys.LON, Geo.e6(49.87));
        BufferedImage after = draw(v);
        check(!v.previewOn && v.store.route == null && v.overviewUntil == 0, "closed: back to his own map, no overview left");
        check(home != null && v.store.region == home, "his own cell kept through the preview (no resend after closing)");
        pics.add(after);
        for (int row = 0; row * 4 < pics.size(); row++) {
            int c = Math.min(4, pics.size() - row * 4);
            BufferedImage sheet = new BufferedImage(480 * c + 10 * (c - 1), 640, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = sheet.createGraphics();
            g.setColor(new Color(60, 60, 60));
            g.fillRect(0, 0, sheet.getWidth(), 640);
            for (int i = 0; i < c; i++) g.drawImage(pics.get(row * 4 + i), i * 490, 0, null);
            File f = new File(out + (row == 0 ? "" : "-" + (row + 1)) + ".png");
            ImageIO.write(sheet, "png", f);
            System.out.println("  wrote " + f);
        }
    }

    static double[] arr(org.json.JSONArray a) throws Exception {
        double[] r = new double[a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.getDouble(i);
        return r;
    }

    public static void main(String[] a) throws Exception {
        BridgeSide.init(a[0]);
        String out = a[1];
        org.json.JSONObject rj = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(a[2]).toPath()), "UTF-8"));
        double[] car = arr(rj.getJSONArray("car"));
        List<String> link = new ArrayList<String>();
        BridgeSide.car(link, car, "Аэропорт Гейдар Алиев", "Ibis Baku City", 40.3827, 49.8749, true);
        run("car GYD → Ibis (two threads)", link, out + "/e2e-car", true);
        BridgeSide.transit(link, 40.4675, 50.0467, "Аэропорт Гейдар Алиев", 40.3827, 49.8749, "Ibis Baku City");
        run("transit GYD → Ibis (two threads)", link, out + "/e2e-transit", false);
        // OsmAnd's own route, shared as GPX: the car line with two of its turns
        String gpx = OsmAndGpx.toGpx(car, "x").replace("</trkseg>", "</trkseg><extensions><osmand:route>"
                + "<segment startTrkptIdx=\"" + (car.length / 6) + "\" turnType=\"TL\" names=\"0\"/>"
                + "<segment startTrkptIdx=\"" + (car.length / 3) + "\" turnType=\"TSLR\" names=\"1\"/></osmand:route>"
                + "<osmand:types><type t=\"name\" v=\"Heydər Əliyev prospekti\"/><type t=\"name\" v=\"Xocalı prospekti\"/></osmand:types></extensions>")
                .replace("</gpx>", "<wpt lat=\"40.3827\" lon=\"49.8749\"><name>Ibis Baku City</name></wpt></gpx>");
        BridgeSide.shared(link, gpx);
        run("OsmAnd shared route (two threads)", link, out + "/e2e-osmand", true);
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
    }
}
