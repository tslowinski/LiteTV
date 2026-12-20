package io.github.tslowinski.litetv.pilot

import android.app.Activity
import android.database.ContentObserver
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Full-screen notification history. Opening it marks everything read. Back closes it. */
class NotificationsActivity : Activity() {
    private lateinit var list: LinearLayout
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) { fill() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.rgb(18, 18, 20))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(0, dp(40f), 0, dp(24f))
        val title = TextView(this)
        title.text = "Powiadomienia"
        title.setTextColor(Color.WHITE)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
        title.setPadding(dp(16f), 0, 0, dp(20f))
        col.addView(title)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(list)
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(dp(760f), -1, Gravity.CENTER_HORIZONTAL))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        fill()   // unread items keep their orange dot while this screen is open
        NotifyStore.markAllRead(this)
        contentResolver.registerContentObserver(NotifyStore.ITEMS, false, observer)
    }

    override fun onPause() {
        super.onPause()
        contentResolver.unregisterContentObserver(observer)
        NotifyStore.markAllRead(this)   // includes anything that arrived while this was open
    }

    private fun fill() {
        // Keep the remote's position when the list refreshes because something new arrived.
        val focused = currentFocus
        val keep = if (focused != null && focused.parent === list) list.indexOfChild(focused) else -1
        list.removeAllViews()
        val items = NotifyStore.list(this)
        if (items.isEmpty()) {
            val none = PanelActivity.row(this, "Brak powiadomień", 20f)
            none.isFocusable = false
            list.addView(none, LinearLayout.LayoutParams(-1, dp(64f)))
            return
        }
        val clear = PanelActivity.row(this, "✕   Wyczyść wszystkie", 20f)
        clear.setOnClickListener { NotifyStore.clear(this) }
        list.addView(clear, LinearLayout.LayoutParams(-1, dp(56f)))
        for (it in items) list.addView(item(it), LinearLayout.LayoutParams(-1, -2))
        // Focus the newest item, or "Wyczyść wszystkie" when nothing else is focusable.
        val idx = if (keep >= 0) Math.min(keep + 1, list.childCount - 1) else (if (list.childCount > 1) 1 else 0)
        val first = list.getChildAt(idx)   // +1: the new item was inserted above
        first.post { first.requestFocus() }
    }

    private fun item(it: NotifyStore.Item): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        row.isFocusable = true
        row.setBackgroundResource(R.drawable.item_bg)
        val head = TextView(this)
        val `when` = if (DateUtils.isToday(it.time)) DateFormat.getTimeFormat(this).format(it.time)
                     else DateFormat.format("d MMM, HH:mm", it.time).toString()
        head.text = (if (it.read) "" else "●  ") + it.title
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        val sub = TextView(this)
        sub.text = if (it.text.isEmpty()) `when` else `when` + "  ·  " + it.text
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        row.addView(head)
        row.addView(sub)
        color(head, sub, false, it.read)
        row.setOnFocusChangeListener { _, f -> color(head, sub, f, it.read) }
        return row
    }

    private fun dp(v: Float): Int = PanelActivity.dp(this, v)

    private companion object {
        fun color(head: TextView, sub: TextView, focus: Boolean, read: Boolean) {
            head.setTextColor(if (focus) PanelActivity.DARK else if (read) Color.WHITE else Color.rgb(255, 183, 77))
            sub.setTextColor(if (focus) Color.rgb(80, 80, 85) else Color.argb(170, 255, 255, 255))
        }
    }
}
