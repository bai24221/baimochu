package com.ylzy.autosign;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 悬浮桌宠：长按展开智慧校园功能，拖动桌宠到功能上松手跳转。 */
public class PetService extends Service {
    private static final String CH = "pet_overlay";
    private static final int NID = 2111;
    private WindowManager wm;
    private ImageView petView;
    private FrameLayout menuRoot;
    private WindowManager.LayoutParams petLp;
    private final List<RectF> hitRects = new ArrayList<>();
    private final List<Integer> hitTabs = new ArrayList<>();
    private boolean menuVisible = false;
    private int petSize;
    private final Handler main = new Handler(Looper.getMainLooper());
    private float downRawX, downRawY;
    private int startX, startY;
    private boolean moved, longFired;
    private final long PRESS_MS = 450;
    private final Runnable longPress = new Runnable() {
        @Override public void run() {
            if (!moved) { longFired = true; showMenu(); }
        }
    };

    public static void sync(Context c) {
        try {
            boolean on = PetPrefs.overlayEnabled(c) && !PetPrefs.isNone(c)
                    && Settings.canDrawOverlays(c);
            Intent i = new Intent(c, PetService.class);
            if (on) {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
            } else {
                c.stopService(i);
            }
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
        showPet();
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
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        return b.setContentTitle("智慧校园桌宠")
                .setContentText("桌宠运行中，长按展开功能")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pi).setOngoing(true).build();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void removePet() {
        if (petView != null) { try { wm.removeView(petView); } catch (Throwable ignored) {} petView = null; }
        hideMenu();
    }

    private void hideMenu() {
        menuVisible = false;
        hitRects.clear(); hitTabs.clear();
        if (menuRoot != null) { try { wm.removeView(menuRoot); } catch (Throwable ignored) {} menuRoot = null; }
    }

    private void showPet() {
        removePet();
        final Bitmap bmp = PetPrefs.loadBitmap(this, PetPrefs.currentId(this));
        if (bmp == null) return;
        petSize = Math.round(dp(PetPrefs.bodyHeightDp(this)));
        petView = new ImageView(this);
        petView.setImageBitmap(bmp);
        petView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        petView.setBackgroundColor(Color.TRANSPARENT);
        petView.setAlpha(PetPrefs.fade(this) ? 0.86f : 1f);
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        petLp = new WindowManager.LayoutParams(petSize, petSize, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        petLp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        petLp.x = getSharedPreferences("cfg", MODE_PRIVATE).getInt("pet_x",
                Math.max(0, dm.widthPixels - petSize - Math.round(dp(18))));
        petLp.y = getSharedPreferences("cfg", MODE_PRIVATE).getInt("pet_y", Math.round(dm.heightPixels * 0.55f));
        petView.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = ev.getRawX(); downRawY = ev.getRawY();
                        startX = petLp.x; startY = petLp.y;
                        moved = false; longFired = false;
                        main.removeCallbacks(longPress);
                        if (!menuVisible) main.postDelayed(longPress, PRESS_MS);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downRawX, dy = ev.getRawY() - downRawY;
                        if (Math.hypot(dx, dy) > dp(7)) {
                            moved = true; main.removeCallbacks(longPress);
                            petLp.x = Math.round(startX + dx);
                            petLp.y = Math.round(startY + dy);
                            if (petView != null) try { wm.updateViewLayout(petView, petLp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        main.removeCallbacks(longPress);
                        if (menuVisible && (moved || longFired)) {
                            if (moved) {
                                int cx = petLp.x + petSize / 2, cy = petLp.y + petSize / 2;
                                int target = hitTarget(cx, cy);
                                hideMenu();
                                if (target >= 0) { openTab(target); }
                            }
                        } else if (!moved && !longFired && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                            openTab(0);
                        }
                        savePos();
                        return true;
                }
                return false;
            }
        });
        try { wm.addView(petView, petLp); } catch (Throwable ignored) { petView = null; }
    }

    private void savePos() {
        if (petLp == null) return;
        getSharedPreferences("cfg", MODE_PRIVATE).edit()
                .putInt("pet_x", petLp.x).putInt("pet_y", petLp.y).apply();
    }

    private int hitTarget(int cx, int cy) {
        for (int i = 0; i < hitRects.size(); i++) {
            RectF r = hitRects.get(i);
            if (r.contains(cx, cy) || r.contains(cx + dp(10), cy) || r.contains(cx - dp(10), cy)
                    || r.contains(cx, cy + dp(10)) || r.contains(cx, cy - dp(10))) return hitTabs.get(i);
        }
        return -1;
    }

    private void showMenu() {
        if (menuVisible || petLp == null) return;
        hideMenu();
        final String[] labels = {"首页", "课表", "学习通", "快递", "电费", "设置"};
        final int[] tabs = {0, 1, 2, 3, 5, 4};
        DisplayMetrics dm = getResources().getDisplayMetrics();
        menuRoot = new FrameLayout(this);
        menuRoot.setBackgroundColor(Color.TRANSPARENT);
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams mlp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        mlp.gravity = Gravity.TOP | Gravity.START;
        int cx = petLp.x + petSize / 2, cy = petLp.y + petSize / 2;
        int btn = Math.round(dp(64));
        float radius = dp(118);
        for (int i = 0; i < labels.length; i++) {
            double ang = Math.toRadians(-90 + i * 60);
            int bx = Math.round(cx + (float) (Math.cos(ang) * radius) - btn / 2f);
            int by = Math.round(cy + (float) (Math.sin(ang) * radius) - btn / 2f);
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(12);
            tv.setTextColor(Color.parseColor("#1F2937"));
            tv.setGravity(Gravity.CENTER);
            tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tv.setElevation(dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(Color.WHITE);
            tv.setBackground(bg);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(btn, btn);
            lp.leftMargin = bx; lp.topMargin = by;
            menuRoot.addView(tv, lp);
            hitRects.add(new RectF(bx, by, bx + btn, by + btn));
            hitTabs.add(tabs[i]);
        }
        try {
            wm.addView(menuRoot, mlp);
            menuVisible = true;
        } catch (Throwable ignored) { menuRoot = null; }
    }

    private void openTab(int tab) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.setAction("com.ylzy.autosign.PET_NAV");
            i.putExtra("pet_tab", tab);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        removePet();
        try { stopForeground(true); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
