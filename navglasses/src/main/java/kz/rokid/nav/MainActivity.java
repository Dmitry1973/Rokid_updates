package kz.rokid.nav;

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
 * (Пешком / Авто / Закрыть), wheel turns move in the menu, Back closes the menu.
 * Double tap is never used: on Rokid it is the system exit.
 */
public class MainActivity extends Activity implements PhoneLink.Listener {

    private static final int ITEM_MODE = 0;
    private static final int ITEM_MAP = 1;
    private static final int ITEM_STREETS = 2;
    private static final int ITEM_NUMBERS = 3;
    private static final int ITEM_EXIT = 4;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private NavView view;
    private PhoneLink link;
    private SharedPreferences prefs;
    private MediaSession mediaSession;
    private long lastMenuMove;
    private long swallowEnterUntil;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("nav", MODE_PRIVATE);
        view = new NavView(this);
        view.mode = prefs.getInt("mode", NavView.MODE_WALK);
        view.mapView = prefs.getInt("mapView", MapRenderer.VIEW_TOP);
        view.streetNames = prefs.getBoolean("streetNames", true);
        view.houseNumbers = prefs.getBoolean("houseNumbers", true);
        view.zoomWalk = prefs.getInt("zoomWalk", MapRenderer.DEFAULT_ZOOM_WALK);
        view.zoomDrive = prefs.getInt("zoomDrive", MapRenderer.DEFAULT_ZOOM_DRIVE);
        rebuildMenu();
        setContentView(view);
        link = new PhoneLink(this);
        link.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        claimMediaButtons();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mediaSession != null) mediaSession.setActive(false);
    }

    @Override
    protected void onDestroy() {
        link.stop();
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
        if (!NavMessage.TYPE_NAV.equals(m.type())) return;
        handler.post(new Runnable() {
            @Override
            public void run() {
                view.last = m;
                view.lastAt = System.currentTimeMillis();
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
                if (!connected) view.last = null;
                view.invalidate();
            }
        });
    }

    // ---- input ----------------------------------------------------------------------------

    private void rebuildMenu() {
        view.menuItems.clear();
        view.menuItems.add("Режим: " + (view.mode == NavView.MODE_DRIVE ? "авто" : "пешком"));
        String map = view.mapView == MapRenderer.VIEW_TOP ? "сверху"
                : view.mapView == MapRenderer.VIEW_FORWARD ? "вперёд" : "выкл";
        view.menuItems.add("Карта: " + map);
        view.menuItems.add("Улицы: " + (view.streetNames ? "вкл" : "выкл"));
        view.menuItems.add("Номера домов: " + (view.houseNumbers ? "вкл" : "выкл"));
        view.menuItems.add("Закрыть навигацию");
    }

    /** OK opens the menu; in the menu it changes the selected setting (the menu stays open). */
    private void onOk() {
        long now = System.currentTimeMillis();
        if (!view.menuOpen) {
            view.menuOpen = true;
            view.menuIndex = 0;
            lastMenuMove = now;
            view.invalidate();
            return;
        }
        SharedPreferences.Editor e = prefs.edit();
        switch (view.menuIndex) {
            case ITEM_MODE:
                view.mode = view.mode == NavView.MODE_DRIVE ? NavView.MODE_WALK : NavView.MODE_DRIVE;
                e.putInt("mode", view.mode);
                sendMode();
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
                finish();
                return;
        }
        e.apply();
        rebuildMenu();
        view.invalidate();
    }

    private void sendMode() {
        link.send(new NavMessage(NavMessage.TYPE_MODE)
                .put(NavKeys.MODE, view.mode == NavView.MODE_DRIVE ? "drive" : "walk"));
    }

    private void onWheel(int dir) {
        long now = System.currentTimeMillis();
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
                return true; // precedes every temple/ring gesture; ignore
            case KeyEvent.KEYCODE_BACK:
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
