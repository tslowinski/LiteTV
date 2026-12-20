package io.github.tslowinski.litetv

import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random

/**
 * EN: Light screensaver: the launcher's landmark photos (day or night set) change every minute with
 *     a cross-fade. One line at the bottom: clock, date, current weather and today hour by hour (as
 *     many hours as fit); the next 7 days, small, across the top. The forecast refreshes itself every
 *     30 minutes. Text moves a little every few minutes so nothing stays in one place on the panel.
 *     A small caption names the place and the author; from 23:00 to 6:00 the screen is dimmed.
 *     At most two RGB_565 bitmaps (about 8 MB) and no animation between changes.
 * PL: Lekki wygaszacz: zdjęcia zabytków z launchera (zestaw dzienny lub nocny) zmieniają się co minutę
 *     z płynnym przejściem. Jedna linia na dole: zegar, data, aktualna pogoda i dziś godzina po godzinie
 *     (tyle godzin, ile się zmieści); kolejne 7 dni, małe, u góry. Prognoza odświeża się sama co 30
 *     minut. Napisy co kilka minut lekko się przesuwają, żeby nic nie stało długo w jednym miejscu.
 *     Mały podpis podaje miejsce i autora; od 23:00 do 6:00 ekran jest przyciemniony.
 *     Najwyżej dwie bitmapy RGB_565 (około 8 MB) i brak animacji między zmianami.
 */
class PhotoDream : DreamService() {
    private val main = Handler(Looper.getMainLooper())
    private val random = Random()
    private var front: ImageView? = null
    private var back: ImageView? = null
    private lateinit var info: LinearLayout
    private lateinit var current: LinearLayout
    private lateinit var hours: LinearLayout
    private lateinit var days: LinearLayout
    private lateinit var time: TextView
    private lateinit var date: TextView
    private lateinit var now: TextView
    private lateinit var nowTemp: TextView
    private lateinit var alert: TextView
    private lateinit var nowIcon: ImageView
    private lateinit var caption: TextView
    private lateinit var dim: View
    private val queue = ArrayList<String>()
    private var set: String? = null
    @Volatile private var running = false
    @Volatile private var fetching = false

    private val nextPhoto = Runnable { nextPhoto() }
    private val tick = Runnable { tick() }
    private val shift = Runnable { shift() }
    private val fonts = HashMap<Int, Typeface>()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false        // any key wakes the TV
        isFullscreen = true
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())

        // EN: Both photos live in their own layer, so swapping them never covers the text.
        // PL: Oba zdjęcia są w osobnej warstwie, więc ich zamiana nigdy nie zasłania napisów.
        val photos = FrameLayout(this)
        val b = photoView()
        val f = photoView()
        back = b
        front = f
        photos.addView(b, FrameLayout.LayoutParams(-1, -1))
        photos.addView(f, FrameLayout.LayoutParams(-1, -1))
        root.addView(photos, FrameLayout.LayoutParams(-1, -1))
        // EN: Extra darkness over the photo late at night, so the TV glows less in a dark room.
        // PL: Dodatkowe przyciemnienie zdjęcia późną nocą, żeby telewizor mniej świecił w ciemnym pokoju.
        dim = View(this)
        dim.setBackgroundColor(0xFF000000.toInt())
        dim.alpha = 0f
        root.addView(dim, FrameLayout.LayoutParams(-1, -1))

        // EN: Dark fade at the bottom so the forecast reads on bright photos.
        // PL: Ciemne przejście na dole, żeby prognoza była czytelna na jasnych zdjęciach.
        val shade = View(this)
        shade.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xE6000000.toInt(), 0xB3000000.toInt(), 0x00000000))
        root.addView(shade, FrameLayout.LayoutParams(-1, dp(300f), Gravity.BOTTOM))

        // EN: Soft fade at the top for the 7-day row.
        // PL: Delikatne przejście u góry pod wiersz 7 dni.
        val topShade = View(this)
        topShade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xB3000000.toInt(), 0x00000000))
        root.addView(topShade, FrameLayout.LayoutParams(-1, dp(150f), Gravity.TOP))

        // EN: One line at the bottom: clock and date, current weather, then today hour by hour.
        // PL: Jedna linia na dole: zegar i data, aktualna pogoda, potem dziś godzina po godzinie.
        info = LinearLayout(this)
        info.orientation = LinearLayout.HORIZONTAL
        info.gravity = Gravity.CENTER_VERTICAL
        val clock = LinearLayout(this)
        clock.orientation = LinearLayout.VERTICAL
        time = text(56f, 200, 0xFFFFFFFF.toInt())
        date = text(15f, 400, 0xD9FFFFFF.toInt())
        // EN: Explicit wrap_content: the default in a vertical LinearLayout is match_parent, which
        //     keeps the old width when the text changes and cuts the clock off.
        // PL: Jawne wrap_content: domyślne w pionowym LinearLayout jest match_parent, które zostawia
        //     starą szerokość po zmianie tekstu i ucina zegar.
        clock.addView(time, LinearLayout.LayoutParams(-2, -2))
        val dlp = LinearLayout.LayoutParams(-2, -2)
        dlp.topMargin = dp(4f)
        clock.addView(date, dlp)
        info.addView(clock, LinearLayout.LayoutParams(-2, -2))
        info.addView(separator(), separatorParams())
        current = LinearLayout(this)
        current.orientation = LinearLayout.VERTICAL
        val top = LinearLayout(this)
        top.gravity = Gravity.CENTER_VERTICAL
        nowIcon = icon(34)
        top.addView(nowIcon)
        nowTemp = text(34f, 300, 0xFFFFFFFF.toInt())
        val tp = LinearLayout.LayoutParams(-2, -2)
        tp.leftMargin = dp(10f)
        top.addView(nowTemp, tp)
        current.addView(top, LinearLayout.LayoutParams(-2, -2))
        now = text(13f, 400, 0xD9FFFFFF.toInt())
        now.setSingleLine(false)
        now.setLineSpacing(dp(2f).toFloat(), 1f)
        val nlp = LinearLayout.LayoutParams(-2, -2)
        nlp.topMargin = dp(4f)
        current.addView(now, nlp)
        alert = text(13f, 500, RAIN)
        val alp = LinearLayout.LayoutParams(-2, -2)
        alp.topMargin = dp(4f)
        current.addView(alert, alp)
        info.addView(current, LinearLayout.LayoutParams(-2, -2))
        info.addView(separator(), separatorParams())
        // EN: The hours take what is left of the line; renderHours() fits as many as there is room for.
        // PL: Godziny zajmują resztę linii; renderHours() mieści tyle, ile się zmieści.
        hours = LinearLayout(this)
        info.addView(hours, LinearLayout.LayoutParams(0, -2, 1f))
        val ip = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        ip.leftMargin = dp(48f)
        ip.rightMargin = dp(32f)
        ip.bottomMargin = dp(36f)
        root.addView(info, ip)

        // EN: The next 7 days, small and general, across the top of the screen.
        // PL: Kolejne 7 dni, małe i ogólne, na całą szerokość u góry ekranu.
        days = LinearLayout(this)
        val bp = FrameLayout.LayoutParams(-1, -2, Gravity.TOP)
        bp.leftMargin = dp(40f)
        bp.rightMargin = dp(40f)
        bp.topMargin = dp(20f)
        root.addView(days, bp)

        // EN: Where the photo was taken and who took it, small, under the 7-day row on the right.
        // PL: Gdzie zrobiono zdjęcie i kto je zrobił, małym drukiem, pod wierszem 7 dni po prawej.
        caption = text(11f, 400, 0x99FFFFFF.toInt())
        val cp = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        cp.rightMargin = dp(48f)
        cp.topMargin = dp(56f)
        root.addView(caption, cp)
        setContentView(root)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        running = true
        tick()
        nextPhoto()
        Wallpapers.sync(this)   // the TV is idle now: a good time to fetch missing photos
        main.postDelayed(shift, SHIFT_MS)
    }

    override fun onDreamingStopped() {
        running = false
        main.removeCallbacksAndMessages(null)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        running = false
        main.removeCallbacksAndMessages(null)
        front?.setImageDrawable(null)   // free the bitmaps right away
        back?.setImageDrawable(null)
        super.onDetachedFromWindow()
    }

    // ---------------------------------------------------------------- photos

    private fun nextPhoto() {
        val want = if (WeatherView.isNight(prefs())) "night" else "day"
        if (want != set || queue.isEmpty()) {
            set = want
            queue.clear()
            queue.addAll(Wallpapers.list(this, want))
            queue.shuffle(random)
        }
        if (queue.isEmpty()) return
        val name = queue.removeAt(0)
        Thread({
            val b = Wallpapers.decode(this, name)
            val text = Wallpapers.caption(this, name)
            main.post {
                if (!running || b == null) return@post
                show(b)
                caption.animate().alpha(0f).setDuration((FADE_MS / 2).toLong()).withEndAction {
                    caption.text = text
                    caption.animate().alpha(1f).setDuration((FADE_MS / 2).toLong()).start()
                }.start()
            }
        }, "dream-photo").start()
        main.postDelayed(nextPhoto, PHOTO_MS)
    }

    /** The new photo fades in on top; the old one is dropped when the fade ends. */
    private fun show(bm: Bitmap) {
        val old = front
        front = back
        back = old
        val f = front!!
        f.setImageBitmap(bm)
        f.alpha = 0f
        f.bringToFront()
        f.animate().alpha(1f).setDuration(FADE_MS.toLong()).withEndAction { back?.setImageDrawable(null) }.start()
    }

    // ---------------------------------------------------------------- clock and weather

    private fun tick() {
        val d = Date()
        time.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(d)
        date.text = SimpleDateFormat("EEEE, d MMMM", PL).format(d)
        renderWeather()
        refreshIfStale()
        nightDim(d)
        val ms = System.currentTimeMillis()
        main.postDelayed(tick, 60_000 - ms % 60_000 + 50)   // just after the next full minute
    }

    /**
     * EN: From 23:00 to 6:00 the screen goes to low brightness and the photo gets darker.
     * PL: Od 23:00 do 6:00 ekran przechodzi na niską jasność, a zdjęcie jest ciemniejsze.
     */
    private fun nightDim(d: Date) {
        val h = SimpleDateFormat("H", Locale.US).format(d).toInt()
        val late = h >= 23 || h < 6
        isScreenBright = !late
        val a = if (late) 0.45f else 0f
        if (dim.alpha != a) dim.animate().alpha(a).setDuration(3000).start()
    }

    /** EN: The home screen is not resumed while dreaming, so fetch here. PL: Ekran główny śpi, więc pobieramy tu. */
    private fun refreshIfStale() {
        val p = prefs()
        val lat = p.getString("lat", null)
        val lon = p.getString("lon", null)
        val old = !p.getString("json", "")!!.contains("\"hourly\"")   // saved before hourly data existed
        if (fetching || lat == null || (!old && System.currentTimeMillis() - p.getLong("at", 0) < FORECAST_MS)) return
        fetching = true
        Thread({
            try {
                val w = WeatherView.fetchForecast(lat, lon)
                p.edit().putString("json", w.toString()).putLong("at", System.currentTimeMillis()).apply()
                main.post { if (running) renderWeather() }
            } catch (ignored: Exception) {
            } finally {
                fetching = false
            }
        }, "dream-weather").start()
    }

    private fun renderWeather() {
        val w: JSONObject = try {
            JSONObject(prefs().getString("json", "")!!)
        } catch (e: Exception) {
            days.visibility = View.GONE
            hours.visibility = View.GONE
            current.visibility = View.GONE
            return
        }
        try {
            val c = w.getJSONObject("current")
            val code = c.getInt("weather_code")
            nowIcon.setImageResource(WeatherView.iconRes(code, c.optInt("is_day", 1) == 1))
            nowTemp.text = WeatherView.deg(c.getDouble("temperature_2m"))
            val s = StringBuilder(WeatherView.describe(code))
            if (c.has("apparent_temperature")) s.append("\nOdczuwalna ").append(WeatherView.deg(c.getDouble("apparent_temperature")))
            if (c.has("wind_speed_10m")) s.append("\nWiatr ").append(Math.round(c.getDouble("wind_speed_10m"))).append(" km/h")
            if (c.has("relative_humidity_2m")) s.append("  ·  ").append(c.getInt("relative_humidity_2m")).append("%")
            now.text = s
            val a = rainAlert(w, code, Date())
            alert.text = a
            alert.visibility = if (a == null) View.GONE else View.VISIBLE
            current.visibility = View.VISIBLE
        } catch (e: Exception) {
            current.visibility = View.GONE
        }
        hours.visibility = if (renderHours(w)) View.VISIBLE else View.GONE
        days.visibility = if (renderDays(w)) View.VISIBLE else View.GONE
    }

    /** EN: From the current hour, as many columns as fit in the line. PL: Od bieżącej godziny tyle kolumn, ile się zmieści. */
    private fun renderHours(w: JSONObject): Boolean {
        hours.removeAllViews()
        try {
            val h = w.getJSONObject("hourly")
            val t = h.getJSONArray("time")
            val temp = h.getJSONArray("temperature_2m")
            val code = h.getJSONArray("weather_code")
            val rainP = h.optJSONArray("precipitation_probability")
            val wind = h.optJSONArray("wind_speed_10m")
            val isDay = h.optJSONArray("is_day")
            val nowKey = SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(Date())
            var start = -1
            for (i in 0 until t.length()) if (t.getString(i) >= nowKey) {
                start = i
                break
            }
            if (start < 0) return false
            val width = hours.width
            if (width == 0) {   // not measured yet
                hours.post { renderWeather() }
                return true
            }
            val end = Math.min(t.length(), start + Math.max(1, width / dp(HOUR_DP.toFloat())))
            for (i in start until end) {
                val col = column()
                col.addView(text(11f, 500, DIM, t.getString(i).substring(11, 16)))
                val ic = icon(22)
                ic.setImageResource(WeatherView.iconRes(code.getInt(i), isDay == null || isDay.optInt(i, 1) == 1))
                col.addView(ic)
                col.addView(text(15f, 500, 0xFFFFFFFF.toInt(), WeatherView.deg(temp.getDouble(i))))
                val p = rainP?.optInt(i, 0) ?: 0
                col.addView(text(11f, 500, if (p > 0) RAIN else 0x66FFFFFF, "$p%"))
                col.addView(text(11f, 400, DIM, if (wind == null) "" else Math.round(wind.optDouble(i, 0.0)).toString() + " km/h"))
                hours.addView(col, LinearLayout.LayoutParams(dp(HOUR_DP.toFloat()), -2))
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    private fun renderDays(w: JSONObject): Boolean {
        days.removeAllViews()
        try {
            val d = w.getJSONObject("daily")
            val t = d.getJSONArray("time")
            val code = d.getJSONArray("weather_code")
            val max = d.getJSONArray("temperature_2m_max")
            val min = d.getJSONArray("temperature_2m_min")
            val rainP = d.optJSONArray("precipitation_probability_max")
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outFmt = SimpleDateFormat("EEEE", PL)
            val today = inFmt.format(Date())
            for (i in 0 until Math.min(7, t.length())) {
                val name = if (t.getString(i) == today) "Dziś" else outFmt.format(inFmt.parse(t.getString(i))!!)
                // EN: One short line per day: name, icon, max / min, rain chance if any.
                // PL: Jedna krótka linia na dzień: nazwa, ikona, max / min, szansa deszczu, jeśli jest.
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER
                val label = if (name == "Dziś") name
                else name.substring(0, 1).uppercase(PL) + name.substring(1, Math.min(3, name.length)) + "."
                row.addView(text(12f, 600, 0xE6FFFFFF.toInt(), label))
                val ic = icon(18)
                (ic.layoutParams as LinearLayout.LayoutParams).setMargins(dp(6f), 0, dp(6f), 0)
                ic.setImageResource(WeatherView.iconRes(code.getInt(i), true))
                row.addView(ic)
                row.addView(text(12f, 500, 0xFFFFFFFF.toInt(),
                    WeatherView.deg(max.getDouble(i)) + " / " + WeatherView.deg(min.getDouble(i))))
                val p = rainP?.optInt(i, 0) ?: 0
                if (p >= 20) {
                    val r = text(11f, 500, RAIN, "$p%")
                    r.setPadding(dp(6f), 0, 0, 0)
                    row.addView(r)
                }
                days.addView(row, LinearLayout.LayoutParams(0, -2, 1f))
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /** EN: One hour or day; every line centred. PL: Jedna godzina lub dzień; każda linia wyśrodkowana. */
    private fun column(): LinearLayout {
        val col = object : LinearLayout(this) {
            override fun addView(child: View) {
                val isText = child is TextView
                if (child is TextView) child.gravity = Gravity.CENTER_HORIZONTAL
                val lp = LayoutParams(
                    if (isText) -1 else child.layoutParams.width,
                    if (isText) -2 else child.layoutParams.height)
                lp.gravity = Gravity.CENTER_HORIZONTAL
                lp.topMargin = dp(3f)
                super.addView(child, lp)
            }
        }
        col.orientation = LinearLayout.VERTICAL
        return col
    }

    /** EN: Move the text by up to 30 dp. PL: Przesuwa napisy o najwyżej 30 dp. */
    private fun shift() {
        val x = random.nextInt(dp(30f)).toFloat()
        val y = -random.nextInt(dp(16f)).toFloat()
        info.animate().translationX(x).translationY(y).setDuration(2000).start()
        days.animate().translationX(x / 2 - dp(8f)).translationY(-y / 2).setDuration(2000).start()
        caption.animate().translationX(-x / 2).translationY(-y / 2).setDuration(2000).start()
        main.postDelayed(shift, SHIFT_MS)
    }

    private fun separator(): View {
        val v = View(this)
        v.setBackgroundColor(0x40FFFFFF)
        return v
    }

    private fun separatorParams(): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(dp(1f), dp(80f))
        p.leftMargin = dp(22f)
        p.rightMargin = dp(18f)
        return p
    }

    private fun prefs(): SharedPreferences = getSharedPreferences("weather", MODE_PRIVATE)

    private fun photoView(): ImageView {
        val v = ImageView(this)
        v.scaleType = ImageView.ScaleType.CENTER_CROP
        return v
    }

    private fun icon(sizeDp: Int): ImageView {
        val v = ImageView(this)
        v.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        v.layoutParams = LinearLayout.LayoutParams(dp(sizeDp.toFloat()), dp(sizeDp.toFloat()))
        return v
    }

    private fun text(sp: Float, weight: Int, color: Int, value: String? = null): TextView {
        val t = TextView(this)
        t.setTextColor(color)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        var f = fonts[weight]
        if (f == null) {
            f = Typeface.Builder(assets, "fonts/Roboto.ttf")
                .setFontVariationSettings("'wght' $weight").setWeight(weight).build()
            if (f != null) fonts[weight] = f
        }
        if (f != null) t.typeface = f
        t.setShadowLayer(dp(6f).toFloat(), 0f, dp(1f).toFloat(), 0xB3000000.toInt())
        t.includeFontPadding = false
        t.setSingleLine(true)
        if (value != null) t.text = value
        return t
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    companion object {
        private const val PHOTO_MS = 60_000L
        private const val SHIFT_MS = 5 * 60_000L
        private const val FORECAST_MS = 30 * 60_000L
        private const val FADE_MS = 1500
        private const val RAIN = 0xFF90CAF9.toInt()
        private const val DIM = 0xB3FFFFFF.toInt()
        private const val HOUR_DP = 54   // one hour column
        private const val ALERT_HOURS = 6
        private val PL = Locale("pl", "PL")

        /**
         * EN: Rain or snow coming within ALERT_HOURS, or the time it stops if it is falling now; null when nothing changes.
         * PL: Deszcz lub śnieg w ciągu ALERT_HOURS albo godzina, o której przestanie padać; null, gdy nic się nie zmienia.
         */
        @JvmStatic
        fun rainAlert(w: JSONObject, nowCode: Int, now: Date): String? {
            try {
                val h = w.getJSONObject("hourly")
                val t = h.getJSONArray("time")
                val code = h.getJSONArray("weather_code")
                val rainP = h.optJSONArray("precipitation_probability")
                val rain = h.optJSONArray("precipitation")
                val nowKey = SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(now)
                var start = -1
                for (i in 0 until t.length()) if (t.getString(i) >= nowKey) {
                    start = i
                    break
                }
                if (start < 0) return null
                val end = Math.min(t.length(), start + ALERT_HOURS + 1)
                val wetNow = wet(nowCode)
                for (i in start until end) {
                    val c = code.getInt(i)
                    val p = rainP?.optInt(i, 0) ?: 0
                    val wet = wetHour(c, if (rainP == null) -1 else p, rain?.optDouble(i, 0.0) ?: 0.0)
                    val at = t.getString(i).substring(11, 16)
                    if (!wetNow && wet) {
                        val what = if (snow(c)) "Śnieg" else "Deszcz"
                        val whenText = if (i == start) " w ciągu godziny" else " od $at"
                        return what + whenText + (if (p > 0) "  ·  $p%" else "")
                    }
                    if (wetNow && !wet && i > start) return "Przestanie padać ok. $at"
                }
            } catch (ignored: Exception) {
            }
            return null
        }

        /** EN: WMO codes 51 and up are drizzle, rain, snow or storms. PL: Kody WMO od 51 to mżawka, deszcz, śnieg lub burze. */
        private fun wet(code: Int): Boolean = code in 51..99

        /**
         * EN: Likely (50% and up), or forecast as wet with at least 30%; a wet code at 13% is a false alarm.
         * PL: Prawdopodobne (od 50%) albo prognozowane jako mokre przy co najmniej 30%; mokry kod przy 13% to fałszywy alarm.
         */
        private fun wetHour(code: Int, chance: Int, mm: Double): Boolean {
            val forecast = wet(code) || mm >= 0.3
            return if (chance < 0) forecast else chance >= 50 || (chance >= 30 && forecast)   // -1: not in the answer
        }

        private fun snow(code: Int): Boolean = (code in 71..77) || code == 85 || code == 86
    }
}
