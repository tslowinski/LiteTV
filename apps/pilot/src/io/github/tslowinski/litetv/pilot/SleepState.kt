package io.github.tslowinski.litetv.pilot

import android.content.Context
import android.content.SharedPreferences

/** The sleep option last chosen (through the panel or TCL's own screen) and when it runs out. */
internal object SleepState {
    @JvmField
    val LABELS = arrayOf("Wyłącz", "10 Min", "20 Min", "30 Min", "40 Min",
            "50 Min", "60 Min", "90 Min", "120 Min", "240 Min")

    private fun prefs(c: Context): SharedPreferences =
            c.getSharedPreferences("sleep", Context.MODE_PRIVATE)

    fun minutes(label: String?): Int {
        if (label == null || "Wyłącz" == label) return 0
        return try { label.replace(" Min", "").trim().toInt() } catch (e: NumberFormatException) { 0 }
    }

    fun set(c: Context, label: String?) {
        val min = minutes(label)
        prefs(c).edit().putString("label", if (min > 0) label else "Wyłącz")
                .putLong("end", if (min > 0) System.currentTimeMillis() + min * 60_000L else 0).apply()
    }

    /** Wall-clock end time, or 0 when no timer is running (or it has already run out). */
    fun end(c: Context): Long {
        val end = prefs(c).getLong("end", 0)
        return if (end > System.currentTimeMillis()) end else 0
    }

    fun label(c: Context): String =
            if (end(c) > 0) prefs(c).getString("label", "Wyłącz") ?: "Wyłącz" else "Wyłącz"
}
