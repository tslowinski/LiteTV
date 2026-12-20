package io.github.tslowinski.litetv.pilot

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONObject

/**
 * Tiny LAN receiver: POST /notify, header X-Token, JSON {"title","text"}.
 * 204 stored, 403 bad token or non-private peer, 404 other request, 413 body over 4 KB, 400 bad body.
 * One connection at a time; that is plenty for a few home devices.
 */
internal class NotifyServer(ctx: Context, private val listener: Listener) {
    fun interface Listener { fun onNotify(title: String, text: String) }

    private val ctx: Context = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var server: ServerSocket? = null
    @Volatile private var stopped = false
    private var deadline = 0L   // only touched by the server thread

    fun start() {
        if (server != null) return
        val t = Thread({ loop() }, "notify-server")
        t.isDaemon = true
        t.start()
    }

    fun stop() {
        stopped = true
        val s = server
        server = null
        if (s != null) try { s.close() } catch (ignored: IOException) { }
    }

    private fun loop() {
        var s: ServerSocket? = null
        // The port can still be held briefly after a restart; retry for ~10 s.
        var attempt = 0
        while (s == null && !stopped && attempt < 5) {
            try {
                s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(PORT))
            } catch (e: IOException) {
                try { s?.close() } catch (ignored: IOException) { }
                s = null
                Log.w("LiteTV Pilot", "notify server bind failed: $e")
                try { Thread.sleep(2000) } catch (ie: InterruptedException) { return }
            }
            attempt++
        }
        if (s == null) return
        server = s
        if (stopped) { stop(); return }   // stop() ran before the socket existed
        while (!stopped) {
            try {
                s.accept().use { c ->
                    deadline = System.currentTimeMillis() + REQUEST_MS
                    c.soTimeout = 1000
                    handle(c)
                    // Let the client read the reply: closing with unread body bytes sends a reset.
                    c.shutdownOutput()
                    deadline = Math.min(deadline, System.currentTimeMillis() + 1000)
                    val input = c.getInputStream()
                    val sink = ByteArray(4096)
                    var total = 0
                    while (total < 65536) {
                        val n = read(input, sink, 0, sink.size)
                        if (n <= 0) break
                        total += n
                    }
                }
            } catch (e: IOException) {
                if (stopped) break
            } catch (e: RuntimeException) {
                if (stopped) break
                Log.w("LiteTV Pilot", "notify request failed", e)
            }
        }
        try { s.close() } catch (ignored: IOException) { }
    }

    /** read() that gives up once the request deadline has passed. */
    private fun read(input: InputStream, b: ByteArray, off: Int, len: Int): Int {
        while (true) {
            if (System.currentTimeMillis() > deadline) throw IOException("request too slow")
            try { return input.read(b, off, len) } catch (e: SocketTimeoutException) { /* check deadline */ }
        }
    }

    private fun read(input: InputStream): Int {
        val one = ByteArray(1)
        val n = read(input, one, 0, 1)
        return if (n < 0) -1 else one[0].toInt() and 0xff
    }

    private fun handle(c: Socket) {
        val input = c.getInputStream()
        val out = c.getOutputStream()
        if (!isPrivate(c.inetAddress)) { reply(out, 403); return }
        val requestLine = readLine(input) ?: return
        var token: String? = null
        var length = -1
        var headers = 0
        while (true) {
            val h = readLine(input)
            if (h == null || h.isEmpty()) break
            if (++headers > MAX_HEADERS) { reply(out, 400); return }
            val i = h.indexOf(':')
            if (i < 0) continue
            val k = h.substring(0, i).trim().lowercase(Locale.ROOT)
            val v = h.substring(i + 1).trim()
            if (k == "x-token") token = v
            else if (k == "content-length") length = try { v.toInt() } catch (e: NumberFormatException) { -1 }
        }
        val p = requestLine.split(" ")
        if (p.size < 2 || p[0] != "POST" || p[1] != "/notify") { reply(out, 404); return }
        val want = NotifyStore.token(ctx).toByteArray(StandardCharsets.UTF_8)
        if (token == null || !MessageDigest.isEqual(want, token.toByteArray(StandardCharsets.UTF_8))) { reply(out, 403); return }
        if (length > MAX_BODY) { reply(out, 413); return }
        if (length < 0) { reply(out, 400); return }
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            val n = read(input, body, got, length - got)
            if (n < 0) { reply(out, 400); return }
            got += n
        }
        var title: String
        var text: String
        try {
            val o = JSONObject(decode(body))
            title = o.optString("title", "").trim()
            text = o.optString("text", "").trim()
        } catch (e: Exception) { reply(out, 400); return }
        if (title.isEmpty() && text.isEmpty()) { reply(out, 400); return }
        if (title.isEmpty()) { title = text; text = "" }
        NotifyStore.add(ctx, title, text)
        reply(out, 204)
        val t = title
        val x = text
        main.post { if (!stopped) listener.onNotify(t, x) }
    }

    /** Reads one CRLF-terminated header line (max 1 KB). */
    private fun readLine(input: InputStream): String? {
        val b = ByteArrayOutputStream()
        var ch: Int
        while (true) {
            ch = read(input)
            if (ch == -1 || ch == '\n'.code) break
            if (ch != '\r'.code) b.write(ch)
            if (b.size() > 1024) throw IOException("header too long")
        }
        if (ch == -1 && b.size() == 0) return null   // connection closed
        return b.toString("ISO-8859-1")
    }

    companion object {
        const val PORT = 8765
        private const val MAX_BODY = 4096
        private const val MAX_HEADERS = 32
        private const val REQUEST_MS = 5000L   // whole request, so a slow sender can't hold the line

        /** UTF-8 as sent by most devices; Windows tools often send Windows-1250 (Polish), so fall back to it. */
        fun decode(body: ByteArray): String =
                try {
                    StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(body)).toString()
                } catch (e: CharacterCodingException) {
                    String(body, Charset.forName("windows-1250"))
                }

        private fun isPrivate(a: InetAddress): Boolean {
            val b = a.address
            if (b.size != 4) return a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress
            val x = b[0].toInt() and 0xff
            val y = b[1].toInt() and 0xff
            return x == 10 || x == 127 || (x == 172 && y >= 16 && y <= 31) || (x == 192 && y == 168)
        }

        private fun reply(out: OutputStream, code: Int) {
            val reason = when (code) {
                204 -> "No Content"; 403 -> "Forbidden"; 404 -> "Not Found"
                413 -> "Payload Too Large"; else -> "Bad Request"
            }
            out.write("HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII))
            out.flush()
        }
    }
}
