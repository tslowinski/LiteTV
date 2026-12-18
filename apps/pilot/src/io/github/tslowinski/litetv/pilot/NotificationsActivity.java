package io.github.tslowinski.litetv.pilot;

import android.app.Activity;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

/** Full-screen notification history. Opening it marks everything read. Back closes it. */
public class NotificationsActivity extends Activity {
    private LinearLayout list;
    private final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean self) { fill(); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(18, 18, 20));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(40), 0, dp(24));
        TextView title = new TextView(this);
        title.setText("Powiadomienia");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
        title.setPadding(dp(16), 0, 0, dp(20));
        col.addView(title);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(col, new FrameLayout.LayoutParams(dp(760), -1, Gravity.CENTER_HORIZONTAL));
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        fill();   // unread items keep their orange dot while this screen is open
        NotifyStore.markAllRead(this);
        getContentResolver().registerContentObserver(NotifyStore.ITEMS, false, observer);
    }

    @Override protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(observer);
        NotifyStore.markAllRead(this);   // includes anything that arrived while this was open
    }

    private void fill() {
        // Keep the remote's position when the list refreshes because something new arrived.
        View focused = getCurrentFocus();
        int keep = focused != null && focused.getParent() == list ? list.indexOfChild(focused) : -1;
        list.removeAllViews();
        List<NotifyStore.Item> items = NotifyStore.list(this);
        if (items.isEmpty()) {
            TextView none = PanelActivity.row(this, "Brak powiadomień", 20);
            none.setFocusable(false);
            list.addView(none, new LinearLayout.LayoutParams(-1, dp(64)));
            return;
        }
        TextView clear = PanelActivity.row(this, "✕   Wyczyść wszystkie", 20);
        clear.setOnClickListener(v -> NotifyStore.clear(this));
        list.addView(clear, new LinearLayout.LayoutParams(-1, dp(56)));
        for (NotifyStore.Item it : items) list.addView(item(it), new LinearLayout.LayoutParams(-1, -2));
        // Focus the newest item, or "Wyczyść wszystkie" when nothing else is focusable.
        int idx = keep >= 0 ? Math.min(keep + 1, list.getChildCount() - 1) : (list.getChildCount() > 1 ? 1 : 0);
        View first = list.getChildAt(idx);   // +1: the new item was inserted above
        first.post(first::requestFocus);
    }

    private LinearLayout item(NotifyStore.Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setFocusable(true);
        row.setBackgroundResource(R.drawable.item_bg);
        TextView head = new TextView(this);
        String when = DateUtils.isToday(it.time) ? DateFormat.getTimeFormat(this).format(it.time)
                : DateFormat.format("d MMM, HH:mm", it.time).toString();
        head.setText((it.read ? "" : "●  ") + it.title);
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        TextView sub = new TextView(this);
        sub.setText(it.text.isEmpty() ? when : when + "  ·  " + it.text);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        row.addView(head);
        row.addView(sub);
        color(row, head, sub, false, it.read);
        row.setOnFocusChangeListener((v, f) -> color(row, head, sub, f, it.read));
        return row;
    }

    private static void color(LinearLayout row, TextView head, TextView sub, boolean focus, boolean read) {
        head.setTextColor(focus ? PanelActivity.DARK : read ? Color.WHITE : Color.rgb(255, 183, 77));
        sub.setTextColor(focus ? Color.rgb(80, 80, 85) : Color.argb(170, 255, 255, 255));
    }

    private int dp(float v) { return PanelActivity.dp(this, v); }
}
