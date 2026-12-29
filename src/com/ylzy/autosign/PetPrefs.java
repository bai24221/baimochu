package com.ylzy.autosign;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Environment;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 桌宠选择、显示参数与宠物包导入。 */
public final class PetPrefs {
    public static final String NONE = "none";
    public static final String DEFAULT_ID = "fat-fish";
    public static final String[][] BUILTINS = {
            {"deepy-whale", "Deepy 小鲸鱼", "deepy"},
            {"whale-girl", "鲸娘", "whale"},
            {"pink-fish", "小粉鱼", "pink"},
            {"cursor-girl", "光标少女", "cursor"},
            {"fat-fish", "大肥鱼", "fat"}
    };

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    public static String currentId(Context c) {
        return sp(c).getString("pet_id", DEFAULT_ID);
    }

    public static void setCurrentId(Context c, String id) {
        sp(c).edit().putString("pet_id", id == null ? NONE : id).apply();
    }

    public static boolean isNone(Context c) {
        return NONE.equals(currentId(c));
    }

    public static String name(Context c, String id) {
        if (id == null || NONE.equals(id)) return "不显示";
        for (String[] b : BUILTINS) if (b[0].equals(id)) return b[1];
        File meta = new File(new File(c.getFilesDir(), "pets/" + id), "meta.json");
        try {
            if (meta.exists()) {
                byte[] b = new byte[(int) meta.length()];
                try (java.io.FileInputStream fi = new java.io.FileInputStream(meta)) {
                    int off = 0, r;
                    while (off < b.length && (r = fi.read(b, off, b.length - off)) > 0) off += r;
                }
                String n = new JSONObject(new String(b, "UTF-8")).optString("name", "");
                if (!n.isEmpty()) return n;
            }
        } catch (Throwable ignored) {}
        return id;
    }

    public static boolean isBuiltin(String id) {
        for (String[] b : BUILTINS) if (b[0].equals(id)) return true;
        return false;
    }

    private static String builtinKey(String id) {
        for (String[] b : BUILTINS) if (b[0].equals(id)) return b[2];
        return null;
    }

    public static String builtinPreviewAsset(String id) {
        for (String[] b : BUILTINS) if (b[0].equals(id)) return "pets/previews/" + b[2] + ".png";
        return null;
    }

    public static Bitmap loadBitmap(Context c, String id) {
        if (id == null || NONE.equals(id)) return null;
        try {
            String asset = builtinPreviewAsset(id);
            if (asset != null) {
                try (InputStream in = c.getAssets().open(asset)) {
                    return BitmapFactory.decodeStream(in);
                }
            }
            File f = new File(new File(c.getFilesDir(), "pets/" + id), "preview.png");
            if (f.exists()) return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable ignored) {}
        return null;
    }

    public static List<String> importedIds(Context c) {
        List<String> out = new ArrayList<>();
        File root = new File(c.getFilesDir(), "pets");
        File[] fs = root.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (!f.isDirectory() || f.getName().startsWith(".")) continue;
                if (new File(f, "preview.png").exists() && !isBuiltin(f.getName())) out.add(f.getName());
            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    public static void deleteImported(Context c, String id) {
        if (id == null || isBuiltin(id)) return;
        try {
            File dir = new File(c.getFilesDir(), "pets/" + id);
            deleteTree(dir);
        } catch (Throwable ignored) {}
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteTree(x);
        f.delete();
    }

    public static int animFrameCount(Context c, String id) {
        if (isBuiltin(id)) return 12;
        try {
            for (int i = 0; i < 32; i++) {
                File f = new File(new File(c.getFilesDir(), "pets/" + id + "/frames"), "frame" + i + ".png");
                if (!f.exists()) return i;
            }
            return 32;
        } catch (Throwable e) { return 0; }
    }

    public static int reactFrameCount(Context c, String id) {
        if (!isBuiltin(id)) return 0;
        String k = builtinKey(id);
        if ("deepy".equals(k)) return 12;
        if ("whale".equals(k)) return 10;
        if ("pink".equals(k)) return 7;
        if ("fat".equals(k)) return 12;
        if ("cursor".equals(k)) return 8;
        return 0;
    }

    public static Bitmap reactFrame(Context c, String id, int index) {
        if (!isBuiltin(id)) return null;
        try {
            String k = builtinKey(id);
            try (InputStream in = c.getAssets().open("pets/react/" + k + "/frame" + index + ".png")) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (Throwable ignored) { return null; }
    }

    public static Bitmap animFrame(Context c, String id, int index) {
        try {
            if (isBuiltin(id)) {
                String k = builtinKey(id);
                try (InputStream in = c.getAssets().open("pets/anim/" + k + "/frame" + index + ".png")) {
                    return BitmapFactory.decodeStream(in);
                }
            }
            File f = new File(new File(c.getFilesDir(), "pets/" + id + "/frames"), "frame" + index + ".png");
            if (f.exists()) return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable ignored) {}
        return loadBitmap(c, id);
    }

    /** 导入 zip 宠物包，返回新宠物 id；失败抛出可显示的中文异常。 */
    public static String importZip(Context c, InputStream in) throws Exception {
        Map<String, byte[]> files = new HashMap<>();
        int total = 0;
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String n = e.getName().replace('\\', '/');
                while (n.startsWith("./")) n = n.substring(2);
                if (n.contains("..") || n.startsWith("/")) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = zis.read(buf)) > 0) {
                    bo.write(buf, 0, r);
                    total += r;
                    if (total > 25 * 1024 * 1024) throw new Exception("宠物包太大（超过 25MB）");
                }
                files.put(n, bo.toByteArray());
            }
        }
        byte[] pack = files.get("pack.json");
        if (pack == null) {
            for (Map.Entry<String, byte[]> x : files.entrySet()) {
                if (x.getKey().endsWith("/pack.json")) { pack = x.getValue(); break; }
            }
        }
        if (pack == null) throw new Exception("宠物包缺少 pack.json");
        JSONObject pj = new JSONObject(new String(pack, "UTF-8"));
        String id = pj.optString("id", "").replaceAll("[^a-zA-Z0-9_-]", "_");
        String name = pj.optString("name", "导入宠物");
        if (id.isEmpty()) id = "user_" + Integer.toHexString((name + System.currentTimeMillis()).hashCode());
        if (isBuiltin(id)) id = "user_" + id;
        while (new File(new File(c.getFilesDir(), "pets"), id).exists()) id = id + "_1";

        Bitmap preview = null;
        byte[] pv = files.get("preview.png");
        if (pv == null) {
            for (Map.Entry<String, byte[]> x : files.entrySet()) {
                if (x.getKey().toLowerCase().endsWith(".png")) { pv = x.getValue(); break; }
            }
        }
        // 优先从 pack.json 的 idle 动画帧取预览
        try {
            JSONObject anims = pj.optJSONObject("animations");
            JSONObject a = anims != null ? anims.optJSONObject("idle") : null;
            if (a == null && anims != null && anims.length() > 0) {
                java.util.Iterator<String> it = anims.keys();
                if (it.hasNext()) a = anims.optJSONObject(it.next());
            }
            if (a != null) {
                String sheet = a.optString("sheet", "");
                byte[] sh = files.get(sheet);
                if (sh != null) {
                    Bitmap bmp = BitmapFactory.decodeByteArray(sh, 0, sh.length);
                    if (bmp != null) {
                        int fw = a.optInt("frameW", bmp.getWidth());
                        int fh = a.optInt("frameH", bmp.getHeight());
                        int w = Math.min(fw, bmp.getWidth());
                        int h = Math.min(fh, bmp.getHeight());
                        preview = Bitmap.createBitmap(bmp, 0, 0, w, h);
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (preview == null && pv != null) preview = BitmapFactory.decodeByteArray(pv, 0, pv.length);
        if (preview == null) throw new Exception("宠物包里没有可用 PNG 预览图");

        File dir = new File(new File(c.getFilesDir(), "pets"), id);
        if (!dir.mkdirs()) throw new Exception("无法保存宠物");
        try (FileOutputStream fo = new FileOutputStream(new File(dir, "preview.png"))) {
            preview.compress(Bitmap.CompressFormat.PNG, 100, fo);
        }
        JSONObject meta = new JSONObject();
        meta.put("id", id); meta.put("name", name); meta.put("author", pj.optString("author", ""));
        meta.put("license", pj.optString("license", ""));
        try (FileOutputStream fo = new FileOutputStream(new File(dir, "meta.json"))) {
            fo.write(meta.toString().getBytes("UTF-8"));
        }
        // 保存原始 pack.json，便于以后完整读取
        try (FileOutputStream fo = new FileOutputStream(new File(dir, "pack.json"))) {
            fo.write(pack);
        }
        // 提取 idle 动画帧，供悬浮桌宠播放
        try {
            JSONObject anims2 = pj.optJSONObject("animations");
            JSONObject a2 = anims2 != null ? anims2.optJSONObject("idle") : null;
            if (a2 == null && anims2 != null && anims2.length() > 0) {
                java.util.Iterator<String> it2 = anims2.keys();
                if (it2.hasNext()) a2 = anims2.optJSONObject(it2.next());
            }
            if (a2 != null) {
                String sh2 = a2.optString("sheet", "");
                byte[] shb = files.get(sh2);
                Bitmap sheetBmp = shb != null ? BitmapFactory.decodeByteArray(shb, 0, shb.length) : null;
                if (sheetBmp != null) {
                    int fw2 = a2.optInt("frameW", sheetBmp.getWidth());
                    int fh2 = a2.optInt("frameH", sheetBmp.getHeight());
                    int cols2 = Math.max(1, a2.optInt("cols", 1));
                    File fdir = new File(dir, "frames");
                    fdir.mkdirs();
                    int n = Math.min(cols2, 12);
                    for (int fi = 0; fi < n; fi++) {
                        int fx = (fi % cols2) * fw2, fy = (fi / cols2) * fh2;
                        if (fx + fw2 > sheetBmp.getWidth() || fy + fh2 > sheetBmp.getHeight()) break;
                        Bitmap fr = Bitmap.createBitmap(sheetBmp, fx, fy, fw2, fh2);
                        try (FileOutputStream fo = new FileOutputStream(new File(fdir, "frame" + fi + ".png"))) {
                            fr.compress(Bitmap.CompressFormat.PNG, 100, fo);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return id;
    }

    public static int bodyHeightDp(Context c) {
        String size = sp(c).getString("pet_size", "standard");
        if ("small".equals(size)) return 52;
        if ("large".equals(size)) return 92;
        if ("custom".equals(size)) return Math.max(40, Math.min(160, sp(c).getInt("pet_custom_height", 72)));
        return 72;
    }

    public static boolean quiet(Context c) { return sp(c).getBoolean("pet_quiet", false); }
    public static boolean overlayEnabled(Context c) { return sp(c).getBoolean("pet_overlay", true); }
    public static String timing(Context c) { return sp(c).getString("pet_timing", "always"); }
    public static boolean fade(Context c) { return sp(c).getBoolean("pet_fade", true); }
}
