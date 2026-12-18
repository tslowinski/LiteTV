package io.github.tslowinski.litetv.pilot;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Last 50 notifications, newest first, kept in prefs "notify" as a JSON array. */
final class NotifyStore {
    static final Uri ITEMS = Uri.parse("content://io.github.tslowinski.litetv.pilot.notify/items");
    private static final int MAX = 50;

    static final class Item {
        long id, time;
        String title, text;
        boolean read;
    }

    private NotifyStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("notify", Context.MODE_PRIVATE);
    }

    /** Secret for POST /notify, created on first use. */
    static synchronized String token(Context c) {
        String t = prefs(c).getString("token", null);
        if (t == null) {
            byte[] b = new byte[16];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            t = sb.toString();
            prefs(c).edit().putString("token", t).commit();
        }
        return t;
    }

    static synchronized long add(Context c, String title, String text) {
        JSONArray old = array(c), out = new JSONArray();
        long id = prefs(c).getLong("next", 1);
        try {
            out.put(new JSONObject().put("id", id).put("time", System.currentTimeMillis())
                    .put("title", title).put("text", text).put("read", false));
            for (int i = 0; i < old.length() && out.length() < MAX; i++) out.put(old.get(i));
        } catch (JSONException e) { throw new IllegalStateException(e); }
        prefs(c).edit().putString("items", out.toString()).putLong("next", id + 1).commit();
        changed(c);
        return id;
    }

    static synchronized List<Item> list(Context c) {
        JSONArray a = array(c);
        List<Item> r = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Item it = new Item();
            it.id = o.optLong("id");
            it.time = o.optLong("time");
            it.title = o.optString("title");
            it.text = o.optString("text");
            it.read = o.optBoolean("read");
            r.add(it);
        }
        return r;
    }

    static synchronized int unread(Context c) {
        int n = 0;
        for (Item it : list(c)) if (!it.read) n++;
        return n;
    }

    static synchronized void markAllRead(Context c) {
        JSONArray a = array(c);
        boolean any = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !o.optBoolean("read")) {
                try { o.put("read", true); } catch (JSONException ignored) { }
                any = true;
            }
        }
        if (!any) return;
        prefs(c).edit().putString("items", a.toString()).commit();
        changed(c);
    }

    static synchronized void clear(Context c) {
        prefs(c).edit().remove("items").commit();
        changed(c);
    }

    private static JSONArray array(Context c) {
        try { return new JSONArray(prefs(c).getString("items", "[]")); }
        catch (JSONException e) { return new JSONArray(); }
    }

    private static void changed(Context c) {
        c.getContentResolver().notifyChange(ITEMS, null);
    }
}
