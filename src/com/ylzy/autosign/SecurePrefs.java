package com.ylzy.autosign;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 敏感配置加密存储：Android Keystore 里的 AES-256/GCM 密钥，
 * 密文以 Base64(1字节IV长度 + IV + 密文) 存在 "cfg" 的 "sec_"+key 里；
 * 非敏感 key 仍读写原来的明文键。
 * 首次升级会把旧的明文敏感键迁移加密后删除。
 */
public final class SecurePrefs {
    private static final String PREFS = "cfg";
    private static final String ALIAS = "ylzy_secure_cfg_v1";
    private static final String PREFIX = "sec_";
    private static final int GCM_TAG_BITS = 128;

    private static final Set<String> SENSITIVE = new HashSet<>(Arrays.asList(
            "user", "pass", "realName",
            "auth_token", "auth_expire", "auth_lock_until",
            "cx_cookie", "cx_phone",
            "elec_room_no", "elec_room_name", "elec_room_full", "elec_meter_id"));

    private static final Object LOCK = new Object();
    private static boolean inited = false;

    private SecurePrefs() {}

    public static void init(Context c) {
        if (c == null) return;
        synchronized (LOCK) {
            if (inited) return;
            Context app = c.getApplicationContext();
            SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit();
            boolean changed = false;
            boolean failed = false;
            for (String k : SENSITIVE) {
                if (!sp.contains(k)) continue;
                Object old = sp.getAll().get(k);
                String secKey = PREFIX + k;
                if (!sp.contains(secKey) && old != null) {
                    try {
                        ed.putString(secKey, encrypt(String.valueOf(old)));
                        changed = true;
                    } catch (Throwable t) {
                        // 加密失败时保留明文，等下次再迁移，避免丢数据
                        failed = true;
                        continue;
                    }
                }
                ed.remove(k);
                changed = true;
            }
            if (changed) ed.apply();
            // 有字段迁移失败就不标记已初始化，下次读取时重试加密
            inited = !failed;
        }
    }

    public static boolean isSensitive(String key) {
        return SENSITIVE.contains(key);
    }

    public static String getString(Context c, String key, String def) {
        if (c == null || !isSensitive(key)) {
            return c == null ? def : c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, def);
        }
        init(c);
        String enc = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREFIX + key, null);
        if (enc == null) return def;
        try {
            return decrypt(enc);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void putString(Context c, String key, String value) {
        if (c == null) return;
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!isSensitive(key)) {
            sp.edit().putString(key, value).apply();
            return;
        }
        init(c);
        try {
            sp.edit().putString(PREFIX + key, encrypt(value == null ? "" : value))
                    .remove(key).apply();
        } catch (Throwable ignored) {
            // Keystore 不可用时宁可不写，也不降级存明文
        }
    }

    public static long getLong(Context c, String key, long def) {
        if (c == null || !isSensitive(key)) {
            return c == null ? def : c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(key, def);
        }
        String s = getString(c, key, null);
        if (s == null) return def;
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    public static void putLong(Context c, String key, long value) {
        if (c == null) return;
        if (!isSensitive(key)) {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(key, value).apply();
            return;
        }
        putString(c, key, String.valueOf(value));
    }

    public static void remove(Context c, String key) {
        if (c == null || key == null) return;
        SharedPreferences.Editor ed = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (isSensitive(key)) ed.remove(PREFIX + key);
        ed.remove(key); // 兼容旧明文键
        ed.apply();
    }

    // ---------- 加解密 ----------

    private static SecretKey key() throws Exception {
        synchronized (LOCK) {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            KeyStore.Entry entry = ks.getEntry(ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
            KeyGenerator kg = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    // 不要求用户认证：后台自动签到需要在锁屏时也能读取凭据
                    .build());
            return kg.generateKey();
        }
    }

    private static String encrypt(String plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[1 + iv.length + ct.length];
        out[0] = (byte) iv.length;
        System.arraycopy(iv, 0, out, 1, iv.length);
        System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private static String decrypt(String stored) throws Exception {
        byte[] all = Base64.decode(stored, Base64.NO_WRAP);
        if (all.length < 2) throw new IllegalArgumentException("bad blob");
        int ivLen = all[0] & 0xFF;
        if (ivLen <= 0 || ivLen > 32 || all.length <= 1 + ivLen) {
            throw new IllegalArgumentException("bad iv");
        }
        byte[] iv = Arrays.copyOfRange(all, 1, 1 + ivLen);
        byte[] ct = Arrays.copyOfRange(all, 1 + ivLen, all.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
    }
}
