package io.github.tslowinski.litetv.pilot

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Last 50 notifications, newest first, kept in prefs "notify" as a JSON array. */
internal object NotifyStore {
    @JvmField
    val ITEMS: Uri = Uri.parse("content://io.github.tslowinski.litetv.pilot.notify/items")
    private const val MAX = 50

    class Item {
        var id = 0L
        var time = 0L
        var title = ""
        var text = ""
        var read = false
    }

    private fun prefs(c: Context): SharedPreferences =
            c.getSharedPreferences("notify", Context.MODE_PRIVATE)

    /** Secret for POST /notify, created on first use. */
    @Synchronized
    fun token(c: Context): String {
        var t = prefs(c).getString("token", null)
        if (t == null) {
            val b = ByteArray(16)
            SecureRandom().nextBytes(b)
            val sb = StringBuilder()
            for (x in b) sb.append(String.format("%02x", x))
            t = sb.toString()
            prefs(c).edit().putString("token", t).commit()
        }
        return t
    }

    @Synchronized
    fun add(c: Context, title: String?, text: String?): Long {
        val old = array(c)
        val out = JSONArray()
        val id = prefs(c).getLong("next", 1)
        try {
            out.put(JSONObject().put("id", id).put("time", System.currentTimeMillis())
                    .put("title", title).put("text", text).put("read", false))
            var i = 0
            while (i < old.length() && out.length() < MAX) { out.put(old.get(i)); i++ }
        } catch (e: JSONException) { throw IllegalStateException(e) }
        prefs(c).edit().putString("items", out.toString()).putLong("next", id + 1).commit()
        changed(c)
        return id
    }

    @Synchronized
    fun list(c: Context): List<Item> {
        val a = array(c)
        val r = ArrayList<Item>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val it = Item()
            it.id = o.optLong("id")
            it.time = o.optLong("time")
            it.title = o.optString("title")
            it.text = o.optString("text")
            it.read = o.optBoolean("read")
            r.add(it)
        }
        return r
    }

    @Synchronized
    fun unread(c: Context): Int = list(c).count { !it.read }

    @Synchronized
    fun markAllRead(c: Context) {
        val a = array(c)
        var any = false
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i)
            if (o != null && !o.optBoolean("read")) {
                try { o.put("read", true) } catch (ignored: JSONException) { }
                any = true
            }
        }
        if (!any) return
        prefs(c).edit().putString("items", a.toString()).commit()
        changed(c)
    }

    @Synchronized
    fun clear(c: Context) {
        prefs(c).edit().remove("items").commit()
        changed(c)
    }

    private fun array(c: Context): JSONArray =
            try { JSONArray(prefs(c).getString("items", "[]")) }
            catch (e: JSONException) { JSONArray() }

    private fun changed(c: Context) {
        c.contentResolver.notifyChange(ITEMS, null)
    }
}
