package com.ds.pinbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class PinReceiver extends BroadcastReceiver {
    public static final String ACTION_PIN = "com.ds.pinbridge.ACTION_PIN";
    public static final String ACTION_UNPIN = "com.ds.pinbridge.ACTION_UNPIN";
    public static final String ACTION_OPEN = "com.ds.pinbridge.ACTION_OPEN";

    @Override public void onReceive(final Context context, final Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        final String action = intent.getAction();
        if (ACTION_OPEN.equals(action)) {
            final String openPkg = intent.getStringExtra("openPkg");
            if (openPkg == null) return;
            new Thread(new Runnable() {
                @Override public void run() {
                    Context app = context.getApplicationContext();
                    PinManager.openApp(app, openPkg);
                }
            }).start();
            return;
        }
        if (!ACTION_PIN.equals(action) && !ACTION_UNPIN.equals(action)) return;
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String pkg = intent.getStringExtra("pkg");
                    int taskId = intent.getIntExtra("taskId", -1);
                    Log.i("PinBridge", "receiver " + action + " pkg=" + pkg + " taskId=" + taskId);
                    if (ACTION_PIN.equals(action)) PinManager.pinSync(app, pkg, taskId);
                    else PinManager.unpinSync(app, pkg, taskId);
                } catch (Throwable t) {
                    Log.e("PinBridge", "receiver err", t);
                } finally {
                    try { pr.finish(); } catch (Throwable ignored) {}
                }
            }
        }).start();
    }
}
