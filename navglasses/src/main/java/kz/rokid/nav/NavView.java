package kz.rokid.nav;

import kz.rokid.navshared.Lang;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import kz.rokid.navshared.Fmt;
import kz.rokid.navshared.Geo;
import kz.rokid.navshared.Maneuver;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Navigation HUD for the 480x640 green display. All text stays in the upper half;
 * the lower half is left empty so the road stays visible.
 */
final class NavView extends View {

    static final int MODE_WALK = 0;
    static final int MODE_DRIVE = 1;

    private static final int GREEN = Color.rgb(60, 255, 90);
    private static final int DIM = Color.rgb(30, 150, 50);
    private static final int FAINT = Color.rgb(20, 90, 30);
    /** Data older than this is shown as stale. */
    private static final long STALE_MS = 8000;

    // state, set from the activity on the main thread
    int mode = MODE_WALK;
    /** Bicycle: walk layout and zoom, its own name and route profile. */
    boolean bike;
    boolean linked;
    String linkProblem;
    NavMessage last;
    long lastAt;
    boolean menuOpen;
    /** Still preview of a route from a far start (nothing guided); closes with a tap. */
    boolean previewOn;
    double previewLat, previewLon;
    String previewText = "";
    String previewWhy = "";
    java.util.List<kz.rokid.navshared.PreviewStages.Stage> previewStages = new java.util.ArrayList<kz.rokid.navshared.PreviewStages.Stage>();
    /** 0 = whole route, 1..n = stage n-1 (wheel / swipe). */
    int previewStage;
    long previewStageAt;
    /** Kept for the whole process: coming back to the app shows map and route at once. */
    private static final MapStore SHARED_STORE = new MapStore();
    final MapStore store = SHARED_STORE;
    int mapView = MapRenderer.VIEW_TOP;
    boolean streetNames = true;
    boolean houseNumbers = true;
    int zoomWalk = MapRenderer.DEFAULT_ZOOM_WALK;
    int zoomDrive = MapRenderer.DEFAULT_ZOOM_DRIVE;
    long zoomChangedAt;
    final MapRenderer renderer = new MapRenderer();
    final List<String> menuItems = new ArrayList<String>();
    int menuIndex;
    VoiceRoute voice;
    /** Walk / drive follows OsmAnd's active profile. */
    boolean modeAuto = true;
    String osmProfile;
    private long batteryAt;
    private int glassesBattery = -1;
    int tilt = MapRenderer.DEFAULT_TILT;
    int rotateMode = kz.rokid.navshared.HeadingFusion.MODE_HEAD;
    final kz.rokid.navshared.HeadingFusion fusion = new kz.rokid.navshared.HeadingFusion();
    /** Head pitch moves the 3D camera when the tilt setting is «по голове». */
    final kz.rokid.navshared.PitchCamera pitchCam = new kz.rokid.navshared.PitchCamera();
    /** Top of the map below the (compact) guidance block. */
    static final int MAP_TOP = 196;
    /** Whole-route overview is shown until this time (new destination, or menu «Весь маршрут»). */
    long overviewUntil;
    private long overviewSeenAt;
    private String note;
    private long noteAt;

    /** Short hint at the top for a few seconds. */
    void toast(String text) {
        note = text;
        noteAt = System.currentTimeMillis();
    }

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
    private final Typeface normal = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);

    NavView(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);
        setKeepScreenOn(true);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        float s = w / 480f; // layout is designed for 480 px wide
        c.save();
        c.scale(s, s);
        long now = System.currentTimeMillis();
        boolean stale = last == null || now - lastAt > STALE_MS;
        boolean menu = menuOpen;

        String modeName = (mode == MODE_DRIVE ? Lang.t("НА МАШИНЕ", "BY CAR") : bike ? Lang.t("НА ВЕЛОСИПЕДЕ", "BY BIKE") : Lang.t("ПЕШКОМ", "ON FOOT"))
                + (modeAuto ? " · OsmAnd" : "");
        boolean preview = previewOn && !menu && (voice == null || !voice.isOpen());
        if (preview) {
            renderer.viewBottom = getHeight() / s;
            previewMapOk = drawPreviewMap(c, now);
        } else if (!menu && (voice == null || !voice.isOpen()) && linked && last != null && mapView != MapRenderer.VIEW_OFF && last.has(NavKeys.LAT)
                && !last.getBool(NavKeys.ARRIVED)) {
            int heading = fusion.heading(rotateMode, now);
            if (store.newDestAt > overviewSeenAt) { // new destination: show the whole route first
                overviewSeenAt = store.newDestAt;
                overviewUntil = now + 7000;
            }
            renderer.viewBottom = getHeight() / s;
            if (now < overviewUntil && store.route != null && !Double.isNaN(store.route.destLat)) {
                renderer.drawOverview(c, store, Geo.fromE6(last.getInt(NavKeys.LAT, 0)),
                        Geo.fromE6(last.getInt(NavKeys.LON, 0)), MAP_TOP,
                        last.getInt(NavKeys.LEFT_DIST, -1));
            } else {
                renderer.draw(c, store, mapView, Geo.fromE6(last.getInt(NavKeys.LAT, 0)),
                    Geo.fromE6(last.getInt(NavKeys.LON, 0)), heading,
                    mode == MODE_DRIVE, MAP_TOP, streetNames, houseNumbers,
                    mode == MODE_DRIVE ? zoomDrive : zoomWalk, now - zoomChangedAt < 3000,
                    tilt >= MapRenderer.TILTS.length ? pitchCam.tilt(MapRenderer.HEAD_BASE_TILT) : MapRenderer.TILTS[tilt],
                    fusion.source());
            }
        }
        if ((voice == null || !voice.isOpen()) && !menu) drawBattery(c, now);
        if (voice != null && voice.isOpen()) {
            drawVoice(c);
        } else if (menu) {
            drawMenu(c);
        } else if (preview) {
            drawPreviewText(c);
        } else if (linked && last == null) {
            header(c, modeName, "");
            big(c, Lang.t("Телефон найден", "Phone found"), 120);
            line(c, Lang.t("жду данные от моста…", "waiting for the bridge…"), 170, 30, DIM, false);
        } else if (!linked || last == null) {
            header(c, modeName, "");
            big(c, Lang.t("Нет связи", "No link"), 120);
            line(c, Lang.t("Запустите мост на телефоне", "Start the bridge on the phone"), 170, 32, GREEN, false);
            float y = 225;
            String detail = linkProblem != null ? linkProblem : Lang.t("«Мост навигации» не отвечает", "«Navigation bridge» doesn't answer");
            for (String l : detail.split("\n")) {
                line(c, l, y, 22, DIM, false);
                y += 30;
            }
        } else {
            String osm = last.get(NavKeys.OSMAND, "wait");
            if (last.has(NavKeys.TRANSIT_1)) {
                drawTransit(c, stale);
            } else if (last.getBool(NavKeys.ARRIVED)) {
                header(c, modeName, "");
                big(c, Lang.t("Вы на месте", "You have arrived"), 86);
                speedLine(c, 150);
            } else if (!last.getBool(NavKeys.ACTIVE)) {
                header(c, modeName, stale ? Lang.t("нет данных", "no data") : "");
                if ("none".equals(osm)) {
                    big(c, Lang.t("Нет OsmAnd", "No OsmAnd"), 84);
                    line(c, Lang.t("Установите OsmAnd+ на телефон", "Install OsmAnd+ on the phone"), 120, 22, DIM, false);
                } else if ("off".equals(osm)) {
                    big(c, Lang.t("OsmAnd закрыт", "OsmAnd closed"), 84);
                    line(c, Lang.t("Разрешите «Мост навигации»:", "Allow «Мост навигации»:"), 120, 22, DIM, false);
                    line(c, Lang.t("OsmAnd → Меню → Плагины", "OsmAnd → Menu → Plugins"), 148, 22, DIM, false);
                } else if ("noloc".equals(osm)) {
                    big(c, Lang.t("Нет доступа", "No access"), 84);
                    line(c, Lang.t("OsmAnd → Меню → Плагины →", "OsmAnd → Menu → Plugins →"), 120, 22, DIM, false);
                    line(c, Lang.t("«Мост навигации» → «Моя позиция»", "«Мост навигации» → «My location»"), 148, 22, DIM, false);
                } else if ("wait".equals(osm)) {
                    big(c, Lang.t("Жду OsmAnd…", "Waiting for OsmAnd…"), 84);
                } else {
                    big(c, Lang.t("Маршрута нет", "No route"), 100);
                    line(c, Lang.t("Постройте маршрут в OsmAnd", "Plan a route in OsmAnd"), 130, 22, DIM, false);
                    line(c, Lang.t("и нажмите «Старт»", "and press «Start»"), 156, 22, DIM, false);
                }
                speedLine(c, 188);
            } else {
                drawGuidance(c, modeName, stale);
            }
        }
        if (note != null && now - noteAt < 5000 && !menu && (voice == null || !voice.isOpen())) {
            // at the top of the map window, under the arrow, distance and texts (it lay over them)
            text.setTypeface(normal);
            text.setTextSize(22);
            java.util.List<String> nl = breakLines(note, 22, 448, normal);
            float ny = MAP_TOP + 30;
            Paint nb = new Paint();
            nb.setColor(Color.BLACK);
            c.drawRect(0, ny - 26, 480, ny - 26 + nl.size() * 28 + 10, nb);
            text.setColor(GREEN);
            for (String l : nl) {
                c.drawText(l, 16, ny, text);
                ny += 28;
            }
            postInvalidateDelayed(1000);
        }
        c.restore();
        // keep the clock-based fields (stale marker) fresh
        postInvalidateDelayed(1000);
    }

    /**
     * Compact guidance above the map: line 1 (top, y 22) mode + battery icons; line 2 place,
     * distance and time left; then a small arrow with the distance to the turn, the turn text,
     * street and the turn after. The map starts at MAP_TOP.
     */
    private void drawGuidance(Canvas c, String modeName, boolean stale) {
        NavMessage m = last;
        int dist = m.getInt(NavKeys.DIST, -1);
        int turn = m.getInt(NavKeys.TURN, Maneuver.C);
        int exit = m.getInt(NavKeys.EXIT, 0);
        int ld = m.getInt(NavKeys.LEFT_DIST, -1);
        int lt = m.getInt(NavKeys.LEFT_TIME, -1);
        String eta = m.get(NavKeys.ETA);
        String street = m.get(NavKeys.STREET);
        boolean drive = mode == MODE_DRIVE;

        text.setTypeface(bold);
        text.setTextSize(18);
        text.setColor(DIM);
        c.drawText(modeName, 16, 22, text);

        String dn = m.get(NavKeys.DEST_NAME);
        String rest = stale ? Lang.t("нет данных", "no data")
                : join(ld >= 0 ? Lang.t("до цели ", "to goal ") + Fmt.distance(ld) : null,
                        drive && eta != null ? Lang.t("приб. ", "arr. ") + eta : lt >= 0 ? Fmt.duration(lt) : null);
        String tail = rest != null ? rest : "";
        String place = dn != null && dn.length() > 0 ? dn : null;
        text.setTypeface(normal);
        text.setColor(stale ? DIM : GREEN);
        text.setTextSize(20);
        String l2 = place != null ? "→ " + place + " · " + tail : tail;
        // shorten the place name, never the distance and time
        while (place != null && place.length() > 4 && text.measureText(l2) > 448) {
            place = place.substring(0, place.length() - 2);
            l2 = "→ " + place + "… · " + tail;
        }
        c.drawText(l2, 16, 50, text);

        int color = stale ? DIM : GREEN;
        drawArrow(c, Maneuver.arrow(turn), 16, 62, 70, color,
                Maneuver.arrow(turn) == Maneuver.Arrow.ROUNDABOUT ? exit : 0);
        float tx = 100;
        text.setColor(color);
        text.setTypeface(bold);
        String ds = Fmt.distance(dist);
        text.setTextSize(fit(ds, 44, drive ? 220 : 360, bold));
        c.drawText(ds, tx, 102, text);
        if (drive) speedSmall(c, 102);
        line(c, Maneuver.text(turn, exit), tx, 130, 22, color, false, tx);
        float y = 158;
        if (street != null && street.length() > 0) {
            text.setTypeface(bold);
            text.setTextSize(fit(street, 22, 448 - tx + 84, bold));
            text.setColor(color);
            c.drawText(street, tx, y, text);
            y += 26;
        }
        int nextTurn = m.getInt(NavKeys.NEXT_TURN, -1);
        if (nextTurn > 0 && !stale && y < MAP_TOP - 4) {
            int nd = m.getInt(NavKeys.NEXT_DIST, -1);
            String then = Lang.t("затем ", "then ") + Maneuver.glyph(nextTurn) + " " + Maneuver.text(nextTurn, 0)
                    + (nd >= 0 ? Lang.t(" через ", " in ") + Fmt.distance(nd) : "");
            line(c, then, tx, Math.min(y, MAP_TOP - 6), 18, DIM, false, tx);
        }
    }

    /**
     * Public transport trip: the top line as in guidance (place, distance, time), then two short
     * lines from the phone («К остановке «X» · 250 м» / «Автобус 65 → Y»); the rest is map.
     */
    private void drawTransit(Canvas c, boolean stale) {
        NavMessage m = last;
        text.setTypeface(bold);
        text.setTextSize(18);
        text.setColor(DIM);
        c.drawText(Lang.t("ТРАНСПОРТ", "TRANSIT"), 16, 22, text);
        int ld = m.getInt(NavKeys.LEFT_DIST, -1);
        int lt = m.getInt(NavKeys.LEFT_TIME, -1);
        String tail = stale ? Lang.t("нет данных", "no data") : join(ld >= 0 ? Lang.t("до цели ", "to goal ") + Fmt.distance(ld) : null, lt >= 0 ? "~" + Fmt.duration(lt) : null);
        String place = m.get(NavKeys.DEST_NAME);
        String l2 = place != null && place.length() > 0 ? "→ " + place + (tail != null ? " · " + tail : "") : tail != null ? tail : "";
        text.setTypeface(normal);
        text.setTextSize(20);
        text.setColor(stale ? DIM : GREEN);
        while (place != null && place.length() > 4 && text.measureText(l2) > 448) {
            place = place.substring(0, place.length() - 2);
            l2 = "→ " + place + "… · " + (tail != null ? tail : "");
        }
        c.drawText(l2, 16, 50, text);
        int color = stale ? DIM : GREEN;
        String t1 = m.get(NavKeys.TRANSIT_1, "");
        String t2 = m.get(NavKeys.TRANSIT_2, "");
        text.setTypeface(bold);
        text.setTextSize(fit(t1, 30, 448, bold));
        text.setColor(color);
        c.drawText(t1, 16, 88, text);
        if (t2.length() > 0) {
            text.setTypeface(normal);
            text.setTextSize(fit(t2, 24, 448, normal));
            c.drawText(t2, 16, 120, text);
        }
    }

    private boolean previewMapOk;

    /**
     * The preview map: the whole route over main roads, or the map around one stage (streets,
     * buildings, names) as in ordinary navigation. Never the line alone: until the map is
     * there it says so. Returns true when a map was drawn.
     */
    /**
     * A preview opens (go result from the phone). Its roads and maps may come before or after
     * this runs (the link thread stores them, this runs on the main thread), so nothing that
     * arrived is cleared here: a new "ov:" map replaces the old roads itself.
     */
    void startPreview(double startLat, double startLon, String text, String stages, String why) {
        previewLat = startLat;
        previewLon = startLon;
        previewText = text;
        previewWhy = why != null && why.length() > 0 ? why : Lang.t("Просмотр: вы далеко от начала", "Preview: you are far from the start");
        previewStages = kz.rokid.navshared.PreviewStages.decode(stages);
        previewStage = 0;
        previewStageAt = 0;
        previewOn = true;
        overviewUntil = 0;
        previewOpenedAt = System.currentTimeMillis();
    }

    private long retryAt;

    /** Sends to the phone (set by the activity). */
    interface PhoneSender {
        void send(NavMessage m);
    }

    PhoneSender phoneSender;

    /**
     * A missing map is asked for again (a transfer can be lost): the stage cell after 6 s, the
     * main roads after 8 s; then every 10 s. Null when nothing is missing.
     */
    NavMessage previewRetry(long now) {
        if (!previewOn || now - retryAt < 10000) return null;
        int k = Math.min(previewStage, previewStages.size());
        if (k == 0) {
            if (store.overview != null || now - previewOpenedAt < 8000) return null;
            retryAt = now;
            return new NavMessage(NavMessage.TYPE_PREVIEW_AT).put(NavKeys.LAT, Geo.e6(previewLat)).put(NavKeys.LON, Geo.e6(previewLon))
                    .put(NavKeys.OVERVIEW, true);
        }
        kz.rokid.navshared.PreviewStages.Stage st = previewStages.get(k - 1);
        if (store.regionNear(st.lat, st.lon, 450) != null || now - previewStageAt < 6000) return null;
        retryAt = now;
        return new NavMessage(NavMessage.TYPE_PREVIEW_AT).put(NavKeys.LAT, Geo.e6(st.lat)).put(NavKeys.LON, Geo.e6(st.lon))
                .put(NavKeys.AGAIN, true);
    }

    private long previewOpenedAt;

    /** A press closed the preview: straight back to his own map, no leftover overview of it. */
    void endPreview() {
        previewOn = false;
        overviewSeenAt = store.newDestAt; // the preview's line must not trigger the 7 s overview
        overviewUntil = 0;
        store.route = null; // the phone clears it too; don't wait for that
        store.overview = null;
    }

    /** Wheel or swipe in the preview: the next/previous stage; returns the map request for it. */
    NavMessage stepPreview(int dir, long now) {
        int n = previewStages.size();
        if (n == 0) return null;
        int k = Math.max(0, Math.min(n, previewStage + dir)); // 0 = whole route, 1..n = stages
        if (k == previewStage) return null;
        previewStage = k;
        if (k == 0) return null;
        kz.rokid.navshared.PreviewStages.Stage st = previewStages.get(k - 1);
        previewStageAt = now;
        return new NavMessage(NavMessage.TYPE_PREVIEW_AT).put(NavKeys.LAT, Geo.e6(st.lat)).put(NavKeys.LON, Geo.e6(st.lon));
    }

    private boolean drawPreviewMap(Canvas c, long now) {
        int k = previewStage;
        if (k == 0 || previewStages.isEmpty()) {
            // the line, start and finish at once; the main roads join when they arrive
            renderer.startLabel = Lang.t("старт", "start");
            renderer.drawOverview(c, store, previewLat, previewLon, MAP_TOP, -1);
            renderer.startLabel = null;
            return store.overview != null;
        }
        kz.rokid.navshared.PreviewStages.Stage st = previewStages.get(Math.min(k, previewStages.size()) - 1);
        // the phone sends the cells of all stages ahead; the one around this stage
        MapStore.Region r = store.regionNear(st.lat, st.lon, 450);
        boolean have = r != null;
        if (r == null) r = new MapStore.Region(st.lat, st.lon, new java.util.ArrayList<MapStore.Shape>());
        renderer.regionOverride = r;
        // stops of this trip as dots with names; zoom out until the stage, a named street and a
        // stop close by (the change pair) are all in view: a stage is never an empty screen
        int ns = 0;
        for (kz.rokid.navshared.PreviewStages.Stage x : previewStages) if (x.stop.length() > 0) ns++;
        double[] pts = new double[2 * ns];
        String[] names = new String[ns];
        int q = 0;
        double ex = Geo.east(r.lat0, r.lon0, st.lon), ny = Geo.north(r.lat0, st.lat);
        double need = 80;
        for (kz.rokid.navshared.PreviewStages.Stage x : previewStages) {
            if (x.stop.length() == 0) continue;
            pts[2 * q] = x.lat;
            pts[2 * q + 1] = x.lon;
            names[q++] = x.stop;
            double d = Geo.distance(st.lat, st.lon, x.lat, x.lon);
            if (d > 1 && d < 700) need = Math.max(need, d);
        }
        renderer.stopPts = pts;
        renderer.stopNames = names;
        double street = 1e9;
        for (MapStore.Shape sh : r.shapes) {
            if (sh.f.kind != kz.rokid.navshared.MapFeature.STREET || sh.f.label == null) continue;
            int[] xy = sh.f.xy;
            for (int i = 0; i + 3 < xy.length; i += 2) {
                street = Math.min(street, Geo.pointSegment(ex, ny, xy[i], xy[i + 1], xy[i + 2], xy[i + 3]));
            }
        }
        if (street < 900) need = Math.max(need, street + 40);
        float base = MapRenderer.zoomScale(mode == MODE_DRIVE, mode == MODE_DRIVE ? zoomDrive : zoomWalk);
        renderer.scaleOverride = (float) Math.max(0.25, Math.min(base, 170 / need));
        // from above with street names, whatever view he drives with: a stage is for reading the map
        renderer.startLabel = Lang.t("здесь", "here");
        renderer.draw(c, store, MapRenderer.VIEW_TOP, st.lat, st.lon, st.heading, mode == MODE_DRIVE, MAP_TOP, true, houseNumbers,
                mode == MODE_DRIVE ? zoomDrive : zoomWalk, false, 0, kz.rokid.navshared.HeadingFusion.SRC_COURSE);
        renderer.startLabel = null;
        renderer.scaleOverride = 0;
        renderer.stopPts = new double[0];
        renderer.stopNames = new String[0];
        renderer.regionOverride = null;
        return have;
    }

    /** Why it is a preview, the stage (or the whole route), its hint, and how to step. */
    private void drawPreviewText(Canvas c) {
        long now = System.currentTimeMillis();
        int n = previewStages.size();
        int k = Math.min(previewStage, n);
        // the header ends before the battery icons; the step number opens the second line
        float right = 464 - (batteryW > 0 ? batteryW + 14 : 0);
        text.setTypeface(bold);
        text.setTextSize(fit(previewWhy, 20, right - 16, bold));
        text.setColor(GREEN);
        c.drawText(previewWhy, 16, 24, text);
        String pos = k == 0 ? Lang.t("Весь маршрут. ", "Whole route. ") : Lang.t("Шаг ", "Step ") + k + Lang.t(" из ", " of ") + n + ". ";
        String body = pos + (k == 0 ? previewText : previewStages.get(k - 1).label);
        text.setColor(GREEN);
        float y = 54;
        for (String l : breakLines(body, 20, 448, normal)) {
            if (y > MAP_TOP - 34) break;
            text.setTypeface(normal);
            text.setTextSize(20);
            c.drawText(l, 16, y, text);
            y += 26;
        }
        String hint = n > 0 ? Lang.t("колесо/свайп: ", "wheel/swipe: ") + (k < n ? Lang.t("дальше", "next") : Lang.t("назад", "back")) + Lang.t(" · нажатие: закрыть", " · press: close") : Lang.t("нажатие: закрыть", "press: close");
        line(c, hint, MAP_TOP - 10, 18, DIM, false);
        if (!previewMapOk) {
            // never the bare line: say what is missing; the phone retries by itself
            boolean slow = previewStageAt > 0 && now - previewStageAt > 10000;
            line(c, k == 0 ? Lang.t("Загружаю главные дороги…", "Loading main roads…") : slow ? Lang.t("Карта не загрузилась, повторяю…", "Map didn't load, retrying…") : Lang.t("Загружаю карту этого места…", "Loading the map of this place…"),
                    MAP_TOP + 60, 24, GREEN, true);
            NavMessage again = previewRetry(now);
            if (again != null && phoneSender != null) phoneSender.send(again);
            postInvalidateDelayed(1000);
        }
    }

    /** Speed at the right end of the distance line (drive). */
    private void speedSmall(Canvas c, float y) {
        int spd = last == null ? -1 : last.getInt(NavKeys.SPEED, -1);
        String v = spd >= 0 ? Integer.toString(spd) : "—";
        text.setTypeface(normal);
        text.setTextSize(18);
        text.setColor(DIM);
        float uw = text.measureText(Lang.t(" км/ч", " km/h"));
        c.drawText(Lang.t(" км/ч", " km/h"), 464 - uw, y, text);
        text.setTypeface(bold);
        text.setTextSize(36);
        text.setColor(GREEN);
        c.drawText(v, 464 - uw - text.measureText(v), y, text);
    }

    private void speedLine(Canvas c, float y) {
        if (last == null) return;
        int spd = last.getInt(NavKeys.SPEED, -1);
        if (spd >= 0) line(c, spd + Lang.t(" км/ч", " km/h"), y, 30, DIM, true);
    }

    private void speedBig(Canvas c, float y) {
        int spd = last == null ? -1 : last.getInt(NavKeys.SPEED, -1);
        text.setColor(GREEN);
        text.setTypeface(bold);
        text.setTextSize(60);
        String v = spd >= 0 ? Integer.toString(spd) : "—";
        c.drawText(v, 16, y, text);
        float vw = text.measureText(v);
        text.setTypeface(normal);
        text.setTextSize(24);
        text.setColor(DIM);
        c.drawText(Lang.t("км/ч", "km/h"), 16 + vw + 8, y, text);
    }

    /** Small battery line under the header, right side: glasses and phone. */
    private float batteryW;

    private void drawBattery(Canvas c, long now) {
        if (now - batteryAt > 30000) {
            batteryAt = now;
            android.content.Intent b = getContext().registerReceiver(null,
                    new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                int scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                glassesBattery = level >= 0 && scale > 0 ? level * 100 / scale : -1;
            }
        }
        int phone = last == null ? -1 : last.getInt(NavKeys.PHONE_BATTERY, -1);
        if (glassesBattery < 0 && phone < 0) return;
        text.setTypeface(normal);
        text.setTextSize(19);
        float x = 464;
        float y = 22;
        batteryW = 0;
        if (phone >= 0) {
            String p = phone + "%";
            text.setColor(phone <= 15 ? GREEN : DIM);
            x -= text.measureText(p);
            c.drawText(p, x, y, text);
            x -= 16;
            phoneIcon(c, x, y, phone <= 15 ? GREEN : DIM);
            x -= 14;
        }
        if (glassesBattery >= 0) {
            String g = glassesBattery + "%";
            text.setColor(glassesBattery <= 15 ? GREEN : DIM);
            x -= text.measureText(g);
            c.drawText(g, x, y, text);
            x -= 30;
            glassesIcon(c, x, y, glassesBattery <= 15 ? GREEN : DIM);
        }
        batteryW = 464 - x;
    }

    /** Phone outline, 9×16, bottom on the text baseline, left edge at x. */
    private void phoneIcon(Canvas c, float x, float base, int color) {
        shape.setStyle(Paint.Style.STROKE);
        shape.setStrokeWidth(2);
        shape.setColor(color);
        rect.set(x, base - 16, x + 9, base);
        c.drawRoundRect(rect, 2, 2, shape);
        shape.setStyle(Paint.Style.FILL);
    }

    /** Glasses outline: two lenses and a bridge, 24 px wide, left edge at x. */
    private void glassesIcon(Canvas c, float x, float base, int color) {
        shape.setStyle(Paint.Style.STROKE);
        shape.setStrokeWidth(2);
        shape.setColor(color);
        c.drawCircle(x + 5, base - 6, 5, shape);
        c.drawCircle(x + 19, base - 6, 5, shape);
        c.drawLine(x + 10, base - 7, x + 14, base - 7, shape);
        shape.setStyle(Paint.Style.FILL);
    }

    private void header(Canvas c, String left, String right) {
        text.setTypeface(bold);
        text.setTextSize(22);
        text.setColor(DIM);
        c.drawText(left, 16, 50, text);
        float leftW = text.measureText(left);
        if (right != null && right.length() > 0) {
            text.setTypeface(normal);
            text.setTextSize(fit(right, 22, Math.max(120, 448 - leftW - 16), normal));
            float rw = text.measureText(right);
            c.drawText(right, 464 - rw, 50, text);
        }
    }

    private void big(Canvas c, String s, float y) {
        text.setTypeface(bold);
        text.setTextSize(fit(s, 52, 448, bold));
        text.setColor(GREEN);
        c.drawText(s, 16, y, text);
    }

    private void line(Canvas c, String s, float y, float size, int color, boolean bold) {
        line(c, s, 16, y, size, color, bold, 16);
    }

    private void line(Canvas c, String s, float x, float y, float size, int color, boolean isBold, float left) {
        text.setTypeface(isBold ? bold : normal);
        text.setTextSize(fit(s, size, 464 - left, isBold ? bold : normal));
        text.setColor(color);
        c.drawText(s, x, y, text);
    }

    /** Draws up to maxLines lines of word-wrapped text; the last line ends with "…" if cut. */
    private void wrap(Canvas c, String s, float x, float y, float size, int color, float width, int maxLines) {
        text.setTypeface(normal);
        text.setTextSize(size);
        text.setColor(color);
        String[] words = s.split("\\s+");
        StringBuilder cur = new StringBuilder();
        int lines = 0;
        int i = 0;
        while (i < words.length && lines < maxLines) {
            String next = cur.length() == 0 ? words[i] : cur + " " + words[i];
            if (text.measureText(next) <= width || cur.length() == 0) {
                cur.setLength(0);
                cur.append(next);
                i++;
            } else {
                boolean last = lines == maxLines - 1;
                c.drawText(last ? cur + "…" : cur.toString(), x, y, text);
                lines++;
                y += size * 1.3f;
                cur.setLength(0);
            }
        }
        if (lines < maxLines && cur.length() > 0) c.drawText(cur.toString(), x, y, text);
    }

    private float fit(String s, float size, float width, Typeface tf) {
        text.setTypeface(tf);
        text.setTextSize(size);
        float w = text.measureText(s);
        if (w <= width || w == 0) return size;
        return Math.max(14, size * width / w);
    }

    private static String join(String a, String b) {
        if (a == null) return b == null ? "" : b;
        if (b == null) return a;
        return a + " · " + b;
    }

    /** Splits text into lines that fit the width; long words are broken, nothing is cut. */
    private java.util.List<String> breakLines(String s, float size, float width, Typeface tf) {
        text.setTypeface(tf);
        text.setTextSize(size);
        java.util.List<String> out = new java.util.ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (String w : s.trim().split("\\s+")) {
            while (text.measureText(w) > width && w.length() > 1) {
                // a word longer than a line: break it
                int n = w.length();
                while (n > 1 && text.measureText(w.substring(0, n)) > width) n--;
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                out.add(w.substring(0, n));
                w = w.substring(n);
            }
            String next = cur.length() == 0 ? w : cur + " " + w;
            if (text.measureText(next) <= width) {
                cur.setLength(0);
                cur.append(next);
            } else {
                out.add(cur.toString());
                cur.setLength(0);
                cur.append(w);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    /** Lines of the voice dialog that did not fit; a swipe pages them (VoiceRoute.scroll). */
    int voiceOverflow;

    /**
     * Voice route dialog: question, choices, status, all wrapped (never cut); if it is taller
     * than the screen, a swipe scrolls it (when there is nothing to choose).
     */
    private void drawVoice(Canvas c) {
        header(c, Lang.t("МАРШРУТ ГОЛОСОМ", "ROUTE BY VOICE"), voice.listening ? Lang.t("● слушаю", "● listening") : "");
        java.util.List<Object[]> rows = new java.util.ArrayList<Object[]>(); // text, size, color, bold, gapBefore
        for (String l : breakLines(voice.title, 34, 448, bold)) rows.add(new Object[] {l, 34f, GREEN, true, 0f});
        for (int i = 0; i < voice.items.size(); i++) {
            boolean sel = i == voice.sel;
            java.util.List<String> ls = breakLines(voice.items.get(i), 28, 420, sel ? bold : normal);
            for (int k = 0; k < ls.size(); k++) {
                rows.add(new Object[] {(k == 0 ? (sel ? "› " : "  ") : "  ") + ls.get(k), 28f, sel ? GREEN : DIM, sel,
                        k == 0 ? 10f : 0f});
            }
        }
        if (voice.status != null && voice.status.length() > 0) {
            boolean first = true;
            for (String l : breakLines(voice.status, 24, 448, normal)) {
                rows.add(new Object[] {l, 24f, voice.items.isEmpty() ? GREEN : DIM, false, first ? 12f : 0f});
                first = false;
            }
        }
        float top = 90, bottom = kz.rokid.navshared.MapLayout.WINDOW_BOTTOM - 34; // his view ends at 528
        // how many rows fit from the scroll position
        int start = Math.max(0, Math.min(voice.scroll, rows.size() - 1));
        float y = top;
        int shown = 0;
        for (int i = start; i < rows.size(); i++) {
            float size = (Float) rows.get(i)[1];
            float gap = (Float) rows.get(i)[4];
            if (y + gap > bottom) break;
            text.setTypeface((Boolean) rows.get(i)[3] ? bold : normal);
            text.setTextSize(size);
            text.setColor((Integer) rows.get(i)[2]);
            y += gap;
            c.drawText((String) rows.get(i)[0], 16, y, text);
            y += size * 1.3f;
            shown++;
        }
        voiceOverflow = rows.size() - start - shown;
        text.setTypeface(normal);
        text.setTextSize(20);
        text.setColor(FAINT);
        String hint = voice.items.isEmpty() ? Lang.t("нажать — закрыть · назад — отмена", "press — close · back — cancel")
                : Lang.t("листать — выбор · нажать — да · назад — отмена", "scroll — choose · press — yes · back — cancel");
        if (voiceOverflow > 0 || start > 0) hint = (voiceOverflow > 0 ? Lang.t("▼ листать — дальше · ", "▼ scroll — more · ") : Lang.t("▲ листать — назад · ", "▲ scroll — back · "))
                + (voice.items.isEmpty() ? Lang.t("нажать — закрыть", "press — close") : Lang.t("нажать — да", "press — yes"));
        for (int sz = 20; sz > 14 && text.measureText(hint) > 440; sz--) text.setTextSize(sz - 1); // never cut at the right
        c.drawText(hint, 16, Math.min(y + 14, kz.rokid.navshared.MapLayout.WINDOW_BOTTOM - 6), text);
    }

    private void drawMenu(Canvas c) {
        // everything ends above the map's lower edge (y 528): below it he can't see (12-28)
        text.setTypeface(bold);
        text.setTextSize(22);
        text.setColor(DIM);
        c.drawText(Lang.t("МЕНЮ", "MENU"), 16, 32, text);
        text.setTypeface(normal);
        text.setTextSize(17);
        c.drawText(Lang.t("листать — выбор · нажать — изменить", "scroll — choose · press — change"), 104, 32, text);
        float top = 76;
        float step = 40;
        int rows = (int) ((kz.rokid.navshared.MapLayout.WINDOW_BOTTOM - 12 - top) / step) + 1;
        int n = menuItems.size();
        int first = Math.max(0, Math.min(menuIndex - rows / 2, n - rows));
        if (n <= rows) first = 0;
        float y = top;
        for (int i = first; i < n && i < first + rows; i++) {
            boolean sel = i == menuIndex;
            text.setTypeface(sel ? bold : normal);
            String item = menuItems.get(i);
            text.setTextSize(fit("› " + item, 28, 420, sel ? bold : normal));
            text.setColor(sel ? GREEN : DIM);
            if (sel) c.drawText("›", 16, y, text);
            c.drawText(item, 40, y, text); // every item starts at the same x
            y += step;
        }
        text.setTypeface(normal);
        text.setTextSize(20);
        text.setColor(DIM);
        if (first > 0) c.drawText("▲", 448, top, text);
        if (first + rows < n) c.drawText("▼", 448, top + (rows - 1) * step, text);
    }

    // ---- arrows ---------------------------------------------------------------------------

    /**
     * Maneuver arrow in a box (x, y, size). The stem rises from the bottom centre, bends by the
     * turn angle and ends in a head.
     */
    private void drawArrow(Canvas c, Maneuver.Arrow a, float x, float y, float size, int color, int exit) {
        shape.setColor(color);
        shape.setStyle(Paint.Style.STROKE);
        shape.setStrokeCap(Paint.Cap.BUTT);
        shape.setStrokeJoin(Paint.Join.ROUND);
        float sw = size * 0.15f;
        shape.setStrokeWidth(sw);
        float cx = x + size / 2f;
        float bottom = y + size;

        switch (a) {
            case UTURN_LEFT:
            case UTURN_RIGHT: {
                float dir = a == Maneuver.Arrow.UTURN_LEFT ? -1 : 1;
                float r = size * 0.22f;
                float sx = cx - dir * r;
                float top = y + size * 0.35f;
                path.reset();
                path.moveTo(sx, bottom);
                path.lineTo(sx, top);
                rect.set(cx - r - 0f, top - r, cx + r, top + r);
                path.arcTo(rect, dir < 0 ? 0 : 180, dir < 0 ? -180 : 180, false);
                float ex = cx + dir * r;
                path.lineTo(ex, top + size * 0.25f);
                c.drawPath(path, shape);
                head(c, ex, top + size * 0.25f + sw * 0.2f, 180, size);
                break;
            }
            case ROUNDABOUT: {
                float r = size * 0.2f;
                float ccy = y + size * 0.45f;
                c.drawCircle(cx, ccy, r, shape);
                path.reset();
                path.moveTo(cx, bottom);
                path.lineTo(cx, ccy + r);
                c.drawPath(path, shape);
                // exit to the upper right (generic); the exit number is printed inside
                double ang = Math.toRadians(45);
                float ex0 = cx + (float) Math.sin(ang) * r;
                float ey0 = ccy - (float) Math.cos(ang) * r;
                float len = size * 0.22f;
                float ex1 = ex0 + (float) Math.sin(ang) * len;
                float ey1 = ey0 - (float) Math.cos(ang) * len;
                path.reset();
                path.moveTo(ex0, ey0);
                path.lineTo(ex1, ey1);
                c.drawPath(path, shape);
                head(c, ex1, ey1, 45, size);
                if (exit > 0) {
                    text.setTypeface(bold);
                    text.setTextSize(size * 0.26f);
                    text.setColor(color);
                    String n = Integer.toString(exit);
                    c.drawText(n, cx - text.measureText(n) / 2f, ccy + size * 0.09f, text);
                }
                break;
            }
            case OFF_ROUTE:
            case FINISH: {
                // a ring with a dot: "off route" / "finish"
                shape.setStyle(Paint.Style.STROKE);
                c.drawCircle(cx, y + size / 2f, size * 0.32f, shape);
                shape.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, y + size / 2f, size * 0.1f, shape);
                break;
            }
            default: {
                float angle = angleOf(a);
                float abs = Math.abs(angle);
                float side = Math.signum(angle);
                // bend height, stem offset and branch length per turn sharpness (tuned on a render)
                float bendY = y + size * (abs <= 30 ? 0.62f : abs < 90 ? 0.5f : abs == 90 ? 0.45f : 0.18f);
                float sx = cx;
                if (abs == 90) sx = cx - side * size * 0.22f;
                else if (abs > 90) sx = cx - side * size * 0.05f;
                else if (abs > 0) sx = cx - side * size * 0.12f;
                path.reset();
                path.moveTo(sx, bottom);
                path.lineTo(sx, bendY);
                float len = angle == 0 ? size * 0.25f
                        : size * (abs <= 30 ? 0.3f : abs < 90 ? 0.34f : abs == 90 ? 0.36f : 0.5f);
                double rad = Math.toRadians(angle);
                float ex = sx + (float) Math.sin(rad) * len;
                float ey = bendY - (float) Math.cos(rad) * len;
                if (angle == 0) {
                    ey = y + size * 0.28f;
                    path.lineTo(sx, ey);
                } else {
                    path.lineTo(ex, ey);
                }
                c.drawPath(path, shape);
                head(c, angle == 0 ? sx : ex, ey, angle, size);
            }
        }
        shape.setStyle(Paint.Style.STROKE);
    }

    private static float angleOf(Maneuver.Arrow a) {
        switch (a) {
            case LEFT: return -90;
            case RIGHT: return 90;
            case SLIGHT_LEFT: return -45;
            case SLIGHT_RIGHT: return 45;
            case SHARP_LEFT: return -135;
            case SHARP_RIGHT: return 135;
            case KEEP_LEFT: return -30;
            case KEEP_RIGHT: return 30;
            default: return 0;
        }
    }

    /** Filled triangular head at (tx, ty) pointing along angle (0 = up, 90 = right). */
    private void head(Canvas c, float tx, float ty, float angle, float size) {
        float hl = size * 0.3f;
        float hw = size * 0.24f;
        double rad = Math.toRadians(angle);
        float dx = (float) Math.sin(rad);
        float dy = (float) -Math.cos(rad);
        float px = -dy;
        float py = dx;
        float tipX = tx + dx * hl * 0.75f;
        float tipY = ty + dy * hl * 0.75f;
        float baseX = tx - dx * hl * 0.25f;
        float baseY = ty - dy * hl * 0.25f;
        path.reset();
        path.moveTo(tipX, tipY);
        path.lineTo(baseX + px * hw, baseY + py * hw);
        path.lineTo(baseX - px * hw, baseY - py * hw);
        path.close();
        shape.setStyle(Paint.Style.FILL);
        c.drawPath(path, shape);
        shape.setStyle(Paint.Style.STROKE);
    }
}
