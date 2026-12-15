package com.ds.pinbridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

public class PinProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Log.i("PinBridge", "provider call " + method + " arg=" + arg);
        Bundle r = new Bundle();
        try {
            if ("export".equals(method)) {
                if (BuildConfig.DEBUG) {
                    try { r.putString("path", LogExporter.export(getContext())); }
                    catch (Throwable t) { r.putString("path", "error: " + t); }
                } else {
                    r.putString("path", "debug build only");
                }
                r.putBoolean("ok", true);
                return r;
            }
            if ("log".equals(method)) {
                String msg = extras == null ? null : extras.getString("msg");
                PinManager.setLogContext(getContext());
                PinManager.log("hook: " + msg);
                r.putBoolean("ok", true);
                return r;
            }
            if ("state".equals(method)) {
                PinManager.setLogContext(getContext());
                PinManager.init(getContext());
                r.putInt("count", PinManager.activeCount());
                r.putInt("max", PinManager.getMaxPins(getContext()));
                r.putString("pinned", PinManager.pinnedPackagesCsv());
                r.putBoolean("ok", true);
                return r;
            }
            if ("debug_state".equals(method)) {
                PinManager.setLogContext(getContext());
                PinManager.init(getContext());
                r.putString("state", PinManager.debugState());
                r.putBoolean("ok", true);
                return r;
            }
            if ("hook_status".equals(method)) {
                SharedPreferences sp = getContext().getSharedPreferences("hook_status", 0);
                SharedPreferences.Editor ed = sp.edit();
                ed.putLong("hook_time", System.currentTimeMillis());
                ed.putInt("hook_pid", extras == null ? -1 : extras.getInt("pid", -1));
                ed.putString("hook_detail", extras == null ? "" : extras.getString("detail", ""));
                ed.putBoolean("hook_ok", extras != null && extras.getBoolean("ok", false));
                ed.apply();
                r.putBoolean("ok", true);
                return r;
            }
            String pkg = extras == null ? null : extras.getString("pkg");
            if (pkg == null && extras != null) pkg = extras.getString("packageName");
            int taskId = extras == null ? -1 : extras.getInt("taskId", -1);
            PinManager.setLogContext(getContext());
            PinManager.log("provider call " + method + " pkg=" + pkg + " taskId=" + taskId);
            if ("pin".equals(method)) {
                Object res = PinManager.pinSync(getContext(), pkg, taskId);
                r.putString("result", String.valueOf(res));
            } else if ("minimal".equals(method)) {
                Object res = PinManager.minimalSync(getContext(), pkg, taskId);
                r.putString("result", String.valueOf(res));
            } else {
                Object res = PinManager.unpinSync(getContext(), pkg, taskId);
                r.putString("result", String.valueOf(res));
            }
        } catch (Throwable t) { Log.e("PinBridge", "provider err", t); }
        r.putBoolean("ok", true);
        return r;
    }
}
