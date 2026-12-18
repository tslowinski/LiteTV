package io.github.tslowinski.litetv.pilot;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Recently used apps from usage stats. Android gives no way to see which other apps are still
 * running, so an app that was closed is remembered (prefs "closed") and hidden until used again.
 */
final class RecentApps {
    static final class App {
        final String pkg, name; final long lastUsed; final Intent launch;
        App(String pkg, String name, long lastUsed, Intent launch) {
            this.pkg = pkg; this.name = name; this.lastUsed = lastUsed; this.launch = launch;
        }
    }

    private static final Set<String> SKIP = new HashSet<>();
    static {
        SKIP.add("io.github.tslowinski.litetv.pilot");
        SKIP.add(StopActivity.CALLER);            // the home screen
        SKIP.add("com.android.tv.settings");
        SKIP.add("com.tcl.settings");
    }

    /** Apps never closed automatically: home, this app, system and TCL parts (TV inputs, settings). */
    static boolean system(String pkg) {
        return SKIP.contains(pkg) || pkg.startsWith("com.android.") || pkg.startsWith("com.tcl.")
                || pkg.startsWith("com.google.android.") || pkg.equals("android");
    }

    static SharedPreferences closed(Context c) { return c.getSharedPreferences("closed", Context.MODE_PRIVATE); }

    static void markClosed(Context c, List<String> pkgs) {
        SharedPreferences.Editor e = closed(c).edit();
        for (String p : pkgs) e.putLong(p, System.currentTimeMillis());
        e.apply();
    }

    /** Last 6 hours, newest first, at most 10, without closed ones. */
    static List<App> list(Context c) {
        List<App> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        long now = System.currentTimeMillis();
        UsageStatsManager usm = c.getSystemService(UsageStatsManager.class);
        List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 6 * 3600_000L, now);
        stats.sort((x, y) -> Long.compare(y.getLastTimeUsed(), x.getLastTimeUsed()));
        Set<String> seen = new HashSet<>();
        for (UsageStats s : stats) {
            String pkg = s.getPackageName();
            if (s.getLastTimeUsed() < now - 6 * 3600_000L || s.getTotalTimeInForeground() <= 0) continue;
            if (SKIP.contains(pkg) || !seen.add(pkg)) continue;
            if (closed(c).getLong(pkg, 0) >= s.getLastTimeUsed()) continue;
            Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (launch == null) launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) continue;
            String name;
            try { name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
            catch (PackageManager.NameNotFoundException e) { continue; }
            out.add(new App(pkg, name, s.getLastTimeUsed(), launch));
            if (out.size() >= 10) break;
        }
        return out;
    }

    /**
     * The app the user just left for the home screen: the last one resumed in the past 30 minutes
     * that is not home/system and was not closed since. Null if none.
     */
    static String justLeft(Context c) {
        long now = System.currentTimeMillis();
        UsageEvents ev = c.getSystemService(UsageStatsManager.class).queryEvents(now - 30 * 60_000L, now);
        UsageEvents.Event e = new UsageEvents.Event();
        String last = null; long at = 0;
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() != UsageEvents.Event.ACTIVITY_RESUMED) continue;
            String p = e.getPackageName();
            if (SKIP.contains(p)) continue;     // home and settings screens in between don't count
            last = p; at = e.getTimeStamp();
        }
        if (last == null || system(last) || closed(c).getLong(last, 0) >= at) return null;
        return last;
    }
}
