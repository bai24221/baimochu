package com.ylzy.autosign;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** 桌宠悬浮服务：使用 dsh-go 原版 PetView/PetSprites/PetMenuView。 */
public class PetService extends Service {
    private static final String CH = "pet_overlay";
    private static final int NID = 2111;
    private WindowManager wm;
    private View petView;
    private DshPetWidget widget;
    private PetDshMenu dshMenu;
    private WindowManager.LayoutParams petLp;
    private int petW = 120, petH = 120;
    private boolean menuVisible = false;
    private boolean tucked = false;
    private final Handler idleHandler = new Handler(Looper.getMainLooper());
    private final Runnable fadeRun = new Runnable() { @Override public void run() {
        if (petView != null && PetPrefs.fade(PetService.this) && !tucked) petView.setAlpha(0.55f);
    }};
    private final Runnable tuckRun = new Runnable() { @Override public void run() {
        if (petLp == null || petW <= 0) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean left = petLp.x + petW / 2f < dm.widthPixels / 2f;
        petLp.x = left ? -petW / 2 : dm.widthPixels - (petW - petW / 2);
        if (petView != null) try { petView.setAlpha(0.7f); wm.updateViewLayout(petView, petLp); } catch (Throwable ignored) {}
        tucked = true;
    }};
    private void resetIdle() {
        idleHandler.removeCallbacks(fadeRun); idleHandler.removeCallbacks(tuckRun);
        if (petView != null) petView.setAlpha(1f);
        if (tucked && petLp != null) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            boolean left = petLp.x + petW / 2f < dm.widthPixels / 2f;
            petLp.x = left ? 0 : Math.max(0, dm.widthPixels - petW);
            if (petView != null) try { wm.updateViewLayout(petView, petLp); } catch (Throwable ignored) {}
            tucked = false;
        }
        idleHandler.postDelayed(fadeRun, 12000);
        idleHandler.postDelayed(tuckRun, 30000);
    }

    public static void sync(Context c) {
        try {
            boolean on = PetPrefs.overlayEnabled(c) && !PetPrefs.isNone(c)
                    && Settings.canDrawOverlays(c);
            Intent i = new Intent(c, PetService.class);
            if (on) {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
            } else c.stopService(i);
        } catch (Throwable ignored) {}
    }

    @Override public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannel();
        try { startForeground(NID, notification()); } catch (Throwable ignored) {}
        showPet();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!PetPrefs.overlayEnabled(this) || PetPrefs.isNone(this) || !Settings.canDrawOverlays(this)) {
            stopSelf(); return START_NOT_STICKY;
        }
        if (petView == null || widget == null) showPet();
        applyTiming();
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CH, "桌宠", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }

    private Notification notification() {
        Intent i = new Intent(this, MainActivity.class);
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, f);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        return b.setContentTitle("智慧校园桌宠").setContentText("桌宠运行中")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(pi).setOngoing(true).build();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void removePet() {
        if (petView != null) { try { wm.removeView(petView); } catch (Throwable ignored) {} petView = null; }
        widget = null;
        idleHandler.removeCallbacksAndMessages(null);
        hideMenu();
    }

    private void hideMenu() {
        if (dshMenu != null) {
            try { wm.removeView(dshMenu.getView()); } catch (Throwable ignored) {}
            dshMenu = null;
        }
        menuVisible = false;
    }

    private void applyTiming() {
        if (petView == null) return;
        boolean activeMode = "active".equals(PetPrefs.timing(this));
        boolean visible = !(activeMode && MainActivity.foreground);
        petView.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        if (dshMenu != null) dshMenu.getView().setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
    }

    private void showPet() {
        removePet();
        final String id = PetPrefs.currentId(this);
        widget = new DshPetWidget(this, id, new DshPetWidget.Callbacks() {
            @Override public void onDrag(int dx, int dy) {
                resetIdle();
                if (petLp == null) return;
                petLp.x += dx; petLp.y += dy;
                if (petView != null) try { wm.updateViewLayout(petView, petLp); } catch (Throwable ignored) {}
            }
            @Override public void onPoke(boolean leftHalf, float x, float y) { resetIdle(); }
            @Override public void onDragEnd(float velocityX) {
                resetIdle();
                if (petLp == null) return;
                DisplayMetrics dm = getResources().getDisplayMetrics();
                boolean left = Math.abs(velocityX) >= 1200f ? velocityX < 0 : (petLp.x + petW / 2f) < dm.widthPixels / 2f;
                petLp.x = left ? 0 : Math.max(0, dm.widthPixels - petW);
                petLp.y = Math.max(0, Math.min(dm.heightPixels - petH, petLp.y));
                if (petView != null) try { wm.updateViewLayout(petView, petLp); } catch (Throwable ignored) {}
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("pet_x", petLp.x).putInt("pet_y", petLp.y).apply();
            }
            @Override public void onLongPress(float rawX, float rawY) {
                resetIdle();
                showMenu();
                if (dshMenu != null) dshMenu.beginPointer(rawX, rawY);
            }
            @Override public void onMenuMove(float rawX, float rawY) { if (dshMenu != null) dshMenu.movePointer(rawX, rawY); }
            @Override public void onMenuEnd(float rawX, float rawY, boolean cancelled) { if (dshMenu != null) dshMenu.endPointer(rawX, rawY, cancelled); }
            @Override public void onSize(int width, int height) {
                if (width <= 0 || height <= 0) return;
                petW = width; petH = height;
                if (petLp != null) { petLp.width = width; petLp.height = height; if (petView != null) try { wm.updateViewLayout(petView, petLp); } catch (Throwable ignored) {} }
            }
        });
        petView = widget.getView();
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        petLp = new WindowManager.LayoutParams(petW, petH, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        petLp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        petLp.x = getSharedPreferences("cfg", MODE_PRIVATE).getInt("pet_x", Math.max(0, dm.widthPixels - petW - Math.round(dp(18))));
        petLp.y = getSharedPreferences("cfg", MODE_PRIVATE).getInt("pet_y", Math.round(dm.heightPixels * 0.55f));
        try { wm.addView(petView, petLp); } catch (Throwable ignored) { petView = null; }
        applyTiming();
        widget.load(getResources().getDisplayMetrics().density, () -> { resetIdle(); applyTiming(); });
    }

    private void showMenu() {
        if (menuVisible || petLp == null) return;
        hideMenu();
        final String[] labels = {"首页", "课表", "学习通", "快递", "电费", "设置"};
        final int[] tabs = {0, 1, 2, 3, 5, 4};
        final PetMenuItem[] items = {PetMenuItem.HOME, PetMenuItem.SCHEDULE, PetMenuItem.LEARN, PetMenuItem.EXPRESS, PetMenuItem.ELECTRIC, PetMenuItem.SETTINGS};
        dshMenu = new PetDshMenu(this, labels, items, idx -> {
            int tb = idx >= 0 && idx < tabs.length ? tabs[idx] : 0;
            hideMenu(); openTab(tb);
        });
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float cx = petLp.x + petW / 2f, cy = petLp.y + petH / 2f;
        Side side = cx < dm.widthPixels / 2f ? Side.LEFT : Side.RIGHT;
        PetWheelGeometry g = dshMenu.place(cx, cy, dm.widthPixels, dm.heightPixels,
                dm.density, side, getResources().getConfiguration().fontScale);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(g.getBounds().getWidth(), g.getBounds().getHeight(),
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = g.getBounds().getLeft(); p.y = g.getBounds().getTop();
        try { wm.addView(dshMenu.getView(), p); menuVisible = true; }
        catch (Throwable ignored) { dshMenu = null; }
    }

    private void openTab(int tab) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.setAction("com.ylzy.autosign.PET_NAV");
            i.putExtra("pet_tab", tab);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    @Override public void onDestroy() { removePet(); try { stopForeground(true); } catch (Throwable ignored) {} super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
