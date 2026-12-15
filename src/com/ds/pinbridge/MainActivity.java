package com.ds.pinbridge;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String ALIAS = "com.ds.pinbridge.LauncherEntry";
    private static final String ACTION_STATUS_QUERY = "com.ds.pinbridge.STATUS_QUERY";
    private static final String PREF_SETTINGS = "settings";
    private static final String KEY_HIDE_RECENTS = "hide_from_recents";

    private TextView statusView;
    private Switch hideSwitch;
    private Switch recentsSwitch;
    private TextView maxPinsView;
    private TextView usageView;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                int left = insets.getSystemWindowInsetLeft();
                int right = insets.getSystemWindowInsetRight();
                v.setPadding(pad + left, pad + top, pad + right, pad + bottom);
                return insets;
            }
        });

        TextView title = new TextView(this);
        title.setText("PinBridge " + BuildConfig.VERSION_NAME);
        title.setTextSize(24f);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(15f);
        statusView.setPadding(0, pad, 0, pad);
        root.addView(statusView);

        hideSwitch = new Switch(this);
        hideSwitch.setText("隐藏桌面图标");
        hideSwitch.setTextSize(16f);
        hideSwitch.setChecked(isLauncherEntryEnabled());
        hideSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                setLauncherEntryEnabled(!isChecked);
            }
        });
        root.addView(hideSwitch);

        recentsSwitch = new Switch(this);
        recentsSwitch.setText("从最近任务中隐藏");
        recentsSwitch.setTextSize(16f);
        recentsSwitch.setChecked(getSharedPreferences(PREF_SETTINGS, 0)
            .getBoolean(KEY_HIDE_RECENTS, false));
        recentsSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences(PREF_SETTINGS, 0).edit().putBoolean(KEY_HIDE_RECENTS, isChecked).apply();
                applyExcludeFromRecents(isChecked);
            }
        });
        root.addView(recentsSwitch);

        // max pinned apps setting (default 3)
        LinearLayout maxRow = new LinearLayout(this);
        maxRow.setOrientation(LinearLayout.HORIZONTAL);
        maxRow.setGravity(Gravity.CENTER_VERTICAL);
        maxRow.setPadding(0, pad / 2, 0, pad / 2);
        TextView maxLabel = new TextView(this);
        maxLabel.setText("最多钉住应用数：");
        maxLabel.setTextSize(16f);
        maxRow.addView(maxLabel);
        Button minusBtn = new Button(this);
        minusBtn.setText("−");
        minusBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { changeMaxPins(-1); }
        });
        maxRow.addView(minusBtn);
        maxPinsView = new TextView(this);
        maxPinsView.setTextSize(18f);
        maxPinsView.setMinWidth((int) (48 * getResources().getDisplayMetrics().density));
        maxPinsView.setGravity(Gravity.CENTER);
        maxRow.addView(maxPinsView);
        Button plusBtn = new Button(this);
        plusBtn.setText("＋");
        plusBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { changeMaxPins(1); }
        });
        maxRow.addView(plusBtn);
        root.addView(maxRow);
        renderMaxPins();

        // usage access for foreground auto-hide
        usageView = new TextView(this);
        usageView.setTextSize(14f);
        usageView.setPadding(0, pad / 2, 0, 0);
        root.addView(usageView);
        Button usageBtn = new Button(this);
        usageBtn.setText("设置使用情况访问权限");
        usageBtn.setTextSize(15f);
        usageBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openUsageAccessSettings(); }
        });
        root.addView(usageBtn);
        renderUsageAccess();

        TextView tip = new TextView(this);
        tip.setTextSize(13f);
        tip.setPadding(0, pad, 0, 0);
        tip.setText("隐藏桌面图标后，可在 LSPosed 管理器模块页长按本模块选择「模块设置」打开本应用。\n"
            + "开启「从最近任务中隐藏」后，本应用不会出现在最近任务列表中，避免被划掉后台。\n"
            + "本应用的服务由桌面模块绑定保活，星流会话运行在本应用进程内。\n"
            + "授予「使用情况访问权限」后，钉住的应用在前台时会自动隐藏胶囊，不在前台时恢复显示。");
        root.addView(tip);

        if (BuildConfig.DEBUG) {
            Button exportBtn = new Button(this);
            exportBtn.setText("导出日志到 Download");
            exportBtn.setTextSize(16f);
            exportBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { exportLogs(); }
            });
            root.addView(exportBtn);
        }

        setContentView(root);
        PinManager.setLogContext(this);
        PinManager.init(this);
    }

    private void changeMaxPins(int delta) {
        int v = PinManager.getMaxPins(this) + delta;
        PinManager.setMaxPins(this, v);
        renderMaxPins();
    }

    private void renderMaxPins() {
        if (maxPinsView != null) maxPinsView.setText(String.valueOf(PinManager.getMaxPins(this)));
    }

    private void openUsageAccessSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            try {
                Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {}
        }
    }

    private void renderUsageAccess() {
        if (usageView == null) return;
        boolean ok = PinManager.hasUsageAccess(this);
        usageView.setText(ok ? "前台自动隐藏：已授权使用情况访问"
            : "前台自动隐藏：未授权使用情况访问，点击下方按钮打开设置并允许 PinBridge");
    }

    private void exportLogs() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String path = LogExporter.export(MainActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            statusView.append("\n\n日志已导出到：" + path);
                            android.widget.Toast.makeText(MainActivity.this,
                                "日志已导出到 " + path, android.widget.Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            statusView.append("\n\n日志导出失败：" + t);
                        }
                    });
                }
            }
        }).start();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
        renderMaxPins();
        renderUsageAccess();
        applyExcludeFromRecents(getSharedPreferences(PREF_SETTINGS, 0)
            .getBoolean(KEY_HIDE_RECENTS, false));
    }

    private void applyExcludeFromRecents(boolean exclude) {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;
            List<ActivityManager.AppTask> tasks = am.getAppTasks();
            if (tasks == null) return;
            for (ActivityManager.AppTask t : tasks) {
                try { t.setExcludeFromRecents(exclude); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private void refreshStatus() {
        renderStatus(getSharedPreferences("hook_status", 0));
        try {
            Intent q = new Intent(ACTION_STATUS_QUERY);
            q.setPackage("com.android.launcher");
            sendOrderedBroadcast(q, null, new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    try {
                        Bundle b = getResultExtras(false);
                        if (b != null && b.getLong("time", 0) > 0) {
                            SharedPreferences sp = getSharedPreferences("hook_status", 0);
                            sp.edit()
                                .putLong("hook_time", b.getLong("time", 0))
                                .putInt("hook_pid", b.getInt("pid", -1))
                                .putString("hook_detail", b.getString("detail", ""))
                                .putBoolean("hook_ok", b.getBoolean("ok", false))
                                .apply();
                            renderStatus(sp);
                        }
                    } catch (Throwable ignored) {}
                }
            }, null, Activity.RESULT_CANCELED, null, null);
        } catch (Throwable ignored) {}
    }

    private void renderStatus(SharedPreferences sp) {
        long t = sp.getLong("hook_time", 0);
        int pid = sp.getInt("hook_pid", -1);
        String detail = sp.getString("hook_detail", "");
        boolean ok = sp.getBoolean("hook_ok", false);
        long bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        boolean currentBoot = t > 0 && t >= bootTime - 5000;
        StringBuilder sb = new StringBuilder();
        if (currentBoot && t > 0) {
            sb.append("模块状态：").append(ok ? "已加载" : "已加载（部分 Hook 失败）").append("\n");
            sb.append("上报时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(t))).append("\n");
            sb.append("launcher pid：").append(pid).append("\n");
            sb.append("Hook：").append(detail.isEmpty() ? "未知" : detail);
        } else {
            sb.append("模块状态：本次开机内未检测到模块加载\n");
            sb.append("请确认 LSPosed 中已启用本模块、作用域勾选 com.android.launcher，然后重启手机。");
        }
        statusView.setText(sb.toString());
    }

    private boolean isLauncherEntryEnabled() {
        try {
            int state = getPackageManager().getComponentEnabledSetting(new ComponentName(this, ALIAS));
            return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Throwable t) { return true; }
    }

    private void setLauncherEntryEnabled(boolean enabled) {
        try {
            getPackageManager().setComponentEnabledSetting(
                new ComponentName(this, ALIAS),
                enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        } catch (Throwable ignored) {}
    }
}
