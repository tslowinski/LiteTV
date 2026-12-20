package io.github.tslowinski.litetv.pilot

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager

/**
 * Recently used apps from usage stats. Android gives no way to see which other apps are still
 * running, so an app that was closed is remembered (prefs "closed") and hidden until used again.
 */
internal object RecentApps {
    class App(@JvmField val pkg: String, @JvmField val name: String, @JvmField val lastUsed: Long, @JvmField val launch: Intent)

    private val SKIP = hashSetOf(
            "io.github.tslowinski.litetv.pilot",
            StopActivity.CALLER,            // the home screen
            "com.android.tv.settings",
            "com.tcl.settings")

    /** Apps never closed automatically: home, this app, system and TCL parts (TV inputs, settings). */
    fun system(pkg: String): Boolean =
            SKIP.contains(pkg) || pkg.startsWith("com.android.") || pkg.startsWith("com.tcl.") ||
                    pkg.startsWith("com.google.android.") || pkg == "android"

    fun closed(c: Context): SharedPreferences = c.getSharedPreferences("closed", Context.MODE_PRIVATE)

    fun markClosed(c: Context, pkgs: List<String>) {
        val e = closed(c).edit()
        for (p in pkgs) e.putLong(p, System.currentTimeMillis())
        e.apply()
    }

    /** Last 6 hours, newest first, at most 10, without closed ones. */
    fun list(c: Context): List<App> {
        val out = ArrayList<App>()
        val pm = c.packageManager
        val now = System.currentTimeMillis()
        val usm = c.getSystemService(UsageStatsManager::class.java)
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 6 * 3600_000L, now)
        stats.sortWith { x, y -> java.lang.Long.compare(y.lastTimeUsed, x.lastTimeUsed) }
        val seen = HashSet<String>()
        for (s in stats) {
            val pkg = s.packageName
            if (s.lastTimeUsed < now - 6 * 3600_000L || s.totalTimeInForeground <= 0) continue
            if (SKIP.contains(pkg) || !seen.add(pkg)) continue
            if (closed(c).getLong(pkg, 0) >= s.lastTimeUsed) continue
            val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: continue
            val name = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                       catch (e: PackageManager.NameNotFoundException) { continue }
            out.add(App(pkg, name, s.lastTimeUsed, launch))
            if (out.size >= 10) break
        }
        return out
    }

    /**
     * The app the user just left for the home screen: the last one resumed in the past 30 minutes
     * that is not home/system and was not closed since. Null if none.
     */
    fun justLeft(c: Context): String? {
        val now = System.currentTimeMillis()
        val ev = c.getSystemService(UsageStatsManager::class.java).queryEvents(now - 30 * 60_000L, now)
        val e = UsageEvents.Event()
        var last: String? = null
        var at = 0L
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
            val p = e.packageName
            if (SKIP.contains(p)) continue     // home and settings screens in between don't count
            last = p
            at = e.timeStamp
        }
        if (last == null || system(last) || closed(c).getLong(last, 0) >= at) return null
        return last
    }
}
