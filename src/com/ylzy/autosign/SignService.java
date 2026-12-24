package com.ylzy.autosign;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.app.PendingIntent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SignService extends Service {
    static final String CH_ONGOING = "ongoing";
    static final String CH_ALERT = "alert";
    static final int NID_ONGOING = 1001;
    static final int NID_ALERT = 1002;

    private Handler handler;
    private Api api = new Api();
    private boolean busy = false;
    private SharedPreferences sp;
    private int loginFail = 0;          // 连续登录失败次数
    private long backoffUntil = 0;      // 退避截止时间
    private static final long[] BACKOFF = {0, 60_000, 300_000, 900_000, 1_800_000}; // 0/1/5/15/30 分钟
    private static final long TICK_MS = 60_000L;
    private long schedCacheAt = 0;
    private JSONObject schedWeek;
    private JSONObject schedTd;
    private int schedWeekNo = 0;
    private String schedSid = "";
    private int schedDay = -1;
    private final java.util.Map<String, JSONObject> preCache = new java.util.HashMap<>();
    private final java.util.Map<String, Long> preCacheAt = new java.util.HashMap<>();

    private static final String[] DAY_KEYS = {
        "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"
    };
    private static final String[] DAY_CN = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};

    @Override
    public void onCreate() {
        super.onCreate();
        SecurePrefs.init(this);
        Api.initAuth(this);
        sp = getSharedPreferences("cfg", MODE_PRIVATE);
        loginFail = sp.getInt("login_fail", 0);
        backoffUntil = sp.getLong("backoff_until", 0);
        handler = new Handler(Looper.getMainLooper());
        createChannels();
        sp.edit().putBoolean("running", true).apply();
        try { startForeground(NID_ONGOING, ongoingNotification("守护中，等待签到")); } catch (Exception ignored) {}
        scheduleNextAlarm();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("guard_enabled", true)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        handler.removeCallbacks(tick);
        handler.post(tick);
        scheduleNextAlarm();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (handler != null) handler.removeCallbacksAndMessages(null);
        cancelAlarm();
        sp.edit().putBoolean("running", false).apply();
        super.onDestroy();
    }

    private PendingIntent alarmIntent() {
        Intent i = new Intent(this, SignService.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, 0, i, flags);
    }

    private void scheduleNextAlarm() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmIntent();
            long trigger = System.currentTimeMillis() + TICK_MS;
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, trigger, pi);
            }
        } catch (Throwable ignored) {}
    }

    private void cancelAlarm() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) am.cancel(alarmIntent());
        } catch (Throwable ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            scheduleNextAlarm();
            new Thread(() -> {
                PowerManager.WakeLock wl = null;
                try {
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    if (pm != null) {
                        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ylzy:sign");
                        wl.acquire(90_000L);
                    }
                    work();
                } catch (Exception e) {
                    log("异常: " + e.getMessage());
                    updateOngoing("网络或服务异常，稍后重试");
                } finally {
                    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
                }
            }).start();
            handler.postDelayed(tick, TICK_MS);
        }
    };

    // ---------- 主循环 ----------
    private void work() throws Exception {
        if (!sp.getBoolean("guard_enabled", true)) { stopSelf(); return; }
        String user = SecurePrefs.getString(this, "user", "");
        String pass = SecurePrefs.getString(this, "pass", "");
        if (user.isEmpty() || pass.isEmpty()) { updateOngoing("未配置账号"); return; }
        if (busy) return;
        long now0 = System.currentTimeMillis();
        if (now0 < backoffUntil) {
            long left = (backoffUntil - now0) / 60000 + 1;
            updateOngoing("登录受限，暂停重试（约 " + left + " 分钟）");
            return;
        }
        busy = true;
        try {
            if (!api.hasToken() || sp.getBoolean("relogin", false)) {
                JSONObject r = api.gateLogin(user, pass);
                JSONObject d = r.optJSONObject("data");
                boolean gotToken = api.hasToken()
                        || (d != null && d.optString("access_token", "").length() > 0);
                if (!gotToken) {
                    String msg = r.optString("msg", "未知错误");
                    loginFail++;
                    boolean gateLocked = "locked".equals(r.optString("gate", ""));
                    boolean locked = gateLocked || Api.isLockedMessage(msg);
                    long apiLock = Api.lockRemainMs();
                    long wait;
                    if (apiLock > 0) wait = apiLock;
                    else if (locked) wait = 30 * 60_000L;
                    else wait = BACKOFF[Math.min(loginFail, BACKOFF.length - 1)];
                    long until = System.currentTimeMillis() + wait;
                    boolean notifyNow = until > backoffUntil + 30_000L;
                    backoffUntil = Math.max(backoffUntil, until);
                    String tip = locked
                        ? "登录受限，已暂停重试（约 " + ((wait + 59_999) / 60_000) + " 分钟）"
                        : "登录失败：" + msg + "，暂停重试 " + (wait / 60_000) + " 分钟";
                    updateOngoing(tip);
                    if (notifyNow) notifyAlert(locked ? "登录受限，已暂停重试" : "登录失败，已暂停重试", tip, !locked);
                    log("登录失败 " + msg + " 第" + loginFail + "次，暂停 " + (wait / 60_000) + " 分钟");
                    sp.edit().putInt("login_fail", loginFail).putLong("backoff_until", backoffUntil).apply();
                    busy = false;
                    return;
                }
                loginFail = 0;              // 成功则清零
                backoffUntil = 0;
                sp.edit().putBoolean("relogin", false).putInt("login_fail", 0).putLong("backoff_until", 0).apply();
            }

            long now = System.currentTimeMillis();
            int today = new Date().getDay();
            JSONObject wd, td;
            String sid;
            int week;
            if (schedTd != null && schedWeek != null && schedDay == today
                    && now - schedCacheAt < 300_000L) {
                wd = schedWeek.optJSONObject("data");
                td = schedTd;
                sid = schedSid;
                week = schedWeekNo;
            } else {
                JSONObject wk = api.currentWeek();
                wd = wk.optJSONObject("data");
                if (wd == null) {
                    if (!api.hasToken()) {
                        sp.edit().putBoolean("relogin", true).apply();
                        updateOngoing("登录已失效，等待重新登录");
                    } else {
                        updateOngoing("课表接口异常，稍后重试");
                    }
                    busy = false;
                    return;
                }
                sid = wd.optString("semesterId");
                week = wd.optInt("week");
                JSONObject ttj = api.timetable(sid, week);
                td = ttj.optJSONObject("data");
                if (td == null) { busy = false; return; }
                schedWeek = wk;
                schedTd = td;
                schedSid = sid;
                schedWeekNo = week;
                schedDay = today;
                schedCacheAt = now;
            }
            JSONArray periods = td.optJSONArray("periods");
            if (periods == null) { busy = false; return; }
            String dayKey = DAY_KEYS[today];

            // 1) 课程简报
            maybeBrief(td, periods);

            // 2) 签到
            List<String> pending = new ArrayList<>();
            for (int i = 0; i < periods.length(); i++) {
                JSONObject p = periods.optJSONObject(i);
                if (p == null) continue;
                JSONObject cell = p.optJSONObject(dayKey);
                if (cell == null || cell.optJSONObject("course") == null) continue;
                String activityId = cell.optString("activityId", "");
                if (activityId.isEmpty()) continue;

                String doneKey = "done_" + activityId;
                if (sp.getBoolean(doneKey, false)) continue;

                long nowPre = System.currentTimeMillis();
                JSONObject pre = preCache.get(activityId);
                long preAt = preCacheAt.containsKey(activityId) ? preCacheAt.get(activityId) : 0L;
                boolean fetchPre = pre == null || nowPre - preAt > 180_000L;
                if (!fetchPre) {
                    JSONObject pd = pre.optJSONObject("data");
                    long pb = pd != null ? parse(pd.optString("beginTime")) : 0;
                    long pe = pd != null ? parse(pd.optString("endTime")) : 0;
                    if (pb > 0 && nowPre >= pb - 300_000L && nowPre <= pe + 300_000L) fetchPre = true;
                }
                if (fetchPre) {
                    pre = api.preInfo(activityId);
                    preCache.put(activityId, pre);
                    preCacheAt.put(activityId, nowPre);
                }
                JSONObject d = pre != null ? pre.optJSONObject("data") : null;
                if (d == null) continue;
                String st = d.optString("status", "");
                if ("NORMAL".equals(st) || "LATE".equals(st) || "ED".equals(st)
                        || "COMPENSATE".equals(st) || "LOA".equals(st)) {
                    sp.edit().putBoolean(doneKey, true).apply();
                    continue;
                }
                if ("DISABLED".equals(st)) continue;

                long begin = parse(d.optString("beginTime"));
                long end = parse(d.optString("endTime"));
                if (begin == 0) continue;
                long nowCheck = System.currentTimeMillis();
                long fireAt = begin + 60_000L;
                String course = d.optJSONObject("course") != null ? d.optJSONObject("course").optString("label") : "";

                if (nowCheck < fireAt) {
                    long left = (fireAt - nowCheck) / 1000;
                    pending.add(course + " " + (left / 60) + "分后签");
                    continue;
                }
                if (nowCheck > end) continue;

                JSONArray coords = d.optJSONArray("coordinates");
                double lat = 0, lng = 0;
                if (coords != null && coords.length() > 0) {
                    JSONObject c0 = coords.optJSONObject(0);
                    lat = c0.optDouble("latitude", 0);
                    lng = c0.optDouble("longitude", 0);
                }
                JSONObject res = api.checkIn(activityId, course, lat, lng);
                boolean ok = res.optBoolean("success", false) || "0".equals(res.optString("status"));
                if (ok) {
                    sp.edit().putBoolean(doneKey, true).apply();
                    String t = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
                    String room = d.optJSONObject("room") != null ? d.optJSONObject("room").optString("label") : "-";
                    log("签到成功 " + course + " " + t);
                    notifyAlert("签到成功", course + " | " + room + " | " + t, true);
                } else {
                    String msg = res.optString("msg", "");
                    log("签到失败 " + course + " " + msg);
                    if (msg.contains("已签到") || msg.contains("重复")) sp.edit().putBoolean(doneKey, true).apply();
                    else notifyAlert("签到失败", course + "：" + msg, false);
                }
            }

            if (pending.isEmpty()) updateOngoing("守护中 · 今日无待签");
            else updateOngoing("守护中 · " + pending.get(0));
        } finally {
            busy = false;
        }
    }

    private static long parse(String s) {
        if (s == null || s.length() < 19) return 0;
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).parse(s).getTime();
        } catch (Exception e) { return 0; }
    }

    // ---------- 课程简报：07:30 / 14:10 / 19:00 ----------
    private void maybeBrief(JSONObject td, JSONArray periods) {
        Date now = new Date();
        int hm = now.getHours() * 60 + now.getMinutes();
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(now);

        int[][] slots = {{450, 1, 4}, {850, 5, 8}, {1140, 9, 11}}; // 7:30 / 14:10 / 19:00
        String[] names = {"上午", "下午", "晚上"};

        for (int i = 0; i < slots.length; i++) {
            int next = i + 1 < slots.length ? slots[i + 1][0] : 1440;
            // 不要求恰好落在那一分钟，当天时段内补发一次即可（Doze 延迟也不会漏）
            if (hm < slots[i][0] || hm >= next) continue;
            String mark = "brief_" + names[i];
            if (today.equals(sp.getString(mark, ""))) continue;
            sp.edit().putString(mark, today).apply();

            String text = buildBrief(td, periods, slots[i][1], slots[i][2], now);
            if (text != null && text.length() > 0) notifyAlert("今日" + names[i] + "课程", text, true);
            else log(names[i] + "无课");
        }
    }

    private String buildBrief(JSONObject td, JSONArray periods, int from, int to, Date now) {
        try {
            JSONObject tbj = td.optJSONObject("timetable");
            JSONArray limits = tbj != null ? tbj.optJSONArray("periodLimits") : null;
            String dayKey = DAY_KEYS[now.getDay()];
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (int i = 0; i < periods.length(); i++) {
                int g = i + 1;
                if (g < from || g > to) continue;
                JSONObject p = periods.optJSONObject(i);
                JSONObject cell = p != null ? p.optJSONObject(dayKey) : null;
                if (cell == null || cell.optJSONObject("course") == null) continue;
                String time = "";
                if (limits != null && i < limits.length()) {
                    JSONObject pl = limits.optJSONObject(i);
                    JSONObject pt = pl != null ? pl.optJSONObject("periodTime") : null;
                    if (pt != null) time = pt.optString("timeStr", "").replace(',', '-');
                }
                JSONArray rooms = cell.optJSONArray("rooms");
                String room = rooms != null && rooms.length() > 0 ? rooms.optJSONObject(0).optString("label") : "-";
                JSONArray teas = cell.optJSONArray("teachers");
                String teacher = teas != null && teas.length() > 0 ? teas.optJSONObject(0).optString("label") : "";
                sb.append("第").append(g).append("节 ").append(time).append("  ")
                  .append(cell.optJSONObject("course").optString("label")).append("\n   📍")
                  .append(room).append("  👤").append(teacher).append("\n");
                count++;
            }
            if (count == 0) return "";
            return (now.getMonth() + 1) + "月" + now.getDate() + "日 " + DAY_CN[now.getDay()]
                + " 共 " + count + " 节：\n" + sb;
        } catch (Exception e) { return ""; }
    }

    // ---------- 通知 ----------
    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel a = new NotificationChannel(CH_ONGOING, "守护状态", NotificationManager.IMPORTANCE_LOW);
            a.setShowBadge(false);
            nm.createNotificationChannel(a);
            NotificationChannel b = new NotificationChannel(CH_ALERT, "签到与课程提醒", NotificationManager.IMPORTANCE_HIGH);
            b.enableVibration(true);
            nm.createNotificationChannel(b);
        } catch (Throwable ignored) {}
    }

    private Notification.Builder newBuilder(String channel) {
        return Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channel)
                : new Notification.Builder(this);
    }

    private Notification ongoingNotification(String text) {
        Intent i = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, flags);
        Notification.Builder b = newBuilder(CH_ONGOING);
        return b.setContentTitle("自动签到守护")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }

    private void updateOngoing(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(NID_ONGOING, ongoingNotification(text));
        } catch (Exception ignored) {}
    }

    void notifyAlert(String title, String text, boolean sound) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            Notification.Builder b = newBuilder(CH_ALERT);
            Notification n = b.setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setAutoCancel(true)
                .build();
            int nid = NID_ALERT + Math.abs((title == null ? "" : title).hashCode() % 1000);
            nm.notify(nid, n);
        } catch (Exception ignored) {}
    }

    private void log(String s) {
        android.util.Log.i("YLZY", s);
    }
}
