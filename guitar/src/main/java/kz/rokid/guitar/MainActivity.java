package kz.rokid.guitar;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.WindowManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * "Guitar Muster" for Rokid Glasses: tuner, chords, strumming, tabs and transcription by ear.
 *
 * Input as in the camera (docs/HANDOFF.md): wheel press or temple tap = action, right ring button =
 * menu, wheel turn or swipe = change, Back = back. The temple has only a tap and a swipe:
 * there the controls are in the bottom row (ControlScreen), the menu among them.
 *
 * No lambdas on purpose: the project must also build with plain javac + dx.
 */
public class MainActivity extends Activity {
    private static final int REQ_MIC = 1;

    final Handler handler = new Handler(Looper.getMainLooper());
    final Ear ear = new Ear();
    final Player player = new Player();
    SharedPreferences prefs;
    Store store;
    Tuning tuning;
    double a4;
    boolean lefty;
    boolean recordPlayback;
    int recordRange;

    private final List<Screen> stack = new ArrayList<Screen>();
    private GuitarView view;
    private MediaSession mediaSession;
    boolean ringLast; // the last key came from the ring
    private boolean resumed, micAsked;
    private String flash;
    private long flashUntil;
    private long lastTurn, lastPress, enterOffUntil;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("guitar", MODE_PRIVATE);
        Lang.english = prefs.getBoolean("english", false); // Russian by default
        tuning = Tuning.decode(prefs.getString("tuning", Tuning.STANDARD.encode()));
        a4 = prefs.getInt("a4", 440);
        lefty = prefs.getBoolean("lefty", false);
        recordPlayback = prefs.getBoolean("recordPlayback", false);
        recordRange = Math.max(0, Math.min(3, prefs.getInt("recordRange", 0)));
        ear.a4 = player.a4 = a4;
        store = new Store(new File(getFilesDir(), "tabs"));
        view = new GuitarView(this, this);
        setContentView(view);
        stack.add(new Menus.Home(this));
        top().enter();
    }

    void save() {
        ear.a4 = player.a4 = a4;
        prefs.edit().putString("tuning", tuning.encode()).putInt("a4", (int) Math.round(a4)).putBoolean("lefty", lefty)
                .putBoolean("recordPlayback", recordPlayback).putInt("recordRange", recordRange)
                .putBoolean("english", Lang.english).apply();
    }

    // ---- screens ---------------------------------------------------------------------------

    Screen top() {
        return stack.isEmpty() ? null : stack.get(stack.size() - 1);
    }

    void push(Screen s) {
        top().leave();
        stack.add(s);
        s.enter();
        view.invalidate();
    }

    void pop() {
        Screen s = stack.remove(stack.size() - 1);
        s.leave();
        s.closed();
        if (stack.isEmpty()) {
            stack.add(s); // still drawn while the activity closes
            finish();
            return;
        }
        top().enter();
        view.invalidate();
    }

    void replace(Screen s) {
        Screen old = stack.remove(stack.size() - 1);
        old.leave();
        old.closed();
        stack.add(s);
        s.enter();
        view.invalidate();
    }

    void chooseTuning() {
        push(new Menus.Tunings(this, tuning, new Menus.OnTuning() {
            @Override public void chosen(Tuning t) {
                tuning = t;
                save();
                if (top() instanceof MenuScreen) ((MenuScreen) top()).refresh();
            }
        }));
    }

    void flash(String s) {
        flash = s;
        flashUntil = SystemClock.elapsedRealtime() + 2000;
        view.invalidate();
    }

    String flashText() {
        if (flash != null && SystemClock.elapsedRealtime() > flashUntil) flash = null;
        return flash;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            view.invalidate();
            handler.postDelayed(this, top().moving() ? 33 : 250);
        }
    };

    // ---- microphone ------------------------------------------------------------------------

    void listen(Ear.Listener l) {
        ear.listener = l;
        if (!resumed) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ear.start();
        } else if (!micAsked) {
            micAsked = true;
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            ear.error = Lang.t("Нет доступа к микрофону", "No microphone access");
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        // the screen's enter() runs in onResume and starts the microphone if it was allowed
        if (r.length > 0 && r[0] != PackageManager.PERMISSION_GRANTED) ear.error = Lang.t("Нет доступа к микрофону", "No microphone access");
    }

    /** One line about the microphone: an error, or its level. */
    void earState(Ui u, float y) {
        if (ear.error != null) u.text(ear.error, 240, y, 25, 2, Ui.CENTER);
        else if (!ear.working) u.text(Lang.t("включаю микрофон…", "starting the microphone…"), 240, y, 22, 1, Ui.CENTER);
        else u.level(ear.level, y - 6);
    }

    // ---- life cycle ------------------------------------------------------------------------

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        claimMediaButtons();
        top().enter();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        top().leave();
        super.onPause();
    }

    @Override protected void onStop() {
        super.onStop();
        // not in onPause: under the permission dialog the wheel press would reach the phone's player
        if (mediaSession != null) mediaSession.setActive(false);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        ear.stop();
        player.stop();
        if (mediaSession != null) mediaSession.release();
        mediaSession = null;
        super.onDestroy();
    }

    // ---- keys ------------------------------------------------------------------------------

    private final Runnable rightButton = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            top().menu();
            view.invalidate();
        }
    };

    private boolean isRing(KeyEvent e) {
        InputDevice d = e.getDevice();
        String n = d == null ? null : d.getName();
        return n != null && n.toUpperCase(java.util.Locale.ROOT).contains("RGR");
    }

    private void press() {
        long now = SystemClock.elapsedRealtime();
        if (!resumed || now - lastPress < 350) return;
        lastPress = now;
        if (ringLast) top().ok();
        else top().templeTap();
        view.invalidate();
    }

    private void wheelPress() {
        ringLast = true;
        handler.removeCallbacks(rightButton);
        enterOffUntil = SystemClock.elapsedRealtime() + 450; // PLAY_PAUSE brings an ENTER with it
        press();
    }

    private void turn(int dir) {
        long now = SystemClock.elapsedRealtime();
        // one wheel click or swipe = two keys (RIGHT + DOWN): count it once
        if (now - lastTurn < 110) return;
        lastTurn = now;
        if (ringLast) top().wheel(dir);
        else top().templeTurn(dir);
        view.invalidate();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code != KeyEvent.KEYCODE_NOTIFICATION && e.getRepeatCount() == 0) {
            android.util.Log.i("GuitarKeys", code + (isRing(e) ? " ring" : ""));
        }
        boolean first = e.getRepeatCount() == 0;
        // the ENTER right after PLAY_PAUSE belongs to the ring whatever its device says
        if (code != KeyEvent.KEYCODE_NOTIFICATION && SystemClock.elapsedRealtime() >= enterOffUntil) ringLast = isRing(e) || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                turn(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP:
                turn(-1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (first) wheelPress();
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (!first || SystemClock.elapsedRealtime() < enterOffUntil) return true;
                if (isRing(e)) {
                    // a bare ENTER = right button; wait a little in case PLAY_PAUSE comes second
                    handler.removeCallbacks(rightButton);
                    handler.postDelayed(rightButton, 180);
                } else {
                    press();
                }
                return true;
            case KeyEvent.KEYCODE_MENU: // for tests over adb: no ring there
                if (first) rightButton.run();
                return true;
            case KeyEvent.KEYCODE_NOTIFICATION:
                return true; // comes before every gesture
            case KeyEvent.KEYCODE_BACK:
                if (first) {
                    if (!top().back()) pop();
                    view.invalidate();
                }
                return true;
            default:
                return super.onKeyDown(code, e);
        }
    }

    /** Keeps the wheel press away from the phone's player. */
    private void claimMediaButtons() {
        try {
            if (mediaSession == null) {
                mediaSession = new MediaSession(this, "GuitarButtons");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override public boolean onMediaButtonEvent(Intent i) {
                        KeyEvent k = i == null ? null : (KeyEvent) i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                        if (k != null && k.getAction() == KeyEvent.ACTION_DOWN && k.getRepeatCount() == 0
                                && k.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) wheelPress();
                        return true;
                    }
                }, handler);
            }
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE)
                    .setState(PlaybackState.STATE_PLAYING, 0L, 0f).build());
            mediaSession.setActive(true);
        } catch (RuntimeException ignored) {
            // the keys still work, only the phone's player may react
        }
    }
}
