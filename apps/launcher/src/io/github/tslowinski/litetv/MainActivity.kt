package io.github.tslowinski.litetv

import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Apple TV style home screen: clock top-left, pills top-right, the focused dock app's name over an
 * ambient glow, a dock of pinned apps, and every other app in a grid that scrolls up on Down.
 * Plain framework views only (no AndroidX). Network only for the weather (Open-Meteo).
 */
@Suppress("DEPRECATION")
class MainActivity : Activity() {

    // Dock, hidden apps, Live TV and grid width come from res/values/config.xml.
    private lateinit var dockApps: Array<String>
    // Dock order as the user arranged it (starts from config.xml); move mode state.
    private val dockOrder = ArrayList<String>()
    private var movingPkg: String? = null
    private var orderBeforeMove: List<String> = emptyList()
    private val hidden = HashSet<String>()
    private var liveTvPkg: String? = null
    private var inputPickerPkg: String? = null
    private var cols = 0

    internal class App {
        var pkg: String = ""
        var label: String = ""
        var component: ComponentName? = null
        var art: Drawable? = null
        var isBanner = false
        var color = 0
    }

    private val colorCache = HashMap<String, Int>()
    private val dockCards = ArrayList<View>()
    private val gridCards = ArrayList<View>()
    private val pills = ArrayList<View>()

    private lateinit var scroll: HomeScrollView
    private lateinit var content: LinearLayout
    private lateinit var dockRow: LinearLayout
    private lateinit var hero: FrameLayout
    private lateinit var grid: LinearLayout
    private lateinit var glow: View
    private lateinit var wallBack: ImageView
    private lateinit var wallFront: ImageView
    private lateinit var gridShade: View
    private var dayWalls: Array<String> = emptyArray()
    private var nightWalls: Array<String> = emptyArray()
    private var wallSet = ""
    private var wallIndex = -1
    private var wallChangedAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val rotateWallpaper = Runnable { nextWallpaper() }
    private lateinit var greeting: TextView
    private lateinit var clock: TextView
    private lateinit var ampm: TextView
    private lateinit var date: TextView
    private lateinit var title: TextView
    private lateinit var wifiPill: TextView
    private lateinit var appsLabel: TextView
    private var glowColor = 0xFF3A3A3A.toInt()
    private var glowAnim: ValueAnimator? = null
    private var lastFocusedId = View.NO_ID
    private var firstShow = true
    private var packageSeq = 0
    private var inputsPopup: PopupWindow? = null

    // Notification bell: history lives in LiteTV Pilot (io.github.tslowinski.litetv.pilot), readable only by this app.
    private var bell: TextView? = null
    private lateinit var bellDot: View
    private var lastNotifyId = -1L   // newest id seen; -1 until the first read
    private val notifyObserver = object : ContentObserver(handler) {
        override fun onChange(self: Boolean) = updateBell(true)
    }
    private lateinit var weather: WeatherView

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            updateClock()
            updateWifi()
        }
    }
    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = buildApps()
    }

    private var wallReleased = false
    private var firstWallpaper = true
    private val gcWhileHidden = Runnable { if (wallReleased) Runtime.getRuntime().gc() }
    private val fonts = HashMap<Int, Typeface>()

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // EN: After an app update Android can miss the theme and treat the home screen as see-through; the previous
        //     app then stays visible on top of it. Say it is opaque at every start.
        // PL: Po aktualizacji aplikacji Android potrafi pominąć motyw i uznać ekran główny za przezroczysty; poprzednia
        //     aplikacja zostaje wtedy widoczna. Przy każdym starcie ogłaszamy, że jest nieprzezroczysty.
        setTranslucent(false)
        dockApps = resources.getStringArray(R.array.dock_apps)
        val saved = getPreferences(MODE_PRIVATE).getString("dock_order", null)
        dockOrder.addAll(
            when {
                saved == null -> dockApps.toList()
                saved.isEmpty() -> emptyList()
                else -> saved.splitLikeJava(',')
            }
        )
        hidden.addAll(resources.getStringArray(R.array.hidden_apps))
        hidden.add(packageName)
        liveTvPkg = getString(R.string.live_tv_package)
        inputPickerPkg = getString(R.string.input_picker_package)
        cols = resources.getInteger(R.integer.columns)
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        setContentView(buildUi())
        buildApps()

        val pf = IntentFilter()
        pf.addAction(Intent.ACTION_PACKAGE_ADDED)
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED)
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED)
        pf.addDataScheme("package")
        registerReceiver(packages, pf)
    }

    override fun onResume() {
        super.onResume()
        val tf = IntentFilter(Intent.ACTION_TIME_TICK)
        tf.addAction(Intent.ACTION_TIME_CHANGED)
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED)
        tf.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
        registerReceiver(tick, tf)
        updateClock()
        updateWifi()
        weather.refreshIfStale()
        try {
            contentResolver.registerContentObserver(NOTIFY_URI, false, notifyObserver)
        } catch (ignored: RuntimeException) {   // LiteTV Pilot missing
        }
        updateBell(false)
        // Back on the home screen: LiteTV Pilot closes (force stops) the app that was just left.
        try {
            contentResolver.call(PILOT_URI, "home", null, null)
        } catch (ignored: RuntimeException) {
        }
        sendWeatherPlace()
        var last: View? = if (lastFocusedId == View.NO_ID) null else findViewById(lastFocusedId)
        if (last == null && dockCards.isNotEmpty()) last = dockCards[0]
        last?.requestFocus()
        // Catch installs/removals that happened while another app was in front.
        if (packageManager.getChangedPackages(packageSeq) != null) buildApps()
        if (firstShow) {
            firstShow = false
            playEntrance()
            hero.post { if (dockCards.isNotEmpty()) dockCards[0].requestFocus() }
        }
        // EN: Pick up photos downloaded since last time and fetch any that are still missing.
        // PL: Dołącza zdjęcia pobrane od ostatniego razu i pobiera te, których jeszcze brakuje.
        refreshWalls()
        Wallpapers.sync(this)
        // New photo on return if the current one has been up for the full interval.
        val shownFor = SystemClock.elapsedRealtime() - wallChangedAt
        if (wallReleased && wallIndex >= 0 && wallSet == currentWallSet() && shownFor < WALLPAPER_INTERVAL_MS) {
            reloadWallpaper()
            scheduleWallpaper(WALLPAPER_INTERVAL_MS - shownFor)
        } else if (wallIndex < 0 || wallSet != currentWallSet() || shownFor >= WALLPAPER_INTERVAL_MS) {
            nextWallpaper()
        } else {
            scheduleWallpaper(WALLPAPER_INTERVAL_MS - shownFor)
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(rotateWallpaper)
        unregisterReceiver(tick)
        contentResolver.unregisterContentObserver(notifyObserver)
        inputsPopup?.dismiss()
    }

    /** Hidden behind another app: drop the photo so the app in front gets the memory back. */
    override fun onStop() {
        super.onStop()
        wallFront.animate().cancel()
        wallFront.setImageDrawable(null)
        wallBack.setImageDrawable(null)
        wallReleased = true
        // Bitmap memory only goes back once the objects are collected; do it now, not whenever.
        handler.postDelayed(gcWhileHidden, 1500)
    }

    override fun onDestroy() {
        unregisterReceiver(packages)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while already home: jump back to the first dock app.
        inputsPopup?.dismiss()
        if (dockCards.isNotEmpty()) dockCards[0].requestFocus()
        scroll.smoothScrollTo(0, 0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Home has nowhere to go back to; Back from the grid returns to the dock.
        if (scroll.scrollY > 0 && dockCards.isNotEmpty()) dockCards[0].requestFocus()
    }

    // ---------------------------------------------------------------- layout

    private fun buildUi(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        // Wallpaper: two stacked layers so a new photo can crossfade in over the old one.
        wallBack = wallpaperLayer()
        wallFront = wallpaperLayer()
        root.addView(wallBack, FrameLayout.LayoutParams(-1, -1))
        root.addView(wallFront, FrameLayout.LayoutParams(-1, -1))
        // Scrim: darker at the top (clock, pills) and bottom (dock) so text stays readable.
        val scrim = View(this)
        scrim.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xB3000000.toInt(), 0x40000000, 0x26000000, 0x8C000000.toInt(), 0xE6000000.toInt()))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        gridShade = View(this)
        gridShade.setBackgroundColor(0xB3000000.toInt())
        gridShade.alpha = 0f
        root.addView(gridShade, FrameLayout.LayoutParams(-1, -1))
        refreshWalls()

        glow = View(this)
        root.addView(glow, FrameLayout.LayoutParams(-1, -1))
        setGlow(glowColor)

        scroll = HomeScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.isFillViewport = true
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        content.clipToPadding = false
        scroll.addView(content, FrameLayout.LayoutParams(-1, -2))

        // Hero: exactly one screen tall, header on top, title + dock at the bottom.
        hero = FrameLayout(this)
        hero.clipChildren = false
        val screenH = resources.displayMetrics.heightPixels
        content.addView(hero, LinearLayout.LayoutParams(-1, screenH))

        hero.addView(buildHeader(), lp(-1, -2, Gravity.TOP, dp(48), dp(36), dp(48), 0))

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.clipChildren = false
        bottom.clipToPadding = false
        hero.addView(bottom, lp(-1, -2, Gravity.BOTTOM, dp(48), 0, dp(48), dp(30)))

        title = text(34f, 300, Color.WHITE)
        title.setShadowLayer(dp(18).toFloat(), 0f, 0f, 0x66000000)
        title.setSingleLine(true)
        bottom.addView(title, LinearLayout.LayoutParams(-2, -2))
        (title.layoutParams as LinearLayout.LayoutParams).setMargins(dp(8), 0, 0, dp(14))

        dockRow = LinearLayout(this)
        dockRow.orientation = LinearLayout.VERTICAL
        dockRow.gravity = Gravity.CENTER
        dockRow.clipChildren = false
        dockRow.clipToPadding = false
        dockRow.setPadding(dp(20), dp(22), dp(20), dp(22))
        val band = GradientDrawable()
        band.cornerRadius = dp(26).toFloat()
        band.setColor(0x1FFFFFFF)
        band.setStroke(dp(1), 0x14FFFFFF)
        dockRow.background = band
        bottom.addView(dockRow, LinearLayout.LayoutParams(-1, -2))

        appsLabel = text(11f, 500, 0x99FFFFFF.toInt())
        appsLabel.text = "WSZYSTKIE APLIKACJE"
        appsLabel.letterSpacing = 0.22f
        content.addView(appsLabel, llp(-2, -2, dp(68), dp(8), 0, dp(18)))

        grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        grid.clipChildren = false
        grid.clipToPadding = false
        content.addView(grid, llp(-1, -2, dp(68), 0, dp(68), dp(160)))
        return root
    }

    private fun buildHeader(): View {
        val header = FrameLayout(this)
        header.clipChildren = false

        val left = LinearLayout(this)
        left.orientation = LinearLayout.VERTICAL
        greeting = text(10f, 500, 0xB3FFFFFF.toInt())
        greeting.letterSpacing = 0.25f
        greeting.setSingleLine(true)
        greeting.setPadding(0, 0, dp(16), 0)
        left.addView(greeting)

        val clockRow = LinearLayout(this)
        clockRow.gravity = Gravity.BOTTOM
        clock = text(54f, 100, Color.WHITE)
        clock.includeFontPadding = false
        clockRow.addView(clock)
        ampm = text(12f, 300, 0xCCFFFFFF.toInt())
        clockRow.addView(ampm, llp(-2, -2, dp(6), 0, 0, dp(8)))
        left.addView(clockRow, llp(-2, -2, 0, dp(2), 0, dp(2)))

        date = text(10f, 500, 0x99FFFFFF.toInt())
        date.setSingleLine(true)
        date.setPadding(0, 0, dp(16), 0) // letterSpacing is not counted in the measured width
        date.letterSpacing = 0.22f
        left.addView(date)
        for (t in arrayOf(greeting, clock, ampm, date)) t.setShadowLayer(dp(10).toFloat(), 0f, dp(1).toFloat(), 0xB3000000.toInt())
        // Clock on the left, weather beside it.
        val leftRow = LinearLayout(this)
        left.minimumWidth = dp(200)   // room for the spaced-out date, which wrap_content under-measures
        leftRow.addView(left, LinearLayout.LayoutParams(-2, -2))
        weather = WeatherView(this) { sp, weight, color -> text(sp, weight, color) }
        // About as tall as the clock block and as wide as the gap up to the Inputs pill.
        leftRow.addView(weather, llp(dp(400), -1, 0, 0, 0, 0))
        header.addView(leftRow, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.TOP))

        val right = LinearLayout(this)
        right.gravity = Gravity.CENTER_VERTICAL
        right.clipChildren = false
        val inputs = pill("Źródła", R.drawable.ic_input)
        inputs.setOnClickListener { v -> showInputs(v) }
        wifiPill = pill("Wi-Fi", R.drawable.ic_wifi)
        wifiPill.setOnClickListener { v -> showWifi(v) }
        val settings = pill("Ustawienia", R.drawable.ic_settings)
        settings.setOnClickListener { v -> showSettingsMenu(v) }
        for (p in arrayOf(inputs, wifiPill, settings)) {
            right.addView(p, llp(-2, dp(30), dp(10), 0, 0, 0))
            pills.add(p)
        }
        // Round bell, icon only, with an orange dot while something is unread.
        val bell = pill("", R.drawable.ic_notifications)
        this.bell = bell
        bell.setPadding(dp(7), 0, 0, 0)   // centres the 16 dp icon in 30 dp
        bell.setOnClickListener { v -> showNotifications(v) }
        val bellBox = FrameLayout(this)
        bellBox.clipChildren = false
        bellBox.addView(bell, FrameLayout.LayoutParams(dp(30), dp(30)))
        bellDot = View(this)
        val dot = GradientDrawable()
        dot.shape = GradientDrawable.OVAL
        dot.setColor(0xFFFFB74D.toInt())
        dot.setStroke(dp(1), 0xFF202024.toInt())
        bellDot.background = dot
        bellDot.visibility = View.GONE
        bellBox.addView(bellDot, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP or Gravity.END))
        right.addView(bellBox, llp(dp(30), dp(30), dp(10), 0, 0, 0))
        pills.add(bell)
        header.addView(right, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP))
        // Centre the weather in the gap between the clock block and the first pill.
        header.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Where the clock block visibly ends: the wider of the time and the spaced-out date.
            val ink = Math.max(clock.width + ampm.width, date.layout?.getLineWidth(0)?.toInt() ?: 0)
            val gapStart = left.left + ink
            val gapEnd = right.left
            val target = (gapStart + gapEnd) / 2 - weather.width / 2
            weather.translationX = (target - weather.left + dp(14)).toFloat()   // the last day column has slack on its right
        }
        return header
    }

    private fun pill(label: String, icon: Int): TextView {
        val p = text(11f, 500, 0xE6FFFFFF.toInt())
        p.text = label
        setIcon(p, icon, 16f, 0xE6FFFFFF.toInt())
        p.gravity = Gravity.CENTER
        p.setPadding(dp(14), 0, dp(14), 0)
        p.isFocusable = true
        p.id = View.generateViewId()
        val bg = GradientDrawable()
        bg.cornerRadius = dp(15).toFloat()
        bg.setColor(0x66000000)
        bg.setStroke(dp(1), 0x33FFFFFF)
        p.background = bg
        p.setOnFocusChangeListener { v, has ->
            bg.setColor(if (has) 0xF2FFFFFF.toInt() else 0x66000000)
            (v as TextView).setTextColor(if (has) 0xFF111111.toInt() else 0xE6FFFFFF.toInt())
            v.compoundDrawableTintList = ColorStateList.valueOf(if (has) 0xFF111111.toInt() else 0xE6FFFFFF.toInt())
            v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f)
                .setInterpolator(OvershootInterpolator(2f)).setDuration(220).start()
            if (has) {
                lastFocusedId = v.id
                scroll.smoothScrollTo(0, 0)
                fadeGlow(1f)
            }
        }
        return p
    }

    // ---------------------------------------------------------------- apps

    private fun buildApps() {
        val pm = packageManager
        val changed = pm.getChangedPackages(packageSeq)
        if (changed != null) packageSeq = changed.sequenceNumber
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val byPkg = HashMap<String, App>()
        for (ri in pm.queryIntentActivities(q, 0)) {
            val ai = ri.activityInfo
            if (hidden.contains(ai.packageName) || byPkg.containsKey(ai.packageName)) continue
            val a = App()
            a.pkg = ai.packageName
            a.label = "${ri.loadLabel(pm)}"
            a.component = ComponentName(ai.packageName, ai.name)
            val banner: Drawable? = ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm)
            a.isBanner = banner != null
            a.art = banner ?: ri.loadIcon(pm)
            a.color = sampleColor(a.pkg, a.art)
            byPkg[a.pkg] = a
        }

        val dock = ArrayList<App>()
        for (p in dockOrder) byPkg.remove(p)?.let { dock.add(it) }
        val rest = ArrayList(byPkg.values)
        rest.sortWith { x, y -> x.label.compareTo(y.label, ignoreCase = true) }

        dockRow.removeAllViews()
        grid.removeAllViews()
        dockCards.clear()
        gridCards.clear()

        // Dock wraps into rows of `cols` tiles; short last rows are padded to keep tile width.
        var dockLine: LinearLayout? = null
        val dockSlots = (dock.size + cols - 1) / cols * cols
        for (i in 0 until dockSlots) {
            val col = i % cols
            if (col == 0) {
                dockLine = LinearLayout(this)
                dockLine.clipChildren = false
                dockLine.clipToPadding = false
                dockRow.addView(dockLine, llp(-1, -2, 0, if (i == 0) 0 else dp(18), 0, 0))
            }
            val real = i < dock.size
            val p = LinearLayout.LayoutParams(0, if (real) -2 else 1, 1f)
            p.setMargins(if (col == 0) 0 else dp(10), 0, if (col == cols - 1) 0 else dp(10), 0)
            dockLine!!.addView(if (real) tile(dock[i], true) else View(this), p)
        }

        var row: LinearLayout? = null
        for (i in rest.indices) {
            if (i % cols == 0) {
                row = LinearLayout(this)
                row.clipChildren = false
                row.clipToPadding = false
                grid.addView(row, llp(-1, -2, 0, 0, 0, dp(26)))
            }
            val tile = tile(rest[i], false)
            val p = LinearLayout.LayoutParams(0, -2, 1f)
            p.setMargins(if (i % cols == 0) 0 else dp(10), 0, if (i % cols == cols - 1) 0 else dp(10), 0)
            row!!.addView(tile, p)
        }
        // Pad the last row so tiles keep their width.
        if (row != null) {
            var i = rest.size % cols
            while (i != 0 && i < cols) {
                val p = LinearLayout.LayoutParams(0, 1, 1f)
                p.setMargins(dp(10), 0, if (i == cols - 1) 0 else dp(10), 0)
                row.addView(View(this), p)
                i++
            }
        }
        appsLabel.visibility = if (rest.isEmpty()) View.GONE else View.VISIBLE
        wireFocus()

        if (dock.isNotEmpty()) {
            title.text = dock[0].label
            setGlow(dock[0].color)
        }
        val last: View? = if (lastFocusedId == View.NO_ID) null else findViewById(lastFocusedId)
        if (movingPkg != null) {
            for (c in dockCards) {
                val app = c.tag as App
                if (app.pkg == movingPkg) {
                    c.requestFocus()
                    showMoveHint(app)
                }
            }
        } else if (last != null) {
            last.requestFocus()
        } else if (dockCards.isNotEmpty()) {
            dockCards[0].requestFocus()
        }
    }

    // ---------------------------------------------------------------- reordering the dock

    private fun saveDockOrder() {
        getPreferences(MODE_PRIVATE).edit().putString("dock_order", TextUtils.join(",", dockOrder)).apply()
    }

    private fun startMove(app: App) {
        movingPkg = app.pkg
        orderBeforeMove = ArrayList(dockOrder)
        buildApps()
    }

    private fun showMoveHint(app: App) {
        title.text = "Przenoszenie: " + app.label + "  ·  strzałki przesuwają, OK zapisuje, Wstecz anuluje"
        title.alpha = 1f
    }

    /** In move mode the arrows slide the tile one place (or one row); OK keeps the order, Back undoes it. */
    private fun handleMoveKey(e: KeyEvent): Boolean {
        val moving = movingPkg ?: return false
        val k = e.keyCode
        val handled = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT ||
            k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN ||
            k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_BACK
        if (!handled) return false
        if (e.action != KeyEvent.ACTION_DOWN) return true
        // Only the apps actually shown in the dock, in order.
        val shown = ArrayList<String>()
        for (c in dockCards) shown.add((c.tag as App).pkg)
        val i = shown.indexOf(moving)
        val j = when (k) {
            KeyEvent.KEYCODE_DPAD_LEFT -> i - 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> i + 1
            KeyEvent.KEYCODE_DPAD_UP -> i - cols
            KeyEvent.KEYCODE_DPAD_DOWN -> i + cols
            else -> {
                if (k == KeyEvent.KEYCODE_BACK) {
                    dockOrder.clear()
                    dockOrder.addAll(orderBeforeMove)
                }
                movingPkg = null
                saveDockOrder()
                buildApps()
                for (c in dockCards) if ((c.tag as App).pkg == moving) c.requestFocus()
                return true
            }
        }
        if (i < 0 || j < 0 || j >= shown.size || j == i) return true
        // Insert, don't swap: the tiles in between shift by one place.
        shown.removeAt(i)
        shown.add(j, moving)
        val rest = ArrayList(dockOrder)
        rest.removeAll(shown.toSet())    // pinned apps that aren't installed keep their place at the end
        dockOrder.clear()
        dockOrder.addAll(shown)
        dockOrder.addAll(rest)
        buildApps()
        return true
    }

    /** A 16:9 card with the app's banner; the name shows under it while focused. */
    private fun tile(app: App, inDock: Boolean): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.clipChildren = false
        box.clipToPadding = false

        val card: FrameLayout = AspectFrame(this)
        card.id = View.generateViewId()
        card.isFocusable = true
        card.isClickable = true
        card.tag = app
        card.clipToOutline = true
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, dp(10).toFloat())
            }
        }
        val bg = GradientDrawable()
        bg.setColor(if (app.isBanner) 0xFF1C1C1E.toInt() else darken(app.color, 0.45f))
        card.background = bg

        val img = ImageView(this)
        img.setImageDrawable(app.art)
        if (app.isBanner) {
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            card.addView(img, FrameLayout.LayoutParams(-1, -1))
        } else {
            img.scaleType = ImageView.ScaleType.FIT_CENTER
            card.addView(img, FrameLayout.LayoutParams(-1, -1))
            img.setPadding(dp(22), dp(14), dp(22), dp(14))
        }

        // Sheen over the art while focused.
        val sheen = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x26FFFFFF, 0x00FFFFFF, 0x00FFFFFF))
        sheen.cornerRadius = dp(10).toFloat()
        val shine = View(this)
        shine.background = sheen
        shine.alpha = 0f
        card.addView(shine, FrameLayout.LayoutParams(-1, -1))

        // Focus ring outside the tile, as on Google TV: a white line with a small gap, so it never
        // touches white tiles, and a faint dark edge so it still shows on a bright sky.
        val holder = FrameLayout(this)
        holder.clipChildren = false
        holder.clipToPadding = false
        val gap = dp(3)
        val line = dp(3)
        val white = GradientDrawable()
        white.cornerRadius = (dp(10) + gap + line).toFloat()
        white.setStroke(line, Color.WHITE)
        val edge = GradientDrawable()
        edge.cornerRadius = (dp(10) + gap + line + dp(1)).toFloat()
        edge.setStroke(dp(1), 0x59000000)
        val ringBg = LayerDrawable(arrayOf<Drawable>(edge, white))
        ringBg.setLayerInset(1, dp(1), dp(1), dp(1), dp(1))
        // Drawn as an overlay so it takes no part in layout and may extend past the tile.
        val out = gap + line + dp(1)
        ringBg.alpha = 0
        holder.overlay.add(ringBg)
        holder.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            ringBg.setBounds(-out, -out, (r - l) + out, (b - t) + out)
        }
        holder.addView(card, FrameLayout.LayoutParams(-1, -2))
        box.addView(holder, LinearLayout.LayoutParams(-1, -2))

        val label = text(11f, 500, Color.WHITE)
        label.text = app.label
        label.setSingleLine(true)
        label.ellipsize = TextUtils.TruncateAt.END
        label.gravity = Gravity.CENTER
        label.alpha = 0f
        if (!inDock) box.addView(label, llp(-1, -2, 0, dp(10), 0, 0))

        card.setOnClickListener {
            launch(Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        }
        card.setOnLongClickListener {
            showAppMenu(app)
            true
        }
        card.setOnFocusChangeListener { v, has ->
            val s = if (has) (if (inDock) 1.12f else 1.1f) else 1f
            holder.animate().scaleX(s).scaleY(s)
                .setInterpolator(if (has) OvershootInterpolator(1.8f) else DecelerateInterpolator())
                .setDuration(if (has) 320 else 200).start()
            val fade = ValueAnimator.ofInt(ringBg.alpha, if (has) 255 else 0).setDuration(160)
            fade.addUpdateListener { an -> ringBg.alpha = an.animatedValue as Int }
            fade.start()
            v.animate().translationZ(if (has) dp(14).toFloat() else 0f)
                .setInterpolator(if (has) OvershootInterpolator(1.8f) else DecelerateInterpolator())
                .setDuration(if (has) 320 else 200).start()
            shine.animate().alpha(if (has) 1f else 0f).setDuration(160).start()
            label.animate().alpha(if (has) 1f else 0f).translationY(if (has) dp(4).toFloat() else 0f).setDuration(200).start()
            if (!has) return@setOnFocusChangeListener
            lastFocusedId = v.id
            if (inDock) {
                title.text = app.label
                title.animate().alpha(1f).setDuration(200).start()
                animateGlow(app.color)
                fadeGlow(1f)
                scroll.smoothScrollTo(0, 0)
            } else {
                fadeGlow(0.35f)
                title.animate().alpha(0f).setDuration(200).start()
                scrollToRow(box)
            }
        }

        (if (inDock) dockCards else gridCards).add(card)
        return box
    }

    /** Explicit D-pad targets: one row per press, ends of rows and of the top bar don't wrap. */
    private fun wireFocus() {
        val d = dockCards.size
        val g = gridCards.size
        for (i in pills.indices) {
            val p = pills[i]
            p.nextFocusLeftId = if (i == 0) p.id else pills[i - 1].id
            p.nextFocusRightId = if (i == pills.size - 1) p.id else pills[i + 1].id
            p.nextFocusUpId = p.id
            p.nextFocusDownId = if (d > 0) dockCards[Math.min(d - 1, cols / 2)].id else p.id
        }
        val topId = pills[0].id
        for (i in 0 until d) {
            val c = dockCards[i]
            val col = i % cols
            val lastLine = i / cols == (d - 1) / cols
            c.nextFocusUpId = if (i < cols) topId else dockCards[i - cols].id
            c.nextFocusLeftId = if (col == 0) c.id else dockCards[i - 1].id
            c.nextFocusRightId = if (col == cols - 1 || i == d - 1) c.id else dockCards[i + 1].id
            c.nextFocusDownId = when {
                !lastLine -> dockCards[Math.min(i + cols, d - 1)].id
                g > 0 -> gridCards[Math.min(col, g - 1)].id
                else -> c.id
            }
        }
        val lastRow = (g - 1) / cols
        for (j in 0 until g) {
            val c = gridCards[j]
            val r = j / cols
            val col = j % cols
            c.nextFocusUpId = if (r == 0) {
                if (d > 0) dockCards[Math.min((d - 1) / cols * cols + col, d - 1)].id else topId
            } else gridCards[j - cols].id
            c.nextFocusDownId = when {
                j + cols < g -> gridCards[j + cols].id
                r < lastRow -> gridCards[g - 1].id
                else -> c.id
            }
            c.nextFocusLeftId = if (col == 0) c.id else gridCards[j - 1].id
            c.nextFocusRightId = if (col == cols - 1 || j == g - 1) c.id else gridCards[j + 1].id
        }
    }

    private fun scrollToRow(tileBox: View) {
        val row = tileBox.parent as View
        val y = grid.top + row.top
        val screenH = resources.displayMetrics.heightPixels
        // First grid row: slide the dock band up to the top edge; later rows centre on screen.
        val band = dockRow.parent as View
        val target = if (grid.indexOfChild(row) == 0) hero.top + band.top + dockRow.top - dp(22)
        else y - (screenH * 0.42f).toInt()
        val max = Math.max(0, content.height - scroll.height)
        scroll.smoothScrollTo(0, Math.max(0, Math.min(target, max)))
    }

    // ---------------------------------------------------------------- menus

    /** Rounded dark list used by every dropdown menu. */
    private fun menuList(): LinearLayout {
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(8), dp(8), dp(8), dp(8))
        val bg = GradientDrawable()
        bg.cornerRadius = dp(16).toFloat()
        bg.setColor(0xF02A2A2E.toInt())
        bg.setStroke(dp(1), 0x26FFFFFF)
        list.background = bg
        return list
    }

    private fun showInputs(anchor: View) {
        val list = menuList()
        val pw = PopupWindow(list, dp(200), -2, true)
        val rows = ArrayList<TextView>()

        val tim = getSystemService(TV_INPUT_SERVICE) as TvInputManager?
        val inputs = ArrayList<TvInputInfo>()
        if (tim != null) for (t in tim.tvInputList) {
            if (t.isPassthroughInput && !t.isHidden(this)) inputs.add(t)
        }
        inputs.sortWith { x, y -> inputLabel(x).compareTo(inputLabel(y), ignoreCase = true) }
        for (t in inputs) {
            rows.add(inputRow(inputLabel(t), R.drawable.ic_settings_input_hdmi) {
                val i = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(t.id))
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!launch(i)) openPackage(inputPickerPkg)
            })
        }
        if (isInstalled(liveTvPkg)) rows.add(inputRow("Telewizja", R.drawable.ic_live_tv) { openPackage(liveTvPkg) })
        if (inputs.isEmpty() && isInstalled(inputPickerPkg)) {
            rows.add(inputRow("Wszystkie źródła…", R.drawable.ic_input) { openPackage(inputPickerPkg) })
        }

        if (rows.isEmpty()) rows.add(inputRow("Ustawienia", R.drawable.ic_settings) { launch(Intent(Settings.ACTION_SETTINGS)) })
        showMenu(anchor, list, pw, rows)
    }

    /** Settings pill: system settings, or the city used for the weather. */
    private fun showSettingsMenu(anchor: View) {
        val list = menuList()
        val pw = PopupWindow(list, dp(240), -2, true)
        val rows = ArrayList<TextView>()
        rows.add(inputRow("Ustawienia systemu", R.drawable.ic_settings) { launch(Intent(Settings.ACTION_SETTINGS)) })
        val c = weather.city()
        rows.add(inputRow("Miasto pogody: " + (if (c.isEmpty()) "brak" else c), R.drawable.ic_settings) { askCity() })
        for (r in rows) {
            r.setSingleLine(true)
            r.ellipsize = TextUtils.TruncateAt.END
        }
        showMenu(anchor, list, pw, rows)
    }

    /** Text box (TV on-screen keyboard) for the weather city. */
    private fun askCity() {
        val input = EditText(this)
        input.setSingleLine(true)
        input.setText(weather.city())
        input.setSelectAllOnFocus(true)
        input.imeOptions = EditorInfo.IME_ACTION_DONE
        val box = FrameLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(input)
        val d = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Miasto pogody")
            .setView(box)
            .setPositiveButton("Zapisz") { _, _ -> saveCity(input.text.toString()) }
            .setNegativeButton("Anuluj", null)
            .create()
        input.setOnEditorActionListener { _, _, _ ->
            d.dismiss()
            saveCity(input.text.toString())
            true
        }
        d.show()
    }

    private fun saveCity(name: String) {
        weather.setCity(name) { found ->
            Toast.makeText(this,
                if (found != null) "Pogoda dla: $found" else "Nie znaleziono miasta „" + name.trim() + "”",
                Toast.LENGTH_LONG).show()
        }
    }

    /** Shared by the Inputs and Wi-Fi menus: wire the rows, then drop the popup under the pill. */
    private fun showMenu(anchor: View, list: LinearLayout, pw: PopupWindow, rows: List<TextView>) {
        for (r in rows) {
            r.setOnClickListener { v ->
                pw.dismiss()
                (v.tag as Runnable).run()
            }
            list.addView(r, LinearLayout.LayoutParams(-1, dp(36)))
        }
        for (i in rows.indices) {
            val r = rows[i]
            r.nextFocusUpId = rows[Math.max(0, i - 1)].id
            r.nextFocusDownId = rows[Math.min(rows.size - 1, i + 1)].id
            r.nextFocusLeftId = r.id
            r.nextFocusRightId = r.id
        }
        pw.isOutsideTouchable = true
        pw.elevation = dp(16).toFloat()
        pw.setOnDismissListener {
            inputsPopup = null
            anchor.requestFocus()
        }
        inputsPopup = pw
        pw.showAsDropDown(anchor, 0, dp(8), Gravity.START)
        rows[0].requestFocus()
    }

    /** Wi-Fi menu: the current network, up to three others nearby, then "Więcej…" for Settings.
     *  Apps can't switch networks themselves, so picking another network opens the Wi-Fi list. */
    private fun showWifi(anchor: View) {
        val list = menuList()
        val pw = PopupWindow(list, dp(260), -2, true)
        val rows = ArrayList<TextView>()
        val openWifi = Runnable { launch(Intent(Settings.ACTION_WIFI_SETTINGS)) }

        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        var current: String? = null
        try {
            val info = wm.connectionInfo
            if (info != null && info.networkId != -1) {
                val s = info.ssid
                if (s != null && !s.contains("unknown ssid")) current = s.replace("\"", "")
                val pct = WifiManager.calculateSignalLevel(info.rssi, 101)
                rows.add(inputRow("✓  " + (current ?: "Połączono") + "  ·  " + pct + "%", R.drawable.ic_wifi, openWifi))
            }
        } catch (ignored: SecurityException) {
        }
        try {
            wm.startScan()   // refresh for next time; the system throttles this
            val scan = ArrayList<ScanResult>(wm.scanResults)
            scan.sortWith { x, y -> Integer.compare(y.level, x.level) }
            val seen = HashSet<String>()
            if (current != null) seen.add(current)
            for (r in scan) {
                val ssid = r.SSID
                if (ssid == null || ssid.isEmpty() || !seen.add(ssid)) continue
                rows.add(inputRow(ssid, R.drawable.ic_wifi, openWifi))
                if (rows.size >= 4) break
            }
        } catch (ignored: SecurityException) {
        }
        rows.add(inputRow("Więcej…", R.drawable.ic_settings, openWifi))
        for (r in rows) {
            r.setSingleLine(true)
            r.ellipsize = TextUtils.TruncateAt.END
        }
        showMenu(anchor, list, pw, rows)
    }

    // ---------------------------------------------------------------- notifications

    private class Note(val id: Long, val time: Long, val title: String?, val text: String?, val read: Boolean)

    /** Newest first; empty if LiteTV Pilot is missing or refuses. */
    private fun readNotes(): List<Note> {
        val r = ArrayList<Note>()
        try {
            contentResolver.query(NOTIFY_URI, null, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    r.add(Note(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getInt(4) != 0))
                }
            }
        } catch (ignored: RuntimeException) {
        }
        return r
    }

    /**
     * EN: LiteTV Pilot checks for rain in the background (bell and ticker), so it needs the weather place.
     * PL: LiteTV Pilot sprawdza deszcz w tle (dzwonek i ticker), więc potrzebuje miejsca pogody.
     */
    private fun sendWeatherPlace() {
        val p = getSharedPreferences("weather", MODE_PRIVATE)
        val lat = p.getString("lat", null)
        val lon = p.getString("lon", null)
        if (lat == null || lon == null) return
        try {
            contentResolver.call(PILOT_URI, "location", "$lat,$lon", null)
        } catch (ignored: RuntimeException) {   // LiteTV Pilot missing or older
        }
    }

    /** Dot for unread; swing when a newer notification arrived while the home screen is visible. */
    private fun updateBell(animate: Boolean) {
        if (bell == null) return
        val notes = readNotes()
        val unread = notes.any { !it.read }
        bellDot.visibility = if (unread) View.VISIBLE else View.GONE
        val newest = if (notes.isEmpty()) 0 else notes[0].id
        if (animate && lastNotifyId >= 0 && newest > lastNotifyId) swingBell()
        lastNotifyId = newest
    }

    private fun swingBell() {
        val bell = bell ?: return
        bell.pivotX = bell.width / 2f
        bell.pivotY = dp(4).toFloat()
        val a = ObjectAnimator.ofFloat(bell, View.ROTATION, 0f, -22f, 18f, -12f, 8f, -4f, 0f)
        a.duration = 900
        a.start()
    }

    /** Bell menu: the four newest, then "Więcej…" for the full list in LiteTV Pilot. */
    private fun showNotifications(anchor: View) {
        val list = menuList()
        val pw = PopupWindow(list, dp(300), -2, true)
        val rows = ArrayList<TextView>()
        val openAll = Runnable {
            try {
                startActivity(Intent().setClassName(PILOT, "$PILOT.NotificationsActivity"))
            } catch (e: RuntimeException) {
                Toast.makeText(this, "Brak aplikacji LiteTV Pilot", Toast.LENGTH_SHORT).show()
            }
        }
        val notes = readNotes()
        val hm = DateFormat.getTimeFormat(this)
        for (i in 0 until Math.min(4, notes.size)) {
            val n = notes[i]
            val whenText = if (DateUtils.isToday(n.time)) hm.format(n.time) else DateFormat.format("d.MM", n.time).toString()
            rows.add(inputRow((if (n.read) "" else "● ") + whenText + "  " + n.title, R.drawable.ic_notifications, openAll))
        }
        if (notes.isEmpty()) rows.add(inputRow("Brak powiadomień", R.drawable.ic_notifications, openAll))
        rows.add(inputRow("Więcej…", R.drawable.ic_settings, openAll))
        for (r in rows) {
            r.setSingleLine(true)
            r.ellipsize = TextUtils.TruncateAt.END
        }
        // Popup is wider than the pill: keep it on screen by aligning its right edge with the bell.
        showMenu(anchor, list, pw, rows)
        pw.update(anchor, dp(30) - dp(300), dp(8), -1, -1)
    }

    private fun inputLabel(t: TvInputInfo): String {
        var c: CharSequence? = t.loadCustomLabel(this)
        if (c == null || c.isEmpty()) c = t.loadLabel(this)
        return "$c"
    }

    private fun inputRow(label: String, icon: Int, action: Runnable): TextView {
        val r = text(13f, 400, Color.WHITE)
        r.text = label
        setIcon(r, icon, 18f, Color.WHITE)
        r.tag = action
        r.id = View.generateViewId()
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(dp(14), 0, dp(14), 0)
        r.isFocusable = true
        val bg = GradientDrawable()
        bg.cornerRadius = dp(10).toFloat()
        bg.setColor(Color.TRANSPARENT)
        r.background = bg
        r.setOnFocusChangeListener { _, has ->
            bg.setColor(if (has) 0xF2FFFFFF.toInt() else Color.TRANSPARENT)
            r.setTextColor(if (has) 0xFF111111.toInt() else Color.WHITE)
            r.compoundDrawableTintList = ColorStateList.valueOf(if (has) 0xFF111111.toInt() else Color.WHITE)
        }
        return r
    }

    // ---------------------------------------------------------------- status

    private fun updateClock() {
        val now = Calendar.getInstance()
        val h = now.get(Calendar.HOUR_OF_DAY)
        greeting.text = if (h < 5) "DOBRANOC" else if (h < 18) "DZIEŃ DOBRY" else "DOBRY WIECZÓR"
        val is24 = DateFormat.is24HourFormat(this)
        clock.text = SimpleDateFormat(if (is24) "H:mm" else "h:mm", Locale.getDefault()).format(now.time)
        ampm.text = if (is24) "" else if (h < 12) "AM" else "PM"
        date.text = SimpleDateFormat("EEEE  d MMMM", Locale.getDefault()).format(now.time).uppercase(Locale.getDefault())
    }

    private fun updateWifi() {
        var name = "Wi-Fi"
        try {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager?
            val info = wm?.connectionInfo
            if (info != null) {
                val s = info.ssid
                if (s != null && !s.contains("unknown ssid")) name = s.replace("\"", "")
            }
        } catch (ignored: SecurityException) {
        }
        wifiPill.text = name
    }

    // ---------------------------------------------------------------- glow

    private fun setGlow(color: Int) {
        glowColor = color
        val g = GradientDrawable()
        g.gradientType = GradientDrawable.RADIAL_GRADIENT
        g.setGradientCenter(0.5f, 0.78f)
        g.gradientRadius = resources.displayMetrics.widthPixels * 0.62f
        g.colors = intArrayOf(withAlpha(color, 0.5f), withAlpha(color, 0.14f), Color.TRANSPARENT)
        glow.background = g
    }

    private fun animateGlow(to: Int) {
        glowAnim?.cancel()
        val anim = ValueAnimator.ofObject(ArgbEvaluator(), glowColor, to)
        anim.duration = 450
        anim.addUpdateListener { a -> setGlow(a.animatedValue as Int) }
        anim.start()
        glowAnim = anim
    }

    private fun fadeGlow(alpha: Float) {
        glow.animate().alpha(alpha).setDuration(300).start()
        // The grid sits over the photo's busiest middle part, so dim it while browsing apps.
        gridShade.animate().alpha(if (alpha < 1f) 1f else 0f).setDuration(300).start()
    }

    // ---------------------------------------------------------------- wallpaper

    private fun wallpaperLayer(): ImageView {
        val v = ImageView(this)
        v.scaleType = ImageView.ScaleType.CENTER_CROP
        return v
    }

    /** "night" between sunset and sunrise (from the weather data), otherwise "day". */
    private fun currentWallSet(): String {
        var night = weather.isNight()
        if (night && nightWalls.isEmpty()) night = false
        if (!night && dayWalls.isEmpty()) night = nightWalls.isNotEmpty()
        return if (night) "night" else "day"
    }

    /** Decode the next photo off the main thread, then crossfade it in over the current one. */
    private fun nextWallpaper() {
        handler.removeCallbacks(rotateWallpaper)
        val set = currentWallSet()
        val walls = if (set == "night") nightWalls else dayWalls
        if (walls.isEmpty()) return
        if (set != wallSet) wallIndex = getPreferences(MODE_PRIVATE).getInt("wallpaper_$set", -1)
        wallSet = set
        wallIndex = (wallIndex + 1) % walls.size
        getPreferences(MODE_PRIVATE).edit().putInt("wallpaper_$set", wallIndex).apply()
        wallChangedAt = SystemClock.elapsedRealtime()
        val name = walls[wallIndex]
        Thread {
            val result = Wallpapers.decode(this, name)
            runOnUiThread { showWallpaper(result) }
        }.start()
        scheduleWallpaper(WALLPAPER_INTERVAL_MS)
    }

    /** Back on the home screen: decode the same photo again and show it at once, without a fade. */
    private fun reloadWallpaper() {
        val walls = if (wallSet == "night") nightWalls else dayWalls
        if (wallIndex < 0 || wallIndex >= walls.size) {
            nextWallpaper()
            return
        }
        val name = walls[wallIndex]
        Thread {
            val bm = Wallpapers.decode(this, name)
            runOnUiThread {
                if (bm == null || isDestroyed) return@runOnUiThread
                wallReleased = false
                wallFront.setImageBitmap(bm)
                wallFront.alpha = 1f
            }
        }.start()
    }

    private fun refreshWalls() {
        dayWalls = Wallpapers.list(this, "day")
        nightWalls = Wallpapers.list(this, "night")
    }

    private fun showWallpaper(bm: Bitmap?) {
        if (bm == null || isDestroyed) return
        wallReleased = false
        // Swap roles: the old front becomes the back, the new photo fades in on top.
        val old = wallFront
        wallFront = wallBack
        wallBack = old
        val root = wallFront.parent as ViewGroup
        root.removeView(wallFront)
        root.addView(wallFront, 1, FrameLayout.LayoutParams(-1, -1))
        wallFront.setImageBitmap(bm)
        wallFront.alpha = 0f
        wallFront.animate().alpha(1f).setDuration(if (firstWallpaper) 600L else 2000L).withEndAction {
            wallBack.setImageDrawable(null) // release the previous photo
        }.start()
        firstWallpaper = false
    }

    private fun scheduleWallpaper(delay: Long) {
        handler.removeCallbacks(rotateWallpaper)
        handler.postDelayed(rotateWallpaper, Math.max(1000L, delay))
    }

    /** Average the banner's vivid pixels, then push saturation so the glow reads as a colour. */
    private fun sampleColor(pkg: String, d: Drawable?): Int {
        colorCache[pkg]?.let { return it }
        var color = 0xFF3A3A3A.toInt()
        try {
            val bm = Bitmap.createBitmap(24, 14, Bitmap.Config.ARGB_8888)
            val c = Canvas(bm)
            d!!.setBounds(0, 0, 24, 14)
            d.draw(c)
            val hsv = FloatArray(3)
            var r = 0.0
            var g = 0.0
            var b = 0.0
            var w = 0.0
            for (y in 0 until 14) for (x in 0 until 24) {
                val p = bm.getPixel(x, y)
                if (Color.alpha(p) < 128) continue
                Color.colorToHSV(p, hsv)
                val weight = 0.05 + hsv[1] * hsv[2]
                r += Color.red(p) * weight
                g += Color.green(p) * weight
                b += Color.blue(p) * weight
                w += weight
            }
            bm.recycle()
            if (w > 0) {
                Color.colorToHSV(Color.rgb((r / w).toInt(), (g / w).toInt(), (b / w).toInt()), hsv)
                if (hsv[1] > 0.12f) {
                    hsv[1] = Math.max(hsv[1], 0.75f)
                    hsv[2] = 0.85f
                } else {
                    hsv[1] = 0f
                    hsv[2] = 0.45f
                }
                color = Color.HSVToColor(hsv)
            }
        } catch (ignored: RuntimeException) {
        }
        colorCache[pkg] = color
        return color
    }

    // ---------------------------------------------------------------- entrance

    private fun playEntrance() {
        val header = hero.getChildAt(0)
        header.alpha = 0f
        header.translationY = -dp(12).toFloat()
        header.animate().alpha(1f).translationY(0f).setDuration(500).setStartDelay(80).start()
        title.alpha = 0f
        title.animate().alpha(1f).setDuration(500).setStartDelay(200).start()
        for (i in 0 until dockRow.childCount) {
            val t = dockRow.getChildAt(i)
            t.alpha = 0f
            t.translationY = dp(24).toFloat()
            t.animate().alpha(1f).translationY(0f).setInterpolator(DecelerateInterpolator(2f))
                .setDuration(450).setStartDelay(160 + i * 60L).start()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun launch(i: Intent): Boolean = try {
        if (!i.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
        true
    } catch (e: RuntimeException) {
        false
    }

    private fun isInstalled(pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        return try {
            packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun openPackage(pkg: String?) {
        if (pkg == null) return
        val i = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
        if (i != null) launch(i)
    }

    /** Bundled Roboto variable font at the given weight; falls back to the system font. */
    private fun roboto(weight: Int): Typeface = fonts.getOrPut(weight) {
        Typeface.Builder(assets, "fonts/Roboto.ttf")
            .setFontVariationSettings("'wght' $weight").setWeight(weight).build()
            ?: Typeface.create("sans-serif", Typeface.NORMAL)
    }

    /** Hold OK on a tile: open, move or (un)pin, close (end its background process), or app info. */
    private fun showAppMenu(app: App) {
        val inDock = dockOrder.contains(app.pkg)
        val items = ArrayList<String>()
        val actions = ArrayList<Runnable>()
        items.add("Otwórz")
        actions.add(Runnable {
            launch(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        })
        if (inDock) {
            items.add("Przenieś")
            actions.add(Runnable { startMove(app) })
            items.add("Usuń z ulubionych")
            actions.add(Runnable {
                dockOrder.remove(app.pkg)
                saveDockOrder()
                buildApps()
            })
        } else {
            items.add("Dodaj do ulubionych")
            actions.add(Runnable {
                dockOrder.add(app.pkg)
                saveDockOrder()
                buildApps()
            })
        }
        items.add("Zamknij aplikację")
        actions.add(Runnable {
            // TCL ignores killBackgroundProcesses from apps, so ask LiteTV Pilot (io.github.tslowinski.litetv.pilot) to
            // force stop it through its accessibility service; fall back to the plain call.
            try {
                startActivityForResult(Intent().setClassName(PILOT, "$PILOT.StopActivity").putExtra("pkg", app.pkg), 7)
            } catch (e: RuntimeException) {
                (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(app.pkg)
                Toast.makeText(this, "Zamknięto: " + app.label, Toast.LENGTH_SHORT).show()
            }
        })
        items.add("Informacje o aplikacji")
        actions.add(Runnable {
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", app.pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(app.label)
            .setItems(items.toTypedArray()) { _, which -> actions[which].run() }
            .show()
    }

    /** Material Symbols icon before the text, tinted to match it. */
    private fun setIcon(t: TextView, res: Int, size: Float, color: Int) {
        val d = getDrawable(res)!!.mutate()
        d.setBounds(0, 0, dp(size), dp(size))
        t.setCompoundDrawablesRelative(d, null, null, null)
        t.compoundDrawablePadding = dp(6)
        t.compoundDrawableTintList = ColorStateList.valueOf(color)
    }

    private fun text(sp: Float, weight: Int, color: Int): TextView {
        val t = TextView(this)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        t.typeface = roboto(weight)
        t.setTextColor(color)
        return t
    }

    private fun dp(v: Float): Int = Math.round(v * resources.displayMetrics.density)
    private fun dp(v: Int): Int = dp(v.toFloat())

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (handleMoveKey(e)) return true
        // Menu key on the remote opens the Inputs dropdown.
        if (e.keyCode == KeyEvent.KEYCODE_MENU && e.action == KeyEvent.ACTION_UP && pills.isNotEmpty()) {
            showInputs(pills[0])
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    /** 16:9 container. */
    internal class AspectFrame(c: Context) : FrameLayout(c) {
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY))
        }
    }

    /** ScrollView that never auto-scrolls to the focused child; the activity scrolls it by row. */
    internal class HomeScrollView(c: Context) : ScrollView(c) {
        override fun computeScrollDeltaToGetChildRectOnScreen(r: Rect): Int = 0
    }

    companion object {
        const val WALLPAPER_INTERVAL_MS = 10 * 60 * 1000L
        private const val PILOT = "io.github.tslowinski.litetv.pilot"
        private val NOTIFY_URI: Uri = Uri.parse("content://io.github.tslowinski.litetv.pilot.notify/items")
        private val PILOT_URI: Uri = Uri.parse("content://io.github.tslowinski.litetv.pilot.notify")

        private fun lp(w: Int, h: Int, gravity: Int, l: Int, t: Int, r: Int, b: Int): FrameLayout.LayoutParams {
            val p = FrameLayout.LayoutParams(w, h, gravity)
            p.setMargins(l, t, r, b)
            return p
        }

        private fun llp(w: Int, h: Int, l: Int, t: Int, r: Int, b: Int): LinearLayout.LayoutParams {
            val p = LinearLayout.LayoutParams(w, h)
            p.setMargins(l, t, r, b)
            return p
        }

        private fun withAlpha(c: Int, a: Float): Int = Color.argb(Math.round(a * 255), Color.red(c), Color.green(c), Color.blue(c))

        private fun darken(c: Int, f: Float): Int =
            Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
    }
}
