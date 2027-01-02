package kz.rokid.nav;

import kz.rokid.navshared.Lang;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;

import java.util.HashSet;
import java.util.Set;

import kz.rokid.navshared.Fmt;
import kz.rokid.navshared.Geo;
import kz.rokid.navshared.MapFeature;

/**
 * Draws the map below the HUD text: top-down (course up) or forward perspective.
 * Everything is outlines in dim green so the road stays visible; the route is bright.
 * Heading comes from the phone's GPS course, so the map turns with travel, not with the head.
 */
final class MapRenderer {

    static final int VIEW_OFF = 0;
    static final int VIEW_TOP = 1;
    static final int VIEW_FORWARD = 2;

    /**
     * Zoom steps in pixels per meter (top view). The smallest is 1 px/m: the map region reaches
     * at least ~400 m from the phone in every direction, and at 1 px/m the visible corner is
     * ~370 m away, so zooming out never shows the empty edge.
     */
    static final float[] ZOOM_WALK = {1.0f, 1.4f, 1.8f, 2.5f, 3.5f, 5.0f};
    static final float[] ZOOM_DRIVE = {1.0f, 1.4f, 2.0f, 2.8f};
    static final int DEFAULT_ZOOM_WALK = 2;
    static final int DEFAULT_ZOOM_DRIVE = 0;

    /** 3D view: camera pitch below the horizon, degrees. Navigation apps use roughly 30–60°. */
    static final int[] TILTS = {30, 45, 60};
    /** Index past TILTS = «по голове»: head pitch around this base tilt (degrees). */
    static final int DEFAULT_TILT = 3;
    static final double HEAD_BASE_TILT = 45;

    static float zoomScale(boolean drive, int index) {
        float[] z = drive ? ZOOM_DRIVE : ZOOM_WALK;
        return z[Math.max(0, Math.min(z.length - 1, index))];
    }

    /** Length of the scale bar for a zoom, meters. */
    static int scaleBarMeters(float pxPerM) {
        int[] steps = {20, 50, 100, 200};
        for (int m : steps) if (m * pxPerM >= 70) return m;
        return 200;
    }

    private static final int GREEN = Color.rgb(60, 255, 90);
    private static final int STREET = Color.rgb(30, 150, 50);
    private static final int BUILDING = Color.rgb(22, 105, 36);
    private static final int LABEL = Color.rgb(40, 190, 65);

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Set<String> labelled = new HashSet<String>();

    // frame state
    private int view;
    private float top;
    private double cos;
    private double sin;
    private float scale;
    private static final float CX = 240;
    private static final float FOCAL = 260;
    private static final float NEAR = 4;
    // 3D camera: looks down by the tilt at a ground point A meters ahead, from R meters away
    private double sinT;
    private double cosT;
    private double camR;
    private double camA;
    private float cy;
    private float meRow;
    private float bottomY;
    private float meX;
    private float meY;
    /** Lowest visible row of the map in layout pixels (set by the view from its real height). */
    float viewBottom = 640;
    /** Overview label of the start point: «я», or «старт» in a preview of a far start. */
    /** Label at the start point; null = the own position ("я"/"me" in the current language). */
    String startLabel;
    /** Preview: px per metre chosen by the view (0 = the zoom setting). */
    /** A preview stage draws its own cell, not the one around him. */
    MapStore.Region regionOverride;
    float scaleOverride;
    /** Preview: stops to mark (lat, lon pairs) and their names. */
    double[] stopPts = new double[0];
    String[] stopNames = new String[0];

    MapRenderer() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        text.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
    }

    /**
     * @param lat     phone latitude
     * @param course  degrees, -1 = unknown (north up)
     * @param drive   true for the drive scale
     * @param top     first pixel row of the map area (480-wide layout coordinates)
     */
    void draw(Canvas c, MapStore store, int view, double lat, double lon, int course, boolean drive,
              float top, boolean streetNames, boolean houseNumbers, int zoom, boolean showScale, double tiltDeg,
              int headingSource) {
        MapStore.Region region = regionOverride != null ? regionOverride : store.region;
        this.view = view;
        this.top = top;
        this.bottomY = kz.rokid.navshared.MapLayout.bottom(viewBottom);
        double h = Math.toRadians(course < 0 ? 0 : course);
        cos = Math.cos(h);
        sin = Math.sin(h);
        scale = scaleOverride > 0 ? scaleOverride : zoomScale(drive, zoom);
        // 3D view: about the zoom's px/m near the "me" mark; zooming moves the camera closer
        double t = Math.toRadians(tiltDeg);
        sinT = Math.sin(t);
        cosT = Math.cos(t);
        camR = FOCAL / (scale * 0.9);
        cy = kz.rokid.navshared.MapLayout.lookRow(top, bottomY);
        meRow = kz.rokid.navshared.MapLayout.meRow(top, bottomY); // just above the window's lower edge (was 585 of 640)
        double k = (meRow - cy) / FOCAL;
        camA = k * camR / (sinT + k * cosT);

        c.save();
        c.clipRect(0, top, 480, bottomY);
        line.setColor(Color.rgb(15, 60, 22));
        line.setStrokeWidth(1);
        c.drawLine(16, top, 464, top, line);

        if (region == null) {
            text.setColor(BUILDING);
            text.setTextSize(20);
            c.drawText(Lang.t("карта загружается…", "map loading…"), 150, top + 60, text);
        } else {
            meX = (float) Geo.east(region.lat0, region.lon0, lon);
            meY = (float) Geo.north(region.lat0, lat);
            float range = view == VIEW_TOP ? (420 / scale) : (float) Math.min(600, camR * 2.6);
            float bRange = view == VIEW_TOP ? range : (float) Math.min(range, camR * 1.6);
            // buildings first, then streets on top
            for (MapStore.Shape s : region.shapes) {
                if (s.f.kind != MapFeature.BUILDING || !near(s, bRange)) continue;
                drawShape(c, s.f.xy, true, BUILDING, 1.5f, view == VIEW_FORWARD ? height(s.f) : 0);
            }
            for (MapStore.Shape s : region.shapes) {
                if (s.f.kind == MapFeature.BUILDING || !near(s, range)) continue;
                boolean path = s.f.kind == MapFeature.PATH;
                float w = view == VIEW_TOP ? (path ? 1.5f : 3f) : (path ? 1f : 2f);
                drawShape(c, s.f.xy, false, STREET, w, 0);
            }
            MapStore.Route r = store.route;
            if (r != null && r.agree && r.xy.length >= 4) {
                float ox = (float) Geo.east(region.lat0, region.lon0, r.lon0);
                float oy = (float) Geo.north(region.lat0, r.lat0);
                int[] xy = new int[r.xy.length];
                for (int i = 0; i + 1 < xy.length; i += 2) {
                    xy[i] = Math.round(r.xy[i] + ox);
                    xy[i + 1] = Math.round(r.xy[i + 1] + oy);
                }
                drawShape(c, xy, false, GREEN, view == VIEW_TOP ? 7 : 5, 0);
                for (int[] d : r.dashed) {
                    int[] dxy = new int[d.length];
                    for (int i = 0; i + 1 < d.length; i += 2) {
                        dxy[i] = Math.round(d[i] + ox);
                        dxy[i + 1] = Math.round(d[i + 1] + oy);
                    }
                    drawDashed(c, dxy, view == VIEW_TOP ? 7 : 5);
                }
            }
            for (int sk = 0; sk + 1 < stopPts.length; sk += 2) {
                float[] sp = screen((float) Geo.east(region.lat0, region.lon0, stopPts[sk + 1]),
                        (float) Geo.north(region.lat0, stopPts[sk]), 0);
                if (sp == null) continue;
                drawStop(c, sp[0], sp[1], stopNames[sk / 2]);
            }
            if (r != null && !Double.isNaN(r.destLat)) {
                float[] d = screen((float) Geo.east(region.lat0, region.lon0, r.destLon),
                        (float) Geo.north(region.lat0, r.destLat), 0);
                if (d != null) drawFlag(c, d[0], d[1]);
            }
            labelled.clear();
            if (streetNames) streetLabels(c, region, range);
            if (houseNumbers) houseLabels(c, region, drive);
        }
        drawMe(c);
        drawNorth(c, course, headingSource);
        MapStore.Route rr = store.route;
        if (rr != null && !rr.agree && headingSource != kz.rokid.navshared.HeadingFusion.SRC_NONE) {
            text.setTextSize(18);
            String msg = Lang.t("линия пути недоступна: идите по стрелкам", "no route line: follow the arrows");
            Paint bg = new Paint();
            bg.setColor(Color.BLACK);
            c.drawRect(8, top + 2, 16 + text.measureText(msg) + 8, top + 28, bg);
            text.setColor(GREEN);
            c.drawText(msg, 16, top + 21, text);
        }
        if (showScale) drawScale(c, view, zoom, drive);
        c.restore();
    }

    private boolean near(MapStore.Shape s, float range) {
        return s.maxX >= meX - range && s.minX <= meX + range && s.maxY >= meY - range && s.minY <= meY + range;
    }

    private static int height(MapFeature f) {
        return f.height > 0 ? Math.min(f.height, 60) : 9;
    }

    // ---- projection -----------------------------------------------------------------------

    /** World meters (region frame) to view frame: rx right, ry forward along the course. */
    private float rx(float x, float y) {
        double dx = x - meX;
        double dy = y - meY;
        return (float) (dx * cos - dy * sin);
    }

    private float ry(float x, float y) {
        double dx = x - meX;
        double dy = y - meY;
        return (float) (dx * sin + dy * cos);
    }

    private float topX(float rx) {
        return CX + rx * scale;
    }

    private float topY(float ry) {
        return meRow - ry * scale;
    }

    /** Depth of a view-frame point in front of the 3D camera, meters. */
    private float depth(float ry, float h) {
        double dy = ry - camA + camR * cosT;
        double dz = h - camR * sinT;
        return (float) (dy * cosT - dz * sinT);
    }

    private float fwdX(float rx, float ry, float h) {
        return CX + FOCAL * rx / depth(ry, h);
    }

    private float fwdY(float ry, float h) {
        double dy = ry - camA + camR * cosT;
        double dz = h - camR * sinT;
        double v = dy * sinT + dz * cosT;
        return (float) (cy - FOCAL * v / depth(ry, h));
    }

    /** Draws a polyline (or closed ring); in forward view a building also gets roof and walls. */
    /** A dashed route part: black over the solid line, then 14 m green dashes. */
    private void drawDashed(Canvas c, int[] xy, float width) {
        drawShape(c, xy, false, Color.BLACK, width + 2, 0);
        for (int i = 0; i + 3 < xy.length; i += 2) {
            float x0 = xy[i], y0 = xy[i + 1], x1 = xy[i + 2], y1 = xy[i + 3];
            float len = (float) Math.hypot(x1 - x0, y1 - y0);
            int steps = Math.max(1, (int) (len / 14));
            for (int k = 0; k < steps; k += 2) {
                float t0 = (float) k / steps, t1 = Math.min(1f, (float) (k + 1) / steps);
                drawShape(c, new int[] {Math.round(x0 + (x1 - x0) * t0), Math.round(y0 + (y1 - y0) * t0),
                        Math.round(x0 + (x1 - x0) * t1), Math.round(y0 + (y1 - y0) * t1)}, false, GREEN, width - 2, 0);
            }
        }
    }

    /** A stop: a ring with a dot and its name on a black patch. */
    private void drawStop(Canvas c, float x, float y, String name) {
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        c.drawCircle(x, y, 12, p);
        p.setColor(Color.rgb(140, 255, 140));
        c.drawCircle(x, y, 8, p);
        p.setColor(Color.BLACK);
        c.drawCircle(x, y, 4, p);
        if (name == null || name.length() == 0) return;
        text.setTextSize(19);
        float w = text.measureText(name);
        float lx = Math.max(6, Math.min(474 - w, x + 26)); // clear of the "me" arrow at a stop stage
        float ly = Math.max(top + 22, y - 14);
        p.setColor(Color.BLACK);
        c.drawRect(lx - 3, ly - 18, lx + w + 3, ly + 5, p);
        text.setColor(Color.rgb(140, 255, 140));
        c.drawText(name, lx, ly, text);
    }

    private void drawShape(Canvas c, int[] xy, boolean closed, int color, float width, int h) {
        line.setColor(color);
        line.setStrokeWidth(width);
        int n = xy.length / 2;
        if (n < 2) return;
        if (view == VIEW_TOP) {
            path.reset();
            for (int i = 0; i < n; i++) {
                float rxv = rx(xy[2 * i], xy[2 * i + 1]);
                float ryv = ry(xy[2 * i], xy[2 * i + 1]);
                if (i == 0) path.moveTo(topX(rxv), topY(ryv));
                else path.lineTo(topX(rxv), topY(ryv));
            }
            if (closed) path.close();
            c.drawPath(path, line);
            return;
        }
        int segs = closed ? n : n - 1;
        for (int i = 0; i < segs; i++) {
            int j = (i + 1) % n;
            segment3d(c, xy[2 * i], xy[2 * i + 1], xy[2 * j], xy[2 * j + 1], 0);
            if (h > 0) segment3d(c, xy[2 * i], xy[2 * i + 1], xy[2 * j], xy[2 * j + 1], h);
        }
        if (h > 0) {
            line.setStrokeWidth(1);
            for (int i = 0; i < n; i++) {
                float a = rx(xy[2 * i], xy[2 * i + 1]);
                float b = ry(xy[2 * i], xy[2 * i + 1]);
                if (depth(b, 0) < NEAR || depth(b, h) < NEAR) continue;
                c.drawLine(fwdX(a, b, 0), fwdY(b, 0), fwdX(a, b, h), fwdY(b, h), line);
            }
        }
    }

    /** One segment at height h in perspective, clipped to the near plane. */
    private void segment3d(Canvas c, float x0, float y0, float x1, float y1, float h) {
        float ax = rx(x0, y0);
        float ay = ry(x0, y0);
        float bx = rx(x1, y1);
        float by = ry(x1, y1);
        float za = depth(ay, h);
        float zb = depth(by, h);
        if (za < NEAR && zb < NEAR) return;
        // depth is linear along the segment, so clip by interpolating the world points
        if (za < NEAR) {
            float t = (NEAR - za) / (zb - za);
            ax = ax + (bx - ax) * t;
            ay = ay + (by - ay) * t;
        } else if (zb < NEAR) {
            float t = (NEAR - zb) / (za - zb);
            bx = bx + (ax - bx) * t;
            by = by + (ay - by) * t;
        }
        c.drawLine(fwdX(ax, ay, h), fwdY(ay, h), fwdX(bx, by, h), fwdY(by, h), line);
    }

    /** Screen point for a world point, or null if it is not drawable. */
    private float[] screen(float x, float y, float h) {
        float a = rx(x, y);
        float b = ry(x, y);
        float sx;
        float sy;
        if (view == VIEW_TOP) {
            sx = topX(a);
            sy = topY(b);
        } else {
            if (depth(b, h) < NEAR * 2) return null;
            sx = fwdX(a, b, h);
            sy = fwdY(b, h);
        }
        if (sx < 10 || sx > 470 || sy < top + 14 || sy > 636) return null;
        return new float[] {sx, sy};
    }

    // ---- labels ---------------------------------------------------------------------------

    private void streetLabels(Canvas c, MapStore.Region region, float range) {
        text.setColor(LABEL);
        int count = 0;
        for (MapStore.Shape s : region.shapes) {
            if (count >= 6) break;
            MapFeature f = s.f;
            if (f.kind != MapFeature.STREET || f.label == null || labelled.contains(f.label) || !near(s, range)) continue;
            // walk along the street in ~15 m steps; label at the visible point closest to the
            // middle of the view, with the angle of the local direction on screen
            float best = Float.MAX_VALUE;
            float[] at = null;
            float angle = 0;
            for (int i = 0; i + 3 < f.xy.length; i += 2) {
                float x0 = f.xy[i], y0 = f.xy[i + 1], x1 = f.xy[i + 2], y1 = f.xy[i + 3];
                float len = (float) Math.hypot(x1 - x0, y1 - y0);
                int steps = Math.max(1, (int) (len / 15));
                for (int k = 0; k < steps; k++) {
                    float t0 = (float) k / steps;
                    float t1 = (float) (k + 1) / steps;
                    float[] p0 = screen(x0 + (x1 - x0) * t0, y0 + (y1 - y0) * t0, 0);
                    float[] p1 = screen(x0 + (x1 - x0) * t1, y0 + (y1 - y0) * t1, 0);
                    if (p0 == null || p1 == null) continue;
                    float mx = (p0[0] + p1[0]) / 2;
                    float my = (p0[1] + p1[1]) / 2;
                    float d = Math.abs(mx - CX) + Math.abs(my - (top + bottomY) / 2f) * 0.5f;
                    if (d < best) {
                        best = d;
                        at = new float[] {mx, my};
                        angle = (float) Math.toDegrees(Math.atan2(p1[1] - p0[1], p1[0] - p0[0]));
                    }
                }
            }
            if (at == null) continue;
            if (angle > 90) angle -= 180;
            else if (angle < -90) angle += 180;
            if (view == VIEW_FORWARD) angle = Math.max(-25, Math.min(25, angle));
            text.setTextSize(view == VIEW_TOP ? 17 : 15);
            float w = text.measureText(f.label);
            c.save();
            c.rotate(angle, at[0], at[1]);
            c.drawText(f.label, at[0] - w / 2, at[1] - 5, text);
            c.restore();
            labelled.add(f.label);
            count++;
        }
    }

    private void houseLabels(Canvas c, MapStore.Region region, boolean drive) {
        float maxDist = view == VIEW_TOP ? (drive ? 120 : 90) : (drive ? 80 : 50);
        text.setColor(LABEL);
        int count = 0;
        for (MapStore.Shape s : region.shapes) {
            if (count >= 25) break;
            MapFeature f = s.f;
            if (f.kind != MapFeature.BUILDING || f.label == null) continue;
            float dx = s.cx - meX;
            float dy = s.cy - meY;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d > maxDist) continue;
            float[] p = screen(s.cx, s.cy, view == VIEW_FORWARD ? height(f) : 0);
            if (p == null) continue;
            text.setTextSize(view == VIEW_TOP ? 14 : Math.max(11, 18 - d / 8));
            float w = text.measureText(f.label);
            c.drawText(f.label, p[0] - w / 2, p[1] + 5, text);
            count++;
        }
    }

    /** Shown for a few seconds after a zoom change. */
    private void drawScale(Canvas c, int view, int zoom, boolean drive) {
        float[] steps = drive ? ZOOM_DRIVE : ZOOM_WALK;
        text.setColor(GREEN);
        text.setTextSize(18);
        // near the top of the map: the strip at the lower edge may be out of sight
        float y0 = top + 84; // under the north mark
        if (view == VIEW_TOP) {
            int m = scaleBarMeters(scale);
            float len = m * scale;
            line.setColor(GREEN);
            line.setStrokeWidth(3);
            c.drawLine(464 - len, y0 + 16, 464, y0 + 16, line);
            c.drawLine(464 - len, y0 + 8, 464 - len, y0 + 20, line);
            c.drawLine(464, y0 + 8, 464, y0 + 20, line);
            String t = m + Lang.t(" м", " m");
            c.drawText(t, 464 - text.measureText(t), y0, text);
        }
        // zoom position as dots: filled up to the current step
        float x = 16;
        for (int i = 0; i < steps.length; i++) {
            line.setStrokeWidth(2);
            line.setColor(GREEN);
            Paint p = i <= zoom ? fill() : line;
            c.drawCircle(x + 6, y0 + 12, 5, p);
            x += 18;
        }
    }

    private Paint fillPaint;

    private Paint fill() {
        if (fillPaint == null) {
            fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(GREEN);
        }
        return fillPaint;
    }

    /**
     * North mark in the top right corner of the map (arrow + «С»), and while the heading is
     * still unknown a hint that the map turns once moving.
     */
    private void drawNorth(Canvas c, int course, int source) {
        float x = 444;
        float y = top + 44;
        double h = Math.toRadians(course < 0 ? 0 : course);
        // world north (0, 1) in the view frame: rx = -sin, ry = cos; screen up = -ry
        float dx = (float) -Math.sin(h);
        float dy = (float) -Math.cos(h);
        line.setColor(LABEL);
        line.setStrokeWidth(2);
        c.drawCircle(x, y, 16, line);
        path.reset();
        path.moveTo(x + dx * 13, y + dy * 13);
        path.lineTo(x - dy * 5 - dx * 4, y + dx * 5 - dy * 4);
        path.lineTo(x + dy * 5 - dx * 4, y - dx * 5 - dy * 4);
        path.close();
        c.drawPath(path, fill());
        text.setColor(LABEL);
        text.setTextSize(15);
        c.drawText(Lang.t("С", "N"), x + dx * 26 - 5, y + dy * 26 + 5, text);
        if (source == kz.rokid.navshared.HeadingFusion.SRC_NONE) {
            text.setTextSize(17);
            String hint = Lang.t("север вверху: пройдитесь или возьмите телефон", "north up: walk a bit or take the phone");
            c.drawText(hint, 16, top + 20, text);
        }
    }

    /** Own position: a large bright arrow with a black rim, so it stands out over roads and the line. */
    private void drawMe(Canvas c) {
        float x = CX;
        float y = meRow;
        float sq = view == VIEW_TOP ? 1f : (float) (0.7 + 0.3 * sinT); // lies on the ground, but stays big
        float k = 1.6f;
        // a black disc first: a gap in the route line and streets around the mark
        Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
        hole.setStyle(Paint.Style.FILL);
        hole.setColor(Color.BLACK);
        c.drawCircle(x, y, 30, hole);
        path.reset();
        path.moveTo(x, y - 16 * k * sq);
        path.lineTo(x - 12 * k, y + 11 * k * sq);
        path.lineTo(x, y + 4 * k * sq);
        path.lineTo(x + 12 * k, y + 11 * k * sq);
        path.close();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(7);
        p.setColor(Color.BLACK);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(140, 255, 140)); // brighter than the route line
        c.drawPath(path, p);
    }

    private void drawFlag(Canvas c, float x, float y) {
        line.setColor(GREEN);
        line.setStrokeWidth(3);
        c.drawLine(x, y, x, y - 26, line);
        path.reset();
        path.moveTo(x, y - 26);
        path.lineTo(x + 18, y - 20);
        path.lineTo(x, y - 14);
        path.close();
        c.drawPath(path, fill());
    }

    /**
     * Whole route, north up, fitted to the screen: start (me) and destination marked, OsmAnd's
     * route line when the bridge says it matches, else a straight dashed hint to the target.
     */
    void drawOverview(Canvas c, MapStore store, double lat, double lon, float top, int leftDist) {
        MapStore.Route r = store.route;
        if (r == null || Double.isNaN(r.destLat)) return;
        double minX = 0, maxX = 0, minY = 0, maxY = 0;
        double dx = Geo.east(lat, lon, r.destLon);
        double dy = Geo.north(lat, r.destLat);
        minX = Math.min(minX, dx); maxX = Math.max(maxX, dx);
        minY = Math.min(minY, dy); maxY = Math.max(maxY, dy);
        double ox = Geo.east(lat, lon, r.lon0);
        double oy = Geo.north(lat, r.lat0);
        boolean line = r.agree && r.xy.length >= 4;
        if (line) {
            for (int i = 0; i + 1 < r.xy.length; i += 2) {
                double x = r.xy[i] + ox;
                double y = r.xy[i + 1] + oy;
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            }
        }
        float boxTop = top + 40;
        float wb = kz.rokid.navshared.MapLayout.bottom(viewBottom);
        boolean line0 = r.agree && r.xy.length >= 4;
        float hintY = wb - 8; // the dashed-line hint sits at the window's lower edge
        float boxBottom = line0 ? wb - 30 : hintY - 48; // room for the labels below the route
        float boxH = boxBottom - boxTop;
        double w = Math.max(50, maxX - minX);
        double h = Math.max(50, maxY - minY);
        final double sc = Math.min(430 / w, boxH / h);
        final double cxw = (minX + maxX) / 2;
        final double cyw = (minY + maxY) / 2;
        final float midY = boxTop + boxH / 2;
        c.save();
        c.clipRect(0, top, 480, wb);
        for (int layer = 0; layer < 2; layer++) {
        MapStore.Region region = layer == 0 ? store.overview : store.region;
        if (region != null) {
            double rx0 = Geo.east(lat, lon, region.lon0);
            double ry0 = Geo.north(lat, region.lat0);
            this.line.setColor(BUILDING);
            this.line.setStrokeWidth(1.5f);
            for (MapStore.Shape s : region.shapes) {
                if (s.f.kind == MapFeature.BUILDING) continue;
                int[] xy = s.f.xy;
                for (int i = 0; i + 3 < xy.length; i += 2) {
                    c.drawLine((float) (240 + (xy[i] + rx0 - cxw) * sc), (float) (midY - (xy[i + 1] + ry0 - cyw) * sc),
                            (float) (240 + (xy[i + 2] + rx0 - cxw) * sc), (float) (midY - (xy[i + 3] + ry0 - cyw) * sc),
                            this.line);
                }
            }
        }
        }
        float mx = (float) (240 + (0 - cxw) * sc);
        float my = (float) (midY + cyw * sc);
        float fx = (float) (240 + (dx - cxw) * sc);
        float fy = (float) (midY - (dy - cyw) * sc);
        this.line.setColor(GREEN);
        this.line.setStrokeWidth(6);
        if (line) {
            for (int i = 0; i + 3 < r.xy.length; i += 2) {
                c.drawLine((float) (240 + (r.xy[i] + ox - cxw) * sc), (float) (midY - (r.xy[i + 1] + oy - cyw) * sc),
                        (float) (240 + (r.xy[i + 2] + ox - cxw) * sc), (float) (midY - (r.xy[i + 3] + oy - cyw) * sc),
                        this.line);
            }
            for (int[] d : r.dashed) { // metro / straight walks: black gaps in the line
                Paint gap = new Paint();
                gap.setColor(Color.BLACK);
                gap.setStrokeWidth(4);
                for (int i = 0; i + 3 < d.length; i += 2) {
                    float x0 = (float) (240 + (d[i] + ox - cxw) * sc), y0 = (float) (midY - (d[i + 1] + oy - cyw) * sc);
                    float x1 = (float) (240 + (d[i + 2] + ox - cxw) * sc), y1 = (float) (midY - (d[i + 3] + oy - cyw) * sc);
                    float len = (float) Math.hypot(x1 - x0, y1 - y0);
                    int steps = Math.max(1, (int) (len / 8));
                    for (int k = 1; k < steps; k += 2) {
                        float t0 = (float) k / steps, t1 = Math.min(1f, (float) (k + 1) / steps);
                        c.drawLine(x0 + (x1 - x0) * t0, y0 + (y1 - y0) * t0, x0 + (x1 - x0) * t1, y0 + (y1 - y0) * t1, gap);
                    }
                }
            }
        } else {
            this.line.setStrokeWidth(2);
            int n = 14;
            for (int i = 0; i < n; i += 2) {
                c.drawLine(mx + (fx - mx) * i / n, my + (fy - my) * i / n,
                        mx + (fx - mx) * (i + 1) / n, my + (fy - my) * (i + 1) / n, this.line);
            }
        }
        c.drawCircle(mx, my, 9, fill());
        drawFlag(c, fx, fy);
        text.setColor(GREEN);
        text.setTextSize(19);
        String startLabel = this.startLabel != null ? this.startLabel : Lang.t("я", "me");
        float sw = text.measureText(startLabel);
        float sx = mx + 12 + sw > 474 ? mx - 12 - sw : mx + 12; // never cut at the right edge
        c.drawText(startLabel, Math.max(6, sx), Math.min(my + 22, (line ? wb : hintY - 22) - 4), text);
        // label on a black patch above the flag, on the side away from where the line arrives
        float lw = text.measureText(Lang.t("цель", "goal"));
        float ax = fx, ay = fy;
        if (line && r.xy.length >= 4) {
            int k = r.xy.length - 4; // second-to-last point: where the line comes from
            ax = (float) (240 + (r.xy[k] + ox - cxw) * sc);
            ay = (float) (midY - (r.xy[k + 1] + oy - cyw) * sc);
        } else {
            ax = mx;
            ay = my;
        }
        float lx = ax > fx ? fx - lw - 10 : fx + 22;
        float ly = ay < fy ? fy + 28 : fy - 32;
        lx = Math.max(6, Math.min(474 - lw, lx)); // never cut at the screen edges
        ly = Math.max(top + 64, Math.min((line ? wb : hintY - 22) - 8, ly)); // never over the hint line
        Paint bg = new Paint();
        bg.setColor(Color.BLACK);
        c.drawRect(lx - 4, ly - 19, lx + lw + 4, ly + 5, bg);
        c.drawText(Lang.t("цель", "goal"), lx, ly, text);
        text.setColor(LABEL);
        text.setTextSize(20);
        if (!Lang.t("старт", "start").equals(startLabel)) { // the preview says it in its own header
            String head = Lang.t("весь маршрут", "whole route") + (leftDist > 0 ? " · " + Fmt.distance(leftDist) : "") + Lang.t(" · север вверху", " · north up");
            c.drawRect(10, top + 6, 22 + text.measureText(head), top + 33, bg); // never over the roads
            c.drawText(head, 16, top + 26, text);
        }
        if (!line) {
            text.setTextSize(17);
            Paint hb = new Paint();
            hb.setColor(Color.BLACK);
            c.drawRect(0, hintY - 18, 480, wb, hb);
            text.setColor(LABEL);
            c.drawText(Lang.t("пунктир: прямо на цель, путь ведёт OsmAnd", "dashed: straight to the goal, OsmAnd guides the way"), 16, hintY, text);
        }
        c.restore();
    }
}
