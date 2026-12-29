package io.github.ksuzukigh.rokidzoomincamera;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * ZOOM Камера RU. All on-screen text (zoom, hints, status, menu, help) lives in
 * the upper part of the HUD and does not move with the picture, because the
 * bottom edge of the RV101 display is hard to read.
 *
 * No lambdas on purpose: the project must also build with plain javac + dx.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "RokidZoomRu";
    private static final int CAMERA_PERMISSION = 7;
    private static final int AUDIO_PERMISSION = 8;
    private static final long TOUCH_BUTTON_SUPPRESSION_MS = 1200L;
    private static final long RECONNECT_DELAY_MS = 2000L;
    private static final long BUTTON_CONFLICT_WINDOW_MS = 4000L;
    private static final long STATUS_VISIBLE_MS = 4000L;
    private static final float ZOOM_MAX = 4f;
    private static final int ACT_SETTINGS = 0, ACT_VIDEO = 1, ACT_HELP = 2, ACT_LANGUAGE = 3, ACT_EXIT = 4, ACT_CANCEL = 5;
    private static final int ACT_COUNT = 6;
    private static final String BUTTON_DOWN = "com.android.action.ACTION_SPRITE_BUTTON_DOWN";
    private static final String BUTTON_UP = "com.android.action.ACTION_SPRITE_BUTTON_UP";
    private static final String BUTTON_LONG = "com.android.action.ACTION_SPRITE_BUTTON_LONG_PRESS";
    private static final String BUTTON_VERY_LONG = "com.android.action.ACTION_SPRITE_BUTTON_VERY_VERY_LONG_PRESS";
    private static final String PREFS = "settings";
    private static final String PREF_HELP_SEEN = "help_seen_v21";
    private static final String PHOTO_FILE_PREFIX = "RokidZoomRu_";
    private static final int GREEN = Color.rgb(140, 255, 140);
    private static final int DIM_GREEN = Color.rgb(90, 190, 90);
    private static final Comparator<Size> BY_AREA = new Comparator<Size>() {
        @Override public int compare(Size a, Size b) {
            return Long.compare((long) a.getWidth() * a.getHeight(), (long) b.getWidth() * b.getHeight());
        }
    };

    static final String HELP_RU =
            "КОЛЬЦО (как мышь)\n" +
            "Нажать колесо — фото / ОК\n" +
            "Крутить колесо — зум / выбор\n" +
            "  (щелчок = 0.1×, зум перетекает плавно)\n" +
            "Правая кнопка — меню и настройки,\n  в меню — назад\n" +
            "Запись: колесо — стоп, крутить — зум\n" +
            "Без кольца: тап по дужке — фото / ОК,\n  свайп — зум, «Назад» — меню\n" +
            "Рамка = что попадёт в кадр, с зумом\n  уменьшается. Подогнать: «Масштаб\n  рамки»; картинка: «Вид на экране»\n" +
            "«Назад» в меню — выйти из приложения\n" +
            "НАСТРОЙКИ\n" +
            "Нажать колесо — следующий пункт\n" +
            "Крутить колесо — изменить\n" +
            "Правая кнопка — сохранить и выйти\n" +
            "Левую кнопку кольца и кнопку\n" +
            "на очках не жать: их забирает\n" +
            "системная камера.\n" +
            "Колесо или правая кнопка — закрыть";

    static final String HELP_EN =
            "RING (works like a mouse)\n" +
            "Press the wheel: photo / OK\n" +
            "Turn the wheel: zoom / select\n" +
            "  (one click = 0.1×, zoom glides)\n" +
            "Right button: menu and settings,\n  back inside menus\n" +
            "Recording: wheel = stop, turn = zoom\n" +
            "No ring: temple tap = photo / OK,\n  swipe = zoom, Back = menu\n" +
            "Frame = what gets into the shot, it\n  shrinks with zoom. Adjust: Frame\n  scale; camera picture: Screen view\n" +
            "Back inside the menu: exit the app\n" +
            "SETTINGS\n" +
            "Press the wheel: next item\n" +
            "Turn the wheel: change\n" +
            "Right button: save and exit\n" +
            "Do not press the left ring button\n" +
            "or the button on the glasses: the\n" +
            "system camera takes them.\n" +
            "Wheel or right button: close";

    private final Handler mainHandler = new Handler();
    private final CaptureOptions options = new CaptureOptions();
    private FrameLayout root;
    private FrameLayout stage;
    private TextureView preview;
    private FrameOverlayView overlay;
    private TextView zoomLabel;
    private TextView zoomBar;
    private TextView photoInfo;
    private TextView zoomFlash;
    private TextView hintLabel;
    private TextView statusLabel;
    private TextView menuPanel;
    private TextView helpPanel;
    private TextView recordingIndicator;
    private TextView batteryLabel;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraManager cameraManager;
    private String cameraId;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private CaptureRequest.Builder repeatingBuilder;
    private ImageReader imageReader;
    private Size previewSize;
    private Size photoSize;
    private Rect sensorRect;
    private float maximumZoom = 1f;
    private int sensorOrientation;
    private boolean videoStabilizationSupported;
    private final List<Integer> fixedFpsRanges = new ArrayList<>();
    private float zoom = 1f;
    private boolean opening;
    private boolean resumed;
    private volatile boolean takingPhoto;
    private float photoZoom = 1f;
    private float photoAspect = 4f / 3f;
    private int photoMaxSide;
    private int photoQuality = 95;
    private boolean recording;
    private int recordingFps = 30;
    private long suppressEnterUntil;
    private int[] recordingSize;
    private volatile String lastFileInfo;
    private boolean recorderStarted;
    private boolean stopVideoRequested;
    private boolean stopVideoScheduled;
    /**
     * The preview session that includes the photo ImageReader surface; null while a
     * recording session (preview + recorder only) is current or being replaced.
     * A still capture is only sent to this session: sending it to the recording
     * session crashed with "CaptureRequest contains unconfigured Input/Output Surface"
     * when OK was pressed while a stopped video was still being saved.
     */
    private volatile CameraCaptureSession photoSession;
    private boolean videoStartPending;
    /** Renders the camera into the recorder in the chosen shape; null for native video. */
    private VideoGlRenderer videoRenderer;
    private boolean recordingViaGl;
    private boolean forceNativeVideoOnce;
    private boolean buttonReceiverRegistered;
    private boolean batteryReceiverRegistered;
    private boolean availabilityRegistered;
    private boolean userLeaving;
    private boolean settingsOpen;
    private boolean helpOpen;
    private boolean actionsOpen;
    private int actionItem;
    private final InputArbiter arbiter = new InputArbiter();
    private boolean helpFromMenu;
    private int batteryPercent = -1;
    private boolean batteryCharging;
    private int settingsItem;
    private long videoStartedAt;
    private boolean longPressHandled;
    private long buttonDownAt;
    private long lastPhysicalButtonAt = -1L;
    private float touchDownX;
    private float touchDownY;
    private long touchDownAt;
    private boolean touchMoved;
    private boolean touchLongFired;
    private long lastTouchEventAt = -1L;
    private long lastTouchUpAt = -1L;
    private MediaRecorder recorder;
    private Uri pendingVideo;
    private ParcelFileDescriptor videoFile;
    private PowerManager.WakeLock recordingWakeLock;
    private PowerManager.WakeLock displayWakeLock;

    private final Runnable hideStatus = new Runnable() {
        @Override public void run() {
            if (!recording && statusLabel != null) statusLabel.setVisibility(View.GONE);
        }
    };
    private final Runnable hideZoomFlash = new Runnable() {
        @Override public void run() {
            if (zoomFlash != null) zoomFlash.setVisibility(View.GONE);
        }
    };
    private final Runnable finishVideo = new Runnable() {
        @Override public void run() { finishVideoNow(); }
    };
    private final Runnable wakeDisplay = new Runnable() {
        @Override public void run() { wakeDisplayForRecording(); }
    };
    private final Runnable createPreview = new Runnable() {
        @Override public void run() { createPreviewSession(); }
    };
    private final Runnable layoutPreview = new Runnable() {
        @Override public void run() { configurePreviewLayout(); }
    };
    private final Runnable refreshOverlay = new Runnable() {
        @Override public void run() { updateOverlay(); }
    };
    private final Runnable touchLongPress = new Runnable() {
        @Override public void run() {
            touchLongFired = true;
            onTouchLongPress();
        }
    };
    private final Runnable reconnect = new Runnable() {
        @Override public void run() {
            if (!resumed || camera != null) return;
            if (!opening) openCamera();
            mainHandler.postDelayed(this, RECONNECT_DELAY_MS);
        }
    };
    private final Runnable updateRecordingClock = new Runnable() {
        @Override public void run() {
            if (!recording || !recorderStarted || recordingIndicator == null) return;
            long seconds = Math.max(0L, (SystemClock.elapsedRealtime() - videoStartedAt) / 1000L);
            recordingIndicator.setText(RecordingDisplay.label(seconds));
            updatePhotoInfo();
            mainHandler.postDelayed(this, 1000L);
        }
    };
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (!resumed && !recording) return;
            sendSafetyAction(ButtonSafetyService.ACTION_HEARTBEAT);
            mainHandler.postDelayed(this, 2000L);
        }
    };

    private final CameraManager.AvailabilityCallback availabilityCallback =
            new CameraManager.AvailabilityCallback() {
                @Override public void onCameraAvailable(String id) {
                    if (id.equals(cameraId) && camera == null && resumed && !opening) {
                        Log.i(TAG, "Camera became available again; reopening");
                        openCamera();
                    }
                }
            };

    private final BroadcastReceiver buttonReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            long eventAt = SystemClock.elapsedRealtime();
            if (TouchButtonGuard.shouldIgnore(lastTouchEventAt, eventAt, TOUCH_BUTTON_SUPPRESSION_MS)) {
                Log.d(TAG, "Ignoring touch-derived button action=" + action);
                return;
            }
            lastPhysicalButtonAt = eventAt;
            if (BUTTON_DOWN.equals(action)) {
                buttonDownAt = eventAt;
                longPressHandled = false;
            } else if (BUTTON_LONG.equals(action) || BUTTON_VERY_LONG.equals(action)) {
                if (!longPressHandled) {
                    longPressHandled = true;
                    onTouchLongPress();
                }
            } else if (BUTTON_UP.equals(action)) {
                if (!longPressHandled && eventAt - buttonDownAt < 900L) onTap();
            }
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            batteryPercent = BatteryDisplay.percentage(level, scale);
            batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL;
            if (batteryLabel != null) {
                batteryLabel.setText(BatteryDisplay.label(batteryPercent, batteryCharging));
            }
        }
    };

    private final TextureView.SurfaceTextureListener surfaceListener = new TextureView.SurfaceTextureListener() {
        @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
            configurePreviewLayout();
            if (camera == null) openCamera();
            else if (!recording && cameraHandler != null) cameraHandler.post(createPreview);
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            configurePreviewLayout();
        }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
    };

    // ---------------------------------------------------------------- lifecycle

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        CrashLog.install(getApplicationContext());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        PowerManager power = getSystemService(PowerManager.class);
        recordingWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RokidZoomRu:recording");
        recordingWakeLock.setReferenceCounted(false);
        displayWakeLock = power.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP |
                        PowerManager.ON_AFTER_RELEASE, "RokidZoomRu:keep-recording-visible");
        displayWakeLock.setReferenceCounted(false);
        cameraManager = getSystemService(CameraManager.class);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        // 2.6: formats now carry orientation (16:9 vs 9:16); old indexes meant other formats.
        // 2.10: "full frame" removed (it equals 3:4 portrait); indexes shifted, so a new key.
        options.selectPhotoAspect(prefs.getInt("photo_aspect3", 0));
        options.selectZoomStep(prefs.getInt("zoom_step", 0));
        options.selectVideoAspect(prefs.getInt("video_aspect", 1));
        options.frameOnly = prefs.getBoolean("frame_only", true);
        options.selectFrameScale(prefs.getInt("frame_scale", CaptureOptions.FRAME_SCALE_DEFAULT_INDEX));
        options.selectPhotoSize(prefs.getInt("photo_size", 0));
        options.selectJpegQuality(prefs.getInt("jpeg_quality", CaptureOptions.JPEG_QUALITY_DEFAULT_INDEX));
        options.tapShutter = prefs.getBoolean("tap_shutter", true);
        options.swipeReversed = prefs.getBoolean("swipe_reversed", false);
        // 2.6: default picture is smaller and lifted so its bottom edge stays readable.
        options.selectPreview(prefs.getInt("preview_size2", CaptureOptions.PREVIEW_SIZE_DEFAULT_INDEX),
                prefs.getInt("preview_shift2", CaptureOptions.PREVIEW_SHIFT_DEFAULT_INDEX));
        Lang.english = prefs.getBoolean("english", false); // Russian by default
        buildScreen();
        if (!prefs.getBoolean(PREF_HELP_SEEN, false)) {
            prefs.edit().putBoolean(PREF_HELP_SEEN, true).apply();
            openHelp(false);
        }
    }

    private TextView hudText(float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setTextColor(color);
        view.setTextSize(sizeSp);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        view.setShadowLayer(6f, 0f, 2f, Color.BLACK);
        return view;
    }

    private static GradientDrawable box(int alpha, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(Color.argb(alpha, 0, 0, 0));
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private void buildScreen() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent event) {
                return handleTouch(event);
            }
        });
        // The picture lives in "stage", which can be shrunk and moved up/down
        // so it sits where it is comfortable to look through the glasses.
        stage = new FrameLayout(this);
        stage.setClipChildren(true);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                applyStagePlacement();
            }
        });
        preview = new TextureView(this);
        preview.setSurfaceTextureListener(surfaceListener);
        stage.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        overlay = new FrameOverlayView(this);
        stage.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        // ---- HUD text: fixed to the top of the display, does not move with the picture.
        // Big bright text makes faint mirrored "ghosts" in the glasses' optics,
        // so the zoom readout is smaller and dimmer than before.
        zoomLabel = hudText(22, DIM_GREEN, true);
        zoomLabel.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        FrameLayout.LayoutParams zoomParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        zoomParams.leftMargin = dp(10);
        zoomParams.topMargin = dp(2);
        root.addView(zoomLabel, zoomParams);

        // Under the zoom: video info (format, resolution, fps; REC + size while recording).
        zoomBar = hudText(11, DIM_GREEN, true);
        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        barParams.leftMargin = dp(12);
        barParams.topMargin = dp(34);
        root.addView(zoomBar, barParams);

        // Current photo format and size, always visible (top right, under the battery).
        photoInfo = hudText(11, DIM_GREEN, true);
        FrameLayout.LayoutParams infoParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        infoParams.topMargin = dp(42);
        infoParams.rightMargin = dp(12);
        root.addView(photoInfo, infoParams);

        batteryLabel = hudText(12, DIM_GREEN, false);
        batteryLabel.setText(BatteryDisplay.label(-1, false));
        batteryLabel.setGravity(Gravity.CENTER);
        batteryLabel.setBackground(box(165, dp(12)));
        batteryLabel.setPadding(dp(10), dp(4), dp(10), dp(4));
        FrameLayout.LayoutParams batteryParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        batteryParams.topMargin = dp(8);
        batteryParams.rightMargin = dp(12);
        root.addView(batteryLabel, batteryParams);

        recordingIndicator = hudText(16, Color.WHITE, true);
        recordingIndicator.setText(RecordingDisplay.label(0L));
        recordingIndicator.setGravity(Gravity.CENTER);
        GradientDrawable recordingBackground = new GradientDrawable();
        recordingBackground.setColor(Color.argb(225, 180, 0, 0));
        recordingBackground.setCornerRadius(dp(14));
        recordingIndicator.setBackground(recordingBackground);
        recordingIndicator.setPadding(dp(12), dp(6), dp(12), dp(6));
        recordingIndicator.setVisibility(View.GONE);
        FrameLayout.LayoutParams recordingParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        recordingParams.topMargin = dp(44);
        recordingParams.rightMargin = dp(12);
        root.addView(recordingIndicator, recordingParams);

        // Permanent one-line cheat sheet.
        hintLabel = hudText(12, Color.WHITE, false);
        hintLabel.setGravity(Gravity.CENTER);
        hintLabel.setBackground(box(120, dp(8)));
        hintLabel.setPadding(dp(6), dp(2), dp(6), dp(2));
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        hintParams.topMargin = dp(96);
        hintParams.leftMargin = dp(8);
        hintParams.rightMargin = dp(8);
        root.addView(hintLabel, hintParams);

        // Transient status (saved, intercepted, …): right under the hint line.
        statusLabel = hudText(15, Color.WHITE, true);
        statusLabel.setGravity(Gravity.CENTER);
        statusLabel.setPadding(dp(10), dp(6), dp(10), dp(6));
        statusLabel.setBackground(box(170, dp(10)));
        FrameLayout.LayoutParams statusParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        statusParams.topMargin = dp(128);
        statusParams.leftMargin = dp(8);
        statusParams.rightMargin = dp(8);
        root.addView(statusLabel, statusParams);

        // Big zoom value in the middle for a second after every change.
        zoomFlash = hudText(54, GREEN, true);
        zoomFlash.setGravity(Gravity.CENTER);
        zoomFlash.setBackground(box(130, dp(16)));
        zoomFlash.setPadding(dp(18), dp(4), dp(18), dp(4));
        zoomFlash.setVisibility(View.GONE);
        FrameLayout.LayoutParams flashParams = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        flashParams.topMargin = dp(190);
        root.addView(zoomFlash, flashParams);

        // Settings menu: the whole list at once, selected line marked ▶.
        menuPanel = hudText(12, Color.WHITE, false);
        menuPanel.setTypeface(Typeface.MONOSPACE);
        menuPanel.setBackground(box(215, dp(10)));
        menuPanel.setPadding(dp(10), dp(8), dp(10), dp(8));
        menuPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams menuParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        menuParams.topMargin = dp(4);
        menuParams.leftMargin = dp(6);
        menuParams.rightMargin = dp(6);
        root.addView(menuPanel, menuParams);

        // Help / cheat sheet.
        helpPanel = hudText(14, Color.WHITE, false);
        helpPanel.setText(helpText());
        helpPanel.setBackground(box(235, dp(10)));
        helpPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
        helpPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams helpParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        helpParams.topMargin = dp(8);
        helpParams.leftMargin = dp(6);
        helpParams.rightMargin = dp(6);
        root.addView(helpPanel, helpParams);

        updateZoomUi();
        updateOverlay();
        updateHint();
        setStatus(Lang.t("Запуск…", "Starting…"));
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        userLeaving = false;
        startCameraThread();
        registerButtonReceiver();
        registerBatteryReceiver();
        registerAvailability();
        sendSafetyAction(ButtonSafetyService.ACTION_CLAIM);
        claimMediaButtons();
        mainHandler.removeCallbacks(heartbeat);
        mainHandler.post(heartbeat);
        if (preview.isAvailable()) {
            if (camera == null) openCamera();
            else if (!recording && cameraHandler != null) cameraHandler.post(createPreview);
        }
    }

    @Override protected void onPause() {
        resumed = false;
        if (recording && !userLeaving) {
            Log.d(TAG, "Screen slept while recording; keeping the camera active");
            mainHandler.removeCallbacks(wakeDisplay);
            mainHandler.postDelayed(wakeDisplay, 250L);
            super.onPause();
            return;
        }
        mainHandler.removeCallbacks(heartbeat);
        mainHandler.removeCallbacks(reconnect);
        cancelTouchCallbacks();
        if (settingsOpen) closeSettings();
        closeActions();
        unregisterButtonReceiver();
        unregisterBatteryReceiver();
        unregisterAvailability();
        if (recording) {
            if (recorderStarted) finishVideoNow();
            else abortVideo();
        }
        closeCamera();
        releaseMediaButtons();
        sendSafetyAction(ButtonSafetyService.ACTION_RELEASE);
        stopCameraThread();
        super.onPause();
    }

    @Override protected void onUserLeaveHint() {
        userLeaving = true;
        videoStartPending = false;
        super.onUserLeaveHint();
    }

    /**
     * On RV101 the temple sends Back (no touch events reach apps), so Back is
     * the menu key: main screen → menu; menu → leave the app; settings/help → main.
     */
    @Override public void onBackPressed() {
        if (helpOpen) {
            closeHelp();
            return;
        }
        if (settingsOpen) {
            closeSettings();
            return;
        }
        if (recording) {
            stopVideo();
            return;
        }
        if (!actionsOpen) {
            openActions();
            return;
        }
        closeActions();
        userLeaving = true;
        videoStartPending = false;
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        videoStartPending = false;
        mainHandler.removeCallbacks(heartbeat);
        mainHandler.removeCallbacks(finishVideo);
        mainHandler.removeCallbacks(wakeDisplay);
        mainHandler.removeCallbacks(updateRecordingClock);
        mainHandler.removeCallbacks(reconnect);
        mainHandler.removeCallbacks(hideStatus);
        mainHandler.removeCallbacks(hideZoomFlash);
        mainHandler.removeCallbacks(ringRightButton);
        releaseMediaButtons();
        cancelTouchCallbacks();
        if (recording) {
            if (recorderStarted) finishVideoNow();
            else abortVideo();
        }
        closeCamera();
        unregisterButtonReceiver();
        unregisterBatteryReceiver();
        unregisterAvailability();
        sendSafetyAction(ButtonSafetyService.ACTION_RELEASE);
        stopCameraThread();
        releaseRecordingWakeLock();
        releaseDisplayWakeLock();
        super.onDestroy();
    }

    private void sendSafetyAction(String action) {
        Intent intent = new Intent(this, ButtonSafetyService.class).setAction(action);
        try {
            if (ButtonSafetyService.ACTION_CLAIM.equals(action)) startForegroundService(intent);
            else startService(intent);
        } catch (RuntimeException error) {
            Log.w(TAG, "Button safety service action failed", error);
            if (ButtonSafetyService.ACTION_RELEASE.equals(action)) RokidButtonControl.restore(this);
        }
    }

    private void registerButtonReceiver() {
        if (buttonReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(BUTTON_DOWN);
        filter.addAction(BUTTON_UP);
        filter.addAction(BUTTON_LONG);
        filter.addAction(BUTTON_VERY_LONG);
        try {
            registerReceiver(buttonReceiver, filter);
            buttonReceiverRegistered = true;
        } catch (RuntimeException ignored) {}
    }

    private void unregisterButtonReceiver() {
        if (!buttonReceiverRegistered) return;
        try { unregisterReceiver(buttonReceiver); } catch (RuntimeException ignored) {}
        buttonReceiverRegistered = false;
    }

    private void registerBatteryReceiver() {
        if (batteryReceiverRegistered) return;
        try {
            Intent sticky = registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            batteryReceiverRegistered = true;
            if (sticky != null) batteryReceiver.onReceive(this, sticky);
        } catch (RuntimeException error) {
            Log.w(TAG, "Battery status receiver registration failed", error);
        }
    }

    private void unregisterBatteryReceiver() {
        if (!batteryReceiverRegistered) return;
        try { unregisterReceiver(batteryReceiver); } catch (IllegalArgumentException ignored) {}
        batteryReceiverRegistered = false;
    }

    private void registerAvailability() {
        if (availabilityRegistered || cameraManager == null) return;
        cameraManager.registerAvailabilityCallback(availabilityCallback, mainHandler);
        availabilityRegistered = true;
    }

    private void unregisterAvailability() {
        if (!availabilityRegistered || cameraManager == null) return;
        cameraManager.unregisterAvailabilityCallback(availabilityCallback);
        availabilityRegistered = false;
    }

    private void startCameraThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("RokidZoomRuCamera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private void stopCameraThread() {
        HandlerThread thread = cameraThread;
        cameraThread = null;
        cameraHandler = null;
        if (thread != null) {
            thread.quitSafely();
            try { thread.join(1200L); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        }
    }

    // ---------------------------------------------------------------- camera

    private void openCamera() {
        if (!resumed || opening || camera != null || !preview.isAvailable() || cameraHandler == null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
            return;
        }
        opening = true;
        if (!settingsOpen) setStatus(Lang.t("Подключаю камеру…", "Connecting to the camera…"));
        try {
            cameraId = findBackCamera(cameraManager);
            CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(cameraId);
            videoStabilizationSupported = VideoStabilization.isSupported(
                    characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES));
            sensorRect = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            Float max = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            maximumZoom = max == null ? 1f : max;
            Integer orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = orientation == null ? 0 : orientation;
            options.cameraTurned = sensorOrientation == 90 || sensorOrientation == 270;
            android.hardware.camera2.params.StreamConfigurationMap map =
                    characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new CameraAccessException(CameraAccessException.CAMERA_ERROR);
            previewSize = choosePreviewSize(map.getOutputSizes(SurfaceTexture.class));
            loadVideoOptions(map.getOutputSizes(MediaRecorder.class),
                    characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES));
            photoSize = Collections.max(Arrays.asList(map.getOutputSizes(android.graphics.ImageFormat.JPEG)), BY_AREA);
            if (imageReader != null) imageReader.close();
            imageReader = ImageReader.newInstance(photoSize.getWidth(), photoSize.getHeight(),
                    android.graphics.ImageFormat.JPEG, 1); // one JPEG buffer: less memory at capture
            imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override public void onImageAvailable(ImageReader reader) { savePhoto(reader); }
            }, cameraHandler);
            Log.i(TAG, "Camera " + cameraId + " preview=" + previewSize + " photo=" + photoSize +
                    " maxZoom=" + maximumZoom + " sensorOrientation=" + sensorOrientation +
                    " eis=" + videoStabilizationSupported + " fps=" + fixedFpsRanges);
            configurePreviewLayout();
            cameraManager.openCamera(cameraId, cameraCallback, cameraHandler);
        } catch (Exception error) {
            opening = false;
            Log.e(TAG, "Could not open camera", error);
            scheduleReconnect(Lang.t("Камера недоступна.\nПовторяю попытку…", "Camera unavailable.\nTrying again…"));
        }
    }

    private void loadVideoOptions(Size[] recorderSizes, Range<Integer>[] fpsRanges) {
        List<int[]> sizes = new ArrayList<>();
        if (recorderSizes != null) {
            for (Size size : recorderSizes) {
                int w = Math.max(size.getWidth(), size.getHeight());
                int h = Math.min(size.getWidth(), size.getHeight());
                long pixels = (long) w * h;
                if (pixels >= 640L * 480L && pixels <= 3840L * 2160L) sizes.add(new int[]{w, h});
            }
        }
        fixedFpsRanges.clear();
        List<Integer> fps = new ArrayList<>();
        if (fpsRanges != null) {
            for (Range<Integer> range : fpsRanges) {
                if (range.getLower().equals(range.getUpper())) {
                    fixedFpsRanges.add(range.getUpper());
                    fps.add(range.getUpper());
                }
            }
        }
        if (!fps.contains(30)) fps.add(30);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        options.setAvailable(sizes, fps);
        int savedWidth = prefs.getInt("video_w", 0);
        int savedHeight = prefs.getInt("video_h", 0);
        options.selectDefaultVideoSize();
        if (savedWidth > 0) options.selectVideoSize(savedWidth, savedHeight);
        options.selectFps(prefs.getInt("fps", 30));
        runOnUiThread(refreshOverlay);
        new Thread(new Runnable() {
            @Override public void run() { recoverPendingPhotos(); }
        }, "RokidZoomRuRecover").start();
        final String crash = CrashLog.collect(this);
        if (crash != null) {
            Log.w(TAG, crash);
            mainHandler.postDelayed(new Runnable() {
                @Override public void run() { setStatus(crash); }
            }, 1500L);
        }
    }

    private void savePrefs() {
        int[] size = options.videoSize();
        SharedPreferences.Editor editor = getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("photo_aspect3", options.photoAspectIndex)
                .putInt("zoom_step", options.zoomStepIndex)
                .putInt("video_aspect", options.videoAspectIndex)
                .putBoolean("frame_only", options.frameOnly)
                .putInt("frame_scale", options.frameScaleIndex)
                .putInt("photo_size", options.photoSizeIndex)
                .putInt("jpeg_quality", options.jpegQualityIndex)
                .putInt("fps", options.fps())
                .putBoolean("tap_shutter", options.tapShutter)
                .putBoolean("swipe_reversed", options.swipeReversed)
                .putInt("preview_size2", options.previewSizeIndex)
                .putInt("preview_shift2", options.previewShiftIndex);
        if (size != null) editor.putInt("video_w", size[0]).putInt("video_h", size[1]);
        editor.apply();
    }

    private String findBackCamera(CameraManager manager) throws CameraAccessException {
        for (String id : manager.getCameraIdList()) {
            Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (facing == null || facing == CameraCharacteristics.LENS_FACING_BACK) return id;
        }
        throw new CameraAccessException(CameraAccessException.CAMERA_ERROR);
    }

    private final CameraDevice.StateCallback cameraCallback = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice device) {
            opening = false;
            if (!resumed) { device.close(); return; }
            camera = device;
            mainHandler.removeCallbacks(reconnect);
            createPreviewSession();
        }
        @Override public void onDisconnected(CameraDevice device) {
            Log.w(TAG, "Camera disconnected (taken by another client)");
            handleCameraLost(device);
        }
        @Override public void onError(CameraDevice device, int error) {
            Log.w(TAG, "Camera error " + error);
            handleCameraLost(device);
        }
    };

    /** The system camera (or any other client) took the camera: clean up and keep retrying. */
    private void handleCameraLost(CameraDevice device) {
        opening = false;
        try { device.close(); } catch (RuntimeException ignored) {}
        if (camera == device) camera = null;
        session = null;
        photoSession = null;
        takingPhoto = false;
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (recording) {
                    if (recorderStarted) finishVideoNow();
                    else abortVideo();
                }
                boolean afterButton = lastPhysicalButtonAt > 0L &&
                        SystemClock.elapsedRealtime() - lastPhysicalButtonAt < BUTTON_CONFLICT_WINDOW_MS;
                scheduleReconnect(afterButton
                        ? Lang.t("Кнопку забрала системная камера\n(там без зума). Здесь снимайте\nТАПОМ по дужке", "The system camera took the button\n(no zoom there). Here, TAP the\ntemple to take photos")
                        : Lang.t("Камеру занял другой процесс.\nПереподключаюсь…", "Another app took the camera.\nReconnecting…"));
            }
        });
    }

    private void scheduleReconnect(String message) {
        if (!resumed) return;
        setStatus(message);
        mainHandler.removeCallbacks(reconnect);
        mainHandler.postDelayed(reconnect, RECONNECT_DELAY_MS);
    }

    private void createPreviewSession() {
        CameraDevice device = camera;
        SurfaceTexture texture = preview.getSurfaceTexture();
        if (device == null || texture == null || previewSize == null || cameraHandler == null || imageReader == null) return;
        try {
            photoSession = null;
            if (session != null) session.close();
            session = null;
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            runOnUiThread(layoutPreview);
            Surface surface = new Surface(texture);
            repeatingBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            repeatingBuilder.addTarget(surface);
            setCommonControls(repeatingBuilder, true);
            device.createCaptureSession(Arrays.asList(surface, imageReader.getSurface()), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession value) {
                    if (camera == null || recording) { value.close(); return; }
                    session = value;
                    photoSession = value;
                    try {
                        value.setRepeatingRequest(repeatingBuilder.build(), null, cameraHandler);
                        if (!settingsOpen) setStatus(Lang.t("Готово", "Ready"));
                        if (videoStartPending) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() { startVideo(); }
                            });
                        }
                    } catch (CameraAccessException | RuntimeException error) {
                        setStatus(Lang.t("Не удалось запустить превью", "Could not start the preview"));
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession value) {
                    setStatus(Lang.t("Не удалось настроить превью", "Could not set up the preview"));
                }
            }, cameraHandler);
        } catch (CameraAccessException | RuntimeException error) {
            Log.e(TAG, "Preview session failed", error);
            setStatus(Lang.t("Не удалось запустить превью", "Could not start the preview"));
        }
    }

    private float effectiveZoom() {
        return ZoomMath.clamp(zoom, maximumZoom);
    }

    private Rect fullCrop() {
        return sensorRect == null ? null : new Rect(0, 0, sensorRect.width(), sensorRect.height());
    }

    private void setCommonControls(CaptureRequest.Builder builder, boolean applyZoom) {
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        Rect full = fullCrop();
        if (full != null) {
            builder.set(CaptureRequest.SCALER_CROP_REGION,
                    applyZoom ? ZoomMath.crop(full, zoom, maximumZoom) : full);
        }
    }

    private void setVideoControls(CaptureRequest.Builder builder, int fps) {
        setCommonControls(builder, true);
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
        if (fixedFpsRanges.contains(fps)) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(fps, fps));
        }
        if (!videoStabilizationSupported) return;
        builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON);
        builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF);
    }

    private void changeZoom(int direction) {
        if (recording && !recorderStarted) return;
        float top = ZoomMath.clamp(ZOOM_MAX, maximumZoom);
        float next = ZoomMath.step(zoomTarget, direction, options.zoomStep(), top);
        if (Math.abs(next - zoomTarget) < 0.001f) {
            flashZoom(direction > 0 ? String.format(Locale.US, Lang.t("макс. %.1f×", "max %.1f×"), top) : Lang.t("мин. 1×", "min 1×"));
            return;
        }
        zoomTarget = next;
        flashZoom(String.format(Locale.US, "%.1f×", zoomTarget));
        mainHandler.removeCallbacks(zoomGlide);
        mainHandler.post(zoomGlide);
    }

    /** Where the wheel wants the zoom; the real zoom glides there in 0.01x ticks. */
    private float zoomTarget = 1f;

    private final Runnable zoomGlide = new Runnable() {
        @Override public void run() {
            float next = ZoomMath.glide(zoom, zoomTarget);
            if (Math.abs(next - zoom) < 0.0001f) return;
            zoom = next;
            updateZoomUi();
            applyZoomToCamera();
            if (Math.abs(zoom - zoomTarget) > 0.0001f) mainHandler.postDelayed(this, ZoomMath.GLIDE_TICK_MS);
        }
    };

    private void applyZoomToCamera() {
        CaptureRequest.Builder builder = repeatingBuilder;
        CameraCaptureSession current = session;
        // Between a stopped video and the rebuilt preview the builder still targets the
        // released recorder surface; skip, the new preview session picks up the zoom.
        if (!recording && (current == null || current != photoSession)) return;
        if (builder != null && current != null && cameraHandler != null) {
            try {
                // During recording the same crop goes to the recorder surface, so
                // the zoom lands in the video file (digital, from the HAL crop).
                if (recording) setVideoControls(builder, recordingFps);
                else setCommonControls(builder, true);
                current.setRepeatingRequest(builder.build(), null, cameraHandler);
            } catch (CameraAccessException | RuntimeException ignored) {}
        }
    }

    private void flashZoom(String text) {
        if (zoomFlash == null) return;
        zoomFlash.setText(text);
        zoomFlash.setVisibility(View.VISIBLE);
        mainHandler.removeCallbacks(hideZoomFlash);
        mainHandler.postDelayed(hideZoomFlash, 1100L);
    }

    private void updateZoomUi() {
        if (zoomLabel != null) zoomLabel.setText(String.format(Locale.US, Lang.t("ЗУМ %.2f×", "ZOOM %.2f×"), zoom));
        updateOverlay();
    }

    private void updatePhotoInfo() {
        if (photoInfo == null) return;
        StringBuilder sb = new StringBuilder();
        int[] video = options.videoSize();
        int[] expectedVideo = expectedVideoSize();
        String videoLabel = expectedVideo == null ? "—" : videoTitle(expectedVideo, options.fps());
        String videoLine;
        if (recording) {
            long bytes = -1L;
            try { if (videoFile != null) bytes = videoFile.getStatSize(); } catch (RuntimeException ignored) {}
            int[] rec = recordingSize;
            videoLine = "REC " + (rec == null ? videoLabel : videoTitle(rec, recordingFps))
                    + (bytes > 0 ? " · " + MediaLabels.fileSize(bytes) : "");
        } else {
            videoLine = Lang.t("ВИДЕО ", "VIDEO ") + videoLabel;
        }
        if (zoomBar != null) zoomBar.setText(videoLine);
        int[] dims = expectedPhotoDims();
        sb.append(Lang.t("ФОТО ", "PHOTO ")).append(aspectLabel(options.photoAspect())).append(" · ")
                .append(MediaLabels.megapixels(dims[0], dims[1]));
        if (lastFileInfo != null) sb.append(Lang.t("\nпосл.: ", "\nlast: ")).append(lastFileInfo);
        photoInfo.setText(sb.toString());
        photoInfo.setGravity(Gravity.END);
        photoInfo.setVisibility(View.VISIBLE);
    }

    private void updateOverlay() {
        updatePhotoInfo();
        // While a video setting is selected, the viewfinder shows the video frame instead of the photo one.
        boolean videoItem = settingsOpen && (settingsItem == CaptureOptions.ITEM_VIDEO_ASPECT
                || settingsItem == CaptureOptions.ITEM_VIDEO_SIZE || settingsItem == CaptureOptions.ITEM_FPS);
        if (overlay != null) {
            overlay.setFrames(options.photoAspect(), options.videoViewAspect(), recording || videoItem);
            // Frame only: the camera picture is hidden (still running for capture) and the
            // outline shrinks with zoom, like the area that really goes into the file.
            overlay.setFrameOnly(options.frameOnly, options.frameScale() / Math.max(1f, effectiveZoom()));
            float pa = options.photoAspect();
            String photoName = pa > 0f ? CaptureOptions.aspectName(pa)
                    : CaptureOptions.aspectName(expectedPhotoAspect()) + Lang.t(" весь кадр", " full frame");
            overlay.setFrameLabels(Lang.t("ФОТО ", "PHOTO ") + photoName,
                    Lang.t("ВИДЕО ", "VIDEO ") + CaptureOptions.aspectName(options.videoViewAspect()));
        }
        if (preview != null) preview.setAlpha(options.frameOnly ? 0f : 1f);
    }

    /** The always-visible one-line cheat sheet. */
    private void updateHint() {
        if (hintLabel == null) return;
        if (settingsOpen || helpOpen || actionsOpen) {
            hintLabel.setVisibility(View.GONE);
            return;
        }
        hintLabel.setVisibility(View.VISIBLE);
        if (recording) {
            hintLabel.setText(Lang.t("ЗАПИСЬ · стоп: нажать колесо\nкрутить колесо: зум", "REC · stop: press the wheel\nturn the wheel: zoom"));
        } else if (options.tapShutter) {
            hintLabel.setText(Lang.t("фото: нажать колесо · зум: крутить\nменю: правая кнопка", "photo: press wheel · zoom: turn it\nmenu: right button"));
        } else {
            hintLabel.setText(Lang.t("фото: нажать колесо · зум: крутить\nменю: правая кнопка · тап выкл", "photo: press wheel · zoom: turn it\nmenu: right button · tap off"));
        }
    }

    // ---------------------------------------------------------------- photo

    private void takePhoto() {
        CameraDevice device = camera;
        CameraCaptureSession current = photoSession;
        Log.d(TAG, "takePhoto camera=" + (device != null) + " photoSession=" + (current != null) +
                " busy=" + takingPhoto + " recording=" + recording);
        if (device == null || takingPhoto || recording || imageReader == null) return;
        if (current == null || current != session) {
            // Right after a video the recording session is still current until the
            // preview session is rebuilt (~1 s). Ignore OK instead of crashing.
            setStatus(Lang.t("Камера готовится, нажмите ещё раз", "Camera is getting ready, press again"));
            return;
        }
        takingPhoto = true;
        photoZoom = effectiveZoom();
        photoAspect = options.photoAspect();
        photoMaxSide = options.photoMaxLongSide();
        photoQuality = options.jpegQuality();
        setStatus(Lang.t("Снимаю…", "Taking photo…"));
        try {
            CaptureRequest.Builder still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            still.addTarget(imageReader.getSurface());
            // Full sensor frame; zoom and aspect are applied in software so the
            // file always matches the preview, whatever the HAL does with JPEG crops.
            setCommonControls(still, false);
            still.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation());
            still.set(CaptureRequest.JPEG_QUALITY, (byte) photoQuality);
            current.capture(still.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                    Handler handler = cameraHandler;
                    final ImageReader reader = imageReader;
                    if (handler != null) {
                        handler.postDelayed(new Runnable() {
                            @Override public void run() { savePhoto(reader); }
                        }, 250L);
                    }
                }
                @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure failure) {
                    takingPhoto = false;
                    Log.e(TAG, "Still capture failed, reason=" + failure.getReason());
                    setStatus(Lang.t("Не удалось сделать снимок", "Could not take the photo"));
                }
            }, cameraHandler);
        } catch (CameraAccessException | RuntimeException error) {
            // RuntimeException covers IllegalStateException (session closed) and
            // IllegalArgumentException (surface not in the session).
            Log.w(TAG, "Still capture not sent", error);
            takingPhoto = false;
            setStatus(Lang.t("Не удалось сделать снимок", "Could not take the photo"));
        }
    }

    private void savePhoto(ImageReader reader) {
        if (reader == null) return;
        final float zoom = photoZoom;
        final float aspect = photoAspect;
        final int maxSide = photoMaxSide;
        final int quality = photoQuality;
        final File raw;
        // Spool the camera JPEG straight from its buffer to a file: no byte[] copy on
        // the heap, and the photo survives if the process is killed while cropping.
        try (Image image = reader.acquireNextImage()) {
            if (image == null) return;
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            PendingPhoto pending = new PendingPhoto(timestamp(), zoom, aspect, maxSide, quality);
            raw = new File(pendingDir(), pending.fileName());
            try (FileOutputStream out = new FileOutputStream(raw)) {
                FileChannel channel = out.getChannel();
                while (buffer.hasRemaining()) channel.write(buffer);
            }
        } catch (Exception error) {
            Log.e(TAG, "Could not read JPEG", error);
            takingPhoto = false;
            setStatus(Lang.t("Не удалось сохранить фото", "Could not save the photo"));
            return;
        }
        setStatus(Lang.t("Сохраняю…", "Saving…"));
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String message = finishPhoto(raw, false);
                    setStatus(message);
                } finally {
                    takingPhoto = false;
                }
            }
        }, "RokidZoomRuPhoto").start();
    }

    private File pendingDir() {
        File dir = new File(getFilesDir(), "pending_photos");
        if (!dir.isDirectory() && !dir.mkdirs()) Log.w(TAG, "Could not create " + dir);
        return dir;
    }

    /**
     * Saves photos left by a run that was killed while processing them. If the
     * killed run was already cropping a file (its .try marker exists), cropping
     * it again could hit the same memory limit, so that one is saved as is.
     */
    private void recoverPendingPhotos() {
        File[] files = pendingDir().listFiles();
        if (files == null) return;
        int recovered = 0;
        for (File file : files) {
            if (PendingPhoto.parse(file.getName()) == null) continue;
            // Only files left by an earlier run; a photo taken just now is handled by its own thread.
            if (file.lastModified() >= startedAt) continue;
            File marker = new File(file.getPath() + PendingPhoto.TRY_SUFFIX);
            String message = finishPhoto(file, marker.exists());
            Log.i(TAG, "Recovered " + file.getName() + ": " + message);
            recovered++;
        }
        for (File file : files) {
            if (file.getName().endsWith(PendingPhoto.TRY_SUFFIX)) {
                File photo = new File(file.getPath().substring(0, file.getPath().length() - PendingPhoto.TRY_SUFFIX.length()));
                if (!photo.exists() && !file.delete()) file.deleteOnExit();
            }
        }
        if (recovered > 0) {
            final int count = recovered;
            mainHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    setStatus(String.format(Locale.US, Lang.t(
                            "Восстановлено фото: %d (прошлый запуск закрылся)",
                            "Recovered photos: %d (the last run was closed)"), count));
                }
            }, 2500L);
        }
    }

    private final long startedAt = System.currentTimeMillis();
    /** One photo is cropped at a time, so a recovery never doubles the memory peak. */
    private static final Object PHOTO_LOCK = new Object();

    /** Crops (unless asIs), saves to the gallery, deletes the spooled file. Returns the HUD message. */
    private String finishPhoto(File raw, boolean asIs) {
        synchronized (PHOTO_LOCK) {
            if (!raw.exists()) return Lang.t("Не удалось сохранить фото", "Could not save the photo");
            return finishPhotoLocked(raw, asIs);
        }
    }

    private String finishPhotoLocked(File raw, boolean asIs) {
        PendingPhoto params = PendingPhoto.parse(raw.getName());
        if (params == null) return Lang.t("Не удалось сохранить фото", "Could not save the photo");
        float zoom = params.zoom;
        float aspect = params.aspect;
        int quality = params.quality;
        File marker = new File(raw.getPath() + PendingPhoto.TRY_SUFFIX);
        PhotoProcessor.Result result = null;
        try {
            if (asIs) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(raw.getAbsolutePath(), bounds);
                result = new PhotoProcessor.Result(raw, bounds.outWidth, bounds.outHeight, false,
                        PhotoProcessor.isRotated(raw));
            } else {
                try { if (!marker.createNewFile()) Log.d(TAG, "marker exists"); } catch (Exception ignored) {}
                result = PhotoProcessor.process(raw, zoom, aspect, params.maxSide, quality, getCacheDir());
            }
            // result.width/height are raw pixels; the photo is viewed turned by EXIF.
            int viewW = result.rotated ? result.height : result.width;
            int viewH = result.rotated ? result.width : result.height;
            long bytes = result.file.length();
            String name = PHOTO_FILE_PREFIX + params.timestamp + "_" +
                    String.format(Locale.US, "%.1fx_%s.jpg", zoom, asIs ? "full" : aspectTag(aspect));
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, MediaPaths.PHOTO_PATH);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("MediaStore insert failed");
            try (OutputStream output = getContentResolver().openOutputStream(uri, "w");
                 FileInputStream input = new FileInputStream(result.file)) {
                if (output == null) throw new IllegalStateException("MediaStore stream failed");
                byte[] chunk = new byte[64 * 1024];
                int n;
                while ((n = input.read(chunk)) > 0) output.write(chunk, 0, n);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, ready, null, null);
            if (result.file != raw && !result.file.delete()) result.file.deleteOnExit();
            if (!raw.delete()) raw.deleteOnExit();
            if (marker.exists() && !marker.delete()) marker.deleteOnExit();
            boolean wanted = zoom > 1.01f || aspect > 0f;
            if (wanted && !result.cropped) {
                return Lang.t("Сохранено БЕЗ зума — не хватило памяти", "Saved WITHOUT zoom: not enough memory");
            }
            lastFileInfo = String.format(Locale.US, "%s %s · %s",
                    aspectLabel(aspect), MediaLabels.megapixels(result.width, result.height),
                    MediaLabels.fileSize(bytes));
            runOnUiThread(new Runnable() {
                @Override public void run() { updatePhotoInfo(); }
            });
            return String.format(Locale.US, Lang.t("✓ Фото %.1f× · %s · %s\n%d×%d · JPEG %d%%", "✓ Photo %.1f× · %s · %s\n%d×%d · JPEG %d%%"),
                    zoom, MediaLabels.megapixels(result.width, result.height),
                    MediaLabels.fileSize(bytes), viewW, viewH, quality);
        } catch (Throwable error) {
            // The spooled file stays; the next start tries again.
            Log.e(TAG, "Could not save photo", error);
            if (result != null && result.file != raw && !result.file.delete()) result.file.deleteOnExit();
            return Lang.t("Не удалось сохранить фото", "Could not save the photo");
        }
    }

    private static String aspectTag(float aspect) {
        return aspect <= 0f ? "full" : aspectLabel(aspect).replace(':', 'x');
    }

    private static String aspectLabel(float aspect) {
        if (aspect <= 0f) return Lang.t("весь кадр", "full frame");
        float[] values = {16f / 9f, 9f / 16f, 4f / 3f, 3f / 4f, 3f / 2f, 2f / 3f, 1f};
        String[] names = {"16:9", "9:16", "4:3", "3:4", "3:2", "2:3", "1:1"};
        for (int i = 0; i < values.length; i++) {
            if (Math.abs(aspect - values[i]) < 0.02f) return names[i];
        }
        return String.format(Locale.US, "%.2f", aspect);
    }

    /** Width / height of the full photo frame as viewed (3:4 on RV101). */
    private float expectedPhotoAspect() {
        int[] d = expectedPhotoDims();
        return d[1] > 0 ? (float) d[0] / d[1] : 0.75f;
    }

    /** Size of the next photo with the current zoom/format/size settings. */
    private String expectedPhotoSize() {
        int[] out = expectedPhotoDims();
        return out[0] + "×" + out[1];
    }

    private int[] expectedPhotoDims() {
        // Size of the photo as viewed (upright): the sensor frame turned by the JPEG orientation.
        int sw = photoSize == null ? 4032 : photoSize.getWidth();
        int sh = photoSize == null ? 3024 : photoSize.getHeight();
        int turn = getDisplay() == null ? sensorOrientation : jpegOrientation();
        boolean turned = turn == 90 || turn == 270;
        int w = turned ? sh : sw;
        int h = turned ? sw : sh;
        int[] crop = PhotoCrop.crop(w, h, effectiveZoom(), options.photoAspect(), false);
        int cw = crop == null ? w : crop[2] - crop[0];
        int ch = crop == null ? h : crop[3] - crop[1];
        return PhotoCrop.limitSize(cw, ch, options.photoMaxLongSide());
    }

    // ---------------------------------------------------------------- video

    private void startVideo() {
        if (settingsOpen || helpOpen || actionsOpen) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            videoStartPending = true;
            setStatus(Lang.t("Для видео нужен доступ к микрофону", "Video needs microphone access"));
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_PERMISSION);
            return;
        }
        final CameraDevice device = camera;
        SurfaceTexture texture = preview.getSurfaceTexture();
        final int[] size = options.videoSize();
        if (recording) return;
        if (device == null || session == null || texture == null || size == null) {
            videoStartPending = true;
            setStatus(Lang.t("Готовлю видео…", "Preparing video…"));
            return;
        }
        final int fps = options.fps();
        final int rotation = jpegOrientation();
        float format = options.videoFormat();
        boolean nativeShape = format <= 0f || Math.abs(format - options.nativeVideoAspect()) < 0.02f;
        final boolean viaGl = !nativeShape && !forceNativeVideoOnce;
        forceNativeVideoOnce = false;
        // Native: the camera size as is, turned by the orientation hint.
        // Other shapes: a camera stream is drawn upright + cropped into an encoder of this size.
        final int[] source = viaGl ? VideoGeometry.chooseSource(options.allVideoSizes(), rotation, format,
                Math.max(size[0], size[1])) : size;
        final int[] encoded = viaGl ? VideoGeometry.outputSize(source[0], source[1], rotation, format,
                Math.max(size[0], size[1])) : size;
        recordingViaGl = viaGl;
        recordingFps = fps;
        recordingSize = viaGl ? encoded : VideoGeometry.upright(size[0], size[1], rotation);
        videoStartPending = false;
        recording = true;
        recorderStarted = false;
        stopVideoRequested = false;
        stopVideoScheduled = false;
        mainHandler.removeCallbacks(finishVideo);
        acquireRecordingWakeLock();
        updateOverlay();
        updateHint();
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, PHOTO_FILE_PREFIX + timestamp() + "_" +
                    String.format(Locale.US, "%.1fx_%s_%dp%d.mp4", effectiveZoom(),
                            CaptureOptions.aspectName(viaGl ? options.videoFormat() : options.nativeVideoAspect()).replace(':', 'x'),
                            Math.min(encoded[0], encoded[1]), fps));
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, MediaPaths.VIDEO_PATH);
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            pendingVideo = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (pendingVideo == null) throw new IllegalStateException("MediaStore insert failed");
            videoFile = getContentResolver().openFileDescriptor(pendingVideo, "w");
            if (videoFile == null) throw new IllegalStateException("MediaStore file failed");
            long bitrate = Math.max(4_000_000L, Math.min(40_000_000L, (long) (encoded[0] * (long) encoded[1] * fps * 0.17)));
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setOutputFile(videoFile.getFileDescriptor());
            recorder.setAudioEncodingBitRate(128_000);
            recorder.setAudioSamplingRate(48_000);
            recorder.setAudioChannels(1);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setVideoEncodingBitRate((int) bitrate);
            recorder.setVideoFrameRate(fps);
            recorder.setVideoSize(encoded[0], encoded[1]);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            recorder.setOrientationHint(viaGl ? 0 : rotation);
            recorder.prepare();

            photoSession = null;
            session.close();
            session = null;
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            runOnUiThread(layoutPreview);
            Surface previewSurface = new Surface(texture);
            Surface recordSurface = recorder.getSurface();
            if (viaGl) {
                int[] up = VideoGeometry.upright(source[0], source[1], rotation);
                videoRenderer = new VideoGlRenderer(recordSurface, encoded[0], encoded[1], source[0], source[1],
                        rotation, options.videoFormat(), up[0], up[1]);
                recordSurface = videoRenderer.start();
                Log.i(TAG, "Video via GL: source " + source[0] + "x" + source[1] + " rot " + rotation +
                        " -> " + encoded[0] + "x" + encoded[1]);
            }
            final Surface cameraRecordSurface = recordSurface;
            repeatingBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            repeatingBuilder.addTarget(previewSurface);
            repeatingBuilder.addTarget(cameraRecordSurface);
            setVideoControls(repeatingBuilder, fps);
            device.createCaptureSession(Arrays.asList(previewSurface, cameraRecordSurface), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession value) {
                    if (!recording || camera == null) { value.close(); return; }
                    photoSession = null;
                    session = value;
                    try {
                        value.setRepeatingRequest(repeatingBuilder.build(), null, cameraHandler);
                        recorder.start();
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!recording) return;
                                recorderStarted = true;
                                videoStartedAt = SystemClock.elapsedRealtime();
                                recordingIndicator.setText(RecordingDisplay.label(0L));
                                recordingIndicator.setVisibility(View.VISIBLE);
                                mainHandler.removeCallbacks(updateRecordingClock);
                                mainHandler.post(updateRecordingClock);
                                setStatus(Lang.t("Запись ", "Recording ") + videoTitle(recordingSize, fps));
                                if (stopVideoRequested) stopVideo();
                            }
                        });
                    } catch (Exception error) {
                        Log.e(TAG, "Could not start recording session", error);
                        failVideo();
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession value) {
                    Log.e(TAG, "Recording session configuration failed for " + encoded[0] + "x" + encoded[1] + "@" + fps
                            + (viaGl ? " via GL from " + source[0] + "x" + source[1] : ""));
                    failVideo();
                }
            }, cameraHandler);
        } catch (Exception error) {
            Log.e(TAG, "Could not start video", error);
            failVideo();
        }
    }

    private void stopVideo() {
        if (!recording) return;
        if (!recorderStarted) {
            stopVideoRequested = true;
            setStatus(Lang.t("Запись запускается…", "Recording is starting…"));
            return;
        }
        if (stopVideoScheduled) return;
        long remaining = 800L - (SystemClock.elapsedRealtime() - videoStartedAt);
        if (remaining > 0L) {
            stopVideoScheduled = true;
            mainHandler.postDelayed(finishVideo, remaining);
            return;
        }
        finishVideoNow();
    }

    private void finishVideoNow() {
        mainHandler.removeCallbacks(finishVideo);
        stopVideoScheduled = false;
        videoStartPending = false;
        if (!recording || !recorderStarted) return;
        recording = false;
        recorderStarted = false;
        stopVideoRequested = false;
        boolean saved = false;
        long seconds = Math.max(0L, (SystemClock.elapsedRealtime() - videoStartedAt) / 1000L);
        try {
            if (videoRenderer != null) videoRenderer.stopDrawing();
            if (recorder != null) {
                recorder.stop();
                saved = true;
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Video was too short or could not stop", error);
        }
        long bytes = -1L;
        try { if (videoFile != null) bytes = videoFile.getStatSize(); } catch (RuntimeException ignored) {}
        if (saved && recordingSize != null) {
            lastFileInfo = videoTitle(recordingSize, recordingFps)
                    + " · " + MediaLabels.fileSize(bytes) + " · " + RecordingDisplay.time(seconds);
        }
        releaseRecorder(saved);
        releaseRecordingWakeLock();
        releaseDisplayWakeLock();
        mainHandler.removeCallbacks(updateRecordingClock);
        recordingIndicator.setVisibility(View.GONE);
        updateOverlay();
        updateHint();
        setStatus(saved ? Lang.t("✓ Видео ", "✓ Video ") + lastFileInfo : Lang.t("Не удалось сохранить видео", "Could not save the video"));
        returnToPreviewLater();
    }

    private void failVideo() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                mainHandler.removeCallbacks(finishVideo);
                recording = false;
                recorderStarted = false;
                stopVideoRequested = false;
                stopVideoScheduled = false;
                videoStartPending = false;
                releaseRecorder(false);
                releaseRecordingWakeLock();
                releaseDisplayWakeLock();
                mainHandler.removeCallbacks(updateRecordingClock);
                recordingIndicator.setVisibility(View.GONE);
                updateOverlay();
                updateHint();
                if (recordingViaGl) {
                    recordingViaGl = false;
                    forceNativeVideoOnce = true;
                    videoStartPending = true;
                    setStatus(Lang.t("Формат ", "Format ") + CaptureOptions.aspectName(options.videoFormat()) +
                            Lang.t(" не запустился.\nПишу в родном формате ", " did not start.\nRecording in native format ") + CaptureOptions.aspectName(options.nativeVideoAspect()));
                } else {
                    setStatus(Lang.t("Видео не запустилось.\nПопробуйте другое разрешение или к/с", "Video did not start.\nTry another resolution or fps"));
                }
                returnToPreviewLater();
            }
        });
    }

    /** Size {width, height} as viewed of the next video with the current settings. */
    private int[] expectedVideoSize() {
        int[] size = options.videoSize();
        if (size == null) return null;
        int rotation = getDisplay() == null ? sensorOrientation : jpegOrientation();
        float format = options.videoFormat();
        if (format <= 0f || Math.abs(format - options.nativeVideoAspect()) < 0.02f) {
            return VideoGeometry.upright(size[0], size[1], rotation);
        }
        int maxLong = Math.max(size[0], size[1]);
        int[] source = VideoGeometry.chooseSource(options.allVideoSizes(), rotation, format, maxLong);
        return VideoGeometry.outputSize(source[0], source[1], rotation, format, maxLong);
    }

    /** "16:9 1080p30" style title of the recorded video. */
    private static String videoTitle(int[] size, int fps) {
        return CaptureOptions.aspectName((float) size[0] / size[1]) + " " + MediaLabels.video(size[0], size[1], fps);
    }

    private void returnToPreviewLater() {
        Handler handler = cameraHandler;
        if (resumed && camera != null && handler != null) handler.postDelayed(createPreview, 250L);
        else if (resumed && camera == null) scheduleReconnect(Lang.t("Переподключаю камеру…", "Reconnecting the camera…"));
    }

    private void abortVideo() {
        mainHandler.removeCallbacks(finishVideo);
        recording = false;
        recorderStarted = false;
        stopVideoRequested = false;
        stopVideoScheduled = false;
        videoStartPending = false;
        releaseRecorder(false);
        releaseRecordingWakeLock();
        releaseDisplayWakeLock();
        mainHandler.removeCallbacks(updateRecordingClock);
        recordingIndicator.setVisibility(View.GONE);
        updateOverlay();
        updateHint();
    }

    private void acquireRecordingWakeLock() {
        if (recordingWakeLock != null && !recordingWakeLock.isHeld()) {
            recordingWakeLock.acquire(2L * 60L * 60L * 1000L);
        }
    }

    private void releaseRecordingWakeLock() {
        if (recordingWakeLock != null && recordingWakeLock.isHeld()) recordingWakeLock.release();
    }

    private void wakeDisplayForRecording() {
        if (!recording || userLeaving || displayWakeLock == null) return;
        if (displayWakeLock.isHeld()) displayWakeLock.release();
        displayWakeLock.acquire(3000L);
    }

    private void releaseDisplayWakeLock() {
        mainHandler.removeCallbacks(wakeDisplay);
        if (displayWakeLock != null && displayWakeLock.isHeld()) displayWakeLock.release();
    }

    private void releaseRecorder(boolean keepFile) {
        if (videoRenderer != null) {
            videoRenderer.release();
            videoRenderer = null;
        }
        if (recorder != null) {
            try { recorder.reset(); } catch (RuntimeException ignored) {}
            recorder.release();
            recorder = null;
        }
        if (videoFile != null) {
            try { videoFile.close(); } catch (Exception ignored) {}
            videoFile = null;
        }
        if (pendingVideo != null) {
            try {
                if (keepFile) {
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.Video.Media.IS_PENDING, 0);
                    getContentResolver().update(pendingVideo, ready, null, null);
                } else {
                    getContentResolver().delete(pendingVideo, null, null);
                }
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not finalize video entry", error);
            }
            pendingVideo = null;
        }
    }

    private void closeCamera() {
        opening = false;
        photoSession = null;
        if (session != null) { try { session.close(); } catch (RuntimeException ignored) {} session = null; }
        if (camera != null) { camera.close(); camera = null; }
        if (imageReader != null) { imageReader.close(); imageReader = null; }
        repeatingBuilder = null;
    }

    // ---------------------------------------------------------------- settings menu + help

    private void openSettings() {
        if (recording || settingsOpen) return;
        settingsOpen = true;
        settingsItem = 0;
        statusLabel.setVisibility(View.GONE);
        showSettings();
    }

    private void closeSettings() {
        if (!settingsOpen) return;
        settingsOpen = false;
        savePrefs();
        menuPanel.setVisibility(View.GONE);
        updateOverlay();
        updateHint();
        updatePhotoInfo();
        setStatus(Lang.t("Настройки сохранены: фото ", "Settings saved: photo ") + aspectLabel(options.photoAspect()) + " · " + expectedPhotoSize());
    }

    private void showSettings() {
        updateOverlay();
        updateHint();
        StringBuilder sb = new StringBuilder(Lang.t("НАСТРОЙКИ\n", "SETTINGS\n"));
        for (int i = 0; i < CaptureOptions.ITEM_COUNT; i++) {
            boolean selected = i == settingsItem;
            sb.append(selected ? "▶ " : "  ").append(options.itemName(i));
            if (!CaptureOptions.isAction(i)) {
                sb.append(": ").append(selected ? "◀ " : "").append(options.valueLabel(i))
                        .append(selected ? " ▶" : "");
            }
            sb.append('\n');
        }
        sb.append(Lang.t("Фото получится: ", "Photo will be: ")).append(expectedPhotoSize()).append('\n');
        int[] video = expectedVideoSize();
        if (video != null) {
            sb.append(Lang.t("Видео получится: ", "Video will be: ")).append(video[0]).append('×').append(video[1])
                    .append(" (").append(CaptureOptions.aspectName((float) video[0] / video[1])).append(")\n");
        }
        if (CaptureOptions.isAction(settingsItem)) {
            sb.append(Lang.t("нажать колесо: ", "press wheel: ")).append(settingsItem == CaptureOptions.ITEM_HELP ? Lang.t("открыть", "open") : Lang.t("выйти", "exit"))
                    .append(Lang.t(" · крутить: дальше", " · turn: next"));
        } else {
            sb.append(Lang.t("крутить колесо: изменить\nнажать колесо: след. пункт · правая кнопка: выход", "turn wheel: change\npress wheel: next · right button: exit"));
        }
        menuPanel.setText(sb.toString());
        menuPanel.setVisibility(View.VISIBLE);
    }

    private void changeSetting(int direction) {
        if (CaptureOptions.isAction(settingsItem)) {
            settingsItem = (settingsItem + (direction >= 0 ? 1 : CaptureOptions.ITEM_COUNT - 1))
                    % CaptureOptions.ITEM_COUNT;
            showSettings();
            return;
        }
        options.change(settingsItem, direction);
        if (settingsItem == CaptureOptions.ITEM_PREVIEW_SIZE || settingsItem == CaptureOptions.ITEM_PREVIEW_SHIFT) {
            applyStagePlacement();
        }
        showSettings();
    }

    private void onSettingsTap() {
        if (settingsItem == CaptureOptions.ITEM_CLOSE) {
            closeSettings();
        } else if (settingsItem == CaptureOptions.ITEM_HELP) {
            openHelp(true);
        } else {
            settingsItem = (settingsItem + 1) % CaptureOptions.ITEM_COUNT;
            showSettings();
        }
    }

    private void openHelp(boolean fromMenu) {
        helpOpen = true;
        helpFromMenu = fromMenu;
        menuPanel.setVisibility(View.GONE);
        statusLabel.setVisibility(View.GONE);
        helpPanel.setVisibility(View.VISIBLE);
        updateHint();
    }

    private void closeHelp() {
        if (!helpOpen) return;
        helpOpen = false;
        helpPanel.setVisibility(View.GONE);
        if (helpFromMenu && settingsOpen) {
            settingsItem = CaptureOptions.ITEM_CLOSE;
            showSettings();
        } else {
            updateHint();
            setStatus(Lang.t("Справка: «Назад» → «Справка»", "Help: Back → Help"));
        }
    }

    private void applyStagePlacement() {
        if (stage == null || root == null) return;
        int w = root.getWidth();
        int h = root.getHeight();
        if (w == 0 || h == 0) return;
        float scale = options.previewScale();
        stage.setPivotX(w / 2f);
        stage.setPivotY(h / 2f);
        stage.setScaleX(scale);
        stage.setScaleY(scale);
        stage.setTranslationY(options.previewShift() * h);
        // Screen area for the frame caption: under the hint and a one-line status, above the
        // unreadable bottom edge; converted to the coordinates of the scaled and shifted stage.
        float middle = h / 2f + options.previewShift() * h;
        overlay.setLabelArea((dp(164) - middle) / scale + h / 2f, (dp(360) - middle) / scale + h / 2f);
    }

    // ---------------------------------------------------------------- input

    private boolean handleTouch(MotionEvent event) {
        long now = SystemClock.elapsedRealtime();
        lastTouchEventAt = now;
        int action = event.getActionMasked();
        float slop = dp(24);
        if (action == MotionEvent.ACTION_DOWN) {
            arbiter.touchDown(now);
            touchDownX = event.getX();
            touchDownY = event.getY();
            touchDownAt = now;
            touchMoved = false;
            touchLongFired = false;
            mainHandler.removeCallbacks(touchLongPress);
            mainHandler.postDelayed(touchLongPress, TouchGesture.LONG_PRESS_MS);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (!touchMoved && TouchGesture.movedBeyond(touchDownX, touchDownY, event.getX(), event.getY(), slop)) {
                touchMoved = true;
                mainHandler.removeCallbacks(touchLongPress);
            }
        } else if (action == MotionEvent.ACTION_UP) {
            arbiter.touchUp(now);
            mainHandler.removeCallbacks(touchLongPress);
            lastTouchUpAt = now;
            if (touchLongFired) return true;
            int swipe = TouchGesture.swipeDirection(touchDownX, touchDownY, event.getX(), event.getY(), dp(55));
            if (swipe != 0) {
                if (options.swipeReversed) swipe = -swipe;
                if (arbiter.acceptSwipe(now)) onStep(swipe);
            } else if (TouchGesture.isTap(touchDownX, touchDownY, event.getX(), event.getY(),
                    lastTouchUpAt - touchDownAt, slop)) {
                onTap();
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            arbiter.touchUp(now);
            mainHandler.removeCallbacks(touchLongPress);
        }
        return true;
    }

    /** Ring wheel / DPAD / volume keys: filtered so one click = one step. */
    private void onKeyStep(int direction) {
        if (options.swipeReversed) direction = -direction;
        boolean zooming = !helpOpen && !actionsOpen && !settingsOpen;
        long now = SystemClock.elapsedRealtime();
        if (zooming ? arbiter.acceptZoomKey(now) : arbiter.acceptKey(now)) onStep(direction);
    }

    /** One clean step forward (+1) or back (-1). */
    private void onStep(int direction) {
        if (helpOpen) return;
        if (actionsOpen) moveAction(direction);
        else if (settingsOpen) changeSetting(direction);
        else changeZoom(direction);
    }

    private void cancelTouchCallbacks() {
        mainHandler.removeCallbacks(touchLongPress);
    }

    /** Single tap. No double tap anywhere: the system takes it. */
    private void onTap() {
        if (helpOpen) {
            closeHelp();
        } else if (actionsOpen) {
            runAction(actionItem);
        } else if (settingsOpen) {
            onSettingsTap();
        } else if (recording) {
            stopVideo();
        } else if (options.tapShutter) {
            takePhoto();
        } else {
            setStatus(Lang.t("Съёмка тапом выключена (меню)", "Tap shutter is off (menu)"));
        }
    }

    /** Ring wheel press (mouse "Enter"): photo; OK inside menus; stops a recording. */
    private void onRingWheelPress() {
        if (helpOpen || actionsOpen || settingsOpen || recording) onTap();
        else takePhoto();
    }

    private MediaSession mediaSession;
    private long lastWheelPressAt = Long.MIN_VALUE / 2;

    /**
     * Pressing the ring wheel sends MEDIA_PLAY_PAUSE. If no app holds an
     * active media session, the system passes that key on to the last player,
     * which can be an audiobook on the phone connected over Bluetooth. While the
     * camera is open we hold an active "playing" session that swallows media keys.
     */
    private void claimMediaButtons() {
        try {
            if (mediaSession == null) {
                mediaSession = new MediaSession(this, "RokidZoomRuButtons");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override public boolean onMediaButtonEvent(Intent intent) {
                        KeyEvent key = intent == null ? null
                                : (KeyEvent) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                        if (key != null && key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) {
                            int code = key.getKeyCode();
                            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY
                                    || code == KeyEvent.KEYCODE_MEDIA_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK) {
                                handleWheelPress();
                            }
                        }
                        return true;
                    }
                }, mainHandler);
            }
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE)
                    .setState(PlaybackState.STATE_PLAYING, 0L, 0f)
                    .build());
            mediaSession.setActive(true);
        } catch (RuntimeException error) {
            Log.w(TAG, "Media session unavailable", error);
        }
    }

    private void releaseMediaButtons() {
        if (mediaSession == null) return;
        try {
            mediaSession.setActive(false);
            mediaSession.release();
        } catch (RuntimeException ignored) {
        }
        mediaSession = null;
    }

    /** Wheel press from the activity key path or from the media session; never twice. */
    private void handleWheelPress() {
        long now = SystemClock.elapsedRealtime();
        mainHandler.removeCallbacks(ringRightButton);
        suppressEnterUntil = now + 500L;
        if (now - lastWheelPressAt < 400L) return;
        lastWheelPressAt = now;
        onRingWheelPress();
    }

    /** Right ring button (mouse "properties"): opens the menu; inside menus goes back. */
    private void onRingRightButton() {
        if (helpOpen) closeHelp();
        else if (settingsOpen) closeSettings();
        else if (actionsOpen) closeActions();
        else if (recording) setStatus(Lang.t("Стоп записи: нажать колесо", "Stop recording: press the wheel"));
        else openActions();
    }

    /** The right ring button sends a bare ENTER; the wheel press sends PLAY_PAUSE + ENTER.
     *  Wait briefly so a PLAY_PAUSE arriving just after the ENTER can cancel it. */
    private final Runnable ringRightButton = new Runnable() {
        @Override public void run() { onRingRightButton(); }
    };

    static boolean isRingDevice(KeyEvent event) {
        InputDevice d = event.getDevice();
        String name = d == null ? null : d.getName();
        return name != null && name.toUpperCase(java.util.Locale.ROOT).contains("RGR");
    }

    private void onTouchLongPress() {
        if (helpOpen) closeHelp();
        else if (actionsOpen) closeActions();
        else if (settingsOpen) closeSettings();
        else if (recording) stopVideo();
        else openActions();
    }

    // ---------------------------------------------------------------- action menu (hold 1 s)

    private void openActions() {
        if (recording) return;
        actionsOpen = true;
        actionItem = ACT_SETTINGS;
        statusLabel.setVisibility(View.GONE);
        showActions();
    }

    private void closeActions() {
        if (!actionsOpen) return;
        actionsOpen = false;
        menuPanel.setVisibility(View.GONE);
        updateHint();
    }

    private void moveAction(int direction) {
        actionItem = (actionItem + (direction >= 0 ? 1 : ACT_COUNT - 1)) % ACT_COUNT;
        showActions();
    }

    private void showActions() {
        updateHint();
        StringBuilder sb = new StringBuilder(Lang.t("МЕНЮ\n", "MENU\n"));
        for (int i = 0; i < ACT_COUNT; i++) {
            sb.append(i == actionItem ? "▶ " : "  ").append(actionName(i)).append('\n');
        }
        sb.append(Lang.t("крутить колесо: выбрать · нажать: выполнить\nправая кнопка: закрыть · «Назад»: выйти", "turn wheel: select · press: run\nright button: close · Back: exit"));
        menuPanel.setText(sb.toString());
        menuPanel.setVisibility(View.VISIBLE);
    }

    private static String actionName(int item) {
        switch (item) {
            case ACT_SETTINGS: return Lang.t("Настройки фото и видео", "Photo and video settings");
            case ACT_VIDEO: return Lang.t("Записать видео", "Record video");
            case ACT_HELP: return Lang.t("Справка", "Help");
            case ACT_LANGUAGE: return Lang.menuLabel();
            case ACT_EXIT: return Lang.t("Выйти из приложения", "Exit the app");
            default: return Lang.t("Отмена", "Cancel");
        }
    }

    private static String helpText() {
        return Lang.english ? HELP_EN : HELP_RU;
    }

    /** Switches the on-screen language at once and stays in the menu. */
    private void switchLanguage() {
        Lang.english = !Lang.english;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("english", Lang.english).apply();
        lastFileInfo = null; // built with the units of the old language
        helpPanel.setText(helpText());
        batteryLabel.setText(BatteryDisplay.label(batteryPercent, batteryCharging));
        updateZoomUi();
        showActions();
    }

    private void runAction(int item) {
        if (item == ACT_LANGUAGE) {
            switchLanguage();
            return;
        }
        closeActions();
        if (item == ACT_VIDEO) {
            startVideo();
        } else if (item == ACT_SETTINGS) {
            openSettings();
        } else if (item == ACT_HELP) {
            openHelp(false);
        } else if (item == ACT_EXIT) {
            userLeaving = true;
            videoStartPending = false;
            finish();
        }
    }

    /** Ring scroll wheel or any pointer scroll: zoom, or move in the menus. */
    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_SCROLL &&
                (event.getSource() & InputDevice.SOURCE_CLASS_POINTER) != 0) {
            float v = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v == 0f) v = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
            if (v != 0f) {
                onKeyStep(v > 0f ? 1 : -1);
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        Log.d(TAG, "onKeyDown key=" + KeyEvent.keyCodeToString(keyCode) + " repeat=" + event.getRepeatCount());
        if (keyCode == KeyEvent.KEYCODE_NOTIFICATION) {
            lastTouchEventAt = SystemClock.elapsedRealtime();
            // Every temple/ring gesture starts with NOTIFICATION; nothing to do with it.
            return true;
        }
        // Measured on RV101 (test 1.3): one swipe forward on the temple, or one
        // wheel step forward, sends DPAD_RIGHT + DPAD_DOWN; backward sends
        // DPAD_LEFT + DPAD_UP. So RIGHT/DOWN = +1 and LEFT/UP = -1 (the old
        // RIGHT/UP mapping made each swipe cancel itself: the zoom "dance").
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.getRepeatCount() == 0) onKeyStep(1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getRepeatCount() == 0) onKeyStep(-1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            // Pressing the ring wheel sends MEDIA_PLAY_PAUSE + ENTER (test 1.3); the
            // right ring button and a temple tap send ENTER only. So PLAY_PAUSE is
            // the ring's own "photo / OK" key; swallow the ENTER that comes with it.
            if (event.getRepeatCount() == 0) handleWheelPress();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_CAMERA || keyCode == KeyEvent.KEYCODE_STEM_PRIMARY) {
            lastPhysicalButtonAt = SystemClock.elapsedRealtime();
            if (event.getRepeatCount() == 0) buttonDownAt = SystemClock.elapsedRealtime();
            else if (!longPressHandled && event.isLongPress()) {
                longPressHandled = true;
                onTouchLongPress();
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        Log.d(TAG, "onKeyUp key=" + KeyEvent.keyCodeToString(keyCode) + " longHandled=" + longPressHandled);
        if (keyCode == KeyEvent.KEYCODE_NOTIFICATION || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return true;
        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
                && SystemClock.elapsedRealtime() < suppressEnterUntil) {
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            // Some touch surfaces / the ring report a tap only as a key. If no touch
            // event was seen just now, treat the key as a tap.
            if (isRingDevice(event)) {
                mainHandler.removeCallbacks(ringRightButton);
                mainHandler.postDelayed(ringRightButton, 150L);
            } else if (lastTouchUpAt < 0L || SystemClock.elapsedRealtime() - lastTouchUpAt > 400L) {
                lastTouchEventAt = SystemClock.elapsedRealtime();
                onTap();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_CAMERA || keyCode == KeyEvent.KEYCODE_STEM_PRIMARY) {
            if (!longPressHandled) onTap();
            longPressHandled = false;
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == CAMERA_PERMISSION) {
            if (granted) openCamera();
            else setStatus(Lang.t("Нужно разрешение на камеру", "Camera permission is needed"));
        } else if (requestCode == AUDIO_PERMISSION) {
            if (granted) {
                startVideo();
            } else {
                videoStartPending = false;
                setStatus(Lang.t("Для видео нужен доступ к микрофону", "Video needs microphone access"));
            }
        }
    }

    // ---------------------------------------------------------------- layout helpers

    private void configurePreviewLayout() {
        if (previewSize == null || preview == null || root == null) return;
        int viewWidth = root.getWidth();
        int viewHeight = root.getHeight();
        if (viewWidth == 0 || viewHeight == 0) {
            root.post(layoutPreview);
            return;
        }
        int displayDegrees = rotationDegrees(getDisplay().getRotation());
        int rotation = (sensorOrientation - displayDegrees + 360) % 360;
        boolean swapped = rotation == 90 || rotation == 270;
        PreviewGeometry.Layout layout = PreviewGeometry.centerCrop(
                viewWidth, viewHeight, previewSize.getWidth(), previewSize.getHeight(), swapped);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) preview.getLayoutParams();
        if (params.width != layout.width || params.height != layout.height || params.gravity != Gravity.CENTER) {
            params.width = layout.width;
            params.height = layout.height;
            params.gravity = Gravity.CENTER;
            preview.setLayoutParams(params);
        }
        // RV101/YodaOS presents the camera buffer in the display's natural
        // orientation. Match the view to that aspect ratio and let the root crop
        // only the excess edges; never stretch width and height independently.
        preview.setTransform(new Matrix());
        float previewAspect = (float) Math.max(previewSize.getWidth(), previewSize.getHeight()) /
                Math.min(previewSize.getWidth(), previewSize.getHeight());
        overlay.setPreviewBounds((viewWidth - layout.width) / 2f, (viewHeight - layout.height) / 2f,
                layout.width, layout.height, previewAspect);
    }

    private int jpegOrientation() {
        int display = rotationDegrees(getDisplay().getRotation());
        return (sensorOrientation + display) % 360;
    }

    private static int rotationDegrees(int rotation) {
        if (rotation == Surface.ROTATION_90) return 90;
        if (rotation == Surface.ROTATION_180) return 180;
        if (rotation == Surface.ROTATION_270) return 270;
        return 0;
    }

    private static Size choosePreviewSize(Size[] sizes) {
        List<Size> candidates = new ArrayList<>();
        List<Size> hudRatioCandidates = new ArrayList<>();
        for (Size size : sizes) {
            long pixels = (long) size.getWidth() * size.getHeight();
            if (pixels <= 1920L * 1080L && pixels >= 640L * 480L) {
                candidates.add(size);
                float ratio = (float) Math.max(size.getWidth(), size.getHeight()) /
                        Math.min(size.getWidth(), size.getHeight());
                if (Math.abs(ratio - 4f / 3f) < 0.03f) hudRatioCandidates.add(size);
            }
        }
        if (candidates.isEmpty()) candidates.addAll(Arrays.asList(sizes));
        // RV101's HUD is 480x640 (3:4 portrait); a 4:3 stream also matches the
        // full 4:3 sensor, so the frame overlay shows exactly what gets saved.
        if (!hudRatioCandidates.isEmpty()) candidates = hudRatioCandidates;
        return Collections.max(candidates, BY_AREA);
    }

    private String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    private void setStatus(final String message) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (settingsOpen || helpOpen || actionsOpen) return;
                statusLabel.setText(message);
                statusLabel.setVisibility(View.VISIBLE);
                mainHandler.removeCallbacks(hideStatus);
                // Status disappears after a few seconds so it does not cover the picture.
                if (!recording) mainHandler.postDelayed(hideStatus, STATUS_VISIBLE_MS);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
