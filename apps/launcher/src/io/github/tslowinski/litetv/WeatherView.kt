package io.github.tslowinski.litetv

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Weather next to the clock: now, plus day/night temperatures for the next three days.
 * Data from Open-Meteo (no account or key). The town comes from config.xml and is looked up once;
 * only its coordinates are sent. The last answer is kept so the block shows straight away.
 */
internal class WeatherView(c: Context, private val texts: Texts) : LinearLayout(c) {
    fun interface Texts {
        fun make(sp: Float, weight: Int, color: Int): TextView
    }

    private val prefs: SharedPreferences = c.getSharedPreferences("weather", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    // A city set on the TV (Ustawienia > Miasto pogody) wins over the built-in default.
    private var city: String = prefs.getString("city_manual", c.getString(R.string.weather_city))!!.trim()
    private val nowIcon: ImageView
    private val nowTemp: TextView
    private val nowText: TextView
    private val days: LinearLayout
    @Volatile private var fetchedAt = 0L
    @Volatile private var fetching = false

    init {
        orientation = HORIZONTAL

        // Now: same three lines as the clock block (label, big number, small caption) so they line up.
        val now = LinearLayout(c)
        now.orientation = VERTICAL
        val label = texts.make(10f, 500, 0xB3FFFFFF.toInt())
        label.text = "TERAZ"
        label.letterSpacing = 0.25f
        label.setSingleLine(true)
        label.setShadowLayer(dp(10f).toFloat(), 0f, dp(1f).toFloat(), 0xB3000000.toInt())
        now.addView(label, LayoutParams(-2, -2))
        val top = LinearLayout(c)
        top.gravity = Gravity.CENTER_VERTICAL
        nowIcon = ImageView(c)
        nowIcon.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        top.addView(nowIcon, LayoutParams(dp(52f), dp(52f)))
        nowTemp = texts.make(54f, 100, 0xFFFFFFFF.toInt())
        nowTemp.includeFontPadding = false
        nowTemp.setSingleLine(true)
        nowTemp.setPadding(0, 0, dp(10f), 0)   // the light degree sign draws past its advance
        val tp = LayoutParams(-2, -2)
        tp.leftMargin = dp(10f)
        top.addView(nowTemp, tp)
        val topLp = LayoutParams(-2, -2)
        topLp.topMargin = dp(2f)
        topLp.bottomMargin = dp(2f)
        now.addView(top, topLp)
        nowText = texts.make(10f, 500, 0x99FFFFFF.toInt())
        nowText.setSingleLine(true)
        nowText.letterSpacing = 0.22f
        nowText.setPadding(0, 0, dp(16f), 0)
        now.addView(nowText, LayoutParams(-2, -2))
        val nowLp = LayoutParams(-2, -1)
        nowLp.leftMargin = dp(16f)   // sits nearer the divider than the clock
        addView(now, nowLp)

        val divider = View(c)
        divider.setBackgroundColor(0x40FFFFFF)
        val vp = LayoutParams(dp(1f), -1)
        vp.leftMargin = dp(2f)   // the temperature already carries 10 dp of padding for its degree sign
        vp.rightMargin = dp(8f)
        vp.topMargin = dp(4f)
        vp.bottomMargin = dp(4f)
        addView(divider, vp)

        // Next three days, one column each: name level with "TERAZ", temperatures level with the caption.
        days = LinearLayout(c)
        addView(days, LayoutParams(0, -1, 1f))

        for (t in arrayOf(nowTemp, nowText)) t.setShadowLayer(dp(10f).toFloat(), 0f, dp(1f).toFloat(), 0xB3000000.toInt())
        visibility = if (city.isEmpty()) GONE else VISIBLE
        val cached = prefs.getString("json", null)
        if (cached != null) {
            try {
                render(JSONObject(cached))
            } catch (ignored: Exception) {
            }
        }
    }

    fun city(): String = city

    /**
     * Looks the name up (Open-Meteo geocoding, Poland first, then anywhere) and, when found, makes it
     * the weather city and fetches its forecast. done gets the found place name, or null.
     */
    fun setCity(name: String, done: (String?) -> Unit) {
        val q = name.trim()
        if (q.isEmpty()) {
            done(null)
            return
        }
        Thread({
            var found: String? = null
            try {
                var g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&country_code=PL&name=" +
                    URLEncoder.encode(q, "UTF-8"))
                if (!g.has("results")) g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&name=" +
                    URLEncoder.encode(q, "UTF-8"))
                if (g.has("results")) {
                    val r = g.getJSONArray("results").getJSONObject(0)
                    found = r.getString("name")
                    prefs.edit().putString("city_manual", found).putString("city", found)
                        .putString("lat", r.getDouble("latitude").toString())
                        .putString("lon", r.getDouble("longitude").toString())
                        .putLong("at", 0).apply()
                }
            } catch (ignored: Exception) {
            }
            val f = found
            main.post {
                if (f != null) {
                    city = f
                    fetchedAt = 0
                    visibility = VISIBLE
                    refreshIfStale()
                }
                done(f)
            }
        }, "weather-city").start()
    }

    /** Call from onResume: refreshes when the data is older than half an hour. */
    fun refreshIfStale() {
        if (city.isEmpty() || fetching) return
        val saved = prefs.getLong("at", 0)
        if (System.currentTimeMillis() - Math.max(saved, fetchedAt) < REFRESH_MS) return
        fetching = true
        Thread({
            try {
                var lat = prefs.getString("lat", null)
                var lon = prefs.getString("lon", null)
                if (lat == null || city != prefs.getString("city", "")) {
                    val g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&country_code=PL&name=" +
                        URLEncoder.encode(city, "UTF-8"))
                    val r = g.getJSONArray("results").getJSONObject(0)
                    lat = r.getDouble("latitude").toString()
                    lon = r.getDouble("longitude").toString()
                    prefs.edit().putString("lat", lat).putString("lon", lon).putString("city", city).apply()
                }
                val w = fetchForecast(lat, lon)
                prefs.edit().putString("json", w.toString()).putLong("at", System.currentTimeMillis()).apply()
                main.post {
                    fetchedAt = System.currentTimeMillis()
                    render(w)
                }
            } catch (e: Exception) {
                fetchedAt = System.currentTimeMillis() - REFRESH_MS + 5 * 60 * 1000   // retry in 5 minutes
            } finally {
                fetching = false
            }
        }, "weather").start()
    }

    private fun render(w: JSONObject) {
        try {
            val cur = w.getJSONObject("current")
            val code = cur.getInt("weather_code")
            val day = cur.optInt("is_day", 1) == 1
            nowIcon.setImageDrawable(icon(code, day))
            nowTemp.text = deg(cur.getDouble("temperature_2m"))
            nowText.text = describe(code)

            val d = w.getJSONObject("daily")
            val time = d.getJSONArray("time")
            val codes = d.getJSONArray("weather_code")
            val max = d.getJSONArray("temperature_2m_max")
            val min = d.getJSONArray("temperature_2m_min")
            days.removeAllViews()
            val pl = Locale("pl", "PL")
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outFmt = SimpleDateFormat("EEE", pl)
            for (i in 1 until Math.min(4, time.length())) {
                val date = inFmt.parse(time.getString(i))!!
                var name = outFmt.format(date).replace(".", "")
                name = name.substring(0, 1).uppercase(pl) + name.substring(1)
                val col = LinearLayout(context)
                col.orientation = VERTICAL
                col.gravity = Gravity.CENTER_HORIZONTAL
                val n = texts.make(10f, 500, 0xB3FFFFFF.toInt())
                n.text = name.uppercase(pl)
                n.letterSpacing = 0.2f
                n.setSingleLine(true)
                col.addView(n, LayoutParams(-2, -2))
                val ic = ImageView(context)
                ic.setImageDrawable(icon(codes.getInt(i), true))
                ic.imageTintList = ColorStateList.valueOf(0xE6FFFFFF.toInt())
                val icp = LayoutParams(dp(60f), dp(60f), 1f)   // takes the free height between name and temperatures
                col.addView(ic, icp)
                val temps = LinearLayout(context)
                temps.gravity = Gravity.BOTTOM
                val hi = texts.make(14f, 500, 0xFFFFFFFF.toInt())
                hi.text = deg(max.getDouble(i))
                temps.addView(hi, LayoutParams(-2, -2))
                val lo = texts.make(11f, 400, 0x80FFFFFF.toInt())
                lo.text = deg(min.getDouble(i))
                val lop = LayoutParams(-2, -2)
                lop.leftMargin = dp(6f)
                temps.addView(lo, lop)
                val tlp = LayoutParams(-2, -2)
                tlp.topMargin = dp(2f)
                col.addView(temps, tlp)   // directly under the icon, bottom level with the caption
                for (t in arrayOf(n, hi, lo)) t.setShadowLayer(dp(8f).toFloat(), 0f, dp(1f).toFloat(), 0xB3000000.toInt())
                days.addView(col, LayoutParams(0, -1, 1f))
            }
        } catch (ignored: Exception) {
        }
    }

    /**
     * True between today's sunset and sunrise, from the last forecast; without one, 18:00-07:00.
     * Used to pick night or day wallpapers.
     */
    fun isNight(): Boolean = isNight(prefs)

    private fun icon(code: Int, day: Boolean): Drawable = context.getDrawable(iconRes(code, day))!!.mutate()

    private fun dp(v: Float): Int = Math.round(v * resources.displayMetrics.density)

    companion object {
        private const val REFRESH_MS = 30 * 60 * 1000L

        /** Same, from the "weather" preferences; also used by the screensaver. */
        @JvmStatic
        fun isNight(prefs: SharedPreferences): Boolean {
            val now = System.currentTimeMillis()
            try {
                val d = JSONObject(prefs.getString("json", "")!!).getJSONObject("daily")
                val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
                val time = d.getJSONArray("time")
                for (i in 0 until time.length()) {
                    if (today != time.getString(i)) continue
                    val rise = f.parse(d.getJSONArray("sunrise").getString(i))!!.time
                    val set = f.parse(d.getJSONArray("sunset").getString(i))!!.time
                    return now < rise || now >= set
                }
            } catch (ignored: Exception) {
            }
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            return h < 7 || h >= 18
        }

        @JvmStatic
        fun deg(t: Double): String {
            val r = Math.round(t)
            return (if (r < 0) "−" + (-r) else r.toString()) + "°"
        }

        /** Material Symbols icon for an Open-Meteo weather code. */
        @JvmStatic
        fun iconRes(code: Int, day: Boolean): Int = when {
            code == 0 -> if (day) R.drawable.w_sunny else R.drawable.w_clear_night
            code <= 2 -> if (day) R.drawable.w_partly_cloudy_day else R.drawable.w_partly_cloudy_night
            code == 3 -> R.drawable.w_cloud
            code == 45 || code == 48 -> R.drawable.w_foggy
            (code in 71..77) || code == 85 || code == 86 -> R.drawable.w_weather_snowy
            code >= 95 -> R.drawable.w_thunderstorm
            else -> R.drawable.w_rainy
        }

        @JvmStatic
        fun describe(code: Int): String = when {
            code == 0 -> "Bezchmurnie"
            code == 1 -> "Przeważnie pogodnie"
            code == 2 -> "Częściowe zachmurzenie"
            code == 3 -> "Pochmurno"
            code == 45 || code == 48 -> "Mgła"
            code in 51..57 -> "Mżawka"
            code in 61..67 -> "Deszcz"
            code in 71..77 -> "Śnieg"
            code in 80..82 -> "Przelotny deszcz"
            code == 85 || code == 86 -> "Przelotny śnieg"
            code >= 95 -> "Burza"
            else -> ""
        }

        /**
         * EN: 7-day forecast with hourly detail (home screen uses days 1-3, the screensaver the rest).
         * PL: Prognoza na 7 dni ze szczegółami godzinowymi (ekran główny używa dni 1-3, wygaszacz reszty).
         */
        @JvmStatic
        fun fetchForecast(lat: String?, lon: String?): JSONObject =
            get("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon +
                "&current=temperature_2m,apparent_temperature,weather_code,is_day,wind_speed_10m,relative_humidity_2m" +
                "&hourly=temperature_2m,weather_code,is_day,precipitation_probability,precipitation,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset," +
                "precipitation_sum,precipitation_probability_max,wind_speed_10m_max" +
                "&wind_speed_unit=kmh&timezone=auto&forecast_days=7")

        private fun get(url: String): JSONObject {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            try {
                c.inputStream.use { input ->
                    val b = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        b.write(buf, 0, n)
                    }
                    return JSONObject(b.toString("UTF-8"))
                }
            } finally {
                c.disconnect()
            }
        }
    }
}
