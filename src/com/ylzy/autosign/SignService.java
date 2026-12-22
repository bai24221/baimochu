package com.ylzy.autosign;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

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
        handler = new Handler(Looper.getMainLooper());
        createChannels();
        sp.edit().putBoolean("running", true).apply();
        startForeground(NID_ONGOING, ongoingNotification("守护中，等待签到"));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (handler != null) handler.removeCallbacksAndMessages(null);
        sp.edit().putBoolean("running", false).apply();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            new Thread(() -> {
                try { work(); } catch (Exception e) { log("异常: " + e.getMessage()); }
            }).start();
            handler.postDelayed(tick, 60_000);
        }
    };

    // ---------- 主循环 ----------
    private void work() throws Exception {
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
                    boolean locked = msg.contains("锁定") || msg.contains("冻结")
                                  || msg.contains("次数过多") || msg.contains("禁用");
                    int idx = Math.min(loginFail, BACKOFF.length - 1);
                    long wait = locked ? 1_800_000L : BACKOFF[idx];   // 锁定直接停 30 分钟
                    backoffUntil = System.currentTimeMillis() + wait;
                    String tip = locked
                        ? "账号被锁定，已停止重试 30 分钟。请先到学校平台网页端登录解锁，或联系教务处。"
                        : "登录失败：" + msg + "，暂停重试 " + (wait / 60000) + " 分钟";
                    updateOngoing(tip);
                    notifyAlert(locked ? "账号被锁定，已暂停" : "登录失败，已暂停重试", tip, !locked);
                    log("登录失败 " + msg + " 第" + loginFail + "次，暂停 " + (wait / 60000) + " 分钟");
                    busy = false;
                    return;
                }
                loginFail = 0;              // 成功则清零
                backoffUntil = 0;
                sp.edit().putBoolean("relogin", false).apply();
            }

            JSONObject wk = api.currentWeek();
            JSONObject wd = wk.optJSONObject("data");
            if (wd == null) { busy = false; return; }
            String sid = wd.optString("semesterId");
            int week = wd.optInt("week");

            JSONObject ttj = api.timetable(sid, week);
            JSONObject td = ttj.optJSONObject("data");
            if (td == null) { busy = false; return; }
            JSONArray periods = td.optJSONArray("periods");
            if (periods == null) { busy = false; return; }

            int today = new Date().getDay();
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

                JSONObject pre = api.preInfo(activityId);
                JSONObject d = pre.optJSONObject("data");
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
                long now = System.currentTimeMillis();
                long fireAt = begin + 60_000L;
                String course = d.optJSONObject("course") != null ? d.optJSONObject("course").optString("label") : "";

                if (now < fireAt) {
                    long left = (fireAt - now) / 1000;
                    pending.add(course + " " + (left / 60) + "分后签");
                    continue;
                }
                if (now > end) continue;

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
            if (hm != slots[i][0]) continue;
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
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel a = new NotificationChannel(CH_ONGOING, "守护状态", NotificationManager.IMPORTANCE_LOW);
        a.setShowBadge(false);
        nm.createNotificationChannel(a);
        NotificationChannel b = new NotificationChannel(CH_ALERT, "签到与课程提醒", NotificationManager.IMPORTANCE_HIGH);
        b.enableVibration(true);
        nm.createNotificationChannel(b);
    }

    private Notification ongoingNotification(String text) {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH_ONGOING)
            .setContentTitle("自动签到守护")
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
            Notification n = new Notification.Builder(this, CH_ALERT)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setAutoCancel(true)
                .build();
            nm.notify(NID_ALERT, n);
        } catch (Exception ignored) {}
    }

    private void log(String s) {
        android.util.Log.i("YLZY", s);
    }
}
