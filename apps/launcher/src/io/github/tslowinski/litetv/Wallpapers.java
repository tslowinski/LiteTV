package io.github.tslowinski.litetv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * EN: Landmark photos for the home screen and the screensaver. A few ship inside the app; the rest
 *     are listed in assets/wallpapers/online.tsv and downloaded from Wikimedia Commons once, slowly
 *     and one at a time, into the app's own storage (about 250 KB each). After that they work
 *     offline. Entries are "asset:<path>" or "file:<path>".
 * PL: Zdjęcia zabytków dla ekranu głównego i wygaszacza. Kilka jest w aplikacji; reszta jest na
 *     liście assets/wallpapers/online.tsv i pobiera się z Wikimedia Commons raz, powoli, po jednym,
 *     do pamięci aplikacji (około 250 KB każde). Potem działają bez internetu. Wpisy to
 *     "asset:<ścieżka>" albo "file:<ścieżka>".
 */
final class Wallpapers {
    private static final String LIST = "wallpapers/online.tsv";      // kind, Commons file, place, author, license
    private static final String CREDITS = "wallpapers/credits.tsv";  // path, place, author, license
    private static java.util.Map<String, String> captions;
    private static final String AGENT = "LiteTV-Launcher/1.0 (https://github.com/tslowinski/LiteTV)";
    private static final int W = 1920, H = 1080;
    private static final long PAUSE_MS = 4000;          // between downloads, to be gentle with Commons
    private static final AtomicBoolean syncing = new AtomicBoolean();

    private Wallpapers() { }

    /** Bundled and downloaded photos for "day" or "night". */
    static String[] list(Context c, String set) {
        List<String> out = new ArrayList<>();
        try {
            String[] names = c.getAssets().list("wallpapers/" + set);
            if (names != null) for (String n : names) out.add("asset:wallpapers/" + set + "/" + n);
        } catch (java.io.IOException ignored) { }
        File[] files = dir(c, set).listFiles((d, n) -> n.endsWith(".jpg"));
        if (files != null) {
            java.util.Arrays.sort(files);
            for (File f : files) out.add("file:" + f.getAbsolutePath());
        }
        return out.toArray(new String[0]);
    }

    static Bitmap decode(Context c, String entry) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        try (InputStream in = entry.startsWith("file:")
                ? new java.io.FileInputStream(entry.substring(5))
                : c.getAssets().open(entry.substring(6))) {
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Exception e) { return null; }
    }

    /**
     * EN: "Place · author, license" for a photo, or "" if unknown. Shown on the screensaver, which
     *     also gives the credit the CC BY licences ask for.
     * PL: "Miejsce · autor, licencja" dla zdjęcia albo "", jeśli nieznane. Widoczne na wygaszaczu,
     *     co przy okazji daje podpis autora wymagany przez licencje CC BY.
     */
    static synchronized String caption(Context c, String entry) {
        if (captions == null) {
            captions = new java.util.HashMap<>();
            read(c, CREDITS, f -> { if (f.length >= 4) captions.put("asset:wallpapers/" + f[0], text(f[1], f[2], f[3])); });
            read(c, LIST, f -> { if (f.length >= 5) captions.put(name(f[1]), text(f[2], f[3], f[4])); });
        }
        String key = entry.startsWith("file:") ? new File(entry.substring(5)).getName() : entry;
        String v = captions.get(key);
        return v == null ? "" : v;
    }

    private static String text(String place, String author, String license) {
        return place + "  ·  fot. " + author + ", " + license;
    }

    private static void read(Context c, String asset, java.util.function.Consumer<String[]> row) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open(asset), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) if (!line.startsWith("#") && !line.isEmpty()) row.accept(line.split("\t"));
        } catch (java.io.IOException ignored) { }
    }

    /**
     * EN: Start the download in the background if photos are missing. Only on an unmetered network;
     *     stops at the first refusal and tries again next time.
     * PL: Uruchamia pobieranie w tle, jeśli brakuje zdjęć. Tylko w sieci bez limitu; przerywa przy
     *     pierwszej odmowie i próbuje następnym razem.
     */
    static void sync(Context context) {
        Context c = context.getApplicationContext();
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        if (cm == null || cm.getActiveNetworkInfo() == null || !cm.getActiveNetworkInfo().isConnected()
                || cm.isActiveNetworkMetered()) return;
        if (!syncing.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try { run(c); } catch (Exception ignored) { } finally { syncing.set(false); }
        }, "wallpaper-sync");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void run(Context c) throws Exception {
        Set<String> wanted = new HashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open(LIST), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t");
                if (f.length < 2 || line.startsWith("#") || !(f[0].equals("day") || f[0].equals("night"))) continue;
                File out = new File(dir(c, f[0]), name(f[1]));
                wanted.add(out.getAbsolutePath());
                if (out.exists()) continue;
                if (!download(f[1], out)) return;
                Thread.sleep(PAUSE_MS);
            }
        }
        // EN: Drop photos that were taken off the list. PL: Usuwa zdjęcia zdjęte z listy.
        for (String set : new String[]{"day", "night"}) {
            File[] files = dir(c, set).listFiles();
            if (files != null) for (File f : files) if (!wanted.contains(f.getAbsolutePath())) f.delete();
        }
    }

    /** One photo: a 1920 px wide copy from Commons, cropped to 1920x1080 and saved as JPEG. */
    private static boolean download(String title, File out) {
        HttpURLConnection http = null;
        try {
            String url = "https://commons.wikimedia.org/wiki/Special:FilePath/"
                    + URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("+", "%20") + "?width=" + W;
            http = (HttpURLConnection) new URL(url).openConnection();
            http.setRequestProperty("User-Agent", AGENT);
            http.setConnectTimeout(15000);
            http.setReadTimeout(30000);
            if (http.getResponseCode() == 404) return true;      // gone from Commons: skip it
            if (http.getResponseCode() != 200) return false;     // 429 and the like: stop for now
            Bitmap src;
            try (InputStream in = http.getInputStream()) { src = BitmapFactory.decodeStream(in); }
            if (src == null) return true;
            Bitmap dst = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            float s = Math.max((float) W / src.getWidth(), (float) H / src.getHeight());
            int cw = Math.round(W / s), ch = Math.round(H / s);
            int x = (src.getWidth() - cw) / 2, y = (src.getHeight() - ch) / 2;
            new Canvas(dst).drawBitmap(src, new Rect(x, y, x + cw, y + ch), new Rect(0, 0, W, H),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            src.recycle();
            File tmp = new File(out.getPath() + ".part");
            try (FileOutputStream fo = new FileOutputStream(tmp)) { dst.compress(Bitmap.CompressFormat.JPEG, 85, fo); }
            dst.recycle();
            return tmp.renameTo(out);
        } catch (Exception e) {
            return false;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private static File dir(Context c, String set) {
        File d = new File(c.getFilesDir(), "wallpapers/" + set);
        d.mkdirs();
        return d;
    }

    /** Stable file name for a Commons title. */
    private static String name(String title) {
        return String.format("%08x.jpg", title.hashCode());
    }
}
