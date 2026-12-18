package io.github.tslowinski.litetv.pilot;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Compact right-hand menu drawn as an accessibility overlay window instead of an activity, so the
 * app underneath is never paused (players such as SkyShowtime pause as soon as another activity
 * comes on top). Used by the blue (sleep) and yellow (camera preview) buttons.
 *
 * Rows carry a radio-style ring: with a centre dot for the current choice, empty for the others.
 * Picking a row puts the dot in its ring and empties the rest, holds that for one second so the choice is visible, then closes the
 * menu and runs the row's action. Back closes the menu without a choice.
 */
final class SidePanel {
    static final int BG = Color.argb(165, 32, 33, 36);         // more see-through than the old panels
    private static final int DARK = Color.rgb(32, 33, 36);
    private static final long CONFIRM_MS = 1000;

    private final Context ctx;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout root;
    private final LinearLayout list;
    private final List<View> dots = new ArrayList<>();
    private final Runnable onClosed;
    private boolean showing, picking;

    SidePanel(Context ctx, String title, String subtitle, Runnable onClosed) {
        this.ctx = ctx;
        this.onClosed = onClosed;
        wm = ctx.getSystemService(WindowManager.class);
        root = new LinearLayout(ctx) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (e.getAction() == KeyEvent.ACTION_UP && !picking) close();
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(28), dp(12), dp(20));
        root.setBackgroundColor(BG);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setPadding(dp(16), 0, 0, subtitle == null ? dp(14) : dp(4));
        root.addView(t);
        if (subtitle != null) {
            TextView s = new TextView(ctx);
            s.setText(subtitle);
            s.setTextColor(Color.rgb(255, 183, 77));
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            s.setPadding(dp(16), 0, 0, dp(12));
            root.addView(s);
        }
        list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    boolean isShowing() { return showing; }

    /** True once a row was chosen; false when the menu was closed with Back (or another button). */
    boolean wasPicked() { return picking; }

    // Camera preview window: 20 dp from the right edge and from the top (or bottom), 148 x 83 dp
    // (twice that when large). Kept in step with Protect TV's PipService.
    private boolean large, bottom;
    private boolean hole;

    private int previewW() { return dp(large ? 296 : 148); }
    private int previewH() { return dp(large ? 166 : 83); }

    /** Keeps the menu's rows clear of the camera preview window. */
    void makeRoomForPreview(boolean large, boolean bottom) {
        this.large = large;
        this.bottom = bottom;
        int room = dp(20 + 14) + previewH();
        if (bottom) root.setPadding(dp(12), dp(28), dp(12), room);
        else root.setPadding(dp(12), room, dp(12), dp(20));
        if (hole) setHole(true);
    }

    /**
     * While the preview is on screen the background leaves a hole exactly where it is: this window
     * lies above the preview, and painting over it would make the preview dim and blurry.
     */
    void setHole(boolean on) {
        hole = on;
        if (!on) { root.setBackgroundColor(BG); return; }
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(BG);
        root.setBackground(new android.graphics.drawable.Drawable() {
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                android.graphics.Path path = new android.graphics.Path();
                path.setFillType(android.graphics.Path.FillType.EVEN_ODD);
                path.addRect(b.left, b.top, b.right, b.bottom, android.graphics.Path.Direction.CW);
                float r = b.right - dp(20), l = r - previewW();
                float t = bottom ? b.bottom - dp(20) - previewH() : b.top + dp(20), bt = t + previewH();
                path.addRoundRect(l, t, r, bt, dp(10), dp(10), android.graphics.Path.Direction.CW);
                c.drawPath(path, paint);
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
    }

    void show() {
        if (showing) return;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(190), WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        wm.addView(root, lp);
        showing = true;
    }

    void close() {
        main.removeCallbacksAndMessages(null);
        if (!showing) return;
        showing = false;
        try { wm.removeView(root); } catch (RuntimeException ignored) { }
        if (onClosed != null) onClosed.run();
    }

    /** Replaces the rows with a grey one-line message. */
    void message(String text) {
        list.removeAllViews();
        dots.clear();
        TextView m = new TextView(ctx);
        m.setText(text);
        m.setTextColor(Color.argb(200, 255, 255, 255));
        m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        m.setPadding(dp(16), dp(8), dp(16), dp(8));
        list.addView(m);
    }

    void clear() { list.removeAllViews(); dots.clear(); }

    /**
     * Adds a row. selected: true = filled dot, false = empty dot, null = no dot (a "✕" instead,
     * for "switch off" rows). Long text wraps onto more lines instead of being cut.
     */
    View addRow(String text, Boolean selected, Runnable action) { return addRow(text, selected, action, null); }

    /** As above; onFocus runs each time the row gets the focus (used for the live camera preview). */
    View addRow(String text, Boolean selected, Runnable action, Runnable onFocus) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(40));
        row.setPadding(dp(14), dp(8), dp(14), dp(8));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackgroundResource(R.drawable.item_bg);

        View mark;
        if (selected == null) {
            TextView x = new TextView(ctx);
            x.setText("✕");
            x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            x.setTextColor(Color.WHITE);
            x.setGravity(Gravity.CENTER);
            mark = x;
            row.addView(x, new LinearLayout.LayoutParams(dp(14), -2));
        } else {
            mark = new View(ctx);
            mark.setTag(selected);
            paintDot(mark, selected, false);
            row.addView(mark, new LinearLayout.LayoutParams(dp(14), dp(14)));
        }
        dots.add(mark);

        TextView label = new TextView(ctx);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setTextColor(Color.WHITE);
        label.setSingleLine(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = dp(12);
        row.addView(label, lp);

        row.setOnFocusChangeListener((v, f) -> {
            if (f && onFocus != null && !picking) onFocus.run();
            label.setTextColor(f ? DARK : Color.WHITE);
            if (mark instanceof TextView) ((TextView) mark).setTextColor(f ? DARK : Color.WHITE);
            else paintDot(mark, (Boolean) mark.getTag(), f);
        });
        row.setOnClickListener(v -> pick(mark, action));
        list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** A row that changes a setting in place (the menu stays open); returns its label to update. */
    TextView addSetting(String text, Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(40));
        row.setPadding(dp(14), dp(8), dp(14), dp(8));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackgroundResource(R.drawable.item_bg);
        TextView label = new TextView(ctx);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTextColor(Color.argb(220, 255, 255, 255));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = dp(26);   // lines up with the row texts (14 dp mark + 12 dp gap)
        row.addView(label, lp);
        row.setOnFocusChangeListener((v, f) -> label.setTextColor(f ? DARK : Color.argb(220, 255, 255, 255)));
        row.setOnClickListener(v -> { if (!picking) onClick.run(); });
        list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return label;
    }

    /**
     * Plain row without a mark: title, optional grey second line, and an action run right away
     * (the menu closes first). small = a secondary action such as "Zamknij".
     */
    View addItem(String title, String sub, boolean small, Runnable action) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(small ? 32 : 40));
        row.setPadding(dp(small ? 26 : 14), dp(small ? 4 : 8), dp(14), dp(small ? 4 : 8));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackgroundResource(R.drawable.item_bg);
        int light = small ? Color.argb(200, 255, 255, 255) : Color.WHITE;
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, small ? 13 : 15);
        t.setTextColor(light);
        row.addView(t);
        TextView st = null;
        if (sub != null) {
            st = new TextView(ctx);
            st.setText(sub);
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            st.setTextColor(Color.argb(160, 255, 255, 255));
            row.addView(st);
        }
        final TextView subView = st;
        row.setOnFocusChangeListener((v, f) -> {
            t.setTextColor(f ? DARK : light);
            if (subView != null) subView.setTextColor(f ? Color.argb(170, 32, 33, 36) : Color.argb(160, 255, 255, 255));
        });
        row.setOnClickListener(v -> { if (picking) return; picking = true; close(); action.run(); });
        list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** Thin line between groups of rows. */
    void addDivider() {
        View line = new View(ctx);
        line.setBackgroundColor(Color.argb(60, 255, 255, 255));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.setMargins(dp(14), dp(8), dp(14), dp(8));
        list.addView(line, lp);
    }

    void focus(View v) { if (v != null) v.post(v::requestFocus); }

    private void pick(View chosen, Runnable action) {
        if (picking) return;
        picking = true;
        for (View d : dots) {
            if (d instanceof TextView) continue;
            boolean on = d == chosen;
            d.setTag(on);
            paintDot(d, on, ((View) d.getParent()).isFocused());
        }
        main.postDelayed(() -> { close(); action.run(); }, CONFIRM_MS);
    }

    /**
     * Radio-style mark, always the same 14 dp ring: empty; a small centre dot on the focused row;
     * a bigger centre dot (still with a gap, not a solid disc) on the chosen row. Dark when its row has the light focus background.
     */
    private void paintDot(View dot, boolean chosen, boolean focused) {
        int c = focused ? DARK : Color.WHITE;
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(dp(2), c);
        // Ring only; a small centre dot while the row has the focus; a bigger one for the choice.
        if (!chosen && !focused) { dot.setBackground(ring); return; }
        GradientDrawable centre = new GradientDrawable();
        centre.setShape(GradientDrawable.OVAL);
        centre.setColor(c);
        android.graphics.drawable.LayerDrawable both =
                new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{ring, centre});
        int in = chosen ? dp(3.5f) : dp(5);
        both.setLayerInset(1, in, in, in, in);
        dot.setBackground(both);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics());
    }
}
