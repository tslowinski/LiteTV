package io.github.tslowinski.litetv.pilot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Compact right-hand menu drawn as an accessibility overlay window instead of an activity, so the
 * app underneath is never paused (players such as SkyShowtime pause as soon as another activity
 * comes on top). Used by the blue (sleep) and yellow (camera preview) buttons.
 *
 * Rows carry a radio-style ring: with a centre dot for the current choice, empty for the others.
 * Picking a row puts the dot in its ring and empties the rest, holds that for one second so the choice is visible, then closes the
 * menu and runs the row's action. Back closes the menu without a choice.
 */
internal class SidePanel(private val ctx: Context, title: String, subtitle: String?, private val onClosed: Runnable?) {
    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val root: LinearLayout
    private val list: LinearLayout
    private val dots = ArrayList<View>()
    private var showing = false
    private var picking = false

    init {
        root = object : LinearLayout(ctx) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (e.action == KeyEvent.ACTION_UP && !picking) close()
                    return true
                }
                return super.dispatchKeyEvent(e)
            }
        }
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12f), dp(28f), dp(12f), dp(20f))
        root.setBackgroundColor(BG)
        val t = TextView(ctx)
        t.text = title
        t.setTextColor(Color.WHITE)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        t.setPadding(dp(16f), 0, 0, if (subtitle == null) dp(14f) else dp(4f))
        root.addView(t)
        if (subtitle != null) {
            val s = TextView(ctx)
            s.text = subtitle
            s.setTextColor(Color.rgb(255, 183, 77))
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            s.setPadding(dp(16f), 0, 0, dp(12f))
            root.addView(s)
        }
        list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(ctx)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    fun isShowing(): Boolean = showing

    /** True once a row was chosen; false when the menu was closed with Back (or another button). */
    fun wasPicked(): Boolean = picking

    // Camera preview window: 20 dp from the right edge and from the top (or bottom), 148 x 83 dp
    // (twice that when large). Kept in step with Protect TV's PipService.
    private var large = false
    private var bottom = false
    private var hole = false

    private fun previewW(): Int = dp(if (large) 296f else 148f)
    private fun previewH(): Int = dp(if (large) 166f else 83f)

    /** Keeps the menu's rows clear of the camera preview window. */
    fun makeRoomForPreview(large: Boolean, bottom: Boolean) {
        this.large = large
        this.bottom = bottom
        val room = dp((20 + 14).toFloat()) + previewH()
        if (bottom) root.setPadding(dp(12f), dp(28f), dp(12f), room)
        else root.setPadding(dp(12f), room, dp(12f), dp(20f))
        if (hole) setHole(true)
    }

    /**
     * While the preview is on screen the background leaves a hole exactly where it is: this window
     * lies above the preview, and painting over it would make the preview dim and blurry.
     */
    fun setHole(on: Boolean) {
        hole = on
        if (!on) { root.setBackgroundColor(BG); return }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = BG
        root.background = object : Drawable() {
            override fun draw(c: Canvas) {
                val b = bounds
                val path = Path()
                path.fillType = Path.FillType.EVEN_ODD
                path.addRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), Path.Direction.CW)
                val r = (b.right - dp(20f)).toFloat()
                val l = r - previewW()
                val t = (if (bottom) b.bottom - dp(20f) - previewH() else b.top + dp(20f)).toFloat()
                val bt = t + previewH()
                path.addRoundRect(l, t, r, bt, dp(10f).toFloat(), dp(10f).toFloat(), Path.Direction.CW)
                c.drawPath(path, paint)
            }
            override fun setAlpha(a: Int) { }
            override fun setColorFilter(f: ColorFilter?) { }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun show() {
        if (showing) return
        val lp = WindowManager.LayoutParams(
                dp(190f), WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.END
        wm.addView(root, lp)
        showing = true
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        if (!showing) return
        showing = false
        try { wm.removeView(root) } catch (ignored: RuntimeException) { }
        onClosed?.run()
    }

    /** Replaces the rows with a grey one-line message. */
    fun message(text: String) {
        list.removeAllViews()
        dots.clear()
        val m = TextView(ctx)
        m.text = text
        m.setTextColor(Color.argb(200, 255, 255, 255))
        m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        m.setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        list.addView(m)
    }

    fun clear() { list.removeAllViews(); dots.clear() }

    /**
     * Adds a row. selected: true = filled dot, false = empty dot, null = no dot (a "✕" instead,
     * for "switch off" rows). Long text wraps onto more lines instead of being cut.
     * onFocus runs each time the row gets the focus (used for the live camera preview).
     */
    fun addRow(text: String, selected: Boolean?, action: Runnable, onFocus: Runnable? = null): View {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(40f)
        row.setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
        row.isFocusable = true
        row.isClickable = true
        row.setBackgroundResource(R.drawable.item_bg)

        val mark: View
        if (selected == null) {
            val x = TextView(ctx)
            x.text = "✕"
            x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            x.setTextColor(Color.WHITE)
            x.gravity = Gravity.CENTER
            mark = x
            row.addView(x, LinearLayout.LayoutParams(dp(14f), -2))
        } else {
            mark = View(ctx)
            mark.tag = selected
            paintDot(mark, selected, false)
            row.addView(mark, LinearLayout.LayoutParams(dp(14f), dp(14f)))
        }
        dots.add(mark)

        val label = TextView(ctx)
        label.text = text
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        label.setTextColor(Color.WHITE)
        label.isSingleLine = false
        val lp = LinearLayout.LayoutParams(0, -2, 1f)
        lp.leftMargin = dp(12f)
        row.addView(label, lp)

        row.setOnFocusChangeListener { _, f ->
            if (f && onFocus != null && !picking) onFocus.run()
            label.setTextColor(if (f) DARK else Color.WHITE)
            if (mark is TextView) mark.setTextColor(if (f) DARK else Color.WHITE)
            else paintDot(mark, mark.tag as Boolean, f)
        }
        row.setOnClickListener { pick(mark, action) }
        list.addView(row, LinearLayout.LayoutParams(-1, -2))
        return row
    }

    /** A row that changes a setting in place (the menu stays open); returns its label to update. */
    fun addSetting(text: String, onClick: Runnable): TextView {
        val row = LinearLayout(ctx)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(40f)
        row.setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
        row.isFocusable = true
        row.isClickable = true
        row.setBackgroundResource(R.drawable.item_bg)
        val label = TextView(ctx)
        label.text = text
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        label.setTextColor(Color.argb(220, 255, 255, 255))
        val lp = LinearLayout.LayoutParams(0, -2, 1f)
        lp.leftMargin = dp(26f)   // lines up with the row texts (14 dp mark + 12 dp gap)
        row.addView(label, lp)
        row.setOnFocusChangeListener { _, f -> label.setTextColor(if (f) DARK else Color.argb(220, 255, 255, 255)) }
        row.setOnClickListener { if (!picking) onClick.run() }
        list.addView(row, LinearLayout.LayoutParams(-1, -2))
        return label
    }

    /**
     * Plain row without a mark: title, optional grey second line, and an action run right away
     * (the menu closes first). small = a secondary action such as "Zamknij".
     */
    fun addItem(title: String, sub: String?, small: Boolean, action: Runnable): View {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.VERTICAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(if (small) 32f else 40f)
        row.setPadding(dp(if (small) 26f else 14f), dp(if (small) 4f else 8f), dp(14f), dp(if (small) 4f else 8f))
        row.isFocusable = true
        row.isClickable = true
        row.setBackgroundResource(R.drawable.item_bg)
        val light = if (small) Color.argb(200, 255, 255, 255) else Color.WHITE
        val t = TextView(ctx)
        t.text = title
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 13f else 15f)
        t.setTextColor(light)
        row.addView(t)
        var subView: TextView? = null
        if (sub != null) {
            val st = TextView(ctx)
            st.text = sub
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            st.setTextColor(Color.argb(160, 255, 255, 255))
            row.addView(st)
            subView = st
        }
        val sv = subView
        row.setOnFocusChangeListener { _, f ->
            t.setTextColor(if (f) DARK else light)
            sv?.setTextColor(if (f) Color.argb(170, 32, 33, 36) else Color.argb(160, 255, 255, 255))
        }
        row.setOnClickListener {
            if (!picking) { picking = true; close(); action.run() }
        }
        list.addView(row, LinearLayout.LayoutParams(-1, -2))
        return row
    }

    /** Thin line between groups of rows. */
    fun addDivider() {
        val line = View(ctx)
        line.setBackgroundColor(Color.argb(60, 255, 255, 255))
        val lp = LinearLayout.LayoutParams(-1, dp(1f))
        lp.setMargins(dp(14f), dp(8f), dp(14f), dp(8f))
        list.addView(line, lp)
    }

    fun focus(v: View?) { v?.post { v.requestFocus() } }

    private fun pick(chosen: View, action: Runnable) {
        if (picking) return
        picking = true
        for (d in dots) {
            if (d is TextView) continue
            val on = d === chosen
            d.tag = on
            paintDot(d, on, (d.parent as View).isFocused)
        }
        main.postDelayed({ close(); action.run() }, CONFIRM_MS)
    }

    /**
     * Radio-style mark, always the same 14 dp ring: empty; a small centre dot on the focused row;
     * a bigger centre dot (still with a gap, not a solid disc) on the chosen row. Dark when its row has the light focus background.
     */
    private fun paintDot(dot: View, chosen: Boolean, focused: Boolean) {
        val c = if (focused) DARK else Color.WHITE
        val ring = GradientDrawable()
        ring.shape = GradientDrawable.OVAL
        ring.setColor(Color.TRANSPARENT)
        ring.setStroke(dp(2f), c)
        // Ring only; a small centre dot while the row has the focus; a bigger one for the choice.
        if (!chosen && !focused) { dot.background = ring; return }
        val centre = GradientDrawable()
        centre.shape = GradientDrawable.OVAL
        centre.setColor(c)
        val both = LayerDrawable(arrayOf<Drawable>(ring, centre))
        val inset = if (chosen) dp(3.5f) else dp(5f)
        both.setLayerInset(1, inset, inset, inset, inset)
        dot.background = both
    }

    private fun dp(v: Float): Int =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    companion object {
        @JvmField val BG = Color.argb(165, 32, 33, 36)         // more see-through than the old panels
        private val DARK = Color.rgb(32, 33, 36)
        private const val CONFIRM_MS = 1000L
    }
}
