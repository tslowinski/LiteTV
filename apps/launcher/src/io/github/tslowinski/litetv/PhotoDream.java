package io.github.tslowinski.litetv;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.json.JSONObject;

/**
 * EN: Light screensaver: the launcher's landmark photos (day or night set) change every minute with
 *     a cross-fade, with a small clock, date and current weather in a corner. The text block moves a
 *     little every few minutes so nothing stays in one place on the panel. Two RGB_565 bitmaps at
 *     most (about 8 MB), no animation between changes, so it costs almost no CPU.
 * PL: Lekki wygaszacz: zdjęcia zabytków z launchera (zestaw dzienny lub nocny) zmieniają się co minutę
 *     z płynnym przejściem, a w rogu jest mały zegar, data i aktualna pogoda. Blok z napisami co kilka
 *     minut lekko się przesuwa, żeby nic nie stało długo w jednym miejscu ekranu. Najwyżej dwie
 *     bitmapy RGB_565 (około 8 MB) i brak animacji między zmianami, więc prawie nie zużywa procesora.
 */
public class PhotoDream extends DreamService {
    private static final long PHOTO_MS = 60_000;
    private static final long SHIFT_MS = 5 * 60_000;
    private static final int FADE_MS = 1500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private ImageView front, back;
    private LinearLayout info;
    private TextView time, date, temp;
    private ImageView icon;
    private final List<String> queue = new ArrayList<>();
    private String set;
    private volatile boolean running;

    private final Runnable nextPhoto = this::nextPhoto;
    private final Runnable tick = this::tick;
    private final Runnable shift = this::shift;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);        // any key wakes the TV
        setFullscreen(true);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        // EN: Both photos live in their own layer, so swapping them never covers the text.
        // PL: Oba zdjęcia są w osobnej warstwie, więc ich zamiana nigdy nie zasłania napisów.
        FrameLayout photos = new FrameLayout(this);
        back = photoView();
        front = photoView();
        photos.addView(back, new FrameLayout.LayoutParams(-1, -1));
        photos.addView(front, new FrameLayout.LayoutParams(-1, -1));
        root.addView(photos, new FrameLayout.LayoutParams(-1, -1));

        // EN: Soft dark corner behind the text so it reads on bright photos.
        // PL: Delikatnie przyciemniony róg pod napisami, żeby były czytelne na jasnych zdjęciach.
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BL_TR,
                new int[]{0x99000000, 0x00000000, 0x00000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        time = text(64, 200);
        date = text(16, 400);
        date.setAlpha(0.85f);
        LinearLayout weather = new LinearLayout(this);
        weather.setGravity(Gravity.CENTER_VERTICAL);
        icon = new ImageView(this);
        icon.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        weather.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));
        temp = text(18, 400);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(8);
        weather.addView(temp, tp);
        info.addView(time);
        info.addView(date);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-2, -2);
        wp.topMargin = dp(6);
        info.addView(weather, wp);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM);
        ip.leftMargin = dp(56);
        ip.bottomMargin = dp(48);
        root.addView(info, ip);
        setContentView(root);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        running = true;
        tick();
        nextPhoto();
        main.postDelayed(shift, SHIFT_MS);
    }

    @Override
    public void onDreamingStopped() {
        running = false;
        main.removeCallbacksAndMessages(null);
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        running = false;
        main.removeCallbacksAndMessages(null);
        if (front != null) front.setImageDrawable(null);   // free the bitmaps right away
        if (back != null) back.setImageDrawable(null);
        super.onDetachedFromWindow();
    }

    private void nextPhoto() {
        SharedPreferences prefs = getSharedPreferences("weather", MODE_PRIVATE);
        String want = WeatherView.isNight(prefs) ? "night" : "day";
        if (!want.equals(set) || queue.isEmpty()) {
            set = want;
            queue.clear();
            try {
                String[] names = getAssets().list("wallpapers/" + set);
                if (names != null) Collections.addAll(queue, names);
            } catch (java.io.IOException ignored) { }
            Collections.shuffle(queue, random);
        }
        if (queue.isEmpty()) return;
        String name = "wallpapers/" + set + "/" + queue.remove(0);
        new Thread(() -> {
            Bitmap bm = null;
            try (java.io.InputStream in = getAssets().open(name)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                bm = BitmapFactory.decodeStream(in, null, o);
            } catch (java.io.IOException ignored) { }
            final Bitmap b = bm;
            main.post(() -> { if (running && b != null) show(b); });
        }, "dream-photo").start();
        main.postDelayed(nextPhoto, PHOTO_MS);
    }

    /** The new photo fades in on top; the old one is dropped when the fade ends. */
    private void show(Bitmap bm) {
        ImageView old = front;
        front = back;
        back = old;
        front.setImageBitmap(bm);
        front.setAlpha(0f);
        front.bringToFront();
        front.animate().alpha(1f).setDuration(FADE_MS).withEndAction(() -> back.setImageDrawable(null)).start();
    }

    private void tick() {
        Date now = new Date();
        time.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now));
        date.setText(new SimpleDateFormat("EEEE, d MMMM", new Locale("pl", "PL")).format(now));
        showWeather();
        long ms = System.currentTimeMillis();
        main.postDelayed(tick, 60_000 - ms % 60_000 + 50);   // just after the next full minute
    }

    private void showWeather() {
        try {
            JSONObject cur = new JSONObject(getSharedPreferences("weather", MODE_PRIVATE).getString("json", ""))
                    .getJSONObject("current");
            int code = cur.getInt("weather_code");
            boolean day = cur.optInt("is_day", 1) == 1;
            icon.setImageResource(WeatherView.iconRes(code, day));
            temp.setText(WeatherView.deg(cur.getDouble("temperature_2m")) + "  " + WeatherView.describe(code));
            ((View) icon.getParent()).setVisibility(View.VISIBLE);
        } catch (Exception e) {
            ((View) icon.getParent()).setVisibility(View.GONE);   // no forecast yet
        }
    }

    /** EN: Move the text block by up to 40 dp. PL: Przesuwa blok z napisami o najwyżej 40 dp. */
    private void shift() {
        info.animate().translationX(random.nextInt(dp(40))).translationY(-random.nextInt(dp(40)))
                .setDuration(2000).start();
        main.postDelayed(shift, SHIFT_MS);
    }

    private ImageView photoView() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    private TextView text(float sp, int weight) {
        TextView t = new TextView(this);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        Typeface f = new Typeface.Builder(getAssets(), "fonts/Roboto.ttf")
                .setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
        if (f != null) t.setTypeface(f);
        t.setShadowLayer(dp(8), 0, dp(1), 0xB3000000);
        t.setIncludeFontPadding(false);
        return t;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
