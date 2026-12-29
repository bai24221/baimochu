package com.ylzy.autosign;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** 创意工坊接口沿用 dsh-go：GET /market/workshop.json，宠物包下载同源 zip。 */
public final class PetWorkshop {
    public static final String ORIGIN = "https://go.chimneys.ai";
    private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36";

    public static class Entry {
        public String kind, id, title, author, previewPath, zipPath, version, license, source;
        public List<String> tags = new ArrayList<>();
        public int size;
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192]; int r;
        while ((r = in.read(b)) > 0) bo.write(b, 0, r);
        return new String(bo.toByteArray(), "UTF-8");
    }

    public static List<Entry> fetchPets() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(ORIGIN + "/market/workshop.json").openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = read(in);
        if (code != 200) throw new Exception("创意工坊返回 HTTP " + code);
        JSONArray arr = new JSONObject(body).optJSONArray("entries");
        List<Entry> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !"pet".equals(o.optString("kind"))) continue;
                Entry e = new Entry();
                e.kind = o.optString("kind");
                e.id = o.optString("id");
                e.version = o.optString("version");
                e.author = o.optString("author");
                e.license = o.optString("license");
                e.source = o.optString("source");
                JSONObject t = o.optJSONObject("title");
                e.title = t != null ? t.optString("zh", t.optString("en", e.id)) : e.id;
                JSONObject pv = o.optJSONObject("preview");
                e.previewPath = pv != null ? pv.optString("path", "") : "";
                e.zipPath = o.optString("url", "");
                e.size = o.optInt("size", 0);
                JSONArray tags = o.optJSONArray("tags");
                if (tags != null) for (int j = 0; j < tags.length(); j++) e.tags.add(tags.optString(j));
                out.add(e);
            }
        }
        return out;
    }

    public static Bitmap loadPreview(String path) {
        try {
            if (path == null || path.isEmpty()) return null;
            HttpURLConnection c = (HttpURLConnection) new URL(ORIGIN + path).openConnection();
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (Throwable e) { return null; }
    }

    public static String downloadAndInstall(android.content.Context ctx, Entry e) throws Exception {
        if (e == null || e.zipPath == null || e.zipPath.isEmpty()) throw new Exception("工坊条目缺少下载地址");
        HttpURLConnection c = (HttpURLConnection) new URL(ORIGIN + e.zipPath).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        if (c.getResponseCode() != 200) throw new Exception("下载失败（HTTP " + c.getResponseCode() + "）");
        try (InputStream in = c.getInputStream()) {
            return PetPrefs.importZip(ctx, in);
        }
    }
}
