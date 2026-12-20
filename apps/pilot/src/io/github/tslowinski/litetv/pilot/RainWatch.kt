package io.github.tslowinski.litetv.pilot

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * EN: Rain and snow alert for the bell and the ticker. Every 30 minutes, from 7:00 to 23:00, it fetches an
 *     8-hour forecast from Open-Meteo for the place the home screen reported, and posts "Deszcz od 15:00 · 70%"
 *     once per spell of wet weather. The same rule as the screensaver's alert in the launcher.
 * PL: Alert deszczu i śniegu dla dzwonka i tickera. Co 30 minut, od 7:00 do 23:00, pobiera z Open-Meteo prognozę
 *     na 8 godzin dla miejsca podanego przez ekran główny i wysyła „Deszcz od 15:00 · 70%” raz na każdy okres
 *     opadów. Ta sama reguła co alert wygaszacza w launcherze.
 */
internal class RainWatch(ctx: Context, private val listener: NotifyServer.Listener) {
    private val ctx: Context = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var timer: ScheduledExecutorService? = null

    fun start() {
        if (timer != null) return
        val t = Executors.newSingleThreadScheduledExecutor { r ->
            val th = Thread(r, "rain-watch")
            th.isDaemon = true
            th.priority = Thread.MIN_PRIORITY
            th
        }
        timer = t
        t.scheduleWithFixedDelay({ check() }, 1, CHECK_MIN, TimeUnit.MINUTES)
    }

    fun stop() {
        timer?.shutdownNow()
        timer = null
    }

    private fun check() {
        try {
            val p = prefs(ctx)
            val lat = p.getString("lat", null)
            val lon = p.getString("lon", null)
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (lat == null || hour >= QUIET_FROM || hour < QUIET_TO) return
            val w = get("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon +
                    "&current=weather_code&hourly=weather_code,precipitation_probability,precipitation" +
                    "&forecast_hours=8&timezone=auto")
            val nowCode = w.getJSONObject("current").getInt("weather_code")
            val alert = alert(w, nowCode, Date())
            val notified = p.getBoolean("notified", false)
            if (alert == null) {
                // EN: Dry and nothing coming: the next spell gets its own alert. PL: Sucho i nic nie nadchodzi: kolejne opady dostaną własny alert.
                if (!wet(nowCode) && notified) p.edit().putBoolean("notified", false).apply()
                return
            }
            if (notified) return
            p.edit().putBoolean("notified", true).apply()
            NotifyStore.add(ctx, TITLE, alert)
            main.post { listener.onNotify(TITLE, alert) }
        } catch (ignored: Exception) {
            // EN: No network or a bad answer: try again at the next check. PL: Brak sieci lub zła odpowiedź: kolejna próba przy następnym sprawdzeniu.
        }
    }

    companion object {
        const val TITLE = "Pogoda"
        private const val CHECK_MIN = 30L
        private const val ALERT_HOURS = 6
        private const val QUIET_FROM = 23
        private const val QUIET_TO = 7

        private fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("rain", Context.MODE_PRIVATE)

        /** EN: From the home screen (NotifyProvider.call "location"). PL: Od ekranu głównego (NotifyProvider.call „location”). */
        fun setLocation(c: Context, arg: String?) {
            if (arg == null) return
            // EN: Like Java's split: trailing empty fields are dropped. PL: Jak split w Javie: puste pola na końcu są pomijane.
            val p = arg.split(",").dropLastWhile { it.isEmpty() }
            if (p.size != 2) return
            try {
                val lat = p[0].toDouble()
                val lon = p[1].toDouble()
                if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return
                prefs(c).edit().putString("lat", lat.toString()).putString("lon", lon.toString()).apply()
            } catch (ignored: NumberFormatException) { }
        }

        /**
         * EN: "Deszcz od 15:00 · 70%" when rain or snow starts within ALERT_HOURS while it is dry now, else null.
         * PL: „Deszcz od 15:00 · 70%”, gdy deszcz lub śnieg zacznie się w ciągu ALERT_HOURS, a teraz jest sucho; inaczej null.
         */
        fun alert(w: JSONObject, nowCode: Int, now: Date): String? {
            if (wet(nowCode)) return null
            try {
                val h = w.getJSONObject("hourly")
                val t = h.getJSONArray("time")
                val code = h.getJSONArray("weather_code")
                val rainP = h.optJSONArray("precipitation_probability")
                val rain = h.optJSONArray("precipitation")
                val nowKey = SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(now)
                var start = -1
                for (i in 0 until t.length()) if (t.getString(i).compareTo(nowKey) >= 0) { start = i; break }
                if (start < 0) return null
                val end = Math.min(t.length(), start + ALERT_HOURS + 1)
                for (i in start until end) {
                    val c = code.getInt(i)
                    val p = rainP?.optInt(i, 0) ?: 0
                    if (!wetHour(c, if (rainP == null) -1 else p, rain?.optDouble(i, 0.0) ?: 0.0)) continue
                    val what = if (snow(c)) "Śnieg" else "Deszcz"
                    val `when` = if (i == start) " w ciągu godziny" else " od " + t.getString(i).substring(11, 16)
                    return what + `when` + (if (p > 0) "  ·  $p%" else "")
                }
            } catch (ignored: Exception) { }
            return null
        }

        /** EN: WMO codes 51 and up are drizzle, rain, snow or storms. PL: Kody WMO od 51 to mżawka, deszcz, śnieg lub burze. */
        private fun wet(code: Int): Boolean = code >= 51 && code < 100

        /**
         * EN: Likely (50% and up), or forecast as wet with at least 30%; a wet code at 13% is a false alarm.
         * PL: Prawdopodobne (od 50%) albo prognozowane jako mokre przy co najmniej 30%; mokry kod przy 13% to fałszywy alarm.
         */
        private fun wetHour(code: Int, chance: Int, mm: Double): Boolean {
            val forecast = wet(code) || mm >= 0.3
            return if (chance < 0) forecast else chance >= 50 || (chance >= 30 && forecast)   // -1: not in the answer
        }

        private fun snow(code: Int): Boolean = (code in 71..77) || code == 85 || code == 86

        private fun get(url: String): JSONObject {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            try {
                c.inputStream.use { input ->
                    if (c.responseCode != 200) throw IllegalStateException("HTTP " + c.responseCode)
                    val out = ByteArrayOutputStream()
                    val b = ByteArray(8192)
                    while (true) {
                        val n = input.read(b)
                        if (n <= 0 || out.size() >= 256 * 1024) break
                        out.write(b, 0, n)
                    }
                    return JSONObject(out.toString(StandardCharsets.UTF_8.name()))
                }
            } finally {
                c.disconnect()
            }
        }
    }
}
