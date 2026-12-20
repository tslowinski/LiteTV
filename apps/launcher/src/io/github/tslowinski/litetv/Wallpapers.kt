package io.github.tslowinski.litetv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.ConnectivityManager
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * EN: Landmark photos for the home screen and the screensaver. A few ship inside the app; the rest
 *     are listed in assets/wallpapers/online.tsv and downloaded from Wikimedia Commons once, slowly
 *     and one at a time, into the app's own storage (about 250 KB each). After that they work
 *     offline. Entries are "asset:<path>" or "file:<path>".
 * PL: Zdjęcia zabytków dla ekranu głównego i wygaszacza. Kilka jest w aplikacji; reszta jest na
 *     liście assets/wallpapers/online.tsv i pobiera się z Wikimedia Commons raz, powoli, po jednym,
 *     do pamięci aplikacji (około 250 KB każde). Potem działają bez internetu. Wpisy to
 *     "asset:<ścieżka>" albo "file:<ścieżka>".
 */
internal object Wallpapers {
    private const val LIST = "wallpapers/online.tsv"      // kind, Commons file, place, author, license
    private const val CREDITS = "wallpapers/credits.tsv"  // path, place, author, license
    private var captions: MutableMap<String, String>? = null
    private const val AGENT = "LiteTV-Launcher/1.0 (https://github.com/tslowinski/LiteTV)"
    private const val W = 1920
    private const val H = 1080
    private const val PAUSE_MS = 4000L                     // between downloads, to be gentle with Commons
    private val syncing = AtomicBoolean()

    /** Bundled and downloaded photos for "day" or "night". */
    @JvmStatic
    fun list(c: Context, set: String): Array<String> {
        val out = ArrayList<String>()
        try {
            c.assets.list("wallpapers/$set")?.forEach { out.add("asset:wallpapers/$set/$it") }
        } catch (ignored: IOException) {
        }
        val files = dir(c, set).listFiles { _, n -> n.endsWith(".jpg") }
        if (files != null) {
            files.sort()
            for (f in files) out.add("file:" + f.absolutePath)
        }
        return out.toTypedArray()
    }

    @JvmStatic
    fun decode(c: Context, entry: String): Bitmap? {
        val o = BitmapFactory.Options()
        o.inPreferredConfig = Bitmap.Config.RGB_565
        return try {
            val input: InputStream = if (entry.startsWith("file:")) FileInputStream(entry.substring(5))
            else c.assets.open(entry.substring(6))
            input.use { BitmapFactory.decodeStream(it, null, o) }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * EN: "Place · author, license" for a photo, or "" if unknown. Shown on the screensaver, which
     *     also gives the credit the CC BY licences ask for.
     * PL: "Miejsce · autor, licencja" dla zdjęcia albo "", jeśli nieznane. Widoczne na wygaszaczu,
     *     co przy okazji daje podpis autora wymagany przez licencje CC BY.
     */
    @JvmStatic
    @Synchronized
    fun caption(c: Context, entry: String): String {
        val map = captions ?: HashMap<String, String>().also { m ->
            captions = m
            read(c, CREDITS) { f -> if (f.size >= 4) m["asset:wallpapers/" + f[0]] = text(f[1], f[2], f[3]) }
            read(c, LIST) { f -> if (f.size >= 5) m[name(f[1])] = text(f[2], f[3], f[4]) }
        }
        val key = if (entry.startsWith("file:")) File(entry.substring(5)).name else entry
        return map[key] ?: ""
    }

    private fun text(place: String, author: String, license: String): String =
        "$place  ·  fot. $author, $license"

    private fun read(c: Context, asset: String, row: (List<String>) -> Unit) {
        try {
            BufferedReader(InputStreamReader(c.assets.open(asset), StandardCharsets.UTF_8)).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (!line.startsWith("#") && line.isNotEmpty()) row(line.splitLikeJava('\t'))
                }
            }
        } catch (ignored: IOException) {
        }
    }

    /**
     * EN: Start the download in the background if photos are missing. Only on an unmetered network;
     *     stops at the first refusal and tries again next time.
     * PL: Uruchamia pobieranie w tle, jeśli brakuje zdjęć. Tylko w sieci bez limitu; przerywa przy
     *     pierwszej odmowie i próbuje następnym razem.
     */
    @JvmStatic
    @Suppress("DEPRECATION")
    fun sync(context: Context) {
        val c = context.applicationContext
        val cm = c.getSystemService(ConnectivityManager::class.java)
        if (cm == null || cm.activeNetworkInfo == null || !cm.activeNetworkInfo!!.isConnected
            || cm.isActiveNetworkMetered) return
        if (!syncing.compareAndSet(false, true)) return
        val t = Thread({
            try {
                run(c)
            } catch (ignored: Exception) {
            } finally {
                syncing.set(false)
            }
        }, "wallpaper-sync")
        t.priority = Thread.MIN_PRIORITY
        t.start()
    }

    private fun run(c: Context) {
        val wanted = HashSet<String>()
        BufferedReader(InputStreamReader(c.assets.open(LIST), StandardCharsets.UTF_8)).use { r ->
            while (true) {
                val line = r.readLine() ?: break
                val f = line.splitLikeJava('\t')
                if (f.size < 2 || line.startsWith("#") || !(f[0] == "day" || f[0] == "night")) continue
                val out = File(dir(c, f[0]), name(f[1]))
                wanted.add(out.absolutePath)
                if (out.exists()) continue
                if (!download(f[1], out)) return
                Thread.sleep(PAUSE_MS)
            }
        }
        // EN: Drop photos that were taken off the list. PL: Usuwa zdjęcia zdjęte z listy.
        for (set in arrayOf("day", "night")) {
            dir(c, set).listFiles()?.forEach { f -> if (!wanted.contains(f.absolutePath)) f.delete() }
        }
    }

    /** One photo: a 1920 px wide copy from Commons, cropped to 1920x1080 and saved as JPEG. */
    private fun download(title: String, out: File): Boolean {
        var http: HttpURLConnection? = null
        try {
            val url = "https://commons.wikimedia.org/wiki/Special:FilePath/" +
                URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("+", "%20") + "?width=" + W
            http = URL(url).openConnection() as HttpURLConnection
            http.setRequestProperty("User-Agent", AGENT)
            http.connectTimeout = 15000
            http.readTimeout = 30000
            if (http.responseCode == 404) return true       // gone from Commons: skip it
            if (http.responseCode != 200) return false      // 429 and the like: stop for now
            val src = http.inputStream.use { BitmapFactory.decodeStream(it) } ?: return true
            val dst = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val s = Math.max(W.toFloat() / src.width, H.toFloat() / src.height)
            val cw = Math.round(W / s)
            val ch = Math.round(H / s)
            val x = (src.width - cw) / 2
            val y = (src.height - ch) / 2
            Canvas(dst).drawBitmap(src, Rect(x, y, x + cw, y + ch), Rect(0, 0, W, H), Paint(Paint.FILTER_BITMAP_FLAG))
            src.recycle()
            val tmp = File(out.path + ".part")
            FileOutputStream(tmp).use { fo -> dst.compress(Bitmap.CompressFormat.JPEG, 85, fo) }
            dst.recycle()
            return tmp.renameTo(out)
        } catch (e: Exception) {
            return false
        } finally {
            http?.disconnect()
        }
    }

    private fun dir(c: Context, set: String): File {
        val d = File(c.filesDir, "wallpapers/$set")
        d.mkdirs()
        return d
    }

    /**
     * EN: Stable file name for a Commons title. Must stay identical to the Java version so photos
     *     already downloaded on a TV keep their names after an update.
     * PL: Stała nazwa pliku dla tytułu z Commons. Musi być taka sama jak w wersji Java, żeby zdjęcia
     *     już pobrane na telewizor zachowały nazwy po aktualizacji.
     */
    private fun name(title: String): String = String.format("%08x.jpg", title.hashCode())
}

/**
 * EN: String.split as Java does it for one literal character: trailing empty fields are dropped.
 * PL: String.split tak jak w Javie dla jednego znaku: puste pola na końcu są pomijane.
 */
internal fun String.splitLikeJava(delimiter: Char): List<String> {
    if (indexOf(delimiter) < 0) return listOf(this)
    return split(delimiter).dropLastWhile { it.isEmpty() }
}
