package kz.rokid.navbridge;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Bluetooth RFCOMM client to the glasses. The glasses app listens on {@link NavKeys#SPP_UUID};
 * this side connects, reconnects every few seconds on failure and reads lines back.
 */
final class GlassesLink {

    interface Listener {
        /** Called on the link thread. */
        void onGlassesMessage(NavMessage m);

        /**
         * Called on the link thread.
         *
         * @param detail human-readable state in Russian for the status screen
         */
        void onGlassesState(boolean connected, String detail);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Listener listener;
    private volatile String address;
    private volatile boolean running;
    private volatile BluetoothSocket socket;
    private volatile OutputStream out;
    private Thread thread;
    private volatile int attempts;

    GlassesLink(Listener listener) {
        this.listener = listener;
    }

    void setAddress(String address) {
        if (address != null && address.equals(this.address)) return;
        this.address = address;
        closeSocket(); // reconnect to the new device
    }

    boolean isConnected() {
        return out != null;
    }

    void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "glasses-link");
        thread.start();
    }

    void stop() {
        running = false;
        closeSocket();
        if (thread != null) thread.interrupt();
    }

    /** Sends one message; returns false if not connected. Safe from any thread. */
    boolean send(NavMessage m) {
        OutputStream o = out;
        if (o == null) return false;
        byte[] bytes = (m.encode() + "\n").getBytes(UTF8);
        try {
            synchronized (this) {
                o.write(bytes);
                o.flush();
            }
            return true;
        } catch (IOException e) {
            closeSocket();
            return false;
        }
    }

    private void loop() {
        while (running) {
            String addr = address;
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                listener.onGlassesState(false, "на телефоне нет Bluetooth");
                sleep(5000);
                continue;
            }
            if (!adapter.isEnabled()) {
                listener.onGlassesState(false, "Bluetooth на телефоне выключен");
                sleep(3000);
                continue;
            }
            if (addr == null) {
                listener.onGlassesState(false, "очки не выбраны в списке");
                sleep(3000);
                continue;
            }
            attempts++;
            String error;
            try {
                BluetoothDevice dev = adapter.getRemoteDevice(addr);
                adapter.cancelDiscovery();
                BluetoothSocket s = connect(dev);
                socket = s;
                out = s.getOutputStream();
                attempts = 0;
                listener.onGlassesState(true, "подключены");
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
                String line;
                while (running && (line = in.readLine()) != null) {
                    NavMessage m = NavMessage.decode(line);
                    if (m != null) listener.onGlassesMessage(m);
                }
                error = "связь прервалась";
            } catch (IOException e) {
                error = "не отвечают (" + shortMessage(e) + "). Открыто ли приложение «Навигация» на очках?";
            } catch (SecurityException e) {
                error = "нет разрешения «Устройства поблизости» для моста";
            } catch (IllegalArgumentException e) {
                error = "неверный адрес устройства";
            }
            closeSocket();
            if (running) listener.onGlassesState(false, "попытка " + attempts + ": " + error);
            sleep(4000);
        }
    }

    /** Secure RFCOMM first, then insecure (some firmwares refuse one of them). */
    private BluetoothSocket connect(BluetoothDevice dev) throws IOException {
        IOException first;
        BluetoothSocket s = dev.createRfcommSocketToServiceRecord(NavKeys.SPP_UUID);
        try {
            s.connect();
            return s;
        } catch (IOException e) {
            first = e;
            try {
                s.close();
            } catch (IOException ignored) {
                // closing a failed socket
            }
        }
        if (!running) throw first;
        BluetoothSocket s2 = dev.createInsecureRfcommSocketToServiceRecord(NavKeys.SPP_UUID);
        try {
            s2.connect();
            return s2;
        } catch (IOException e) {
            try {
                s2.close();
            } catch (IOException ignored) {
                // closing a failed socket
            }
            throw first;
        }
    }

    private static String shortMessage(Exception e) {
        String m = e.getMessage();
        if (m == null || m.length() == 0) return e.getClass().getSimpleName();
        return m.length() > 80 ? m.substring(0, 80) : m;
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

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            // stop() interrupts the wait
        }
    }
}
