package io.github.tslowinski.litetv.pilot;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * EN: Rain and snow alert for the bell and the ticker. Every 30 minutes, from 7:00 to 23:00, it fetches an
 *     8-hour forecast from Open-Meteo for the place the home screen reported, and posts "Deszcz od 15:00 · 70%"
 *     once per spell of wet weather. The same rule as the screensaver's alert in the launcher.
 * PL: Alert deszczu i śniegu dla dzwonka i tickera. Co 30 minut, od 7:00 do 23:00, pobiera z Open-Meteo prognozę
 *     na 8 godzin dla miejsca podanego przez ekran główny i wysyła „Deszcz od 15:00 · 70%” raz na każdy okres
 *     opadów. Ta sama reguła co alert wygaszacza w launcherze.
 */
final class RainWatch {
    static final String TITLE = "Pogoda";
    private static final long CHECK_MIN = 30;
    private static final int ALERT_HOURS = 6;
    private static final int QUIET_FROM = 23, QUIET_TO = 7;

    private final Context ctx;
    private final NotifyServer.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ScheduledExecutorService timer;

    RainWatch(Context ctx, NotifyServer.Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (timer != null) return;
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "rain-watch");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        timer.scheduleWithFixedDelay(this::check, 1, CHECK_MIN, TimeUnit.MINUTES);
    }

    void stop() {
        if (timer != null) timer.shutdownNow();
        timer = null;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("rain", Context.MODE_PRIVATE);
    }

    /** EN: From the home screen (NotifyProvider.call "location"). PL: Od ekranu głównego (NotifyProvider.call „location”). */
    static void setLocation(Context c, String arg) {
        if (arg == null) return;
        String[] p = arg.split(",");
        if (p.length != 2) return;
        try {
            double lat = Double.parseDouble(p[0]), lon = Double.parseDouble(p[1]);
            if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return;
            prefs(c).edit().putString("lat", String.valueOf(lat)).putString("lon", String.valueOf(lon)).apply();
        } catch (NumberFormatException ignored) { }
    }

    private void check() {
        try {
            SharedPreferences p = prefs(ctx);
            String lat = p.getString("lat", null), lon = p.getString("lon", null);
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            if (lat == null || hour >= QUIET_FROM || hour < QUIET_TO) return;
            JSONObject w = get("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                    + "&current=weather_code&hourly=weather_code,precipitation_probability,precipitation"
                    + "&forecast_hours=8&timezone=auto");
            int nowCode = w.getJSONObject("current").getInt("weather_code");
            String alert = alert(w, nowCode, new Date());
            boolean notified = p.getBoolean("notified", false);
            if (alert == null) {
                // EN: Dry and nothing coming: the next spell gets its own alert. PL: Sucho i nic nie nadchodzi: kolejne opady dostaną własny alert.
                if (!wet(nowCode) && notified) p.edit().putBoolean("notified", false).apply();
                return;
            }
            if (notified) return;
            p.edit().putBoolean("notified", true).apply();
            NotifyStore.add(ctx, TITLE, alert);
            main.post(() -> listener.onNotify(TITLE, alert));
        } catch (Exception ignored) {
            // EN: No network or a bad answer: try again at the next check. PL: Brak sieci lub zła odpowiedź: kolejna próba przy następnym sprawdzeniu.
        }
    }

    /**
     * EN: "Deszcz od 15:00 · 70%" when rain or snow starts within ALERT_HOURS while it is dry now, else null.
     * PL: „Deszcz od 15:00 · 70%”, gdy deszcz lub śnieg zacznie się w ciągu ALERT_HOURS, a teraz jest sucho; inaczej null.
     */
    static String alert(JSONObject w, int nowCode, Date now) {
        if (wet(nowCode)) return null;
        try {
            JSONObject h = w.getJSONObject("hourly");
            JSONArray t = h.getJSONArray("time"), code = h.getJSONArray("weather_code");
            JSONArray rainP = h.optJSONArray("precipitation_probability"), rain = h.optJSONArray("precipitation");
            String nowKey = new SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(now);
            int start = -1;
            for (int i = 0; i < t.length(); i++) if (t.getString(i).compareTo(nowKey) >= 0) { start = i; break; }
            if (start < 0) return null;
            int end = Math.min(t.length(), start + ALERT_HOURS + 1);
            for (int i = start; i < end; i++) {
                int c = code.getInt(i), p = rainP == null ? 0 : rainP.optInt(i, 0);
                if (!wetHour(c, rainP == null ? -1 : p, rain == null ? 0 : rain.optDouble(i, 0))) continue;
                String what = snow(c) ? "Śnieg" : "Deszcz";
                String when = i == start ? " w ciągu godziny" : " od " + t.getString(i).substring(11, 16);
                return what + when + (p > 0 ? "  ·  " + p + "%" : "");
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

    private static JSONObject get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        try (InputStream in = c.getInputStream()) {
            if (c.getResponseCode() != 200) throw new IllegalStateException("HTTP " + c.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0 && out.size() < 256 * 1024; ) out.write(b, 0, n);
            return new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
        } finally {
            c.disconnect();
        }
    }
}
