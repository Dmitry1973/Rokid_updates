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

        /** Called on the link thread. */
        void onGlassesState(boolean connected);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Listener listener;
    private volatile String address;
    private volatile boolean running;
    private volatile BluetoothSocket socket;
    private volatile OutputStream out;
    private Thread thread;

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
            if (addr == null || adapter == null || !adapter.isEnabled()) {
                sleep(3000);
                continue;
            }
            try {
                BluetoothDevice dev = adapter.getRemoteDevice(addr);
                BluetoothSocket s = dev.createRfcommSocketToServiceRecord(NavKeys.SPP_UUID);
                adapter.cancelDiscovery();
                s.connect();
                socket = s;
                out = s.getOutputStream();
                listener.onGlassesState(true);
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
                String line;
                while (running && (line = in.readLine()) != null) {
                    NavMessage m = NavMessage.decode(line);
                    if (m != null) listener.onGlassesMessage(m);
                }
            } catch (IOException e) {
                // glasses app not running or out of range: retry below
            } catch (SecurityException e) {
                // Bluetooth permission not granted yet
            } catch (IllegalArgumentException e) {
                // bad address
            }
            boolean was = out != null;
            closeSocket();
            if (was) listener.onGlassesState(false);
            sleep(4000);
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

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            // stop() interrupts the wait
        }
    }
}
