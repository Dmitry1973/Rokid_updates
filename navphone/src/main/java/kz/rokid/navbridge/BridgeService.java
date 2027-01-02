package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcelable;

import net.osmand.aidlapi.map.ALatLon;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import kz.rokid.navshared.Fmt;
import kz.rokid.navshared.Geo;
import kz.rokid.navshared.OsmAndPlanRule;
import kz.rokid.navshared.Guidance;
import kz.rokid.navshared.MapFeature;
import kz.rokid.navshared.Maneuver;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;
import kz.rokid.navshared.RouteShape;

/**
 * Foreground service: OsmAnd guidance + phone GPS speed -> Bluetooth -> glasses.
 */
public class BridgeService extends Service implements OsmAndLink.Listener, GlassesLink.Listener, LocationListener {

    static final String ACTION_STOP = "kz.rokid.navbridge.STOP";
    static final String ACTION_GO = "kz.rokid.navbridge.GO";
    /** Sent by the visible phone screen: re-enter the foreground with microphone access. */
    static final String ACTION_FOREGROUND = "kz.rokid.navbridge.FOREGROUND";
    static final String EXTRA_QUERY = "q";
    static final String EXTRA_PROFILE = "p";
    static final String ACTION_AREA_DOWNLOAD = "kz.rokid.navbridge.AREA_DOWNLOAD";
    static final String ACTION_AREA_CANCEL = "kz.rokid.navbridge.AREA_CANCEL";
    static final String ACTION_AREA_DELETE = "kz.rokid.navbridge.AREA_DELETE";
    /** City or place to search; empty = around the phone. */
    static final String EXTRA_PLACE = "place";
    static final String EXTRA_NAME = "name";
    static final String EXTRA_RADIUS = "radius";
    static final String EXTRA_AREA_ID = "areaId";
    static final String PREFS = "bridge";
    /** Start the bridge by itself (boot, glasses Bluetooth connect); off after "Stop". */
    static final String PREF_AUTOSTART = "autostart";

    private static final String CHANNEL = "bridge";
    private static final int NOTIFICATION_ID = 1;
    private static final long SEND_EVERY_MS = 2000;

    /** Snapshot for the status screen; written on the main thread. */
    static volatile String statusOsmAnd = "—";
    /** OsmAnd link works (the screen's check mark; not read from the text, which has a language). */
    static volatile boolean osmandOk;
    static volatile String statusGlasses = "—";
    static volatile String statusGuidance = "—";
    /** OsmAnd data channels for the status screen. */
    static volatile String statusOsmAndData = "—";
    static volatile boolean running;
    /** Any route on the glasses or in OsmAnd: the bridge screen shows «Сбросить маршрут». */
    static volatile boolean hasRoute;
    static final String ACTION_RESET_ROUTE = "kz.rokid.navbridge.RESET_ROUTE";
    static final String ACTION_SHARED_ROUTE = "kz.rokid.navbridge.SHARED_ROUTE";
    static volatile boolean glassesConnected;
    static volatile String statusMap = "—";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Guidance guidance = new Guidance();
    /** When leaving a line means a new one: separate for the shared line and OsmAnd's own route. */
    private final kz.rokid.navshared.OffRouteRule sharedOff = new kz.rokid.navshared.OffRouteRule();
    private final kz.rokid.navshared.OffRouteRule ownOff = new kz.rokid.navshared.OffRouteRule();
    private OsmAndLink osmand;
    private PhoneAsr asr;
    private android.hardware.SensorManager sensorManager;
    private volatile int compassDeg = -1;
    private volatile long compassAt;
    private final float[] rotM = new float[9];
    private final android.hardware.SensorEventListener compass = new android.hardware.SensorEventListener() {
        @Override
        public void onSensorChanged(android.hardware.SensorEvent e) {
            android.hardware.SensorManager.getRotationMatrixFromVector(rotM, e.values);
            // heading of the phone's top edge when flat, of its back when upright:
            // take whichever axis lies flatter
            double ye = rotM[1], yn = rotM[4], yu = rotM[7];
            double ze = -rotM[2], zn = -rotM[5], zu = -rotM[8];
            boolean useY = Math.abs(yu) < Math.abs(zu);
            double east = useY ? ye : ze;
            double north = useY ? yn : zn;
            if (Math.hypot(east, north) < 0.3) return;
            int d = (int) Math.round(Math.toDegrees(Math.atan2(east, north)));
            compassDeg = (d + 360) % 360;
            compassAt = System.currentTimeMillis();
        }

        @Override
        public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {
        }
    };
    private SpeechOut speech;
    private GlassesLink glasses;
    private LocationManager lm;
    private Location lastLocation;
    private long lastSent;
    private long lastCallbackAt = -1;
    private long lastAppInfoAt = -1;
    private boolean appInfoRefused;
    private boolean gpsOn;

    // position and course; main thread
    private volatile double posLat = Double.NaN;
    private volatile double posLon = Double.NaN;
    private volatile long posAt;
    private volatile int course = -1;
    /** When the course was last measured; older than 5 s it is not sent (standing still). */
    private volatile long courseAt;
    private volatile int posAcc = -1;
    private long gpsLogAt;
    private double courseLat = Double.NaN;
    private double courseLon = Double.NaN;
    private volatile double destLat = Double.NaN;
    /** Name and point of the last place sent from the glasses, to label OsmAnd's destination. */
    private volatile String goName;
    private volatile double goLat = Double.NaN, goLon = Double.NaN;
    private volatile double destLon = Double.NaN;
    /** Active OsmAnd profile key, read every few seconds (null = unknown / not allowed). */
    private volatile String osmProfile;
    private long osmProfileAt;
    static volatile String statusOsmProfile = "—";
    /** The service holds the microphone type in this process (entered foreground while visible). */
    static volatile boolean micReady;
    private long trampolineAt;
    private volatile String profile = "foot";

    // map worker
    private HandlerThread mapThread;
    /** Downloads along the route: never in the way of searches and route hand-overs. */
    private HandlerThread tileThread;
    /** Place searches: their own thread, newest wins (a slow one never holds up the next). */
    private HandlerThread findThread;
    private Handler findHandler;
    private Handler tileHandler;
    private Handler mapHandler;
    private MapFetcher mapFetcher;
    private AreaStore areaStore;
    private RouteFetcher routeFetcher;
    private String sentCell;
    private double routeDestLat = Double.NaN;
    private double routeDestLon = Double.NaN;
    private volatile double[] route;
    private long routeAt;
    private boolean routeSent;
    /** OsmAnd's distance left, meters, or -1. */
    private volatile int osmLeft = -1;
    private volatile int osmTurnDist = -1;
    private volatile int osmTurnType = -1;
    /** OsmAnd's turn after the next one: distance from here, type. */
    private volatile int osmTurn2Dist = -1;
    private volatile int osmTurn2Type = -1;
    /** Destination of the route we handed to OsmAnd as GPX (shared route), or NaN. */
    private volatile double sharedLat = Double.NaN, sharedLon = Double.NaN;
    private volatile String sharedProfile = "foot";
    private String sharedFile;
    private long sharedAt;
    private long sharedMismatchAt;
    /** OSRM's average speed on the shared line, m/s: OsmAnd's time left on a track is wrong. */
    private volatile double sharedSpeed;
    /** Whether the line was last sent as agreeing with OsmAnd. */
    private boolean routeAgreeSent;
    private long mapFailAt;
    private long routeFailAt;

    private final Runnable mapTick = new Runnable() {
        @Override
        public void run() {
            mapWork();
            mapHandler.postDelayed(this, 5000);
        }
    };

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            pollOsmAnd();
            handler.postDelayed(this, 1000);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            sendNow();
            handler.postDelayed(this, SEND_EVERY_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        Lang.english = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("english", false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    PlaceFinder.offline = kz.rokid.navshared.OfflinePlaces.load(getResources().openRawResource(R.raw.baku_places));
                    android.util.Log.i("NavRoute", "offline places: " + PlaceFinder.offline.size());
                } catch (Exception e) {
                    android.util.Log.i("NavRoute", "offline places not read: " + e);
                }
            }
        }, "places").start();
        publishShareTarget();
        loadShared();
        enterForeground(false);
        osmand = new OsmAndLink(this, handler, this);
        glasses = new GlassesLink(this);
        speech = new SpeechOut(this, new SpeechOut.Sink() {
            @Override
            public void sendToGlasses(NavMessage m) {
                glasses.send(m);
            }
        });
        asr = new PhoneAsr(this, handler, new PhoneAsr.Sink() {
            @Override
            public void sendToGlasses(NavMessage m) {
                glasses.send(m);
            }

            @Override
            public long prepareMic() {
                return ensureMic() ? 0 : 900;
            }
        });
        osmand.start();
        glasses.start();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        areaStore = AreaStore.get(this);
        mapFetcher = new MapFetcher(this, areaStore);
        BakuMap.installAsync(this);
        routeFetcher = new RouteFetcher();
        mapThread = new HandlerThread("map");
        mapThread.start();
        mapHandler = new Handler(mapThread.getLooper());
        tileThread = new HandlerThread("tiles");
        tileThread.start();
        findThread = new HandlerThread("find");
        findThread.start();
        findHandler = new Handler(findThread.getLooper());
        tileHandler = new Handler(tileThread.getLooper());
        mapHandler.postDelayed(mapTick, 3000);
        handler.postDelayed(tick, SEND_EVERY_MS);
        handler.postDelayed(poll, 1000);
        statusGlasses = Lang.t("открываю Bluetooth-порт…", "opening the Bluetooth port…");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String a = intent.getAction();
            if (ACTION_STOP.equals(a)) {
                // stops for now only: the next boot, update or glasses connect starts it again
                // unless auto-start is switched off on the bridge screen
                stopSelf();
            } else if (ACTION_AREA_DOWNLOAD.equals(a)) {
                startAreaDownload(intent);
            } else if (ACTION_AREA_CANCEL.equals(a)) {
                AreaDownloader.cancel();
            } else if (ACTION_RESET_ROUTE.equals(a)) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        resetRoute("phone button");
                    }
                });
            } else if (ACTION_SHARED_ROUTE.equals(a)) {
                enterForeground(false);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        sharedRoute();
                    }
                });
            } else if (ACTION_AREA_DELETE.equals(a)) {
                deleteArea(intent.getStringExtra(EXTRA_AREA_ID));
            } else if (ACTION_GO.equals(a)) {
                go(intent.getStringExtra(EXTRA_QUERY), intent.getStringExtra(EXTRA_PROFILE));
            } else if (ACTION_FOREGROUND.equals(a)) {
                enterForeground(true);
            }
        }
        return START_STICKY;
    }

    /**
     * Foreground with location, plus microphone when started from the visible phone screen:
     * Android grants microphone access to a foreground service only if it was started while the
     * app was visible. The microphone type is skipped at boot, where Android 15 forbids it.
     */
    private void enterForeground(boolean visible) {
        Notification n = buildNotification(running && statusGlasses != null ? statusGlasses : Lang.t("Запуск…", "Starting…"));
        if (android.os.Build.VERSION.SDK_INT < 29) {
            startForeground(NOTIFICATION_ID, n);
            return;
        }
        int type = 8; // ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (visible && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            type |= 128; // ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        try {
            startForeground(NOTIFICATION_ID, n, type);
            if ((type & 128) != 0) micReady = true;
            android.util.Log.i("NavBridge", "foreground, type " + type);
        } catch (RuntimeException e) {
            android.util.Log.w("NavBridge", "foreground type " + type + " refused: " + e);
            try {
                startForeground(NOTIFICATION_ID, n, 8);
                android.util.Log.i("NavBridge", "foreground, location only");
            } catch (RuntimeException e2) {
                // location from the background needs the app to have been visible: open it once
                android.util.Log.w("NavBridge", "foreground refused, bridge stops: " + e2);
                stopSelf();
            }
        }
    }

    /**
     * True if the microphone path is ready; otherwise flashes MicTrampoline so the service can
     * re-enter the foreground with the microphone type (needs «Поверх других приложений»).
     */
    private boolean ensureMic() {
        if (micReady) return true;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - trampolineAt < 5000) return false;
        trampolineAt = now;
        try {
            Intent i = new Intent(this, MicTrampoline.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                    | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
            startActivity(i);
        } catch (RuntimeException ignored) {
            // not allowed from the background without «Поверх других приложений»
        }
        return false;
    }

    @Override
    public void onDestroy() {
        running = false;
        micReady = false;
        if (asr != null) asr.destroy();
        startCompass(false);
        if (speech != null) speech.shutdown();
        glassesConnected = false;
        handler.removeCallbacksAndMessages(null);
        stopGps();
        if (mapThread != null) mapThread.quit();
        if (tileThread != null) tileThread.quit();
        if (findThread != null) findThread.quit();
        osmand.stop();
        glasses.stop();
        statusOsmAnd = "—";
        statusGlasses = Lang.t("мост остановлен", "bridge stopped");
        statusGuidance = "—";
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- offline areas --------------------------------------------------------------------

    private void startAreaDownload(Intent intent) {
        if (AreaDownloader.busy) return;
        final String place = intent.getStringExtra(EXTRA_PLACE);
        final String typedName = intent.getStringExtra(EXTRA_NAME);
        final int radius = intent.getIntExtra(EXTRA_RADIUS, 5);
        final String areaId = intent.getStringExtra(EXTRA_AREA_ID);
        final double lat0 = intent.getDoubleExtra("lat", Double.NaN);
        final double lon0 = intent.getDoubleExtra("lon", Double.NaN);
        final Location here = bestLocation();
        AreaDownloader.busy = true;
        AreaDownloader.status = Lang.t("подготовка…", "preparing…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                double lat;
                double lon;
                String name = typedName;
                if (!Double.isNaN(lat0)) {
                    lat = lat0; // resume of a saved area
                    lon = lon0;
                } else if (place != null && place.trim().length() > 0) {
                    AreaDownloader.status = Lang.t("ищу «", "searching «") + place.trim() + "»…";
                    String[] found = new String[1];
                    double[] p = AreaDownloader.geocode(place.trim(), found);
                    if (p == null) {
                        AreaDownloader.status = Lang.t("не нашёл «", "not found «") + place.trim() + Lang.t("» (нужен интернет)", "» (needs internet)");
                        AreaDownloader.busy = false;
                        return;
                    }
                    lat = p[0];
                    lon = p[1];
                    if (name == null || name.trim().length() == 0) name = found[0];
                } else {
                    if (here == null) {
                        AreaDownloader.status = Lang.t("нет координат телефона: включите геолокацию", "no phone position: turn on location");
                        AreaDownloader.busy = false;
                        return;
                    }
                    lat = here.getLatitude();
                    lon = here.getLongitude();
                }
                if (name == null || name.trim().length() == 0) {
                    name = String.format(java.util.Locale.US, Lang.t("Район %.3f, %.3f", "Area %.3f, %.3f"), lat, lon);
                }
                AreaDownloader.run(mapFetcher, areaStore, areaId, name.trim(), lat, lon, radius);
            }
        }, "area-download").start();
    }

    private void deleteArea(String id) {
        if (id == null) return;
        for (String t : areaStore.remove(id)) mapFetcher.deleteTile(t);
    }

    /**
     * «Отправить на очки» as a direct share target: Samsung's share sheet lists those in its
     * first row, by this label, instead of deep in the app list under «Мост навигации».
     */
    private void publishShareTarget() {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        try {
            android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null) return;
            java.util.Set<String> cats = new java.util.HashSet<String>();
            cats.add("kz.rokid.navbridge.SHARE_TO_GLASSES");
            android.content.pm.ShortcutInfo si = new android.content.pm.ShortcutInfo.Builder(this, "glasses")
                    .setShortLabel(Lang.t("Отправить на очки", "Send to glasses"))
                    .setLongLabel(Lang.t("Отправить на очки", "Send to glasses"))
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_launcher))
                    .setIntent(new Intent(Intent.ACTION_VIEW).setClass(this, ShareActivity.class))
                    .setCategories(cats)
                    .setLongLived(true)
                    .build();
            sm.pushDynamicShortcut(si);
            android.util.Log.i("NavRoute", "share target «Отправить на очки» published");
        } catch (RuntimeException e) {
            android.util.Log.i("NavRoute", "share target not published: " + e);
        }
    }

    // ---- destination search -------------------------------------------------------------

    /**
     * Words typed on the bridge screen. With the glasses connected they go through the voice
     * dialog on the glasses (the same search as spoken words, «от … до …», transit, the choice
     * on the glasses), with the pressed mode. Without glasses the words wait for them (10 min):
     * OsmAnd's blind search ignored «от …» and took a wrong first hit (12-29: 381 km by car).
     */
    private void go(final String query, final String profile) {
        if (query == null || query.trim().length() == 0) return;
        if (!glassesConnected) {
            // the glasses app may be closed or still connecting: the route goes there once it connects
            pendingTyped = query.trim();
            pendingTypedProfile = profile;
            pendingTypedAt = System.currentTimeMillis();
            statusGuidance = Lang.t("очки не подключены: откройте «Навигацию» на очках, маршрут «", "glasses not connected: open «Navigation» on the glasses, the route «") + query.trim() + Lang.t("» уйдёт туда", "» will go there");
            android.util.Log.i("NavRoute", "typed «" + query.trim() + "» kept until the glasses connect");
            return;
        }
        NavMessage t = new NavMessage(NavMessage.TYPE_TYPED).put(NavKeys.QUERY, query.trim());
        if (profile != null) t.put(NavKeys.PROFILE, profile);
        boolean sent = glasses.send(t);
        android.util.Log.i("NavRoute", "typed «" + query.trim() + "» " + profile + " to the glasses: " + sent);
        statusGuidance = sent ? Lang.t("ищу как голосом: «", "searching as by voice: «") + query.trim() + Lang.t("», выбор на очках", "», choose on the glasses")
                : Lang.t("очки не ответили, попробуйте ещё раз", "the glasses didn't answer, try again");
    }

    /** Route asked by the voice dialog on the glasses; the outcome goes back as TYPE_GO_RESULT. */
    private void goFromGlasses(NavMessage m) {
        final String req = m.get(NavKeys.REQUEST, "");
        final boolean shared = m.getBool(NavKeys.SHARED);
        final String profile = m.get(NavKeys.PROFILE, NavKeys.PROFILE_WALK);
        pressMode(profile);
        if (m.has(NavKeys.LAT)) { // bound to this route's own place: another route in OsmAnd drops it
            pressedDestLat = Geo.fromE6(m.getInt(NavKeys.LAT, 0));
            pressedDestLon = Geo.fromE6(m.getInt(NavKeys.LON, 0));
        }
        final boolean coords = m.has(NavKeys.LAT);
        final String query = m.get(NavKeys.QUERY, "");
        final String name = m.get(NavKeys.NAME, query);
        double[] dfix = airportFix(Geo.fromE6(m.getInt(NavKeys.LAT, 0)), Geo.fromE6(m.getInt(NavKeys.LON, 0)), name);
        final double lat = dfix[0];
        final double lon = dfix[1];
        endPreview(); // a new request replaces a preview on the glasses
        final int gen = ++routeGen; // answers for older requests are dropped
        resetDestLat = Double.NaN;
        if (NavKeys.PROFILE_TRANSIT.equals(profile)) {
            // own trips only when the glasses ask for them (menu switch); else Google Maps as before
            if (coords && m.getBool(NavKeys.OWN_TRANSIT)) transitOptions(req, m, lat, lon, name);
            else openTransit(req, coords, lat, lon, query);
            return;
        }
        if (trip != null) endTrip("new route");
        if (osmand.installedPackage() == null) {
            goResult(req, false, Lang.t("OsmAnd не установлен", "OsmAnd is not installed"));
            return;
        }
        if (!OsmAndLink.STATE_OK.equals(osmand.state())) {
            goResult(req, false, Lang.t("Нет связи с OsmAnd: Меню → Плагины → «Мост навигации»", "No link to OsmAnd: Menu → Plugins → «Мост навигации»"));
            return;
        }
        boolean named = coords && pendingStartAt > 0 && System.currentTimeMillis() - pendingStartAt < 15 * 60000;
        if (coords && m.has(NavKeys.FROM_LAT)) {
            // «Откуда» chosen on the glasses
            pendingStartLat = Geo.fromE6(m.getInt(NavKeys.FROM_LAT, 0));
            pendingStartLon = Geo.fromE6(m.getInt(NavKeys.FROM_LON, 0));
            pendingStartName = m.get(NavKeys.FROM_NAME, "");
            named = true;
        }
        if (named) {
            double[] sf = airportFix(pendingStartLat, pendingStartLon, pendingStartName);
            pendingStartLat = sf[0];
            pendingStartLon = sf[1];
        }
        pendingStartAt = 0;
        if (named) {
            // Dmitry 12-28: no runs. Near the real position = an ordinary route from GPS; far
            // (or no fix) = a still preview on the glasses only, OsmAnd gets nothing
            Location real = lastLocation;
            int d = kz.rokid.navshared.RunRule.decide(pendingStartLat, pendingStartLon,
                    real == null ? Double.NaN : real.getLatitude(), real == null ? Double.NaN : real.getLongitude(),
                    real == null ? 0 : real.getTime(), System.currentTimeMillis());
            android.util.Log.i("NavRoute", "named start «" + pendingStartName + "»: " + (d == 0 ? "here" : d == 1 ? "far" : "no GPS fix"));
            if (d != kz.rokid.navshared.RunRule.HERE) {
                // the old route must not come back after the preview closes (12-28 12:44)
                resetRoute("new preview request", false);
                startPreview(req, pendingStartLat, pendingStartLon, pendingStartName, lat, lon, name, profile,
                        d == kz.rokid.navshared.RunRule.NO_FIX);
                return;
            }
        }
        final Location here = bestLocation();
        if (!coords && here == null) {
            goResult(req, false, Lang.t("Нет координат телефона", "No phone position"));
            return;
        }
        final double oldLat = destLat;
        final double oldLon = destLon;
        bringOsmAndToFront();
        statusGuidance = Lang.t("очки: маршрут к «", "glasses: route to «") + name + "»";
        if (coords) {
            goName = name;
            goLat = lat;
            goLon = lon;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("goName", name)
                    .putString("goLat", Double.toString(lat)).putString("goLon", Double.toString(lon)).apply();
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen != routeGen) {
                    android.util.Log.i("NavRoute", "go " + req + " dropped: a newer request or a reset came");
                    return;
                }
                boolean ok = coords ? osmand.navigate(name, lat, lon, profile)
                        : osmand.navigateSearch(query, profile, here.getLatitude(), here.getLongitude());
                if (!ok) {
                    goResult(req, false, Lang.t("OsmAnd не принял запрос", "OsmAnd refused the request"));
                    return;
                }
                checkRouteStarted(req, coords, lat, lon, oldLat, oldLon, 0);
                if (coords && shared) {
                    final String rp = NavKeys.PROFILE_CAR.equals(profile) ? "car"
                            : NavKeys.PROFILE_BIKE.equals(profile) ? "bike" : "foot";
                    mapHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            startShared(rp, lat, lon, here, true);
                        }
                    });
                } else {
                    sharedLat = Double.NaN;
                }
            }
        }, 2000);
    }

    /** Waits up to ~24 s for OsmAnd to show the new destination in getAppInfo. */
    private void checkRouteStarted(final String req, final boolean coords, final double lat, final double lon,
                                   final double oldLat, final double oldLon, final int tries) {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                double dl = destLat;
                double dn = destLon;
                boolean started;
                if (Double.isNaN(dl)) started = false;
                else if (coords) started = Geo.distance(dl, dn, lat, lon) < 300;
                else started = Double.isNaN(oldLat) || Geo.distance(dl, dn, oldLat, oldLon) > 30;
                if (started) {
                    goResult(req, true, Lang.t("OsmAnd ведёт к цели", "OsmAnd is guiding"));
                } else if (tries < 7) {
                    checkRouteStarted(req, coords, lat, lon, oldLat, oldLon, tries + 1);
                } else {
                    android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                    boolean locked = km != null && km.isKeyguardLocked();
                    goResult(req, false, locked
                            ? Lang.t("Разблокируйте телефон и повторите: OsmAnd не начал маршрут", "Unlock the phone and retry: OsmAnd did not start the route")
                            : Lang.t("OsmAnd не построил маршрут за 25 с. Повторите или постройте в OsmAnd", "OsmAnd built no route in 25 s. Retry or build it in OsmAnd"));
                }
            }
        }, 3000);
    }

    private void bringOsmAndToFront() {
        String pkg = osmand.installedPackage();
        Intent launch = pkg == null ? null : getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) return;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch); // works from the background only with "display over other apps"
        } catch (Exception ignored) {
            // OsmAnd may already be in front
        }
    }

    /** OsmAnd cannot route by public transport through its API: hand the trip to Google Maps. */
    private void openTransit(String req, boolean coords, double lat, double lon, String query) {
        String dest;
        try {
            dest = coords ? String.format(java.util.Locale.US, "%.6f,%.6f", lat, lon)
                    : java.net.URLEncoder.encode(query, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            dest = query;
        }
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                "https://www.google.com/maps/dir/?api=1&travelmode=transit&destination=" + dest));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            getPackageManager().getPackageInfo("com.google.android.apps.maps", 0);
            i.setPackage("com.google.android.apps.maps");
        } catch (Exception ignored) {
            // no Google Maps: any browser
        }
        try {
            startActivity(i);
            if (trip != null) endTrip("Google Maps");
            endRouteForTransit();
            goResult(req, true, Lang.t("Маршрут в Google Картах на телефоне", "Route in Google Maps on the phone"));
        } catch (Exception e) {
            goResult(req, false, Lang.t("Не удалось открыть Google Карты", "Could not open Google Maps"));
        }
    }

    // ---- public transport (first version: direct lines from OSM, Baku) ---------------------

    private volatile kz.rokid.navshared.TransitTrip trip;
    private List<kz.rokid.navshared.TransitPlanner.Option> transitOpts;
    private double tsLat, tsLon, tdLat, tdLon;
    private String tdName = "", tsName = "";
    private boolean tsElsewhere;
    private long tripDoneAt;

    /** Finds direct lines (downloading the area's lines once) and offers them on the glasses. */
    private void transitOptions(final String req, NavMessage m, double dLat0, double dLon0, final String name) {
        double[] dfix = airportFix(dLat0, dLon0, name);
        final double dLat = dfix[0];
        final double dLon = dfix[1];
        Location real = lastLocation;
        double sLat, sLon;
        String sName = "";
        boolean elsewhere;
        if (m.has(NavKeys.FROM_LAT)) {
            sLat = Geo.fromE6(m.getInt(NavKeys.FROM_LAT, 0));
            sLon = Geo.fromE6(m.getInt(NavKeys.FROM_LON, 0));
            sName = m.get(NavKeys.FROM_NAME, "");
        } else if (pendingStartAt > 0 && System.currentTimeMillis() - pendingStartAt < 15 * 60000) {
            sLat = pendingStartLat;
            sLon = pendingStartLon;
            sName = pendingStartName;
        } else {
            Location here = bestLocation();
            if (here == null) {
                goResult(req, false, Lang.t("Нет координат телефона: включите геолокацию", "No phone position: turn on location"));
                return;
            }
            sLat = here.getLatitude();
            sLon = here.getLongitude();
        }
        pendingStartAt = 0;
        if (sName.length() > 0) {
            double[] sf = airportFix(sLat, sLon, sName);
            sLat = sf[0];
            sLon = sf[1];
        }
        // a named start near the real position is "here"; far (or no fix) = a still preview
        int d = kz.rokid.navshared.RunRule.decide(sLat, sLon, real == null ? Double.NaN : real.getLatitude(),
                real == null ? Double.NaN : real.getLongitude(), real == null ? 0 : real.getTime(), System.currentTimeMillis());
        elsewhere = d != kz.rokid.navshared.RunRule.HERE;
        if (!elsewhere && real != null) {
            sLat = real.getLatitude();
            sLon = real.getLongitude();
        }
        tsLat = sLat;
        tsLon = sLon;
        tsName = sName == null ? "" : sName;
        tsElsewhere = elsewhere; // the chosen line is then only previewed
        tdLat = dLat;
        tdLon = dLon;
        tdName = name == null ? "" : name;
        statusGuidance = Lang.t("транспорт: ищу линии…", "transit: looking for lines…");
        final double fsLat = sLat, fsLon = sLon;
        new Thread(new Runnable() {
            @Override
            public void run() {
                NavMessage o = new NavMessage(NavMessage.TYPE_TRANSIT_OPTIONS).put(NavKeys.REQUEST, req);
                // timetable plans from Transitous first (any city it covers); our OSM lines
                // (shipped Baku lines offline, Overpass elsewhere) when it has none or is offline
                List<kz.rokid.navshared.TransitPlanner.Option> tt = TransitData.transitous(fsLat, fsLon, dLat, dLon, userAgent());
                List<kz.rokid.navshared.TransitRoute> net = null;
                List<kz.rokid.navshared.TransitPlanner.Option> opts;
                if (tt != null && !tt.isEmpty()) {
                    opts = tt;
                    net = new java.util.ArrayList<kz.rokid.navshared.TransitRoute>();
                } else {
                    net = TransitData.around(getApplicationContext(), fsLat, fsLon, dLat, dLon);
                    opts = net == null
                            ? new java.util.ArrayList<kz.rokid.navshared.TransitPlanner.Option>()
                            : kz.rokid.navshared.TransitPlanner.plan(net, fsLat, fsLon, dLat, dLon, 3);
                }
                transitOpts = opts;
                for (int i = 0; i < opts.size(); i++) o.put(NavKeys.optionLabel(i), opts.get(i).label());
                o.put(NavKeys.COUNT, opts.size());
                String city = PlaceFinder.cityAt(dLat, dLon);
                int walkMin = TransitData.lastWalkMin;
                if (tt != null && opts.isEmpty()) {
                    // Transitous answered: there is no fitting trip (that is the fact, not a busy server)
                    o.put(NavKeys.NOTE, Lang.t("Транспортом с одной пересадкой не нашёл.", "No transit trip with at most one change.")
                            + (walkMin > 0 ? Lang.t(" Пешком ~", " On foot ~") + Fmt.duration(walkMin * 60) : Lang.t(" Можно пешком или на машине", " Walk or drive instead")));
                } else if (net == null) o.put(NavKeys.NOTE, busyText(Lang.t("Нет данных о транспорте", "No transit data")) + Lang.t(". Можно пешком или на машине", ". Walk or drive instead"));
                else if (opts.isEmpty()) o.put(NavKeys.NOTE, net.isEmpty()
                        ? Lang.t("Для ", "For ") + (city.length() > 0 ? city : Lang.t("этого места", "this place")) + Lang.t(" в OSM нет линий транспорта. Можно пешком или на машине", ": OSM has no transit lines. Walk or drive instead")
                        : Lang.t("Нет маршрутов с одной пересадкой (пешком быстрее или далеко от остановок)", "No routes with at most one change (walking is faster or stops are far)"));
                else if (tt != null && !tt.isEmpty()) o.put(NavKeys.NOTE, kz.rokid.navshared.Transitous.credit());
                else o.put(NavKeys.NOTE, Lang.t("Время примерное: расписания нет", "Times are estimates: no timetable"));
                android.util.Log.i("NavTransit", "options for «" + tdName + "»: " + opts.size()
                        + (tt != null && !tt.isEmpty() ? " from Transitous" : net == null ? " (no data)" : " from " + net.size() + " OSM lines"));
                statusGuidance = Lang.t("транспорт: вариантов ", "transit: options ") + opts.size();
                glasses.send(o);
            }
        }, "transit-plan").start();
    }

    /**
     * Why data is missing, in words: servers that refused (HTTP 429/503, refused connection)
     * are busy, not a missing internet connection.
     */
    static String busyText(String what) {
        String e = MapFetcher.lastError;
        boolean busy = MapFetcher.PICKER.allBusy(System.currentTimeMillis())
                || e.contains("заняты") || e.contains("busy") || e.contains("HTTP 429") || e.contains("HTTP 503") || e.contains("HTTP 504")
                || e.contains("ConnectException") || e.contains("нет ответа") || e.contains("no answer");
        boolean offline = e.contains("нет интернета") || e.contains("no internet");
        if (busy && !offline) return what + Lang.t(": серверы данных заняты, попробуйте через пару минут", ": data servers are busy, try in a couple of minutes");
        return what + Lang.t(" (нужен интернет)", " (needs internet)");
    }

    /** «RokidNavBridge/0.6.15 (+repository page)»: Transitous asks for the app, version and a contact. */
    private String userAgent() {
        String v = "?";
        try {
            v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            // keep "?"
        }
        return "RokidNavBridge/" + v + " (+https://github.com/Dmitry1973/Rokid_updates)";
    }

    /** The glasses chose a line (or Google Maps = -1). */
    private void transitGo(NavMessage m) {
        final String req = m.get(NavKeys.REQUEST, "");
        int i = m.getInt(NavKeys.INDEX, -1);
        List<kz.rokid.navshared.TransitPlanner.Option> opts = transitOpts;
        if (i < 0 || opts == null || i >= opts.size()) {
            openTransit(req, true, tdLat, tdLon, tdName);
            return;
        }
        final kz.rokid.navshared.TransitPlanner.Option o = opts.get(i);
        final boolean preview = tsElsewhere;
        if (!preview) {
            if (trip != null) endTrip("another trip");
            endRouteForTransit(); // OsmAnd's own route must not guide this trip
        }
        final double sLat = tsLat, sLon = tsLon, dLat = tdLat, dLon = tdLon;
        final String dName = tdName;
        final int tgen = routeGen;
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                kz.rokid.navshared.TransitRoute r = o.route;
                List<double[]> dashed = new java.util.ArrayList<double[]>();
                double[] line = transitLine(routeFetcher, o, sLat, sLon, dLat, dLon, dashed);
                dashedLine = line;
                dashedParts = dashed;
                if (preview) {
                    // far start: the trip as a still picture, nothing is guided
                    showPreview(tgen, req, line, sLat, sLon, dLat, dLon, transitPreviewText(o),
                            kz.rokid.navshared.PreviewStages.forTransit(o, sLat, sLon, tsName.length() > 0 ? tsName : Lang.t("начало", "start"), dLat, dLon, dName),
                            Lang.t("Просмотр: вы далеко от начала", "Preview: you are far from the start"));
                    return;
                }
                route = line;
                routeAt = System.currentTimeMillis();
                routeDestLat = dLat;
                routeDestLon = dLon;
                routeSent = sendRoute(line, dLat, dLon, true);
                routeAgreeSent = true;
                tripDoneAt = 0;
                trip = new kz.rokid.navshared.TransitTrip(o, dLat, dLon, dName);
                android.util.Log.i("NavTransit", "trip: " + o.label() + ", from «" + r.name(o.from) + "» to «" + r.name(o.to) + "»"
                        + (o.change() ? ", then «" + o.route2.name(o.from2) + "» to «" + o.route2.name(o.to2) + "»" : "")
                        + ", walk " + o.walk1 + "+" + o.walkX + "+" + o.walk2 + " m");
                goResult(req, true, r.title() + Lang.t(": от «", ": from «") + r.name(o.from) + "», " + o.stops() + Lang.t(" ост. до «", " stops to «") + r.name(o.to) + "»"
                        + (o.change() ? Lang.t(", пересадка на ", ", change to ") + o.route2.title() + Lang.t(" до «", " to «") + o.route2.name(o.to2) + "»" : ""));
                sendNow();
            }
        });
    }

    /** Parts of {@link #dashedLine} drawn dashed on the glasses (metro, straight walks). */
    private volatile double[] dashedLine;
    private volatile List<double[]> dashedParts;

    /**
     * The whole trip as one line: walks along streets (OSRM foot; without network a straight walk
     * is dashed), rides along their streets (metro and lines without a shape dashed).
     */
    static double[] transitLine(RouteFetcher rf, kz.rokid.navshared.TransitPlanner.Option o, double sLat, double sLon,
                                double dLat, double dLon, List<double[]> dashed) {
        kz.rokid.navshared.TransitRoute r = o.route;
        // lines downloaded for any city come without streets: fetch the chosen ones' ways now
        if (!r.metro()) TransitData.fetchShape(r);
        if (o.change() && !o.route2.metro()) TransitData.fetchShape(o.route2);
        List<double[]> parts = new java.util.ArrayList<double[]>();
        walkPart(rf, parts, dashed, sLat, sLon, r.lat(o.from), r.lon(o.from));
        ridePart(parts, dashed, r, o.from, o.to);
        kz.rokid.navshared.TransitRoute last = r;
        int lastStop = o.to;
        if (o.change()) {
            kz.rokid.navshared.TransitRoute r2 = o.route2;
            walkPart(rf, parts, dashed, r.lat(o.to), r.lon(o.to), r2.lat(o.from2), r2.lon(o.from2));
            ridePart(parts, dashed, r2, o.from2, o.to2);
            last = r2;
            lastStop = o.to2;
        }
        walkPart(rf, parts, dashed, last.lat(lastStop), last.lon(lastStop), dLat, dLon);
        int len = 0;
        for (double[] p : parts) len += p.length;
        double[] line = new double[len];
        int at = 0;
        for (double[] p : parts) {
            System.arraycopy(p, 0, line, at, p.length);
            at += p.length;
        }
        return line;
    }

    static String transitPreviewText(kz.rokid.navshared.TransitPlanner.Option o) {
        kz.rokid.navshared.TransitRoute r = o.route;
        return o.label().split(" · ~")[0] + Lang.t(": от «", ": from «") + r.name(o.from) + Lang.t("» до «", "» to «") + r.name(o.to) + "»"
                + (o.change() ? Lang.t(", дальше ", ", then ") + o.route2.title() + Lang.t(" до «", " to «") + o.route2.name(o.to2) + "»" : "")
                + ", ~" + o.minutes + Lang.t("\u00a0мин", "\u00a0min");
    }

    private static void walkPart(RouteFetcher rf, List<double[]> parts, List<double[]> dashed, double aLat, double aLon, double bLat, double bLon) {
        if (Geo.distance(aLat, aLon, bLat, bLon) < 15) return;
        double[] w = rf.fetch("foot", aLat, aLon, bLat, bLon, -1);
        if (w == null) {
            w = new double[] {aLat, aLon, bLat, bLon};
            dashed.add(w);
        }
        parts.add(w);
    }

    private static void ridePart(List<double[]> parts, List<double[]> dashed, kz.rokid.navshared.TransitRoute r, int from, int to) {
        double[] l = r.line(from, to);
        parts.add(l);
        if (r.metro() || !r.hasShape()) dashed.add(l);
    }

    /** Two short lines for the glasses, spoken prompts once; the trip ends a minute after arrival. */
    private void transitLines(kz.rokid.navshared.TransitTrip tt, NavMessage msg, long now) {
        tt.update(posLat, posLon);
        msg.put(NavKeys.ACTIVE, true);
        msg.put(NavKeys.TRANSIT_1, tt.line1).put(NavKeys.TRANSIT_2, tt.line2);
        if (tt.leftM >= 0) msg.put(NavKeys.LEFT_DIST, tt.leftM);
        if (tt.leftS >= 0) msg.put(NavKeys.LEFT_TIME, tt.leftS);
        if (tt.destName.length() > 0) msg.put(NavKeys.DEST_NAME, tt.destName);
        String say = tt.takeSay();
        if (say != null) {
            android.util.Log.i("NavTransit", "say: " + say);
            speech.say(say, "tr" + now);
        }
        statusGuidance = Lang.t("транспорт: ", "transit: ") + tt.line1;
        if (tt.phase == kz.rokid.navshared.TransitTrip.DONE) {
            if (tripDoneAt == 0) tripDoneAt = now;
            else if (now - tripDoneAt > 60000) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        endTrip("arrived");
                    }
                });
            }
        }
    }

    private void endTrip(String why) {
        if (trip == null) return;
        trip = null;
        android.util.Log.i("NavTransit", "trip ended: " + why);
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                route = null;
                routeDestLat = Double.NaN;
                routeDestLon = Double.NaN;
                glasses.send(new NavMessage(NavMessage.TYPE_ROUTE)); // clear the trip line
            }
        });
    }

    /**
     * The trip went to Google Maps: the old OsmAnd route (and our line) must not keep guiding
     * the glasses towards the previous destination.
     */
    private void endRouteForTransit() {
        boolean stopped = OsmAndLink.STATE_OK.equals(osmand.state()) && osmand.stopNavigation();
        android.util.Log.i("NavRoute", "transit: OsmAnd navigation stopped " + stopped);
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                sharedAt = 0; // no hand-over to wait out: we ended it ourselves
                dropShared("our route ended (public transport or end of a run)");
                route = null;
                routeDestLat = Double.NaN;
                routeDestLon = Double.NaN;
                glasses.send(new NavMessage(NavMessage.TYPE_ROUTE)); // clear the line
                guidance.clear();
                sendNow();
            }
        });
    }

    // ---- a named start far away ("от … до …", «Откуда»): a still preview, never a run ------

    private volatile long pendingStartAt;
    private volatile double pendingStartLat, pendingStartLon;
    private volatile String pendingStartName;
    /** A preview is on the glasses: our line only; the map work leaves it alone until closed. */
    private volatile boolean previewActive;

    /**
     * "от X до Y" (optionally with a city: "баку из аэропорта до гостиницы ибис"): X becomes the
     * start (first hit near the city or the phone), Y is searched around X.
     */
    private NavMessage findFromTo(String[] ft, Location here) {
        String from = ft[0], to = ft[1], city = ft[2];
        double hLat = here == null ? 0 : here.getLatitude();
        double hLon = here == null ? 0 : here.getLongitude();
        // "<place> <city>": find() moves the search to the city and keeps Nominatim's order
        NavMessage a = PlaceFinder.find(city.length() > 0 ? from + " " + city : from, hLat, hLon);
        if (a.getInt(NavKeys.COUNT, 0) == 0) {
            return new NavMessage(NavMessage.TYPE_PLACES).put(NavKeys.COUNT, 0)
                    .put(NavKeys.ERROR, Lang.t("Не нашёл, откуда: ", "Start not found: ") + from + (city.length() > 0 ? " (" + city + ")" : ""));
        }
        double sLat = Geo.fromE6(a.getInt(NavKeys.placeLat(0), 0));
        double sLon = Geo.fromE6(a.getInt(NavKeys.placeLon(0), 0));
        String sName = a.get(NavKeys.placeName(0), from);
        NavMessage b = PlaceFinder.find(to, sLat, sLon, true);
        pendingStartLat = sLat;
        pendingStartLon = sLon;
        pendingStartName = sName;
        pendingStartAt = System.currentTimeMillis();
        android.util.Log.i("NavRoute", "from-to: city «" + city + "», start «" + sName + "» " + Math.round(sLat * 1e5) / 1e5
                + "," + Math.round(sLon * 1e5) / 1e5 + ", " + b.getInt(NavKeys.COUNT, 0) + " places for «" + to + "»");
        if (b.getInt(NavKeys.COUNT, 0) == 0) {
            return new NavMessage(NavMessage.TYPE_PLACES).put(NavKeys.COUNT, 0)
                    .put(NavKeys.ERROR, Lang.t("Откуда нашёл: ", "Start found: ") + sName + Lang.t(". Не нашёл, куда: ", ". Destination not found: ") + to);
        }
        String note = b.get(NavKeys.NOTE, "");
        b.put(NavKeys.NOTE, Lang.t("От: ", "From: ") + sName + (note.length() > 0 ? ". " + note : Lang.t(". Куда:", ". Where to:")));
        return b;
    }

    /**
     * A named start far away (or no GPS fix): the route from it as a still picture on the glasses
     * («Просмотр»: overview, length, time). OsmAnd gets nothing; the position stays the real one.
     */
    private void startPreview(final String req, final double sLat, final double sLon, final String sName,
                              final double dLat, final double dLon, final String dName, String profile, final boolean noFix) {
        final String rp = NavKeys.PROFILE_CAR.equals(profile) ? "car" : NavKeys.PROFILE_BIKE.equals(profile) ? "bike" : "foot";
        statusGuidance = Lang.t("просмотр маршрута", "route preview");
        final int gen = routeGen;
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                double[] r = withStart(routeFetcher.fetch(rp, sLat, sLon, dLat, dLon, -1, -1, 0, -1, 0), sLat, sLon);
                double len = routeFetcher.lastLength;
                android.util.Log.i("NavRoute", "preview line " + rp + ": " + (r == null ? "failed" : Math.round(len) + " m"));
                if (r == null) {
                    goResult(req, false, Lang.t("Нет линии маршрута (нет интернета или сервер маршрутов не ответил). Просмотр не показан", "No route line (no internet or the routing server didn't answer). No preview"));
                    return;
                }
                double sp = "car".equals(rp) ? 11 : "bike".equals(rp) ? 4 : 1.3;
                if (gen != routeGen) return;
                String text = Lang.t("От «", "From «") + sName + Lang.t("» до «", "» to «") + dName + "»: " + Fmt.distance((int) Math.round(len))
                        + ", ~" + Fmt.duration((int) Math.round(len / sp));
                java.util.List<kz.rokid.navshared.PreviewStages.Stage> st = lineStages(mapFetcher, r, routeFetcher.lastSteps, sName, dName, "car".equals(rp));
                showPreview(gen, req, r, sLat, sLon, dLat, dLon, text, st, noFix ? Lang.t("Просмотр: нет GPS", "Preview: no GPS") : Lang.t("Просмотр: вы далеко от начала", "Preview: you are far from the start"));
            }
        });
    }

    /** Stages of a car/bike/foot preview; turns name the street taken, from the tiles on the phone. */
    static java.util.List<kz.rokid.navshared.PreviewStages.Stage> lineStages(MapFetcher mf, double[] r,
            java.util.List<RouteFetcher.Step> steps, String sName, String dName, boolean car) {
        if (steps != null && !steps.isEmpty()) {
            // the router's own turns with their street names: any city, no map needed
            java.util.List<kz.rokid.navshared.OsmAndGpx.Turn> ts = new java.util.ArrayList<kz.rokid.navshared.OsmAndGpx.Turn>();
            for (RouteFetcher.Step x : steps) {
                ts.add(new kz.rokid.navshared.OsmAndGpx.Turn(kz.rokid.navshared.PreviewStages.nearestIndex(r, x.lat, x.lon), x.what, x.street));
            }
            return kz.rokid.navshared.PreviewStages.forTurns(r, ts, sName, dName, car);
        }
        java.util.List<kz.rokid.navshared.PreviewStages.Stage> st = kz.rokid.navshared.PreviewStages.forLine(r, sName, dName, car);
        for (kz.rokid.navshared.PreviewStages.Stage x : st) {
            if (Double.isNaN(x.probeLat)) continue;
            String street = mf.streetName(x.probeLat, x.probeLon, 25);
            if (street == null && !Double.isNaN(x.probe2Lat)) street = mf.streetName(x.probe2Lat, x.probe2Lon, 25);
            if (street != null) x.label = x.label.replaceFirst(" · ", Lang.t(" на ", " on ") + street + " · ");
        }
        return st;
    }

    /** Sends a preview line and its text; map thread. */
    private void showPreview(int reqGen, String req, double[] line, double sLat, double sLon, double dLat, double dLon, String text,
                             java.util.List<kz.rokid.navshared.PreviewStages.Stage> stages, String why) {
        if (reqGen != routeGen) {
            // replaced, reset or closed while it was being prepared: a closed preview never returns
            android.util.Log.i("NavRoute", "preview «" + text + "» dropped: a newer request or reset came first");
            return;
        }
        previewDestLat = dLat;
        previewDestLon = dLon;
        final int pg = pjobs.open();
        previewActive = true;
        hasRoute = true;
        previewAtLat = sLat;
        previewAtLon = sLon;
        // the cell around him stays on the glasses (kept apart there): not resent afterwards
        ovLat = Double.NaN; // main roads of this route for the overview
        // order matters (12-28 on the glasses: the overview stayed «загружаю главные дороги»):
        // the preview opens first, then its line, then the roads; older glasses cleared the roads
        // when the preview opened, so roads sent before it were lost
        glasses.send(new NavMessage(NavMessage.TYPE_GO_RESULT).put(NavKeys.OK, true).put(NavKeys.TEXT, text)
                .put(NavKeys.REQUEST, req).put(NavKeys.PREVIEW, true)
                .put(NavKeys.STAGES, kz.rokid.navshared.PreviewStages.encode(stages)).put(NavKeys.PREVIEW_WHY, why)
                .put(NavKeys.LAT, Geo.e6(sLat)).put(NavKeys.LON, Geo.e6(sLon)));
        route = line;
        routeAt = System.currentTimeMillis();
        routeDestLat = dLat;
        routeDestLon = dLon;
        routeSent = sendRoute(line, dLat, dLon, true);
        routeAgreeSent = true;
        sendOverviewRoads(line, dLat, dLon);
        statusGuidance = Lang.t("очки: просмотр", "glasses: preview");
        hidePreviewTrack();
        if (!SHARE_REQUEST.equals(req)) showPreviewTrack(line, Lang.t("Линия моста (не OsmAnd)", "Bridge line (not OsmAnd)"));
        // every stage's map ahead, in order: stepping on never waits for the phone
        previewStageList = stages;
        // the first stages may download (anywhere); the rest go now only if their map is on the
        // phone, else one stage ahead of where he looks (Overpass is not hammered for 24 cells)
        for (int i = 0; i < stages.size(); i++) {
            if (!pjobs.current(pg)) break;
            serveWanted(pg); // the stage he looks at now goes first
            sendPreviewCell(pg, stages.get(i).lat, stages.get(i).lon, false, i < 3);
        }
        if (pjobs.current(pg)) android.util.Log.i("NavRoute", "preview shown: " + text);
    }

    /** The glasses closed the preview: back to the real route (if OsmAnd has one). */
    private void endPreview() {
        if (!previewActive && !pjobs.isOpen()) return;
        routeGen++; // a preview still being prepared must not come back
        pjobs.close(); // queued cell work of it stops before it starts
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                previewActive = false;
                previewAtLat = Double.NaN;
                // his own cell is still on the glasses: no resend, no empty map after closing
                route = null;
                routeDestLat = Double.NaN;
                routeDestLon = Double.NaN;
                routeSent = false;
                glasses.send(new NavMessage(NavMessage.TYPE_ROUTE)); // the preview line goes
                android.util.Log.i("NavRoute", "preview closed");
                mapWork();
            }
        });
    }

    private volatile double previewAtLat = Double.NaN, previewAtLon = Double.NaN;
    private volatile double previewDestLat = Double.NaN, previewDestLon = Double.NaN;

    /**
     * He closed the preview on the glasses: it is gone like a reset. OsmAnd's plan to the same
     * place (a route he shared from OsmAnd stays planned there) is ignored until its
     * destination changes, and the track shown in OsmAnd goes. Main thread.
     */
    private void closedPreview() {
        if (!Double.isNaN(previewDestLat)) {
            resetDestLat = previewDestLat;
            resetDestLon = previewDestLon;
            resetAt = System.currentTimeMillis();
        }
        endPreview();
        hidePreviewTrack();
        pressedLine = null; // the mode of a closed preview says nothing about the next route
        guidance.clear();
        sendNow();
        android.util.Log.i("NavRoute", "preview closed by him: its route stays away");
    }

    /** An airport by name: its terminal stop instead of a point on the airfield (12-28, GYD). */
    private double[] airportFix(double lat, double lon, String name) {
        if (name == null || !PlaceFinder.airportQuery(name)) return new double[] {lat, lon};
        double[] t = TransitData.terminalStop(getApplicationContext(), lat, lon); // shipped lines (offline)
        String what = "terminal stop";
        if (t == null) {
            t = terminalBuilding(lat, lon); // any airport: OSM aeroway=terminal
            what = "terminal building";
        }
        if (t == null) return new double[] {lat, lon};
        android.util.Log.i("NavRoute", "airport «" + name + "»: " + what + " " + Math.round(Geo.distance(lat, lon, t[0], t[1])) + " m away used");
        return t;
    }

    /** The nearest OSM terminal (aeroway=terminal) within 4 km, or null (offline, none mapped). */
    static double[] terminalBuilding(double lat, double lon) {
        String json = MapFetcher.quickQuery(String.format(java.util.Locale.US,
                "[out:json][timeout:20];nwr[\"aeroway\"=\"terminal\"](around:4000,%.5f,%.5f);out center 20;", lat, lon));
        if (json == null) return null;
        try {
            org.json.JSONArray els = new org.json.JSONObject(json).getJSONArray("elements");
            double[] best = null;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < els.length(); i++) {
                org.json.JSONObject e = els.getJSONObject(i);
                org.json.JSONObject c = e.optJSONObject("center");
                double la = c != null ? c.optDouble("lat") : e.optDouble("lat");
                double lo = c != null ? c.optDouble("lon") : e.optDouble("lon");
                if (Double.isNaN(la) || Double.isNaN(lo)) continue;
                double d = Geo.distance(lat, lon, la, lo);
                if (d < bd) {
                    bd = d;
                    best = new double[] {la, lo};
                }
            }
            return best;
        } catch (org.json.JSONException e) {
            return null;
        }
    }
    /** The destination he reset: OsmAnd reporting it again does not bring the route back. */
    private volatile double resetDestLat = Double.NaN, resetDestLon = Double.NaN;
    private boolean osmPlanLogged;
    private final long startedAt = System.currentTimeMillis();
    private String pendingTyped, pendingTypedProfile;
    private long pendingTypedAt;
    private boolean resetLogged;
    private volatile long resetAt, resetStopAt;

    private void resetRoute(String why) {
        resetRoute(why, true);
    }

    /**
     * «Сбросить маршрут» (glasses menu or phone button), also before a preview: ends the route on
     * the glasses, our shared line and GPX, OsmAnd's navigation (even one he started in OsmAnd)
     * and the remembered destination. Nothing brings it back: reconnects, mode changes and late
     * answers check routeGen, and OsmAnd's old destination is ignored. Main thread.
     */
    private void resetRoute(String why, boolean tell) {
        routeGen++;
        pjobs.close();
        resetAt = System.currentTimeMillis();
        resetLogged = false;
        if (!Double.isNaN(destLat)) {
            resetDestLat = destLat;
            resetDestLon = destLon;
        } else if (!Double.isNaN(sharedLat)) {
            resetDestLat = sharedLat;
            resetDestLon = sharedLon;
        }
        if (pendingReroute != null) {
            handler.removeCallbacks(pendingReroute);
            pendingReroute = null;
        }
        pendingStartAt = 0;
        trip = null;
        osmShared = null;
        pressedLine = null;
        hidePreviewTrack();
        boolean stopped = OsmAndLink.STATE_OK.equals(osmand.state()) && osmand.stopNavigation();
        destLat = Double.NaN;
        destLon = Double.NaN;
        goName = null;
        goLat = Double.NaN;
        goLon = Double.NaN;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("goName").remove("goLat").remove("goLon").apply();
        android.util.Log.i("NavRoute", "route reset (" + why + "), OsmAnd navigation stopped " + stopped);
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                sharedAt = 0;
                dropShared("reset");
                previewActive = false;
                previewAtLat = Double.NaN;
                route = null;
                routeDestLat = Double.NaN;
                routeDestLon = Double.NaN;
                routeSent = false;
                ovLat = Double.NaN;
                // sentCell kept: the glasses keep his own cell, a reset needs no 241 KB resend
                glasses.send(new NavMessage(NavMessage.TYPE_ROUTE));
                guidance.clear();
                hasRoute = false;
                sendNow();
                mapWork();
            }
        });
        if (tell) statusGuidance = Lang.t("маршрут сброшен", "route reset");
    }

    private void goResult(String req, boolean ok, String text) {
        statusGuidance = Lang.t("очки: ", "glasses: ") + text;
        glasses.send(new NavMessage(NavMessage.TYPE_GO_RESULT).put(NavKeys.OK, ok).put(NavKeys.TEXT, text)
                .put(NavKeys.REQUEST, req));
        android.util.Log.i("NavRoute", "go " + req + " result " + ok + ": " + text);
    }

    // ---- OsmAnd ---------------------------------------------------------------------------

    /** Polls getAppInfo once a second; OsmAnd's turn callbacks alone are too sparse. */
    private void pollOsmAnd() {
        long now = System.currentTimeMillis();
        if (OsmAndLink.STATE_OK.equals(osmand.state()) && glassesConnected) {
            Bundle info = osmand.getAppInfo();
            if (info == null) {
                appInfoRefused = true;
            } else {
                appInfoRefused = false;
                if (now - osmProfileAt > 4000) {
                    osmProfileAt = now;
                    String prevOm = osmProfile;
                    osmProfile = osmand.getPreference("application_mode");
                    String lp = NavKeys.lineProfile(osmProfile);
                    if (pressedLine != null && prevOm != null && osmProfile != null && !osmProfile.equals(prevOm)
                            && now - pressedAt > 15000) {
                        // he switched the profile in OsmAnd after pressing a mode: OsmAnd wins again
                        if (!pressedLine.equals(lp)) android.util.Log.i("NavRoute", "OsmAnd profile " + osmProfile + " now wins");
                        pressedLine = null;
                    }
                    if (prevOm != null && osmProfile != null && !osmProfile.equals(prevOm) && lp != null
                            && !Double.isNaN(sharedLat) && !lp.equals(sharedProfile) && reroutingTo == null
                            && now - sharedAt > 10000) {
                        // profile switched in OsmAnd: new line for both with that profile
                        final String nlp = lp;
                        final int gen = routeGen;
                        final double sLat = sharedLat, sLon = sharedLon;
                        android.util.Log.i("NavRoute", "OsmAnd profile now " + osmProfile + ", new shared line");
                        reroutingTo = nlp;
                        sharedAt = now;
                        mapHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    startShared(nlp, sLat, sLon, null, true, gen);
                                } finally {
                                    reroutingTo = null;
                                }
                            }
                        }, 1000);
                    }
                    statusOsmProfile = osmProfile == null ? Lang.t("профиль OsmAnd не читается", "OsmAnd profile unreadable") : osmProfile;
                }
                lastAppInfoAt = now;
                if (!tracksCleaned) {
                    tracksCleaned = true;
                    mapHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            cleanupTracks();
                        }
                    });
                }
                osmLeft = info.containsKey("leftDistance") ? info.getInt("leftDistance") : -1;
                Parcelable dest = info.getParcelable("destinationLocation");
                // OsmAnd reports planned routes too (no follow flag in its API): a route that
                // cannot start where he is is a plan from elsewhere; one he reset stays ignored
                // until its destination changes. Neither gives a line or turns on the glasses.
                boolean ignored = false;
                if (dest instanceof ALatLon && !Double.isNaN(posLat) && !OsmAndPlanRule.startsHere(posLat, posLon,
                        ((ALatLon) dest).getLatitude(), ((ALatLon) dest).getLongitude(), osmLeft)) {
                    ignored = true;
                    if (!osmPlanLogged) {
                        osmPlanLogged = true;
                        android.util.Log.i("NavRoute", "OsmAnd route " + osmLeft + " m starts elsewhere ("
                                + Math.round(Geo.distance(posLat, posLon, ((ALatLon) dest).getLatitude(),
                                ((ALatLon) dest).getLongitude())) + " m straight from here): a plan, ignored");
                    }
                } else {
                    osmPlanLogged = false;
                }
                if (!Double.isNaN(resetDestLat) && (!(dest instanceof ALatLon)
                        || Geo.distance(resetDestLat, resetDestLon, ((ALatLon) dest).getLatitude(), ((ALatLon) dest).getLongitude()) >= 50)) {
                    // the reset route is gone from OsmAnd (or another one came): a new start of
                    // the same place later is his new route and must show
                    android.util.Log.i("NavRoute", "reset destination gone from OsmAnd: no longer ignored");
                    resetDestLat = Double.NaN;
                    resetDestLon = Double.NaN;
                }
                if (pressedLine != null && dest instanceof ALatLon) {
                    double pa = ((ALatLon) dest).getLatitude(), po = ((ALatLon) dest).getLongitude();
                    if (Double.isNaN(pressedDestLat)) {
                        pressedDestLat = pa;
                        pressedDestLon = po;
                    } else if (Geo.distance(pressedDestLat, pressedDestLon, pa, po) > 300) {
                        // a route he started in OsmAnd itself: its profile counts again
                        android.util.Log.i("NavRoute", "new destination in OsmAnd: pressed mode " + pressedLine + " dropped");
                        pressedLine = null;
                    }
                }
                if (ignored) {
                    destLat = Double.NaN;
                    destLon = Double.NaN;
                } else if (dest instanceof ALatLon && !Double.isNaN(resetDestLat)
                        && Geo.distance(resetDestLat, resetDestLon, ((ALatLon) dest).getLatitude(), ((ALatLon) dest).getLongitude()) < 50) {
                    // the route he reset: OsmAnd may still report it for a moment; never back
                    ignored = true;
                    destLat = Double.NaN;
                    destLon = Double.NaN;
                    if (!resetLogged) {
                        resetLogged = true;
                        android.util.Log.i("NavRoute", "OsmAnd still reports the reset destination (a plan): ignored until it goes or changes");
                    }
                } else if (dest instanceof ALatLon) {
                    destLat = ((ALatLon) dest).getLatitude();
                    destLon = ((ALatLon) dest).getLongitude();
                } else {
                    destLat = Double.NaN;
                    destLon = Double.NaN;
                }
                Parcelable last = info.getParcelable("lastKnownLocation");
                if (last instanceof ALatLon && (Double.isNaN(posLat) || now - posAt > 5000)) {
                    // only when the phone has no GPS of its own for a while; never overrides it
                    setPosition(((ALatLon) last).getLatitude(), ((ALatLon) last).getLongitude(), now, -1);
                }
                Bundle turn = ignored ? null : info.getBundle("turnInfo");
                if (ignored && guidance.isActive(now)) {
                    guidance.clear();
                    glasses.send(new NavMessage(NavMessage.TYPE_ROUTE));
                    sendNow();
                }
                if (ignored) {
                    statusGuidance = Double.isNaN(resetDestLat) ? Lang.t("OsmAnd: маршрут только запланирован, на очки не идёт", "OsmAnd: route only planned, not sent to the glasses")
                            : Lang.t("OsmAnd: сброшенный маршрут, на очки не идёт", "OsmAnd: reset route, not sent to the glasses");
                } else if (turn != null) {
                    int dist = turn.getInt("next_turn_distance", -1);
                    int[] tt = Maneuver.parseXml(turn.getString("next_turn_type"));
                    osmTurnDist = dist;
                    osmTurnType = tt[0];
                    osmTurn2Type = turn.containsKey("after_nextturn_type")
                            ? Maneuver.parseXml(turn.getString("after_nextturn_type"))[0] : -1;
                    osmTurn2Dist = turn.getInt("after_nextturn_distance", -1);
                    String street = turn.getString("next_turn_name");
                    int nextDist = -1;
                    int nextTurn = -1;
                    if (turn.containsKey("after_nextturn_type")) {
                        nextTurn = Maneuver.parseXml(turn.getString("after_nextturn_type"))[0];
                        int after = turn.getInt("after_nextturn_distance", -1);
                        if (after > dist && dist >= 0) nextDist = after - dist;
                    }
                    guidance.onAppInfo(now, dist, tt[0], tt[1], street,
                            info.getInt("leftDistance"), info.getInt("leftTime"), nextTurn, nextDist);
                    statusGuidance = dist >= 0
                            ? Fmt.distance(dist) + " " + Maneuver.text(tt[0], tt[1])
                            + (street != null && street.length() > 0 ? ", " + street : "")
                            : Lang.t("маршрут есть, поворотов впереди нет", "route set, no turns ahead");
                    sendNow();
                } else if (!guidance.isActive(now)) {
                    statusGuidance = Lang.t("OsmAnd: маршрут не построен", "OsmAnd: no route");
                }
            }
        }
        guidance.setOsmAndState(OsmAndLink.STATE_OK.equals(osmand.state()) && appInfoRefused ? "noloc" : osmand.state());
        StringBuilder sb = new StringBuilder();
        sb.append(Lang.t("данные маршрута: ", "route data: "));
        if (!OsmAndLink.STATE_OK.equals(osmand.state())) sb.append("—");
        else if (appInfoRefused) sb.append(Lang.t("НЕТ ДОСТУПА: OsmAnd → Меню → Плагины → «Мост навигации» → включите «Моя позиция»", "NO ACCESS: OsmAnd → Menu → Plugins → «Мост навигации» → allow «My position»"));
        else sb.append(lastAppInfoAt > 0 ? Lang.t("ок", "ok") : Lang.t("жду", "waiting"));
        sb.append(Lang.t("\nподписка на повороты: ", "\nturn events: ")).append(osmand.navCallbackId() >= 0 ? Lang.t("ок (№", "ok (#") + osmand.navCallbackId() + ")" : Lang.t("нет", "no"));
        sb.append(Lang.t(", событий: ", ", last: ")).append(lastCallbackAt < 0 ? Lang.t("не было", "none") : ((now - lastCallbackAt) / 1000) + Lang.t(" с назад", " s ago"));
        statusOsmAndData = sb.toString();
    }

    @Override
    public void onDirection(Bundle info) {
        long now = System.currentTimeMillis();
        lastCallbackAt = now;
        if (guidance.hasFreshAppInfo(now)) return; // polled data is more complete
        String street = info.containsKey("streetName") ? info.getString("streetName", "") : null;
        Integer leftDist = info.containsKey("leftDistance") ? Integer.valueOf(info.getInt("leftDistance")) : null;
        Integer leftTime = info.containsKey("leftTime") ? Integer.valueOf(info.getInt("leftTime")) : null;
        int turn = info.getInt("turnType");
        int dist = info.getInt("distanceTo");
        guidance.onDirection(now, dist, turn, info.getBoolean("isLeftSide"),
                info.getInt("exitNumber"), street, leftDist, leftTime);
        statusGuidance = Fmt.distance(dist) + " " + Maneuver.text(turn, info.getInt("exitNumber"))
                + (street != null && street.length() > 0 ? ", " + street : "");
        if (now - lastSent > 400) sendNow();
    }

    @Override
    public void onVoice(ArrayList<String> commands, ArrayList<String> played) {
        guidance.onVoice(System.currentTimeMillis(), commands, played);
        sendNow();
    }

    @Override
    public void onOsmAndState(String state) {
        guidance.setOsmAndState(state);
        osmandOk = OsmAndLink.STATE_OK.equals(state);
        if (OsmAndLink.STATE_OK.equals(state)) statusOsmAnd = Lang.t("подключён (", "connected (") + osmand.packageName() + ")";
        else if (OsmAndLink.STATE_NONE.equals(state)) statusOsmAnd = Lang.t("не найден, установите OsmAnd+", "not found, install OsmAnd+");
        else if (OsmAndLink.STATE_OFF.equals(state)) {
            statusOsmAnd = Lang.t("нет доступа: OsmAnd → Меню → Плагины → «Мост навигации» → включить, разрешить «Навигация» и «Моя позиция»", "no access: OsmAnd → Menu → Plugins → «Мост навигации» → enable, allow «Navigation» and «My position»");
        } else statusOsmAnd = Lang.t("подключение…", "connecting…");
        updateNotification();
        sendNow();
    }

    // ---- glasses --------------------------------------------------------------------------

    @Override
    public void onGlassesMessage(final NavMessage m) {
        String type = m.type();
        if (m.has(NavKeys.LANG)) {
            boolean en = "en".equals(m.get(NavKeys.LANG));
            if (en != Lang.english) {
                Lang.english = en;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("english", en).apply();
                android.util.Log.i("NavRoute", "language from the glasses: " + (en ? "English" : "Russian"));
                handler.post(new Runnable() {
                    @Override
                    public void run() { // texts made before the switch, in the new language
                        onOsmAndState(osmand.state());
                        if (glassesConnected) {
                            String n = glasses.connectedName;
                            statusGlasses = Lang.t("подключены", "connected") + (n != null ? " (" + n + ")" : "");
                        }
                        statusMap = Lang.t("карта обновится", "map will refresh");
                        statusGuidance = "—";
                        updateNotification();
                    }
                });
            }
        }
        if (NavMessage.TYPE_ASR_START.equals(type) || NavMessage.TYPE_ASR_DATA.equals(type)
                || NavMessage.TYPE_ASR_END.equals(type)) {
            asr.onGlassesMessage(m);
        } else if (NavMessage.TYPE_SAY.equals(type)) {
            speech.say(m.get(NavKeys.TEXT), m.get(NavKeys.MAP_ID, ""));
        } else if (NavMessage.TYPE_FIND.equals(type) && m.get(NavKeys.QUERY, "").length() == 0) {
            PlaceFinder.GEN.incrementAndGet(); // the dialog closed: its search stops, no answer
            android.util.Log.i("NavVoice", "search cancelled by the glasses");
        } else if (NavMessage.TYPE_FIND.equals(type)) {
            final String q = m.get(NavKeys.QUERY, "");
            final boolean aroundStart = m.has(NavKeys.FROM_LAT);
            final double fLat = Geo.fromE6(m.getInt(NavKeys.FROM_LAT, 0));
            final double fLon = Geo.fromE6(m.getInt(NavKeys.FROM_LON, 0));
            final Location here = bestLocation();
            statusGuidance = Lang.t("ищу место: ", "searching: ") + q;
            PlaceFinder.context = getApplicationContext();
            final Runnable stillSearching = new Runnable() {
                @Override
                public void run() {
                    speech.say(Lang.t("Ещё ищу", "Still searching"), "find" + System.currentTimeMillis());
                }
            };
            handler.postDelayed(stillSearching, 8000);
            final int fg = PlaceFinder.GEN.incrementAndGet(); // an older search still running stops
            findHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (fg != PlaceFinder.GEN.get()) {
                        android.util.Log.i("NavVoice", "search «" + q + "» dropped: a newer one came");
                        return;
                    }
                    PlaceFinder.running = fg;
                    try {
                        findNow();
                    } finally {
                        handler.removeCallbacks(stillSearching);
                    }
                }

                private void send(NavMessage r) {
                    if (fg != PlaceFinder.GEN.get()) {
                        android.util.Log.i("NavVoice", "answer for «" + q + "» dropped: a newer search or closed dialog");
                        return;
                    }
                    glasses.send(r);
                }

                private void findNow() {
                    if (aroundStart) {
                        // «Куда» after «Откуда»: search around the chosen start
                        pendingStartAt = 0;
                        send(PlaceFinder.find(q, fLat, fLon, true));
                        return;
                    }
                    String[] ft = kz.rokid.navshared.AddressWords.fromTo(q);
                    if (ft != null) {
                        send(findFromTo(ft, here));
                        return;
                    }
                    pendingStartAt = 0; // a plain search: the route starts here
                    send(PlaceFinder.find(q, here == null ? 0 : here.getLatitude(),
                            here == null ? 0 : here.getLongitude()));
                }
            });
        } else if (NavMessage.TYPE_END_PREVIEW.equals(type)) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    closedPreview();
                }
            });
        } else if (NavMessage.TYPE_RESET_ROUTE.equals(type)) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    resetRoute("glasses menu");
                }
            });
        } else if (NavMessage.TYPE_PREVIEW_AT.equals(type)) {
            final double pLat = Geo.fromE6(m.getInt(NavKeys.LAT, 0));
            final double pLon = Geo.fromE6(m.getInt(NavKeys.LON, 0));
            final boolean ov = m.getBool(NavKeys.OVERVIEW);
            final boolean again = m.getBool(NavKeys.AGAIN);
            android.util.Log.i("NavMap", "glasses ask for " + (ov ? "the main roads again" : (again ? "a cell again" : "a stage cell")));
            if (!ov) {
                previewAtLat = pLat;
                previewAtLon = pLon;
                synchronized (pjobs) {
                    wantLat = pLat; // newest wins: an older wish not yet served is replaced
                    wantLon = pLon;
                    wantAgain = again;
                }
            }
            mapHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (!previewActive || !pjobs.isOpen()) return; // a closed preview stays closed
                    if (ov) {
                        double[] r = route;
                        ovLat = Double.NaN;
                        ovFailAt = 0;
                        if (r != null) sendOverviewRoads(r, routeDestLat, routeDestLon);
                    } else {
                        serveWanted(pjobs.gen());
                    }
                }
            });
        } else if (NavMessage.TYPE_TRANSIT_GO.equals(type)) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    transitGo(m);
                }
            });
        } else if (NavMessage.TYPE_GO.equals(type)) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    goFromGlasses(m);
                }
            });
        } else if (NavMessage.TYPE_MODE.equals(m.type())) {
            String mm = m.get(NavKeys.MODE, "walk");
            String p = "drive".equals(mm) ? "car" : "bike".equals(mm) ? "bike" : "foot";
            boolean changed = m.getBool(NavKeys.CHANGED);
            android.util.Log.i("NavRoute", "glasses mode " + mm + (changed ? " (changed by user)" : "")
                    + ", shared " + (Double.isNaN(sharedLat) ? "no" : sharedProfile));
            if (!p.equals(profile)) { // the glasses resend their mode on every connect
                profile = p;
                if (Double.isNaN(sharedLat)) {
                    route = null; // recompute with the new profile
                    routeFailAt = 0;
                }
            }
            if (changed) {
                pressedLine = p; // chosen on the glasses: wins over OsmAnd's profile
                pressedAt = System.currentTimeMillis();
                requestReroute(p, "glasses mode");
            }
        } else if (NavMessage.TYPE_HELLO.equals(m.type())) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    sendNow();
                }
            });
        }
    }

    @Override
    public void onGlassesState(final boolean connected, final String detail) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                glassesConnected = connected;
                statusGlasses = detail;
                if (connected && pendingTyped != null) {
                    final String pt = pendingTyped, pp = pendingTypedProfile;
                    boolean fresh = System.currentTimeMillis() - pendingTypedAt < 600000;
                    pendingTyped = null;
                    if (fresh) {
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                go(pt, pp);
                            }
                        }, 1500); // let the glasses settle on the new link first
                    }
                }
                if (connected) {
                    startCompass(true);
                    startGps();
                    resetMapSending();
                    ensureMic();
                } else {
                    stopGps();
                    startCompass(false);
                }
                updateNotification();
                if (connected) sendNow();
            }
        });
    }

    private void sendNow() {
        long now = System.currentTimeMillis();
        Calendar c = Calendar.getInstance();
        int minutes = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        NavMessage msg = guidance.toMessage(now, minutes);
        double sp = sharedSpeed;
        int ldm = msg.getInt(NavKeys.LEFT_DIST, -1);
        boolean fixedTime = false;
        if (!Double.isNaN(sharedLat) && sp > 0.3 && ldm > 0) {
            // on a GPX track OsmAnd counts time only to the start of the track
            msg.put(NavKeys.LEFT_TIME, (int) Math.round(ldm / sp));
            fixedTime = true;
        } else if (ldm > 0 && msg.getInt(NavKeys.LEFT_TIME, -1) >= 0) {
            // any track-following route has the same fault: an implausible speed → typical one
            String lp = NavKeys.lineProfile(shownProfile());
            boolean drive = "car".equals(lp);
            boolean bike = "bike".equals(lp);
            int lts = msg.getInt(NavKeys.LEFT_TIME, -1);
            double v = lts > 0 ? ldm / (double) lts : 1e9;
            if (v > (drive ? 45 : bike ? 12 : 3.5)) {
                msg.put(NavKeys.LEFT_TIME, (int) Math.round(ldm / (drive ? 11.0 : bike ? 4.0 : 1.3)));
                fixedTime = true;
            }
        }
        if (fixedTime && msg.has(NavKeys.ETA)) {
            msg.put(NavKeys.ETA, Guidance.clock(minutes + (msg.getInt(NavKeys.LEFT_TIME, 0) + 30) / 60));
        }
        if (!Double.isNaN(posLat) && now - posAt < 30000) {
            // a course is only news while it is measured: a stale one repeated for 100 s turned the
            // map on the glasses while he stood at a table (01-02)
            msg.put(NavKeys.LAT, Geo.e6(posLat)).put(NavKeys.LON, Geo.e6(posLon))
                    .put(NavKeys.COURSE, now - courseAt < 5000 ? course : -1);
            if (posAcc >= 0) msg.put(NavKeys.ACCURACY, posAcc);
        }
        android.os.BatteryManager bm = (android.os.BatteryManager) getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            int pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if (pct > 0 && pct <= 100) msg.put(NavKeys.PHONE_BATTERY, pct);
        String dn = goName;
        if (dn != null && !Double.isNaN(destLat) && Geo.distance(destLat, destLon, goLat, goLon) < 300) {
            msg.put(NavKeys.DEST_NAME, dn);
        }
        }
        if (compassAt > 0 && now - compassAt < 3000) {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            // only while the screen is on: then the phone is in the hand, pointing roughly ahead
            if (pm != null && pm.isInteractive()) msg.put(NavKeys.PHONE_AZIMUTH, compassDeg);
        }
        String om = shownProfile();
        if (om != null) msg.put(NavKeys.OSM_PROFILE, om);
        kz.rokid.navshared.TransitTrip tt = trip;
        if (tt != null && !Double.isNaN(posLat)) transitLines(tt, msg, now);
        glasses.send(msg);
        lastSent = now;
    }

    // ---- GPS ------------------------------------------------------------------------------

    private void startCompass(boolean on) {
        if (sensorManager == null) sensorManager = (android.hardware.SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) return;
        sensorManager.unregisterListener(compass);
        if (!on) return;
        android.hardware.Sensor rv = sensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR);
        if (rv != null) sensorManager.registerListener(compass, rv, 200000); // 5 Hz
    }

    private void stopGps() {
        if (lm != null && gpsOn) {
            try {
                lm.removeUpdates(this);
            } catch (Exception ignored) {
                // not registered
            }
        }
        gpsOn = false;
    }

    private void startGps() {
        if (gpsOn) return;
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, this, Looper.getMainLooper());
            gpsOn = true;
        } catch (SecurityException e) {
            // permission not granted: no speed, the rest still works
        } catch (IllegalArgumentException e) {
            // no GPS provider
        }
    }

    private Location bestLocation() {
        if (lastLocation != null && System.currentTimeMillis() - lastLocation.getTime() < 120000) return lastLocation;
        if (lm == null) return lastLocation;
        Location best = lastLocation;
        String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};
        for (String p : providers) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException ignored) {
                // no permission
            } catch (IllegalArgumentException ignored) {
                // provider missing
            }
        }
        return best;
    }

    @Override
    public void onLocationChanged(Location location) {
        lastLocation = location;
        long now = System.currentTimeMillis();
        if (location.hasSpeed()) guidance.onSpeed(now, location.getSpeed());
        int brg = location.hasBearing() && location.hasSpeed() && location.getSpeed() > 0.8f
                ? Math.round(location.getBearing()) % 360 : -1;
        posAcc = location.hasAccuracy() ? Math.round(location.getAccuracy()) : -1;
        int spd = location.hasSpeed() ? Math.round(location.getSpeed() * 3.6f) : -1;
        int bAcc = android.os.Build.VERSION.SDK_INT >= 26 && location.hasBearingAccuracy()
                ? Math.round(location.getBearingAccuracyDegrees()) : -1;
        if (now - gpsLogAt > 5000 || brg >= 0 && now - gpsLogAt > 1000) {
            gpsLogAt = now;
            android.util.Log.i("NavGps", location.getProvider() + " acc=" + posAcc + " speed=" + spd
                    + " bearing=" + brg + " bearingAcc=" + bAcc + " course=" + course
                    + " courseAge=" + (courseAt > 0 ? (now - courseAt) : -1));
        }
        setPosition(location.getLatitude(), location.getLongitude(), now, brg);
    }

    /** Updates position; course from GPS bearing, else from movement of at least 8 m. */
    private void setPosition(double lat, double lon, long now, int bearing) {
        posLat = lat;
        posLon = lon;
        posAt = now;
        if (bearing >= 0) {
            course = bearing;
            courseAt = now;
            courseLat = lat;
            courseLon = lon;
        } else if (Double.isNaN(courseLat)) {
            courseLat = lat;
            courseLon = lon;
        } else if (Geo.distance(courseLat, courseLon, lat, lon) >= Math.max(8, 2 * posAcc)) {
            // moved more than the position noise
            courseAt = now;
            double e = Geo.east(courseLat, courseLon, lon);
            double n = Geo.north(courseLat, lat);
            course = (int) Math.round((Math.toDegrees(Math.atan2(e, n)) + 360) % 360);
            courseLat = lat;
            courseLon = lon;
        }
    }

    // ---- map and route (map thread) -------------------------------------------------------

    private void resetMapSending() {
        if (mapHandler == null) return;
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                sentCell = null;
                routeSent = false;
                ovLat = Double.NaN;
                mapWork(); // send map and route right away, not on the next 5 s tick
            }
        });
    }

    private void mapWork() {
        hasRoute = previewActive || trip != null || !Double.isNaN(destLat) || route != null || !Double.isNaN(sharedLat);
        boolean previewMap = previewActive && !Double.isNaN(previewAtLat);
        if (!glassesConnected || Double.isNaN(posLat) && !previewMap) {
            // a preview needs no fix: it looks at its own point
            statusMap = glassesConnected ? Lang.t("жду координаты", "waiting for a position") : "—";
            return;
        }
        double lat = posLat;
        double lon = posLon;
        if (previewMap) {
            // the preview looks at a far point: its map (offline tiles for Baku), not his
            lat = previewAtLat;
            lon = previewAtLon;
        }
        String cell = MapFetcher.cellId(lat, lon);
        long now0 = System.currentTimeMillis();
        if (previewMap) {
            sendPreviewCell(pjobs.gen(), lat, lon, false, true); // cells of a preview are kept on the glasses by id
        } else if (!cell.equals(sentCell) && (now0 - mapFailAt > 60000 || previewActive && now0 - mapFailAt > 8000)) {
            MapFetcher.Region r = previewActive ? mapFetcher.load(cell, 1000) : mapFetcher.load(cell);
            if (r == null) {
                mapFailAt = now0; // a preview retries after 8 s; the glasses say the map is missing
                android.util.Log.i("NavMap", "map for " + (previewActive ? "preview" : "position") + " cell " + cell + " failed: " + mapFetcher.status);
            }
            if (r != null && glassesConnected) {
                boolean ok = sendMap(mapMessages(r.id, r.lat0, r.lon0, r.features));
                if (ok) sentCell = cell;
            }
            statusMap = mapFetcher.status + (cell.equals(sentCell) ? Lang.t(", отправлено на очки", ", sent to the glasses") : "");
        }
        // route line: OsmAnd's API gives no route geometry, so the line comes from OSRM with
        // OsmAnd's profile; it is only shown as the route while its length agrees with
        // OsmAnd's distance left
        if (trip != null) {
            // public transport trip: our line only (walk, stops, walk); OsmAnd is stopped
            if (route != null && !routeSent) {
                routeSent = sendRoute(route, routeDestLat, routeDestLon, true);
                routeAgreeSent = true;
            }
            if (route != null) backgroundFor(route, routeDestLat, routeDestLon);
            return;
        }
        if (previewActive) {
            // still preview of a far start: our line only, OsmAnd's destination does not count
            if (route != null && !routeSent) {
                routeSent = sendRoute(route, routeDestLat, routeDestLon, true);
                routeAgreeSent = true;
            }
            if (route != null) backgroundFor(route, routeDestLat, routeDestLon);
            return;
        }
        double dLat = destLat;
        double dLon = destLon;
        long now = System.currentTimeMillis();
        if (!Double.isNaN(sharedLat)) {
            if (Double.isNaN(dLat) || !sharedActive(dLat, dLon)) {
                // just handed over (OsmAnd still shows the old route), or a short gap with no
                // destination: keep our line and wait
                if (sharedGoneAt == 0) {
                    sharedGoneAt = now;
                    android.util.Log.i("NavRoute", "shared: OsmAnd destination "
                            + (Double.isNaN(dLat) ? "none" : Math.round(Geo.distance(sharedLat, sharedLon, dLat, dLon)) + " m away")
                            + ", waiting");
                }
                if (now - sharedAt < 45000 || now - sharedGoneAt < 15000) return;
                dropShared(Double.isNaN(dLat) ? "no destination in OsmAnd" : "destination changed in OsmAnd");
            } else {
                sharedGoneAt = 0;
                sharedWork(lat, lon, dLat, dLon, now);
                return;
            }
        }
        if (Double.isNaN(dLat)) {
            if (route != null || !Double.isNaN(routeDestLat)) {
                route = null;
                routeDestLat = Double.NaN;
                glasses.send(new NavMessage(NavMessage.TYPE_ROUTE)); // clear
                android.util.Log.i("NavRoute", "no destination in OsmAnd, line cleared");
            }
            return;
        }
        boolean destChanged = Double.isNaN(routeDestLat) || Geo.distance(routeDestLat, routeDestLon, dLat, dLon) > 20;
        if (destChanged) {
            // new destination: drop the old line at once, never show it towards the old place
            android.util.Log.i("NavRoute", "destination changed by " + (Double.isNaN(routeDestLat) ? "-"
                    : String.valueOf(Math.round(Geo.distance(routeDestLat, routeDestLon, dLat, dLon)))) + " m, old line cleared");
            route = null;
            routeFailAt = 0;
            routeDestLat = dLat;
            routeDestLon = dLon;
            routeSent = false;
        }
        String rp = routeProfile();
        boolean profileChanged = !rp.equals(routeProfileUsed);
        int left = osmLeft;
        boolean agreeNow = route != null && agrees(route, lat, lon, left);
        // only a line that matches OsmAnd's route says anything about being off it
        // standing in a yard 50 m from the road must not refetch the line forever (OffRouteRule)
        boolean offRule = route != null && ownOff.check(route, now, lat, lon, posTrusted() ? offRoute(route, lat, lon) : 0);
        boolean off = agreeNow && offRule;
        boolean disagree = route != null && !agreeNow && now - routeAt > 60000;
        double[] os = osmShared;
        if (os != null) {
            // OsmAnd's own line (shared from OsmAnd): used while it is OsmAnd's route to here;
            // a reroute (no longer agrees, or he left it) drops it and the guess returns
            boolean otherDest = Geo.distance(os[os.length - 2], os[os.length - 1], dLat, dLon) > 300;
            if (otherDest || route == os && (off || disagree)) {
                android.util.Log.i("NavRoute", "OsmAnd's shared line dropped: " + (otherDest ? "other destination" : "rerouted"));
                osmShared = null;
                os = null;
                if (route != null && route == osmSharedSent) route = null;
            } else if (route != os) {
                route = os;
                osmSharedSent = os;
                routeAt = now;
                routeSent = false;
                android.util.Log.i("NavRoute", "OsmAnd's shared line used");
            }
        }
        if (os == null && (route == null || off || disagree || profileChanged) && now - routeFailAt > 60000) {
            double[] r = routeFetcher.fetch(rp, lat, lon, dLat, dLon, left,
                    osmTurnDist, turnSide(osmTurnType), osmTurn2Dist, turnSide(osmTurn2Type));
            routeAt = now;
            routeProfileUsed = rp;
            if (r != null && !saneLength(routeFetcher.lastLength, left, Geo.distance(lat, lon, dLat, dLon))) {
                android.util.Log.i("NavRoute", "route fetch " + rp + " " + Math.round(routeFetcher.lastLength)
                        + " m, OsmAnd " + left + " m: rejected, not sent");
                r = null;
            }
            if (r == null) routeFailAt = now;
            android.util.Log.i("NavRoute", "route fetch " + rp + (r == null ? " failed"
                    : " ok " + Math.round(routeFetcher.lastLength) + " m, OsmAnd " + left + " m"));
            if (r != null) {
                route = r;
                routeSent = false;
            }
        }
        boolean agree = route != null && agrees(route, lat, lon, left);
        if (agree) backgroundFor(route, dLat, dLon);
        if (!routeSent || agree != routeAgreeSent) {
            routeSent = sendRoute(route, dLat, dLon, agree);
            routeAgreeSent = agree;
            if (route != null) android.util.Log.i("NavRoute", "line sent, agrees with OsmAnd: " + agree);
        }
    }

    private String routeProfileUsed = "";
    private long sharedGoneAt;
    private volatile boolean tracksCleaned;
    private double pfLat = Double.NaN, pfLon = Double.NaN;

    /**
     * Downloads the 1 km map tiles along the line (once per destination), so the map on the
     * glasses is there all the way. Map thread; at most 40 tiles.
     */
    private void prefetchAlong(double[] r) {
        int n = r.length / 2;
        double eLat = r[2 * n - 2], eLon = r[2 * n - 1];
        if (!Double.isNaN(pfLat) && Geo.distance(pfLat, pfLon, eLat, eLon) < 50) return;
        pfLat = eLat;
        pfLon = eLon;
        java.util.LinkedHashSet<String> want = new java.util.LinkedHashSet<String>();
        java.util.List<long[]> tiles = new java.util.ArrayList<long[]>();
        for (int i = 0; i < n; i++) {
            for (long[] t : MapFetcher.tilesAround(r[2 * i], r[2 * i + 1], 300)) {
                if (want.add(MapFetcher.tileId(t[0], t[1]))) tiles.add(t);
            }
        }
        int requested = 0, loaded = 0, failed = 0;
        for (long[] t : tiles) {
            if (requested >= 40) break;
            if (mapFetcher.hasTile(MapFetcher.tileId(t[0], t[1]))) continue;
            requested++;
            if (mapFetcher.downloadTiles(t[0], t[1], 1, null)) loaded++;
            else failed++;
        }
        android.util.Log.i("NavRoute", "tiles along the line: " + tiles.size() + " needed, " + requested
                + " requested, " + loaded + " loaded, " + failed + " failed");
    }

    /** OsmAnd follows our track: our line is the route. Map thread. */
    private void sharedWork(double lat, double lon, double dLat, double dLon, long now) {
        if (reroutingTo != null) return; // a profile change is being handed over
        if (route == null && now - routeAt > 30000) {
            // line lost (bridge restart, failed renewal): fetch and hand it over again
            routeAt = now;
            android.util.Log.i("NavRoute", "shared: no line, renewing for both");
            startShared(sharedProfile, sharedLat, sharedLon, null, false);
            return;
        }
        if (route == null) return;
        // OsmAnd was given our track, so a turn mismatch alone proves little. The shared route
        // ends only if, on the line, OsmAnd's distance left disagrees with ours for 60 s
        // (OsmAnd replaced the track with its own route); destination changes end it above.
        boolean onLine = RouteShape.distanceTo(route, lat, lon) < 25;
        double rest = remaining(route, lat, lon);
        int left = osmLeft;
        boolean lengthOff = left > 0 && Math.abs(rest - left) > Math.max(200, 0.25 * left);
        if (now - sharedAt > 20000 && onLine && lengthOff) {
            if (sharedMismatchAt == 0) sharedMismatchAt = now;
            else if (now - sharedMismatchAt > 60000) {
                dropShared("OsmAnd's distance left " + left + " m vs our line " + Math.round(rest) + " m for 60 s, "
                        + Math.round(RouteShape.distanceTo(route, lat, lon)) + " m from the line, OsmAnd turns "
                        + osmTurnDist + "/" + osmTurnType + ", " + osmTurn2Dist + "/" + osmTurn2Type);
                return;
            }
        } else {
            sharedMismatchAt = 0;
        }
        // left the line for 30 s → a new line for both
        double offM = posTrusted() ? offRoute(route, lat, lon) : 0;
        if (sharedOff.check(route, now, lat, lon, offM)) {
            routeAt = now;
            android.util.Log.i("NavRoute", "off the shared route, new line for both: " + Math.round(offM)
                    + " m from the line, " + sharedOff.debug());
            startShared(sharedProfile, sharedLat, sharedLon, null, false);
        }
        if (!routeSent || !routeAgreeSent) {
            routeSent = sendRoute(route, dLat, dLon, true);
            routeAgreeSent = true;
        }
        backgroundFor(route, dLat, dLon);
    }

    private volatile boolean backgroundBusy;

    /** Overview roads and tiles along the line on the tile thread (one job at a time). */
    private void backgroundFor(final double[] r, final double dLat, final double dLon) {
        if (backgroundBusy || tileHandler == null) return;
        backgroundBusy = true;
        tileHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    sendOverviewRoads(r, dLat, dLon);
                    prefetchAlong(r);
                } finally {
                    backgroundBusy = false;
                }
            }
        });
    }
    private double ovLat = Double.NaN, ovLon = Double.NaN;
    private long ovFailAt;
    private int ovCount;

    /**
     * Main roads around the whole route (the 400 m map cells cover only the surroundings), for
     * the overview on the glasses. Once per destination; map thread.
     */
    private final Object mapSendLock = new Object();
    /** One map transfer at a time (the map and background threads both send maps); logged. */
    private boolean sendMap(java.util.List<NavMessage> ms) {
        synchronized (mapSendLock) {
            long t0 = System.currentTimeMillis();
            long bytes = 0;
            boolean ok = true;
            for (NavMessage m : ms) {
                if (!ok) break;
                String e = m.encode();
                bytes += e.length() + 1;
                ok = glasses.send(m);
            }
            android.util.Log.i("NavMap", "sent map " + ms.get(0).get(NavKeys.MAP_ID, "?") + ": " + (ms.size() - 2) + " features, "
                    + bytes / 1024 + " KB, " + (System.currentTimeMillis() - t0) + " ms" + (ok ? "" : ", LINK FAILED"));
            return ok;
        }
    }

    /** The current preview's map work: generation, cells pending or on the glasses. */
    private final kz.rokid.navshared.PreviewJobs pjobs = new kz.rokid.navshared.PreviewJobs();
    /** The stage he looks at (newest request wins); NaN if served. */
    private double wantLat = Double.NaN, wantLon = Double.NaN;
    private boolean wantAgain;

    /** The stage cell he asked for last, and the one after it; map thread. */
    private void serveWanted(int pg) {
        double la, lo;
        boolean again;
        synchronized (pjobs) {
            la = wantLat;
            lo = wantLon;
            again = wantAgain;
            wantLat = Double.NaN;
        }
        if (Double.isNaN(la)) return;
        sendPreviewCell(pg, la, lo, again, true);
        java.util.List<kz.rokid.navshared.PreviewStages.Stage> sl = previewStageList;
        for (int i = 0; i + 1 < sl.size(); i++) {
            if (Geo.distance(sl.get(i).lat, sl.get(i).lon, la, lo) < 5) {
                sendPreviewCell(pg, sl.get(i + 1).lat, sl.get(i + 1).lon, false, true); // the next one ahead
                break;
            }
        }
    }

    /** The map around a preview point (stage); map thread. Old previews' work is dropped. */
    private void sendPreviewCell(int pg, double lat, double lon, boolean again, boolean download) {
        String cell = MapFetcher.cellId(lat, lon);
        if (!pjobs.claim(pg, cell, again)) return; // gone, pending or already there: asked once
        boolean sent = false;
        final int fpg = pg;
        MapFetcher.ABORT.set(new MapFetcher.Abort() {
            @Override
            public boolean stop() {
                return !pjobs.current(fpg); // closed or replaced: no further requests for it
            }
        });
        try {
            MapFetcher.Region r = mapFetcher.load(cell, 1000, download);
            if (r == null) {
                if (download) android.util.Log.i("NavMap", "preview cell " + cell + " failed: " + mapFetcher.status);
                statusMap = mapFetcher.status;
                return;
            }
            if (!pjobs.current(pg)) {
                android.util.Log.i("NavMap", "preview cell " + cell + " not sent: preview replaced or closed");
                return;
            }
            java.util.List<MapFeature> fs = previewSlim(r.features);
            java.util.List<NavMessage> ms = mapMessages(r.id, r.lat0, r.lon0, fs);
            ms.get(0).put(NavKeys.PREVIEW, true); // kept apart on the glasses: his own cell stays
            sent = glassesConnected && sendMap(ms);
        } finally {
            MapFetcher.ABORT.remove();
            pjobs.done(pg, cell, sent);
        }
        statusMap = mapFetcher.status + Lang.t(", просмотр: карт на очках ", ", preview: maps on the glasses ") + pjobs.sentCount();
    }

    /**
     * What a preview stage draws, under ~100 KB (an Istanbul cell was 15 010 features, 1 MB,
     * 9.6 s over Bluetooth): streets and paths with names within the 1 km, buildings only near
     * the middle and at most 400, coarser outlines.
     */
    static java.util.List<MapFeature> previewSlim(java.util.List<MapFeature> in) {
        java.util.List<MapFeature> out = new java.util.ArrayList<MapFeature>();
        int buildings = 0;
        for (MapFeature f : in) {
            int[] xy = f.xy;
            if (xy.length < 4) continue;
            double cx = 0, cy = 0;
            for (int i = 0; i + 1 < xy.length; i += 2) {
                cx += xy[i];
                cy += xy[i + 1];
            }
            cx /= xy.length / 2;
            cy /= xy.length / 2;
            double d = Math.sqrt(cx * cx + cy * cy);
            if (f.kind == MapFeature.BUILDING) {
                if (d > 300 || buildings >= 400) continue;
                buildings++;
            } else if (f.kind != MapFeature.STREET && d > 600) {
                continue;
            }
            double[] dx = new double[xy.length];
            for (int i = 0; i < xy.length; i++) dx[i] = xy[i];
            out.add(new MapFeature(f.kind, f.label, f.height, MapFeature.simplify(dx, 3)));
        }
        return out;
    }

    /** OsmAnd's own route line, shared from OsmAnd while it navigates there; null if none. */
    private volatile double[] osmShared, osmSharedSent;
    private volatile java.util.List<kz.rokid.navshared.PreviewStages.Stage> previewStageList =
            new java.util.ArrayList<kz.rokid.navshared.PreviewStages.Stage>();

    /**
     * A route OsmAnd shared («Отправить на очки»). If OsmAnd is guiding him there from here, its
     * line replaces our guess; otherwise the glasses show it as a preview with OsmAnd's turns.
     */
    private void sharedRoute() {
        String xml;
        try {
            java.io.File f = new java.io.File(getFilesDir(), ShareActivity.FILE);
            byte[] b = new byte[(int) f.length()];
            java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
            in.readFully(b);
            in.close();
            xml = new String(b, "UTF-8");
        } catch (java.io.IOException e) {
            android.util.Log.i("NavRoute", "shared route unreadable: " + e);
            return;
        }
        final kz.rokid.navshared.OsmAndGpx g = kz.rokid.navshared.OsmAndGpx.parse(xml);
        if (g == null) return;
        final double[] ll = g.line;
        int n = ll.length;
        double len = 0;
        for (int i = 0; i + 3 < n; i += 2) len += Geo.distance(ll[i], ll[i + 1], ll[i + 2], ll[i + 3]);
        boolean near = !Double.isNaN(posLat) && kz.rokid.navshared.RouteShape.distanceTo(ll, posLat, posLon) < 300
                && Geo.distance(posLat, posLon, ll[0], ll[1]) < 2000;
        boolean osmGuides = !Double.isNaN(destLat) && Geo.distance(destLat, destLon, ll[n - 2], ll[n - 1]) < 300;
        android.util.Log.i("NavRoute", "shared route: " + n / 2 + " points, " + Math.round(len) + " m, "
                + g.turns.size() + " turns" + (g.fromOsmAnd ? " (OsmAnd)" : "") + ", near " + near + ", OsmAnd guides there " + osmGuides);
        if (near && osmGuides) {
            osmShared = ll;
            statusGuidance = Lang.t("линия OsmAnd на очках", "OsmAnd line on the glasses");
            mapHandler.post(new Runnable() {
                @Override
                public void run() {
                    mapWork();
                }
            });
            return;
        }
        resetRoute("shared route preview", false);
        final int sgen = routeGen;
        final String dName = g.destName.length() > 0 ? g.destName : Lang.t("цель", "goal");
        final String text = Lang.t("Маршрут OsmAnd: ", "OsmAnd route: ") + Fmt.distance((int) Math.round(len))
                + (g.turns.isEmpty() ? "" : Lang.t(", поворотов ", ", turns: ") + g.turns.size());
        final boolean car = "car".equals(routeProfile());
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                java.util.List<kz.rokid.navshared.PreviewStages.Stage> st = g.turns.isEmpty()
                        ? lineStages(mapFetcher, ll, null, Lang.t("начало маршрута", "route start"), dName, car)
                        : kz.rokid.navshared.PreviewStages.forTurns(ll, g.turns, Lang.t("начало маршрута", "route start"), dName, car);
                showPreview(sgen, SHARE_REQUEST, ll, ll[0], ll[1], ll[ll.length - 2], ll[ll.length - 1], text, st, Lang.t("Маршрут OsmAnd", "OsmAnd route"));
            }
        });
    }

    private static final String PREVIEW_TRACK = "rokid_preview.gpx";
    private volatile boolean previewTrackShown;

    /**
     * A far start: our line shown in OsmAnd as a plain track (no navigation, his position
     * untouched), and OsmAnd opened on it. Without the «Tracks: edit» permission OsmAnd is
     * given the track through its URL API (shown, but it can't be removed later).
     */
    private void showPreviewTrack(double[] line, String label) {
        String gpx = kz.rokid.navshared.OsmAndGpx.toGpx(line, label);
        boolean ok = OsmAndLink.STATE_OK.equals(osmand.state()) && osmand.importGpx(gpx, PREVIEW_TRACK, "#ff0000");
        previewTrackShown = ok;
        String pkg = osmand.installedPackage();
        try {
            if (!ok && pkg != null) {
                Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("osmand.api://show_gpx")).setPackage(pkg)
                        .putExtra("data", gpx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } else if (pkg != null) {
                osmand.setMapLocation(line[0], line[1], 12);
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } catch (RuntimeException e) {
            android.util.Log.i("NavRoute", "OsmAnd not opened: " + e);
        }
        android.util.Log.i("NavRoute", "preview track in OsmAnd: " + (ok ? "imported and shown" : "URL API (no «Tracks: edit» permission)"));
    }

    private void hidePreviewTrack() {
        if (!previewTrackShown) return;
        previewTrackShown = false;
        boolean hidden = osmand.hideGpx(PREVIEW_TRACK); // off the map, even when it can't be deleted
        boolean ok = osmand.removeGpx(PREVIEW_TRACK, PREVIEW_TRACK);
        if (!ok) ok = osmand.removeGpx(PREVIEW_TRACK); // the other path form OsmAnd versions use
        android.util.Log.i("NavRoute", "preview track hidden in OsmAnd: " + hidden + ", removed: " + ok);
    }

    /** The request id of a preview that came from OsmAnd, not from a question on the glasses. */
    static final String SHARE_REQUEST = "share";

    /** A map (the cell around a point, or "ov:" main roads) as the messages the glasses take. */
    static java.util.List<NavMessage> mapMessages(String id, double lat0, double lon0, java.util.List<MapFeature> fs) {
        java.util.List<NavMessage> out = new java.util.ArrayList<NavMessage>(fs.size() + 2);
        out.add(new NavMessage(NavMessage.TYPE_MAP_BEGIN).put(NavKeys.MAP_ID, id)
                .put(NavKeys.LAT, Geo.e6(lat0)).put(NavKeys.LON, Geo.e6(lon0)));
        for (MapFeature f : fs) out.add(f.toMessage().put(NavKeys.MAP_ID, id)); // tagged: transfers may interleave
        out.add(new NavMessage(NavMessage.TYPE_MAP_END).put(NavKeys.MAP_ID, id).put(NavKeys.COUNT, fs.size()));
        return out;
    }

    private void sendOverviewRoads(double[] r, double dLat, double dLon) {
        if (!Double.isNaN(ovLat) && Geo.distance(ovLat, ovLon, dLat, dLon) < 50) return;
        long now = System.currentTimeMillis();
        if (now - ovFailAt < 60000) return;
        if (r != route && route != null) return; // an older line's roads (a background job of a replaced route)
        final int g0 = routeGen;
        java.util.List<MapFeature> cached = ovCache;
        if (cached != null && ovCacheGen == g0 && ovCacheLine == r) {
            // asked again (the glasses lost them): the same roads, no new download that can fail
            boolean ok = sendMap(mapMessages("ov:" + (++ovCount), ovCacheLat0, ovCacheLon0, cached));
            android.util.Log.i("NavRoute", "overview roads resent from cache: " + cached.size() + ", " + ok);
            if (ok) {
                ovLat = dLat;
                ovLon = dLon;
            }
            return;
        }
        double latMin = 90, latMax = -90, lonMin = 180, lonMax = -180;
        for (int i = 0; i + 1 < r.length; i += 2) {
            latMin = Math.min(latMin, r[i]);
            latMax = Math.max(latMax, r[i]);
            lonMin = Math.min(lonMin, r[i + 1]);
            lonMax = Math.max(lonMax, r[i + 1]);
        }
        double pad = 0.003; // ~300 m
        latMin -= pad; latMax += pad; lonMin -= pad; lonMax += pad;
        double lat0 = (latMin + latMax) / 2;
        double lon0 = (lonMin + lonMax) / 2;
        // shipped Baku roads first (no network; Overpass failed twice on 12-28), else Overpass
        java.util.List<MapFeature> roads = BakuRoads.cut(getApplicationContext(), latMin, lonMin, latMax, lonMax, lat0, lon0);
        if (roads == null) roads = MapFetcher.mainRoads(latMin, lonMin, latMax, lonMax, lat0, lon0);
        android.util.Log.i("NavRoute", "overview roads: " + (roads == null ? "failed" : roads.size()));
        // the detail tiles already on the phone along the line: small streets and paths of the
        // whole way, also when the map servers are busy
        java.util.List<MapFeature> stored = mapFetcher.storedAlong(r, lat0, lon0, 2000);
        if (!stored.isEmpty()) {
            java.util.List<MapFeature> all = new java.util.ArrayList<MapFeature>();
            if (roads != null) all.addAll(roads);
            all.addAll(stored);
            roads = all;
        }
        if (g0 != routeGen || r != route) {
            android.util.Log.i("NavRoute", "overview roads not sent: the route was replaced or reset meanwhile");
            return;
        }
        if (roads == null) {
            ovFailAt = now;
            // an empty set: the glasses show the line alone instead of waiting for roads forever
            // (they keep good roads of the same route over an empty set)
            if (previewActive) sendMap(mapMessages("ov:" + (++ovCount), lat0, lon0, new java.util.ArrayList<MapFeature>()));
            return;
        }
        ovCache = roads;
        ovCacheGen = g0;
        ovCacheLine = r;
        ovCacheLat0 = lat0;
        ovCacheLon0 = lon0;
        boolean ok = sendMap(mapMessages("ov:" + (++ovCount), lat0, lon0, roads));
        if (ok) {
            ovLat = dLat;
            ovLon = dLon;
        }
    }

    /** The last good overview roads, for the route (generation and line) they belong to. */
    private volatile java.util.List<MapFeature> ovCache;
    private volatile int ovCacheGen = -1;
    private volatile double[] ovCacheLine;
    private volatile double ovCacheLat0, ovCacheLon0;

    /**
     * One route for both: fetch the line and hand it to OsmAnd as a GPX track, so OsmAnd guides
     * along exactly the line the glasses draw. Runs on the map thread. Without network OsmAnd
     * keeps its own route from navigate() and the glasses fall back to the length check.
     */
    /** Bumped by every new route request; queued renewals for an older one are dropped. */
    private volatile int routeGen;

    private void startShared(String rp, double dLat, double dLon, Location from, boolean fresh) {
        startShared(rp, dLat, dLon, from, fresh, routeGen);
    }

    private void startShared(String rp, double dLat, double dLon, Location from, boolean fresh, int gen) {
        if (gen != routeGen) {
            android.util.Log.i("NavRoute", "shared renewal for an older route dropped");
            return;
        }
        if (Double.isNaN(dLat)) return;
        double fLat = !Double.isNaN(posLat) ? posLat : from != null ? from.getLatitude() : Double.NaN;
        double fLon = !Double.isNaN(posLat) ? posLon : from != null ? from.getLongitude() : Double.NaN;
        if (Double.isNaN(fLat)) return;
        int want = -1, tDist = -1, tSide = 0, t2Dist = -1, t2Side = 0;
        if (fresh) {
            // let OsmAnd finish its own route from navigate(): the alternative that matches it
            // (first turn, then length) is the one handed over; else the shortest
            for (int i = 0; i < 12; i++) {
                double ol = destLat;
                if (!Double.isNaN(ol) && Geo.distance(ol, destLon, dLat, dLon) < 300 && osmLeft > 0) {
                    want = osmLeft;
                    tDist = osmTurnDist;
                    tSide = turnSide(osmTurnType);
                    t2Dist = osmTurn2Dist;
                    t2Side = turnSide(osmTurn2Type);
                    break;
                }
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
            }
            android.util.Log.i("NavRoute", "shared: OsmAnd's own route " + (want > 0 ? want + " m, next turn "
                    + tSide + " at " + tDist + " m" : "not seen, taking the shortest"));
        }
        double[] r = routeFetcher.fetch(rp, fLat, fLon, dLat, dLon, want, tDist, tSide, t2Dist, t2Side);
        android.util.Log.i("NavRoute", "shared route " + rp + (r == null ? " fetch failed: OsmAnd keeps its own"
                : " " + Math.round(routeFetcher.lastLength) + " m"));
        if (gen != routeGen) {
            android.util.Log.i("NavRoute", "shared line for an older route dropped");
            return;
        }
        // a line far longer than any sane detour belongs to another place
        double straight = Geo.distance(fLat, fLon, dLat, dLon);
        if (r != null && routeFetcher.lastLength > Math.max(5000, straight * 4)) {
            android.util.Log.i("NavRoute", "shared line " + Math.round(routeFetcher.lastLength) + " m for "
                    + Math.round(straight) + " m straight: rejected");
            r = null;
        }
        if (r == null) {
            failedShared(dLat, dLon);
            return;
        }
        String old = sharedFile;
        String name = "rokid_route_" + (System.currentTimeMillis() / 1000);
        boolean ok = osmand.navigateGpx(gpx(r, dLat, dLon), name);
        android.util.Log.i("NavRoute", "navigateGpx " + name + ": " + ok);
        if (!ok) {
            failedShared(dLat, dLon);
            return;
        }
        sharedFile = name;
        sharedSpeed = routeFetcher.lastDuration > 0 ? routeFetcher.lastLength / routeFetcher.lastDuration : 0;
        sharedLat = dLat;
        sharedLon = dLon;
        sharedProfile = rp;
        sharedAt = System.currentTimeMillis();
        sharedMismatchAt = 0;
        saveShared();
        route = r;
        routeAt = sharedAt;
        routeProfileUsed = rp;
        routeDestLat = dLat;
        routeDestLon = dLon;
        routeSent = false;
        if (old != null) {
            final String gone = old;
            mapHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    removeTrack(gone);
                }
            }, 10000);
        }
    }

    /** A failed renewal keeps a good line for the same destination; a new one falls back to OsmAnd's own. */
    private void failedShared(double dLat, double dLon) {
        if (route != null && !Double.isNaN(sharedLat) && Geo.distance(sharedLat, sharedLon, dLat, dLon) < 50) {
            android.util.Log.i("NavRoute", "renewal failed: the current shared line stays");
            return;
        }
        sharedLat = Double.NaN;
    }

    /** Removes one of our track files from OsmAnd; remembered until it succeeds. */
    private void removeTrack(String name) {
        boolean ok = osmand.removeGpx(name + ".gpx");
        android.util.Log.i("NavRoute", "removeGpx " + name + ": " + ok);
        android.content.SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        java.util.Set<String> left = new java.util.HashSet<String>(p.getStringSet("tracksToRemove",
                new java.util.HashSet<String>()));
        if (ok) left.remove(name);
        else left.add(name);
        p.edit().putStringSet("tracksToRemove", left).apply();
    }

    /** Retries removing old track files (two were left by 0.5.12). Map thread. */
    private void cleanupTracks() {
        android.content.SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        java.util.Set<String> left = new java.util.HashSet<String>(p.getStringSet("tracksToRemove",
                new java.util.HashSet<String>()));
        if (!p.getBoolean("leftoversAdded", false)) {
            left.add("rokid_route_1798397589");
            left.add("rokid_route_1798397728");
            p.edit().putBoolean("leftoversAdded", true).putStringSet("tracksToRemove", left).apply();
        }
        for (String n : left) {
            if (!n.equals(sharedFile)) removeTrack(n);
        }
    }

    /** Shared-route state survives a bridge restart (file to remove, destination to renew). */
    private void saveShared() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("sharedFile", sharedFile)
                .putString("sharedLat", Double.toString(sharedLat))
                .putString("sharedLon", Double.toString(sharedLon))
                .putString("sharedProfile", sharedProfile).apply();
    }

    private void loadShared() {
        android.content.SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        sharedFile = p.getString("sharedFile", null);
        try {
            sharedLat = Double.parseDouble(p.getString("sharedLat", "NaN"));
            sharedLon = Double.parseDouble(p.getString("sharedLon", "NaN"));
        } catch (NumberFormatException e) {
            sharedLat = Double.NaN;
        }
        sharedProfile = p.getString("sharedProfile", "foot");
        goName = p.getString("goName", null);
        try {
            goLat = Double.parseDouble(p.getString("goLat", "NaN"));
            goLon = Double.parseDouble(p.getString("goLon", "NaN"));
        } catch (NumberFormatException e) {
            goName = null;
        }
    }

    private void dropShared(String why) {
        if (Double.isNaN(sharedLat)) return;
        if (System.currentTimeMillis() - sharedAt < 45000) return; // OsmAnd still switching over
        final String file = sharedFile;
        if (file != null && mapHandler != null) {
            // our red track would stay on OsmAnd's map
            mapHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    removeTrack(file);
                }
            }, 5000);
            sharedFile = null;
        }
        sharedLat = Double.NaN;
        sharedLon = Double.NaN;
        saveShared();
        route = null;
        routeSent = false;
        android.util.Log.i("NavRoute", "shared route ended: " + why + "; destination "
                + (Double.isNaN(destLat) ? "none" : Math.round(destLat * 1e5) / 1e5 + "," + Math.round(destLon * 1e5) / 1e5)
                + ", OsmAnd left " + osmLeft + " m");
    }

    private static String gpx(double[] r, double dLat, double dLon) {
        StringBuilder b = new StringBuilder(r.length * 24 + 300);
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<gpx version=\"1.1\" creator=\"RokidNavBridge\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
                .append("<trk><name>Rokid route</name><trkseg>\n");
        for (int i = 0; i + 1 < r.length; i += 2) {
            b.append(String.format(java.util.Locale.US, "<trkpt lat=\"%.6f\" lon=\"%.6f\"/>\n", r[i], r[i + 1]));
        }
        b.append("</trkseg></trk>\n</gpx>\n");
        return b.toString();
    }

    /** OsmAnd follows our GPX towards this destination. */
    private boolean sharedActive(double dLat, double dLon) {
        return !Double.isNaN(sharedLat) && Geo.distance(sharedLat, sharedLon, dLat, dLon) < 300;
    }

    /** OSRM profile: OsmAnd's own profile when known, else the glasses mode. */
    private String routeProfile() {
        String pl = pressedLine;
        if (pl != null) return pl;
        String lp = NavKeys.lineProfile(osmProfile);
        return lp != null ? lp : profile;
    }

    /**
     * The mode he pressed or said for a route (foot/car/bike) wins over OsmAnd's profile until he
     * changes the profile in OsmAnd himself; null = follow OsmAnd.
     */
    private volatile String pressedLine;
    private volatile long pressedAt;
    private volatile double pressedDestLat = Double.NaN, pressedDestLon = Double.NaN;

    private void pressMode(String osmKey) {
        String lp = NavKeys.lineProfile(osmKey);
        if (lp == null) return; // transit: no line profile
        pressedLine = lp;
        pressedAt = System.currentTimeMillis();
        pressedDestLat = Double.NaN; // bound to the first destination OsmAnd reports after this
        profile = lp;
        android.util.Log.i("NavRoute", "pressed mode " + lp + " wins over OsmAnd's profile");
    }

    /** The profile key the glasses see: the pressed mode while it wins. */
    private String shownProfile() {
        String pl = pressedLine;
        if (pl == null) return osmProfile;
        return "car".equals(pl) ? NavKeys.PROFILE_CAR : "bike".equals(pl) ? NavKeys.PROFILE_BIKE : NavKeys.PROFILE_WALK;
    }

    private Runnable pendingReroute;
    private volatile String reroutingTo;

    /**
     * The mode changed with a route running: the same destination again with the new profile,
     * in OsmAnd and (shared) for the glasses line. Debounced: only the last of quick switches
     * runs, and never two at once.
     */
    private void requestReroute(final String rp, final String why) {
        if (Double.isNaN(destLat) && Double.isNaN(sharedLat)) return;
        final int gen = routeGen;
        if (pendingReroute != null) handler.removeCallbacks(pendingReroute);
        pendingReroute = new Runnable() {
            @Override
            public void run() {
                pendingReroute = null;
                if (gen != routeGen) return; // a new route came meanwhile
                if (reroutingTo != null) { // one at a time: try again when it is done
                    requestReroute(rp, why);
                    return;
                }
                final boolean shared = !Double.isNaN(sharedLat);
                final double dLat = shared ? sharedLat : destLat;
                final double dLon = shared ? sharedLon : destLon;
                if (Double.isNaN(dLat)) return;
                String key = "car".equals(rp) ? NavKeys.PROFILE_CAR : "bike".equals(rp) ? NavKeys.PROFILE_BIKE
                        : NavKeys.PROFILE_WALK;
                String nm = goName != null && !Double.isNaN(goLat) && Geo.distance(goLat, goLon, dLat, dLon) < 300
                        ? goName : "";
                reroutingTo = rp;
                if (shared) sharedProfile = rp; // a renewal meanwhile uses the new profile
                android.util.Log.i("NavRoute", "reroute (" + why + ") as " + key + (shared ? ", shared" : ""));
                bringOsmAndToFront();
                boolean ok = osmand.navigate(nm, dLat, dLon, key);
                android.util.Log.i("NavRoute", "reroute navigate: " + ok);
                if (!ok || !shared) {
                    reroutingTo = null;
                    return;
                }
                sharedAt = System.currentTimeMillis(); // OsmAnd switches over: wait, keep our line
                mapHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            startShared(rp, dLat, dLon, null, true, gen);
                        } finally {
                            reroutingTo = null;
                        }
                    }
                }, 4000); // let OsmAnd compute its own route with the new profile first
            }
        };
        handler.postDelayed(pendingReroute, 2500);
    }

    /**
     * For a route OsmAnd computed itself: the line's length from here agrees with OsmAnd's
     * distance left, and OsmAnd's next turn (left/right within 1 km) is on the line at about
     * the same distance and to the same side. Unknown counts as no.
     */
    private boolean agrees(double[] r, double lat, double lon, int osmLeft) {
        if (r == null || osmLeft <= 0) return false;
        double rest = remaining(r, lat, lon);
        if (Math.abs(rest - osmLeft) > Math.max(150, 0.15 * osmLeft)) return false;
        return RouteShape.turnMatches(r, lat, lon, osmTurnDist, turnSide(osmTurnType),
                osmTurn2Dist, turnSide(osmTurn2Type));
    }

    /**
     * A line must be about as long as OsmAnd's route (when it has one) and no wild detour of the
     * straight distance; anything else belongs to another place and is never sent.
     */
    static boolean saneLength(double len, int osmLeft, double straight) {
        if (len > Math.max(5000, straight * 4)) return false;
        return osmLeft <= 0 || len <= Math.max(osmLeft * 1.5, osmLeft + 3000);
    }

    /** -1 left, 1 right, 0 straight or unknown. */
    private static int turnSide(int t) {
        if (t == Maneuver.TL || t == Maneuver.TSLL || t == Maneuver.TSHL || t == Maneuver.KL || t == Maneuver.TU) return -1;
        if (t == Maneuver.TR || t == Maneuver.TSLR || t == Maneuver.TSHR || t == Maneuver.KR || t == Maneuver.TRU) return 1;
        return 0;
    }

    /** Length of the line from the point nearest to (lat, lon) to its end, meters. */
    private static double remaining(double[] r, double lat, double lon) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i + 1 < r.length; i += 2) {
            double d = Geo.distance(lat, lon, r[i], r[i + 1]);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        double sum = bestD;
        for (int i = best; i + 3 < r.length; i += 2) sum += Geo.distance(r[i], r[i + 1], r[i + 2], r[i + 3]);
        return sum;
    }

    /**
     * OSRM starts its line on the nearest road: from an airport or park point that is far away
     * (GYD: 816 m). A trip run starts at the chosen point, so a straight piece joins it.
     */
    static double[] withStart(double[] r, double lat, double lon) {
        if (r == null || r.length < 4) return r;
        double gap = Geo.distance(lat, lon, r[0], r[1]);
        if (gap < 30 || gap > 3000) return r;
        double[] out = new double[r.length + 2];
        out[0] = lat;
        out[1] = lon;
        System.arraycopy(r, 0, out, 2, r.length);
        android.util.Log.i("NavRoute", "line joined to the start point, " + Math.round(gap) + " m");
        return out;
    }

    private boolean sendRoute(double[] r, double dLat, double dLon, boolean agree) {
        return glasses.send(routeMessage(r, dLat, dLon, agree, r == dashedLine ? dashedParts : null));
    }

    /** The route line for the glasses, with its dashed parts (metro, walks without a street route). */
    static NavMessage routeMessage(double[] r, double dLat, double dLon, boolean agree, List<double[]> dp) {
        NavMessage m = new NavMessage(NavMessage.TYPE_ROUTE)
                .put(NavKeys.DEST_LAT, Geo.e6(dLat)).put(NavKeys.DEST_LON, Geo.e6(dLon))
                .put(NavKeys.AGREE, agree);
        if (r != null && r.length >= 4) {
            double lat0 = r[0];
            double lon0 = r[1];
            double[] xy = new double[r.length];
            for (int i = 0; i + 1 < r.length; i += 2) {
                xy[i] = Geo.east(lat0, lon0, r[i + 1]);
                xy[i + 1] = Geo.north(lat0, r[i]);
            }
            m.put(NavKeys.LAT, Geo.e6(lat0)).put(NavKeys.LON, Geo.e6(lon0))
                    .put("p", MapFeature.encodePoints(MapFeature.simplify(xy, 1.0)));
            if (dp != null) {
                m.put("pdn", dp.size());
                for (int k = 0; k < dp.size(); k++) {
                    double[] d = dp.get(k);
                    double[] dxy = new double[d.length];
                    for (int i = 0; i + 1 < d.length; i += 2) {
                        dxy[i] = Geo.east(lat0, lon0, d[i + 1]);
                        dxy[i + 1] = Geo.north(lat0, d[i]);
                    }
                    m.put("pd" + k, MapFeature.encodePoints(MapFeature.simplify(dxy, 1.0)));
                }
            }
        }
        return m;
    }

    /** Worse than this (m), a fix says nothing about leaving the route. */
    static final int OFF_ROUTE_MAX_ACCURACY_M = 50;

    /**
     * A position good enough to call him off the route. Indoors fixes of 140-266 m jumped
     * around with the phone lying still (01-02) and would renew the shared route, which makes
     * OsmAnd announce it again.
     */
    private boolean posTrusted() {
        return posAcc >= 0 && posAcc <= OFF_ROUTE_MAX_ACCURACY_M;
    }

    private static double offRoute(double[] r, double lat, double lon) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 3 < r.length; i += 2) {
            double ax = Geo.east(lat, lon, r[i + 1]);
            double ay = Geo.north(lat, r[i]);
            double bx = Geo.east(lat, lon, r[i + 3]);
            double by = Geo.north(lat, r[i + 2]);
            best = Math.min(best, Geo.pointSegment(0, 0, ax, ay, bx, by));
        }
        return best;
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void onProviderEnabled(String provider) {
    }

    @Override
    public void onProviderDisabled(String provider) {
    }

    // ---- notification ---------------------------------------------------------------------

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(Lang.t("Очки: ", "Glasses: ") + (glassesConnected ? Lang.t("подключены", "connected") : Lang.t("нет связи", "no link"))
                    + " · OsmAnd: " + (OsmAndLink.STATE_OK.equals(osmand.state()) ? Lang.t("подключён", "connected") : Lang.t("нет", "no"))));
        }
    }

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, Lang.t("Мост навигации", "Navigation bridge"),
                    NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop = new Intent(this, BridgeService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(Lang.t("Навигация на очки", "Navigation to the glasses"))
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, Lang.t("Стоп", "Stop"), stopPi).build())
                .build();
    }
}
