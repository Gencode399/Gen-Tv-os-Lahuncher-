package tv.gen.os.system;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * A one-page web form that lives on the TV while a QR code is on screen. The phone talks to the TV
 * directly over the home network, nothing goes through a server of ours.
 *
 * <p>The page only answers under a random path from the QR code, accepts one submission and
 * disappears as soon as the screen that opened it closes.
 */
public final class PairServer {
    public static final class Field {
        final String name;
        final String label;
        final String value;
        final boolean secret;
        final boolean optional;

        public Field(String name, String label, String value) {
            this(name, label, value, false, false);
        }

        /** A secret field is not shown while it is typed; an optional one may stay empty. */
        public Field(String name, String label, String value, boolean secret, boolean optional) {
            this.name = name;
            this.label = label;
            this.value = value;
            this.secret = secret;
            this.optional = optional;
        }
    }

    public interface Listener {
        /** Called on the main thread, at most once. */
        void onSubmit(Map<String, String> form);
    }

    private static final int MAX_REQUEST = 32 * 1024;

    private final String title;
    private final List<Field> fields;
    private final Listener listener;
    /** Where the phone companion APK lives on the internet, shown as a download button. */
    private final String apkUrl;
    /** A gentv:// deep link that pairs the installed phone app without typing anything. */
    private final String linkUrl;
    private final String path;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private volatile ServerSocket socket;
    private boolean submitted;

    public PairServer(String title, List<Field> fields, Listener listener) {
        this(title, fields, listener, null, null);
    }

    public PairServer(String title, List<Field> fields, Listener listener, String apkUrl, String linkUrl) {
        this.title = title;
        this.fields = fields;
        this.listener = listener;
        this.apkUrl = apkUrl;
        this.linkUrl = linkUrl;
        byte[] token = new byte[9];
        new SecureRandom().nextBytes(token);
        path = "/" + Base64.encodeToString(token, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    /** Starts listening and returns the address for the QR code, or null without a local network. */
    public String start() {
        InetAddress address = localAddress();
        if (address == null) return null;
        try {
            socket = new ServerSocket(0, 8, address);
        } catch (IOException e) {
            return null;
        }
        final ServerSocket server = socket;
        Thread accept = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket client = server.accept();
                    client.setSoTimeout(5000);
                    workers.execute(() -> serve(client));
                } catch (IOException | RejectedExecutionException e) {
                    if (server.isClosed()) return;
                }
            }
        }, "gen-pair");
        accept.setDaemon(true);
        accept.start();
        return "http://" + address.getHostAddress() + ":" + server.getLocalPort() + path;
    }

    public void stop() {
        ServerSocket s = socket;
        socket = null;
        workers.shutdown();
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // Already closed.
            }
        }
    }

    private static InetAddress localAddress() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isPointToPoint()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a;
                }
            }
        } catch (IOException ignored) {
            // No usable interface.
        }
        return null;
    }

    private void serve(Socket client) {
        try (Socket c = client) {
            InputStream in = c.getInputStream();
            OutputStream out = c.getOutputStream();
            String head = readHead(in);
            String[] request = head.split("\r\n", 2)[0].split(" ");
            if (request.length < 2 || !same(request[1], path)) {
                reply(out, "404 Not Found", "");
                return;
            }
            if (request[0].equals("GET")) {
                reply(out, "200 OK", page(false));
            } else if (request[0].equals("POST")) {
                int length = contentLength(head);
                if (length < 0 || length > MAX_REQUEST) {
                    reply(out, "413 Payload Too Large", "");
                    return;
                }
                byte[] body = new byte[length];
                int got = 0;
                while (got < length) {
                    int n = in.read(body, got, length - got);
                    if (n < 0) return;
                    got += n;
                }
                Map<String, String> form = parse(new String(body, StandardCharsets.UTF_8));
                reply(out, "200 OK", page(true));
                deliver(form);
            } else {
                reply(out, "405 Method Not Allowed", "");
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // A dropped or malformed connection must not disturb the TV.
        }
    }

    private void deliver(Map<String, String> form) {
        synchronized (this) {
            if (submitted) return;
            submitted = true;
        }
        main.post(() -> {
            if (socket != null) listener.onSubmit(form);
        });
    }

    private static boolean same(String a, String b) {
        return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int b = in.read();
            if (b < 0 || head.size() > 8192) throw new IOException("bad request");
            head.write(b);
            state = b == (state % 2 == 0 ? '\r' : '\n') ? state + 1 : (b == '\r' ? 1 : 0);
        }
        return head.toString("UTF-8");
    }

    private static int contentLength(String head) {
        for (String line : head.split("\r\n")) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                try {
                    return Integer.parseInt(line.substring(15).trim());
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static Map<String, String> parse(String body) throws IOException {
        Map<String, String> form = new HashMap<>();
        for (String pair : body.split("&")) {
            int at = pair.indexOf('=');
            if (at > 0) form.put(URLDecoder.decode(pair.substring(0, at), "UTF-8"), URLDecoder.decode(pair.substring(at + 1), "UTF-8"));
        }
        return form;
    }

    private static void reply(OutputStream out, String status, String html) throws IOException {
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n"
                + "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private String page(boolean sent) {
        StringBuilder s = new StringBuilder();
        s.append("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>Gen TV OS</title><style>")
                .append("body{margin:0;min-height:100vh;display:grid;place-items:center;background:radial-gradient(120% 90% at 20% 0,#12343d 0%,#0b2027 45%,#081419 100%);color:#fff;font:17px/1.45 system-ui,sans-serif;padding:24px 0}")
                .append("form{box-sizing:border-box;width:min(92vw,420px);padding:28px;border-radius:32px;background:#ffffff1a;border:1px solid #ffffff40;box-shadow:0 24px 60px #00000055}")
                .append("h1{font-size:24px;margin:0 0 20px}label{display:block;margin:0 0 16px;color:#ffffffb3}")
                .append("input{box-sizing:border-box;width:100%;margin-top:6px;padding:15px 18px;border-radius:18px;border:0;background:#ffffff26;color:#fff;font:inherit}")
                .append("button{width:100%;padding:16px;border:0;border-radius:99px;background:#fff;color:#0b0c0e;font:600 17px system-ui;cursor:pointer}")
                .append(".act{display:block;text-align:center;margin-top:10px;padding:15px 18px;border-radius:99px;border:1px solid #ffffff55;color:#fff;text-decoration:none;font:600 15px system-ui}")
                .append(".act.main{background:#75c9f2;border-color:#75c9f2;color:#0b0c0e}")
                .append(".note{margin:18px 0 0;font-size:13px;color:#ffffff8c;text-align:center}")
                .append("input:focus-visible,button:focus-visible,.act:focus-visible{outline:3px solid #7fdcea}</style><form method=post><h1>")
                .append(escape(title)).append("</h1>");
        if (sent) {
            s.append("<p style='font-size:44px;margin:0'>&#10003;</p>");
        } else {
            for (Field f : fields) {
                s.append("<label>").append(escape(f.label)).append("<input").append(f.optional ? "" : " required")
                        .append(f.secret ? " type=password" : " autocapitalize=none autocorrect=off").append(" name='").append(escape(f.name))
                        .append("' value='").append(escape(f.value)).append("'></label>");
            }
            s.append("<button>OK</button>");
        }
        // The phone companion is one tap away: scan this page, download, open, and the app pairs itself.
        if (apkUrl != null && !apkUrl.isEmpty()) {
            s.append("<a class='act main' href='").append(escape(apkUrl)).append("'>Telefon uygulamasını indir · Download the phone app</a>");
        }
        if (linkUrl != null && !linkUrl.isEmpty()) {
            s.append("<a class='act' href='").append(escape(linkUrl)).append("'>Uygulamada aç · Open in the Gen app</a>");
            s.append("<p class='note'>Uygulama kuruluysa buraya dokunmak TV'ye bağlar.</p>");
        }
        return s.append("</form>").toString();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;");
    }
}
