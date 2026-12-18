package io.github.tslowinski.litetv.pilot;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Shared panel helpers (used by TasksActivity) and an adb test entry for the overlay menus. */
public class PanelActivity extends Activity {
    static final int PANEL_BG = Color.argb(240, 32, 33, 36);
    static final int DARK = Color.rgb(32, 33, 36);

    static int dp(Activity a, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics());
    }

    /** Builds the shared right-hand panel and returns the list container to fill. */
    static LinearLayout panel(Activity a, String title, String subtitle) {
        return panel(a, title, subtitle, 380, 26);
    }

    /** Compact variant: half the width, for short option lists. */
    static LinearLayout panel(Activity a, String title, String subtitle, int widthDp, float titleSp) {
        FrameLayout root = new FrameLayout(a);
        root.setOnClickListener(v -> a.finish());
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = widthDp < 300 ? 12 : 24;
        panel.setPadding(dp(a, pad), dp(a, 28), dp(a, pad), dp(a, 20));
        panel.setBackgroundColor(PANEL_BG);
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSp);
        t.setPadding(dp(a, 16), 0, 0, subtitle == null ? dp(a, 20) : dp(a, 4));
        panel.addView(t);
        if (subtitle != null) {
            TextView s = new TextView(a);
            s.setText(subtitle);
            s.setTextColor(Color.rgb(255, 183, 77));
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSp * 0.62f);
            s.setPadding(dp(a, 16), 0, 0, dp(a, 18));
            panel.addView(s);
        }
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(list);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(panel, new FrameLayout.LayoutParams(dp(a, widthDp), -1, Gravity.END));
        a.setContentView(root);
        return list;
    }

    /** A focusable row; text turns dark on the light focus background. */
    static TextView row(Activity a, String text, float sp) {
        TextView item = new TextView(a);
        item.setText(text);
        item.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        item.setTextColor(Color.WHITE);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(a, 16), 0, dp(a, 16), 0);
        item.setSingleLine(true);
        item.setFocusable(true);
        item.setClickable(true);
        item.setBackgroundResource(R.drawable.item_bg);
        item.setOnFocusChangeListener((v, f) -> ((TextView) v).setTextColor(f ? DARK : Color.WHITE));
        return item;
    }

    /** Test entry (adb, needs DUMP): opens the overlay menu; extra "cameras" opens the camera one. */
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!SleepKeyService.showSleepPanelFromTest(getIntent().getBooleanExtra("cameras", false))) {
            Toast.makeText(this, "Usługa LiteTV Pilot jest wyłączona w ułatwieniach dostępu", Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
