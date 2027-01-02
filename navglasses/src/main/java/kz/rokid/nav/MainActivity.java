package kz.rokid.nav;

import kz.rokid.navshared.Lang;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.WindowManager;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Glasses navigation HUD.
 *
 * Controls (ring first, temple as fallback): wheel press / tap = OK opens the menu
 * (Маршрут голосом / Режим / Карта / Улицы / Номера / Закрыть), wheel turns move in the menu,
 * Back closes the menu. Outside the menu the wheel zooms the map.
 * Double tap is never used: on Rokid it is the system exit.
 */
public class MainActivity extends Activity implements PhoneLink.Listener, VoiceRoute.Host,
        android.hardware.SensorEventListener {

    private static final int ITEM_BACK = 0;
    private static final int ITEM_RESET = 1;
    private static final int ITEM_OVERVIEW = 2;
    private static final int ITEM_VOICE = 3;
    private static final int ITEM_MODE = 4;
    private static final int ITEM_MAP = 5;
    private static final int ITEM_TILT = 6;
    private static final int ITEM_ROTATE = 7;
    private static final int ITEM_STREETS = 8;
    private static final int ITEM_NUMBERS = 9;
    private static final int ITEM_ALIGN = 10;
    private static final int ITEM_SHARED = 11;
    private static final int ITEM_TRANSIT = 12;
    private static final int ITEM_LANG = 13;
    private static final int ITEM_EXIT = 14;
    /** Last guidance, kept for the process so a return shows it before the phone answers. */
    private static NavMessage lastNav;
    private boolean exitArmed;
    private static long lastNavAt;

    /** Walk / drive setting: follow OsmAnd's active profile, or fixed. */
    static final int MODE_SET_AUTO = 0;
    static final int MODE_SET_WALK = 1;
    static final int MODE_SET_DRIVE = 2;
    static final int MODE_SET_BIKE = 3;
    /** Menu order: как в OsmAnd → пешком → на велосипеде → на машине. */
    private static final int[] MODE_CYCLE = {MODE_SET_AUTO, MODE_SET_WALK, MODE_SET_BIKE, MODE_SET_DRIVE};
    private static final int REQ_MIC = 7;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private NavView view;
    private PhoneLink link;
    private SharedPreferences prefs;
    private MediaSession mediaSession;
    private long lastMenuMove;
    private long swallowEnterUntil;
    private Speaker speaker;
    private VoiceInput voiceInput;
    private VoiceRoute voice;
    private int modeSetting;
    private android.hardware.SensorManager sensors;
    private final float[] rot = new float[9];
    private long lastHeadDraw;
    /** Link to the phone is kept while paused only during a route (HUD asleep mid-route). */
    private static final long IDLE_UNLINK_MS = 60000;
    private boolean paused;
    private long pausedAt;
    private final Runnable idleCheck = new Runnable() {
        @Override
        public void run() {
            if (!paused) return;
            NavMessage m = view.last;
            boolean route = m != null && m.getBool(NavKeys.ACTIVE) && !m.getBool(NavKeys.ARRIVED);
            if (!route && System.currentTimeMillis() - pausedAt >= IDLE_UNLINK_MS) {
                // no route and not on screen: let the phone stop GPS and OsmAnd polling
                link.stop();
                return;
            }
            handler.postDelayed(this, 15000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("nav", MODE_PRIVATE);
        Lang.english = prefs.getBoolean("english", false);
        view = new NavView(this);
        view.mode = prefs.getInt("mode", NavView.MODE_WALK);
        view.bike = prefs.getBoolean("bike", false);
        modeSetting = prefs.getInt("modeSetting", MODE_SET_AUTO);
        if (modeSetting != MODE_SET_AUTO && !prefs.getBoolean("modeByMenu", false)) {
            // up to 0.7.16 a voice route stored its mode as the fixed setting («НА МАШИНЕ» stuck
            // after a car preview); only a choice in the menu is kept
            android.util.Log.i("NavMode", "fixed mode " + modeSetting + " came from a voice route: back to «как в OsmAnd»");
            modeSetting = MODE_SET_AUTO;
            prefs.edit().putInt("modeSetting", MODE_SET_AUTO).apply();
        }
        view.modeAuto = modeSetting == MODE_SET_AUTO;
        if (!prefs.getBoolean("tiltHeadOffered", false)) { // 0.6: head pitch becomes the default
            prefs.edit().putBoolean("tiltHeadOffered", true).putInt("tilt", MapRenderer.DEFAULT_TILT).apply();
        }
        view.tilt = Math.min(MapRenderer.TILTS.length, prefs.getInt("tilt", MapRenderer.DEFAULT_TILT));
        view.rotateMode = prefs.getInt("rotate", kz.rokid.navshared.HeadingFusion.MODE_HEAD);
        view.mapView = prefs.getInt("mapView", MapRenderer.VIEW_TOP);
        view.streetNames = prefs.getBoolean("streetNames", true);
        view.houseNumbers = prefs.getBoolean("houseNumbers", true);
        view.zoomWalk = prefs.getInt("zoomWalk", MapRenderer.DEFAULT_ZOOM_WALK);
        view.zoomDrive = prefs.getInt("zoomDrive", MapRenderer.DEFAULT_ZOOM_DRIVE);
        rebuildMenu();
        setContentView(view);
        link = new PhoneLink(this);
        view.phoneSender = new NavView.PhoneSender() {
            @Override
            public void send(NavMessage m) {
                link.send(m);
            }
        };
        speaker = new Speaker(this, link);
        voiceInput = new VoiceInput(this, link);
        voice = new VoiceRoute(link, voiceInput, speaker, this);
        view.voice = voice;
        if (lastNav != null && System.currentTimeMillis() - lastNavAt < 10 * 60 * 1000L) {
            view.last = lastNav; // shown as stale until fresh data arrives
            view.lastAt = lastNavAt;
        }
        link.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        paused = false;
        handler.removeCallbacks(idleCheck);
        if (!link.isRunning()) link.start();
        claimMediaButtons();
        sensors = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        android.hardware.Sensor grv = sensors == null ? null
                : sensors.getDefaultSensor(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (grv != null) sensors.registerListener(this, grv, android.hardware.SensorManager.SENSOR_DELAY_GAME);
        // steps shake the head: proof of walking for the GPS course (a still phone fakes speed indoors)
        android.hardware.Sensor lin = sensors == null ? null
                : sensors.getDefaultSensor(android.hardware.Sensor.TYPE_LINEAR_ACCELERATION);
        if (lin != null) sensors.registerListener(this, lin, android.hardware.SensorManager.SENSOR_DELAY_GAME);
        else android.util.Log.i("NavHead", "no linear acceleration sensor: GPS aligns only at vehicle speed");
    }

    @Override
    protected void onPause() {
        super.onPause();
        // the media session stays active until onStop: a permission dialog or other overlay
        // pauses us, and an inactive session lets the wheel press (PLAY_PAUSE) reach the phone
        // player over Bluetooth (it started a Telegram audiobook)
        if (voice.isOpen()) voice.close();
        if (sensors != null) sensors.unregisterListener(this);
        paused = true;
        pausedAt = System.currentTimeMillis();
        handler.removeCallbacks(idleCheck);
        handler.postDelayed(idleCheck, IDLE_UNLINK_MS);
    }

    // ---- head yaw for the map heading -----------------------------------------------------

    private long lastHeadLog;
    private double lastPitch;

    private void logHead(String why, double pitch, long now) {
        lastPitch = pitch;
        NavMessage m = view.last;
        int az = m == null ? -1 : m.getInt(NavKeys.PHONE_AZIMUTH, -1);
        android.util.Log.i("NavHead", why + " " + view.fusion.debug() + " pitch=" + Math.round(pitch)
                + " az=" + az + " heading=" + view.fusion.heading(view.rotateMode, now)
                + " src=" + view.fusion.source() + " mode=" + view.rotateMode
                + " tilt=" + (view.tilt >= MapRenderer.TILTS.length
                        ? Math.round(view.pitchCam.tilt(MapRenderer.HEAD_BASE_TILT)) + "h"
                        : String.valueOf(MapRenderer.TILTS[view.tilt])));
    }

    @Override
    public void onSensorChanged(android.hardware.SensorEvent e) {
        if (e.sensor.getType() == android.hardware.Sensor.TYPE_LINEAR_ACCELERATION) {
            view.fusion.onMotion(e.values[0], e.values[1], e.values[2], System.currentTimeMillis());
            return;
        }
        android.hardware.SensorManager.getRotationMatrixFromVector(rot, e.values);
        // look direction = device -Z (same as the Horizon app)
        double east = -rot[2];
        double north = -rot[5];
        if (Math.abs(east) < 1e-6 && Math.abs(north) < 1e-6) return;
        long now = System.currentTimeMillis();
        view.fusion.onHead(Math.toDegrees(Math.atan2(east, north)), now);
        double pitch = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, -rot[8]))));
        view.pitchCam.onPitch(pitch, now);
        if (now - lastHeadLog > 1000) {
            lastHeadLog = now;
            logHead("tick", pitch, now);
        }
        String ev = view.fusion.takeEvent();
        if (ev != null) android.util.Log.i("NavHead", ev);
        boolean pitchView = view.mapView == MapRenderer.VIEW_FORWARD && view.tilt >= MapRenderer.TILTS.length;
        if ((view.rotateMode == kz.rokid.navshared.HeadingFusion.MODE_HEAD || pitchView) && now - lastHeadDraw > 100) {
            lastHeadDraw = now;
            view.invalidate();
        }
    }

    @Override
    public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mediaSession != null) mediaSession.setActive(false);
    }

    @Override
    protected void onDestroy() {
        link.stop();
        speaker.release();
        if (mediaSession != null) mediaSession.release();
        super.onDestroy();
    }

    // ---- link -----------------------------------------------------------------------------

    @Override
    public void onPhoneMessage(final NavMessage m) {
        if (view.store.onMessage(m)) {
            if (NavMessage.TYPE_MAP_END.equals(m.type()) || NavMessage.TYPE_ROUTE.equals(m.type())) {
                view.postInvalidate();
            }
            return;
        }
        final String type = m.type();
        if (NavMessage.TYPE_SAY_AUDIO.equals(type)) {
            speaker.onPhoneAudio(m);
            return;
        }
        if (NavMessage.TYPE_TYPED.equals(type)) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (view.previewOn) closePreview();
                    view.menuOpen = false;
                    voice.typed(m.get(NavKeys.QUERY, ""), m.has(NavKeys.PROFILE) ? m.get(NavKeys.PROFILE, "") : null);
                    view.invalidate();
                }
            });
            return;
        }
        if (NavMessage.TYPE_ASR_RESULT.equals(type) || NavMessage.TYPE_PLACES.equals(type)
                || NavMessage.TYPE_GO_RESULT.equals(type) || NavMessage.TYPE_TRANSIT_OPTIONS.equals(type)) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (NavMessage.TYPE_ASR_RESULT.equals(type)) voiceInput.onPhoneResult(m);
                    else if (NavMessage.TYPE_PLACES.equals(type)) voice.onPlaces(m);
                    else if (NavMessage.TYPE_TRANSIT_OPTIONS.equals(type)) voice.onTransitOptions(m);
                    else voice.onGoResult(m);
                }
            });
            return;
        }
        if (!NavMessage.TYPE_NAV.equals(type)) return;
        handler.post(new Runnable() {
            @Override
            public void run() {
                view.last = m;
                view.lastAt = System.currentTimeMillis();
                lastNav = m;
                lastNavAt = view.lastAt;
                view.fusion.onPhoneCompass(m.getInt(NavKeys.PHONE_AZIMUTH, -1), view.lastAt);
                view.fusion.onCourse(m.getInt(NavKeys.COURSE, -1), m.getInt(NavKeys.SPEED, -1),
                        m.getInt(NavKeys.ACCURACY, -1), view.lastAt);
                view.osmProfile = m.get(NavKeys.OSM_PROFILE);
                if (modeSetting == MODE_SET_AUTO && NavKeys.isTravelProfile(view.osmProfile)) {
                    // follows OsmAnd: never a change by the user, the bridge already knows
                    applyOsm(false);
                }
                view.invalidate();
            }
        });
    }

    @Override
    public void onPhoneState(final boolean connected, final String problem) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                view.linked = connected;
                if (connected) sendMode();
                view.linkProblem = problem;
                // keep the last guidance on a link drop: it shows as stale, and the route
                // in OsmAnd is untouched; fresh data replaces it on reconnect
                view.invalidate();
            }
        });
    }

    // ---- input ----------------------------------------------------------------------------

    private void rebuildMenu() {
        view.menuItems.clear();
        view.menuItems.add(Lang.t("‹ К карте", "‹ Back to map"));
        view.menuItems.add(Lang.t("Сбросить маршрут", "Reset route"));
        view.menuItems.add(Lang.t("Весь маршрут", "Whole route"));
        view.menuItems.add(Lang.t("Маршрут голосом", "Route by voice"));
        // the chosen step, not the applied mode: the choice is applied 2.5 s after browsing stops
        boolean drive = view.mode == NavView.MODE_DRIVE, bike = view.bike;
        if (modeSetting == MODE_SET_WALK) { drive = false; bike = false; }
        else if (modeSetting == MODE_SET_BIKE) { drive = false; bike = true; }
        else if (modeSetting == MODE_SET_DRIVE) { drive = true; bike = false; }
        else if (NavKeys.isTravelProfile(view.osmProfile)) {
            String lp = NavKeys.lineProfile(view.osmProfile);
            drive = "car".equals(lp);
            bike = "bike".equals(lp);
        }
        String cur = drive ? Lang.t("на машине", "by car") : bike ? Lang.t("велосипед", "bike") : Lang.t("пешком", "on foot");
        view.menuItems.add(modeSetting == MODE_SET_AUTO ? Lang.t("Режим: как в OsmAnd (", "Mode: as in OsmAnd (") + cur + ")" : Lang.t("Режим: ", "Mode: ") + cur);
        String map = view.mapView == MapRenderer.VIEW_TOP ? Lang.t("сверху", "from above")
                : view.mapView == MapRenderer.VIEW_FORWARD ? Lang.t("3D вперёд", "3D ahead") : Lang.t("выкл", "off");
        view.menuItems.add(Lang.t("Карта: ", "Map: ") + map);
        view.menuItems.add(Lang.t("Наклон 3D: ", "3D tilt: ") + (view.tilt >= MapRenderer.TILTS.length ? Lang.t("по голове", "by head")
                : MapRenderer.TILTS[view.tilt] + "°"));
        String[] rotNames = {Lang.t("по голове", "by head"), Lang.t("по движению", "by movement"), Lang.t("север вверху", "north up")};
        view.menuItems.add(Lang.t("Поворот: ", "Rotation: ") + rotNames[view.rotateMode]);
        view.menuItems.add(Lang.t("Улицы: ", "Streets: ") + (view.streetNames ? Lang.t("вкл", "on") : Lang.t("выкл", "off")));
        view.menuItems.add(Lang.t("Номера домов: ", "House numbers: ") + (view.houseNumbers ? Lang.t("вкл", "on") : Lang.t("выкл", "off")));
        view.menuItems.add(Lang.t("Выровнять по телефону", "Align with phone"));
        view.menuItems.add(sharedRoute() ? Lang.t("Путь: общий с OsmAnd", "Path: shared with OsmAnd") : Lang.t("Путь: строит OsmAnd", "Path: OsmAnd builds it"));
        view.menuItems.add(ownTransit() ? Lang.t("Транспорт: свои маршруты", "Transit: own routes") : Lang.t("Транспорт: Google Карты", "Transit: Google Maps"));
        view.menuItems.add(Lang.menuLabel());
        view.menuItems.add(Lang.t("Закрыть навигацию", "Close navigation"));
        exitArmed = false;
    }

    /** OK opens the menu; in the menu it changes the selected setting (the menu stays open). */
    private void onOk() {
        long now = System.currentTimeMillis();
        if (view.previewOn && !view.menuOpen && !voice.isOpen()) {
            closePreview();
            return;
        }
        if (now < view.overviewUntil && !view.menuOpen && !voice.isOpen()) {
            view.overviewUntil = 0;
            view.invalidate();
            return;
        }
        if (voice.isOpen()) {
            voice.onOk();
            return;
        }
        if (!view.menuOpen) {
            view.menuOpen = true;
            view.menuIndex = 0;
            lastMenuMove = now;
            view.invalidate();
            return;
        }
        SharedPreferences.Editor e = prefs.edit();
        switch (view.menuIndex) {
            case ITEM_BACK:
                view.menuOpen = false;
                view.invalidate();
                return;
            case ITEM_VOICE:
                view.menuOpen = false;
                startVoice();
                return;
            case ITEM_RESET:
                // ends the route here, our line, OsmAnd's navigation and the GPX on the phone;
                // nothing brings it back (the phone ignores its old destination)
                view.menuOpen = false;
                boolean any = view.previewOn || view.store.route != null || (view.last != null && view.last.getBool(NavKeys.ACTIVE));
                view.previewOn = false;
                view.store.route = null;
                view.overviewUntil = 0;
                link.send(new NavMessage(NavMessage.TYPE_RESET_ROUTE));
                view.toast(any ? Lang.t("маршрут сброшен", "route reset") : Lang.t("маршрута не было; OsmAnd тоже остановлен", "no route; OsmAnd stopped too"));
                view.invalidate();
                return;
            case ITEM_MODE:
                // как в OsmAnd -> пешком -> на машине -> как в OsmAnd
                int k = 0;
                for (int j = 0; j < MODE_CYCLE.length; j++) if (MODE_CYCLE[j] == modeSetting) k = j;
                modeSetting = MODE_CYCLE[(k + 1) % MODE_CYCLE.length];
                e.putInt("modeSetting", modeSetting);
                e.putBoolean("modeByMenu", modeSetting != MODE_SET_AUTO); // his own choice: kept
                view.modeAuto = modeSetting == MODE_SET_AUTO;
                // browsing through the steps changes nothing yet (each step used to rebuild the
                // route, and car stuck after coming back to «как в OsmAnd»): the choice is applied
                // 2.5 s after the last press
                final int gen = ++modeApplyGen;
                view.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (gen == modeApplyGen) applyModeSetting();
                    }
                }, 2500);
                break;
            case ITEM_SHARED:
                e.putBoolean("sharedRoute", !sharedRoute());
                break;
            case ITEM_TRANSIT:
                // off = «Транспорт» opens Google Maps on the phone, exactly as up to 0.6.11
                e.putBoolean("ownTransit", !ownTransit());
                break;
            case ITEM_OVERVIEW:
                view.menuOpen = false;
                if (view.store.route == null || Double.isNaN(view.store.route.destLat)) {
                    view.toast(Lang.t("маршрута нет", "no route"));
                } else {
                    view.overviewUntil = System.currentTimeMillis() + 10000;
                }
                view.invalidate();
                return;
            case ITEM_ALIGN:
                view.fusion.requestCompass();
                view.menuOpen = false;
                view.toast(Lang.t("держите телефон перед собой, экран включён", "hold the phone in front of you, screen on"));
                view.invalidate();
                return;
            case ITEM_LANG:
                Lang.english = !Lang.english;
                e.putBoolean("english", Lang.english);
                VoiceRoute.refreshLabels();
                link.send(new NavMessage(NavMessage.TYPE_LANG)); // the bridge switches too
                break;
            case ITEM_TILT:
                view.tilt = (view.tilt + 1) % (MapRenderer.TILTS.length + 1);
                e.putInt("tilt", view.tilt);
                break;
            case ITEM_ROTATE:
                view.rotateMode = (view.rotateMode + 1) % 3;
                e.putInt("rotate", view.rotateMode);
                break;
            case ITEM_MAP:
                view.mapView = (view.mapView + 1) % 3; // top -> forward -> off
                e.putInt("mapView", view.mapView);
                break;
            case ITEM_STREETS:
                view.streetNames = !view.streetNames;
                e.putBoolean("streetNames", view.streetNames);
                break;
            case ITEM_NUMBERS:
                view.houseNumbers = !view.houseNumbers;
                e.putBoolean("houseNumbers", view.houseNumbers);
                break;
            default:
                if (!exitArmed) { // second OK confirms; the route in OsmAnd stays either way
                    exitArmed = true;
                    view.menuItems.set(ITEM_EXIT, Lang.t("Закрыть? Нажмите ещё раз", "Close? Press again"));
                    view.invalidate();
                    return;
                }
                finish();
                return;
        }
        e.apply();
        rebuildMenu();
        view.invalidate();
    }

    private void startVoice() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        voice.start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode != REQ_MIC) return;
        if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            voice.start();
        } else {
            view.menuOpen = true;
            view.menuItems.set(ITEM_VOICE, Lang.t("Маршрут голосом: нет доступа к микрофону", "Route by voice: no microphone access"));
            view.invalidate();
        }
    }

    @Override
    public void voiceChanged() {
        view.invalidate();
    }

    @Override
    public boolean sharedRoute() {
        return prefs.getBoolean("sharedRoute", true);
    }

    @Override
    public boolean ownTransit() {
        return prefs.getBoolean("ownTransit", true);
    }

    @Override
    public void voicePreview(double startLat, double startLon, String text, String stages, String why) {
        view.startPreview(startLat, startLon, text, stages, why);
        view.invalidate();
    }

    /** A tap closes the preview; the map returns to the real position and route. */
    private void closePreview() {
        view.endPreview();
        link.send(new NavMessage(NavMessage.TYPE_END_PREVIEW));
        view.invalidate();
    }

    @Override
    public void voiceSetMode(String profile) {
        // the route's profile becomes OsmAnd's active one; a fixed setting follows the choice.
        // Not a "change" for the phone: the voice route itself goes with this profile.
        boolean drive = NavKeys.PROFILE_CAR.equals(profile);
        boolean bike = NavKeys.PROFILE_BIKE.equals(profile);
        // only this route's layout: the setting itself (menu) stays as he chose it
        applyMode(drive ? NavView.MODE_DRIVE : NavView.MODE_WALK, bike, false);
    }

    private int modeApplyGen;

    /** The «Режим» menu choice, once he stopped browsing: a fixed mode rebuilds a running route. */
    private void applyModeSetting() {
        if (modeSetting == MODE_SET_WALK) applyMode(NavView.MODE_WALK, false, true);
        else if (modeSetting == MODE_SET_BIKE) applyMode(NavView.MODE_WALK, true, true);
        else if (modeSetting == MODE_SET_DRIVE) applyMode(NavView.MODE_DRIVE, false, true);
        else if (NavKeys.isTravelProfile(view.osmProfile)) applyOsm(true); // back to OsmAnd's own
    }

    private void applyOsm(boolean changed) {
        String lp = NavKeys.lineProfile(view.osmProfile);
        applyMode("car".equals(lp) ? NavView.MODE_DRIVE : NavView.MODE_WALK, "bike".equals(lp), changed);
    }

    /**
     * Switches the layout (walk / drive; bike uses the walk layout) and tells the phone.
     * changed = the user picked it now: the phone rebuilds a running route with it.
     */
    private void applyMode(int mode, boolean bike, boolean changed) {
        if (view.mode == mode && view.bike == bike) return;
        view.mode = mode;
        view.bike = bike;
        prefs.edit().putInt("mode", mode).putBoolean("bike", bike).apply();
        sendMode(changed);
        rebuildMenu();
        view.invalidate();
    }

    private void sendMode() {
        sendMode(false);
    }

    private void sendMode(boolean changed) {
        NavMessage m = new NavMessage(NavMessage.TYPE_MODE)
                .put(NavKeys.MODE, view.mode == NavView.MODE_DRIVE ? "drive" : view.bike ? "bike" : "walk");
        if (changed) m.put(NavKeys.CHANGED, true);
        link.send(m);
    }

    private void onWheel(int dir) {
        long now = System.currentTimeMillis();
        if (now < view.overviewUntil && !view.menuOpen) {
            view.overviewUntil = 0; // a swipe leaves the overview
            view.invalidate();
            return;
        }
        view.fusion.hold(now); // the finger on the temple can nudge the glasses
        logHead("key " + dir, lastPitch, now);
        if (voice.isOpen()) {
            if (now - lastMenuMove < 250) return;
            lastMenuMove = now;
            voice.onWheel(dir);
            return;
        }
        if (view.previewOn && !view.menuOpen) {
            // he looks along the route himself: next / previous turn or stop; nothing moves alone
            if (now - lastMenuMove < 250) return;
            lastMenuMove = now;
            NavMessage at = view.stepPreview(dir, now);
            if (at != null) link.send(at);
            view.invalidate();
            return;
        }
        if (!view.menuOpen) {
            // outside the menu the wheel zooms the map: forward = closer, back = farther
            if (view.mapView == MapRenderer.VIEW_OFF || now - lastMenuMove < 250) return;
            lastMenuMove = now;
            boolean drive = view.mode == NavView.MODE_DRIVE;
            int max = (drive ? MapRenderer.ZOOM_DRIVE : MapRenderer.ZOOM_WALK).length - 1;
            int z = Math.max(0, Math.min(max, (drive ? view.zoomDrive : view.zoomWalk) + dir));
            if (drive) view.zoomDrive = z;
            else view.zoomWalk = z;
            prefs.edit().putInt(drive ? "zoomDrive" : "zoomWalk", z).apply();
            view.zoomChangedAt = now;
            view.invalidate();
            return;
        }
        // a wheel click / swipe arrives as a short burst: one step per burst
        if (now - lastMenuMove < 250) return;
        lastMenuMove = now;
        int n = view.menuItems.size();
        view.menuIndex = (view.menuIndex + dir + n) % n;
        if (exitArmed) rebuildMenu();
        view.invalidate();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                onWheel(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP:
                onWheel(-1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                // ring wheel press = PLAY_PAUSE + ENTER: act once, swallow the ENTER
                if (event.getRepeatCount() == 0) {
                    swallowEnterUntil = System.currentTimeMillis() + 400;
                    onOk();
                }
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (event.getRepeatCount() == 0 && System.currentTimeMillis() > swallowEnterUntil) onOk();
                return true;
            case KeyEvent.KEYCODE_NOTIFICATION:
                view.fusion.hold(System.currentTimeMillis());
                return true; // precedes every temple/ring gesture
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                return true; // never let a media key fall through to a phone player
            case KeyEvent.KEYCODE_BACK:
                if (voice.isOpen()) {
                    voice.close();
                    return true;
                }
                if (view.menuOpen) {
                    view.menuOpen = false;
                    view.invalidate();
                    return true;
                }
                return super.onKeyDown(keyCode, event);
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    /** Media keys are swallowed on release too, so no half of a press reaches a player. */
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                return true;
            default:
                return super.onKeyUp(keyCode, event);
        }
    }

    /** Hold an active media session so the wheel press does not reach a phone player. */
    private void claimMediaButtons() {
        try {
            if (mediaSession == null) {
                mediaSession = new MediaSession(this, "NavButtons");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override
                    public boolean onMediaButtonEvent(Intent intent) {
                        KeyEvent key = intent == null ? null
                                : (KeyEvent) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                        if (key != null && key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0
                                && key.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                            swallowEnterUntil = System.currentTimeMillis() + 400;
                            onOk();
                        }
                        return true;
                    }
                }, handler);
            }
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE)
                    .setState(PlaybackState.STATE_PLAYING, 0L, 0f)
                    .build());
            mediaSession.setActive(true);
        } catch (Exception ignored) {
            // not critical
        }
    }
}
