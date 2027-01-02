package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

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

    private boolean shownEnglish;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (Lang.english != shownEnglish) { // switched on the glasses while this screen is open
                recreate();
                return;
            }
            renderStatus();
            renderTransit();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // the language is chosen on the glasses; the bridge keeps the last one
        if (!BridgeService.running) Lang.english = getSharedPreferences(BridgeService.PREFS, MODE_PRIVATE).getBoolean("english", false);
        shownEnglish = Lang.english;
        setTitle(Lang.t("Мост навигации", "Navigation bridge"));
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(Lang.t("Мост навигации для Rokid", "Navigation bridge for Rokid"));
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
        resetRouteButton.setText(Lang.t("Сбросить маршрут", "Reset route"));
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
        auto.setText(Lang.t("Запускать мост сам (после перезагрузки, обновления и при подключении очков)", "Start the bridge by itself (after a reboot, an update and when the glasses connect)"));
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
        transitGet.setText(Lang.t("Обновить линии Баку из OSM (~10 МБ трафика, лучше по Wi-Fi)", "Update Baku lines from OSM (~10 MB of data, Wi-Fi is better)"));
        transitGet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TransitData.updateBaku(MainActivity.this);
                renderTransit();
            }
        });
        root.addView(transitGet);
        Button delTransit = delTransitButton = new Button(this);
        delTransit.setText(Lang.t("Удалить скачанные обновления линий", "Delete downloaded line updates"));
        delTransit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(Lang.t("Удалить скачанные обновления линий? Встроенные линии Баку останутся.", "Delete downloaded line updates? The built-in Baku lines stay."))
                        .setPositiveButton(Lang.t("Удалить", "Delete"), new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                TransitData.deleteAll(MainActivity.this);
                                renderTransit();
                            }
                        })
                        .setNegativeButton(Lang.t("Отмена", "Cancel"), null)
                        .show();
            }
        });
        root.addView(delTransit);

        battery = new Button(this);
        battery.setText(Lang.t("Снять ограничения батареи (для автозапуска)", "Remove battery limits (for auto start)"));
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askBatteryExemption();
            }
        });
        root.addView(battery);

        overlay = new Button(this);
        overlay.setText(Lang.t("Разрешить «Поверх других приложений» (OsmAnd с очков)", "Allow «Display over other apps» (OsmAnd from the glasses)"));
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

        root.addView(label(Lang.t("Маршрут текстом, как голосом: «Абая 10» или «от аэропорта до отеля Ибис». ", "Route by text, as by voice: «Abay 10» or «from the airport to the Ibis hotel». ")
                + Lang.t("Место выбираете на очках. Без очков ищет OsmAnd.", "You choose the place on the glasses. Without glasses OsmAnd searches.")));
        query = new EditText(this);
        query.setSingleLine(true);
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        query.setImeOptions(EditorInfo.IME_ACTION_GO);
        query.setHint(Lang.t("например: Абая 10", "e.g. Abay 10"));
        root.addView(query);

        // one button per row: his large phone font must fit
        query.setHorizontallyScrolling(false); // wraps a long route, keeps the «Go» key
        query.setMaxLines(3);
        root.addView(goButton(Lang.t("Пешком", "On foot"), NavKeys.PROFILE_WALK));
        root.addView(goButton(Lang.t("На машине", "By car"), NavKeys.PROFILE_CAR));
        root.addView(goButton(Lang.t("Транспорт", "Transit"), NavKeys.PROFILE_TRANSIT));

        buildAreaSection(root);

        TextView help = label(Lang.t("Как пользоваться:\n", "How to use:\n")
                + Lang.t("1. Нажмите «Запустить мост» один раз. Дальше мост запускается сам: после перезагрузки ", "1. Press «Start bridge» once. Then the bridge starts by itself: after a phone reboot ")
                + Lang.t("телефона и при подключении очков (если сняты ограничения батареи).\n", "and when the glasses connect (if the battery limits are removed).\n")
                + Lang.t("2. На очках откройте приложение «Навигация»: очки сами подключатся к телефону.\n", "2. Open the «Navigation» app on the glasses: they connect to the phone by themselves.\n")
                + Lang.t("3. Постройте маршрут в OsmAnd и нажмите «Старт» (или введите адрес здесь).\n", "3. Build a route in OsmAnd and press «Start» (or type an address here).\n")
                + Lang.t("Первый раз OsmAnd спросит разрешение. Если не спросил: OsmAnd → Меню → Плагины → ", "The first time OsmAnd asks for permission. If not: OsmAnd → Menu → Plugins → ")
                + Lang.t("«Мост навигации» → включить и разрешить «Навигация» и «Моя позиция».", "«Мост навигации» → enable it and allow «Navigation» and «My position»."));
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
        transitGet.setText(TransitData.busy ? Lang.t("Обновляю линии Баку…", "Updating Baku lines…") : Lang.t("Обновить линии Баку из OSM (~10 МБ трафика, лучше по Wi-Fi)", "Update Baku lines from OSM (~10 MB of data, Wi-Fi is better)"));
        delTransitButton.setVisibility(b > 0 && !TransitData.busy ? View.VISIBLE : View.GONE);
        transitInfo.setText(Lang.t("Транспорт (линии OSM, только на телефоне): ", "Transit (OSM lines, phone only): ")
                + (b == 0 ? Lang.t("скачанных обновлений нет", "no downloaded updates") : Lang.t("скачано ", "downloaded ") + (b < 1024 * 1024 ? (b + 1023) / 1024 + Lang.t(" КБ", " KB") : String.format(java.util.Locale.US, Lang.t("%.1f МБ", "%.1f MB"), b / 1048576.0)))
                + "\n" + TransitData.dataInfo(this)
                + Lang.t("\nРасписания (сначала, если есть сеть): Transitous, источники данных: ", "\nTimetables (first, when online): Transitous, data sources: ") + kz.rokid.navshared.Transitous.SOURCES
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
        title.setText(Lang.t("Офлайн-карты для очков", "Offline maps for the glasses"));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(20), 0, 0);
        root.addView(title);
        root.addView(label(Lang.t("Город или место (пусто — вокруг меня):", "City or place (empty = around me):")));
        areaPlace = new EditText(this);
        areaPlace.setSingleLine(true);
        areaPlace.setHint(Lang.t("например: Баку", "e.g. Baku"));
        root.addView(areaPlace);
        root.addView(label(Lang.t("Название (необязательно):", "Name (optional):")));
        areaName = new EditText(this);
        areaName.setSingleLine(true);
        root.addView(areaName);
        root.addView(label(Lang.t("Радиус вокруг центра:", "Radius around the centre:")));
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
        root.addView(label(Lang.t("Сохранённые районы:", "Saved areas:")));
        areaList = new LinearLayout(this);
        areaList.setOrientation(LinearLayout.VERTICAL);
        root.addView(areaList);
    }

    private void renderRadius() {
        for (int i = 0; i < RADII.length; i++) {
            int side = RADII[i] * 2;
            radiusButtons[i].setText((i == radiusIndex ? "● " : "") + RADII[i] + Lang.t(" км\n~", " km\n~") + side * side + Lang.t(" км²", " km²"));
        }
    }

    private void renderAreas() {
        BakuMap.installAsync(this);
        areaGo.setText(AreaDownloader.busy ? Lang.t("Остановить загрузку", "Stop download") : Lang.t("Скачать район", "Download area"));
        String st = BakuMap.status.length() > 0 ? BakuMap.status : AreaDownloader.status;
        areaStatus.setText(st == null || st.length() == 0
                ? Lang.t("Скачивайте дома по Wi-Fi: 5 км ≈ 100 км², это десятки МБ и 10–30 минут.", "Download at home over Wi-Fi: 5 km ≈ 100 km², tens of MB and 10–30 minutes.") : st);
        AreaStore store = AreaStore.get(this);
        long now = System.currentTimeMillis();
        if (store.version() == shownAreaVersion && now - areaListAt < 5000) return;
        shownAreaVersion = store.version();
        areaListAt = now;
        areaList.removeAllViews();
        List<AreaStore.Area> list = store.list();
        if (list.isEmpty()) {
            areaList.addView(label(Lang.t("пока нет", "none yet")));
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
            t.setText((builtin ? BakuMap.shownName() : a.name) + (builtin ? "" : Lang.t(" — радиус ", " — radius ") + a.radiusKm + Lang.t(" км", " km")) + ", " + have + Lang.t(" из ", " of ") + a.tiles.size() + Lang.t(" км², ", " km², ")
                    + String.format(Locale.US, "%.1f", bytes / 1048576.0) + Lang.t(" МБ, ", " MB, ")
                    + (builtin ? BakuMap.credit() : date)
                    + (a.complete ? "" : builtin ? Lang.t(" (распаковывается)", " (unpacking)") : Lang.t(" (не докачан)", " (incomplete)")));
            row.addView(t);
            LinearLayout buttons = new LinearLayout(this);
            if (!builtin && (!a.complete || have < a.tiles.size())) {
                Button more = new Button(this);
                more.setText(Lang.t("Докачать", "Resume"));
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
            del.setText(Lang.t("Удалить", "Delete"));
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setMessage(Lang.t("Удалить офлайн-карту «", "Delete the offline map «") + (builtin ? BakuMap.shownName() : a.name) + "»?")
                            .setPositiveButton(Lang.t("Удалить", "Delete"), new DialogInterface.OnClickListener() {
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
                            .setNegativeButton(Lang.t("Отмена", "Cancel"), null)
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
        startStop.setText(BridgeService.running ? Lang.t("Остановить мост", "Stop bridge") : Lang.t("Запустить мост", "Start bridge"));
        resetRouteButton.setVisibility(BridgeService.running && BridgeService.hasRoute ? View.VISIBLE : View.GONE);
        StringBuilder sb = new StringBuilder();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        boolean btOn = adapter != null && adapter.isEnabled();
        boolean perm = Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        check(sb, btOn, btOn ? Lang.t("Bluetooth включён", "Bluetooth on") : Lang.t("Bluetooth выключен: включите его", "Bluetooth off: turn it on"));
        check(sb, perm, perm ? Lang.t("Разрешение «Устройства поблизости» есть", "«Nearby devices» permission granted")
                : Lang.t("Нет разрешения «Устройства поблизости»: Настройки → Приложения → Мост навигации → Разрешения", "No «Nearby devices» permission: Settings → Apps → Мост навигации → Permissions"));
        check(sb, BridgeService.running, BridgeService.running ? Lang.t("Мост запущен", "Bridge running") : Lang.t("Мост остановлен: нажмите «Запустить мост»", "Bridge stopped: press «Start bridge»"));
        boolean unrestricted = isBatteryUnrestricted();
        check(sb, unrestricted, unrestricted ? Lang.t("Автозапуск: батарея без ограничений", "Auto start: battery unrestricted")
                : Lang.t("Для автозапуска снимите ограничения батареи (кнопка ниже)", "For auto start remove the battery limits (button below)"));
        battery.setVisibility(unrestricted ? View.GONE : View.VISIBLE);
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        check(sb, mic, mic ? Lang.t("Микрофон: можно (распознавание голоса с очков)", "Microphone: allowed (voice from the glasses)")
                : Lang.t("Нет разрешения «Микрофон»: нужно для маршрута голосом с очков", "No «Microphone» permission: needed for voice routes from the glasses"));
        boolean canOverlay = Settings.canDrawOverlays(this);
        check(sb, canOverlay, canOverlay ? Lang.t("Поверх других приложений: можно (OsmAnd откроется с очков)", "Display over other apps: allowed (OsmAnd opens from the glasses)")
                : Lang.t("Разрешите «Поверх других приложений», чтобы очки могли открыть OsmAnd (кнопка ниже)", "Allow «Display over other apps» so the glasses can open OsmAnd (button below)"));
        overlay.setVisibility(canOverlay ? View.GONE : View.VISIBLE);
        if (BridgeService.running) {
            check(sb, BridgeService.glassesConnected, Lang.t("Очки: ", "Glasses: ") + BridgeService.statusGlasses);
            boolean osmOk = BridgeService.osmandOk;
            check(sb, osmOk, "OsmAnd: " + BridgeService.statusOsmAnd);
            if (osmOk) {
                boolean dataOk = !(BridgeService.statusOsmAndData.contains("НЕТ ДОСТУПА") || BridgeService.statusOsmAndData.contains("NO ACCESS"));
                check(sb, dataOk, BridgeService.statusOsmAndData);
            }
            sb.append(Lang.t("\nПодсказка: ", "\nGuidance: ")).append(BridgeService.statusGuidance);
            sb.append(Lang.t("\nКарта: ", "\nMap: ")).append(BridgeService.statusMap);
            sb.append(Lang.t("\nГолос: ", "\nVoice: ")).append(PhoneAsr.status);
            sb.append(Lang.t("\nПрофиль OsmAnd: ", "\nOsmAnd profile: ")).append(BridgeService.statusOsmProfile);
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
