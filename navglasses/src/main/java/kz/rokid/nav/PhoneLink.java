package kz.rokid.nav;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;

import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Bluetooth RFCOMM server on the glasses. The phone bridge connects to {@link NavKeys#SPP_UUID}
 * and streams one {@link NavMessage} per line.
 */
final class PhoneLink {

    interface Listener {
        /** Called on the link thread. */
        void onPhoneMessage(NavMessage m);

        /** Called on the link thread. */
        void onPhoneState(boolean connected, String problem);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Listener listener;
    private volatile boolean running;
    private volatile BluetoothServerSocket server;
    private volatile BluetoothSocket socket;
    private volatile OutputStream out;
    private Thread thread;

    PhoneLink(Listener listener) {
        this.listener = listener;
    }

    void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "phone-link");
        thread.start();
    }

    void stop() {
        running = false;
        closeQuietly();
        if (thread != null) thread.interrupt();
    }

    boolean send(NavMessage m) {
        OutputStream o = out;
        if (o == null) return false;
        try {
            synchronized (this) {
                o.write((m.encode() + "\n").getBytes(UTF8));
                o.flush();
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void loop() {
        while (running) {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                listener.onPhoneState(false, "нет Bluetooth");
                sleep(5000);
                continue;
            }
            if (!adapter.isEnabled()) {
                listener.onPhoneState(false, "Bluetooth выключен");
                sleep(3000);
                continue;
            }
            try {
                if (server == null) server = adapter.listenUsingRfcommWithServiceRecord(NavKeys.SPP_NAME, NavKeys.SPP_UUID);
                BluetoothSocket s = server.accept();
                socket = s;
                out = s.getOutputStream();
                listener.onPhoneState(true, null);
                send(new NavMessage(NavMessage.TYPE_HELLO).put(NavKeys.VERSION, NavMessage.VERSION));
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
                String line;
                while (running && (line = in.readLine()) != null) {
                    NavMessage m = NavMessage.decode(line);
                    if (m != null) listener.onPhoneMessage(m);
                }
            } catch (IOException e) {
                // phone gone; listen again
                closeServerIfBroken();
            } catch (SecurityException e) {
                listener.onPhoneState(false, "нет разрешения Bluetooth");
                sleep(5000);
            }
            closeClient();
            if (running) listener.onPhoneState(false, null);
            sleep(500);
        }
    }

    private void closeServerIfBroken() {
        BluetoothServerSocket sv = server;
        if (socket == null && sv != null) {
            // accept() failed rather than the client: reopen the server socket
            try {
                sv.close();
            } catch (IOException ignored) {
                // closing anyway
            }
            server = null;
        }
    }

    private void closeClient() {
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

    private void closeQuietly() {
        closeClient();
        BluetoothServerSocket sv = server;
        server = null;
        if (sv != null) {
            try {
                sv.close();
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
