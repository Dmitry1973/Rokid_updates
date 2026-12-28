package kz.rokid.navbridge;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.ArrayList;

/**
 * Talks to OsmAnd through its public AIDL API (net.osmand.aidlapi, "OsmandAidlServiceV2")
 * without the generated stubs: every AIDL parameter class of OsmAnd writes a single Bundle,
 * so the calls are built by hand with {@link Parcel}.
 *
 * Transaction numbers are the method positions in IOsmAndAidlInterface.aidl; they are the
 * same in OsmAnd 5.0 to 5.5 and master (new methods are only appended).
 *
 * OsmAnd answers only to apps allowed in OsmAnd: Menu > Plugins > connected app, with the
 * "Navigation" permission group. Until then register calls return -1 and we retry.
 */
final class OsmAndLink implements ServiceConnection {

    interface Listener {
        /** Next-turn update; the bundle holds ADirectionInfo fields. Called on the main thread. */
        void onDirection(Bundle info);

        /** Voice prompt: raw commands and the phrases actually spoken. Main thread. */
        void onVoice(ArrayList<String> commands, ArrayList<String> played);

        /** Link state changed: one of the NavKeys.OSMAND values. Main thread. */
        void onOsmAndState(String state);
    }

    static final String STATE_OK = "ok";
    static final String STATE_NONE = "none";
    static final String STATE_OFF = "off";
    static final String STATE_WAIT = "wait";

    private static final String[] PACKAGES = {"net.osmand.plus", "net.osmand"};
    private static final String SERVICE_ACTION = "net.osmand.aidl.OsmandAidlServiceV2";
    private static final String API = "net.osmand.aidlapi.IOsmAndAidlInterface";
    private static final String CALLBACK = "net.osmand.aidlapi.IOsmAndAidlCallback";

    private static final int TX_SET_LOCATION = IBinder.FIRST_CALL_TRANSACTION + 89;
    private static final int TX_STOP_NAVIGATION = IBinder.FIRST_CALL_TRANSACTION + 38;
    private static final int TX_NAVIGATE_SEARCH = IBinder.FIRST_CALL_TRANSACTION + 42;


    private static final int TX_NAVIGATE = IBinder.FIRST_CALL_TRANSACTION + 31;
    private static final int TX_NAVIGATE_GPX = IBinder.FIRST_CALL_TRANSACTION + 32;
    private static final int TX_REMOVE_GPX = IBinder.FIRST_CALL_TRANSACTION + 33;
    private static final int TX_HIDE_GPX = IBinder.FIRST_CALL_TRANSACTION + 14;
    private static final int TX_IMPORT_GPX = IBinder.FIRST_CALL_TRANSACTION + 12;
    private static final int TX_SET_MAP_LOCATION = IBinder.FIRST_CALL_TRANSACTION + 16;
    private static final int TX_GET_PREFERENCE = IBinder.FIRST_CALL_TRANSACTION + 94;
    private static final int TX_REGISTER_NAV = IBinder.FIRST_CALL_TRANSACTION + 65;
    private static final int TX_REGISTER_VOICE = IBinder.FIRST_CALL_TRANSACTION + 71;
    private static final int TX_GET_APP_INFO = IBinder.FIRST_CALL_TRANSACTION + 78;

    private static final int CB_UPDATE_NAVIGATION_INFO = IBinder.FIRST_CALL_TRANSACTION + 4;
    private static final int CB_ON_VOICE_ROUTER_NOTIFY = IBinder.FIRST_CALL_TRANSACTION + 6;

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private final CallbackBinder callback = new CallbackBinder();

    private IBinder remote;
    private String boundPackage;
    private long navCallbackId = -1;
    private long voiceCallbackId = -1;
    private String state = STATE_WAIT;
    private boolean running;

    private final Runnable retry = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (remote == null) bind();
            else register();
        }
    };

    OsmAndLink(Context context, Handler handler, Listener listener) {
        this.context = context.getApplicationContext();
        this.handler = handler;
        this.listener = listener;
    }

    String state() {
        return state;
    }

    long navCallbackId() {
        return navCallbackId;
    }

    /**
     * getAppInfo(): position, remaining time/distance and next turns ("turnInfo" bundle).
     * Needs the "My location" permission group in OsmAnd. Returns null if refused or unbound.
     */
    Bundle getAppInfo() {
        IBinder r = remote;
        if (r == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(API);
            r.transact(TX_GET_APP_INFO, data, reply, 0);
            reply.readException();
            if (reply.readInt() == 0) return null;
            Bundle b = reply.readBundle(OsmAndLink.class.getClassLoader());
            if (b != null) b.size(); // unparcel while the reply is valid
            return b;
        } catch (RemoteException e) {
            return null;
        } catch (RuntimeException e) {
            return null; // e.g. an unknown parcelable inside the bundle
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    String packageName() {
        return boundPackage;
    }

    void start() {
        running = true;
        bind();
    }

    void stop() {
        running = false;
        handler.removeCallbacks(retry);
        if (remote != null) {
            unregister();
            try {
                context.unbindService(this);
            } catch (Exception ignored) {
                // already unbound
            }
        }
        remote = null;
    }

    /** Installed OsmAnd package, preferring OsmAnd+; null if none. */
    String installedPackage() {
        PackageManager pm = context.getPackageManager();
        for (String p : PACKAGES) {
            try {
                pm.getPackageInfo(p, 0);
                return p;
            } catch (PackageManager.NameNotFoundException ignored) {
                // try the next one
            }
        }
        return null;
    }

    private void bind() {
        String pkg = installedPackage();
        if (pkg == null) {
            setState(STATE_NONE);
            handler.postDelayed(retry, 10000);
            return;
        }
        Intent intent = new Intent(SERVICE_ACTION);
        intent.setPackage(pkg);
        boolean ok;
        try {
            ok = context.bindService(intent, this, Context.BIND_AUTO_CREATE);
        } catch (SecurityException e) {
            ok = false;
        }
        if (ok) {
            boundPackage = pkg;
            setState(STATE_WAIT);
        } else {
            setState(STATE_NONE);
            handler.postDelayed(retry, 10000);
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        remote = service;
        register();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        remote = null;
        navCallbackId = -1;
        voiceCallbackId = -1;
        setState(STATE_WAIT);
        if (running) handler.postDelayed(retry, 3000);
    }

    @Override
    public void onBindingDied(ComponentName name) {
        try {
            context.unbindService(this);
        } catch (Exception ignored) {
            // nothing to undo
        }
        onServiceDisconnected(name);
    }

    private void register() {
        handler.removeCallbacks(retry);
        if (remote == null) return;
        if (navCallbackId < 0) navCallbackId = registerCall(TX_REGISTER_NAV, -1, true);
        if (voiceCallbackId < 0) voiceCallbackId = registerCall(TX_REGISTER_VOICE, -1, true);
        if (navCallbackId >= 0) {
            setState(STATE_OK);
        } else {
            setState(STATE_OFF);
            handler.postDelayed(retry, 5000);
        }
    }

    private void unregister() {
        if (navCallbackId >= 0) registerCall(TX_REGISTER_NAV, navCallbackId, false);
        if (voiceCallbackId >= 0) registerCall(TX_REGISTER_VOICE, voiceCallbackId, false);
        navCallbackId = -1;
        voiceCallbackId = -1;
    }

    /** registerForNavigationUpdates / registerForVoiceRouterMessages; returns the callback id or -1. */
    private long registerCall(int code, long callbackId, boolean subscribe) {
        Bundle params = new Bundle();
        params.putLong("callbackId", callbackId);
        params.putBoolean("subscribeToUpdates", subscribe);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(API);
            writeParams(data, params);
            data.writeStrongBinder(callback);
            remote.transact(code, data, reply, 0);
            reply.readException();
            return reply.readLong();
        } catch (RemoteException e) {
            return -1;
        } catch (RuntimeException e) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Starts a route to a free-text address. OsmAnd needs its map screen open for this,
     * so the caller should bring OsmAnd to the front first.
     */
    boolean navigateSearch(String query, String profile, double lat, double lon) {
        if (remote == null) return false;
        Bundle params = new Bundle();
        params.putString("startName", null);
        params.putDouble("startLat", 0);
        params.putDouble("startLon", 0);
        params.putString("searchQuery", query);
        params.putString("profile", profile);
        params.putBoolean("force", true);
        params.putDouble("searchLat", lat);
        params.putDouble("searchLon", lon);
        params.putBoolean("needLocationPermission", false);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(API);
            writeParams(data, params);
            remote.transact(TX_NAVIGATE_SEARCH, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException e) {
            return false;
        } catch (RuntimeException e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Starts a route to coordinates (NavigateParams). Needs the OsmAnd map screen alive. */
    boolean navigate(String destName, double destLat, double destLon, String profile) {
        if (remote == null) return false;
        Bundle params = new Bundle();
        params.putString("startName", null);
        params.putDouble("startLat", 0);
        params.putDouble("startLon", 0);
        params.putString("destName", destName);
        params.putDouble("destLat", destLat);
        params.putDouble("destLon", destLon);
        params.putString("profile", profile);
        params.putBoolean("force", true);
        params.putBoolean("needLocationPermission", false);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(API);
            writeParams(data, params);
            remote.transact(TX_NAVIGATE, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException e) {
            return false;
        } catch (RuntimeException e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Makes OsmAnd follow the given GPX track (our route line), so phone and glasses show the
     * same path. OsmAnd saves it under tracks/import/ with this name (or a numbered variant).
     */
    boolean navigateGpx(String gpx, String fileName) {
        Bundle params = new Bundle();
        params.putString("data", gpx);
        params.putParcelable("uri", null);
        params.putBoolean("force", true);
        params.putBoolean("needLocationPermission", false);
        params.putBoolean("passWholeRoute", true);
        params.putBoolean("snapToRoad", false);
        params.putString("snapToRoadMode", null);
        params.putInt("snapToRoadThreshold", 0);
        params.putString("fileName", fileName);
        return call(TX_NAVIGATE_GPX, params);
    }

    /**
     * Gives OsmAnd a position (SetLocationParams); OsmAnd ignores its own GPS for holdMs.
     * Used for a trip from another start ("от … до …") and its run along the route.
     */
    boolean setLocation(double lat, double lon, float speed, float bearing, long holdMs) {
        Bundle params = new Bundle();
        params.putParcelable("location", new net.osmand.aidlapi.map.ALocation(lat, lon,
                System.currentTimeMillis(), speed, bearing, 5f));
        params.putLong("timeToNotUseOtherGPS", holdMs);
        return call(TX_SET_LOCATION, params);
    }

    /** Ends OsmAnd's current navigation (StopNavigationParams has no fields). */
    boolean stopNavigation() {
        return call(TX_STOP_NAVIGATION, new Bundle());
    }

    /** Deletes a GPX file that an earlier navigateGpx saved. */
    boolean removeGpx(String fileName) {
        return removeGpx(fileName, "import/" + fileName);
    }

    /**
     * Takes a shown track off OsmAnd's map by its file name (HideGpxParams). Needed because
     * removeGpx deletes only files OsmAnd marked as API-imported, and its importGpx often
     * fails to mark them (it checks for the file after creating it).
     */
    boolean hideGpx(String fileName) {
        Bundle params = new Bundle();
        params.putString("fileName", fileName);
        return call(TX_HIDE_GPX, params);
    }

    /** Deletes a track by its path under OsmAnd's tracks/ folder (group «Tracks: edit»). */
    boolean removeGpx(String fileName, String relativePath) {
        Bundle params = new Bundle();
        params.putString("fileName", fileName);
        // OsmAnd takes relativePath as the path under tracks/ ("import" alone is the folder)
        params.putString("relativePath", relativePath);
        return call(TX_REMOVE_GPX, params);
    }

    /**
     * Saves a GPX under tracks/{destinationPath} and shows it on OsmAnd's map, with no
     * navigation and no change of position (ImportGpxParams; group «Tracks: edit», off by
     * default in OsmAnd's connected-app settings).
     */
    boolean importGpx(String gpx, String destinationPath, String color) {
        Bundle params = new Bundle();
        params.putString("gpxAbsolutePath", null);
        params.putParcelable("gpxUri", null);
        params.putString("sourceRawData", gpx);
        params.putString("destinationPath", destinationPath);
        params.putString("color", color);
        params.putBoolean("show", true);
        return call(TX_IMPORT_GPX, params);
    }

    /** Moves OsmAnd's map to a point (group «Map», on by default). */
    boolean setMapLocation(double lat, double lon, int zoom) {
        Bundle params = new Bundle();
        params.putDouble("latitude", lat);
        params.putDouble("longitude", lon);
        params.putInt("zoom", zoom);
        params.putFloat("rotation", 0f);
        params.putBoolean("animated", false);
        return call(TX_SET_MAP_LOCATION, params);
    }

    private boolean call(int code, Bundle params) {
        IBinder r = remote;
        if (r == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(API);
            writeParams(data, params);
            r.transact(code, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException e) {
            return false;
        } catch (RuntimeException e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Reads an OsmAnd setting as text, e.g. "application_mode" = the active profile key
     * (pedestrian, car, bicycle, default…). Null if refused or unknown.
     */
    String getPreference(String prefId) {
        IBinder r = remote;
        if (r == null) return null;
        Bundle params = new Bundle();
        params.putString("preferenceId", prefId);
        params.putString("appModeKey", null);
        params.putString("value", null);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(API);
            writeParams(data, params);
            r.transact(TX_GET_PREFERENCE, data, reply, 0);
            reply.readException();
            boolean ok = reply.readInt() != 0;
            if (!ok || reply.readInt() == 0) return null; // "inout": the params come back
            Bundle out = reply.readBundle(getClass().getClassLoader());
            return out == null ? null : out.getString("value");
        } catch (RemoteException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Same layout as AIDL "in" parcelables: non-null marker, then AidlParams.writeToParcel = one Bundle. */
    private static void writeParams(Parcel data, Bundle params) {
        data.writeInt(1);
        data.writeBundle(params);
    }

    private void setState(String s) {
        if (s.equals(state)) return;
        state = s;
        listener.onOsmAndState(s);
    }

    /** Hand-written IOsmAndAidlCallback stub: only the two navigation callbacks matter. */
    private final class CallbackBinder extends Binder {
        CallbackBinder() {
            attachInterface(null, CALLBACK);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(CALLBACK);
                return true;
            }
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            try {
                data.enforceInterface(CALLBACK);
                if (code == CB_UPDATE_NAVIGATION_INFO) {
                    final Bundle info = readParams(data);
                    if (info != null) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                listener.onDirection(info);
                            }
                        });
                    }
                } else if (code == CB_ON_VOICE_ROUTER_NOTIFY) {
                    Bundle b = readParams(data);
                    if (b != null) {
                        final ArrayList<String> cmds = b.getStringArrayList("cmds");
                        final ArrayList<String> played = b.getStringArrayList("played");
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                listener.onVoice(cmds == null ? new ArrayList<String>() : cmds,
                                        played == null ? new ArrayList<String>() : played);
                            }
                        });
                    }
                }
            } catch (RuntimeException ignored) {
                // a malformed callback must not break OsmAnd's side
            }
            if (reply != null) reply.writeNoException();
            return true;
        }

        private Bundle readParams(Parcel data) {
            if (data.readInt() == 0) return null;
            Bundle b = data.readBundle(OsmAndLink.class.getClassLoader());
            if (b != null) b.size(); // unparcel now, while the parcel is valid
            return b;
        }
    }
}
