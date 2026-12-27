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
 * and streams one {@link NavMessage} per line. Two listeners run side by side, secure and
 * insecure, because the phone falls back to an insecure socket when the secure one fails.
 */
final class PhoneLink {

    interface Listener {
        /** Called on a link thread. */
        void onPhoneMessage(NavMessage m);

        /**
         * Called on a link thread.
         *
         * @param detail Russian diagnostic lines for the HUD when not connected, may be null
         */
        void onPhoneState(boolean connected, String detail);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Listener listener;
    private volatile boolean running;
    private volatile OutputStream out;
    private volatile BluetoothSocket client;
    private final Acceptor secure = new Acceptor(true);
    private final Acceptor insecure = new Acceptor(false);
    private volatile int connections;

    PhoneLink(Listener listener) {
        this.listener = listener;
    }

    void start() {
        if (running) return;
        running = true;
        secure.start();
        insecure.start();
    }

    void stop() {
        running = false;
        secure.shutdown();
        insecure.shutdown();
        closeClient(client);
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

    /** Diagnostic text shown on the HUD while no phone is connected. */
    private String diagnostics() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return "Нет Bluetooth на очках";
        if (!adapter.isEnabled()) return "Bluetooth на очках выключен";
        String name;
        try {
            name = adapter.getName();
        } catch (SecurityException e) {
            name = null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Очки: ").append(name == null ? "?" : name);
        sb.append("\nЖду мост: ").append(secure.state).append(" / ").append(insecure.state);
        if (connections > 0) sb.append("\nПодключений было: ").append(connections);
        sb.append("\nЗапустите «Мост навигации» на телефоне");
        return sb.toString();
    }

    private void report() {
        if (out == null) listener.onPhoneState(false, diagnostics());
    }

    private void handle(BluetoothSocket s) {
        // a new phone connection replaces the old one
        BluetoothSocket old = client;
        client = s;
        closeClient(old);
        try {
            OutputStream o = s.getOutputStream();
            out = o;
            connections++;
            listener.onPhoneState(true, null);
            send(new NavMessage(NavMessage.TYPE_HELLO).put(NavKeys.VERSION, NavMessage.VERSION));
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
            String line;
            while (running && (line = in.readLine()) != null) {
                NavMessage m = NavMessage.decode(line);
                if (m != null) listener.onPhoneMessage(m);
            }
        } catch (IOException e) {
            // phone gone
        }
        if (client == s) {
            client = null;
            out = null;
            closeClient(s);
            if (running) report();
        }
    }

    private static void closeClient(BluetoothSocket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (IOException ignored) {
            // already closed
        }
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            // shutdown interrupts the wait
        }
    }

    /** One listening socket (secure or insecure) with its own accept loop. */
    private final class Acceptor extends Thread {
        private final boolean isSecure;
        private volatile BluetoothServerSocket server;
        volatile String state = "…";

        Acceptor(boolean isSecure) {
            super(isSecure ? "phone-link-secure" : "phone-link-insecure");
            this.isSecure = isSecure;
        }

        void shutdown() {
            interrupt();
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

        @Override
        public void run() {
            String label = isSecure ? "защищ." : "обычн.";
            while (running) {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    state = label + " нет BT";
                    report();
                    pause(3000);
                    continue;
                }
                try {
                    if (server == null) {
                        server = isSecure
                                ? adapter.listenUsingRfcommWithServiceRecord(NavKeys.SPP_NAME, NavKeys.SPP_UUID)
                                : adapter.listenUsingInsecureRfcommWithServiceRecord(NavKeys.SPP_NAME, NavKeys.SPP_UUID);
                    }
                    state = label + " ок";
                    report();
                    BluetoothSocket s = server.accept();
                    handle(s);
                } catch (IOException e) {
                    state = label + " ошибка";
                    BluetoothServerSocket sv = server;
                    server = null;
                    if (sv != null) {
                        try {
                            sv.close();
                        } catch (IOException ignored) {
                            // reopening below
                        }
                    }
                    report();
                    pause(2000);
                } catch (SecurityException e) {
                    state = label + " нет разрешения";
                    report();
                    pause(5000);
                }
            }
        }
    }
}
