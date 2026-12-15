package com.ds.pinbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Debug-only: collects device info, package versions and logs into a zip in Download. */
public final class LogExporter {
    private static final String[] PKGS = new String[] {
        "com.ds.pinbridge",
        "com.android.launcher",
        "com.android.systemui",
        "com.astraflow.tool",
        "com.astraflow.Chizuru",
        "com.astraflow.lyrics",
        "com.oplus.gleanerservice",
        "com.oplus.systemui.plugins"
    };

    private LogExporter() {}

    public static String export(Context ctx) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(new Date());
        String zipName = "PinBridge-log-" + ts + ".zip";
        File cacheZip = new File(ctx.getCacheDir(), zipName);

        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(cacheZip));
        try {
            put(zos, "device_info.txt", deviceInfo(ctx));
            put(zos, "packages.txt", packagesInfo(ctx));
            put(zos, "hook_status.txt", hookStatus(ctx));
            put(zos, "pinbridge.log", LogFile.readTail(ctx, "pinbridge.log", 300000));
            put(zos, "pinbridge.log.1", LogFile.readTail(ctx, "pinbridge.log.1", 150000));
            put(zos, "module.log", LogFile.readTail(ctx, "module.log", 200000));
            put(zos, "lspd_pin_hook.log", readLspdHookLog());
        } finally {
            zos.close();
        }

        String target = "/storage/emulated/0/" + android.os.Environment.DIRECTORY_DOWNLOADS + "/" + zipName;

        // 1) MediaStore Downloads (no root / no storage permission required)
        String ms = writeViaMediaStore(ctx, cacheZip, zipName);
        if (ms != null) {
            try { cacheZip.delete(); } catch (Throwable ignored) {}
            return ms;
        }

        // 2) copy with su (KernelSU)
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-c",
                "mkdir -p " + shQuote("/storage/emulated/0/" + android.os.Environment.DIRECTORY_DOWNLOADS)
                    + " && cp " + shQuote(cacheZip.getAbsolutePath()) + " " + shQuote(target)
                    + " && chmod 644 " + shQuote(target)});
            boolean done = false;
            try { done = p.waitFor(8, java.util.concurrent.TimeUnit.SECONDS); } catch (Throwable ignored) {}
            if (!done) { try { p.destroy(); } catch (Throwable ignored) {} throw new RuntimeException("su timeout"); }
            int rc = p.exitValue();
            if (rc != 0) throw new RuntimeException("su rc=" + rc);
            try { cacheZip.delete(); } catch (Throwable ignored) {}
            return target;
        } catch (Throwable t) {
            // 3) app external files dir fallback
            File dir = ctx.getExternalFilesDir(null);
            if (dir != null) {
                File fallback = new File(dir, zipName);
                if (copyFile(cacheZip, fallback)) {
                    try { cacheZip.delete(); } catch (Throwable ignored) {}
                    return fallback.getAbsolutePath();
                }
            }
            throw t;
        }
    }

    private static String writeViaMediaStore(Context ctx, File cacheZip, String zipName) {
        try {
            if (Build.VERSION.SDK_INT < 29) return null;
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, zipName);
            cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/zip");
            cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,
                android.os.Environment.DIRECTORY_DOWNLOADS);
            android.net.Uri uri = ctx.getContentResolver().insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            java.io.OutputStream os = ctx.getContentResolver().openOutputStream(uri);
            if (os == null) return null;
            FileInputStream in = new FileInputStream(cacheZip);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            in.close();
            os.close();
            return "/storage/emulated/0/" + android.os.Environment.DIRECTORY_DOWNLOADS + "/" + zipName;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String shQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static void put(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write((content == null ? "" : content).getBytes("UTF-8"));
        zos.closeEntry();
    }

    private static String deviceInfo(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("manufacturer=").append(Build.MANUFACTURER).append("\n");
        sb.append("brand=").append(Build.BRAND).append("\n");
        sb.append("model=").append(Build.MODEL).append("\n");
        sb.append("device=").append(Build.DEVICE).append("\n");
        sb.append("android=").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("fingerprint=").append(Build.FINGERPRINT).append("\n");
        sb.append("display=").append(Build.DISPLAY).append("\n");
        sb.append("build_id=").append(Build.ID).append("\n");
        sb.append("time=").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date())).append("\n");
        sb.append("pinbridge_version=").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n");
        sb.append("pinbridge_debug=").append(BuildConfig.DEBUG).append("\n");
        sb.append("uptime_ms=").append(android.os.SystemClock.elapsedRealtime()).append("\n");
        return sb.toString();
    }

    private static String packagesInfo(Context ctx) {
        StringBuilder sb = new StringBuilder();
        PackageManager pm = ctx.getPackageManager();
        for (String pkg : PKGS) {
            sb.append("## ").append(pkg).append("\n");
            try {
                PackageInfo pi = pm.getPackageInfo(pkg, 0);
                ApplicationInfo ai = pi.applicationInfo;
                sb.append("  versionName=").append(pi.versionName).append("\n");
                sb.append("  versionCode=").append(pi.getLongVersionCode()).append("\n");
                sb.append("  label=").append(ai == null ? "?" : pm.getApplicationLabel(ai)).append("\n");
                sb.append("  installed=").append(ai != null).append("\n");
            } catch (Throwable t) {
                sb.append("  not installed (").append(t).append(")\n");
            }
        }
        return sb.toString();
    }

    private static String hookStatus(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("hook_status", 0);
        StringBuilder sb = new StringBuilder();
        sb.append("hook_ok=").append(sp.getBoolean("hook_ok", false)).append("\n");
        sb.append("hook_time=").append(sp.getLong("hook_time", 0)).append("\n");
        sb.append("hook_pid=").append(sp.getInt("hook_pid", -1)).append("\n");
        sb.append("hook_detail=").append(sp.getString("hook_detail", "")).append("\n");
        return sb.toString();
    }

    private static String readLspdHookLog() {
        StringBuilder sb = new StringBuilder();
        try {
            String out = runCmdWithTimeout(new String[]{"/system/bin/su", "-c",
                "for f in $(ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -1); do "
                    + "grep -aE 'PinHook|PinBridge' $f | tail -n 400; done"}, 6000L);
            sb.append(out);
        } catch (Throwable t) {
            sb.append("(cannot read lspd log: ").append(t).append(")\n");
        }
        if (sb.length() == 0) sb.append("(lspd log has no PinHook/PinBridge entries or root not granted)\n");
        return sb.toString();
    }

    private static String runCmdWithTimeout(final String[] cmd, long timeoutMs) throws Exception {
        final Process p = Runtime.getRuntime().exec(cmd);
        final StringBuffer out = new StringBuffer();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    InputStream is = p.getInputStream();
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) out.append(line).append("\n");
                    br.close();
                } catch (Throwable ignored) {}
            }
        });
        t.start();
        t.join(timeoutMs);
        if (t.isAlive()) {
            try { p.destroy(); } catch (Throwable ignored) {}
            return out.toString() + "(timeout: root permission not granted?)\n";
        }
        try { p.waitFor(); } catch (Throwable ignored) {}
        return out.toString();
    }

    private static boolean copyFile(File src, File dst) {
        try {
            dst.getParentFile().mkdirs();
            FileInputStream in = new FileInputStream(src);
            FileOutputStream out = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
