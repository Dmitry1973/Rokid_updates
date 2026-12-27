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
import android.os.IBinder;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Calendar;

import kz.rokid.navshared.Fmt;
import kz.rokid.navshared.Guidance;
import kz.rokid.navshared.Maneuver;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Foreground service: OsmAnd guidance + phone GPS speed -> Bluetooth -> glasses.
 */
public class BridgeService extends Service implements OsmAndLink.Listener, GlassesLink.Listener, LocationListener {

    static final String ACTION_STOP = "kz.rokid.navbridge.STOP";
    static final String ACTION_GO = "kz.rokid.navbridge.GO";
    static final String EXTRA_QUERY = "q";
    static final String EXTRA_PROFILE = "p";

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

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Guidance guidance = new Guidance();
    private OsmAndLink osmand;
    private GlassesLink glasses;
    private LocationManager lm;
    private Location lastLocation;
    private long lastSent;
    private long lastCallbackAt = -1;
    private long lastAppInfoAt = -1;
    private boolean appInfoRefused;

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
        startForeground(NOTIFICATION_ID, buildNotification("Запуск…"));
        osmand = new OsmAndLink(this, handler, this);
        glasses = new GlassesLink(this);
        osmand.start();
        glasses.start();
        startGps();
        handler.postDelayed(tick, SEND_EVERY_MS);
        handler.postDelayed(poll, 1000);
        statusGlasses = "открываю Bluetooth-порт…";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String a = intent.getAction();
            if (ACTION_STOP.equals(a)) {
                stopSelf();
            } else if (ACTION_GO.equals(a)) {
                go(intent.getStringExtra(EXTRA_QUERY), intent.getStringExtra(EXTRA_PROFILE));
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        glassesConnected = false;
        handler.removeCallbacksAndMessages(null);
        if (lm != null) {
            try {
                lm.removeUpdates(this);
            } catch (Exception ignored) {
                // not registered
            }
        }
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

    // ---- destination search -------------------------------------------------------------

    /** Opens OsmAnd (it needs its map screen) and asks it to route to the query. */
    private void go(final String query, final String profile) {
        if (query == null || query.trim().length() == 0) return;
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

    // ---- OsmAnd ---------------------------------------------------------------------------

    /** Polls getAppInfo once a second; OsmAnd's turn callbacks alone are too sparse. */
    private void pollOsmAnd() {
        long now = System.currentTimeMillis();
        if (OsmAndLink.STATE_OK.equals(osmand.state())) {
            Bundle info = osmand.getAppInfo();
            if (info == null) {
                appInfoRefused = true;
            } else {
                appInfoRefused = false;
                lastAppInfoAt = now;
                Bundle turn = info.getBundle("turnInfo");
                if (turn != null) {
                    int dist = turn.getInt("next_turn_distance", -1);
                    int[] tt = Maneuver.parseXml(turn.getString("next_turn_type"));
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
        if (NavMessage.TYPE_GO.equals(m.type())) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    go(m.get(NavKeys.QUERY), m.get(NavKeys.PROFILE, "pedestrian"));
                }
            });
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
                updateNotification();
                if (connected) sendNow();
            }
        });
    }

    private void sendNow() {
        long now = System.currentTimeMillis();
        Calendar c = Calendar.getInstance();
        int minutes = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        glasses.send(guidance.toMessage(now, minutes));
        lastSent = now;
    }

    // ---- GPS ------------------------------------------------------------------------------

    private void startGps() {
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, this, Looper.getMainLooper());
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
        if (location.hasSpeed()) guidance.onSpeed(System.currentTimeMillis(), location.getSpeed());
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
