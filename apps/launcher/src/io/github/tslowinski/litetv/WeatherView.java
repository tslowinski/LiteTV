package io.github.tslowinski.litetv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Weather next to the clock: now, plus day/night temperatures for the next three days.
 * Data from Open-Meteo (no account or key). The town comes from config.xml and is looked up once;
 * only its coordinates are sent. The last answer is kept so the block shows straight away.
 */
final class WeatherView extends LinearLayout {
    interface Texts { TextView make(float sp, int weight, int color); }

    private static final long REFRESH_MS = 30 * 60 * 1000;
    private final Texts texts;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String city;
    private final ImageView nowIcon;
    private final TextView nowTemp, nowText;
    private final LinearLayout days;
    private long fetchedAt;
    private boolean fetching;

    WeatherView(Context c, Texts texts) {
        super(c);
        this.texts = texts;
        prefs = c.getSharedPreferences("weather", Context.MODE_PRIVATE);
        // A city set on the TV (Ustawienia > Miasto pogody) wins over the built-in default.
        city = prefs.getString("city_manual", c.getString(R.string.weather_city)).trim();
        setOrientation(HORIZONTAL);

        // Now: same three lines as the clock block (label, big number, small caption) so they line up.
        LinearLayout now = new LinearLayout(c);
        now.setOrientation(VERTICAL);
        TextView label = texts.make(10, 500, 0xB3FFFFFF);
        label.setText("TERAZ");
        label.setLetterSpacing(0.25f);
        label.setSingleLine(true);
        label.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        now.addView(label, new LayoutParams(-2, -2));
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        nowIcon = new ImageView(c);
        nowIcon.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        top.addView(nowIcon, new LayoutParams(dp(52), dp(52)));
        nowTemp = texts.make(54, 100, 0xFFFFFFFF);
        nowTemp.setIncludeFontPadding(false);
        nowTemp.setSingleLine(true);
        nowTemp.setPadding(0, 0, dp(10), 0);   // the light degree sign draws past its advance
        LayoutParams tp = new LayoutParams(-2, -2);
        tp.leftMargin = dp(10);
        top.addView(nowTemp, tp);
        LayoutParams topLp = new LayoutParams(-2, -2);
        topLp.topMargin = dp(2);
        topLp.bottomMargin = dp(2);
        now.addView(top, topLp);
        nowText = texts.make(10, 500, 0x99FFFFFF);
        nowText.setSingleLine(true);
        nowText.setLetterSpacing(0.22f);
        nowText.setPadding(0, 0, dp(16), 0);
        now.addView(nowText, new LayoutParams(-2, -2));
        LayoutParams nowLp = new LayoutParams(-2, -1);
        nowLp.leftMargin = dp(16);   // sits nearer the divider than the clock
        addView(now, nowLp);

        View divider = new View(c);
        divider.setBackgroundColor(0x40FFFFFF);
        LayoutParams vp = new LayoutParams(dp(1), -1);
        vp.leftMargin = dp(2);   // the temperature already carries 10 dp of padding for its degree sign
        vp.rightMargin = dp(8);
        vp.topMargin = dp(4);
        vp.bottomMargin = dp(4);
        addView(divider, vp);

        // Next three days, one column each: name level with "TERAZ", temperatures level with the caption.
        days = new LinearLayout(c);
        addView(days, new LayoutParams(0, -1, 1f));

        for (TextView t : new TextView[]{nowTemp, nowText}) t.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        setVisibility(city.isEmpty() ? GONE : VISIBLE);
        String cached = prefs.getString("json", null);
        if (cached != null) { try { render(new JSONObject(cached)); } catch (Exception ignored) { } }
    }

    String city() { return city; }

    /**
     * Looks the name up (Open-Meteo geocoding, Poland first, then anywhere) and, when found, makes it
     * the weather city and fetches its forecast. done gets the found place name, or null.
     */
    void setCity(String name, java.util.function.Consumer<String> done) {
        String q = name.trim();
        if (q.isEmpty()) { done.accept(null); return; }
        new Thread(() -> {
            String found = null;
            try {
                JSONObject g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&country_code=PL&name="
                        + URLEncoder.encode(q, "UTF-8"));
                if (!g.has("results")) g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&name="
                        + URLEncoder.encode(q, "UTF-8"));
                if (g.has("results")) {
                    JSONObject r = g.getJSONArray("results").getJSONObject(0);
                    found = r.getString("name");
                    prefs.edit().putString("city_manual", found).putString("city", found)
                            .putString("lat", String.valueOf(r.getDouble("latitude")))
                            .putString("lon", String.valueOf(r.getDouble("longitude")))
                            .putLong("at", 0).apply();
                }
            } catch (Exception ignored) { }
            final String f = found;
            main.post(() -> {
                if (f != null) { city = f; fetchedAt = 0; setVisibility(VISIBLE); refreshIfStale(); }
                done.accept(f);
            });
        }, "weather-city").start();
    }

    /** Call from onResume: refreshes when the data is older than half an hour. */
    void refreshIfStale() {
        if (city.isEmpty() || fetching) return;
        long saved = prefs.getLong("at", 0);
        if (System.currentTimeMillis() - Math.max(saved, fetchedAt) < REFRESH_MS) return;
        fetching = true;
        new Thread(() -> {
            try {
                String lat = prefs.getString("lat", null), lon = prefs.getString("lon", null);
                if (lat == null || !city.equals(prefs.getString("city", ""))) {
                    JSONObject g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&country_code=PL&name="
                            + URLEncoder.encode(city, "UTF-8"));
                    JSONObject r = g.getJSONArray("results").getJSONObject(0);
                    lat = String.valueOf(r.getDouble("latitude"));
                    lon = String.valueOf(r.getDouble("longitude"));
                    prefs.edit().putString("lat", lat).putString("lon", lon).putString("city", city).apply();
                }
                JSONObject w = fetchForecast(lat, lon);
                prefs.edit().putString("json", w.toString()).putLong("at", System.currentTimeMillis()).apply();
                main.post(() -> { fetchedAt = System.currentTimeMillis(); render(w); });
            } catch (Exception e) {
                fetchedAt = System.currentTimeMillis() - REFRESH_MS + 5 * 60 * 1000;   // retry in 5 minutes
            } finally {
                fetching = false;
            }
        }, "weather").start();
    }

    private void render(JSONObject w) {
        try {
            JSONObject cur = w.getJSONObject("current");
            int code = cur.getInt("weather_code");
            boolean day = cur.optInt("is_day", 1) == 1;
            nowIcon.setImageDrawable(icon(code, day));
            nowTemp.setText(deg(cur.getDouble("temperature_2m")));
            nowText.setText(describe(code));

            JSONObject d = w.getJSONObject("daily");
            JSONArray time = d.getJSONArray("time"), codes = d.getJSONArray("weather_code");
            JSONArray max = d.getJSONArray("temperature_2m_max"), min = d.getJSONArray("temperature_2m_min");
            days.removeAllViews();
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            SimpleDateFormat out = new SimpleDateFormat("EEE", new Locale("pl", "PL"));
            for (int i = 1; i < Math.min(4, time.length()); i++) {
                Date date = in.parse(time.getString(i));
                String name = out.format(date).replace(".", "");
                name = name.substring(0, 1).toUpperCase(new Locale("pl", "PL")) + name.substring(1);
                LinearLayout col = new LinearLayout(getContext());
                col.setOrientation(VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                TextView n = texts.make(10, 500, 0xB3FFFFFF);
                n.setText(name.toUpperCase(new Locale("pl", "PL")));
                n.setLetterSpacing(0.2f);
                n.setSingleLine(true);
                col.addView(n, new LayoutParams(-2, -2));
                ImageView ic = new ImageView(getContext());
                ic.setImageDrawable(icon(codes.getInt(i), true));
                ic.setImageTintList(ColorStateList.valueOf(0xE6FFFFFF));
                LayoutParams icp = new LayoutParams(dp(60), dp(60), 1f);   // takes the free height between name and temperatures
                col.addView(ic, icp);
                LinearLayout temps = new LinearLayout(getContext());
                temps.setGravity(Gravity.BOTTOM);
                TextView hi = texts.make(14, 500, 0xFFFFFFFF);
                hi.setText(deg(max.getDouble(i)));
                temps.addView(hi, new LayoutParams(-2, -2));
                TextView lo = texts.make(11, 400, 0x80FFFFFF);
                lo.setText(deg(min.getDouble(i)));
                LayoutParams lop = new LayoutParams(-2, -2);
                lop.leftMargin = dp(6);
                temps.addView(lo, lop);
                LayoutParams tlp = new LayoutParams(-2, -2);
                tlp.topMargin = dp(2);
                col.addView(temps, tlp);   // directly under the icon, bottom level with the caption
                for (TextView t : new TextView[]{n, hi, lo}) t.setShadowLayer(dp(8), 0, dp(1), 0xB3000000);
                days.addView(col, new LayoutParams(0, -1, 1f));
            }
        } catch (Exception ignored) { }
    }

    /**
     * True between today's sunset and sunrise, from the last forecast; without one, 18:00-07:00.
     * Used to pick night or day wallpapers.
     */
    boolean isNight() { return isNight(prefs); }

    /** Same, from the "weather" preferences; also used by the screensaver. */
    static boolean isNight(SharedPreferences prefs) {
        long now = System.currentTimeMillis();
        try {
            JSONObject d = new JSONObject(prefs.getString("json", "")).getJSONObject("daily");
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(now));
            JSONArray time = d.getJSONArray("time");
            for (int i = 0; i < time.length(); i++) {
                if (!today.equals(time.getString(i))) continue;
                long rise = f.parse(d.getJSONArray("sunrise").getString(i)).getTime();
                long set = f.parse(d.getJSONArray("sunset").getString(i)).getTime();
                return now < rise || now >= set;
            }
        } catch (Exception ignored) { }
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h < 7 || h >= 18;
    }

    static String deg(double t) {
        long r = Math.round(t);
        return (r < 0 ? "−" + (-r) : String.valueOf(r)) + "°";
    }

    private Drawable icon(int code, boolean day) {
        return getContext().getDrawable(iconRes(code, day)).mutate();
    }

    /** Material Symbols icon for an Open-Meteo weather code. */
    static int iconRes(int code, boolean day) {
        int res;
        if (code == 0) res = day ? R.drawable.w_sunny : R.drawable.w_clear_night;
        else if (code <= 2) res = day ? R.drawable.w_partly_cloudy_day : R.drawable.w_partly_cloudy_night;
        else if (code == 3) res = R.drawable.w_cloud;
        else if (code == 45 || code == 48) res = R.drawable.w_foggy;
        else if ((code >= 71 && code <= 77) || code == 85 || code == 86) res = R.drawable.w_weather_snowy;
        else if (code >= 95) res = R.drawable.w_thunderstorm;
        else res = R.drawable.w_rainy;
        return res;
    }

    static String describe(int code) {
        if (code == 0) return "Bezchmurnie";
        if (code == 1) return "Przeważnie pogodnie";
        if (code == 2) return "Częściowe zachmurzenie";
        if (code == 3) return "Pochmurno";
        if (code == 45 || code == 48) return "Mgła";
        if (code >= 51 && code <= 57) return "Mżawka";
        if (code >= 61 && code <= 67) return "Deszcz";
        if (code >= 71 && code <= 77) return "Śnieg";
        if (code >= 80 && code <= 82) return "Przelotny deszcz";
        if (code == 85 || code == 86) return "Przelotny śnieg";
        if (code >= 95) return "Burza";
        return "";
    }

    /**
     * EN: 7-day forecast with hourly detail (home screen uses days 1-3, the screensaver the rest).
     * PL: Prognoza na 7 dni ze szczegółami godzinowymi (ekran główny używa dni 1-3, wygaszacz reszty).
     */
    static JSONObject fetchForecast(String lat, String lon) throws Exception {
        return get("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                + "&current=temperature_2m,apparent_temperature,weather_code,is_day,wind_speed_10m,relative_humidity_2m"
                + "&hourly=temperature_2m,weather_code,is_day,precipitation_probability,precipitation,wind_speed_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,"
                + "precipitation_sum,precipitation_probability_max,wind_speed_10m_max"
                + "&wind_speed_unit=kmh&timezone=auto&forecast_days=7");
    }

    private static JSONObject get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return new JSONObject(b.toString("UTF-8"));
        } finally {
            c.disconnect();
        }
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
