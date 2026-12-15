package com.ds.pinbridge;

import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.astraisland.sdk.BuiltinSymbol;
import com.astraisland.sdk.ButtonLayout;
import com.astraisland.sdk.Capsule;
import com.astraisland.sdk.CapsuleTail;
import com.astraisland.sdk.CapsuleTrailing;
import com.astraisland.sdk.CardTag;
import com.astraisland.sdk.CardValue;
import com.astraisland.sdk.DismissPolicy;
import com.astraisland.sdk.EndReason;
import com.astraisland.sdk.GenericCard;
import com.astraisland.sdk.IslandActivity;
import com.astraisland.sdk.IslandCallback;
import com.astraisland.sdk.IslandClient;
import com.astraisland.sdk.IslandImage;
import com.astraisland.sdk.IslandResult;
import com.astraisland.sdk.Priority;
import com.astraisland.sdk.TextButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PinManager {
    private static final String TAG = "PinBridge";
    private static final long SHRINK_DELAY_MS = 5000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();

    private static IslandClient client;

    private static Context logCtx;

    public static void setLogContext(Context ctx) { logCtx = ctx; }

    public static void log(String msg) {
        Log.i(TAG, msg);
        // release build: no log file in app data dir
        if (BuildConfig.DEBUG && logCtx != null) LogFile.append(logCtx, "pinbridge.log", msg);
    }

    public static void log(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        if (BuildConfig.DEBUG && logCtx != null) LogFile.append(logCtx, "pinbridge.log", msg + " " + t);
    }

    private static final Set<String> activeIds = Collections.synchronizedSet(new HashSet<String>());
    private static final Map<String, PinInfo> infos = new HashMap<String, PinInfo>();
    private static final Map<String, PendingIntent> openIntents = new HashMap<String, PendingIntent>();

    private static final class PinInfo {
        String pkg;
        int taskId;
        boolean minimal;
        long pinTime;
        volatile boolean hidden;
        PinInfo(String pkg, int taskId, boolean minimal) {
            this.pkg = pkg; this.taskId = taskId; this.minimal = minimal;
            this.pinTime = System.currentTimeMillis();
        }
    }

    public static final String PREF_SETTINGS = "settings";
    public static final String KEY_MAX_PINS = "max_pins";
    public static final int DEFAULT_MAX_PINS = 3;

    public static int getMaxPins(Context ctx) {
        try {
            int v = ctx.getSharedPreferences(PREF_SETTINGS, 0).getInt(KEY_MAX_PINS, DEFAULT_MAX_PINS);
            if (v < 1) v = 1;
            if (v > 20) v = 20;
            return v;
        } catch (Throwable t) { return DEFAULT_MAX_PINS; }
    }

    public static void setMaxPins(Context ctx, int v) {
        if (v < 1) v = 1;
        if (v > 20) v = 20;
        try {
            ctx.getSharedPreferences(PREF_SETTINGS, 0).edit().putInt(KEY_MAX_PINS, v).apply();
        } catch (Throwable ignored) {}
    }

    public static boolean hasUsageAccess(Context ctx) {
        try {
            AppOpsManager aom = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return false;
            int mode = aom.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    private PinManager() {}

    private static Set<String> loadActive(Context ctx) {
        try {
            Set<String> s = ctx.getSharedPreferences("pins", 0).getStringSet("ids", null);
            return s == null ? new HashSet<String>() : new HashSet<String>(s);
        } catch (Throwable t) { return new HashSet<String>(); }
    }

    private static void saveActive(Context ctx) {
        try {
            Set<String> copy;
            synchronized (activeIds) { copy = new HashSet<String>(activeIds); }
            ctx.getSharedPreferences("pins", 0).edit().putStringSet("ids", copy).apply();
        } catch (Throwable ignored) {}
    }

    private static void markActive(Context ctx, String id) {
        activeIds.add(id);
        saveActive(ctx);
    }

    public static synchronized void init(final Context ctx) {
        if (client != null) return;
        final Context app = ctx;
        appContext = ctx;
        logCtx = ctx;
        activeIds.addAll(loadActive(ctx));
        synchronized (infos) {
            for (String id : new ArrayList<String>(activeIds)) {
                String p = pkgOf(id);
                if (p != null) infos.put(id, new PinInfo(p, taskIdOf(id), true));
            }
        }
        client = new IslandClient(app);
        log("init sdk=" + IslandClient.SDK_VERSION + " proto=" + IslandClient.PROTOCOL_VERSION);
        client.setCallback(new IslandCallback() {
            @Override public void onStateChanged(IslandClient.State state) {
                log("state=" + state);
                synchronized (LOCK) { LOCK.notifyAll(); }
                if (state == IslandClient.State.READY) {
                    startFgMonitor();
                    try { pollForeground(); } catch (Throwable ignored) {}
                    restoreCapsules();
                }
            }
            @Override public void onAction(String activityId, String actionId) {
                log("onAction " + activityId + " " + actionId);
                if ("unpin".equals(actionId)) {
                    activeIds.remove(activityId);
                    saveActive(app);
                    synchronized (infos) { infos.remove(activityId); }
                    new Thread(new Runnable() {
                        @Override public void run() {
                            try { client.end(activityId, null); } catch (Throwable ignored) {}
                        }
                    }).start();
                } else if ("open".equals(actionId)) {
                    PendingIntent pi = null;
                    synchronized (openIntents) { pi = openIntents.get(activityId); }
                    if (pi != null) {
                        try { pi.send(); log("open via PendingIntent " + activityId); return; }
                        catch (Throwable t) { log("pi.send err " + t); }
                    }
                    final String pkg = pkgOf(activityId);
                    if (pkg != null) openApp(app, pkg);
                }
            }
            @Override public void onDismissed(final String activityId) {
                log("onDismissed " + activityId);
                if (activeIds.contains(activityId) && !isHidden(activityId)) {
                    MAIN.postDelayed(new Runnable() {
                        @Override public void run() { reShow(activityId); }
                    }, 1500L);
                }
            }
            @Override public void onEnded(String activityId, EndReason reason) {
                log("onEnded " + activityId + " " + reason);
                if (reason == EndReason.EXPIRED && activeIds.contains(activityId) && !isHidden(activityId)) {
                    MAIN.postDelayed(new Runnable() {
                        @Override public void run() { reShow(activityId); }
                    }, 1000L);
                }
            }
        });
        log("init ctx=" + ctx.getPackageName() + " appCtx=" + app.getApplicationContext().getPackageName()
            + " hostInstalled=" + client.isHostInstalled() + " sdk=" + IslandClient.SDK_VERSION);
        client.connect();
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                log("state after 2s=" + client.getState() + " ready=" + client.isReady());
            }
        }, 2000L);
    }

    private static boolean waitReady(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (LOCK) {
            while (client != null && !client.isReady()) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                try { LOCK.wait(Math.min(left, 250L)); } catch (InterruptedException ignored) {}
            }
        }
        return client != null && client.isReady();
    }

    private static String idOf(String pkg, int taskId) {
        return "pin-" + (pkg == null ? "unknown" : pkg) + "-" + taskId;
    }

    private static String pkgOf(String activityId) {
        if (activityId == null || !activityId.startsWith("pin-")) return null;
        int last = activityId.lastIndexOf('-');
        if (last <= 4) return null;
        return activityId.substring(4, last);
    }

    private static int taskIdOf(String activityId) {
        try { return Integer.parseInt(activityId.substring(activityId.lastIndexOf('-') + 1)); }
        catch (Throwable t) { return -1; }
    }

    public static IslandResult pinSync(Context ctx, String pkg, int taskId) {
        init(ctx);
        if (pkg == null || pkg.isEmpty()) return null;
        waitReady(4000L);
        final String id = idOf(pkg, taskId);
        if (activeIds.contains(id)) {
            log("pin duplicate ignored (same id) " + id);
            return null;
        }
        for (String other : new ArrayList<String>(activeIds)) {
            if (pkg.equals(pkgOf(other))) {
                log("pin duplicate ignored (pkg already pinned) pkg=" + pkg + " existing=" + other);
                return null;
            }
        }
        int max = getMaxPins(ctx);
        if (activeIds.size() >= max) {
            log("pin rejected (limit reached " + activeIds.size() + "/" + max + ") pkg=" + pkg + " taskId=" + taskId);
            return null;
        }
        return doPin(ctx, pkg, taskId, false);
    }

    private static boolean isHidden(String id) {
        synchronized (infos) {
            PinInfo i = infos.get(id);
            return i != null && i.hidden;
        }
    }

    // ---- foreground monitor: hide pinned capsule while its app is the focused app ----

    private static final long FG_POLL_MS = 1000L;
    private static boolean fgMonitorStarted;
    private static volatile String fgTop;
    private static boolean fgNoAccessLogged;
    private static int fgPollCount;
    private static boolean fgQueryErrLogged;
    private static String fgLastDbg = "";

    private static final Runnable FG_RUNNABLE = new Runnable() {
        @Override public void run() {
            try { pollForeground(); } catch (Throwable t) { log("fg poll err " + t); }
            MAIN.postDelayed(this, FG_POLL_MS);
        }
    };

    private static void startFgMonitor() {
        if (fgMonitorStarted) return;
        fgMonitorStarted = true;
        MAIN.postDelayed(FG_RUNNABLE, 600L);
        log("fg monitor started usageAccess=" + hasUsageAccess(appContext));
    }

    private static void pollForeground() {
        fgPollCount++;
        final Context ctx = appContext;
        if (ctx == null || client == null || !client.isReady()) return;
        if (!hasUsageAccess(ctx)) {
            if (!fgNoAccessLogged) {
                fgNoAccessLogged = true;
                log("fg monitor: no usage access permission, foreground hiding disabled");
            }
            return;
        }
        long now = System.currentTimeMillis();
        UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usm == null) return;
        // query a wide window: UsageStats events may be written a bit late, a tiny window could miss them
        long begin = now - 15000L;
        if (fgTop == null) {
            // first poll after (re)start: look further back to find the current foreground app
            begin = now - 30 * 60 * 1000L;
        }
        UsageEvents ev = null;
        try { ev = usm.queryEvents(begin, now); } catch (Throwable t) {
            if (!fgQueryErrLogged) {
                fgQueryErrLogged = true;
                log("fg query err " + t);
            }
        }
        int evCount = -1;
        int resumedCount = 0;
        if (ev != null) {
            evCount = 0;
            UsageEvents.Event e = new UsageEvents.Event();
            String latest = null;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                evCount++;
                int type = e.getEventType();
                if (type == UsageEvents.Event.ACTIVITY_RESUMED || type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    resumedCount++;
                    if (e.getPackageName() != null) latest = e.getPackageName();
                }
            }
            if (latest != null && !latest.equals(fgTop)) {
                fgTop = latest;
                log("fg top=" + latest);
            }
        }
        fgLastDbg = (now - begin) + "ms ev=" + evCount + " resumed=" + resumedCount + " top=" + fgTop;
        if (fgTop != null) applyForeground(fgTop);
    }

    private static void applyForeground(String top) {
        if (activeIds.isEmpty()) return;
        List<String> ids = new ArrayList<String>(activeIds);
        for (String id : ids) {
            PinInfo info;
            synchronized (infos) { info = infos.get(id); }
            if (info == null) continue;
            boolean shouldHide = info.pkg != null && info.pkg.equals(top);
            if (shouldHide && !info.hidden) {
                hideForForeground(id, info, top);
            } else if (!shouldHide && info.hidden) {
                showAfterForeground(id, info);
            }
        }
    }

    private static void hideForForeground(final String id, final PinInfo info, String top) {
        synchronized (infos) {
            if (info.hidden) return;
            info.hidden = true;
        }
        log("hide (app foreground) " + id + " top=" + top);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    IslandResult r = client.end(id, null);
                    log("hide end " + id + " -> " + r);
                    if (r != IslandResult.OK) {
                        // retry on next poll
                        synchronized (infos) { info.hidden = false; }
                        log("hide failed, will retry " + id);
                    }
                } catch (Throwable t) {
                    log("hide end err", t);
                    synchronized (infos) { info.hidden = false; }
                }
            }
        }, "PinHide").start();
    }

    private static void showAfterForeground(final String id, final PinInfo info) {
        synchronized (infos) {
            if (!info.hidden) return;
            info.hidden = false;
        }
        log("show (app not foreground) " + id);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context app = appContext;
                    if (app == null || client == null) return;
                    if (info.hidden) return;
                    IslandActivity a = buildActivity(app, id, info.pkg, info.taskId, true);
                    IslandResult r = client.start(a);
                    log("show start " + id + " -> " + r);
                    if (r != IslandResult.OK) {
                        // retry on next poll
                        synchronized (infos) { info.hidden = true; }
                        log("show failed, will retry " + id);
                    }
                } catch (Throwable t) {
                    log("show start err", t);
                    synchronized (infos) { info.hidden = true; }
                }
            }
        }, "PinShow").start();
    }

    /** After PinBridge process restarts, re-create capsules that are still logically pinned. */
    private static void restoreCapsules() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context app = appContext;
                    if (app == null || client == null || !client.isReady()) return;
                    List<String> mine = null;
                    try { mine = client.listMine(); } catch (Throwable t) { log("listMine err " + t); }
                    Set<String> mineSet = mine == null
                        ? Collections.<String>emptySet() : new HashSet<String>(mine);
                    List<String> list = new ArrayList<String>(activeIds);
                    if (list.isEmpty()) return;
                    log("restore check active=" + list.size() + " mine=" + mineSet.size());
                    for (String id : list) {
                        PinInfo info;
                        synchronized (infos) { info = infos.get(id); }
                        if (info == null) continue;
                        if (mineSet.contains(id)) continue;
                        if (info.pkg != null && info.pkg.equals(fgTop)) {
                            info.hidden = true;
                            log("restore skip (pinned app in foreground) " + id);
                            continue;
                        }
                        IslandActivity a = buildActivity(app, id, info.pkg, info.taskId, true);
                        IslandResult r = client.start(a);
                        log("restore start " + id + " -> " + r);
                        if (r != IslandResult.OK) {
                            activeIds.remove(id);
                            saveActive(app);
                            synchronized (infos) { infos.remove(id); }
                        } else {
                            info.minimal = true;
                        }
                    }
                } catch (Throwable t) { log("restore err", t); }
            }
        }, "PinRestore").start();
    }

    public static int activeCount() {
        return activeIds.size();
    }

    /** Comma separated packages currently pinned (used by launcher menu disabled state). */
    public static String pinnedPackagesCsv() {
        StringBuilder sb = new StringBuilder();
        for (String id : new ArrayList<String>(activeIds)) {
            String p = pkgOf(id);
            if (p == null || p.length() == 0) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        return sb.toString();
    }

    /** Debug summary used by adb content call. */
    public static String debugState() {
        StringBuilder sb = new StringBuilder();
        sb.append("fgTop=").append(fgTop).append(" polls=").append(fgPollCount)
            .append(" dbg=[").append(fgLastDbg).append("]");
        sb.append(" usageAccess=").append(appContext != null && hasUsageAccess(appContext));
        sb.append(" maxPins=").append(appContext == null ? -1 : getMaxPins(appContext));
        List<String> list = new ArrayList<String>(activeIds);
        sb.append(" active=").append(list.size());
        for (String id : list) {
            PinInfo i;
            synchronized (infos) { i = infos.get(id); }
            sb.append(" [").append(id).append(" hidden=").append(i != null && i.hidden).append("]");
        }
        return sb.toString();
    }

    public static IslandResult minimalSync(Context ctx, String pkg, int taskId) {
        init(ctx);
        waitReady(2000L);
        final String id = idOf(pkg, taskId);
        if (!activeIds.contains(id)) {
            log("minimal skip (inactive/unpinned) " + id);
            return null;
        }
        long pinTime = 0L;
        synchronized (infos) {
            PinInfo info = infos.get(id);
            if (info != null) {
                if (info.minimal) {
                    log("minimal skip (already minimal) " + id);
                    return null;
                }
                if (info.hidden || (pkg != null && pkg.equals(fgTop))) {
                    // app is in foreground (capsule hidden): just remember minimal form
                    info.minimal = true;
                    info.hidden = true;
                    log("minimal skip (pinned app in foreground) " + id);
                    return null;
                }
                info.minimal = true;
                pinTime = info.pinTime;
            } else {
                infos.put(id, new PinInfo(pkg, taskId, true));
            }
        }
        try {
            IslandActivity a = buildActivity(ctx, id, pkg, taskId, true);
            IslandResult r = client.update(a);
            long ms = pinTime > 0 ? (System.currentTimeMillis() - pinTime) : -1L;
            log("minimal " + id + " -> " + r + " afterMs=" + ms);
            if (r != IslandResult.OK) {
                synchronized (infos) {
                    PinInfo info = infos.get(id);
                    if (info != null) info.minimal = false;
                }
            }
            return r;
        } catch (Throwable t) {
            log("minimal err", t);
            synchronized (infos) {
                PinInfo info = infos.get(id);
                if (info != null) info.minimal = false;
            }
            return null;
        }
    }

    private static IslandResult doPin(final Context app, final String pkg, final int taskId, boolean minimal) {
        final String id = idOf(pkg, taskId);
        log("pin pkg=" + pkg + " taskId=" + taskId + " id=" + id + " minimal=" + minimal);
        markActive(app, id);
        synchronized (infos) { infos.put(id, new PinInfo(pkg, taskId, minimal)); }
        try {
            IslandActivity a = buildActivity(app, id, pkg, taskId, minimal);
            IslandResult r = client.start(a);
            log("start " + id + " -> " + r);
            if (r != IslandResult.OK) {
                activeIds.remove(id);
                saveActive(app);
                synchronized (infos) { infos.remove(id); }
                log("start not accepted, skip shrink scheduling id=" + id);
                return r;
            }
            // backup shrink timer (module-side timer in launcher fires first even if this process is frozen)
            MAIN.postDelayed(new Runnable() {
                @Override public void run() {
                    new Thread(new Runnable() {
                        @Override public void run() { minimalSync(app, pkg, taskId); }
                    }, "PinShrink").start();
                }
            }, SHRINK_DELAY_MS);
            log("shrink scheduled id=" + id + " delay=" + SHRINK_DELAY_MS);
            return r;
        } catch (Throwable t) {
            log("pin err", t);
            return null;
        }
    }

    public static IslandResult unpinSync(Context ctx, String pkg, int taskId) {
        init(ctx);
        waitReady(3000L);
        final String id = idOf(pkg, taskId);
        activeIds.remove(id);
        saveActive(ctx);
        synchronized (infos) { infos.remove(id); }
        try {
            IslandResult r = client.end(id, null);
            log("end " + id + " -> " + r);
            return r;
        } catch (Throwable t) { log("end err", t); return null; }
    }

    private static void reShow(final String id) {
        if (!activeIds.contains(id)) return;
        final PinInfo info;
        synchronized (infos) { info = infos.get(id); }
        if (info == null || info.hidden) return;
        log("reShow " + id);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context app = appContext;
                    if (app == null) return;
                    try { client.end(id, null); } catch (Throwable ignored) {}
                    IslandActivity a = buildActivity(app, id, info.pkg, info.taskId, true);
                    IslandResult r = client.start(a);
                    log("reShow start " + id + " -> " + r);
                } catch (Throwable t) { log("reShow err", t); }
            }
        }).start();
    }

    private static Context appContext;

    private static IslandActivity buildActivity(Context app, String id, String pkg, int taskId, boolean minimal) {
        appContext = app;
        String label = pkg;
        Bitmap icon = null;
        try {
            PackageManager pm = app.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null) label = cs.toString();
            icon = drawableToBitmap(pm.getApplicationIcon(ai));
        } catch (Throwable t) { log("icon err", t); }

        final PendingIntent openIntent = buildOpenIntent(app, pkg);
        if (openIntent != null) { synchronized (openIntents) { openIntents.put(id, openIntent); } }
        final IslandImage pinImage = IslandImage.glyph(SvgPin.bitmap(192));
        Capsule capsule;
        if (minimal) {
            Capsule.Builder cb = new Capsule.Builder(icon != null ? IslandImage.picture(icon) : IslandImage.symbol(BuiltinSymbol.INFO))
                .setTail(CapsuleTail.Companion.image(pinImage));
            capsule = cb.build();
        } else {
            capsule = new Capsule.Builder(icon != null ? IslandImage.picture(icon) : IslandImage.symbol(BuiltinSymbol.INFO))
                .setLabel(label)
                .setTrailing(CapsuleTrailing.Companion.text("已钉住"))
                .build();
        }

        GenericCard.Builder gb = new GenericCard.Builder(label)
            .setSubtitle("已钉在后台")
            .setBody("点按卡片返回应用")
            .setValue(CardValue.Companion.text("\u200b", Integer.valueOf(Color.WHITE), pinImage))
            .setTag(new CardTag("后台常驻"))
            .addButton(new TextButton("unpin", "取消钉住"))
            .setButtonLayout(new ButtonLayout(1, ButtonLayout.RowFill.EQUAL,
                ButtonLayout.LoneFill.CONTENT, ButtonLayout.LoneAlign.END));
        if (icon != null) gb.setImage(IslandImage.picture(icon));
        GenericCard card = gb.build();

        IslandActivity.Builder ab = new IslandActivity.Builder(id, capsule, card)
            .setPriority(Priority.HIGH)
            .setDismissPolicy(DismissPolicy.untilEnded())
            .setContentDescription(label + " 已钉在后台");
        if (!minimal) ab.setLandscapeText(label);
        if (openIntent != null) ab.setOpenIntent(openIntent);
        return ab.build();
    }

    private static PendingIntent buildOpenIntent(Context app, String pkg) {
        try {
            PackageManager pm = app.getPackageManager();
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) return null;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_IMMUTABLE;
            Context piCtx = app;
            try {
                return PendingIntent.getActivity(piCtx, pkg.hashCode(), launch, flags);
            } catch (Throwable t) {
                log("openIntent err " + t);
                return null;
            }
        } catch (Throwable t) { log("openIntent err", t); return null; }
    }

    public static void openApp(Context app, String pkg) {
        log("openApp " + pkg);
        try {
            PackageManager pm = app.getPackageManager();
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) return;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try {
                Context c = app;
                c.startActivity(launch);
                return;
            } catch (Throwable t) { log("openApp startActivity err " + t); }
            try {
                Intent b = new Intent("com.ds.pinbridge.ACTION_OPEN");
                b.setPackage("com.ds.pinbridge");
                b.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
                b.putExtra("openPkg", pkg);
                app.sendBroadcast(b);
            } catch (Throwable t2) { log("openApp broadcast err " + t2); }
        } catch (Throwable t) { log("openApp err " + t); }
    }

    private static Bitmap drawableToBitmap(Drawable d) {
        int size = 192;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, size, size);
        d.draw(c);
        return b;
    }
}
