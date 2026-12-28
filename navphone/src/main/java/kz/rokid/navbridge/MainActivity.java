package kz.rokid.navbridge;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import kz.rokid.navshared.NavKeys;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import android.app.AlertDialog;
import android.content.DialogInterface;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Phone screen: pick the glasses, start the bridge, type a destination, see the status. */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button startStop;
    private Button resetRouteButton;
    private Button battery;
    private Button overlay;
    private EditText areaPlace;
    private EditText areaName;
    private Button areaGo;
    private TextView areaStatus;
    private TextView transitInfo;
    private Button transitGet, delTransitButton;
    private LinearLayout areaList;
    private final Button[] radiusButtons = new Button[4];
    private static final int[] RADII = {2, 5, 10, 15};
    private int radiusIndex = 1;
    private int shownAreaVersion = -1;
    private long areaListAt;
    private EditText query;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            renderStatus();
            renderTransit();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Мост навигации для Rokid");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);


        startStop = new Button(this);
        startStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleBridge();
            }
        });
        root.addView(startStop);
        resetRouteButton = new Button(this);
        resetRouteButton.setText("Сбросить маршрут");
        resetRouteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // ends the route on the glasses, our line and OsmAnd's navigation; it does not come back
                startService(new Intent(MainActivity.this, BridgeService.class).setAction(BridgeService.ACTION_RESET_ROUTE));
                resetRouteButton.setVisibility(View.GONE);
            }
        });
        resetRouteButton.setVisibility(View.GONE);
        root.addView(resetRouteButton);

        final android.widget.CheckBox auto = new android.widget.CheckBox(this);
        auto.setText("Запускать мост сам (после перезагрузки, обновления и при подключении очков)");
        auto.setChecked(getSharedPreferences(BridgeService.PREFS, MODE_PRIVATE)
                .getBoolean(BridgeService.PREF_AUTOSTART, true));
        auto.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                getSharedPreferences(BridgeService.PREFS, MODE_PRIVATE).edit()
                        .putBoolean(BridgeService.PREF_AUTOSTART, on).apply();
            }
        });
        root.addView(auto);


        // public transport lines (OSM) live on the phone only; show their size, allow deleting
        transitInfo = label("");
        transitInfo.setAutoLinkMask(android.text.util.Linkify.WEB_URLS); // the Transitous sources link opens
        root.addView(transitInfo);
        transitGet = new Button(this);
        transitGet.setText("Обновить линии Баку из OSM (~10 МБ трафика, лучше по Wi-Fi)");
        transitGet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TransitData.updateBaku(MainActivity.this);
                renderTransit();
            }
        });
        root.addView(transitGet);
        Button delTransit = delTransitButton = new Button(this);
        delTransit.setText("Удалить скачанные обновления линий");
        delTransit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage("Удалить скачанные обновления линий? Встроенные линии Баку останутся.")
                        .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                TransitData.deleteAll(MainActivity.this);
                                renderTransit();
                            }
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }
        });
        root.addView(delTransit);

        battery = new Button(this);
        battery.setText("Снять ограничения батареи (для автозапуска)");
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askBatteryExemption();
            }
        });
        root.addView(battery);

        overlay = new Button(this);
        overlay.setText("Разрешить «Поверх других приложений» (OsmAnd с очков)");
        overlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (RuntimeException e) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                }
            }
        });
        root.addView(overlay);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        root.addView(label("Маршрут текстом, как голосом: «Абая 10» или «от аэропорта до отеля Ибис». "
                + "Место выбираете на очках. Без очков ищет OsmAnd."));
        query = new EditText(this);
        query.setSingleLine(true);
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        query.setImeOptions(EditorInfo.IME_ACTION_GO);
        query.setHint("например: Абая 10");
        root.addView(query);

        // one button per row: his large phone font must fit
        query.setHorizontallyScrolling(false); // wraps a long route, keeps the «Go» key
        query.setMaxLines(3);
        root.addView(goButton("Пешком", NavKeys.PROFILE_WALK));
        root.addView(goButton("На машине", NavKeys.PROFILE_CAR));
        root.addView(goButton("Транспорт", NavKeys.PROFILE_TRANSIT));

        buildAreaSection(root);

        TextView help = label("Как пользоваться:\n"
                + "1. Нажмите «Запустить мост» один раз. Дальше мост запускается сам: после перезагрузки "
                + "телефона и при подключении очков (если сняты ограничения батареи).\n"
                + "2. На очках откройте приложение «Навигация»: очки сами подключатся к телефону.\n"
                + "3. Постройте маршрут в OsmAnd и нажмите «Старт» (или введите адрес здесь).\n"
                + "Первый раз OsmAnd спросит разрешение. Если не спросил: OsmAnd → Меню → Плагины → "
                + "«Мост навигации» → включить и разрешить «Навигация» и «Моя позиция».");
        help.setPadding(0, dp(16), 0, 0);
        root.addView(help);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        askPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
        if (BridgeService.running) {
            // re-enter the foreground while visible, so the bridge may use the microphone path
            try {
                startForegroundService(new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_FOREGROUND));
            } catch (RuntimeException ignored) {
                // not allowed right now; the next visit retries
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }

    private void renderTransit() {
        if (transitInfo == null) return;
        long b = TransitData.bytes(this);
        String st = TransitData.status;
        transitGet.setEnabled(!TransitData.busy);
        transitGet.setText(TransitData.busy ? "Обновляю линии Баку…" : "Обновить линии Баку из OSM (~10 МБ трафика, лучше по Wi-Fi)");
        delTransitButton.setVisibility(b > 0 && !TransitData.busy ? View.VISIBLE : View.GONE);
        transitInfo.setText("Транспорт (линии OSM, только на телефоне): "
                + (b == 0 ? "скачанных обновлений нет" : "скачано " + (b < 1024 * 1024 ? (b + 1023) / 1024 + " КБ" : String.format(java.util.Locale.US, "%.1f МБ", b / 1048576.0)))
                + "\n" + TransitData.dataInfo(this)
                + "\nРасписания (сначала, если есть сеть): Transitous, источники данных: " + kz.rokid.navshared.Transitous.SOURCES
                + (st.length() > 0 ? "\n" + st : ""));
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    private Button goButton(String text, final String profile) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String q = query.getText().toString().trim();
                if (q.length() == 0) return;
                if (!BridgeService.running) startBridge();
                Intent i = new Intent(MainActivity.this, BridgeService.class)
                        .setAction(BridgeService.ACTION_GO)
                        .putExtra(BridgeService.EXTRA_QUERY, q)
                        .putExtra(BridgeService.EXTRA_PROFILE, profile);
                startForegroundService(i);
            }
        });
        return b;
    }

    private void toggleBridge() {
        if (BridgeService.running) {
            startService(new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_STOP));
        } else {
            startBridge();
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                renderStatus();
            }
        }, 300);
    }

    private void startBridge() {
        startForegroundService(new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_FOREGROUND));
    }

    private void buildAreaSection(LinearLayout root) {
        TextView title = new TextView(this);
        title.setText("Офлайн-карты для очков");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(20), 0, 0);
        root.addView(title);
        root.addView(label("Город или место (пусто — вокруг меня):"));
        areaPlace = new EditText(this);
        areaPlace.setSingleLine(true);
        areaPlace.setHint("например: Баку");
        root.addView(areaPlace);
        root.addView(label("Название (необязательно):"));
        areaName = new EditText(this);
        areaName.setSingleLine(true);
        root.addView(areaName);
        root.addView(label("Радиус вокруг центра:"));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < RADII.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    radiusIndex = idx;
                    renderRadius();
                }
            });
            radiusButtons[i] = b;
            row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(row);
        renderRadius();
        areaGo = new Button(this);
        areaGo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (AreaDownloader.busy) {
                    startService(new Intent(MainActivity.this, BridgeService.class)
                            .setAction(BridgeService.ACTION_AREA_CANCEL));
                } else {
                    startForegroundService(new Intent(MainActivity.this, BridgeService.class)
                            .setAction(BridgeService.ACTION_AREA_DOWNLOAD)
                            .putExtra(BridgeService.EXTRA_PLACE, areaPlace.getText().toString())
                            .putExtra(BridgeService.EXTRA_NAME, areaName.getText().toString())
                            .putExtra(BridgeService.EXTRA_RADIUS, RADII[radiusIndex]));
                }
            }
        });
        root.addView(areaGo);
        areaStatus = new TextView(this);
        areaStatus.setTextSize(14);
        root.addView(areaStatus);
        root.addView(label("Сохранённые районы:"));
        areaList = new LinearLayout(this);
        areaList.setOrientation(LinearLayout.VERTICAL);
        root.addView(areaList);
    }

    private void renderRadius() {
        for (int i = 0; i < RADII.length; i++) {
            int side = RADII[i] * 2;
            radiusButtons[i].setText((i == radiusIndex ? "● " : "") + RADII[i] + " км\n~" + side * side + " км²");
        }
    }

    private void renderAreas() {
        BakuMap.installAsync(this);
        areaGo.setText(AreaDownloader.busy ? "Остановить загрузку" : "Скачать район");
        String st = BakuMap.status.length() > 0 ? BakuMap.status : AreaDownloader.status;
        areaStatus.setText(st == null || st.length() == 0
                ? "Скачивайте дома по Wi-Fi: 5 км ≈ 100 км², это десятки МБ и 10–30 минут." : st);
        AreaStore store = AreaStore.get(this);
        long now = System.currentTimeMillis();
        if (store.version() == shownAreaVersion && now - areaListAt < 5000) return;
        shownAreaVersion = store.version();
        areaListAt = now;
        areaList.removeAllViews();
        List<AreaStore.Area> list = store.list();
        if (list.isEmpty()) {
            areaList.addView(label("пока нет"));
            return;
        }
        File dir = new File(getFilesDir(), "tiles");
        for (final AreaStore.Area a : list) {
            long bytes = 0;
            int have = 0;
            for (String t : a.tiles) {
                File f = new File(dir, "t_" + t + ".txt");
                if (f.exists()) {
                    bytes += f.length();
                    have++;
                }
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            TextView t = new TextView(this);
            t.setTextSize(15);
            String date = new java.text.SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(new java.util.Date(a.created));
            boolean builtin = BakuMap.AREA_ID.equals(a.id);
            t.setText(a.name + (builtin ? "" : " — радиус " + a.radiusKm + " км") + ", " + have + " из " + a.tiles.size() + " км², "
                    + String.format(Locale.US, "%.1f", bytes / 1048576.0) + " МБ, "
                    + (builtin ? BakuMap.CREDIT : date)
                    + (a.complete ? "" : builtin ? " (распаковывается)" : " (не докачан)"));
            row.addView(t);
            LinearLayout buttons = new LinearLayout(this);
            if (!builtin && (!a.complete || have < a.tiles.size())) {
                Button more = new Button(this);
                more.setText("Докачать");
                more.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (AreaDownloader.busy) return;
                        startForegroundService(new Intent(MainActivity.this, BridgeService.class)
                                .setAction(BridgeService.ACTION_AREA_DOWNLOAD)
                                .putExtra(BridgeService.EXTRA_AREA_ID, a.id)
                                .putExtra(BridgeService.EXTRA_NAME, a.name)
                                .putExtra(BridgeService.EXTRA_RADIUS, a.radiusKm)
                                .putExtra("lat", a.lat).putExtra("lon", a.lon));
                    }
                });
                buttons.addView(more);
            }
            Button del = new Button(this);
            del.setText("Удалить");
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setMessage("Удалить офлайн-карту «" + a.name + "»?")
                            .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    if (BridgeService.running) {
                                        startService(new Intent(MainActivity.this, BridgeService.class)
                                                .setAction(BridgeService.ACTION_AREA_DELETE)
                                                .putExtra(BridgeService.EXTRA_AREA_ID, a.id));
                                    } else {
                                        for (String tile : AreaStore.get(MainActivity.this).remove(a.id)) {
                                            new File(new File(getFilesDir(), "tiles"), "t_" + tile + ".txt").delete();
                                        }
                                    }
                                }
                            })
                            .setNegativeButton("Отмена", null)
                            .show();
                }
            });
            buttons.addView(del);
            row.addView(buttons);
            areaList.addView(row);
        }
    }

    private void renderStatus() {
        renderAreas();
        startStop.setText(BridgeService.running ? "Остановить мост" : "Запустить мост");
        resetRouteButton.setVisibility(BridgeService.running && BridgeService.hasRoute ? View.VISIBLE : View.GONE);
        StringBuilder sb = new StringBuilder();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        boolean btOn = adapter != null && adapter.isEnabled();
        boolean perm = Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        check(sb, btOn, btOn ? "Bluetooth включён" : "Bluetooth выключен: включите его");
        check(sb, perm, perm ? "Разрешение «Устройства поблизости» есть"
                : "Нет разрешения «Устройства поблизости»: Настройки → Приложения → Мост навигации → Разрешения");
        check(sb, BridgeService.running, BridgeService.running ? "Мост запущен" : "Мост остановлен: нажмите «Запустить мост»");
        boolean unrestricted = isBatteryUnrestricted();
        check(sb, unrestricted, unrestricted ? "Автозапуск: батарея без ограничений"
                : "Для автозапуска снимите ограничения батареи (кнопка ниже)");
        battery.setVisibility(unrestricted ? View.GONE : View.VISIBLE);
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        check(sb, mic, mic ? "Микрофон: можно (распознавание голоса с очков)"
                : "Нет разрешения «Микрофон»: нужно для маршрута голосом с очков");
        boolean canOverlay = Settings.canDrawOverlays(this);
        check(sb, canOverlay, canOverlay ? "Поверх других приложений: можно (OsmAnd откроется с очков)"
                : "Разрешите «Поверх других приложений», чтобы очки могли открыть OsmAnd (кнопка ниже)");
        overlay.setVisibility(canOverlay ? View.GONE : View.VISIBLE);
        if (BridgeService.running) {
            check(sb, BridgeService.glassesConnected, "Очки: " + BridgeService.statusGlasses);
            boolean osmOk = BridgeService.statusOsmAnd.startsWith("подключён");
            check(sb, osmOk, "OsmAnd: " + BridgeService.statusOsmAnd);
            if (osmOk) {
                boolean dataOk = !BridgeService.statusOsmAndData.contains("НЕТ ДОСТУПА");
                check(sb, dataOk, BridgeService.statusOsmAndData);
            }
            sb.append("\nПодсказка: ").append(BridgeService.statusGuidance);
            sb.append("\nКарта: ").append(BridgeService.statusMap);
            sb.append("\nГолос: ").append(PhoneAsr.status);
            sb.append("\nПрофиль OsmAnd: ").append(BridgeService.statusOsmProfile);
        }
        status.setText(sb.toString());
    }

    private static void check(StringBuilder sb, boolean ok, String text) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(ok ? "✅ " : "❌ ").append(text);
    }

    private boolean isBatteryUnrestricted() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void askBatteryExemption() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private void askPermissions() {
        List<String> need = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 31) {
            need.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) need.add("android.permission.POST_NOTIFICATIONS");
        List<String> missing = new ArrayList<String>();
        for (String p : need) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        renderStatus();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
