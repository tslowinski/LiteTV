package io.github.tslowinski.litetv;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Apple TV style home screen: clock top-left, pills top-right, the focused dock app's name over an
 * ambient glow, a dock of pinned apps, and every other app in a grid that scrolls up on Down.
 * Plain framework views only (no AndroidX). Network only for the weather (Open-Meteo).
 */
public class MainActivity extends Activity {

    // Dock, hidden apps, Live TV and grid width come from res/values/config.xml.
    private String[] dockApps;
    // Dock order as the user arranged it (starts from config.xml); move mode state.
    private final List<String> dockOrder = new ArrayList<>();
    private String movingPkg;
    private List<String> orderBeforeMove;
    private final Set<String> hidden = new HashSet<>();
    private String liveTvPkg, inputPickerPkg;
    private int cols;

    static final class App {
        String pkg, label;
        ComponentName component;
        Drawable art;
        boolean isBanner;
        int color;
    }

    private final Map<String, Integer> colorCache = new HashMap<>();
    private final List<View> dockCards = new ArrayList<>();
    private final List<View> gridCards = new ArrayList<>();
    private final List<View> pills = new ArrayList<>();

    private HomeScrollView scroll;
    private LinearLayout content, dockRow;
    private FrameLayout hero;
    private LinearLayout grid;
    private View glow;
    private ImageView wallBack, wallFront;
    private View gridShade;
    private String[] dayWalls = new String[0], nightWalls = new String[0];
    private String wallSet = "";
    private int wallIndex = -1;
    private long wallChangedAt;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable rotateWallpaper = this::nextWallpaper;
    static final long WALLPAPER_INTERVAL_MS = 10 * 60 * 1000;
    private TextView greeting, clock, ampm, date, title, wifiPill, appsLabel;
    private int glowColor = 0xFF3A3A3A;
    private ValueAnimator glowAnim;
    private int lastFocusedId = View.NO_ID;
    private boolean firstShow = true;
    private int packageSeq;
    private PopupWindow inputsPopup;

    // Notification bell: history lives in LiteTV Pilot (io.github.tslowinski.litetv.pilot), readable only by this app.
    private static final android.net.Uri NOTIFY_URI = android.net.Uri.parse("content://io.github.tslowinski.litetv.pilot.notify/items");
    private TextView bell;
    private View bellDot;
    private long lastNotifyId = -1;   // newest id seen; -1 until the first read
    private final android.database.ContentObserver notifyObserver = new android.database.ContentObserver(handler) {
        @Override public void onChange(boolean self) { updateBell(true); }
    };
    private WeatherView weather;

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateClock(); updateWifi(); }
    };
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { buildApps(); }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // EN: After an app update Android can miss the theme and treat the home screen as see-through; the previous
        //     app then stays visible on top of it. Say it is opaque at every start.
        // PL: Po aktualizacji aplikacji Android potrafi pominąć motyw i uznać ekran główny za przezroczysty; poprzednia
        //     aplikacja zostaje wtedy widoczna. Przy każdym starcie ogłaszamy, że jest nieprzezroczysty.
        setTranslucent(false);
        dockApps = getResources().getStringArray(R.array.dock_apps);
        String saved = getPreferences(MODE_PRIVATE).getString("dock_order", null);
        dockOrder.addAll(Arrays.asList(saved != null ? (saved.isEmpty() ? new String[0] : saved.split(",")) : dockApps));
        hidden.addAll(Arrays.asList(getResources().getStringArray(R.array.hidden_apps)));
        hidden.add(getPackageName());
        liveTvPkg = getString(R.string.live_tv_package);
        inputPickerPkg = getString(R.string.input_picker_package);
        cols = getResources().getInteger(R.integer.columns);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        setContentView(buildUi());
        buildApps();

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(packages, pf);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter tf = new IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        tf.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        registerReceiver(tick, tf);
        updateClock();
        updateWifi();
        weather.refreshIfStale();
        try { getContentResolver().registerContentObserver(NOTIFY_URI, false, notifyObserver); }
        catch (RuntimeException ignored) { }   // LiteTV Pilot missing
        updateBell(false);
        // Back on the home screen: LiteTV Pilot closes (force stops) the app that was just left.
        try { getContentResolver().call(android.net.Uri.parse("content://io.github.tslowinski.litetv.pilot.notify"), "home", null, null); }
        catch (RuntimeException ignored) { }
        sendWeatherPlace();
        View last = lastFocusedId == View.NO_ID ? null : findViewById(lastFocusedId);
        if (last == null && !dockCards.isEmpty()) last = dockCards.get(0);
        if (last != null) last.requestFocus();
        // Catch installs/removals that happened while another app was in front.
        if (getPackageManager().getChangedPackages(packageSeq) != null) buildApps();
        if (firstShow) {
            firstShow = false;
            playEntrance();
            hero.post(() -> { if (!dockCards.isEmpty()) dockCards.get(0).requestFocus(); });
        }
        // EN: Pick up photos downloaded since last time and fetch any that are still missing.
        // PL: Dołącza zdjęcia pobrane od ostatniego razu i pobiera te, których jeszcze brakuje.
        refreshWalls();
        Wallpapers.sync(this);
        // New photo on return if the current one has been up for the full interval.
        if (wallReleased && wallIndex >= 0 && wallSet.equals(currentWallSet())
                && SystemClock.elapsedRealtime() - wallChangedAt < WALLPAPER_INTERVAL_MS) {
            reloadWallpaper();
            scheduleWallpaper(WALLPAPER_INTERVAL_MS - (SystemClock.elapsedRealtime() - wallChangedAt));
        } else if (wallIndex < 0 || !wallSet.equals(currentWallSet())
                || SystemClock.elapsedRealtime() - wallChangedAt >= WALLPAPER_INTERVAL_MS) nextWallpaper();
        else scheduleWallpaper(WALLPAPER_INTERVAL_MS - (SystemClock.elapsedRealtime() - wallChangedAt));
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(rotateWallpaper);
        unregisterReceiver(tick);
        getContentResolver().unregisterContentObserver(notifyObserver);
        if (inputsPopup != null) inputsPopup.dismiss();
    }

    /** Hidden behind another app: drop the photo so the app in front gets the memory back. */
    @Override
    protected void onStop() {
        super.onStop();
        wallFront.animate().cancel();
        wallFront.setImageDrawable(null);
        wallBack.setImageDrawable(null);
        wallReleased = true;
        // Bitmap memory only goes back once the objects are collected; do it now, not whenever.
        handler.postDelayed(gcWhileHidden, 1500);
    }

    private final Runnable gcWhileHidden = () -> { if (this.wallReleased) Runtime.getRuntime().gc(); };

    @Override
    protected void onDestroy() {
        unregisterReceiver(packages);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home: jump back to the first dock app.
        if (inputsPopup != null) inputsPopup.dismiss();
        if (!dockCards.isEmpty()) dockCards.get(0).requestFocus();
        scroll.smoothScrollTo(0, 0);
    }

    @Override
    public void onBackPressed() {
        // Home has nowhere to go back to; Back from the grid returns to the dock.
        if (scroll.getScrollY() > 0 && !dockCards.isEmpty()) dockCards.get(0).requestFocus();
    }

    // ---------------------------------------------------------------- layout

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // Wallpaper: two stacked layers so a new photo can crossfade in over the old one.
        wallBack = wallpaperLayer();
        wallFront = wallpaperLayer();
        root.addView(wallBack, new FrameLayout.LayoutParams(-1, -1));
        root.addView(wallFront, new FrameLayout.LayoutParams(-1, -1));
        // Scrim: darker at the top (clock, pills) and bottom (dock) so text stays readable.
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x40000000, 0x26000000, 0x8C000000, 0xE6000000}));
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        gridShade = new View(this);
        gridShade.setBackgroundColor(0xB3000000);
        gridShade.setAlpha(0f);
        root.addView(gridShade, new FrameLayout.LayoutParams(-1, -1));
        refreshWalls();

        glow = new View(this);
        root.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        setGlow(glowColor);

        scroll = new HomeScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(true);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));

        // Hero: exactly one screen tall, header on top, title + dock at the bottom.
        hero = new FrameLayout(this);
        hero.setClipChildren(false);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        content.addView(hero, new LinearLayout.LayoutParams(-1, screenH));

        hero.addView(buildHeader(), lp(-1, -2, Gravity.TOP, dp(48), dp(36), dp(48), 0));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setClipChildren(false);
        bottom.setClipToPadding(false);
        hero.addView(bottom, lp(-1, -2, Gravity.BOTTOM, dp(48), 0, dp(48), dp(30)));

        title = text(34, 300, Color.WHITE);
        title.setShadowLayer(dp(18), 0, 0, 0x66000000);
        title.setSingleLine(true);
        bottom.addView(title, new LinearLayout.LayoutParams(-2, -2));
        ((LinearLayout.LayoutParams) title.getLayoutParams()).setMargins(dp(8), 0, 0, dp(14));

        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.VERTICAL);
        dockRow.setGravity(Gravity.CENTER);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(20), dp(22), dp(20), dp(22));
        GradientDrawable band = new GradientDrawable();
        band.setCornerRadius(dp(26));
        band.setColor(0x1FFFFFFF);
        band.setStroke(dp(1), 0x14FFFFFF);
        dockRow.setBackground(band);
        bottom.addView(dockRow, new LinearLayout.LayoutParams(-1, -2));

        appsLabel = text(11, 500, 0x99FFFFFF);
        appsLabel.setText("WSZYSTKIE APLIKACJE");
        appsLabel.setLetterSpacing(0.22f);
        content.addView(appsLabel, llp(-2, -2, dp(68), dp(8), 0, dp(18)));

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        content.addView(grid, llp(-1, -2, dp(68), 0, dp(68), dp(160)));
        return root;
    }

    private View buildHeader() {
        FrameLayout header = new FrameLayout(this);
        header.setClipChildren(false);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        greeting = text(10, 500, 0xB3FFFFFF);
        greeting.setLetterSpacing(0.25f);
        greeting.setSingleLine(true);
        greeting.setPadding(0, 0, dp(16), 0);
        left.addView(greeting);

        LinearLayout clockRow = new LinearLayout(this);
        clockRow.setGravity(Gravity.BOTTOM);
        clock = text(54, 100, Color.WHITE);
        clock.setIncludeFontPadding(false);
        clockRow.addView(clock);
        ampm = text(12, 300, 0xCCFFFFFF);
        clockRow.addView(ampm, llp(-2, -2, dp(6), 0, 0, dp(8)));
        left.addView(clockRow, llp(-2, -2, 0, dp(2), 0, dp(2)));

        date = text(10, 500, 0x99FFFFFF);
        date.setSingleLine(true);
        date.setPadding(0, 0, dp(16), 0); // letterSpacing is not counted in the measured width
        date.setLetterSpacing(0.22f);
        left.addView(date);
        for (TextView t : new TextView[]{greeting, clock, ampm, date}) t.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        // Clock on the left, weather beside it.
        LinearLayout leftRow = new LinearLayout(this);
        left.setMinimumWidth(dp(200));   // room for the spaced-out date, which wrap_content under-measures
        leftRow.addView(left, new LinearLayout.LayoutParams(-2, -2));
        weather = new WeatherView(this, this::text);
        // About as tall as the clock block and as wide as the gap up to the Inputs pill.
        leftRow.addView(weather, llp(dp(400), -1, 0, 0, 0, 0));
        header.addView(leftRow, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.TOP));

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.setClipChildren(false);
        TextView inputs = pill("Źródła", R.drawable.ic_input);
        inputs.setOnClickListener(v -> showInputs(v));
        wifiPill = pill("Wi-Fi", R.drawable.ic_wifi);
        wifiPill.setOnClickListener(v -> showWifi(v));
        TextView settings = pill("Ustawienia", R.drawable.ic_settings);
        settings.setOnClickListener(v -> showSettingsMenu(v));
        for (TextView p : new TextView[]{inputs, wifiPill, settings}) {
            right.addView(p, llp(-2, dp(30), dp(10), 0, 0, 0));
            pills.add(p);
        }
        // Round bell, icon only, with an orange dot while something is unread.
        bell = pill("", R.drawable.ic_notifications);
        bell.setPadding(dp(7), 0, 0, 0);   // centres the 16 dp icon in 30 dp
        bell.setOnClickListener(v -> showNotifications(v));
        FrameLayout bellBox = new FrameLayout(this);
        bellBox.setClipChildren(false);
        bellBox.addView(bell, new FrameLayout.LayoutParams(dp(30), dp(30)));
        bellDot = new View(this);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(0xFFFFB74D);
        dot.setStroke(dp(1), 0xFF202024);
        bellDot.setBackground(dot);
        bellDot.setVisibility(View.GONE);
        bellBox.addView(bellDot, new FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP | Gravity.END));
        right.addView(bellBox, llp(dp(30), dp(30), dp(10), 0, 0, 0));
        pills.add(bell);
        header.addView(right, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP));
        // Centre the weather in the gap between the clock block and the first pill.
        header.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, orr, ob) -> {
            // Where the clock block visibly ends: the wider of the time and the spaced-out date.
            int ink = Math.max(clock.getWidth() + ampm.getWidth(),
                    date.getLayout() == null ? 0 : (int) date.getLayout().getLineWidth(0));
            int gapStart = left.getLeft() + ink, gapEnd = right.getLeft();
            int target = (gapStart + gapEnd) / 2 - weather.getWidth() / 2;
            weather.setTranslationX(target - weather.getLeft() + dp(14));   // the last day column has slack on its right
        });
        return header;
    }

    private TextView pill(String label, int icon) {
        TextView p = text(11, 500, 0xE6FFFFFF);
        p.setText(label);
        setIcon(p, icon, 16, 0xE6FFFFFF);
        p.setGravity(Gravity.CENTER);
        p.setPadding(dp(14), 0, dp(14), 0);
        p.setFocusable(true);
        p.setId(View.generateViewId());
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(15));
        bg.setColor(0x66000000);
        bg.setStroke(dp(1), 0x33FFFFFF);
        p.setBackground(bg);
        p.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : 0x66000000);
            ((TextView) v).setTextColor(has ? 0xFF111111 : 0xE6FFFFFF);
            ((TextView) v).setCompoundDrawableTintList(ColorStateList.valueOf(has ? 0xFF111111 : 0xE6FFFFFF));
            v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                    .setInterpolator(new OvershootInterpolator(2f)).setDuration(220).start();
            if (has) { lastFocusedId = v.getId(); scroll.smoothScrollTo(0, 0); fadeGlow(1f); }
        });
        return p;
    }

    // ---------------------------------------------------------------- apps

    private void buildApps() {
        PackageManager pm = getPackageManager();
        android.content.pm.ChangedPackages changed = pm.getChangedPackages(packageSeq);
        if (changed != null) packageSeq = changed.getSequenceNumber();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        Map<String, App> byPkg = new HashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (hidden.contains(ai.packageName) || byPkg.containsKey(ai.packageName)) continue;
            App a = new App();
            a.pkg = ai.packageName;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.component = new ComponentName(ai.packageName, ai.name);
            Drawable banner = ai.loadBanner(pm);
            if (banner == null) banner = ai.applicationInfo.loadBanner(pm);
            a.isBanner = banner != null;
            a.art = banner != null ? banner : ri.loadIcon(pm);
            a.color = sampleColor(a.pkg, a.art);
            byPkg.put(a.pkg, a);
        }

        List<App> dock = new ArrayList<>();
        for (String p : dockOrder) if (byPkg.containsKey(p)) dock.add(byPkg.remove(p));
        List<App> rest = new ArrayList<>(byPkg.values());
        Collections.sort(rest, (x, y) -> x.label.compareToIgnoreCase(y.label));

        dockRow.removeAllViews();
        grid.removeAllViews();
        dockCards.clear();
        gridCards.clear();

        // Dock wraps into rows of `cols` tiles; short last rows are padded to keep tile width.
        LinearLayout dockLine = null;
        int dockSlots = (dock.size() + cols - 1) / cols * cols;
        for (int i = 0; i < dockSlots; i++) {
            int col = i % cols;
            if (col == 0) {
                dockLine = new LinearLayout(this);
                dockLine.setClipChildren(false);
                dockLine.setClipToPadding(false);
                dockRow.addView(dockLine, llp(-1, -2, 0, i == 0 ? 0 : dp(18), 0, 0));
            }
            boolean real = i < dock.size();
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, real ? -2 : 1, 1f);
            p.setMargins(col == 0 ? 0 : dp(10), 0, col == cols - 1 ? 0 : dp(10), 0);
            dockLine.addView(real ? tile(dock.get(i), true) : new View(this), p);
        }

        LinearLayout row = null;
        for (int i = 0; i < rest.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                grid.addView(row, llp(-1, -2, 0, 0, 0, dp(26)));
            }
            View tile = tile(rest.get(i), false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(i % cols == 0 ? 0 : dp(10), 0, i % cols == cols - 1 ? 0 : dp(10), 0);
            row.addView(tile, p);
        }
        // Pad the last row so tiles keep their width.
        if (row != null) for (int i = rest.size() % cols; i != 0 && i < cols; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 1, 1f);
            p.setMargins(dp(10), 0, i == cols - 1 ? 0 : dp(10), 0);
            row.addView(new View(this), p);
        }
        appsLabel.setVisibility(rest.isEmpty() ? View.GONE : View.VISIBLE);
        wireFocus();

        if (!dock.isEmpty()) { title.setText(dock.get(0).label); setGlow(dock.get(0).color); }
        View last = lastFocusedId == View.NO_ID ? null : findViewById(lastFocusedId);
        if (movingPkg != null) {
            for (View c : dockCards) if (((App) c.getTag()).pkg.equals(movingPkg)) { c.requestFocus(); showMoveHint((App) c.getTag()); }
        } else if (last != null) last.requestFocus();
        else if (!dockCards.isEmpty()) dockCards.get(0).requestFocus();
    }

    // ---------------------------------------------------------------- reordering the dock

    private void saveDockOrder() {
        getPreferences(MODE_PRIVATE).edit().putString("dock_order", android.text.TextUtils.join(",", dockOrder)).apply();
    }

    private void startMove(App app) {
        movingPkg = app.pkg;
        orderBeforeMove = new ArrayList<>(dockOrder);
        buildApps();
    }

    private void showMoveHint(App app) {
        title.setText("Przenoszenie: " + app.label + "  ·  strzałki przesuwają, OK zapisuje, Wstecz anuluje");
        title.setAlpha(1f);
    }

    /** In move mode the arrows slide the tile one place (or one row); OK keeps the order, Back undoes it. */
    private boolean handleMoveKey(KeyEvent e) {
        if (movingPkg == null) return false;
        int k = e.getKeyCode();
        boolean handled = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
                || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_BACK;
        if (!handled) return false;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        // Only the apps actually shown in the dock, in order.
        List<String> shown = new ArrayList<>();
        for (View c : dockCards) shown.add(((App) c.getTag()).pkg);
        int i = shown.indexOf(movingPkg), j = i;
        if (k == KeyEvent.KEYCODE_DPAD_LEFT) j = i - 1;
        else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) j = i + 1;
        else if (k == KeyEvent.KEYCODE_DPAD_UP) j = i - cols;
        else if (k == KeyEvent.KEYCODE_DPAD_DOWN) j = i + cols;
        else {
            if (k == KeyEvent.KEYCODE_BACK) { dockOrder.clear(); dockOrder.addAll(orderBeforeMove); }
            String done = movingPkg;
            movingPkg = null;
            saveDockOrder();
            buildApps();
            for (View c : dockCards) if (((App) c.getTag()).pkg.equals(done)) c.requestFocus();
            return true;
        }
        if (i < 0 || j < 0 || j >= shown.size() || j == i) return true;
        // Insert, don't swap: the tiles in between shift by one place.
        shown.remove(i);
        shown.add(j, movingPkg);
        List<String> rest = new ArrayList<>(dockOrder);
        rest.removeAll(shown);           // pinned apps that aren't installed keep their place at the end
        dockOrder.clear();
        dockOrder.addAll(shown);
        dockOrder.addAll(rest);
        buildApps();
        return true;
    }

    /** A 16:9 card with the app's banner; the name shows under it while focused. */
    private View tile(App app, boolean inDock) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);

        FrameLayout card = new AspectFrame(this);
        card.setId(View.generateViewId());
        card.setFocusable(true);
        card.setClickable(true);
        card.setTag(app);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(10));
            }
        });
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(app.isBanner ? 0xFF1C1C1E : darken(app.color, 0.45f));
        card.setBackground(bg);

        ImageView img = new ImageView(this);
        img.setImageDrawable(app.art);
        if (app.isBanner) {
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(img, new FrameLayout.LayoutParams(-1, -1));
        } else {
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(img, new FrameLayout.LayoutParams(-1, -1));
            img.setPadding(dp(22), dp(14), dp(22), dp(14));
        }

        // Focus ring and sheen, drawn above the art.
        // Sheen over the art while focused.
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x26FFFFFF, 0x00FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(dp(10));
        View shine = new View(this);
        shine.setBackground(sheen);
        shine.setAlpha(0f);
        card.addView(shine, new FrameLayout.LayoutParams(-1, -1));

        // Focus ring outside the tile, as on Google TV: a white line with a small gap, so it never
        // touches white tiles, and a faint dark edge so it still shows on a bright sky.
        FrameLayout holder = new FrameLayout(this);
        holder.setClipChildren(false);
        holder.setClipToPadding(false);
        int gap = dp(3), line = dp(3);
        GradientDrawable white = new GradientDrawable();
        white.setCornerRadius(dp(10) + gap + line);
        white.setStroke(line, Color.WHITE);
        GradientDrawable edge = new GradientDrawable();
        edge.setCornerRadius(dp(10) + gap + line + dp(1));
        edge.setStroke(dp(1), 0x59000000);
        android.graphics.drawable.LayerDrawable ringBg =
                new android.graphics.drawable.LayerDrawable(new Drawable[]{edge, white});
        ringBg.setLayerInset(1, dp(1), dp(1), dp(1), dp(1));
        // Drawn as an overlay so it takes no part in layout and may extend past the tile.
        int out = gap + line + dp(1);
        ringBg.setAlpha(0);
        holder.getOverlay().add(ringBg);
        holder.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) ->
                ringBg.setBounds(-out, -out, (r - l) + out, (b - t) + out));
        holder.addView(card, new FrameLayout.LayoutParams(-1, -2));
        box.addView(holder, new LinearLayout.LayoutParams(-1, -2));

        TextView label = text(11, 500, Color.WHITE);
        label.setText(app.label);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setAlpha(0f);
        if (!inDock) box.addView(label, llp(-1, -2, 0, dp(10), 0, 0));

        card.setOnClickListener(v -> launch(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)));
        card.setOnLongClickListener(v -> { showAppMenu(app); return true; });
        card.setOnFocusChangeListener((v, has) -> {
            float s = has ? (inDock ? 1.12f : 1.1f) : 1f;
            holder.animate().scaleX(s).scaleY(s)
                    .setInterpolator(has ? new OvershootInterpolator(1.8f) : new DecelerateInterpolator())
                    .setDuration(has ? 320 : 200).start();
            ValueAnimator fade = ValueAnimator.ofInt(ringBg.getAlpha(), has ? 255 : 0).setDuration(160);
            fade.addUpdateListener(an -> ringBg.setAlpha((int) an.getAnimatedValue()));
            fade.start();
            v.animate().translationZ(has ? dp(14) : 0)
                    .setInterpolator(has ? new OvershootInterpolator(1.8f) : new DecelerateInterpolator())
                    .setDuration(has ? 320 : 200).start();
            shine.animate().alpha(has ? 1f : 0f).setDuration(160).start();
            label.animate().alpha(has ? 1f : 0f).translationY(has ? dp(4) : 0).setDuration(200).start();
            if (!has) return;
            lastFocusedId = v.getId();
            if (inDock) {
                title.setText(app.label);
                title.animate().alpha(1f).setDuration(200).start();
                animateGlow(app.color);
                fadeGlow(1f);
                scroll.smoothScrollTo(0, 0);
            } else {
                fadeGlow(0.35f);
                title.animate().alpha(0f).setDuration(200).start();
                scrollToRow(box);
            }
        });

        (inDock ? dockCards : gridCards).add(card);
        return box;
    }

    /** Explicit D-pad targets: one row per press, ends of rows and of the top bar don't wrap. */
    private void wireFocus() {
        int d = dockCards.size(), g = gridCards.size();
        for (int i = 0; i < pills.size(); i++) {
            View p = pills.get(i);
            p.setNextFocusLeftId(i == 0 ? p.getId() : pills.get(i - 1).getId());
            p.setNextFocusRightId(i == pills.size() - 1 ? p.getId() : pills.get(i + 1).getId());
            p.setNextFocusUpId(p.getId());
            p.setNextFocusDownId(d > 0 ? dockCards.get(Math.min(d - 1, cols / 2)).getId() : p.getId());
        }
        int topId = pills.get(0).getId();
        for (int i = 0; i < d; i++) {
            View c = dockCards.get(i);
            int col = i % cols;
            boolean lastLine = i / cols == (d - 1) / cols;
            c.setNextFocusUpId(i < cols ? topId : dockCards.get(i - cols).getId());
            c.setNextFocusLeftId(col == 0 ? c.getId() : dockCards.get(i - 1).getId());
            c.setNextFocusRightId(col == cols - 1 || i == d - 1 ? c.getId() : dockCards.get(i + 1).getId());
            c.setNextFocusDownId(!lastLine ? dockCards.get(Math.min(i + cols, d - 1)).getId()
                    : g > 0 ? gridCards.get(Math.min(col, g - 1)).getId() : c.getId());
        }
        int lastRow = (g - 1) / cols;
        for (int j = 0; j < g; j++) {
            View c = gridCards.get(j);
            int r = j / cols, col = j % cols;
            c.setNextFocusUpId(r == 0
                    ? (d > 0 ? dockCards.get(Math.min((d - 1) / cols * cols + col, d - 1)).getId() : topId)
                    : gridCards.get(j - cols).getId());
            c.setNextFocusDownId(j + cols < g ? gridCards.get(j + cols).getId()
                    : r < lastRow ? gridCards.get(g - 1).getId() : c.getId());
            c.setNextFocusLeftId(col == 0 ? c.getId() : gridCards.get(j - 1).getId());
            c.setNextFocusRightId(col == cols - 1 || j == g - 1 ? c.getId() : gridCards.get(j + 1).getId());
        }
    }

    private void scrollToRow(View tileBox) {
        View row = (View) tileBox.getParent();
        int y = grid.getTop() + row.getTop();
        int screenH = getResources().getDisplayMetrics().heightPixels;
        // First grid row: slide the dock band up to the top edge; later rows centre on screen.
        View band = (View) dockRow.getParent();
        int target = grid.indexOfChild(row) == 0
                ? hero.getTop() + band.getTop() + dockRow.getTop() - dp(22)
                : y - (int) (screenH * 0.42f);
        int max = Math.max(0, content.getHeight() - scroll.getHeight());
        scroll.smoothScrollTo(0, Math.max(0, Math.min(target, max)));
    }

    // ---------------------------------------------------------------- inputs

    private void showInputs(View anchor) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xF02A2A2E);
        bg.setStroke(dp(1), 0x26FFFFFF);
        list.setBackground(bg);

        PopupWindow pw = new PopupWindow(list, dp(200), -2, true);
        List<TextView> rows = new ArrayList<>();

        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        List<TvInputInfo> inputs = new ArrayList<>();
        if (tim != null) for (TvInputInfo t : tim.getTvInputList()) {
            if (t.isPassthroughInput() && !t.isHidden(this)) inputs.add(t);
        }
        Collections.sort(inputs, (x, y) -> inputLabel(x).compareToIgnoreCase(inputLabel(y)));
        for (TvInputInfo t : inputs) {
            rows.add(inputRow(inputLabel(t), R.drawable.ic_settings_input_hdmi, () -> {
                Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(t.getId()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (!launch(i)) openPackage(inputPickerPkg);
            }));
        }
        if (isInstalled(liveTvPkg)) rows.add(inputRow("Telewizja", R.drawable.ic_live_tv, () -> openPackage(liveTvPkg)));
        if (inputs.isEmpty() && isInstalled(inputPickerPkg)) rows.add(inputRow("Wszystkie źródła…", R.drawable.ic_input, () -> openPackage(inputPickerPkg)));

        if (rows.isEmpty()) rows.add(inputRow("Ustawienia", R.drawable.ic_settings, () -> launch(new Intent(Settings.ACTION_SETTINGS))));
        showMenu(anchor, list, pw, rows);
    }

    /** Settings pill: system settings, or the city used for the weather. */
    private void showSettingsMenu(View anchor) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xF02A2A2E);
        bg.setStroke(dp(1), 0x26FFFFFF);
        list.setBackground(bg);
        PopupWindow pw = new PopupWindow(list, dp(240), -2, true);
        List<TextView> rows = new ArrayList<>();
        rows.add(inputRow("Ustawienia systemu", R.drawable.ic_settings, () -> launch(new Intent(Settings.ACTION_SETTINGS))));
        String c = weather.city();
        rows.add(inputRow("Miasto pogody: " + (c.isEmpty() ? "brak" : c), R.drawable.ic_settings, this::askCity));
        for (TextView r : rows) { r.setSingleLine(true); r.setEllipsize(android.text.TextUtils.TruncateAt.END); }
        showMenu(anchor, list, pw, rows);
    }

    /** Text box (TV on-screen keyboard) for the weather city. */
    private void askCity() {
        android.widget.EditText in = new android.widget.EditText(this);
        in.setSingleLine(true);
        in.setText(weather.city());
        in.setSelectAllOnFocus(true);
        in.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(in);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Miasto pogody")
                .setView(box)
                .setPositiveButton("Zapisz", (x, y) -> saveCity(in.getText().toString()))
                .setNegativeButton("Anuluj", null)
                .create();
        in.setOnEditorActionListener((v, id, e) -> { d.dismiss(); saveCity(in.getText().toString()); return true; });
        d.show();
    }

    private void saveCity(String name) {
        weather.setCity(name, found -> android.widget.Toast.makeText(this,
                found != null ? "Pogoda dla: " + found : "Nie znaleziono miasta „" + name.trim() + "”",
                android.widget.Toast.LENGTH_LONG).show());
    }

    /** Shared by the Inputs and Wi-Fi menus: wire the rows, then drop the popup under the pill. */
    private void showMenu(View anchor, LinearLayout list, PopupWindow pw, List<TextView> rows) {
        for (TextView r : rows) {
            r.setOnClickListener(v -> { pw.dismiss(); ((Runnable) v.getTag()).run(); });
            list.addView(r, new LinearLayout.LayoutParams(-1, dp(36)));
        }
        for (int i = 0; i < rows.size(); i++) {
            TextView r = rows.get(i);
            r.setNextFocusUpId(rows.get(Math.max(0, i - 1)).getId());
            r.setNextFocusDownId(rows.get(Math.min(rows.size() - 1, i + 1)).getId());
            r.setNextFocusLeftId(r.getId());
            r.setNextFocusRightId(r.getId());
        }
        pw.setOutsideTouchable(true);
        pw.setElevation(dp(16));
        pw.setOnDismissListener(() -> { inputsPopup = null; anchor.requestFocus(); });
        inputsPopup = pw;
        pw.showAsDropDown(anchor, 0, dp(8), Gravity.START);
        rows.get(0).requestFocus();
    }

    /** Wi-Fi menu: the current network, up to three others nearby, then "Więcej…" for Settings.
     *  Apps can't switch networks themselves, so picking another network opens the Wi-Fi list. */
    private void showWifi(View anchor) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xF02A2A2E);
        bg.setStroke(dp(1), 0x26FFFFFF);
        list.setBackground(bg);
        PopupWindow pw = new PopupWindow(list, dp(260), -2, true);
        List<TextView> rows = new ArrayList<>();
        Runnable openWifi = () -> launch(new Intent(Settings.ACTION_WIFI_SETTINGS));

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        String current = null;
        try {
            android.net.wifi.WifiInfo info = wm.getConnectionInfo();
            if (info != null && info.getNetworkId() != -1) {
                String s = info.getSSID();
                if (s != null && !s.contains("unknown ssid")) current = s.replace("\"", "");
                int pct = WifiManager.calculateSignalLevel(info.getRssi(), 101);
                rows.add(inputRow("✓  " + (current != null ? current : "Połączono") + "  ·  " + pct + "%", R.drawable.ic_wifi, openWifi));
            }
        } catch (SecurityException ignored) { }
        try {
            wm.startScan();   // refresh for next time; the system throttles this
            List<android.net.wifi.ScanResult> scan = new ArrayList<>(wm.getScanResults());
            Collections.sort(scan, (x, y) -> Integer.compare(y.level, x.level));
            Set<String> seen = new HashSet<>();
            if (current != null) seen.add(current);
            for (android.net.wifi.ScanResult r : scan) {
                if (r.SSID == null || r.SSID.isEmpty() || !seen.add(r.SSID)) continue;
                rows.add(inputRow(r.SSID, R.drawable.ic_wifi, openWifi));
                if (rows.size() >= 4) break;
            }
        } catch (SecurityException ignored) { }
        rows.add(inputRow("Więcej…", R.drawable.ic_settings, openWifi));
        for (TextView r : rows) { r.setSingleLine(true); r.setEllipsize(android.text.TextUtils.TruncateAt.END); }
        showMenu(anchor, list, pw, rows);
    }

    // ---------------------------------------------------------------- notifications

    private static final class Note { long id, time; String title, text; boolean read; }

    /** Newest first; empty if LiteTV Pilot is missing or refuses. */
    private List<Note> readNotes() {
        List<Note> r = new ArrayList<>();
        try (android.database.Cursor c = getContentResolver().query(NOTIFY_URI, null, null, null, null)) {
            while (c != null && c.moveToNext()) {
                Note n = new Note();
                n.id = c.getLong(0); n.time = c.getLong(1); n.title = c.getString(2); n.text = c.getString(3);
                n.read = c.getInt(4) != 0;
                r.add(n);
            }
        } catch (RuntimeException ignored) { }
        return r;
    }

    /** Dot for unread; swing when a newer notification arrived while the home screen is visible. */
    /**
     * EN: LiteTV Pilot checks for rain in the background (bell and ticker), so it needs the weather place.
     * PL: LiteTV Pilot sprawdza deszcz w tle (dzwonek i ticker), więc potrzebuje miejsca pogody.
     */
    private void sendWeatherPlace() {
        android.content.SharedPreferences p = getSharedPreferences("weather", MODE_PRIVATE);
        String lat = p.getString("lat", null), lon = p.getString("lon", null);
        if (lat == null || lon == null) return;
        try { getContentResolver().call(android.net.Uri.parse("content://io.github.tslowinski.litetv.pilot.notify"), "location", lat + "," + lon, null); }
        catch (RuntimeException ignored) { }   // LiteTV Pilot missing or older
    }

    private void updateBell(boolean animate) {
        if (bell == null) return;
        List<Note> notes = readNotes();
        boolean unread = false;
        for (Note n : notes) if (!n.read) { unread = true; break; }
        bellDot.setVisibility(unread ? View.VISIBLE : View.GONE);
        long newest = notes.isEmpty() ? 0 : notes.get(0).id;
        if (animate && lastNotifyId >= 0 && newest > lastNotifyId) swingBell();
        lastNotifyId = newest;
    }

    private void swingBell() {
        bell.setPivotX(bell.getWidth() / 2f);
        bell.setPivotY(dp(4));
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(bell, View.ROTATION,
                0f, -22f, 18f, -12f, 8f, -4f, 0f);
        a.setDuration(900);
        a.start();
    }

    /** Bell menu: the four newest, then "Więcej…" for the full list in LiteTV Pilot. */
    private void showNotifications(View anchor) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xF02A2A2E);
        bg.setStroke(dp(1), 0x26FFFFFF);
        list.setBackground(bg);
        PopupWindow pw = new PopupWindow(list, dp(300), -2, true);
        List<TextView> rows = new ArrayList<>();
        Runnable openAll = () -> {
            try { startActivity(new Intent().setClassName("io.github.tslowinski.litetv.pilot", "io.github.tslowinski.litetv.pilot.NotificationsActivity")); }
            catch (RuntimeException e) { android.widget.Toast.makeText(this, "Brak aplikacji LiteTV Pilot", android.widget.Toast.LENGTH_SHORT).show(); }
        };
        List<Note> notes = readNotes();
        java.text.DateFormat hm = android.text.format.DateFormat.getTimeFormat(this);
        for (int i = 0; i < Math.min(4, notes.size()); i++) {
            Note n = notes.get(i);
            String when = android.text.format.DateUtils.isToday(n.time) ? hm.format(n.time)
                    : android.text.format.DateFormat.format("d.MM", n.time).toString();
            rows.add(inputRow((n.read ? "" : "● ") + when + "  " + n.title, R.drawable.ic_notifications, openAll));
        }
        if (notes.isEmpty()) {
            TextView none = inputRow("Brak powiadomień", R.drawable.ic_notifications, openAll);
            rows.add(none);
        }
        rows.add(inputRow("Więcej…", R.drawable.ic_settings, openAll));
        for (TextView r : rows) { r.setSingleLine(true); r.setEllipsize(android.text.TextUtils.TruncateAt.END); }
        // Popup is wider than the pill: keep it on screen by aligning its right edge with the bell.
        showMenu(anchor, list, pw, rows);
        pw.update(anchor, dp(30) - dp(300), dp(8), -1, -1);
    }

    private String inputLabel(TvInputInfo t) {
        CharSequence c = t.loadCustomLabel(this);
        if (c == null || c.length() == 0) c = t.loadLabel(this);
        return String.valueOf(c);
    }

    private TextView inputRow(String label, int icon, Runnable action) {
        TextView r = text(13, 400, Color.WHITE);
        r.setText(label);
        setIcon(r, icon, 18, Color.WHITE);
        r.setTag(action);
        r.setId(View.generateViewId());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), 0, dp(14), 0);
        r.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(Color.TRANSPARENT);
        r.setBackground(bg);
        r.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : Color.TRANSPARENT);
            r.setTextColor(has ? 0xFF111111 : Color.WHITE);
            r.setCompoundDrawableTintList(ColorStateList.valueOf(has ? 0xFF111111 : Color.WHITE));
        });
        return r;
    }

    // ---------------------------------------------------------------- status

    private void updateClock() {
        Calendar now = Calendar.getInstance();
        int h = now.get(Calendar.HOUR_OF_DAY);
        greeting.setText(h < 5 ? "DOBRANOC" : h < 18 ? "DZIEŃ DOBRY" : "DOBRY WIECZÓR");
        boolean is24 = android.text.format.DateFormat.is24HourFormat(this);
        clock.setText(new SimpleDateFormat(is24 ? "H:mm" : "h:mm", Locale.getDefault()).format(now.getTime()));
        ampm.setText(is24 ? "" : (h < 12 ? "AM" : "PM"));
        date.setText(new SimpleDateFormat("EEEE  d MMMM", Locale.getDefault()).format(now.getTime()).toUpperCase(Locale.getDefault()));
    }

    private void updateWifi() {
        String name = "Wi-Fi";
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null && wm.getConnectionInfo() != null) {
                String s = wm.getConnectionInfo().getSSID();
                if (s != null && !s.contains("unknown ssid")) name = s.replace("\"", "");
            }
        } catch (SecurityException ignored) { }
        wifiPill.setText(name);
    }

    // ---------------------------------------------------------------- glow

    private void setGlow(int color) {
        glowColor = color;
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientCenter(0.5f, 0.78f);
        g.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.62f);
        g.setColors(new int[]{withAlpha(color, 0.5f), withAlpha(color, 0.14f), Color.TRANSPARENT});
        glow.setBackground(g);
    }

    private void animateGlow(int to) {
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = ValueAnimator.ofObject(new ArgbEvaluator(), glowColor, to);
        glowAnim.setDuration(450);
        glowAnim.addUpdateListener(a -> setGlow((int) a.getAnimatedValue()));
        glowAnim.start();
    }

    private void fadeGlow(float alpha) {
        glow.animate().alpha(alpha).setDuration(300).start();
        // The grid sits over the photo's busiest middle part, so dim it while browsing apps.
        gridShade.animate().alpha(alpha < 1f ? 1f : 0f).setDuration(300).start();
    }

    // ---------------------------------------------------------------- wallpaper

    private ImageView wallpaperLayer() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    /** "night" between sunset and sunrise (from the weather data), otherwise "day". */
    private String currentWallSet() {
        boolean night = weather.isNight();
        if (night && nightWalls.length == 0) night = false;
        if (!night && dayWalls.length == 0) night = nightWalls.length > 0;
        return night ? "night" : "day";
    }

    /** Decode the next photo off the main thread, then crossfade it in over the current one. */
    private void nextWallpaper() {
        handler.removeCallbacks(rotateWallpaper);
        String set = currentWallSet();
        String[] walls = "night".equals(set) ? nightWalls : dayWalls;
        if (walls.length == 0) return;
        if (!set.equals(wallSet)) wallIndex = getPreferences(MODE_PRIVATE).getInt("wallpaper_" + set, -1);
        wallSet = set;
        wallIndex = (wallIndex + 1) % walls.length;
        getPreferences(MODE_PRIVATE).edit().putInt("wallpaper_" + set, wallIndex).apply();
        wallChangedAt = SystemClock.elapsedRealtime();
        String name = walls[wallIndex];
        new Thread(() -> {
            Bitmap result = decodeWallpaper(name);
            runOnUiThread(() -> showWallpaper(result));
        }).start();
        scheduleWallpaper(WALLPAPER_INTERVAL_MS);
    }

    /** Back on the home screen: decode the same photo again and show it at once, without a fade. */
    private void reloadWallpaper() {
        String[] walls = "night".equals(wallSet) ? nightWalls : dayWalls;
        if (wallIndex < 0 || wallIndex >= walls.length) { nextWallpaper(); return; }
        String name = walls[wallIndex];
        new Thread(() -> {
            Bitmap bm = decodeWallpaper(name);
            runOnUiThread(() -> {
                if (bm == null || isDestroyed()) return;
                wallReleased = false;
                wallFront.setImageBitmap(bm);
                wallFront.setAlpha(1f);
            });
        }).start();
    }

    private Bitmap decodeWallpaper(String name) {
        return Wallpapers.decode(this, name);
    }

    private void refreshWalls() {
        dayWalls = Wallpapers.list(this, "day");
        nightWalls = Wallpapers.list(this, "night");
    }

    private boolean wallReleased;

    private void showWallpaper(Bitmap bm) {
        if (bm == null || isDestroyed()) return;
        wallReleased = false;
        // Swap roles: the old front becomes the back, the new photo fades in on top.
        ImageView old = wallFront;
        wallFront = wallBack;
        wallBack = old;
        ViewGroup root = (ViewGroup) wallFront.getParent();
        root.removeView(wallFront);
        root.addView(wallFront, 1, new FrameLayout.LayoutParams(-1, -1));
        wallFront.setImageBitmap(bm);
        wallFront.setAlpha(0f);
        wallFront.animate().alpha(1f).setDuration(firstWallpaper ? 600 : 2000).withEndAction(() -> {
            wallBack.setImageDrawable(null); // release the previous photo
        }).start();
        firstWallpaper = false;
    }

    private boolean firstWallpaper = true;

    private void scheduleWallpaper(long delay) {
        handler.removeCallbacks(rotateWallpaper);
        handler.postDelayed(rotateWallpaper, Math.max(1000, delay));
    }

    /** Average the banner's vivid pixels, then push saturation so the glow reads as a colour. */
    private int sampleColor(String pkg, Drawable d) {
        Integer cached = colorCache.get(pkg);
        if (cached != null) return cached;
        int color = 0xFF3A3A3A;
        try {
            Bitmap bm = Bitmap.createBitmap(24, 14, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            d.setBounds(0, 0, 24, 14);
            d.draw(c);
            float[] hsv = new float[3];
            double r = 0, g = 0, b = 0, w = 0;
            for (int y = 0; y < 14; y++) for (int x = 0; x < 24; x++) {
                int p = bm.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                Color.colorToHSV(p, hsv);
                double weight = 0.05 + hsv[1] * hsv[2];
                r += Color.red(p) * weight; g += Color.green(p) * weight; b += Color.blue(p) * weight; w += weight;
            }
            bm.recycle();
            if (w > 0) {
                Color.colorToHSV(Color.rgb((int) (r / w), (int) (g / w), (int) (b / w)), hsv);
                if (hsv[1] > 0.12f) { hsv[1] = Math.max(hsv[1], 0.75f); hsv[2] = 0.85f; }
                else { hsv[1] = 0f; hsv[2] = 0.45f; }
                color = Color.HSVToColor(hsv);
            }
        } catch (RuntimeException ignored) { }
        colorCache.put(pkg, color);
        return color;
    }

    // ---------------------------------------------------------------- entrance

    private void playEntrance() {
        View header = hero.getChildAt(0);
        header.setAlpha(0f);
        header.setTranslationY(-dp(12));
        header.animate().alpha(1f).translationY(0).setDuration(500).setStartDelay(80).start();
        title.setAlpha(0f);
        title.animate().alpha(1f).setDuration(500).setStartDelay(200).start();
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            View t = dockRow.getChildAt(i);
            t.setAlpha(0f);
            t.setTranslationY(dp(24));
            t.animate().alpha(1f).translationY(0).setInterpolator(new DecelerateInterpolator(2f))
                    .setDuration(450).setStartDelay(160 + i * 60L).start();
        }
    }

    // ---------------------------------------------------------------- helpers

    private boolean launch(Intent i) {
        try {
            if (!i.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean isInstalled(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openPackage(String pkg) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) launch(i);
    }

    private final Map<Integer, Typeface> fonts = new HashMap<>();

    /** Bundled Roboto variable font at the given weight; falls back to the system font. */
    private Typeface roboto(int weight) {
        Typeface f = fonts.get(weight);
        if (f == null) {
            f = new Typeface.Builder(getAssets(), "fonts/Roboto.ttf")
                    .setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
            if (f == null) f = Typeface.create("sans-serif", Typeface.NORMAL);
            fonts.put(weight, f);
        }
        return f;
    }

    /** Hold OK on a tile: open, move or (un)pin, close (end its background process), or app info. */
    private void showAppMenu(App app) {
        boolean inDock = dockOrder.contains(app.pkg);
        List<String> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        items.add("Otwórz");
        actions.add(() -> launch(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)));
        if (inDock) {
            items.add("Przenieś");
            actions.add(() -> startMove(app));
            items.add("Usuń z ulubionych");
            actions.add(() -> { dockOrder.remove(app.pkg); saveDockOrder(); buildApps(); });
        } else {
            items.add("Dodaj do ulubionych");
            actions.add(() -> { dockOrder.add(app.pkg); saveDockOrder(); buildApps(); });
        }
        items.add("Zamknij aplikację");
        actions.add(() -> {
            // TCL ignores killBackgroundProcesses from apps, so ask LiteTV Pilot (io.github.tslowinski.litetv.pilot) to
            // force stop it through its accessibility service; fall back to the plain call.
            try {
                startActivityForResult(new Intent().setClassName("io.github.tslowinski.litetv.pilot", "io.github.tslowinski.litetv.pilot.StopActivity")
                        .putExtra("pkg", app.pkg), 7);
            } catch (RuntimeException e) {
                ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(app.pkg);
                android.widget.Toast.makeText(this, "Zamknięto: " + app.label, android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        items.add("Informacje o aplikacji");
        actions.add(() -> launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.fromParts("package", app.pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(app.label)
                .setItems(items.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    /** Material Symbols icon before the text, tinted to match it. */
    private void setIcon(TextView t, int res, float size, int color) {
        Drawable d = getDrawable(res).mutate();
        d.setBounds(0, 0, dp(size), dp(size));
        t.setCompoundDrawablesRelative(d, null, null, null);
        t.setCompoundDrawablePadding(dp(6));
        t.setCompoundDrawableTintList(ColorStateList.valueOf(color));
    }

    private TextView text(float sp, int weight, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(roboto(weight));
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams lp(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static LinearLayout.LayoutParams llp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static int withAlpha(int c, float a) {
        return Color.argb(Math.round(a * 255), Color.red(c), Color.green(c), Color.blue(c));
    }

    private static int darken(int c, float f) {
        return Color.rgb((int) (Color.red(c) * f), (int) (Color.green(c) * f), (int) (Color.blue(c) * f));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (handleMoveKey(e)) return true;
        // Menu key on the remote opens the Inputs dropdown.
        if (e.getKeyCode() == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP && !pills.isEmpty()) {
            showInputs(pills.get(0));
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** 16:9 container. */
    static final class AspectFrame extends FrameLayout {
        AspectFrame(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY));
        }
    }

    /** ScrollView that never auto-scrolls to the focused child; the activity scrolls it by row. */
    static final class HomeScrollView extends android.widget.ScrollView {
        HomeScrollView(Context c) { super(c); }
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) { return 0; }
    }
}
