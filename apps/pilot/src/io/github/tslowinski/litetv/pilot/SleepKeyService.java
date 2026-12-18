package io.github.tslowinski.litetv.pilot;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.util.Log;
import android.widget.Toast;
import java.util.ArrayDeque;
import java.util.List;

/**
 * Remote helper.
 * - Blue button: sleep menu ({@link SidePanel} overlay, so the movie keeps playing). A chosen time is applied by opening TCL's own sleep-timer
 *   screen, clicking the matching option and closing it, because only TCL's system settings app
 *   can set the timer.
 * - 3 and 1 minute before the timer runs out: a notice in the top-right corner.
 * - Long-press Home or the red button: {@link TasksActivity}; a short Home press still goes home.
 * - Green button: {@link NotificationsActivity} (notification history).
 * - Yellow button: camera-preview menu (overlay); cameras come from Protect TV's PipControlProvider.
 * - Notifications from home devices ({@link NotifyServer}): 3 s ticker in the top-right corner.
 * - Rain or snow coming ({@link RainWatch}): the same ticker and an entry under the bell.
 * - Force stop for that panel: ordinary apps may not stop other apps (TCL ignores
 *   killBackgroundProcesses), so the service opens each app's info screen and presses
 *   "Wymuś zatrzymanie" and then "OK", behind a full-screen notice.
 */
public class SleepKeyService extends AccessibilityService {
    static final String TCL_PKG = "com.android.tv.settings";
    private static final long LONG_PRESS_MS = 600;
    private static SleepKeyService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String pendingLabel;      // e.g. "30 Min" or "Wyłącz"
    private long pendingSince;
    private int scrolls;

    private boolean homeDown, homeLongFired;
    private final Runnable homeLong = () -> {
        homeLongFired = true;
        toggleTasksPanel();
    };

    private TextView notice;
    private final Runnable warn3 = () -> showNotice(false);
    private final Runnable warn1 = () -> showNotice(true);
    private final Runnable tick = this::updateCountdown;
    private final Runnable hideNotice = this::removeNotice;

    // Force stop state
    private static final String FORCE_STOP = "Wymuś zatrzymanie";
    private final ArrayDeque<String> stopQueue = new ArrayDeque<>();
    private String stopping;
    private int stopStep;             // 1 = app info screen, 2 = confirm dialog, 3 = done
    private long stepSince;
    private int stoppedCount;
    private boolean reopenAfterStop;
    private TextView stopCover;
    private final Runnable stopPoll = this::stopTick;

    private SidePanel sleepPanel, cameraPanel, tasksPanel;
    private boolean quietStop;
    /** Never closed automatically or by "Zamknij wszystkie" (camera preview, background work). */
    private static final String KEEP = "io.github.jezdd.protecttv";
    private String coverText;
    private boolean resumeAfterTcl, menuWasPlaying;

    private NotifyServer notifyServer;
    private RainWatch rainWatch;
    private TextView ticker;
    private final Runnable hideTicker = this::removeTicker;

    @Override protected void onServiceConnected() {
        instance = this;
        scheduleWarnings();
        notifyServer = new NotifyServer(this, this::showTicker);
        notifyServer.start();
        rainWatch = new RainWatch(this, this::showTicker);
        rainWatch.start();
    }
    @Override public boolean onUnbind(Intent i) {
        instance = null; closePanels(); removeNotice(); removeStopCover(); removeTicker();
        main.removeCallbacksAndMessages(null);   // pending warnings belong to this (now dead) connection
        if (rainWatch != null) rainWatch.stop();
        if (notifyServer != null) notifyServer.stop(); return super.onUnbind(i); }
    @Override public void onInterrupt() { }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        // While apps are being closed the remote must not reach the app info screen underneath
        // (it has an "Odinstaluj" button); the keys are swallowed for those 1-2 seconds.
        if (stopping != null || !stopQueue.isEmpty()) return true;
        if (code == KeyEvent.KEYCODE_PROG_BLUE) {
            if (e.getAction() == KeyEvent.ACTION_UP) toggleSleepPanel();
            return true;
        }
        if (code == KeyEvent.KEYCODE_PROG_YELLOW) {
            if (e.getAction() == KeyEvent.ACTION_UP) toggleCameraPanel();
            return true;
        }
        // Red: recent apps (same as holding Home). Green: notification history.
        if (code == KeyEvent.KEYCODE_PROG_RED || code == KeyEvent.KEYCODE_PROG_GREEN) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (code == KeyEvent.KEYCODE_PROG_RED) toggleTasksPanel();
                else {
                    closePanels();
                    Intent i = new Intent(this, NotificationsActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    startActivity(i);
                }
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_HOME) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (!homeDown) {
                    homeDown = true;
                    homeLongFired = false;
                    main.postDelayed(homeLong, LONG_PRESS_MS);
                }
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                homeDown = false;
                main.removeCallbacks(homeLong);
                if (!homeLongFired) { closePanels(); performGlobalAction(GLOBAL_ACTION_HOME); }
            }
            return true;
        }
        return false;   // every other key passes through untouched
    }

    /** Called by the panel: apply a TCL sleep option by its on-screen label. */
    static boolean apply(String label) {
        SleepKeyService s = instance;
        if (s == null) return false;
        s.resumeAfterTcl = s.audio().isMusicActive() || s.menuWasPlaying;
        s.pendingLabel = label;
        s.pendingSince = SystemClock.uptimeMillis();
        s.scrolls = 0;
        Intent i = new Intent("com.android.tv.settings.SLEEP_TIMER");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        s.startActivity(i);
        s.main.postDelayed(() -> { if (s.pendingLabel != null && s.expired()) s.pendingLabel = null; }, 6000);
        return true;
    }

    private boolean expired() { return SystemClock.uptimeMillis() - pendingSince > 5000; }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent ev) {
        if (ev.getPackageName() == null || !TCL_PKG.contentEquals(ev.getPackageName())) return;

        // The user picked an option in TCL's own sleep screen: remember it too.
        if (ev.getEventType() == AccessibilityEvent.TYPE_VIEW_CLICKED && pendingLabel == null) {
            String clicked = String.valueOf(ev.getText());
            for (String l : SleepState.LABELS) {
                if (clicked.equals("[" + l + "]")) { remember(l); break; }
            }
            return;
        }
        if (pendingLabel == null) return;
        if (expired()) { pendingLabel = null; return; }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null || !TCL_PKG.contentEquals(root.getPackageName())) return;

        AccessibilityNodeInfo target = null;
        List<AccessibilityNodeInfo> hits = root.findAccessibilityNodeInfosByText(pendingLabel);
        for (AccessibilityNodeInfo n : hits) {
            CharSequence t = n.getText();
            if (t != null && pendingLabel.contentEquals(t)) { target = n; break; }
        }
        if (target == null) {
            // Option below the fold (e.g. "240 Min"): scroll the list and wait for the next event.
            if (scrolls < 6) {
                AccessibilityNodeInfo list = findScrollable(root);
                if (list != null && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) scrolls++;
            }
            return;
        }
        AccessibilityNodeInfo c = target;
        while (c != null && !c.isClickable()) c = c.getParent();
        if (c == null) return;
        final String done = pendingLabel;
        pendingLabel = null;
        c.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        remember(done);
        main.postDelayed(() -> {
            performGlobalAction(GLOBAL_ACTION_BACK);
            String msg = "Wyłącz".equals(done) ? "Auto uśpienie wyłączone"
                    : "Telewizor wyłączy się za " + done.replace(" Min", " min");
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            if (resumeAfterTcl) resumeIfPaused(true);
            resumeAfterTcl = false;
        }, 250);
    }

    // --- Side menus (overlays, so the movie underneath keeps playing) ----------------------------

    static final android.net.Uri PIP = android.net.Uri.parse("content://io.github.jezdd.protecttv.pip");

    /** Opened by the blue button (and by PanelActivity, for adb tests). */
    static boolean showSleepPanelFromTest(boolean cameras) {
        SleepKeyService s = instance;
        if (s == null) return false;
        s.main.post(cameras ? s::toggleCameraPanel : s::toggleSleepPanel);
        return true;
    }

    private void closePanels() {
        if (sleepPanel != null) sleepPanel.close();
        if (cameraPanel != null) cameraPanel.close();
        if (tasksPanel != null) tasksPanel.close();
    }

    // --- Recent apps menu, and closing the app the user left for the home screen ----------------

    static boolean showTasksPanel() {
        SleepKeyService s = instance;
        if (s == null) return false;
        s.main.post(s::toggleTasksPanel);
        return true;
    }

    private void toggleTasksPanel() {
        if (tasksPanel != null && tasksPanel.isShowing()) { tasksPanel.close(); return; }
        closePanels();
        SidePanel p = new SidePanel(this, "Ostatnie aplikacje", null, guardPlayback());
        android.os.Bundle st = previewState();
        if (st != null && st.getString("active") != null) {
            p.makeRoomForPreview(st.getBoolean("large"), st.getBoolean("bottom"));
            p.setHole(true);
        }
        List<RecentApps.App> apps = RecentApps.list(this);
        if (apps.isEmpty()) p.message("Brak aplikacji w tle");
        else {
            List<String> all = new java.util.ArrayList<>();
            for (RecentApps.App a : apps) if (!KEEP.equals(a.pkg)) all.add(a.pkg);
            p.addItem("✕  Zamknij wszystkie", null, false, () -> closeApps(all, false));
            p.addDivider();
            android.view.View first = null;
            long now = System.currentTimeMillis();
            for (RecentApps.App a : apps) {
                String ago = now - a.lastUsed < 60_000 ? "przed chwilą"
                        : android.text.format.DateUtils.getRelativeTimeSpanString(a.lastUsed, now,
                                android.text.format.DateUtils.MINUTE_IN_MILLIS).toString();
                android.view.View r = p.addItem(a.name, ago, false, () -> {
                    a.launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(a.launch); } catch (RuntimeException ignored) { }
                });
                if (first == null) first = r;
                List<String> one = java.util.Collections.singletonList(a.pkg);
                p.addItem("Zamknij", null, true, () -> closeApps(one, apps.size() > 1));
            }
            p.focus(first);
        }
        if (!show(p)) return;
        tasksPanel = p;
    }

    private void closeApps(List<String> pkgs, boolean reopen) {
        RecentApps.markClosed(this, pkgs);
        forceStop(pkgs, reopen);
    }

    /** Called when the home screen comes to the front: closes the app the user just left. */
    static void homeShown() {
        SleepKeyService s = instance;
        if (s == null) return;
        s.main.postDelayed(s::closeLeftApp, 300);
    }

    private void closeLeftApp() {
        if (stopping != null || !stopQueue.isEmpty()) return;
        if (!onHome()) return;                                   // user already moved on
        if (audio().isMusicActive()) return;                     // something still plays in the background
        String pkg = RecentApps.justLeft(this);
        if (pkg == null) return;
        if (KEEP.equals(pkg)) return;                            // Protect TV stays running in the background
        Log.i("LiteTV Pilot", "closing app left for home: " + pkg);
        List<String> one = java.util.Collections.singletonList(pkg);
        RecentApps.markClosed(this, one);
        quietStop = true;
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            coverText = "Zamykanie: " + pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
        } catch (Exception ignored) { }
        forceStop(one, false);
    }

    private void toggleSleepPanel() {
        if (sleepPanel != null && sleepPanel.isShowing()) { sleepPanel.close(); return; }
        closePanels();
        String current = SleepState.label(this);
        long end = SleepState.end(this);
        String sub = null;
        if (end > 0) {
            long min = Math.max(1, Math.round((end - System.currentTimeMillis()) / 60_000.0));
            sub = "Wyłączy się za " + min + " min";
        }
        SidePanel p = new SidePanel(this, "Auto uśpienie", sub, guardPlayback());
        android.view.View focus = null;
        for (String label : SleepState.LABELS) {
            boolean on = label.equals(current);
            String text = "Wyłącz".equals(label) ? "Wyłącz" : label.replace(" Min", " min");
            android.view.View r = p.addRow(text, on, () -> apply(label));
            if (on || focus == null) focus = on ? r : focus;
        }
        android.os.Bundle st = previewState();
        if (st != null && st.getString("active") != null) {
            p.makeRoomForPreview(st.getBoolean("large"), st.getBoolean("bottom"));
            p.setHole(true);
        }
        if (!show(p)) return;
        sleepPanel = p;
        p.focus(focus);
    }

    // Live preview while moving through the camera menu: the focused camera is shown in the preview
    // window after a short pause; Back puts the previous state back.
    private static final long PREVIEW_DELAY_MS = 500;
    private String previewBefore;      // camera shown when the menu opened (null = preview off)
    private String previewNow;         // camera the preview window shows now
    private String previewWanted;
    private final Runnable previewFocused = () -> {
        String id = previewWanted;
        if (id != null && !id.equals(previewNow)) startPreview(id);
    };

    private void startPreview(String id) {
        previewNow = id;
        pipAsync("start", id);
        if (cameraPanel != null) cameraPanel.setHole(true);
    }

    private void toggleCameraPanel() {
        if (cameraPanel != null && cameraPanel.isShowing()) { cameraPanel.close(); return; }
        closePanels();
        Runnable guard = guardPlayback();
        final SidePanel[] ref = new SidePanel[1];
        SidePanel p = new SidePanel(this, "Podgląd kamery", null, () -> {
            main.removeCallbacks(previewFocused);
            if (!ref[0].wasPicked()) restorePreview();
            guard.run();
        });
        ref[0] = p;
        p.message("Ładowanie kamer…");
        // The preview window appears as soon as a camera row has the focus.
        android.os.Bundle st = previewState();
        p.makeRoomForPreview(st != null && st.getBoolean("large"), st != null && st.getBoolean("bottom"));
        p.setHole(st != null && st.getString("active") != null);
        if (!show(p)) return;
        cameraPanel = p;
        new Thread(() -> {
            android.os.Bundle b = pip("cameras", null);
            main.post(() -> { if (p.isShowing()) fillCameras(p, b); });
        }, "pip-cameras").start();
    }

    private void restorePreview() {
        if (previewNow == null || previewNow.equals(previewBefore)) return;
        if (previewBefore == null) pipAsync("stop", null); else pipAsync("start", previewBefore);
        previewNow = previewBefore;
    }

    private void fillCameras(SidePanel p, android.os.Bundle b) {
        if (b == null) { p.message("Brak aplikacji Protect TV"); return; }
        if (b.getString("error") != null) { p.message(b.getString("error")); return; }
        String[] ids = b.getStringArray("ids"), names = b.getStringArray("names");
        String active = b.getString("active");
        if (ids == null || names == null || ids.length == 0) { p.message("Brak kamer"); return; }
        previewBefore = active;
        previewNow = active;
        p.clear();
        android.view.View focus = null;
        for (int i = 0; i < ids.length; i++) {
            String id = ids[i];
            boolean on = id.equals(active);
            android.view.View r = p.addRow(names[i], on, () -> {
                main.removeCallbacks(previewFocused);
                if (!id.equals(previewNow)) startPreview(id);   // already live: keep it
            }, () -> {
                previewWanted = id;
                main.removeCallbacks(previewFocused);
                main.postDelayed(previewFocused, PREVIEW_DELAY_MS);
            });
            if (on || focus == null) focus = on ? r : focus;
        }
        // The row focused on opening shows its camera at once (no half-second wait).
        if (active == null) startPreview(ids[0]);
        if (active != null) p.addRow("Wyłącz podgląd", null, () -> { previewNow = null; pipAsync("stop", null); },
                () -> main.removeCallbacks(previewFocused));
        p.addDivider();
        boolean[] lay = {b.getBoolean("large"), b.getBoolean("bottom")};
        TextView[] size = new TextView[1], corner = new TextView[1];
        Runnable label = () -> {
            size[0].setText("Rozmiar: " + (lay[0] ? "duży" : "mały"));
            corner[0].setText("Położenie: " + (lay[1] ? "prawy dół" : "prawa góra"));
            p.makeRoomForPreview(lay[0], lay[1]);
        };
        size[0] = p.addSetting("", () -> { lay[0] = !lay[0]; label.run(); pipAsync("layout", "size"); });
        corner[0] = p.addSetting("", () -> { lay[1] = !lay[1]; label.run(); pipAsync("layout", "corner"); });
        label.run();
        p.focus(focus);
    }

    /** Protect TV's preview state (active camera, large, bottom), or null; at most 400 ms, no network. */
    private android.os.Bundle previewState() {
        final android.os.Bundle[] r = new android.os.Bundle[1];
        Thread t = new Thread(() -> r[0] = pip("state", null), "pip-state");
        t.start();
        try { t.join(400); } catch (InterruptedException ignored) { }
        return r[0];
    }

    private android.os.Bundle pip(String method, String arg) {
        try { return getContentResolver().call(PIP, method, arg, null); }
        catch (RuntimeException e) { Log.w("LiteTV Pilot", "Protect TV " + method + ": " + e); return null; }
    }

    private void pipAsync(String method, String arg) {
        new Thread(() -> {
            android.os.Bundle b = pip(method, arg);
            String err = b == null ? "Brak aplikacji Protect TV" : b.getString("error");
            if (err != null) main.post(() -> Toast.makeText(this, err, Toast.LENGTH_SHORT).show());
        }, "pip-" + method).start();
    }

    private boolean show(SidePanel p) {
        try { p.show(); return true; }
        catch (RuntimeException e) { Log.w("LiteTV Pilot", "panel not shown: " + e); return false; }
    }

    /**
     * Remembers whether something was playing when a menu opened; when the menu closes, presses
     * Play if it was paused meanwhile (a safety net for players that pause on losing focus).
     */
    private Runnable guardPlayback() {
        boolean was = audio().isMusicActive();
        menuWasPlaying = was;
        return () -> { if (was) resumeIfPaused(false); };
    }

    private void resumeIfPaused(boolean afterTcl) {
        main.postDelayed(() -> {
            if (audio().isMusicActive()) return;
            if (!afterTcl && pendingLabel != null) return;   // sleep option chosen: handled after TCL's screen
            Log.i("LiteTV Pilot", "playback paused by " + (afterTcl ? "TCL sleep screen" : "menu") + ", pressing Play");
            long t = SystemClock.uptimeMillis();
            audio().dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0));
            audio().dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0));
        }, afterTcl ? 900 : 600);
    }

    private android.media.AudioManager audio() { return getSystemService(android.media.AudioManager.class); }

    // --- Force stop -----------------------------------------------------------------------------

    /** Called by the recent-apps panel. Returns false if the service is not running. */
    static boolean forceStop(List<String> pkgs, boolean reopenPanel) {
        SleepKeyService s = instance;
        if (s == null || pkgs.isEmpty()) return false;
        if (s.stopping == null && s.stopQueue.isEmpty()) {
            s.stoppedCount = 0;
            s.closePanels();
            s.reopenAfterStop = reopenPanel;
            s.showStopCover();
            s.stopQueue.addAll(pkgs);
            s.stopNext();
        } else {
            s.stopQueue.addAll(pkgs);
        }
        return true;
    }

    private void stopNext() {
        main.removeCallbacks(stopPoll);
        stopping = stopQueue.poll();
        if (stopping == null) { finishStopping(); return; }
        stopStep = 1;
        stepSince = SystemClock.uptimeMillis();
        Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", stopping, null));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try { startActivity(i); } catch (RuntimeException e) { stopNext(); return; }
        main.postDelayed(stopPoll, 300);
    }

    private void stopTick() {
        if (stopping == null) return;
        if (SystemClock.uptimeMillis() - stepSince > 5000) {      // screen never matched: skip app
            Log.w("LiteTV Pilot", "force stop timed out for " + stopping);
            stopNext();
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && root.getPackageName() != null && TCL_PKG.contentEquals(root.getPackageName())) {
            if (stopStep == 1 && exact(root, stopping) != null) {
                AccessibilityNodeInfo b = clickable(exact(root, FORCE_STOP));
                if (b != null) {
                    if (!b.isEnabled()) { stoppedCount++; stopNext(); return; }   // already stopped
                    b.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    stopStep = 2;
                    stepSince = SystemClock.uptimeMillis();
                }
            } else if (stopStep == 2 && exact(root, FORCE_STOP) != null && exact(root, "Anuluj") != null) {
                AccessibilityNodeInfo ok = clickable(exact(root, "OK"));
                if (ok != null) {
                    ok.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    Log.i("LiteTV Pilot", "force stopped " + stopping);
                    stoppedCount++;
                    stopStep = 3;
                    main.postDelayed(this::stopNext, 400);
                    return;
                }
            }
        }
        main.postDelayed(stopPoll, 200);
    }

    private void finishStopping() {
        performGlobalAction(GLOBAL_ACTION_HOME);
        main.postDelayed(() -> {
            removeStopCover();
            if (reopenAfterStop) toggleTasksPanel();
            if (!quietStop) Toast.makeText(this, "Zatrzymano aplikacje: " + stoppedCount, Toast.LENGTH_SHORT).show();
            quietStop = false;
        }, 500);
    }

    private void showStopCover() {
        removeStopCover();
        stopCover = new TextView(this);
        stopCover.setText(coverText != null ? coverText : "Zamykanie aplikacji…");
        coverText = null;
        stopCover.setTextColor(Color.WHITE);
        stopCover.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        stopCover.setGravity(Gravity.CENTER);
        stopCover.setBackgroundColor(Color.rgb(18, 18, 20));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.OPAQUE);
        getSystemService(WindowManager.class).addView(stopCover, lp);
    }

    private void removeStopCover() {
        if (stopCover != null) {
            try { getSystemService(WindowManager.class).removeView(stopCover); } catch (RuntimeException ignored) { }
            stopCover = null;
        }
    }

    private static AccessibilityNodeInfo exact(AccessibilityNodeInfo root, String text) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(text)) {
            CharSequence t = n.getText();
            if (t != null && text.contentEquals(t)) return n;
        }
        return null;
    }

    private static AccessibilityNodeInfo clickable(AccessibilityNodeInfo n) {
        while (n != null && !n.isClickable()) n = n.getParent();
        return n;
    }

    private void remember(String label) {
        SleepState.set(this, label);
        scheduleWarnings();
    }

    // --- Warnings before the TV turns off ------------------------------------------------------

    private void scheduleWarnings() {
        main.removeCallbacks(warn3);
        main.removeCallbacks(warn1);
        removeNotice();
        long end = SleepState.end(this);
        if (end == 0) return;
        long left = end - System.currentTimeMillis();
        if (left > 3 * 60_000L) main.postDelayed(warn3, left - 3 * 60_000L);
        if (left > 60_000L) main.postDelayed(warn1, left - 60_000L);
        else main.post(warn1);
    }

    private void showNotice(boolean countdown) {
        if (instance != this || SleepState.end(this) == 0) return;
        removeNotice();
        notice = pill();
        updateText(countdown);
        WindowManager.LayoutParams lp = pillParams(onHome() ? dp(84) : dp(32));   // below the home buttons
        try { getSystemService(WindowManager.class).addView(notice, lp); }
        catch (RuntimeException e) { Log.w("LiteTV Pilot", "sleep notice not shown: " + e); notice = null; return; }
        if (countdown) main.postDelayed(tick, 1000);
        else main.postDelayed(hideNotice, 12_000);
    }

    /** Rounded dark pill with an orange border, used by the sleep warning and the ticker. */
    private TextView pill() { return pill(22); }

    private TextView pill(float sp) {
        TextView v = new TextView(this);
        v.setTextColor(Color.WHITE);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        int p = dp(sp * 0.6f);
        v.setPadding(dp(sp), p, dp(sp), p);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(230, 32, 33, 36));
        bg.setStroke(dp(sp / 11f), Color.rgb(255, 183, 77));
        bg.setCornerRadius(dp(sp * 1.3f));
        v.setBackground(bg);
        return v;
    }

    private WindowManager.LayoutParams pillParams(int y) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = dp(40);
        lp.y = y;
        return lp;
    }

    /** Adds a pill sized to its text (an overlay window would otherwise cut it short), at most maxWidth. */
    private void addPill(TextView v, int y, int maxWidth) {
        WindowManager.LayoutParams lp = pillParams(y);
        v.measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED);
        lp.width = Math.min(v.getMeasuredWidth(), maxWidth);
        try { getSystemService(WindowManager.class).addView(v, lp); }
        catch (RuntimeException e) { Log.w("LiteTV Pilot", "overlay not shown: " + e); }
    }

    // --- Notification ticker -------------------------------------------------------------------

    private void showTicker(String title, String text) {
        if (instance != this) return;   // service already unbound
        removeTicker();
        ticker = pill(15);
        ticker.setText(text.isEmpty() ? "🔔  " + title : "🔔  " + title + "  ·  " + text);
        // Below the sleep warning when that one is on screen.
        int y = notice != null ? dp(100) : dp(32);   // on home: +52, which also clears the sleep notice
        int maxW = dp(800);
        // On the home screen: below its top-right buttons (keeps the bell and its swing visible) and
        // no wider than that button row, so it never covers the weather. Long text wraps to 2 lines.
        if (onHome()) {
            y += dp(52);
            maxW = dp(290);
            ticker.setSingleLine(false);
            ticker.setMaxLines(2);
            ticker.setText(text.isEmpty() ? "🔔  " + title : "🔔  " + title + "\n" + text);
        }
        addPill(ticker, y, maxW);
        main.postDelayed(hideTicker, 3000);
    }

    private boolean onHome() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        return root != null && StopActivity.CALLER.contentEquals(String.valueOf(root.getPackageName()));
    }

    private void removeTicker() {
        main.removeCallbacks(hideTicker);
        if (ticker != null) {
            try { getSystemService(WindowManager.class).removeView(ticker); } catch (RuntimeException ignored) { }
            ticker = null;
        }
    }

    private void updateText(boolean countdown) {
        long left = Math.max(0, SleepState.end(this) - System.currentTimeMillis());
        String t = countdown
                ? String.format("Telewizor wyłączy się za %d:%02d", left / 60_000, (left / 1000) % 60)
                : "Telewizor wyłączy się za " + Math.max(1, Math.round(left / 60_000.0)) + " min";
        notice.setText(t);
    }

    private void updateCountdown() {
        if (notice == null) return;
        if (SleepState.end(this) == 0) { removeNotice(); return; }
        updateText(true);
        main.postDelayed(tick, 1000);
    }

    private void removeNotice() {
        main.removeCallbacks(tick);
        main.removeCallbacks(hideNotice);
        if (notice != null) {
            try { getSystemService(WindowManager.class).removeView(notice); } catch (RuntimeException ignored) { }
            notice = null;
        }
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isScrollable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findScrollable(n.getChild(i));
            if (r != null) return r;
        }
        return null;
    }
}
