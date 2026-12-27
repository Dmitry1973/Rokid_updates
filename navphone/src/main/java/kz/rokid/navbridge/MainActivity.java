package kz.rokid.navbridge;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Phone screen: pick the glasses, start the bridge, type a destination, see the status. */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button startStop;
    private Spinner devices;
    private EditText query;
    private final List<String> addresses = new ArrayList<String>();
    private boolean spinnerReady;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            renderStatus();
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

        root.addView(label("Очки (сопряжённое Bluetooth-устройство):"));
        devices = new Spinner(this);
        root.addView(devices);

        startStop = new Button(this);
        startStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleBridge();
            }
        });
        root.addView(startStop);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        root.addView(label("Куда (адрес или место, ищет OsmAnd):"));
        query = new EditText(this);
        query.setSingleLine(true);
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        query.setImeOptions(EditorInfo.IME_ACTION_GO);
        query.setHint("например: Абая 10");
        root.addView(query);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(goButton("Пешком", "pedestrian"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(goButton("На машине", "car"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row);

        TextView help = label("Как пользоваться:\n"
                + "1. Выберите очки и нажмите «Запустить мост».\n"
                + "2. На очках откройте приложение «Навигация».\n"
                + "3. Постройте маршрут в OsmAnd и нажмите «Старт» (или введите адрес здесь).\n"
                + "Первый раз OsmAnd спросит разрешение. Если не спросил: OsmAnd → Меню → Плагины → "
                + "«Мост навигации» → включить и разрешить «Навигация».");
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
        fillDevices();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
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
        startForegroundService(new Intent(this, BridgeService.class));
    }

    private void renderStatus() {
        startStop.setText(BridgeService.running ? "Остановить мост" : "Запустить мост");
        StringBuilder sb = new StringBuilder();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        boolean btOn = adapter != null && adapter.isEnabled();
        boolean perm = Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        String saved = getSharedPreferences(BridgeService.PREFS, MODE_PRIVATE).getString(BridgeService.PREF_ADDRESS, null);
        check(sb, btOn, btOn ? "Bluetooth включён" : "Bluetooth выключен: включите его");
        check(sb, perm, perm ? "Разрешение «Устройства поблизости» есть"
                : "Нет разрешения «Устройства поблизости»: Настройки → Приложения → Мост навигации → Разрешения");
        check(sb, saved != null, saved != null ? "Очки выбраны: " + deviceName(adapter, saved)
                : "Очки не выбраны в списке выше");
        check(sb, BridgeService.running, BridgeService.running ? "Мост запущен" : "Мост остановлен: нажмите «Запустить мост»");
        if (BridgeService.running) {
            check(sb, BridgeService.glassesConnected, "Очки: " + BridgeService.statusGlasses);
            boolean osmOk = BridgeService.statusOsmAnd.startsWith("подключён");
            check(sb, osmOk, "OsmAnd: " + BridgeService.statusOsmAnd);
            sb.append("\nПодсказка: ").append(BridgeService.statusGuidance);
        }
        status.setText(sb.toString());
    }

    private static void check(StringBuilder sb, boolean ok, String text) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(ok ? "✅ " : "❌ ").append(text);
    }

    private String deviceName(BluetoothAdapter adapter, String addr) {
        try {
            if (adapter != null) {
                String n = adapter.getRemoteDevice(addr).getName();
                if (n != null) return n + " (" + addr + ")";
            }
        } catch (SecurityException ignored) {
            // no permission to read the name
        } catch (IllegalArgumentException ignored) {
            // bad address
        }
        return addr;
    }

    private void fillDevices() {
        addresses.clear();
        List<String> names = new ArrayList<String>();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        try {
            if (adapter != null) {
                for (BluetoothDevice d : adapter.getBondedDevices()) {
                    String n = d.getName();
                    addresses.add(d.getAddress());
                    names.add((n == null ? "?" : n) + "  " + d.getAddress());
                }
            }
        } catch (SecurityException e) {
            names.add("нет разрешения Bluetooth");
        }
        if (addresses.isEmpty() && names.isEmpty()) names.add("нет сопряжённых устройств");
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, names);
        spinnerReady = false;
        devices.setAdapter(a);

        SharedPreferences prefs = getSharedPreferences(BridgeService.PREFS, MODE_PRIVATE);
        String saved = prefs.getString(BridgeService.PREF_ADDRESS, null);
        int sel = saved == null ? -1 : addresses.indexOf(saved);
        if (sel < 0) {
            for (int i = 0; i < names.size() && i < addresses.size(); i++) {
                String n = names.get(i).toLowerCase(Locale.ROOT);
                if (n.contains("rokid") || n.contains("glass")) {
                    sel = i;
                    break;
                }
            }
        }
        if (sel >= 0) {
            devices.setSelection(sel);
            if (saved == null || !saved.equals(addresses.get(sel))) saveDevice(addresses.get(sel));
        }
        devices.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!spinnerReady) {
                    spinnerReady = true; // the first call is the initial selection
                    return;
                }
                if (position < addresses.size()) saveDevice(addresses.get(position));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void saveDevice(String addr) {
        getSharedPreferences(BridgeService.PREFS, MODE_PRIVATE).edit().putString(BridgeService.PREF_ADDRESS, addr).apply();
        if (BridgeService.running) {
            startService(new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_DEVICE)
                    .putExtra(BridgeService.EXTRA_ADDRESS, addr));
        }
    }

    private void askPermissions() {
        List<String> need = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 31) {
            need.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) need.add("android.permission.POST_NOTIFICATIONS");
        List<String> missing = new ArrayList<String>();
        for (String p : need) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        fillDevices();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
