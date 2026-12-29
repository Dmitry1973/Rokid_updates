package kz.rokid.navbridge;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Starts the bridge by itself after a reboot or app update, and when a non-phone Bluetooth
 * device (the glasses) connects. Android allows a foreground service start from the
 * background here after boot, or when the app is exempt from battery optimisation; otherwise
 * the start is refused and the user opens the app once.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        android.util.Log.i("NavBridge", "start request: " + (intent == null ? null : intent.getAction())
                + (BridgeService.running ? " (already running)" : ""));
        if (intent == null || BridgeService.running) return;
        if (!context.getSharedPreferences(BridgeService.PREFS, Context.MODE_PRIVATE)
                .getBoolean(BridgeService.PREF_AUTOSTART, true)) {
            return;
        }
        String a = intent.getAction();
        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)) {
            BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            try {
                String name = d == null ? null : d.getName();
                boolean glassesName = name != null
                        && (name.toLowerCase().contains("glasses") || name.toLowerCase().contains("rokid"));
                BluetoothClass c = d == null || glassesName ? null : d.getBluetoothClass();
                // ignore headsets and cars: start only for wearables / uncategorised devices
                if (c != null && (c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO
                        || c.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE)) {
                    return;
                }
            } catch (SecurityException ignored) {
                // no permission to read the class: start anyway
            }
        }
        if (start(context, a)) return;
        // refused right after an update now and then (12-28: 0.6.15 came up only when the screen
        // was opened): one more try a few seconds later, inside this broadcast's time
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        final String why = a;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!BridgeService.running) start(app, why + " (retry)");
                } finally {
                    pr.finish();
                }
            }
        }, 4000);
    }

    private static boolean start(Context context, String a) {
        try {
            context.startForegroundService(new Intent(context, BridgeService.class));
            android.util.Log.i("NavBridge", "bridge service started by " + a);
            return true;
        } catch (RuntimeException e) {
            // ForegroundServiceStartNotAllowedException (API 31+): background start refused
            android.util.Log.w("NavBridge", "bridge start refused after " + a + ": " + e);
            return false;
        }
    }
}
