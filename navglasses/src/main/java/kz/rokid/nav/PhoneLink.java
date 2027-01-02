package kz.rokid.nav;

import kz.rokid.navshared.Lang;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Bluetooth RFCOMM client on the glasses: connects to the phone bridge, which listens on
 * {@link NavKeys#SPP_UUID}. Tries every bonded phone (major class PHONE), or every bonded
 * device if none is marked as a phone, and retries every few seconds.
 */
final class PhoneLink {

    interface Listener {
        /** Called on the link thread. */
        void onPhoneMessage(NavMessage m);

        /**
         * Called on the link thread.
         *
         * @param detail Russian diagnostic lines for the HUD when not connected, may be null
         */
        void onPhoneState(boolean connected, String detail);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final long RETRY_MS = 4000;

    private final Listener listener;
    private volatile boolean running;
    /** Bumped on every start, so a loop left over from before a stop/start ends for good. */
    private volatile int generation;
    private final ThreadLocal<Integer> myGeneration = new ThreadLocal<Integer>();
    private volatile BluetoothSocket socket;
    private volatile OutputStream out;
    private Thread thread;
    private int attempts;

    PhoneLink(Listener listener) {
        this.listener = listener;
    }

    void start() {
        if (running) return;
        running = true;
        final int gen = ++generation;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                myGeneration.set(gen);
                loop();
            }
        }, "phone-link");
        thread.start();
    }

    private boolean alive() {
        Integer g = myGeneration.get();
        return running && (g == null || g == generation);
    }

    boolean isRunning() {
        return running;
    }

    void stop() {
        running = false;
        closeSocket();
        if (thread != null) thread.interrupt();
    }

    boolean send(NavMessage m) {
        OutputStream o = out;
        if (o == null) return false;
        // the bridge follows the language set on the glasses (texts, speech, recognition)
        if (!NavMessage.TYPE_ASR_DATA.equals(m.type())) m.put(NavKeys.LANG, Lang.english ? "en" : "ru");
        try {
            synchronized (this) {
                o.write((m.encode() + "\n").getBytes(UTF8));
                o.flush();
            }
            return true;
        } catch (IOException e) {
            closeSocket();
            return false;
        }
    }

    private void loop() {
        while (alive()) {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                listener.onPhoneState(false, Lang.t("Нет Bluetooth на очках", "No Bluetooth on the glasses"));
                pause(5000);
                continue;
            }
            if (!adapter.isEnabled()) {
                listener.onPhoneState(false, Lang.t("Bluetooth на очках выключен", "Bluetooth is off on the glasses"));
                pause(3000);
                continue;
            }
            List<BluetoothDevice> phones;
            try {
                adapter.cancelDiscovery();
                phones = candidates(adapter.getBondedDevices());
            } catch (SecurityException e) {
                listener.onPhoneState(false, Lang.t("Нет разрешения Bluetooth", "No Bluetooth permission"));
                pause(5000);
                continue;
            }
            if (phones.isEmpty()) {
                listener.onPhoneState(false, Lang.t("Нет сопряжённого телефона", "No paired phone"));
                pause(RETRY_MS);
                continue;
            }
            attempts++;
            String lastError = null;
            String lastName = null;
            for (BluetoothDevice d : phones) {
                if (!alive()) break;
                lastName = name(d);
                BluetoothSocket s;
                try {
                    s = connect(d);
                } catch (IOException e) {
                    lastError = e.getMessage();
                    continue;
                }
                if (!alive()) { // stopped while connecting
                    try {
                        s.close();
                    } catch (IOException ignored) {
                        // closing anyway
                    }
                    break;
                }
                session(s, lastName);
                attempts = 0;
                lastError = Lang.t("связь прервалась", "link lost");
            }
            if (alive()) {
                StringBuilder sb = new StringBuilder();
                sb.append(Lang.t("Ищу телефон: ", "Looking for the phone: ")).append(lastName == null ? "?" : lastName);
                if (phones.size() > 1) sb.append(Lang.t(" и ещё ", " and ")).append(phones.size() - 1);
                sb.append(Lang.t("\nПопытка ", "\nAttempt ")).append(attempts);
                if (lastError != null) {
                    sb.append(": ").append(lastError.length() > 40 ? lastError.substring(0, 40) : lastError);
                }
                listener.onPhoneState(false, sb.toString());
            }
            pause(RETRY_MS);
        }
    }

    private void session(BluetoothSocket s, String phoneName) {
        socket = s;
        try {
            out = s.getOutputStream();
            listener.onPhoneState(true, null);
            send(new NavMessage(NavMessage.TYPE_HELLO).put(NavKeys.VERSION, NavMessage.VERSION));
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
            String line;
            while (alive() && (line = in.readLine()) != null) {
                NavMessage m = NavMessage.decode(line);
                if (m != null) listener.onPhoneMessage(m);
            }
        } catch (IOException e) {
            // phone gone
        }
        if (socket == s) {
            closeSocket();
        } else {
            try {
                s.close(); // a newer session owns the fields
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }

    /** Bonded phones first; if none is marked as a phone, every bonded device. */
    static List<BluetoothDevice> candidates(Set<BluetoothDevice> bonded) {
        List<BluetoothDevice> phones = new ArrayList<BluetoothDevice>();
        List<BluetoothDevice> all = new ArrayList<BluetoothDevice>();
        if (bonded == null) return phones;
        for (BluetoothDevice d : bonded) {
            all.add(d);
            BluetoothClass c = d.getBluetoothClass();
            if (c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE) phones.add(d);
        }
        return phones.isEmpty() ? all : phones;
    }

    /** Insecure first (no pairing prompt), then secure. */
    private BluetoothSocket connect(BluetoothDevice d) throws IOException {
        IOException first = null;
        for (int i = 0; i < 2 && alive(); i++) {
            BluetoothSocket s = null;
            try {
                s = i == 0 ? d.createInsecureRfcommSocketToServiceRecord(NavKeys.SPP_UUID)
                        : d.createRfcommSocketToServiceRecord(NavKeys.SPP_UUID);
                s.connect();
                return s;
            } catch (IOException e) {
                if (first == null) first = e;
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                        // closing a failed socket
                    }
                }
            }
        }
        throw first != null ? first : new IOException("stopped");
    }

    private static String name(BluetoothDevice d) {
        try {
            String n = d.getName();
            return n != null ? n : d.getAddress();
        } catch (SecurityException e) {
            return "?";
        }
    }

    private void closeSocket() {
        out = null;
        BluetoothSocket s = socket;
        socket = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            // stop() interrupts the wait
        }
    }
}
