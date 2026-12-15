package com.ds.pinbridge;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Simple rolling log file writer used by both PinBridge and the launcher hook. */
public final class LogFile {
    private static final long MAX_BYTES = 512 * 1024;
    private static final SimpleDateFormat FMT =
        new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault());

    private LogFile() {}

    public static File fileFor(Context ctx, String name) {
        File dir = new File(ctx.getFilesDir(), "logs");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, name);
    }

    public static synchronized void append(Context ctx, String name, String msg) {
        if (ctx == null || msg == null) return;
        try {
            File f = fileFor(ctx, name);
            if (f.exists() && f.length() > MAX_BYTES) {
                File old = new File(f.getParentFile(), name + ".1");
                if (old.exists()) old.delete();
                f.renameTo(old);
            }
            String line = FMT.format(new Date()) + " [" + android.os.Process.myPid() + "] " + msg + "\n";
            FileOutputStream out = new FileOutputStream(f, true);
            out.write(line.getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {}
    }

    public static String readTail(Context ctx, String name, int maxBytes) {
        try {
            File f = fileFor(ctx, name);
            if (!f.exists()) return "(no log file: " + name + ")";
            long len = f.length();
            long start = Math.max(0, len - maxBytes);
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            raf.seek(start);
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            raf.close();
            return new String(buf, "UTF-8");
        } catch (Throwable t) {
            return "(read error: " + t + ")";
        }
    }
}
