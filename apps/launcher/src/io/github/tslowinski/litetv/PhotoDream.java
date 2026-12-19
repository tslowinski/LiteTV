package io.github.tslowinski.litetv;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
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
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * EN: Light screensaver: the launcher's landmark photos (day or night set) change every minute with
 *     a cross-fade. One line at the bottom: clock, date, current weather and today hour by hour (as
 *     many hours as fit); the next 7 days, small, across the top. The forecast refreshes itself every
 *     30 minutes. Text moves a little every few minutes so nothing stays in one place on the panel.
 *     A small caption names the place and the author; from 23:00 to 6:00 the screen is dimmed.
 *     At most two RGB_565 bitmaps (about 8 MB) and no animation between changes.
 * PL: Lekki wygaszacz: zdjęcia zabytków z launchera (zestaw dzienny lub nocny) zmieniają się co minutę
 *     z płynnym przejściem. Jedna linia na dole: zegar, data, aktualna pogoda i dziś godzina po godzinie
 *     (tyle godzin, ile się zmieści); kolejne 7 dni, małe, u góry. Prognoza odświeża się sama co 30
 *     minut. Napisy co kilka minut lekko się przesuwają, żeby nic nie stało długo w jednym miejscu.
 *     Mały podpis podaje miejsce i autora; od 23:00 do 6:00 ekran jest przyciemniony.
 *     Najwyżej dwie bitmapy RGB_565 (około 8 MB) i brak animacji między zmianami.
 */
public class PhotoDream extends DreamService {
    private static final long PHOTO_MS = 60_000;
    private static final long SHIFT_MS = 5 * 60_000;
    private static final long FORECAST_MS = 30 * 60_000;
    private static final int FADE_MS = 1500;
    private static final int RAIN = 0xFF90CAF9;
    private static final int DIM = 0xB3FFFFFF;
    private static final int HOUR_DP = 54;   // one hour column

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private ImageView front, back;
    private LinearLayout info, current, hours, days;
    private TextView time, date, now, nowTemp, alert;
    private ImageView nowIcon;
    private TextView caption;
    private View dim;
    private final List<String> queue = new ArrayList<>();
    private String set;
    private volatile boolean running, fetching;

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
        // EN: Extra darkness over the photo late at night, so the TV glows less in a dark room.
        // PL: Dodatkowe przyciemnienie zdjęcia późną nocą, żeby telewizor mniej świecił w ciemnym pokoju.
        dim = new View(this);
        dim.setBackgroundColor(0xFF000000);
        dim.setAlpha(0f);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));

        // EN: Dark fade at the bottom so the forecast reads on bright photos.
        // PL: Ciemne przejście na dole, żeby prognoza była czytelna na jasnych zdjęciach.
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE6000000, 0xB3000000, 0x00000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, dp(300), Gravity.BOTTOM));

        // EN: Soft fade at the top for the 7-day row.
        // PL: Delikatne przejście u góry pod wiersz 7 dni.
        View topShade = new View(this);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x00000000}));
        root.addView(topShade, new FrameLayout.LayoutParams(-1, dp(150), Gravity.TOP));

        // EN: One line at the bottom: clock and date, current weather, then today hour by hour.
        // PL: Jedna linia na dole: zegar i data, aktualna pogoda, potem dziś godzina po godzinie.
        info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout clock = new LinearLayout(this);
        clock.setOrientation(LinearLayout.VERTICAL);
        time = text(56, 200, 0xFFFFFFFF);
        date = text(15, 400, 0xD9FFFFFF);
        // EN: Explicit wrap_content: the default in a vertical LinearLayout is match_parent, which
        //     keeps the old width when the text changes and cuts the clock off.
        // PL: Jawne wrap_content: domyślne w pionowym LinearLayout jest match_parent, które zostawia
        //     starą szerokość po zmianie tekstu i ucina zegar.
        clock.addView(time, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.topMargin = dp(4);
        clock.addView(date, dlp);
        info.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        info.addView(separator(), separatorParams());
        current = new LinearLayout(this);
        current.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        nowIcon = icon(34);
        top.addView(nowIcon);
        nowTemp = text(34, 300, 0xFFFFFFFF);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(10);
        top.addView(nowTemp, tp);
        current.addView(top, new LinearLayout.LayoutParams(-2, -2));
        now = text(13, 400, 0xD9FFFFFF);
        now.setSingleLine(false);
        now.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.topMargin = dp(4);
        current.addView(now, nlp);
        alert = text(13, 500, RAIN);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
        alp.topMargin = dp(4);
        current.addView(alert, alp);
        info.addView(current, new LinearLayout.LayoutParams(-2, -2));
        info.addView(separator(), separatorParams());
        // EN: The hours take what is left of the line; renderHours() fits as many as there is room for.
        // PL: Godziny zajmują resztę linii; renderHours() mieści tyle, ile się zmieści.
        hours = new LinearLayout(this);
        info.addView(hours, new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        ip.leftMargin = dp(48);
        ip.rightMargin = dp(32);
        ip.bottomMargin = dp(36);
        root.addView(info, ip);

        // EN: The next 7 days, small and general, across the top of the screen.
        // PL: Kolejne 7 dni, małe i ogólne, na całą szerokość u góry ekranu.
        days = new LinearLayout(this);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        bp.leftMargin = dp(40);
        bp.rightMargin = dp(40);
        bp.topMargin = dp(20);
        root.addView(days, bp);

        // EN: Where the photo was taken and who took it, small, under the 7-day row on the right.
        // PL: Gdzie zrobiono zdjęcie i kto je zrobił, małym drukiem, pod wierszem 7 dni po prawej.
        caption = text(11, 400, 0x99FFFFFF);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        cp.rightMargin = dp(48);
        cp.topMargin = dp(56);
        root.addView(caption, cp);
        setContentView(root);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        running = true;
        tick();
        nextPhoto();
        Wallpapers.sync(this);   // the TV is idle now: a good time to fetch missing photos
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

    // ---------------------------------------------------------------- photos

    private void nextPhoto() {
        String want = WeatherView.isNight(prefs()) ? "night" : "day";
        if (!want.equals(set) || queue.isEmpty()) {
            set = want;
            queue.clear();
            Collections.addAll(queue, Wallpapers.list(this, set));
            Collections.shuffle(queue, random);
        }
        if (queue.isEmpty()) return;
        String name = queue.remove(0);
        new Thread(() -> {
            final Bitmap b = Wallpapers.decode(this, name);
            final String text = Wallpapers.caption(this, name);
            main.post(() -> {
                if (!running || b == null) return;
                show(b);
                caption.animate().alpha(0f).setDuration(FADE_MS / 2).withEndAction(() -> {
                    caption.setText(text);
                    caption.animate().alpha(1f).setDuration(FADE_MS / 2).start();
                }).start();
            });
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

    // ---------------------------------------------------------------- clock and weather

    private void tick() {
        Date d = new Date();
        time.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(d));
        date.setText(new SimpleDateFormat("EEEE, d MMMM", PL).format(d));
        renderWeather();
        refreshIfStale();
        nightDim(d);
        long ms = System.currentTimeMillis();
        main.postDelayed(tick, 60_000 - ms % 60_000 + 50);   // just after the next full minute
    }

    /**
     * EN: From 23:00 to 6:00 the screen goes to low brightness and the photo gets darker.
     * PL: Od 23:00 do 6:00 ekran przechodzi na niską jasność, a zdjęcie jest ciemniejsze.
     */
    private void nightDim(Date d) {
        int h = Integer.parseInt(new SimpleDateFormat("H", Locale.US).format(d));
        boolean late = h >= 23 || h < 6;
        setScreenBright(!late);
        float a = late ? 0.45f : 0f;
        if (dim.getAlpha() != a) dim.animate().alpha(a).setDuration(3000).start();
    }

    /** EN: The home screen is not resumed while dreaming, so fetch here. PL: Ekran główny śpi, więc pobieramy tu. */
    private void refreshIfStale() {
        SharedPreferences p = prefs();
        String lat = p.getString("lat", null), lon = p.getString("lon", null);
        boolean old = !p.getString("json", "").contains("\"hourly\"");   // saved before hourly data existed
        if (fetching || lat == null || (!old && System.currentTimeMillis() - p.getLong("at", 0) < FORECAST_MS)) return;
        fetching = true;
        new Thread(() -> {
            try {
                JSONObject w = WeatherView.fetchForecast(lat, lon);
                p.edit().putString("json", w.toString()).putLong("at", System.currentTimeMillis()).apply();
                main.post(() -> { if (running) renderWeather(); });
            } catch (Exception ignored) {
            } finally {
                fetching = false;
            }
        }, "dream-weather").start();
    }

    private static final Locale PL = new Locale("pl", "PL");

    private void renderWeather() {
        JSONObject w;
        try { w = new JSONObject(prefs().getString("json", "")); }
        catch (Exception e) { days.setVisibility(View.GONE); hours.setVisibility(View.GONE); current.setVisibility(View.GONE); return; }
        try {
            JSONObject c = w.getJSONObject("current");
            int code = c.getInt("weather_code");
            nowIcon.setImageResource(WeatherView.iconRes(code, c.optInt("is_day", 1) == 1));
            nowTemp.setText(WeatherView.deg(c.getDouble("temperature_2m")));
            StringBuilder s = new StringBuilder(WeatherView.describe(code));
            if (c.has("apparent_temperature")) s.append("\nOdczuwalna ").append(WeatherView.deg(c.getDouble("apparent_temperature")));
            if (c.has("wind_speed_10m")) s.append("\nWiatr ").append(Math.round(c.getDouble("wind_speed_10m"))).append(" km/h");
            if (c.has("relative_humidity_2m")) s.append("  ·  ").append(c.getInt("relative_humidity_2m")).append("%");
            now.setText(s);
            String a = rainAlert(w, code, new Date());
            alert.setText(a);
            alert.setVisibility(a == null ? View.GONE : View.VISIBLE);
            current.setVisibility(View.VISIBLE);
        } catch (Exception e) { current.setVisibility(View.GONE); }
        hours.setVisibility(renderHours(w) ? View.VISIBLE : View.GONE);
        days.setVisibility(renderDays(w) ? View.VISIBLE : View.GONE);
    }

    private static final int ALERT_HOURS = 6;

    /**
     * EN: Rain or snow coming within ALERT_HOURS, or the time it stops if it is falling now; null when nothing changes.
     * PL: Deszcz lub śnieg w ciągu ALERT_HOURS albo godzina, o której przestanie padać; null, gdy nic się nie zmienia.
     */
    static String rainAlert(JSONObject w, int nowCode, Date now) {
        try {
            JSONObject h = w.getJSONObject("hourly");
            JSONArray t = h.getJSONArray("time"), code = h.getJSONArray("weather_code");
            JSONArray rainP = h.optJSONArray("precipitation_probability"), rain = h.optJSONArray("precipitation");
            String nowKey = new SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(now);
            int start = -1;
            for (int i = 0; i < t.length(); i++) if (t.getString(i).compareTo(nowKey) >= 0) { start = i; break; }
            if (start < 0) return null;
            int end = Math.min(t.length(), start + ALERT_HOURS + 1);
            boolean wetNow = wet(nowCode);
            for (int i = start; i < end; i++) {
                int c = code.getInt(i), p = rainP == null ? 0 : rainP.optInt(i, 0);
                boolean wet = wetHour(c, rainP == null ? -1 : p, rain == null ? 0 : rain.optDouble(i, 0));
                String at = t.getString(i).substring(11, 16);
                if (!wetNow && wet) {
                    String what = snow(c) ? "Śnieg" : "Deszcz";
                    String when = i == start ? " w ciągu godziny" : " od " + at;
                    return what + when + (p > 0 ? "  ·  " + p + "%" : "");
                }
                if (wetNow && !wet && i > start) return "Przestanie padać ok. " + at;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** EN: WMO codes 51 and up are drizzle, rain, snow or storms. PL: Kody WMO od 51 to mżawka, deszcz, śnieg lub burze. */
    private static boolean wet(int code) { return code >= 51 && code < 100; }

    /**
     * EN: Likely (50% and up), or forecast as wet with at least 30%; a wet code at 13% is a false alarm.
     * PL: Prawdopodobne (od 50%) albo prognozowane jako mokre przy co najmniej 30%; mokry kod przy 13% to fałszywy alarm.
     */
    private static boolean wetHour(int code, int chance, double mm) {
        boolean forecast = wet(code) || mm >= 0.3;
        return chance < 0 ? forecast : chance >= 50 || (chance >= 30 && forecast);   // -1: not in the answer
    }

    private static boolean snow(int code) { return (code >= 71 && code <= 77) || code == 85 || code == 86; }

    /** EN: From the current hour, as many columns as fit in the line. PL: Od bieżącej godziny tyle kolumn, ile się zmieści. */
    private boolean renderHours(JSONObject w) {
        hours.removeAllViews();
        try {
            JSONObject h = w.getJSONObject("hourly");
            JSONArray t = h.getJSONArray("time"), temp = h.getJSONArray("temperature_2m"), code = h.getJSONArray("weather_code");
            JSONArray rainP = h.optJSONArray("precipitation_probability"), wind = h.optJSONArray("wind_speed_10m");
            JSONArray isDay = h.optJSONArray("is_day");
            String nowKey = new SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(new Date());
            int start = -1;
            for (int i = 0; i < t.length(); i++) if (t.getString(i).compareTo(nowKey) >= 0) { start = i; break; }
            if (start < 0) return false;
            int width = hours.getWidth();
            if (width == 0) { hours.post(this::renderWeather); return true; }   // not measured yet
            int end = Math.min(t.length(), start + Math.max(1, width / dp(HOUR_DP)));
            for (int i = start; i < end; i++) {
                LinearLayout col = column();
                col.addView(text(11, 500, DIM, t.getString(i).substring(11, 16)));
                ImageView ic = icon(22);
                ic.setImageResource(WeatherView.iconRes(code.getInt(i), isDay == null || isDay.optInt(i, 1) == 1));
                col.addView(ic);
                col.addView(text(15, 500, 0xFFFFFFFF, WeatherView.deg(temp.getDouble(i))));
                int p = rainP == null ? 0 : rainP.optInt(i, 0);
                col.addView(text(11, 500, p > 0 ? RAIN : 0x66FFFFFF, p + "%"));
                col.addView(text(11, 400, DIM, wind == null ? "" : Math.round(wind.optDouble(i, 0)) + " km/h"));
                hours.addView(col, new LinearLayout.LayoutParams(dp(HOUR_DP), -2));
            }
            return true;
        } catch (Exception e) { return false; }
    }

    private boolean renderDays(JSONObject w) {
        days.removeAllViews();
        try {
            JSONObject d = w.getJSONObject("daily");
            JSONArray t = d.getJSONArray("time"), code = d.getJSONArray("weather_code");
            JSONArray max = d.getJSONArray("temperature_2m_max"), min = d.getJSONArray("temperature_2m_min");
            JSONArray rainP = d.optJSONArray("precipitation_probability_max");
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            SimpleDateFormat out = new SimpleDateFormat("EEEE", PL);
            String today = in.format(new Date());
            for (int i = 0; i < Math.min(7, t.length()); i++) {
                LinearLayout col = column();
                String name = t.getString(i).equals(today) ? "Dziś" : out.format(in.parse(t.getString(i)));
                // EN: One short line per day: name, icon, max / min, rain chance if any.
                // PL: Jedna krótka linia na dzień: nazwa, ikona, max / min, szansa deszczu, jeśli jest.
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER);
                String label = name.equals("Dziś") ? name
                        : name.substring(0, 1).toUpperCase(PL) + name.substring(1, Math.min(3, name.length())) + ".";
                row.addView(text(12, 600, 0xE6FFFFFF, label));
                ImageView ic = icon(18);
                ((LinearLayout.LayoutParams) ic.getLayoutParams()).setMargins(dp(6), 0, dp(6), 0);
                ic.setImageResource(WeatherView.iconRes(code.getInt(i), true));
                row.addView(ic);
                row.addView(text(12, 500, 0xFFFFFFFF,
                        WeatherView.deg(max.getDouble(i)) + " / " + WeatherView.deg(min.getDouble(i))));
                int p = rainP == null ? 0 : rainP.optInt(i, 0);
                if (p >= 20) {
                    TextView r = text(11, 500, RAIN, p + "%");
                    r.setPadding(dp(6), 0, 0, 0);
                    row.addView(r);
                }
                days.addView(row, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            return true;
        } catch (Exception e) { return false; }
    }

    /** EN: One hour or day; every line centred. PL: Jedna godzina lub dzień; każda linia wyśrodkowana. */
    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this) {
            @Override public void addView(View child) {
                if (child instanceof TextView) ((TextView) child).setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        child instanceof TextView ? -1 : child.getLayoutParams().width,
                        child instanceof TextView ? -2 : child.getLayoutParams().height);
                lp.gravity = Gravity.CENTER_HORIZONTAL;
                lp.topMargin = dp(3);
                super.addView(child, lp);
            }
        };
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    /** EN: Move the text by up to 30 dp. PL: Przesuwa napisy o najwyżej 30 dp. */
    private void shift() {
        float x = random.nextInt(dp(30)), y = -random.nextInt(dp(16));
        info.animate().translationX(x).translationY(y).setDuration(2000).start();
        days.animate().translationX(x / 2 - dp(8)).translationY(-y / 2).setDuration(2000).start();
        caption.animate().translationX(-x / 2).translationY(-y / 2).setDuration(2000).start();
        main.postDelayed(shift, SHIFT_MS);
    }

    private View separator() {
        View v = new View(this);
        v.setBackgroundColor(0x40FFFFFF);
        return v;
    }

    private LinearLayout.LayoutParams separatorParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(1), dp(80));
        p.leftMargin = dp(22);
        p.rightMargin = dp(18);
        return p;
    }

    private SharedPreferences prefs() { return getSharedPreferences("weather", MODE_PRIVATE); }

    private ImageView photoView() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    private ImageView icon(int sizeDp) {
        ImageView v = new ImageView(this);
        v.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private final java.util.Map<Integer, Typeface> fonts = new java.util.HashMap<>();

    private TextView text(float sp, int weight, int color) { return text(sp, weight, color, null); }

    private TextView text(float sp, int weight, int color, String value) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        Typeface f = fonts.get(weight);
        if (f == null) {
            f = new Typeface.Builder(getAssets(), "fonts/Roboto.ttf")
                    .setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
            if (f != null) fonts.put(weight, f);
        }
        if (f != null) t.setTypeface(f);
        t.setShadowLayer(dp(6), 0, dp(1), 0xB3000000);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        if (value != null) t.setText(value);
        return t;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
