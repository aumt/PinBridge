package com.ds.pinbridge;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/**
 * Bound service living in PinBridge's own process (uid of com.ds.pinbridge).
 * Launcher's LSPosed module binds this service right after launcher starts,
 * which keeps this process alive (adj follows launcher) without any
 * foreground notification.
 */
public class PinService extends Service {
    private final IBinder binder = new Binder();

    @Override public void onCreate() {
        super.onCreate();
        PinManager.init(this);
        PinManager.log("PinService created, bound by launcher");
    }

    @Override public IBinder onBind(Intent intent) {
        PinManager.log("PinService onBind");
        return binder;
    }

    @Override public boolean onUnbind(Intent intent) {
        PinManager.log("PinService onUnbind");
        return false;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        PinManager.init(this);
        return START_NOT_STICKY;
    }
}
