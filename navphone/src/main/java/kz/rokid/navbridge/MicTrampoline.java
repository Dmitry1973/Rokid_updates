package kz.rokid.navbridge;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Invisible one-frame activity. Android lets a foreground service use the microphone only if
 * it entered the foreground while the app was visible. When the bridge started by itself
 * (boot, app update, glasses connect) it opens this for a moment (allowed by «Поверх других
 * приложений»), re-enters the foreground with the microphone type and closes again, so the
 * user never has to open the bridge by hand.
 */
public class MicTrampoline extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (android.os.Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
        try {
            startForegroundService(new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_FOREGROUND));
        } catch (RuntimeException ignored) {
            // the service reports what is missing
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
