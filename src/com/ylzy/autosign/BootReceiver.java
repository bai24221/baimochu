package com.ylzy.autosign;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            String action = i == null ? null : i.getAction();
            if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                    && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
            SecurePrefs.init(c);
            SharedPreferences sp = c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
            String u = SecurePrefs.getString(c, "user", "");
            String p = SecurePrefs.getString(c, "pass", "");
            // 没登录 / 游客 / 已退出登录时，不启动守护服务
            if (u.isEmpty() || p.isEmpty() || sp.getBoolean("guest_mode", false)) return;
            if (!sp.getBoolean("guard_enabled", true)) return;
            Intent s = new Intent(c, SignService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s); else c.startService(s);
        } catch (Exception ignored) {}
    }
}
