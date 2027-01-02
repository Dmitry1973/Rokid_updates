package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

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
 * Bluetooth RFCOMM server on the phone; the glasses connect to it.
 *
 * The phone is the server because the glasses firmware does not accept incoming RFCOMM
 * connections from the phone (0.1 tried that and never connected), while outgoing
 * connections from the glasses to a bonded phone work (same layout as Rokid-Maps).
 * Secure and insecure listeners run side by side; the glasses try insecure first.
 */
final class GlassesLink {

    interface Listener {
        /** Called on a link thread. */
        void onGlassesMessage(NavMessage m);

        /**
         * Called on a link thread.
         *
         * @param detail human-readable state in Russian for the status screen
         */
        void onGlassesState(boolean connected, String detail);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Listener listener;
    private volatile boolean running;
    private volatile OutputStream out;
    private volatile BluetoothSocket client;
    private volatile String clientName;
    private final Acceptor secure = new Acceptor(true);
    private final Acceptor insecure = new Acceptor(false);

    GlassesLink(Listener listener) {
        this.listener = listener;
    }

    boolean isConnected() {
        return out != null;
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

    /** Sends one message; returns false if not connected. Safe from any thread. */
    /** Name of the glasses on the current connection (for the status text); null if unknown. */
    volatile String connectedName;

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
            closeClient(client);
            return false;
        }
    }

    private void report() {
        if (out != null) return;
        String s = secure.state;
        String i = insecure.state;
        String detail;
        if (s.startsWith("ок") || i.startsWith("ок")) {
            detail = Lang.t("жду подключения очков (откройте «Навигация» на очках)", "waiting for the glasses (open «Navigation» on the glasses)");
        } else {
            detail = Lang.t("не могу открыть Bluetooth-порт: ", "can't open the Bluetooth port: ") + s + " / " + i;
        }
        listener.onGlassesState(false, detail);
    }

    private void handle(BluetoothSocket s) {
        BluetoothSocket old = client;
        client = s;
        closeClient(old);
        String name;
        try {
            name = s.getRemoteDevice().getName();
        } catch (SecurityException e) {
            name = null;
        }
        clientName = name;
        connectedName = name;
        try {
            out = s.getOutputStream();
            listener.onGlassesState(true, Lang.t("подключены", "connected") + (name != null ? " (" + name + ")" : ""));
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
            String line;
            while (running && (line = in.readLine()) != null) {
                NavMessage m = NavMessage.decode(line);
                if (m != null) listener.onGlassesMessage(m);
            }
        } catch (IOException e) {
            // glasses gone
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
            super(isSecure ? "glasses-link-secure" : "glasses-link-insecure");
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
            while (running) {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null) {
                    listener.onGlassesState(false, Lang.t("на телефоне нет Bluetooth", "the phone has no Bluetooth"));
                    pause(5000);
                    continue;
                }
                if (!adapter.isEnabled()) {
                    listener.onGlassesState(false, Lang.t("Bluetooth на телефоне выключен", "Bluetooth is off on the phone"));
                    pause(3000);
                    continue;
                }
                try {
                    if (server == null) {
                        server = isSecure
                                ? adapter.listenUsingRfcommWithServiceRecord(NavKeys.SPP_NAME + "S", NavKeys.SPP_UUID)
                                : adapter.listenUsingInsecureRfcommWithServiceRecord(NavKeys.SPP_NAME, NavKeys.SPP_UUID);
                    }
                    state = "ок";
                    report();
                    BluetoothSocket s = server.accept();
                    handle(s);
                } catch (IOException e) {
                    state = Lang.t("ошибка ", "error ") + (e.getMessage() == null ? "" : e.getMessage());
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
                    state = "нет разрешения";
                    listener.onGlassesState(false, Lang.t("нет разрешения «Устройства поблизости» для моста", "no «Nearby devices» permission for the bridge"));
                    pause(5000);
                }
            }
        }
    }
}
