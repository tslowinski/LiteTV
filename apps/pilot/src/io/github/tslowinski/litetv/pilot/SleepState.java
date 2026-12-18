package io.github.tslowinski.litetv.pilot;

import android.content.Context;
import android.content.SharedPreferences;

/** The sleep option last chosen (through the panel or TCL's own screen) and when it runs out. */
final class SleepState {
    static final String[] LABELS = {"Wyłącz", "10 Min", "20 Min", "30 Min", "40 Min",
            "50 Min", "60 Min", "90 Min", "120 Min", "240 Min"};

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("sleep", Context.MODE_PRIVATE);
    }

    static int minutes(String label) {
        if (label == null || "Wyłącz".equals(label)) return 0;
        try { return Integer.parseInt(label.replace(" Min", "").trim()); } catch (NumberFormatException e) { return 0; }
    }

    static void set(Context c, String label) {
        int min = minutes(label);
        prefs(c).edit().putString("label", min > 0 ? label : "Wyłącz")
                .putLong("end", min > 0 ? System.currentTimeMillis() + min * 60_000L : 0).apply();
    }

    /** Wall-clock end time, or 0 when no timer is running (or it has already run out). */
    static long end(Context c) {
        long end = prefs(c).getLong("end", 0);
        return end > System.currentTimeMillis() ? end : 0;
    }

    static String label(Context c) { return end(c) > 0 ? prefs(c).getString("label", "Wyłącz") : "Wyłącz"; }
}
