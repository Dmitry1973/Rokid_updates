package kz.rokid.navbridge;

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
    static final String ACTION_END_TRIP = "kz.rokid.navbridge.END_TRIP";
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
    static volatile String statusGlasses = "—";
    static volatile String statusGuidance = "—";
    /** OsmAnd data channels for the status screen. */
    static volatile String statusOsmAndData = "—";
    static volatile boolean running;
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
        routeFetcher = new RouteFetcher();
        mapThread = new HandlerThread("map");
        mapThread.start();
        mapHandler = new Handler(mapThread.getLooper());
        tileThread = new HandlerThread("tiles");
        tileThread.start();
        tileHandler = new Handler(tileThread.getLooper());
        mapHandler.postDelayed(mapTick, 3000);
        handler.postDelayed(tick, SEND_EVERY_MS);
        handler.postDelayed(poll, 1000);
        statusGlasses = "открываю Bluetooth-порт…";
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
            } else if (ACTION_AREA_DELETE.equals(a)) {
                deleteArea(intent.getStringExtra(EXTRA_AREA_ID));
            } else if (ACTION_GO.equals(a)) {
                go(intent.getStringExtra(EXTRA_QUERY), intent.getStringExtra(EXTRA_PROFILE));
            } else if (ACTION_END_TRIP.equals(a)) {
                if (trip != null) endTrip("ended on the phone");
                endVirtual("ended on the phone");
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
        Notification n = buildNotification(running && statusGlasses != null ? statusGlasses : "Запуск…");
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
        osmand.stop();
        glasses.stop();
        statusOsmAnd = "—";
        statusGlasses = "мост остановлен";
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
        AreaDownloader.status = "подготовка…";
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
                    AreaDownloader.status = "ищу «" + place.trim() + "»…";
                    String[] found = new String[1];
                    double[] p = AreaDownloader.geocode(place.trim(), found);
                    if (p == null) {
                        AreaDownloader.status = "не нашёл «" + place.trim() + "» (нужен интернет)";
                        AreaDownloader.busy = false;
                        return;
                    }
                    lat = p[0];
                    lon = p[1];
                    if (name == null || name.trim().length() == 0) name = found[0];
                } else {
                    if (here == null) {
                        AreaDownloader.status = "нет координат телефона: включите геолокацию";
                        AreaDownloader.busy = false;
                        return;
                    }
                    lat = here.getLatitude();
                    lon = here.getLongitude();
                }
                if (name == null || name.trim().length() == 0) {
                    name = String.format(java.util.Locale.US, "Район %.3f, %.3f", lat, lon);
                }
                AreaDownloader.run(mapFetcher, areaStore, areaId, name.trim(), lat, lon, radius);
            }
        }, "area-download").start();
    }

    private void deleteArea(String id) {
        if (id == null) return;
        for (String t : areaStore.remove(id)) mapFetcher.deleteTile(t);
    }

    // ---- destination search -------------------------------------------------------------

    /** Opens OsmAnd (it needs its map screen) and asks it to route to the query. */
    private void go(final String query, final String profile) {
        if (query == null || query.trim().length() == 0) return;
        if (trip != null) endTrip("route typed on the phone");
        if (virt) endVirtual("route typed on the phone", false);
        String pkg = osmand.installedPackage();
        if (pkg == null) {
            statusGuidance = "OsmAnd не установлен";
            return;
        }
        Location loc = bestLocation();
        if (loc == null) {
            statusGuidance = "нет координат телефона, включите геолокацию";
            return;
        }
        final double lat = loc.getLatitude();
        final double lon = loc.getLongitude();
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(launch);
            } catch (Exception ignored) {
                // OsmAnd may already be in front
            }
        }
        statusGuidance = "ищу: " + query;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean ok = osmand.navigateSearch(query.trim(), profile == null ? "pedestrian" : profile, lat, lon);
                statusGuidance = ok ? "OsmAnd ищет: " + query.trim() : "OsmAnd не принял запрос";
            }
        }, 1500);
    }

    /** Route asked by the voice dialog on the glasses; the outcome goes back as TYPE_GO_RESULT. */
    private void goFromGlasses(NavMessage m) {
        final String req = m.get(NavKeys.REQUEST, "");
        final boolean shared = m.getBool(NavKeys.SHARED);
        final String profile = m.get(NavKeys.PROFILE, NavKeys.PROFILE_WALK);
        final boolean coords = m.has(NavKeys.LAT);
        final double lat = Geo.fromE6(m.getInt(NavKeys.LAT, 0));
        final double lon = Geo.fromE6(m.getInt(NavKeys.LON, 0));
        final String query = m.get(NavKeys.QUERY, "");
        final String name = m.get(NavKeys.NAME, query);
        if (NavKeys.PROFILE_TRANSIT.equals(profile)) {
            // own trips only when the glasses ask for them (menu switch); else Google Maps as before
            if (coords && m.getBool(NavKeys.OWN_TRANSIT)) transitOptions(req, m, lat, lon, name);
            else openTransit(req, coords, lat, lon, query);
            return;
        }
        if (trip != null) endTrip("new route");
        if (osmand.installedPackage() == null) {
            goResult(req, false, "OsmAnd не установлен");
            return;
        }
        if (!OsmAndLink.STATE_OK.equals(osmand.state())) {
            goResult(req, false, "Нет связи с OsmAnd: Меню → Плагины → «Мост навигации»");
            return;
        }
        boolean fromElsewhere = coords && pendingStartAt > 0
                && System.currentTimeMillis() - pendingStartAt < 15 * 60000;
        if (coords && m.has(NavKeys.FROM_LAT)) {
            // «Откуда» chosen on the glasses
            pendingStartLat = Geo.fromE6(m.getInt(NavKeys.FROM_LAT, 0));
            pendingStartLon = Geo.fromE6(m.getInt(NavKeys.FROM_LON, 0));
            pendingStartName = m.get(NavKeys.FROM_NAME, "");
            Location real = lastLocation;
            fromElsewhere = real == null
                    || Geo.distance(real.getLatitude(), real.getLongitude(), pendingStartLat, pendingStartLon) > 150;
        }
        if (coords) {
            // a new destination: renewals queued for the old one must not run, and the old
            // shared destination must not be used for anything any more
            routeGen++;
            if (pendingReroute != null) handler.removeCallbacks(pendingReroute);
            pendingReroute = null;
            sharedLat = Double.NaN;
            sharedLon = Double.NaN;
        }
        boolean preview = false;
        if (fromElsewhere) {
            preview = !beginVirtual(pendingStartLat, pendingStartLon, pendingStartName, profile);
        } else if (virt) {
            endVirtual("new route from the real position", false); // the new route replaces it
        }
        pendingStartAt = 0;
        if (preview) {
            startPreview(req, lat, lon, profile);
            return;
        }
        final Location here = bestLocation();
        if (!coords && here == null) {
            goResult(req, false, "Нет координат телефона");
            return;
        }
        final double oldLat = destLat;
        final double oldLon = destLon;
        bringOsmAndToFront();
        statusGuidance = "очки: маршрут к «" + name + "»";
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
                boolean ok = coords ? osmand.navigate(name, lat, lon, profile)
                        : osmand.navigateSearch(query, profile, here.getLatitude(), here.getLongitude());
                if (!ok) {
                    goResult(req, false, "OsmAnd не принял запрос");
                    return;
                }
                if (virt && coords) {
                    virtOsmLat = lat;
                    virtOsmLon = lon;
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
                    goResult(req, true, "OsmAnd ведёт к цели");
                } else if (tries < 7) {
                    checkRouteStarted(req, coords, lat, lon, oldLat, oldLon, tries + 1);
                } else {
                    android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                    boolean locked = km != null && km.isKeyguardLocked();
                    goResult(req, false, locked
                            ? "Разблокируйте телефон и повторите: OsmAnd не начал маршрут"
                            : virt ? "OsmAnd не построил маршрут от выбранного начала"
                            : "OsmAnd не построил маршрут за 25 с. Повторите или постройте в OsmAnd");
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
            if (virt) endVirtual("public transport", false); // endRouteForTransit stops OsmAnd
            endRouteForTransit();
            goResult(req, true, "Маршрут в Google Картах на телефоне");
        } catch (Exception e) {
            goResult(req, false, "Не удалось открыть Google Карты");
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
    private void transitOptions(final String req, NavMessage m, final double dLat, final double dLon, final String name) {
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
                goResult(req, false, "Нет координат телефона: включите геолокацию");
                return;
            }
            sLat = here.getLatitude();
            sLon = here.getLongitude();
        }
        elsewhere = real == null || Geo.distance(real.getLatitude(), real.getLongitude(), sLat, sLon) > 150;
        tsLat = sLat;
        tsLon = sLon;
        tsName = sName == null ? "" : sName;
        tsElsewhere = elsewhere; // a new run starts at this start (also from a running one)
        tdLat = dLat;
        tdLon = dLon;
        tdName = name == null ? "" : name;
        statusGuidance = "транспорт: ищу линии…";
        final double fsLat = sLat, fsLon = sLon;
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<kz.rokid.navshared.TransitRoute> net = TransitData.around(getApplicationContext(), fsLat, fsLon, dLat, dLon);
                NavMessage o = new NavMessage(NavMessage.TYPE_TRANSIT_OPTIONS).put(NavKeys.REQUEST, req);
                List<kz.rokid.navshared.TransitPlanner.Option> opts = net == null
                        ? new java.util.ArrayList<kz.rokid.navshared.TransitPlanner.Option>()
                        : kz.rokid.navshared.TransitPlanner.plan(net, fsLat, fsLon, dLat, dLon, 3);
                transitOpts = opts;
                for (int i = 0; i < opts.size(); i++) o.put(NavKeys.optionLabel(i), opts.get(i).label());
                o.put(NavKeys.COUNT, opts.size());
                if (net == null) o.put(NavKeys.NOTE, "Нет данных о транспорте (нужен интернет)");
                else if (opts.isEmpty()) o.put(NavKeys.NOTE, net.isEmpty() ? "Здесь в OSM нет линий транспорта"
                        : "Нет маршрутов с одной пересадкой (пешком быстрее или далеко от остановок)");
                else o.put(NavKeys.NOTE, "Время примерное: расписания нет");
                android.util.Log.i("NavTransit", "options for «" + tdName + "»: " + opts.size()
                        + (net == null ? " (no data)" : " from " + net.size() + " lines"));
                statusGuidance = "транспорт: вариантов " + opts.size();
                glasses.send(o);
            }
        }, "transit-plan").start();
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
        if (trip != null) endTrip("another trip");
        endRouteForTransit(); // OsmAnd's own route must not guide this trip
        if (tsElsewhere) {
            // "from X": run along the trip from the start, glasses only (OsmAnd is not routing)
            beginTransitRun(tsLat, tsLon, tsName.length() > 0 ? tsName : "старт");
        }
        final double sLat = tsLat, sLon = tsLon, dLat = tdLat, dLon = tdLon;
        final String dName = tdName;
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                kz.rokid.navshared.TransitRoute r = o.route;
                double[] w1 = routeFetcher.fetch("foot", sLat, sLon, r.lat(o.from), r.lon(o.from), -1);
                if (w1 == null) w1 = new double[] {sLat, sLon, r.lat(o.from), r.lon(o.from)};
                List<double[]> parts = new java.util.ArrayList<double[]>();
                parts.add(w1);
                parts.add(r.line(o.from, o.to));
                kz.rokid.navshared.TransitRoute last = r;
                int lastStop = o.to;
                if (o.change()) {
                    kz.rokid.navshared.TransitRoute r2 = o.route2;
                    // the change walk is short (≤ 300 m): a straight line is enough
                    parts.add(new double[] {r.lat(o.to), r.lon(o.to), r2.lat(o.from2), r2.lon(o.from2)});
                    parts.add(r2.line(o.from2, o.to2));
                    last = r2;
                    lastStop = o.to2;
                }
                double[] w2 = routeFetcher.fetch("foot", last.lat(lastStop), last.lon(lastStop), dLat, dLon, -1);
                if (w2 == null) w2 = new double[] {last.lat(lastStop), last.lon(lastStop), dLat, dLon};
                parts.add(w2);
                int len = 0;
                for (double[] p : parts) len += p.length;
                double[] line = new double[len];
                int at = 0;
                for (double[] p : parts) {
                    System.arraycopy(p, 0, line, at, p.length);
                    at += p.length;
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
                goResult(req, true, r.title() + ": от «" + r.name(o.from) + "», " + o.stops() + " ост. до «" + r.name(o.to) + "»"
                        + (o.change() ? ", пересадка на " + o.route2.title() + " до «" + o.route2.name(o.to2) + "»" : ""));
                sendNow();
            }
        });
    }

    /** A transport trip from another start: the virtual position runs along our line only. */
    private void beginTransitRun(double lat, double lon, String name) {
        virt = true;
        virtNoOsm = true;
        virtName = name;
        virtLat = lat;
        virtLon = lon;
        virtLine = null;
        virtAlong = 0;
        virtArrivedAt = 0;
        virtAt = System.currentTimeMillis();
        virtTickAt = virtAt;
        virtSpeed = RUN_FOOT;
        setPosition(lat, lon, virtAt, -1);
        android.util.Log.i("NavTransit", "trip run from «" + name + "» begins");
        handler.removeCallbacks(virtTick);
        handler.postDelayed(virtTick, 1000);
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
        statusGuidance = "транспорт: " + tt.line1;
        if (tt.phase == kz.rokid.navshared.TransitTrip.DONE) {
            if (tripDoneAt == 0) tripDoneAt = now;
            else if (now - tripDoneAt > 60000) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        endTrip("arrived");
                        if (virt) endVirtual("transport trip arrived");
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

    // ---- a trip from another start ("от … до …"): virtual position for OsmAnd and glasses --

    private volatile long pendingStartAt;
    private volatile double pendingStartLat, pendingStartLon;
    private volatile String pendingStartName;
    private volatile long osmFarAt;
    private volatile boolean virt;
    private volatile String virtName = "";
    private volatile double virtLat, virtLon;
    private double[] virtLine;
    private double virtAlong;
    private long virtAt, virtTickAt, virtArrivedAt;
    private float virtSpeed;
    private static final long VIRT_HOLD_MS = 20000;
    /** Run speeds along the line, about three times real speed (to look the route through). */
    private static final float RUN_FOOT = 4f, RUN_BIKE = 10f, RUN_CAR = 25f;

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
                    .put(NavKeys.ERROR, "Не нашёл, откуда: " + from + (city.length() > 0 ? " (" + city + ")" : ""));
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
                    .put(NavKeys.ERROR, "Откуда нашёл: " + sName + ". Не нашёл, куда: " + to);
        }
        String note = b.get(NavKeys.NOTE, "");
        b.put(NavKeys.NOTE, "От: " + sName + (note.length() > 0 ? ". " + note : ". Куда:"));
        return b;
    }

    /** Puts OsmAnd and the glasses at the start; after the route is set, runs along its line. */
    /** False if OsmAnd refused the position (its «Система» permission for the bridge is off). */
    private boolean beginVirtual(double lat, double lon, String name, String profile) {
        virt = true;
        virtName = name == null ? "" : name;
        virtLat = lat;
        virtLon = lon;
        virtLine = null;
        virtAlong = 0;
        virtArrivedAt = 0;
        virtAt = System.currentTimeMillis();
        virtTickAt = virtAt;
        virtSpeed = NavKeys.PROFILE_CAR.equals(profile) ? RUN_CAR : NavKeys.PROFILE_BIKE.equals(profile) ? RUN_BIKE : RUN_FOOT;
        virtNoOsm = false;
        boolean osmOk = OsmAndLink.STATE_OK.equals(osmand.state()) && osmand.setLocation(lat, lon, 0, -1, VIRT_HOLD_MS);
        android.util.Log.i("NavRoute", "setLocation accepted by OsmAnd: " + osmOk);
        if (!osmOk) virtNoOsm = true; // preview on the glasses only; OsmAnd stays where it is
        setPosition(lat, lon, virtAt, -1);
        android.util.Log.i("NavRoute", "trip from «" + virtName + "» begins");
        handler.removeCallbacks(virtTick);
        handler.postDelayed(virtTick, 1000);
        return osmOk;
    }

    /** OsmAnd refused the start: no OsmAnd route; our own line runs on the glasses alone. */
    private volatile boolean virtNoOsm;

    private void startPreview(final String req, final double dLat, final double dLon, String profile) {
        final String rp = NavKeys.PROFILE_CAR.equals(profile) ? "car" : NavKeys.PROFILE_BIKE.equals(profile) ? "bike" : "foot";
        statusGuidance = "просмотр без OsmAnd";
        mapHandler.post(new Runnable() {
            @Override
            public void run() {
                double[] r = withStart(routeFetcher.fetch(rp, virtLat, virtLon, dLat, dLon, -1, -1, 0, -1, 0), virtLat, virtLon);
                android.util.Log.i("NavRoute", "preview line " + rp + ": " + (r == null ? "failed" : Math.round(routeFetcher.lastLength) + " m"));
                if (r == null) {
                    endVirtual("preview line failed");
                    goResult(req, false, "Нет линии маршрута (нужен интернет). Просмотр не начат");
                    return;
                }
                route = r;
                routeAt = System.currentTimeMillis();
                routeDestLat = dLat;
                routeDestLon = dLon;
                routeSent = sendRoute(r, dLat, dLon, true);
                routeAgreeSent = true;
                goResult(req, true, "Только просмотр на очках: OsmAnd не дал задать начало. "
                        + "Для прогона с OsmAnd: OsmAnd → Меню → Плагины → «Мост навигации» → включить «Система»");
            }
        });
    }

    void endVirtual(String why) {
        endVirtual(why, true);
    }

    /** When the run ended; OsmAnd may keep the run's position up to VIRT_HOLD_MS after it. */
    private volatile long virtEndedAt;
    /** Destination of the OsmAnd route the run started (NaN = none): only that one is stopped. */
    private volatile double virtOsmLat = Double.NaN, virtOsmLon = Double.NaN;

    /**
     * Ends the run. {@code stopOsm}: also stop the OsmAnd route the run started (else OsmAnd
     * re-routes from the real position, 12-28: Aktau → Ibis 386 km), remove its track and clear
     * the glasses; a route he started himself in OsmAnd (another destination) is left alone.
     */
    void endVirtual(String why, boolean stopOsm) {
        if (!virt) return;
        virt = false;
        virtEndedAt = System.currentTimeMillis();
        double oLat = virtOsmLat, oLon = virtOsmLon;
        virtOsmLat = Double.NaN;
        virtOsmLon = Double.NaN;
        boolean ours = !Double.isNaN(oLat) && !Double.isNaN(destLat) && Geo.distance(oLat, oLon, destLat, destLon) < 300;
        if (stopOsm && ours) {
            android.util.Log.i("NavRoute", "run ended: stopping the OsmAnd route it started");
            endRouteForTransit(); // stops OsmAnd navigation, drops the shared track and the glasses route
        }
        if (trip != null) {
            trip = null; // a trip from a far start makes no sense from here
            virtNoOsm = true; // so the trip line is cleared below
        }
        handler.removeCallbacks(virtTick);
        if (virtNoOsm) {
            virtNoOsm = false;
            route = null;
            routeDestLat = Double.NaN;
            routeDestLon = Double.NaN;
            glasses.send(new NavMessage(NavMessage.TYPE_ROUTE)); // the preview line goes too
        }
        android.util.Log.i("NavRoute", "trip from «" + virtName + "» ended: " + why
                + " (OsmAnd takes the GPS again within " + VIRT_HOLD_MS / 1000 + " s)");
        Location real = lastLocation;
        if (real != null) {
            setPosition(real.getLatitude(), real.getLongitude(), System.currentTimeMillis(), -1);
            // give OsmAnd the real position back at once instead of after its 20 s hold
            if (OsmAndLink.STATE_OK.equals(osmand.state())) osmand.setLocation(real.getLatitude(), real.getLongitude(), 0, -1, 1000);
        }
        if (mapHandler != null) {
            mapHandler.post(new Runnable() {
                @Override
                public void run() {
                    mapWork(); // the map of the real place now, not on the next 5 s tick
                }
            });
        }
    }

    boolean isVirtual() {
        return virt;
    }

    String virtualName() {
        return virtName;
    }

    private final Runnable virtTick = new Runnable() {
        @Override
        public void run() {
            if (!virt) return;
            long now = System.currentTimeMillis();
            double dt = Math.min(3, (now - virtTickAt) / 1000.0);
            virtTickAt = now;
            double[] line = route;
            float speed = 0;
            float brg = -1;
            double lat = virtLat, lon = virtLon;
            // start moving once a line is there and OsmAnd had a few seconds to build its route
            if (line != null && line.length >= 4 && now - virtAt > 12000) {
                if (line != virtLine) {
                    virtAlong = virtLine == null ? 0 : kz.rokid.navshared.Polyline.project(line, virtLat, virtLon);
                    virtLine = line;
                }
                double len = kz.rokid.navshared.Polyline.length(line);
                float v = virtSpeed;
                kz.rokid.navshared.TransitTrip tt = trip;
                if (tt != null) v = tt.phase == kz.rokid.navshared.TransitTrip.RIDE
                        ? (tt.line().metro() ? 25f : 12f) : RUN_FOOT;
                if (virtAlong < len) {
                    virtAlong = Math.min(len, virtAlong + v * dt);
                    speed = v;
                } else if (virtArrivedAt == 0) {
                    virtArrivedAt = now;
                    android.util.Log.i("NavRoute", "trip run reached the end of the line");
                }
                double[] p = kz.rokid.navshared.Polyline.pointAt(line, virtAlong);
                lat = p[0];
                lon = p[1];
                brg = (float) p[2];
                virtLat = lat;
                virtLon = lon;
            }
            if (!virtNoOsm) osmand.setLocation(lat, lon, speed, brg, VIRT_HOLD_MS);
            else guidance.clear(); // OsmAnd's turns belong to the real place, not to the preview
            setPosition(lat, lon, now, brg >= 0 && speed > 0 ? Math.round(brg) % 360 : -1);
            guidance.onSpeed(now, speed);
            statusGuidance = "прогон от «" + virtName + "»" + (virtArrivedAt > 0 ? ": конец линии" : speed > 0
                    ? ": " + Math.round(virtAlong) + " м" : ": ждём маршрут");
            handler.postDelayed(this, 1000);
        }
    };

    private void goResult(String req, boolean ok, String text) {
        if (!ok && virt) endVirtual("route start failed"); // never leave the glasses at the far start
        statusGuidance = "очки: " + text;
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
                    statusOsmProfile = osmProfile == null ? "профиль OsmAnd не читается" : osmProfile;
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
                if (dest instanceof ALatLon) {
                    destLat = ((ALatLon) dest).getLatitude();
                    destLon = ((ALatLon) dest).getLongitude();
                } else {
                    destLat = Double.NaN;
                    destLon = Double.NaN;
                }
                Parcelable last = info.getParcelable("lastKnownLocation");
                if (last instanceof ALatLon && !virt) {
                    double oLat = ((ALatLon) last).getLatitude();
                    double oLon = ((ALatLon) last).getLongitude();
                    Location real = lastLocation;
                    boolean far = real != null && now - real.getTime() < 120000
                            && now - virtEndedAt > VIRT_HOLD_MS + 5000 // OsmAnd still holds the run's position
                            && Geo.distance(oLat, oLon, real.getLatitude(), real.getLongitude()) > 2000;
                    if (far) {
                        // OsmAnd is somewhere else (its own simulation): follow OsmAnd, not the GPS
                        if (now - osmFarAt > 10000) {
                            android.util.Log.i("NavRoute", "OsmAnd position " + Math.round(Geo.distance(oLat, oLon,
                                    real.getLatitude(), real.getLongitude())) + " m from GPS: following OsmAnd");
                        }
                        osmFarAt = now;
                        setPosition(oLat, oLon, now, -1);
                    } else if (Double.isNaN(posLat) || now - posAt > 5000) {
                        setPosition(oLat, oLon, now, -1);
                    }
                }
                Bundle turn = info.getBundle("turnInfo");
                if (turn != null) {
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
                    if (virt && virtNoOsm) {
                        // preview without OsmAnd: its turns and distances belong to the real place
                    } else guidance.onAppInfo(now, dist, tt[0], tt[1], street,
                            info.getInt("leftDistance"), info.getInt("leftTime"), nextTurn, nextDist);
                    statusGuidance = dist >= 0
                            ? Fmt.distance(dist) + " " + Maneuver.text(tt[0], tt[1])
                            + (street != null && street.length() > 0 ? ", " + street : "")
                            : "маршрут есть, поворотов впереди нет";
                    sendNow();
                } else if (!guidance.isActive(now)) {
                    statusGuidance = "OsmAnd: маршрут не построен";
                }
            }
        }
        guidance.setOsmAndState(OsmAndLink.STATE_OK.equals(osmand.state()) && appInfoRefused ? "noloc" : osmand.state());
        StringBuilder sb = new StringBuilder();
        sb.append("данные маршрута: ");
        if (!OsmAndLink.STATE_OK.equals(osmand.state())) sb.append("—");
        else if (appInfoRefused) sb.append("НЕТ ДОСТУПА: OsmAnd → Меню → Плагины → «Мост навигации» → включите «Моя позиция»");
        else sb.append(lastAppInfoAt > 0 ? "ок" : "жду");
        sb.append("\nподписка на повороты: ").append(osmand.navCallbackId() >= 0 ? "ок (№" + osmand.navCallbackId() + ")" : "нет");
        sb.append(", событий: ").append(lastCallbackAt < 0 ? "не было" : ((now - lastCallbackAt) / 1000) + " с назад");
        statusOsmAndData = sb.toString();
    }

    @Override
    public void onDirection(Bundle info) {
        long now = System.currentTimeMillis();
        lastCallbackAt = now;
        if (guidance.hasFreshAppInfo(now)) return; // polled data is more complete
        if (virt && virtNoOsm) return; // preview: OsmAnd's turns are for the real place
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
        if (virt && virtNoOsm) return;
        guidance.onVoice(System.currentTimeMillis(), commands, played);
        sendNow();
    }

    @Override
    public void onOsmAndState(String state) {
        guidance.setOsmAndState(state);
        if (OsmAndLink.STATE_OK.equals(state)) statusOsmAnd = "подключён (" + osmand.packageName() + ")";
        else if (OsmAndLink.STATE_NONE.equals(state)) statusOsmAnd = "не найден, установите OsmAnd+";
        else if (OsmAndLink.STATE_OFF.equals(state)) {
            statusOsmAnd = "нет доступа: OsmAnd → Меню → Плагины → «Мост навигации» → включить, разрешить «Навигация» и «Моя позиция»";
        } else statusOsmAnd = "подключение…";
        updateNotification();
        sendNow();
    }

    // ---- glasses --------------------------------------------------------------------------

    @Override
    public void onGlassesMessage(final NavMessage m) {
        String type = m.type();
        if (NavMessage.TYPE_ASR_START.equals(type) || NavMessage.TYPE_ASR_DATA.equals(type)
                || NavMessage.TYPE_ASR_END.equals(type)) {
            asr.onGlassesMessage(m);
        } else if (NavMessage.TYPE_SAY.equals(type)) {
            speech.say(m.get(NavKeys.TEXT), m.get(NavKeys.MAP_ID, ""));
        } else if (NavMessage.TYPE_FIND.equals(type)) {
            final String q = m.get(NavKeys.QUERY, "");
            final boolean aroundStart = m.has(NavKeys.FROM_LAT);
            final double fLat = Geo.fromE6(m.getInt(NavKeys.FROM_LAT, 0));
            final double fLon = Geo.fromE6(m.getInt(NavKeys.FROM_LON, 0));
            final Location here = bestLocation();
            statusGuidance = "ищу место: " + q;
            PlaceFinder.context = getApplicationContext();
            mapHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (aroundStart) {
                        // «Куда» after «Откуда»: search around the chosen start
                        pendingStartAt = 0;
                        glasses.send(PlaceFinder.find(q, fLat, fLon, true));
                        return;
                    }
                    String[] ft = kz.rokid.navshared.AddressWords.fromTo(q);
                    if (ft != null) {
                        glasses.send(findFromTo(ft, here));
                        return;
                    }
                    pendingStartAt = 0; // a plain search: the route starts here
                    glasses.send(PlaceFinder.find(q, here == null ? 0 : here.getLatitude(),
                            here == null ? 0 : here.getLongitude()));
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
            if (changed) requestReroute(p, "glasses mode");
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
            String lp = NavKeys.lineProfile(osmProfile);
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
            msg.put(NavKeys.LAT, Geo.e6(posLat)).put(NavKeys.LON, Geo.e6(posLon)).put(NavKeys.COURSE, course);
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
        String om = osmProfile;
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
        if ((virt || System.currentTimeMillis() - osmFarAt < 5000) && !Double.isNaN(posLat)) {
            Location v = new Location("virtual");
            v.setLatitude(posLat);
            v.setLongitude(posLon);
            v.setTime(System.currentTimeMillis());
            return v;
        }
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
        // a trip from another start, or OsmAnd simulating elsewhere: the real GPS must not pull back
        if (virt || now - osmFarAt < 5000) return;
        if (location.hasSpeed()) guidance.onSpeed(now, location.getSpeed());
        int brg = location.hasBearing() && location.hasSpeed() && location.getSpeed() > 0.8f
                ? Math.round(location.getBearing()) % 360 : -1;
        setPosition(location.getLatitude(), location.getLongitude(), now, brg);
    }

    /** Updates position; course from GPS bearing, else from movement of at least 8 m. */
    private void setPosition(double lat, double lon, long now, int bearing) {
        posLat = lat;
        posLon = lon;
        posAt = now;
        if (bearing >= 0) {
            course = bearing;
            courseLat = lat;
            courseLon = lon;
        } else if (Double.isNaN(courseLat)) {
            courseLat = lat;
            courseLon = lon;
        } else if (Geo.distance(courseLat, courseLon, lat, lon) >= 8) {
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
        if (!glassesConnected || Double.isNaN(posLat)) {
            statusMap = glassesConnected ? "жду координаты" : "—";
            return;
        }
        double lat = posLat;
        double lon = posLon;
        String cell = MapFetcher.cellId(lat, lon);
        long now0 = System.currentTimeMillis();
        if (!cell.equals(sentCell) && now0 - mapFailAt > 60000) {
            MapFetcher.Region r = mapFetcher.load(cell);
            if (r == null) mapFailAt = now0;
            if (r != null && glassesConnected) {
                boolean ok = glasses.send(new NavMessage(NavMessage.TYPE_MAP_BEGIN).put(NavKeys.MAP_ID, r.id)
                        .put(NavKeys.LAT, Geo.e6(r.lat0)).put(NavKeys.LON, Geo.e6(r.lon0)));
                for (int i = 0; ok && i < r.features.size(); i++) ok = glasses.send(r.features.get(i).toMessage());
                if (ok) ok = glasses.send(new NavMessage(NavMessage.TYPE_MAP_END).put(NavKeys.MAP_ID, r.id));
                if (ok) sentCell = cell;
            }
            statusMap = mapFetcher.status + (cell.equals(sentCell) ? ", отправлено на очки" : "");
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
        if (virt && virtNoOsm) {
            // preview without OsmAnd: our line only, OsmAnd's destination does not count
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
        boolean offRule = route != null && ownOff.check(route, now, lat, lon, offRoute(route, lat, lon));
        boolean off = agreeNow && offRule;
        boolean disagree = route != null && !agreeNow && now - routeAt > 60000;
        if ((route == null || off || disagree || profileChanged) && now - routeFailAt > 60000) {
            double[] r = routeFetcher.fetch(rp, lat, lon, dLat, dLon, left,
                    osmTurnDist, turnSide(osmTurnType), osmTurn2Dist, turnSide(osmTurn2Type));
            routeAt = now;
            routeProfileUsed = rp;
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
        double offM = offRoute(route, lat, lon);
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
    private void sendOverviewRoads(double[] r, double dLat, double dLon) {
        if (!Double.isNaN(ovLat) && Geo.distance(ovLat, ovLon, dLat, dLon) < 50) return;
        long now = System.currentTimeMillis();
        if (now - ovFailAt < 60000) return;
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
        java.util.List<MapFeature> roads = MapFetcher.mainRoads(latMin, lonMin, latMax, lonMax, lat0, lon0);
        android.util.Log.i("NavRoute", "overview roads: " + (roads == null ? "failed" : roads.size()));
        if (roads == null) {
            ovFailAt = now;
            return;
        }
        String id = "ov:" + (++ovCount);
        boolean ok = glasses.send(new NavMessage(NavMessage.TYPE_MAP_BEGIN).put(NavKeys.MAP_ID, id)
                .put(NavKeys.LAT, Geo.e6(lat0)).put(NavKeys.LON, Geo.e6(lon0)));
        for (int i = 0; ok && i < roads.size(); i++) ok = glasses.send(roads.get(i).toMessage());
        if (ok) ok = glasses.send(new NavMessage(NavMessage.TYPE_MAP_END).put(NavKeys.MAP_ID, id));
        if (ok) {
            ovLat = dLat;
            ovLon = dLon;
        }
    }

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
        if (virt) {
            // a trip from another start: every line (first, queued, renewed) starts at the
            // virtual position, never at the phone's GPS
            fLat = virtLat;
            fLon = virtLon;
        }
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
        if (virt) r = withStart(r, fLat, fLon); // a run starts at the chosen point, not at the road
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
        String lp = NavKeys.lineProfile(osmProfile);
        return lp != null ? lp : profile;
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
        }
        return glasses.send(m);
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
            nm.notify(NOTIFICATION_ID, buildNotification("Очки: " + (glassesConnected ? "подключены" : "нет связи")
                    + " · OsmAnd: " + (OsmAndLink.STATE_OK.equals(osmand.state()) ? "подключён" : "нет")));
        }
    }

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Мост навигации",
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
                .setContentTitle("Навигация на очки")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Стоп", stopPi).build())
                .build();
    }
}
