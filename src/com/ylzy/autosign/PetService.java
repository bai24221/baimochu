package com.ylzy.autosign;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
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
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import com.ylzy.autosign.PetMenuItem;
import com.ylzy.autosign.Side;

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
    private final List<TextView> menuButtons = new ArrayList<>();
    private PetDshMenu dshMenu;
    private WindowManager.LayoutParams dshMenuParams;
    private int menuSelected = -1;
    private boolean menuVisible = false;
    private int petSize;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.List<Bitmap> frames = new ArrayList<>();
    private int frameIndex = 0;
    private final Handler animHandler = new Handler(Looper.getMainLooper());
    private final Runnable animTick = new Runnable() {
        @Override public void run() {
            if (petView != null && frames.size() > 1) {
                frameIndex = (frameIndex + 1) % frames.size();
                petView.setImageBitmap(frames.get(frameIndex));
                animHandler.postDelayed(this, 170);
            }
        }
    };
    private final java.util.List<Bitmap> reactionFrames = new ArrayList<>();
    private int reactionIndex = 0;
    private boolean reactionPlaying = false;
    private final Runnable reactionTick = new Runnable() {
        @Override public void run() {
            if (!reactionPlaying) return;
            reactionIndex++;
            if (reactionIndex < reactionFrames.size() && petView != null) {
                petView.setImageBitmap(reactionFrames.get(reactionIndex));
                animHandler.postDelayed(this, 120);
            } else {
                reactionPlaying = false;
                reactionIndex = 0;
                if (petView != null && !frames.isEmpty()) petView.setImageBitmap(frames.get(frameIndex));
                if (frames.size() > 1) animHandler.postDelayed(animTick, 170);
            }
        }
    };
    private float downRawX, downRawY;
    private int startX, startY;
    private boolean moved, longFired;
    private final long PRESS_MS = 450;
    private final Runnable longPress = new Runnable() {
        @Override public void run() {
            if (!moved) {
                longFired = true; showMenu();
                if (dshMenu != null) dshMenu.beginPointer(downRawX, downRawY);
            }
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
        animHandler.removeCallbacks(animTick);
        animHandler.removeCallbacks(reactionTick);
        reactionPlaying = false; reactionFrames.clear(); reactionIndex = 0;
        frames.clear(); frameIndex = 0;
        if (petView != null) { try { wm.removeView(petView); } catch (Throwable ignored) {} petView = null; }
        hideMenu();
    }

    private void hideMenu() {
        if (dshMenu != null) {
            try { wm.removeView(dshMenu.getView()); } catch (Throwable ignored) {}
            dshMenu = null; dshMenuParams = null;
        }
        menuVisible = false;
        hitRects.clear(); hitTabs.clear(); menuButtons.clear(); menuSelected = -1;
        if (menuRoot != null) { try { wm.removeView(menuRoot); } catch (Throwable ignored) {} menuRoot = null; }
    }

    private void showPet() {
        removePet();
        String petId = PetPrefs.currentId(this);
        int count = PetPrefs.animFrameCount(this, petId);
        for (int i = 0; i < count; i++) {
            Bitmap fb = PetPrefs.animFrame(this, petId, i);
            if (fb != null) frames.add(fb);
        }
        if (frames.isEmpty()) {
            Bitmap bmp = PetPrefs.loadBitmap(this, petId);
            if (bmp == null) return;
            frames.add(bmp);
        }
        final Bitmap bmp = frames.get(0);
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
                        if (menuVisible && longFired) {
                            // dsh-go PetWheelGesture：长按后手指滑动选择，桌宠不移动
                            if (Math.hypot(dx, dy) > dp(7)) moved = true;
                            if (dshMenu != null) dshMenu.movePointer(ev.getRawX(), ev.getRawY());
                            return true;
                        }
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
                        if (menuVisible && longFired) {
                            if (dshMenu != null) dshMenu.endPointer(ev.getRawX(), ev.getRawY(),
                                    ev.getActionMasked() == MotionEvent.ACTION_CANCEL);
                            if (menuVisible && moved) hideMenu();
                        } else if (!moved && !longFired && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                            poke();
                        }
                        savePos();
                        return true;
                }
                return false;
            }
        });
        try { wm.addView(petView, petLp); } catch (Throwable ignored) { petView = null; }
        if (frames.size() > 1) animHandler.postDelayed(animTick, 170);
    }

    private void savePos() {
        if (petLp == null) return;
        getSharedPreferences("cfg", MODE_PRIVATE).edit()
                .putInt("pet_x", petLp.x).putInt("pet_y", petLp.y).apply();
    }

    private void updateMenuSelection(float rawX, float rawY) {
        int sel = -1;
        for (int i = 0; i < hitRects.size(); i++) {
            if (hitRects.get(i).contains(rawX, rawY)) { sel = i; break; }
        }
        int old = menuSelected;
        menuSelected = sel;
        if (sel >= 0 && sel != old) {
            try { if (petView != null) petView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
        }
        int btnIdx = sel >= 0 ? sel / 2 : -1;
        for (int i = 0; i < menuButtons.size(); i++) {
            TextView b = menuButtons.get(i);
            boolean on = btnIdx == i;
            b.setScaleX(on ? 1.22f : 1f);
            b.setScaleY(on ? 1.22f : 1f);
            b.setAlpha(on ? 1f : 0.9f);
        }
    }

    private int hitTarget(int cx, int cy) {
        for (int i = 0; i < hitRects.size(); i++) {
            RectF r = hitRects.get(i);
            if (r.contains(cx, cy) || r.contains(cx + dp(10), cy) || r.contains(cx - dp(10), cy)
                    || r.contains(cx, cy + dp(10)) || r.contains(cx, cy - dp(10))) return hitTabs.get(i);
        }
        return -1;
    }

    private void poke() {
        if (petView == null) return;
        String id = PetPrefs.currentId(this);
        int n = PetPrefs.reactFrameCount(this, id);
        if (n > 0) {
            reactionFrames.clear();
            for (int i = 0; i < n; i++) {
                Bitmap b = PetPrefs.reactFrame(this, id, i);
                if (b != null) reactionFrames.add(b);
            }
            if (!reactionFrames.isEmpty()) {
                animHandler.removeCallbacks(animTick);
                reactionPlaying = true; reactionIndex = 0;
                petView.setImageBitmap(reactionFrames.get(0));
                animHandler.postDelayed(reactionTick, 120);
                return;
            }
        }
        petView.animate().cancel();
        petView.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90)
                .withEndAction(() -> {
                    if (petView != null) petView.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
                }).start();
    }

    private void showMenu() {
        if (menuVisible || petLp == null) return;
        hideMenu();
        final String[] labels = {"首页", "课表", "学习通", "快递", "电费", "设置"};
        final int[] tabs = {0, 1, 2, 3, 5, 4};
        final PetMenuItem[] items = {
                PetMenuItem.HOME, PetMenuItem.SCHEDULE, PetMenuItem.LEARN,
                PetMenuItem.EXPRESS, PetMenuItem.ELECTRIC, PetMenuItem.SETTINGS
        };
        dshMenu = new PetDshMenu(this, labels, items, idx -> {
            int tb = idx >= 0 && idx < tabs.length ? tabs[idx] : 0;
            hideMenu();
            openTab(tb);
        });
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float cx = petLp.x + petSize / 2f, cy = petLp.y + petSize / 2f;
        Side side = cx < dm.widthPixels / 2f ? Side.LEFT : Side.RIGHT;
        PetWheelGeometry g = dshMenu.place(cx, cy, dm.widthPixels, dm.heightPixels,
                dm.density, side, getResources().getConfiguration().fontScale);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                g.getBounds().getWidth(), g.getBounds().getHeight(),
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = g.getBounds().getLeft();
        p.y = g.getBounds().getTop();
        dshMenuParams = p;
        try {
            wm.addView(dshMenu.getView(), p);
            menuVisible = true;
        } catch (Throwable ignored) { dshMenu = null; }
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
