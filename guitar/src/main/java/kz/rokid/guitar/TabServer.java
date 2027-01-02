package kz.rokid.guitar;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.List;

/**
 * A page for the phone or computer in the same Wi-Fi: paste a text tab, take the saved ones.
 * Runs only while its screen is open; the address holds a random code. Pure Java.
 */
final class TabServer {
    static final int PORT = 8080;
    private static final int MAX_BODY = 400000;

    interface Listener {
        /** Called on the server thread; the answer is shown on the page. */
        String onTab(String name, String text);
    }

    private final Store store;
    private final Listener listener;
    private final String code = String.valueOf(1000 + new java.security.SecureRandom().nextInt(9000));
    private volatile ServerSocket server;

    TabServer(Store store, Listener listener) {
        this.store = store;
        this.listener = listener;
    }

    void start() throws IOException {
        final ServerSocket s = new ServerSocket(PORT);
        server = s;
        new Thread(new Runnable() {
            @Override public void run() {
                while (!s.isClosed()) {
                    try {
                        Socket c = s.accept();
                        try {
                            c.setSoTimeout(5000);
                            serve(c);
                        } finally {
                            c.close();
                        }
                    } catch (IOException e) {
                        // the client left, or the screen was closed
                    } catch (RuntimeException e) {
                        // a broken request must not stop the server
                    }
                }
            }
        }, "tab-server").start();
    }

    void stop() {
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
            // closing anyway
        }
    }

    /** "192.168.1.5:8080/1234" or null without a network. */
    String address() {
        String ip = ip();
        return ip == null ? null : ip + ":" + PORT + "/" + code;
    }

    private static String ip() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (IOException ignored) {
            // no network
        } catch (RuntimeException ignored) {
            // getNetworkInterfaces() returned null
        }
        return null;
    }

    private void serve(Socket c) throws IOException {
        InputStream in = new BufferedInputStream(c.getInputStream());
        String request = line(in);
        int length = 0;
        for (String h = line(in); h.length() > 0; h = line(in)) {
            if (h.toLowerCase(java.util.Locale.US).startsWith("content-length:")) {
                length = Integer.parseInt(h.substring(15).trim());
            }
        }
        String[] r = request.split(" ");
        if (r.length < 2 || !r[1].equals("/" + code)) {
            send(c, "404 Not Found", Lang.t("<p>Проверьте адрес: в конце должен быть код с экрана очков.</p>", "<p>Check the address: it must end with the code shown on the glasses.</p>"));
            return;
        }
        String note = "";
        if (r[0].equals("POST")) {
            if (length <= 0 || length > MAX_BODY) {
                note = Lang.t("Слишком большой текст.", "The text is too long.");
            } else {
                byte[] b = new byte[length];
                int got = 0;
                while (got < length) {
                    int n = in.read(b, got, length - got);
                    if (n < 0) throw new IOException("short body");
                    got += n;
                }
                String name = "", text = "";
                for (String p : new String(b, "ISO-8859-1").split("&")) {
                    int q = p.indexOf('=');
                    if (q < 0) continue;
                    String v = URLDecoder.decode(p.substring(q + 1), "UTF-8");
                    if (p.startsWith("name=")) name = v;
                    if (p.startsWith("text=")) text = v;
                }
                note = listener.onTab(name.trim(), text);
            }
        }
        send(c, "200 OK", page(note));
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int b; (b = in.read()) >= 0 && b != '\n'; ) {
            if (b != '\r') o.write(b);
            if (o.size() > 8192) throw new IOException("long line");
        }
        return o.toString("UTF-8");
    }

    private String page(String note) {
        StringBuilder sb = new StringBuilder();
        if (note.length() > 0) sb.append("<p class=note>").append(esc(note)).append("</p>");
        sb.append("<form method=post><label>").append(Lang.t("Название", "Name"))
                .append("<input name=name maxlength=60></label>")
                .append("<label>").append(Lang.t("Таб текстом, по 6 строк", "Tab as text, 6 lines at a time"))
                .append("<textarea name=text rows=14 spellcheck=false ")
                .append("placeholder='e|--0--2--3--|'></textarea></label><button>")
                .append(Lang.t("Отправить на очки", "Send to the glasses")).append("</button></form>");
        List<Store.Entry> l = store.list();
        sb.append("<h2>").append(Lang.t("Табы на очках", "Tabs on the glasses")).append("</h2>");
        for (Store.Entry e : l) {
            Tab t = store.load(e);
            if (t != null) sb.append("<details><summary>").append(esc(e.title)).append("</summary><pre>")
                    .append(esc(t.toAscii())).append("</pre></details>");
        }
        return sb.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void send(Socket c, String status, String body) throws IOException {
        byte[] b = ("<!DOCTYPE html><html lang=" + Lang.t("ru", "en") + "><meta charset=utf-8><meta name=viewport content='width=device-width'>"
                + "<title>Guitar Muster: " + Lang.t("табы", "tabs") + "</title><style>body{font:17px sans-serif;max-width:44em;margin:1em auto;padding:0 1em;"
                + "background:#101410;color:#dfe8df}label{display:block;margin:1em 0}input,textarea{display:block;width:100%;"
                + "box-sizing:border-box;margin-top:.3em;font:16px monospace;background:#1b221b;color:inherit;border:1px solid #567;"
                + "padding:.5em}button{font:inherit;padding:.7em 1.2em}pre{overflow-x:auto;font-size:13px}summary{padding:.5em 0}"
                + ".note{border:1px solid #6c6;padding:.7em}</style><h1>" + Lang.t("Guitar Muster на очках", "Guitar Muster on the glasses") + "</h1>" + body).getBytes("UTF-8");
        String h = "HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        c.getOutputStream().write(h.getBytes("UTF-8"));
        c.getOutputStream().write(b);
        c.getOutputStream().flush();
    }
}
