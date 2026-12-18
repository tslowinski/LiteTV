package io.github.tslowinski.litetv.pilot;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;

/**
 * Read-only view of {@link NotifyStore} for the home screen (io.github.tslowinski.litetv) only.
 * /items: _id, time, title, text, read (newest first).
 * /token: the POST secret, for adb shell only, so it can be copied to the PC.
 * call("home"): from the home screen's onResume, to close the app that was just left.
 * call("location", "lat,lon"): the home screen's weather place, for {@link RainWatch}.
 */
public class NotifyProvider extends ContentProvider {
    private static final int SHELL_UID = 2000;

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        int uid = Binder.getCallingUid();
        String path = uri.getPath();
        if ("/token".equals(path)) {
            if (uid != SHELL_UID) throw new SecurityException("token is for adb only");
            MatrixCursor c = new MatrixCursor(new String[]{"token"});
            c.addRow(new Object[]{NotifyStore.token(getContext())});
            return c;
        }
        if (!"/items".equals(path)) return null;
        if (uid != Process.myUid() && uid != homeUid()) throw new SecurityException("not allowed");
        MatrixCursor c = new MatrixCursor(new String[]{"_id", "time", "title", "text", "read"});
        for (NotifyStore.Item it : NotifyStore.list(getContext())) {
            c.addRow(new Object[]{it.id, it.time, it.title, it.text, it.read ? 1 : 0});
        }
        c.setNotificationUri(getContext().getContentResolver(), NotifyStore.ITEMS);
        return c;
    }

    /** call("home"): the home screen came to the front; LiteTV Pilot closes the app the user just left. */
    @Override
    public android.os.Bundle call(String method, String arg, android.os.Bundle extras) {
        if (!"home".equals(method) && !"location".equals(method)) return null;
        if (Binder.getCallingUid() != homeUid()) throw new SecurityException("not allowed");
        if ("location".equals(method)) RainWatch.setLocation(getContext(), arg);
        else SleepKeyService.homeShown();
        return null;
    }

    private int homeUid() {
        try { return getContext().getPackageManager().getPackageUid(StopActivity.CALLER, 0); }
        catch (PackageManager.NameNotFoundException e) { return -1; }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
