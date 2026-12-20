package io.github.tslowinski.litetv.pilot

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import java.util.ArrayDeque

/**
 * Remote helper.
 * - Blue button: sleep menu ([SidePanel] overlay, so the movie keeps playing). A chosen time is applied by opening TCL's own sleep-timer
 *   screen, clicking the matching option and closing it, because only TCL's system settings app
 *   can set the timer.
 * - 3 and 1 minute before the timer runs out: a notice in the top-right corner.
 * - Long-press Home or the red button: [TasksActivity]; a short Home press still goes home.
 * - Green button: [NotificationsActivity] (notification history).
 * - Yellow button: camera-preview menu (overlay); cameras come from Protect TV's PipControlProvider.
 * - Notifications from home devices ([NotifyServer]): 3 s ticker in the top-right corner.
 * - Rain or snow coming ([RainWatch]): the same ticker and an entry under the bell.
 * - Force stop for that panel: ordinary apps may not stop other apps (TCL ignores
 *   killBackgroundProcesses), so the service opens each app's info screen and presses
 *   "Wymuś zatrzymanie" and then "OK", behind a full-screen notice.
 */
class SleepKeyService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var pendingLabel: String? = null      // e.g. "30 Min" or "Wyłącz"
    private var pendingSince = 0L
    private var scrolls = 0

    private var homeDown = false
    private var homeLongFired = false
    private val homeLong = Runnable {
        homeLongFired = true
        toggleTasksPanel()
    }

    private var notice: TextView? = null
    private val warn3 = Runnable { showNotice(false) }
    private val warn1 = Runnable { showNotice(true) }
    private val tick = Runnable { updateCountdown() }
    private val hideNotice = Runnable { removeNotice() }

    // Force stop state
    private val stopQueue = ArrayDeque<String>()
    private var stopping: String? = null
    private var stopStep = 0             // 1 = app info screen, 2 = confirm dialog, 3 = done
    private var stepSince = 0L
    private var stoppedCount = 0
    private var reopenAfterStop = false
    private var stopCover: TextView? = null
    private val stopPoll = Runnable { stopTick() }

    private var sleepPanel: SidePanel? = null
    private var cameraPanel: SidePanel? = null
    private var tasksPanel: SidePanel? = null
    private var quietStop = false
    private var coverText: String? = null
    private var resumeAfterTcl = false
    private var menuWasPlaying = false

    private var notifyServer: NotifyServer? = null
    private var rainWatch: RainWatch? = null
    private var ticker: TextView? = null
    private val hideTicker = Runnable { removeTicker() }

    override fun onServiceConnected() {
        instance = this
        scheduleWarnings()
        notifyServer = NotifyServer(this) { t, x -> showTicker(t, x) }.also { it.start() }
        rainWatch = RainWatch(this) { t, x -> showTicker(t, x) }.also { it.start() }
    }

    override fun onUnbind(i: Intent?): Boolean {
        instance = null; closePanels(); removeNotice(); removeStopCover(); removeTicker()
        main.removeCallbacksAndMessages(null)   // pending warnings belong to this (now dead) connection
        rainWatch?.stop()
        notifyServer?.stop()
        return super.onUnbind(i)
    }

    override fun onInterrupt() { }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        // While apps are being closed the remote must not reach the app info screen underneath
        // (it has an "Odinstaluj" button); the keys are swallowed for those 1-2 seconds.
        if (stopping != null || !stopQueue.isEmpty()) return true
        if (code == KeyEvent.KEYCODE_PROG_BLUE) {
            if (e.action == KeyEvent.ACTION_UP) toggleSleepPanel()
            return true
        }
        if (code == KeyEvent.KEYCODE_PROG_YELLOW) {
            if (e.action == KeyEvent.ACTION_UP) toggleCameraPanel()
            return true
        }
        // Red: recent apps (same as holding Home). Green: notification history.
        if (code == KeyEvent.KEYCODE_PROG_RED || code == KeyEvent.KEYCODE_PROG_GREEN) {
            if (e.action == KeyEvent.ACTION_UP) {
                if (code == KeyEvent.KEYCODE_PROG_RED) toggleTasksPanel()
                else {
                    closePanels()
                    val i = Intent(this, NotificationsActivity::class.java)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    startActivity(i)
                }
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_HOME) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                if (!homeDown) {
                    homeDown = true
                    homeLongFired = false
                    main.postDelayed(homeLong, LONG_PRESS_MS)
                }
            } else if (e.action == KeyEvent.ACTION_UP) {
                homeDown = false
                main.removeCallbacks(homeLong)
                if (!homeLongFired) { closePanels(); performGlobalAction(GLOBAL_ACTION_HOME) }
            }
            return true
        }
        return false   // every other key passes through untouched
    }

    private fun expired(): Boolean = SystemClock.uptimeMillis() - pendingSince > 5000

    override fun onAccessibilityEvent(ev: AccessibilityEvent) {
        val evPkg = ev.packageName
        if (evPkg == null || !TCL_PKG.contentEquals(evPkg)) return

        // The user picked an option in TCL's own sleep screen: remember it too.
        if (ev.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && pendingLabel == null) {
            val clicked = ev.text?.toString() ?: "null"
            for (l in SleepState.LABELS) {
                if (clicked == "[$l]") { remember(l); break }
            }
            return
        }
        val label = pendingLabel ?: return
        if (expired()) { pendingLabel = null; return }
        val root = rootInActiveWindow
        if (root == null || root.packageName == null || !TCL_PKG.contentEquals(root.packageName)) return

        var target: AccessibilityNodeInfo? = null
        val hits = root.findAccessibilityNodeInfosByText(label)
        for (n in hits) {
            val t = n.text
            if (t != null && label.contentEquals(t)) { target = n; break }
        }
        if (target == null) {
            // Option below the fold (e.g. "240 Min"): scroll the list and wait for the next event.
            if (scrolls < 6) {
                val list = findScrollable(root)
                if (list != null && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) scrolls++
            }
            return
        }
        val c = clickable(target) ?: return
        val done = label
        pendingLabel = null
        c.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        remember(done)
        main.postDelayed({
            performGlobalAction(GLOBAL_ACTION_BACK)
            val msg = if ("Wyłącz" == done) "Auto uśpienie wyłączone"
                      else "Telewizor wyłączy się za " + done.replace(" Min", " min")
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            if (resumeAfterTcl) resumeIfPaused(true)
            resumeAfterTcl = false
        }, 250)
    }

    // --- Side menus (overlays, so the movie underneath keeps playing) ----------------------------

    private fun closePanels() {
        sleepPanel?.close()
        cameraPanel?.close()
        tasksPanel?.close()
    }

    // --- Recent apps menu, and closing the app the user left for the home screen ----------------

    private fun toggleTasksPanel() {
        tasksPanel?.let { if (it.isShowing()) { it.close(); return } }
        closePanels()
        val p = SidePanel(this, "Ostatnie aplikacje", null, guardPlayback())
        val st = previewState()
        if (st != null && st.getString("active") != null) {
            p.makeRoomForPreview(st.getBoolean("large"), st.getBoolean("bottom"))
            p.setHole(true)
        }
        val apps = RecentApps.list(this)
        if (apps.isEmpty()) p.message("Brak aplikacji w tle")
        else {
            val all = ArrayList<String>()
            for (a in apps) if (KEEP != a.pkg) all.add(a.pkg)
            p.addItem("✕  Zamknij wszystkie", null, false) { closeApps(all, false) }
            p.addDivider()
            var first: View? = null
            val now = System.currentTimeMillis()
            for (a in apps) {
                val ago = if (now - a.lastUsed < 60_000) "przed chwilą"
                          else DateUtils.getRelativeTimeSpanString(a.lastUsed, now, DateUtils.MINUTE_IN_MILLIS).toString()
                val r = p.addItem(a.name, ago, false) {
                    a.launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { startActivity(a.launch) } catch (ignored: RuntimeException) { }
                }
                if (first == null) first = r
                val one = listOf(a.pkg)
                p.addItem("Zamknij", null, true) { closeApps(one, apps.size > 1) }
            }
            p.focus(first)
        }
        if (!show(p)) return
        tasksPanel = p
    }

    private fun closeApps(pkgs: List<String>, reopen: Boolean) {
        RecentApps.markClosed(this, pkgs)
        forceStop(pkgs, reopen)
    }

    private fun closeLeftApp() {
        if (stopping != null || !stopQueue.isEmpty()) return
        if (!onHome()) return                                   // user already moved on
        if (audio().isMusicActive) return                       // something still plays in the background
        val pkg = RecentApps.justLeft(this) ?: return
        if (KEEP == pkg) return                                 // Protect TV stays running in the background
        Log.i("LiteTV Pilot", "closing app left for home: $pkg")
        val one = listOf(pkg)
        RecentApps.markClosed(this, one)
        quietStop = true
        try {
            val pm = packageManager
            coverText = "Zamykanie: " + pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))
        } catch (ignored: Exception) { }
        forceStop(one, false)
    }

    private fun toggleSleepPanel() {
        sleepPanel?.let { if (it.isShowing()) { it.close(); return } }
        closePanels()
        val current = SleepState.label(this)
        val end = SleepState.end(this)
        var sub: String? = null
        if (end > 0) {
            val min = Math.max(1, Math.round((end - System.currentTimeMillis()) / 60_000.0))
            sub = "Wyłączy się za $min min"
        }
        val p = SidePanel(this, "Auto uśpienie", sub, guardPlayback())
        var focus: View? = null
        for (label in SleepState.LABELS) {
            val on = label == current
            val text = if ("Wyłącz" == label) "Wyłącz" else label.replace(" Min", " min")
            val r = p.addRow(text, on, Runnable { apply(label) })
            if (on || focus == null) focus = if (on) r else focus
        }
        val st = previewState()
        if (st != null && st.getString("active") != null) {
            p.makeRoomForPreview(st.getBoolean("large"), st.getBoolean("bottom"))
            p.setHole(true)
        }
        if (!show(p)) return
        sleepPanel = p
        p.focus(focus)
    }

    // Live preview while moving through the camera menu: the focused camera is shown in the preview
    // window after a short pause; Back puts the previous state back.
    private var previewBefore: String? = null      // camera shown when the menu opened (null = preview off)
    private var previewNow: String? = null         // camera the preview window shows now
    private var previewWanted: String? = null
    private val previewFocused = Runnable {
        val id = previewWanted
        if (id != null && id != previewNow) startPreview(id)
    }

    private fun startPreview(id: String) {
        previewNow = id
        pipAsync("start", id)
        cameraPanel?.setHole(true)
    }

    private fun toggleCameraPanel() {
        cameraPanel?.let { if (it.isShowing()) { it.close(); return } }
        closePanels()
        val guard = guardPlayback()
        var ref: SidePanel? = null
        val p = SidePanel(this, "Podgląd kamery", null, Runnable {
            main.removeCallbacks(previewFocused)
            if (!ref!!.wasPicked()) restorePreview()
            guard.run()
        })
        ref = p
        p.message("Ładowanie kamer…")
        // The preview window appears as soon as a camera row has the focus.
        val st = previewState()
        p.makeRoomForPreview(st != null && st.getBoolean("large"), st != null && st.getBoolean("bottom"))
        p.setHole(st != null && st.getString("active") != null)
        if (!show(p)) return
        cameraPanel = p
        Thread({
            val b = pip("cameras", null)
            main.post { if (p.isShowing()) fillCameras(p, b) }
        }, "pip-cameras").start()
    }

    private fun restorePreview() {
        if (previewNow == null || previewNow == previewBefore) return
        if (previewBefore == null) pipAsync("stop", null) else pipAsync("start", previewBefore)
        previewNow = previewBefore
    }

    private fun fillCameras(p: SidePanel, b: Bundle?) {
        if (b == null) { p.message("Brak aplikacji Protect TV"); return }
        b.getString("error")?.let { p.message(it); return }
        val ids = b.getStringArray("ids")
        val names = b.getStringArray("names")
        val active = b.getString("active")
        if (ids == null || names == null || ids.isEmpty()) { p.message("Brak kamer"); return }
        previewBefore = active
        previewNow = active
        p.clear()
        var focus: View? = null
        for (i in ids.indices) {
            val id = ids[i]
            val on = id == active
            val r = p.addRow(names[i], on, Runnable {
                main.removeCallbacks(previewFocused)
                if (id != previewNow) startPreview(id)   // already live: keep it
            }, Runnable {
                previewWanted = id
                main.removeCallbacks(previewFocused)
                main.postDelayed(previewFocused, PREVIEW_DELAY_MS)
            })
            if (on || focus == null) focus = if (on) r else focus
        }
        // The row focused on opening shows its camera at once (no half-second wait).
        if (active == null) startPreview(ids[0])
        if (active != null) p.addRow("Wyłącz podgląd", null, Runnable { previewNow = null; pipAsync("stop", null) },
                Runnable { main.removeCallbacks(previewFocused) })
        p.addDivider()
        val lay = booleanArrayOf(b.getBoolean("large"), b.getBoolean("bottom"))
        lateinit var size: TextView
        lateinit var corner: TextView
        val label = Runnable {
            size.text = "Rozmiar: " + (if (lay[0]) "duży" else "mały")
            corner.text = "Położenie: " + (if (lay[1]) "prawy dół" else "prawa góra")
            p.makeRoomForPreview(lay[0], lay[1])
        }
        size = p.addSetting("") { lay[0] = !lay[0]; label.run(); pipAsync("layout", "size") }
        corner = p.addSetting("") { lay[1] = !lay[1]; label.run(); pipAsync("layout", "corner") }
        label.run()
        p.focus(focus)
    }

    /** Protect TV's preview state (active camera, large, bottom), or null; at most 400 ms, no network. */
    private fun previewState(): Bundle? {
        val r = arrayOfNulls<Bundle>(1)
        val t = Thread({ r[0] = pip("state", null) }, "pip-state")
        t.start()
        try { t.join(400) } catch (ignored: InterruptedException) { }
        return r[0]
    }

    private fun pip(method: String, arg: String?): Bundle? =
            try { contentResolver.call(PIP, method, arg, null) }
            catch (e: RuntimeException) { Log.w("LiteTV Pilot", "Protect TV $method: $e"); null }

    private fun pipAsync(method: String, arg: String?) {
        Thread({
            val b = pip(method, arg)
            val err = if (b == null) "Brak aplikacji Protect TV" else b.getString("error")
            if (err != null) main.post { Toast.makeText(this, err, Toast.LENGTH_SHORT).show() }
        }, "pip-$method").start()
    }

    private fun show(p: SidePanel): Boolean =
            try { p.show(); true }
            catch (e: RuntimeException) { Log.w("LiteTV Pilot", "panel not shown: $e"); false }

    /**
     * Remembers whether something was playing when a menu opened; when the menu closes, presses
     * Play if it was paused meanwhile (a safety net for players that pause on losing focus).
     */
    private fun guardPlayback(): Runnable {
        val was = audio().isMusicActive
        menuWasPlaying = was
        return Runnable { if (was) resumeIfPaused(false) }
    }

    private fun resumeIfPaused(afterTcl: Boolean) {
        main.postDelayed({
            if (audio().isMusicActive) return@postDelayed
            if (!afterTcl && pendingLabel != null) return@postDelayed   // sleep option chosen: handled after TCL's screen
            Log.i("LiteTV Pilot", "playback paused by " + (if (afterTcl) "TCL sleep screen" else "menu") + ", pressing Play")
            val t = SystemClock.uptimeMillis()
            audio().dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
            audio().dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        }, if (afterTcl) 900L else 600L)
    }

    private fun audio(): AudioManager = getSystemService(AudioManager::class.java)

    // --- Force stop -----------------------------------------------------------------------------

    private fun stopNext() {
        main.removeCallbacks(stopPoll)
        val next = stopQueue.poll()
        stopping = next
        if (next == null) { finishStopping(); return }
        stopStep = 1
        stepSince = SystemClock.uptimeMillis()
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", next, null))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try { startActivity(i) } catch (e: RuntimeException) { stopNext(); return }
        main.postDelayed(stopPoll, 300)
    }

    private fun stopTick() {
        val app = stopping ?: return
        if (SystemClock.uptimeMillis() - stepSince > 5000) {      // screen never matched: skip app
            Log.w("LiteTV Pilot", "force stop timed out for $app")
            stopNext()
            return
        }
        val root = rootInActiveWindow
        if (root != null && root.packageName != null && TCL_PKG.contentEquals(root.packageName)) {
            if (stopStep == 1 && exact(root, app) != null) {
                val b = clickable(exact(root, FORCE_STOP))
                if (b != null) {
                    if (!b.isEnabled) { stoppedCount++; stopNext(); return }   // already stopped
                    b.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    stopStep = 2
                    stepSince = SystemClock.uptimeMillis()
                }
            } else if (stopStep == 2 && exact(root, FORCE_STOP) != null && exact(root, "Anuluj") != null) {
                val ok = clickable(exact(root, "OK"))
                if (ok != null) {
                    ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    Log.i("LiteTV Pilot", "force stopped $app")
                    stoppedCount++
                    stopStep = 3
                    main.postDelayed({ stopNext() }, 400)
                    return
                }
            }
        }
        main.postDelayed(stopPoll, 200)
    }

    private fun finishStopping() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        main.postDelayed({
            removeStopCover()
            if (reopenAfterStop) toggleTasksPanel()
            if (!quietStop) Toast.makeText(this, "Zatrzymano aplikacje: $stoppedCount", Toast.LENGTH_SHORT).show()
            quietStop = false
        }, 500)
    }

    private fun showStopCover() {
        removeStopCover()
        val v = TextView(this)
        v.text = coverText ?: "Zamykanie aplikacji…"
        coverText = null
        v.setTextColor(Color.WHITE)
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        v.gravity = Gravity.CENTER
        v.setBackgroundColor(Color.rgb(18, 18, 20))
        stopCover = v
        val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.OPAQUE)
        getSystemService(WindowManager::class.java).addView(v, lp)
    }

    private fun removeStopCover() {
        stopCover?.let {
            try { getSystemService(WindowManager::class.java).removeView(it) } catch (ignored: RuntimeException) { }
            stopCover = null
        }
    }

    private fun remember(label: String) {
        SleepState.set(this, label)
        scheduleWarnings()
    }

    // --- Warnings before the TV turns off ------------------------------------------------------

    private fun scheduleWarnings() {
        main.removeCallbacks(warn3)
        main.removeCallbacks(warn1)
        removeNotice()
        val end = SleepState.end(this)
        if (end == 0L) return
        val left = end - System.currentTimeMillis()
        if (left > 3 * 60_000L) main.postDelayed(warn3, left - 3 * 60_000L)
        if (left > 60_000L) main.postDelayed(warn1, left - 60_000L)
        else main.post(warn1)
    }

    private fun showNotice(countdown: Boolean) {
        if (instance !== this || SleepState.end(this) == 0L) return
        removeNotice()
        val v = pill()
        notice = v
        updateText(countdown)
        val lp = pillParams(if (onHome()) dp(84f) else dp(32f))   // below the home buttons
        try { getSystemService(WindowManager::class.java).addView(v, lp) }
        catch (e: RuntimeException) { Log.w("LiteTV Pilot", "sleep notice not shown: $e"); notice = null; return }
        if (countdown) main.postDelayed(tick, 1000)
        else main.postDelayed(hideNotice, 12_000)
    }

    /** Rounded dark pill with an orange border, used by the sleep warning and the ticker. */
    private fun pill(sp: Float = 22f): TextView {
        val v = TextView(this)
        v.setTextColor(Color.WHITE)
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        val p = dp(sp * 0.6f)
        v.setPadding(dp(sp), p, dp(sp), p)
        v.isSingleLine = true
        v.ellipsize = TextUtils.TruncateAt.END
        val bg = GradientDrawable()
        bg.setColor(Color.argb(230, 32, 33, 36))
        bg.setStroke(dp(sp / 11f), Color.rgb(255, 183, 77))
        bg.cornerRadius = dp(sp * 1.3f).toFloat()
        v.background = bg
        return v
    }

    private fun pillParams(y: Int): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.END
        lp.x = dp(40f)
        lp.y = y
        return lp
    }

    /** Adds a pill sized to its text (an overlay window would otherwise cut it short), at most maxWidth. */
    private fun addPill(v: TextView, y: Int, maxWidth: Int) {
        val lp = pillParams(y)
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        lp.width = Math.min(v.measuredWidth, maxWidth)
        try { getSystemService(WindowManager::class.java).addView(v, lp) }
        catch (e: RuntimeException) { Log.w("LiteTV Pilot", "overlay not shown: $e") }
    }

    // --- Notification ticker -------------------------------------------------------------------

    private fun showTicker(title: String, text: String) {
        if (instance !== this) return   // service already unbound
        removeTicker()
        val v = pill(15f)
        ticker = v
        v.text = if (text.isEmpty()) "🔔  $title" else "🔔  $title  ·  $text"
        // Below the sleep warning when that one is on screen.
        var y = if (notice != null) dp(100f) else dp(32f)   // on home: +52, which also clears the sleep notice
        var maxW = dp(800f)
        // On the home screen: below its top-right buttons (keeps the bell and its swing visible) and
        // no wider than that button row, so it never covers the weather. Long text wraps to 2 lines.
        if (onHome()) {
            y += dp(52f)
            maxW = dp(290f)
            v.isSingleLine = false
            v.maxLines = 2
            v.text = if (text.isEmpty()) "🔔  $title" else "🔔  $title\n$text"
        }
        addPill(v, y, maxW)
        main.postDelayed(hideTicker, 3000)
    }

    private fun onHome(): Boolean {
        val root = rootInActiveWindow
        return root != null && StopActivity.CALLER.contentEquals(root.packageName?.toString() ?: "null")
    }

    private fun removeTicker() {
        main.removeCallbacks(hideTicker)
        ticker?.let {
            try { getSystemService(WindowManager::class.java).removeView(it) } catch (ignored: RuntimeException) { }
            ticker = null
        }
    }

    private fun updateText(countdown: Boolean) {
        val left = Math.max(0, SleepState.end(this) - System.currentTimeMillis())
        val t = if (countdown) String.format("Telewizor wyłączy się za %d:%02d", left / 60_000, (left / 1000) % 60)
                else "Telewizor wyłączy się za " + Math.max(1, Math.round(left / 60_000.0)) + " min"
        notice?.text = t
    }

    private fun updateCountdown() {
        if (notice == null) return
        if (SleepState.end(this) == 0L) { removeNotice(); return }
        updateText(true)
        main.postDelayed(tick, 1000)
    }

    private fun removeNotice() {
        main.removeCallbacks(tick)
        main.removeCallbacks(hideNotice)
        notice?.let {
            try { getSystemService(WindowManager::class.java).removeView(it) } catch (ignored: RuntimeException) { }
            notice = null
        }
    }

    private fun dp(v: Float): Int =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    companion object {
        const val TCL_PKG = "com.android.tv.settings"
        private const val LONG_PRESS_MS = 600L
        private const val FORCE_STOP = "Wymuś zatrzymanie"
        /** Never closed automatically or by "Zamknij wszystkie" (camera preview, background work). */
        private const val KEEP = "io.github.jezdd.protecttv"
        private const val PREVIEW_DELAY_MS = 500L
        private var instance: SleepKeyService? = null

        @JvmField val PIP: Uri = Uri.parse("content://io.github.jezdd.protecttv.pip")

        /** Called by the panel: apply a TCL sleep option by its on-screen label. */
        fun apply(label: String): Boolean {
            val s = instance ?: return false
            s.resumeAfterTcl = s.audio().isMusicActive || s.menuWasPlaying
            s.pendingLabel = label
            s.pendingSince = SystemClock.uptimeMillis()
            s.scrolls = 0
            val i = Intent("com.android.tv.settings.SLEEP_TIMER")
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            s.startActivity(i)
            s.main.postDelayed({ if (s.pendingLabel != null && s.expired()) s.pendingLabel = null }, 6000)
            return true
        }

        /** Opened by the blue button (and by PanelActivity, for adb tests). */
        fun showSleepPanelFromTest(cameras: Boolean): Boolean {
            val s = instance ?: return false
            s.main.post { if (cameras) s.toggleCameraPanel() else s.toggleSleepPanel() }
            return true
        }

        fun showTasksPanel(): Boolean {
            val s = instance ?: return false
            s.main.post { s.toggleTasksPanel() }
            return true
        }

        /** Called when the home screen comes to the front: closes the app the user just left. */
        fun homeShown() {
            val s = instance ?: return
            s.main.postDelayed({ s.closeLeftApp() }, 300)
        }

        /** Called by the recent-apps panel. Returns false if the service is not running. */
        fun forceStop(pkgs: List<String>, reopenPanel: Boolean): Boolean {
            val s = instance
            if (s == null || pkgs.isEmpty()) return false
            if (s.stopping == null && s.stopQueue.isEmpty()) {
                s.stoppedCount = 0
                s.closePanels()
                s.reopenAfterStop = reopenPanel
                s.showStopCover()
                s.stopQueue.addAll(pkgs)
                s.stopNext()
            } else {
                s.stopQueue.addAll(pkgs)
            }
            return true
        }

        private fun exact(root: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
            for (n in root.findAccessibilityNodeInfosByText(text)) {
                val t = n.text
                if (t != null && text.contentEquals(t)) return n
            }
            return null
        }

        private fun clickable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            var n = node
            while (n != null && !n.isClickable) n = n.parent
            return n
        }

        private fun findScrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) {
                val r = findScrollable(n.getChild(i))
                if (r != null) return r
            }
            return null
        }
    }
}
