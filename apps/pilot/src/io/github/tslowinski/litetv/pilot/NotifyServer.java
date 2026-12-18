package io.github.tslowinski.litetv.pilot;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Tiny LAN receiver: POST /notify, header X-Token, JSON {"title","text"}.
 * 204 stored, 403 bad token or non-private peer, 404 other request, 413 body over 4 KB, 400 bad body.
 * One connection at a time; that is plenty for a few home devices.
 */
final class NotifyServer {
    interface Listener { void onNotify(String title, String text); }

    static final int PORT = 8765;
    private static final int MAX_BODY = 4096;

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final int MAX_HEADERS = 32;
    private static final long REQUEST_MS = 5000;   // whole request, so a slow sender can't hold the line

    private volatile ServerSocket server;
    private volatile boolean stopped;
    private long deadline;   // only touched by the server thread

    NotifyServer(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (server != null) return;
        Thread t = new Thread(this::loop, "notify-server");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        stopped = true;
        ServerSocket s = server;
        server = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }

    private void loop() {
        ServerSocket s = null;
        // The port can still be held briefly after a restart; retry for ~10 s.
        for (int attempt = 0; s == null && !stopped && attempt < 5; attempt++) {
            try {
                s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(PORT));
            } catch (IOException e) {
                try { s.close(); } catch (IOException ignored) { }
                s = null;
                Log.w("LiteTV Pilot", "notify server bind failed: " + e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
        if (s == null) return;
        server = s;
        if (stopped) { stop(); return; }   // stop() ran before the socket existed
        while (!stopped) {
            try (Socket c = s.accept()) {
                deadline = System.currentTimeMillis() + REQUEST_MS;
                c.setSoTimeout(1000);
                handle(c);
                // Let the client read the reply: closing with unread body bytes sends a reset.
                c.shutdownOutput();
                deadline = Math.min(deadline, System.currentTimeMillis() + 1000);
                InputStream in = c.getInputStream();
                byte[] sink = new byte[4096];
                for (int total = 0, n; total < 65536 && (n = read(in, sink, 0, sink.length)) > 0; ) total += n;
            } catch (IOException | RuntimeException e) {
                if (stopped) break;
                if (e instanceof RuntimeException) Log.w("LiteTV Pilot", "notify request failed", e);
            }
        }
        try { s.close(); } catch (IOException ignored) { }
    }

    /** read() that gives up once the request deadline has passed. */
    private int read(InputStream in, byte[] b, int off, int len) throws IOException {
        while (true) {
            if (System.currentTimeMillis() > deadline) throw new IOException("request too slow");
            try { return in.read(b, off, len); } catch (java.net.SocketTimeoutException e) { /* check deadline */ }
        }
    }

    private int read(InputStream in) throws IOException {
        byte[] one = new byte[1];
        int n = read(in, one, 0, 1);
        return n < 0 ? -1 : one[0] & 0xff;
    }

    private void handle(Socket c) throws IOException {
        InputStream in = c.getInputStream();
        OutputStream out = c.getOutputStream();
        if (!isPrivate(c.getInetAddress())) { reply(out, 403); return; }
        String requestLine = readLine(in);
        if (requestLine == null) return;
        String token = null;
        int length = -1;
        int headers = 0;
        for (String h; (h = readLine(in)) != null && !h.isEmpty(); ) {
            if (++headers > MAX_HEADERS) { reply(out, 400); return; }
            int i = h.indexOf(':');
            if (i < 0) continue;
            String k = h.substring(0, i).trim().toLowerCase(Locale.ROOT), v = h.substring(i + 1).trim();
            if (k.equals("x-token")) token = v;
            else if (k.equals("content-length")) try { length = Integer.parseInt(v); } catch (NumberFormatException e) { length = -1; }
        }
        String[] p = requestLine.split(" ");
        if (p.length < 2 || !p[0].equals("POST") || !p[1].equals("/notify")) { reply(out, 404); return; }
        byte[] want = NotifyStore.token(ctx).getBytes(StandardCharsets.UTF_8);
        if (token == null || !MessageDigest.isEqual(want, token.getBytes(StandardCharsets.UTF_8))) { reply(out, 403); return; }
        if (length > MAX_BODY) { reply(out, 413); return; }
        if (length < 0) { reply(out, 400); return; }
        byte[] body = new byte[length];
        for (int got = 0; got < length; ) {
            int n = read(in, body, got, length - got);
            if (n < 0) { reply(out, 400); return; }
            got += n;
        }
        String title, text;
        try {
            JSONObject o = new JSONObject(decode(body));
            title = o.optString("title", "").trim();
            text = o.optString("text", "").trim();
        } catch (Exception e) { reply(out, 400); return; }
        if (title.isEmpty() && text.isEmpty()) { reply(out, 400); return; }
        if (title.isEmpty()) { title = text; text = ""; }
        NotifyStore.add(ctx, title, text);
        reply(out, 204);
        final String t = title, x = text;
        main.post(() -> { if (!stopped) listener.onNotify(t, x); });
    }

    /** UTF-8 as sent by most devices; Windows tools often send Windows-1250 (Polish), so fall back to it. */
    static String decode(byte[] body) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            return new String(body, Charset.forName("windows-1250"));
        }
    }

    private static boolean isPrivate(InetAddress a) {
        byte[] b = a.getAddress();
        if (b.length != 4) return a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress();
        int x = b[0] & 0xff, y = b[1] & 0xff;
        return x == 10 || x == 127 || (x == 172 && y >= 16 && y <= 31) || (x == 192 && y == 168);
    }

    /** Reads one CRLF-terminated header line (max 1 KB). */
    private String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int ch;
        while ((ch = read(in)) != -1 && ch != '\n') {
            if (ch != '\r') b.write(ch);
            if (b.size() > 1024) throw new IOException("header too long");
        }
        if (ch == -1 && b.size() == 0) return null;   // connection closed
        return b.toString("ISO-8859-1");
    }

    private static void reply(OutputStream out, int code) throws IOException {
        String reason = code == 204 ? "No Content" : code == 403 ? "Forbidden" : code == 404 ? "Not Found"
                : code == 413 ? "Payload Too Large" : "Bad Request";
        out.write(("HTTP/1.1 " + code + " " + reason + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }
}
