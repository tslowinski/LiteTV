package io.github.tslowinski.litetv.pilot

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/**
 * Read-only view of [NotifyStore] for the home screen (io.github.tslowinski.litetv) only.
 * /items: _id, time, title, text, read (newest first).
 * /token: the POST secret, for adb shell only, so it can be copied to the PC.
 * call("home"): from the home screen's onResume, to close the app that was just left.
 * call("location", "lat,lon"): the home screen's weather place, for [RainWatch].
 */
class NotifyProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor? {
        val uid = Binder.getCallingUid()
        val path = uri.path
        val ctx = context!!
        if ("/token" == path) {
            if (uid != SHELL_UID) throw SecurityException("token is for adb only")
            val c = MatrixCursor(arrayOf("token"))
            c.addRow(arrayOf<Any?>(NotifyStore.token(ctx)))
            return c
        }
        if ("/items" != path) return null
        if (uid != Process.myUid() && uid != homeUid()) throw SecurityException("not allowed")
        val c = MatrixCursor(arrayOf("_id", "time", "title", "text", "read"))
        for (it in NotifyStore.list(ctx)) {
            c.addRow(arrayOf<Any?>(it.id, it.time, it.title, it.text, if (it.read) 1 else 0))
        }
        c.setNotificationUri(ctx.contentResolver, NotifyStore.ITEMS)
        return c
    }

    /** call("home"): the home screen came to the front; LiteTV Pilot closes the app the user just left. */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if ("home" != method && "location" != method) return null
        if (Binder.getCallingUid() != homeUid()) throw SecurityException("not allowed")
        if ("location" == method) RainWatch.setLocation(context!!, arg)
        else SleepKeyService.homeShown()
        return null
    }

    private fun homeUid(): Int =
            try { context!!.packageManager.getPackageUid(StopActivity.CALLER, 0) }
            catch (e: PackageManager.NameNotFoundException) { -1 }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()

    private companion object {
        const val SHELL_UID = 2000
    }
}
