package com.ylzy.autosign;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;

/** 平台接口：登录 / 课表 / 签到前信息 / 签到 */
public class Api {
    static final String BASE = "https://zhxy.ylzy.edu.cn";
    static final String BASIC_U = "Basic dS1jbGllbnQ6TktWMWNUMHU3Ukx5bWtVNA==";
    static final String PUBKEY =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC/30MzjNPFAjXbcRDqvekLKYS9az9y6elBeNoiCztvU3Qi9918K9TqiHA4hXw59zSsbsVSGOFXJw15RVfWl2a0kiEQ9NVbfrcnWQEQ2ZHtmyL1Nrcv5rDLDHywpssxMY8kL0cSGKLteTK558sv/JwYdDcxQKZf42yvQruR7BLZ7QIDAQAB";

    // ---- 全局共享登录会话（MainActivity 与 SignService 共用同一份）----
    private static String token = "";
    private static String cookie = "";
    private static long expireAt = 0;        // token 过期时间（毫秒）
    private static long lockUntil = 0;       // 登录退避截止（毫秒）
    private static android.content.Context ctxRef = null;
    private static final Object AUTH_LOCK = new Object();

    /** 启动时调用一次：从本地恢复会话和退避状态 */
    static void initAuth(android.content.Context c) {
        if (c == null) return;
        ctxRef = c.getApplicationContext();
        SecurePrefs.init(ctxRef);
        token = SecurePrefs.getString(ctxRef, "auth_token", "");
        cookie = token.isEmpty() ? "" : "access_token=" + token;
        expireAt = SecurePrefs.getLong(ctxRef, "auth_expire", 0);
        lockUntil = SecurePrefs.getLong(ctxRef, "auth_lock_until", 0);
    }

    private static void persistAuth() {
        if (ctxRef == null) return;
        SecurePrefs.putString(ctxRef, "auth_token", token == null ? "" : token);
        SecurePrefs.putLong(ctxRef, "auth_expire", expireAt);
        SecurePrefs.putLong(ctxRef, "auth_lock_until", lockUntil);
    }

    /** 退出登录 / 切换账号：清空会话和退避 */
    static void logoutAuth() {
        synchronized (AUTH_LOCK) {
            token = "";
            cookie = "";
            expireAt = 0;
            lockUntil = 0;
            persistAuth();
        }
    }

    /** 只清退避（用户主动登录时用） */
    static void clearLock() {
        synchronized (AUTH_LOCK) {
            lockUntil = 0;
            persistAuth();
        }
    }

    static long lockRemainMs() {
        return Math.max(0, lockUntil - System.currentTimeMillis());
    }

    static long lockUntilMs() { return lockUntil; }

    /** 服务端返回 401 / token 被踢：清掉本次会话，但保留登录退避时间 */
    static void expireSession() {
        synchronized (AUTH_LOCK) {
            token = "";
            cookie = "";
            expireAt = 0;
            persistAuth();
        }
    }

    static boolean isLockedMessage(String msg) {
        return msg != null && (msg.contains("锁定") || msg.contains("冻结")
                || msg.contains("次数过多") || msg.contains("禁用") || msg.contains("受限"));
    }

    /** RSA/ECB/PKCS1Padding 加密（与前端 JSEncrypt 一致） */
    static String rsa(String plain) throws Exception {
        byte[] der = android.util.Base64.decode(PUBKEY, android.util.Base64.DEFAULT);
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.ENCRYPT_MODE, key);
        return android.util.Base64.encodeToString(c.doFinal(plain.getBytes("UTF-8")), android.util.Base64.NO_WRAP);
    }

    private static String read(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        return sb.toString();
    }

    private HttpURLConnection open(String path, String method) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36");
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        if (token != null && token.length() > 0) {
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("access_token", token);
        }
        if (cookie != null && cookie.length() > 0) c.setRequestProperty("Cookie", cookie);
        return c;
    }

    private static String collectCookie(HttpURLConnection c) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; ; i++) {
            String k = c.getHeaderFieldKey(i), v = c.getHeaderField(i);
            if (k == null && v == null) break;
            if ("Set-Cookie".equalsIgnoreCase(k) && v != null) {
                String pair = v.split(";")[0];
                if (pair.startsWith("access_token=")) sb.append(pair);
            }
        }
        return sb.toString();
    }

    /** 请求任意绝对地址，不带登录态 */
    static JSONObject getAbs(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "YLZY-Autosign/update-check");
        c.setRequestProperty("Cache-Control", "no-cache, no-store");
        c.setRequestProperty("Pragma", "no-cache");
        c.setUseCaches(false);
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : read(in);
        return new JSONObject(body.isEmpty() ? "{}" : body);
    }

    JSONObject get(String path) throws Exception {
        HttpURLConnection c = open(path, "GET");
        int code = c.getResponseCode();
        String ck = collectCookie(c);
        if (ck.length() > 0) cookie = ck;
        if (code == 401) expireSession();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : read(in);
        try {
            JSONObject jo = new JSONObject(body);
            if ("401".equals(jo.optString("status", "")) || jo.optInt("code", 0) == 401) {
                expireSession();
            }
            return jo;
        } catch (Exception e) {
            throw new Exception("服务返回异常（HTTP " + code + "）");
        }
    }

    JSONObject postJson(String path, JSONObject data) throws Exception {
        HttpURLConnection c = open(path, "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
        OutputStream os = c.getOutputStream();
        os.write(data.toString().getBytes("UTF-8"));
        os.flush(); os.close();
        int code = c.getResponseCode();
        String ck = collectCookie(c);
        if (ck.length() > 0) cookie = ck;
        if (code == 401) expireSession();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : read(in);
        try {
            JSONObject jo = new JSONObject(body);
            if ("401".equals(jo.optString("status", "")) || jo.optInt("code", 0) == 401) {
                expireSession();
            }
            return jo;
        } catch (Exception e) {
            throw new Exception("服务返回异常（HTTP " + code + "）");
        }
    }

    /** oauth2 密码登录（全进程互斥，同一时间只发一个请求） */
    JSONObject login(String user, String pass) throws Exception {
        synchronized (AUTH_LOCK) {
            HttpURLConnection c = open("/uis/oauth2/token", "POST");
            c.setRequestProperty("Authorization", BASIC_U);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setDoOutput(true);
            String form = "grant_type=password"
                + "&username=" + URLEncoder.encode(user, "UTF-8")
                + "&password=" + URLEncoder.encode(rsa(pass), "UTF-8")
                + "&nonceId=&service=uis_student_h5";
            OutputStream os = c.getOutputStream();
            os.write(form.getBytes("UTF-8"));
            os.flush(); os.close();
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = in == null ? "" : read(in);
            JSONObject jo = new JSONObject(body);
            JSONObject data = jo.optJSONObject("data");
            String t = data != null ? data.optString("access_token", "") : "";
            if (t != null && t.length() > 0) {
                token = t;
                cookie = "access_token=" + t;
                long exp = data.optLong("expires_in", 0);
                expireAt = exp > 0 ? System.currentTimeMillis() + (exp - 60) * 1000L : 0;
                lockUntil = 0;
                persistAuth();
            } else {
                String msg = jo.optString("msg", "");
                boolean locked = msg.contains("锁定") || msg.contains("冻结")
                        || msg.contains("次数过多") || msg.contains("禁用");
                lockUntil = System.currentTimeMillis() + (locked ? 6 * 3600_000L : 30 * 60_000L);
                persistAuth();
            }
            return jo;
        }
    }

    /** 全 App 唯一的自动登录入口：有有效会话就直接返回，退避期内不重试 */
    JSONObject gateLogin(String user, String pass) throws Exception {
        synchronized (AUTH_LOCK) {
            if (hasToken()) {
                return new JSONObject().put("gate", "cached").put("success", true);
            }
            long now = System.currentTimeMillis();
            if (now < lockUntil) {
                long min = (lockUntil - now) / 60000 + 1;
                return new JSONObject().put("gate", "locked").put("success", false)
                        .put("msg", "登录受限，暂停重试（约 " + min + " 分钟）");
            }
            return login(user, pass);
        }
    }

    boolean hasToken() {
        return token != null && token.length() > 0
                && (expireAt <= 0 || System.currentTimeMillis() < expireAt);
    }

    /** 从 JWT 里取真实姓名（登录成功后可用） */
    String realName() {
        try {
            if (token == null || token.isEmpty()) return "";
            String[] parts = token.split("\\.");
            if (parts.length < 2) return "";
            String p = parts[1];
            while (p.length() % 4 != 0) p += "=";
            // 用 android.util.Base64，兼容 API 24（java.util.Base64 要 26+）
            byte[] dec = android.util.Base64.decode(p, android.util.Base64.URL_SAFE);
            JSONObject o = new JSONObject(new String(dec, "UTF-8"));
            return o.optString("realName", "");
        } catch (Throwable e) {
            return "";
        }
    }

    /** 调试用：返回解析失败原因 */
    String realNameDebug() {
        try {
            if (token == null || token.isEmpty()) return "token 为空";
            String[] parts = token.split("\\.");
            if (parts.length < 2) return "token 段数=" + parts.length;
            String p = parts[1];
            while (p.length() % 4 != 0) p += "=";
            byte[] dec = android.util.Base64.decode(p, android.util.Base64.URL_SAFE);
            JSONObject o = new JSONObject(new String(dec, "UTF-8"));
            return "ok:" + o.optString("realName", "(无 realName 字段)");
        } catch (Throwable e) {
            return e.getClass().getSimpleName() + ":" + e.getMessage();
        }
    }

    // ---------- 业务 ----------
    JSONObject currentWeek() throws Exception { return get("/dianda/platform/semesterWeek/getCurrent"); }

    JSONObject timetable(String semesterId, int week) throws Exception {
        return get("/dianda/eas/api/mycoursetable/show?semesterId=" + semesterId + "&week=" + week);
    }

    JSONObject weekOptions(String semesterId) throws Exception {
        return get("/dianda/platform/semesterWeek/getOptionsBySemester?semesterId=" + semesterId);
    }

    JSONObject preInfo(String activityId) throws Exception {
        return get("/dianda/eas/attendance/student/getCheckInPreInfo?instructActivityId=" + activityId);
    }

    JSONObject checkIn(String activityId, String title, double lat, double lng) throws Exception {
        JSONObject body = new JSONObject();
        body.put("id", activityId);
        body.put("pageTitle", title);
        body.put("instructActivityId", activityId);
        body.put("latitude", lat);
        body.put("longitude", lng);
        return postJson("/dianda/eas/attendance/student/checkIn", body);
    }
}
