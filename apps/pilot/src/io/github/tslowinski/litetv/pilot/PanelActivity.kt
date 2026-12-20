package io.github.tslowinski.litetv.pilot

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Shared panel helpers (used by TasksActivity) and an adb test entry for the overlay menus. */
class PanelActivity : Activity() {
    /** Test entry (adb, needs DUMP): opens the overlay menu; extra "cameras" opens the camera one. */
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!SleepKeyService.showSleepPanelFromTest(intent.getBooleanExtra("cameras", false))) {
            Toast.makeText(this, "Usługa LiteTV Pilot jest wyłączona w ułatwieniach dostępu", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    companion object {
        @JvmField val PANEL_BG = Color.argb(240, 32, 33, 36)
        @JvmField val DARK = Color.rgb(32, 33, 36)

        fun dp(a: Activity, v: Float): Int =
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.resources.displayMetrics).toInt()

        /** Builds the shared right-hand panel and returns the list container to fill. */
        fun panel(a: Activity, title: String, subtitle: String?): LinearLayout =
                panel(a, title, subtitle, 380, 26f)

        /** Compact variant: half the width, for short option lists. */
        fun panel(a: Activity, title: String, subtitle: String?, widthDp: Int, titleSp: Float): LinearLayout {
            val root = FrameLayout(a)
            root.setOnClickListener { a.finish() }
            val panel = LinearLayout(a)
            panel.orientation = LinearLayout.VERTICAL
            val pad = if (widthDp < 300) 12f else 24f
            panel.setPadding(dp(a, pad), dp(a, 28f), dp(a, pad), dp(a, 20f))
            panel.setBackgroundColor(PANEL_BG)
            val t = TextView(a)
            t.text = title
            t.setTextColor(Color.WHITE)
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSp)
            t.setPadding(dp(a, 16f), 0, 0, if (subtitle == null) dp(a, 20f) else dp(a, 4f))
            panel.addView(t)
            if (subtitle != null) {
                val s = TextView(a)
                s.text = subtitle
                s.setTextColor(Color.rgb(255, 183, 77))
                s.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSp * 0.62f)
                s.setPadding(dp(a, 16f), 0, 0, dp(a, 18f))
                panel.addView(s)
            }
            val list = LinearLayout(a)
            list.orientation = LinearLayout.VERTICAL
            val scroll = ScrollView(a)
            scroll.addView(list)
            panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(panel, FrameLayout.LayoutParams(dp(a, widthDp.toFloat()), -1, Gravity.END))
            a.setContentView(root)
            return list
        }

        /** A focusable row; text turns dark on the light focus background. */
        fun row(a: Activity, text: String, sp: Float): TextView {
            val item = TextView(a)
            item.text = text
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            item.setTextColor(Color.WHITE)
            item.gravity = Gravity.CENTER_VERTICAL
            item.setPadding(dp(a, 16f), 0, dp(a, 16f), 0)
            item.isSingleLine = true
            item.isFocusable = true
            item.isClickable = true
            item.setBackgroundResource(R.drawable.item_bg)
            item.setOnFocusChangeListener { v: View, f: Boolean -> (v as TextView).setTextColor(if (f) DARK else Color.WHITE) }
            return item
        }
    }
}
