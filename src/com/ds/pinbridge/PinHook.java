package com.ds.pinbridge;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed module (scope: com.android.launcher).
 *
 * - Forces launcher's pin-capsule support flags to true.
 * - Intercepts CapsuleManager.callCapsuleApi(oplus_pin_task / oplus_cancel_pin),
 *   binds PinBridge's bound service (keeps its process alive without any
 *   notification), and forwards the event to PinBridge via its ContentProvider.
 *   The Starflow Island session lives in PinBridge's own process so that the
 *   SDK's calling-uid check passes.
 * - Force-starts the capsule window animation.
 */
public class PinHook implements IXposedHookLoadPackage {
    private static final String TAG = "PinHook: ";

    private static void xlog(String msg) {
        XposedBridge.log(TAG + msg);
        logBridge(msg);
    }

    /** Forward hook logs into PinBridge's own log file so exported logs include hook events without root. */
    private static void logBridge(final String msg) {
        try {
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        final Context ctx = appContext();
                        if (ctx == null) return;
                        Bundle b = new Bundle();
                        b.putString("msg", msg);
                        ctx.getContentResolver().call(android.net.Uri.parse(AUTHORITY), "log", null, b);
                    } catch (Throwable ignored) {}
                }
            }, "PinHookLog").start();
        } catch (Throwable ignored) {}
    }

    private static final String TARGET = "com.ds.pinbridge";
    private static final String AUTHORITY = "content://com.ds.pinbridge.pin";
    private static final Set<Integer> STARTED = Collections.synchronizedSet(new HashSet<Integer>());
    private static Handler MAIN;
    private static volatile boolean bound;

    /** "钉到流体云" menu shortcuts/items that must look and behave disabled (already pinned or limit reached). */
    private static final Map<Object, String> DISABLED_SHORTCUTS =
        Collections.synchronizedMap(new WeakHashMap<Object, String>());
    private static final Map<Object, String> DISABLED_ITEMS =
        Collections.synchronizedMap(new WeakHashMap<Object, String>());

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.android.launcher".equals(lp.packageName)) return;
        xlog("loaded in launcher");
        hookFeature(lp.classLoader);
        hookCapsule(lp.classLoader);
        hookAnimation(lp.classLoader);
        hookTaskMenu(lp.classLoader);
        hookTriggerPanel(lp.classLoader);
        MAIN = new Handler(Looper.getMainLooper());
        MAIN.postDelayed(new Runnable() {
            @Override public void run() { bindBridgeService(); }
        }, 1500L);
    }

    private void hookFeature(ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass("com.android.common.util.AppFeatureUtils", cl);
            XposedBridge.hookAllMethods(c, "isSupportPinCapsule", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    p.setResult(Boolean.TRUE);
                }
            });
            xlog("feature hook ok");
        } catch (Throwable t) { xlog("feature err " + t); }

        try {
            Class<?> c = XposedHelpers.findClass("com.android.launcher3.capsule.CapsuleAnimationHelper$Config", cl);
            XposedBridge.hookAllMethods(c, "isAppSupportCapsule", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult(Boolean.TRUE); }
            });
            xlog("config hook ok");
        } catch (Throwable t) { xlog("config err " + t); }
    }

    private void hookCapsule(ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass("com.android.launcher3.capsule.CapsuleManager", cl);
            XposedBridge.hookAllMethods(c, "callCapsuleApi", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args == null || p.args.length < 2) return;
                        String method = (String) p.args[0];
                        Bundle b = (Bundle) p.args[1];
                        if (!"oplus_pin_task".equals(method) && !"oplus_cancel_pin".equals(method)) return;
                        forward(method, b);
                        if ("oplus_pin_task".equals(method) && b != null) {
                            final String mp = b.getString("packageName") != null ? b.getString("packageName") : b.getString("packagename");
                            final int mt = b.getInt("taskId", -1);
                            xlog("shrink scheduled pkg=" + mp + " taskId=" + mt + " delay=5000");
                            if (MAIN != null) MAIN.postDelayed(new Runnable() {
                                @Override public void run() {
                                    new Thread(new Runnable() {
                                        @Override public void run() {
                                            xlog("shrink fire pkg=" + mp + " taskId=" + mt);
                                            callProvider("minimal", mp, mt, 0);
                                        }
                                    }, "PinHookShrink").start();
                                }
                            }, 5000L);
                        }
                        p.setResult(Boolean.TRUE);
                    } catch (Throwable t) { xlog("callCapsuleApi err " + t); }
                }
            });
            xlog("capsule hook ok");
        } catch (Throwable t) { xlog("capsule err " + t); }
    }

    private void hookAnimation(final ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass("com.android.launcher3.capsule.CapsuleAnimationController", cl);
            XposedBridge.hookAllMethods(c, "createAnimateToCapsuleRapid", new XC_MethodHook() {
                @Override protected void afterHookedMethod(final MethodHookParam p) {
                    final Object anim = p.getResult();
                    if (anim == null) return;
                    final int id = System.identityHashCode(anim);
                    if (!STARTED.add(id)) return;
                    if (MAIN == null) MAIN = new Handler(Looper.getMainLooper());
                    MAIN.postDelayed(new Runnable() {
                        @Override public void run() {
                            try {
                                XposedHelpers.callMethod(anim, "start");
                                xlog("forcedStart anim id=" + id);
                            } catch (Throwable t) { xlog("forcedStart err " + t); }
                        }
                    }, 80L);
                }
            });
            xlog("animation hook ok");
        } catch (Throwable t) { xlog("animation hook err " + t); }
    }

    /** Swipe-up-and-hold trigger panel: gray out + block the middle "钉到流体云" card when pinned/full. */
    private void hookTriggerPanel(final ClassLoader cl) {
        try {
            Class<?> panel = XposedHelpers.findClass(
                "com.oplus.quickstep.rapidreaction.widget.MultiTriggerPanelView", cl);
            XposedBridge.hookAllMethods(panel, "updateAppSupportState", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try { applyTriggerPanelDisabled(p); } catch (Throwable t) { XposedBridge.log(TAG + "trigger panel err " + t); }
                }
            });
            xlog("trigger panel hook ok");
        } catch (Throwable t) { XposedBridge.log(TAG + "trigger panel hook err " + t); }
    }

    private static void applyTriggerPanelDisabled(XC_MethodHook.MethodHookParam p) {
        if (p.args == null || p.args.length < 4) return;
        Object taskInfo = p.args[2];
        if (taskInfo == null) return;
        String pkg = null;
        if (p.args[3] instanceof String) pkg = (String) p.args[3];
        if (pkg == null) {
            try { pkg = (String) XposedHelpers.getObjectField(taskInfo, "packageName"); } catch (Throwable ignored) {}
        }
        if (pkg == null) return;
        Bundle st = queryPinState(pkg);
        if (st == null) return;
        boolean pinned = st.getBoolean("pinned", false);
        int count = st.getInt("count", 0);
        int max = st.getInt("max", 3);
        if (!pinned && count < max) return;
        String reason = pinned ? "已钉住" : "已达上限";
        Object thisObj = p.thisObject;
        ClassLoader cl = thisObj.getClass().getClassLoader();
        Class<?> optCls = XposedHelpers.findClass(
            "com.oplus.quickstep.rapidreaction.panelparams.TriggerPanelParams$SelectionOptions", cl);
        Object capsule = XposedHelpers.getStaticObjectField(optCls, "CAPSULE");
        Object controller = XposedHelpers.getObjectField(thisObj, "mMultiTriggerPanelController");
        // mark capsule entrance unsupported -> launcher dims the card (alpha 0.3) and blocks selection/trigger
        XposedHelpers.callMethod(controller, "setAppSupportEntranceType", capsule, false);
        try { XposedHelpers.callMethod(thisObj, "updateIcon"); } catch (Throwable ignored) {}
        try { XposedHelpers.callMethod(thisObj, "updateViewVisibility"); } catch (Throwable ignored) {}
        try {
            List<?> list = (List<?>) XposedHelpers.getObjectField(thisObj, "entranceViewInfoList");
            if (list != null) {
                for (Object info : list) {
                    Object type = XposedHelpers.callMethod(info, "getEntranceType");
                    if (type != capsule) continue;
                    String normalText = "钉到流体云（" + reason + "）";
                    String selectedText = "松手钉到流体云（" + reason + "）";
                    Object tvN = XposedHelpers.callMethod(info, "getTextViewInNormal");
                    if (tvN instanceof TextView) {
                        TextView tv = (TextView) tvN;
                        tv.setText(normalText);
                        tv.setContentDescription(normalText);
                    }
                    Object tvS = XposedHelpers.callMethod(info, "getTextViewInSelected");
                    if (tvS instanceof TextView) {
                        TextView tv = (TextView) tvS;
                        tv.setText(selectedText);
                        tv.setContentDescription(selectedText);
                    }
                }
            }
        } catch (Throwable t) { XposedBridge.log(TAG + "trigger panel text err " + t); }
        xlog("trigger panel capsule disabled (" + reason + ") pkg=" + pkg + " count=" + count + "/" + max);
    }

    /** Recents "更多" menu: gray out + block "钉到流体云" when app already pinned or pin limit reached. */
    private void hookTaskMenu(final ClassLoader cl) {
        try {
            Class<?> factory = XposedHelpers.findClass("com.oplus.quickstep.shortcuts.OplusTaskOverlayFactoryKt", cl);
            XposedBridge.hookAllMethods(factory, "getPopupListWindowItems", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try { markDisabledMenuItems(p); } catch (Throwable t) { XposedBridge.log(TAG + "menu mark err " + t); }
                }
            });
            Class<?> shortcut = XposedHelpers.findClass("com.oplus.quickstep.shortcuts.OplusPinCapsuleShortcut", cl);
            XposedBridge.hookAllMethods(shortcut, "onClick", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        String reason;
                        synchronized (DISABLED_SHORTCUTS) { reason = DISABLED_SHORTCUTS.get(p.thisObject); }
                        if (reason != null) {
                            XposedBridge.log(TAG + "pin capsule menu disabled (" + reason + "), click ignored");
                            p.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            Class<?> adapter = XposedHelpers.findClass("com.android.quickstep.views.OplusTaskMenuAdapter", cl);
            XposedBridge.hookAllMethods(adapter, "getView", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        int pos = ((Integer) p.args[0]).intValue();
                        Object listObj = XposedHelpers.getObjectField(p.thisObject, "mItemList");
                        if (!(listObj instanceof List)) return;
                        List<?> items = (List<?>) listObj;
                        if (pos < 0 || pos >= items.size()) return;
                        Object item = items.get(pos);
                        String reason;
                        synchronized (DISABLED_ITEMS) { reason = DISABLED_ITEMS.get(item); }
                        if (reason == null) return;
                        Object v = p.getResult();
                        if (v instanceof View) styleDisabledItem((View) v, reason);
                    } catch (Throwable t) { XposedBridge.log(TAG + "menu view err " + t); }
                }
            });
            xlog("task menu hook ok");
        } catch (Throwable t) { XposedBridge.log(TAG + "task menu hook err " + t); }
    }

    private static void markDisabledMenuItems(XC_MethodHook.MethodHookParam p) {
        Object taskContainer = (p.args != null && p.args.length > 1) ? p.args[1] : null;
        Object shortcutsArg = (p.args != null && p.args.length > 2) ? p.args[2] : null;
        Object res = p.getResult();
        if (taskContainer == null || res == null || !(shortcutsArg instanceof List) || !(res instanceof List)) return;
        Object task = XposedHelpers.callMethod(taskContainer, "getTask");
        if (task == null) return;
        String pkg = (String) XposedHelpers.callMethod(task, "getPackageName");
        if (pkg == null) return;
        Bundle st = queryPinState(pkg);
        if (st == null) return;
        boolean pinned = st.getBoolean("pinned", false);
        int count = st.getInt("count", 0);
        int max = st.getInt("max", 3);
        if (!pinned && count < max) return;
        String reason = pinned ? "已钉住" : "已达上限";
        List<?> shortcuts = (List<?>) shortcutsArg;
        List<?> items = (List<?>) res;
        for (int i = 0; i < shortcuts.size() && i < items.size(); i++) {
            Object sc = shortcuts.get(i);
            if (sc == null) continue;
            if (!sc.getClass().getName().endsWith("OplusPinCapsuleShortcut")) continue;
            boolean pinCapsule;
            try { pinCapsule = XposedHelpers.getBooleanField(sc, "pinCapsule"); }
            catch (Throwable t) { continue; }
            if (!pinCapsule) continue; // "取消钉住" stays clickable
            DISABLED_SHORTCUTS.put(sc, reason);
            Object item = items.get(i);
            DISABLED_ITEMS.put(item, reason);
            xlog("pin menu disabled (" + reason + ") pkg=" + pkg + " count=" + count + "/" + max);
        }
    }

    private static Bundle queryPinState(String pkg) {
        try {
            Context ctx = appContext();
            if (ctx == null) return null;
            Bundle arg = new Bundle();
            arg.putString("pkg", pkg);
            Bundle res = ctx.getContentResolver().call(android.net.Uri.parse(AUTHORITY), "state", null, arg);
            if (res == null) return null;
            boolean pinned = false;
            String csv = res.getString("pinned", "");
            if (csv != null) {
                for (String s : csv.split(",")) {
                    if (s.equals(pkg)) { pinned = true; break; }
                }
            }
            Bundle out = new Bundle();
            out.putBoolean("pinned", pinned);
            out.putInt("count", res.getInt("count", 0));
            out.putInt("max", res.getInt("max", 3));
            return out;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "queryPinState err " + t);
            return null;
        }
    }

    private static final int DISABLED_TEXT_COLOR = 0xFF8A8A8A;

    private static void styleDisabledItem(View v, String reason) {
        try {
            v.setEnabled(false);
            v.setClickable(false);
            v.setFocusable(false);
            v.setAlpha(1f);
            v.setBackgroundColor(0x1F808080);
            int titleId = v.getResources().getIdentifier("popup_list_window_item_title", "id", "com.android.launcher");
            if (titleId != 0) {
                View t = v.findViewById(titleId);
                if (t instanceof TextView) {
                    TextView tv = (TextView) t;
                    tv.setText("钉到流体云（" + reason + "）");
                    tv.setTextColor(DISABLED_TEXT_COLOR);
                    tv.setAlpha(1f);
                }
            }
            int iconId = v.getResources().getIdentifier("popup_list_window_item_icon", "id", "com.android.launcher");
            if (iconId != 0) {
                View ic = v.findViewById(iconId);
                if (ic instanceof ImageView) {
                    ImageView iv = (ImageView) ic;
                    iv.setColorFilter(new android.graphics.PorterDuffColorFilter(
                        DISABLED_TEXT_COLOR, android.graphics.PorterDuff.Mode.SRC_IN));
                    iv.setAlpha(0.6f);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void bindBridgeService() {
        try {
            final Context ctx = appContext();
            if (ctx == null) {
                xlog("bind: no ctx");
                if (MAIN != null) MAIN.postDelayed(new Runnable() {
                    @Override public void run() { bindBridgeService(); }
                }, 2000L);
                return;
            }
            if (bound) return;
            Intent i = new Intent();
            i.setClassName(TARGET, TARGET + ".PinService");
            boolean ok = ctx.bindService(i, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder binder) {
                    bound = true;
                    xlog("bridge service connected");
                }
                @Override public void onServiceDisconnected(ComponentName n) {
                    bound = false;
                    xlog("bridge service disconnected");
                    scheduleRebind(1000L);
                }
                @Override public void onBindingDied(ComponentName n) {
                    bound = false;
                    xlog("bridge binding died");
                    scheduleRebind(1000L);
                }
                @Override public void onNullBinding(ComponentName n) {
                    bound = false;
                    xlog("bridge null binding");
                    scheduleRebind(3000L);
                }
            }, Context.BIND_AUTO_CREATE);
            xlog("bindService -> " + ok);
            if (!ok) {
                MAIN.postDelayed(new Runnable() {
                    @Override public void run() { bindBridgeService(); }
                }, 5000L);
            }
        } catch (Throwable t) { xlog("bind err " + t); }
    }

    private void scheduleRebind(long delayMs) {
        if (MAIN == null) MAIN = new Handler(Looper.getMainLooper());
        MAIN.postDelayed(new Runnable() {
            @Override public void run() { bindBridgeService(); }
        }, delayMs);
    }

    private static Context appContext() {
        try {
            Class<?> at = XposedHelpers.findClass("android.app.ActivityThread", null);
            Object app = XposedHelpers.callStaticMethod(at, "currentApplication");
            if (app instanceof Context) return (Context) app;
        } catch (Throwable t) { xlog("appCtx err " + t); }
        return null;
    }

    private void forward(final String method, Bundle b) {
        String pkg = null;
        int taskId = -1;
        if (b != null) {
            pkg = b.getString("packageName");
            if (pkg == null) pkg = b.getString("packagename");
            taskId = b.getInt("taskId", -1);
        }
        final String fpkg = pkg;
        final int ftask = taskId;
        final String fmethod = "oplus_pin_task".equals(method) ? "pin" : "unpin";
        xlog("forward " + method + " pkg=" + fpkg + " taskId=" + ftask);
        new Thread(new Runnable() {
            @Override public void run() { callProvider(fmethod, fpkg, ftask, 0); }
        }, "PinHookForward").start();
    }

    private void callProvider(String method, String pkg, int taskId, int attempt) {
        try {
            Context ctx = appContext();
            if (ctx == null) {
                if (attempt < 3) retry(method, pkg, taskId, attempt);
                return;
            }
            if (!bound) bindBridgeService();
            Bundle arg = new Bundle();
            arg.putString("pkg", pkg);
            arg.putInt("taskId", taskId);
            Bundle res = ctx.getContentResolver().call(android.net.Uri.parse(AUTHORITY), method, null, arg);
            xlog("provider ok method=" + method + " pkg=" + pkg + " res=" + res);
        } catch (Throwable t) {
            xlog("provider err attempt=" + attempt + " " + t);
            if (attempt < 3) retry(method, pkg, taskId, attempt);
        }
    }

    private void retry(final String method, final String pkg, final int taskId, final int attempt) {
        if (MAIN == null) MAIN = new Handler(Looper.getMainLooper());
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                new Thread(new Runnable() {
                    @Override public void run() { callProvider(method, pkg, taskId, attempt + 1); }
                }).start();
            }
        }, 700L);
    }
}
