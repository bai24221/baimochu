package com.ylzy.autosign;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;

/** 发现新版本弹窗：带下载进度 */
public class UpdateDialog {
    private static final int GREEN = Color.parseColor("#2FA84F");
    private static final int[] ACCENTS = {
            0xFF3FD9C4, 0xFF4B8CF7, 0xFFA78BFA, 0xFFFFA940, 0xFFF472B6,
            0xFF4ADE80, 0xFFEF4444, 0xFF94A3B8, 0xFFFBBF24,
    };
    private final int accent;
    private final int TXT;
    private final int SUB;
    private final int BG;
    private final int NOTES_TXT;
    private final int NOTES_BG;
    private final int CANCEL_BG;
    private final int ICON_BG;

    private final Activity act;
    private final JSONObject info;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private android.app.Dialog dialog;
    private TextView tvPercent, tvSize, tvTip;
    private ProgressBar bar;
    private long dlId = -1;
    private boolean downloading = false;

    public UpdateDialog(Activity a, JSONObject info) {
        this.act = a;
        this.info = info;
        SharedPreferences sp = a.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        int mode = sp.getInt("theme_mode", 2);
        int accentIdx = sp.getInt("theme_accent", 0);
        accent = ACCENTS[Math.max(0, Math.min(ACCENTS.length - 1, accentIdx))];
        boolean dark;
        if (mode == 0) {
            int ui = a.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            dark = ui == Configuration.UI_MODE_NIGHT_YES;
        } else {
            dark = mode == 2;
        }
        TXT = dark ? 0xFFF2F5FA : 0xFF1F2330;
        SUB = dark ? 0xFF8B94A3 : 0xFF9AA1AE;
        BG = dark ? 0xFF12151C : Color.WHITE;
        NOTES_TXT = dark ? 0xFFC5CCD8 : 0xFF4A5160;
        NOTES_BG = dark ? 0xFF1A1D23 : 0xFFF6F8FC;
        CANCEL_BG = dark ? 0xFF1F2430 : 0xFFEEF1F7;
        ICON_BG = dark ? 0xFF1F2430 : 0xFFEEF3FF;
    }

    private int dp(int v) { return (int) (v * act.getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    public void show() {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(18), dp(22), dp(20));
        root.setBackground(round(BG, 24));

        // 标题
        TextView title = new TextView(act);
        title.setText("发现新版本");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT);
        root.addView(title);

        // 图标 + 版本信息
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(16), 0, 0);

        android.widget.ImageView icon = new android.widget.ImageView(act);
        icon.setImageResource(R.mipmap.ic_launcher);
        icon.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        icon.setBackground(null);
        head.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);

        TextView vname = new TextView(act);
        vname.setText("智慧校园 " + info.optString("versionName", ""));
        vname.setTextSize(17);
        vname.setTypeface(Typeface.DEFAULT_BOLD);
        vname.setTextColor(TXT);
        titles.addView(vname);

        TextView vsub = new TextView(act);
        String size = info.optString("size", "");
        String date = info.optString("date", "");
        vsub.setText("当前 " + info.optString("currentVersion", "") +
                (size.isEmpty() ? "" : " · " + size) +
                (date.isEmpty() ? "" : " · " + date));
        vsub.setTextSize(12);
        vsub.setTextColor(SUB);
        vsub.setPadding(0, dp(4), 0, 0);
        titles.addView(vsub);

        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(head);

        // 进度区（默认隐藏）
        LinearLayout progBox = new LinearLayout(act);
        progBox.setOrientation(LinearLayout.VERTICAL);
        progBox.setPadding(0, dp(16), 0, 0);
        progBox.setVisibility(View.GONE);

        LinearLayout progRow = new LinearLayout(act);
        progRow.setOrientation(LinearLayout.HORIZONTAL);
        progRow.setGravity(Gravity.CENTER_VERTICAL);

        tvPercent = new TextView(act);
        tvPercent.setTextSize(13);
        tvPercent.setTypeface(Typeface.DEFAULT_BOLD);
        tvPercent.setTextColor(TXT);
        tvPercent.setText("正在下载 0%");
        progRow.addView(tvPercent, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSize = new TextView(act);
        tvSize.setTextSize(12);
        tvSize.setTextColor(SUB);
        tvSize.setText("0 KB / " + size);
        progRow.addView(tvSize);

        progBox.addView(progRow);

        bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        blp.setMargins(0, dp(8), 0, 0);
        progBox.addView(bar, blp);

        tvTip = new TextView(act);
        tvTip.setTextSize(11);
        tvTip.setTextColor(SUB);
        tvTip.setPadding(0, dp(8), 0, 0);
        tvTip.setText("关掉窗口也会继续下载");
        progBox.addView(tvTip);

        root.addView(progBox);

        // 更新内容
        TextView notesTitle = new TextView(act);
        notesTitle.setText("更新内容");
        notesTitle.setTextSize(13);
        notesTitle.setTypeface(Typeface.DEFAULT_BOLD);
        notesTitle.setTextColor(SUB);
        notesTitle.setPadding(0, dp(18), 0, dp(8));
        root.addView(notesTitle);

        ScrollView sv = new ScrollView(act);
        TextView notes = new TextView(act);
        notes.setText(info.optString("notes", "优化体验，修复已知问题"));
        notes.setTextSize(13.5f);
        notes.setTextColor(NOTES_TXT);
        notes.setLineSpacing(dp(4), 1f);
        notes.setBackground(round(NOTES_BG, 14));
        notes.setPadding(dp(14), dp(14), dp(14), dp(14));
        sv.addView(notes);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        root.addView(sv, slp);

        // 按钮
        LinearLayout btnRow = new LinearLayout(act);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(20), 0, 0);

        TextView cancel = new TextView(act);
        cancel.setText("取消下载");
        cancel.setTextSize(15);
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextColor(TXT);
        cancel.setBackground(round(CANCEL_BG, 16));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        clp.setMargins(0, 0, dp(10), 0);
        cancel.setLayoutParams(clp);
        cancel.setOnClickListener(v -> dismiss());

        TextView go = new TextView(act);
        go.setText("后台下载");
        go.setTextSize(15);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setGravity(Gravity.CENTER);
        int ar = (accent >> 16) & 0xFF, ag = (accent >> 8) & 0xFF, ab = accent & 0xFF;
        double alum = (0.299 * ar + 0.587 * ag + 0.114 * ab) / 255.0;
        go.setTextColor(alum > 0.62 ? 0xFF06211E : Color.WHITE);
        go.setBackground(round(accent, 16));
        go.setLayoutParams(new LinearLayout.LayoutParams(0, dp(50), 1f));
        go.setOnClickListener(v -> startDownload(progBox, go));

        btnRow.addView(cancel);
        btnRow.addView(go);
        root.addView(btnRow);

        dialog = new android.app.Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.45f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }

    private void dismiss() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    private void startDownload(LinearLayout progBox, TextView go) {
        if (downloading) { dismiss(); return; }

        // ① 先检查「安装未知应用」权限
        if (android.os.Build.VERSION.SDK_INT >= 26
                && !act.getPackageManager().canRequestPackageInstalls()) {
            new android.app.AlertDialog.Builder(act)
                    .setTitle("需要安装权限")
                    .setMessage("请允许「智慧校园」安装应用，否则无法自动更新。\n\n"
                            + "路径：设置 → 应用 → 智慧校园 → 安装未知应用")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去设置", (d, w) -> {
                        try {
                            act.startActivity(new android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + act.getPackageName())));
                        } catch (Exception ignored) {}
                    })
                    .show();
            return;
        }

        final String url = info.optString("url", "");
        if (url.isEmpty()) { toast("下载地址为空"); return; }

        downloading = true;
        progBox.setVisibility(View.VISIBLE);
        go.setText("后台运行");
        tvPercent.setText("正在连接…");

        new Thread(() -> {
            java.io.InputStream in = null;
            java.io.FileOutputStream out = null;
            File apk = null;
            try {
                // 加时间戳 + 禁用缓存，避免拿到上次下载的旧包
                String bust = url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(bust).openConnection();
                conn.setUseCaches(false);
                conn.setDefaultUseCaches(false);
                conn.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate");
                conn.setRequestProperty("Pragma", "no-cache");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "YLZY-Autosign");
                conn.connect();
                long total = conn.getContentLength();

                String verName = info.optString("versionName", "new");
                File dir = act.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = act.getCacheDir();
                if (!dir.exists()) dir.mkdirs();
                apk = new File(dir, "智慧校园-" + verName + ".apk");
                if (apk.exists() && !apk.delete()) { /* 忽略 */ }

                in = conn.getInputStream();
                out = new java.io.FileOutputStream(apk);
                byte[] buf = new byte[8192];
                long done = 0;
                int n;
                long lastUi = 0;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastUi > 200 || (total > 0 && done >= total)) {
                        lastUi = nowMs;
                        final long d = done, t = total;
                        ui.post(() -> showProgress(d, t));
                    }
                }
                out.flush();
                out.close();
                out = null;

                // ---- 校验：大小必须与 Content-Length 一致 ----
                long realSize = apk.length();
                if (total > 0 && realSize != total) {
                    final String err = "下载不完整（" + realSize + "/" + total + " 字节），请重试";
                    ui.post(() -> {
                        tvPercent.setText("下载失败");
                        tvTip.setText(err);
                        toast(err);
                        downloading = false;
                    });
                    return;
                }
                // ---- 校验：必须是合法 ZIP（APK 头部 PK\003\004）----
                if (!isValidZip(apk)) {
                    final String err = "安装包校验失败，请重试";
                    ui.post(() -> {
                        tvPercent.setText("下载失败");
                        tvTip.setText(err);
                        toast(err);
                        downloading = false;
                    });
                    return;
                }
                // ---- 校验：下载下来的 APK 版本必须等于 version.json 里的 versionCode ----
                int expectCode = info.optInt("versionCode", 0);
                if (expectCode > 0) {
                    android.content.pm.PackageInfo pi = act.getPackageManager()
                            .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                    long gotCode = 0;
                    String gotName = "";
                    if (pi != null) {
                        gotName = pi.versionName == null ? "" : pi.versionName;
                        if (android.os.Build.VERSION.SDK_INT >= 28) {
                            gotCode = pi.getLongVersionCode();
                        } else {
                            gotCode = pi.versionCode;
                        }
                    }
                    if (gotCode != expectCode) {
                        final String err = gotCode == 0
                                ? "安装包解析失败，请稍后重试"
                                : "下载到的还是旧版本 " + gotName
                                + "，GitHub 缓存还没刷新，请过几分钟再试";
                        ui.post(() -> {
                            tvPercent.setText("下载失败");
                            tvTip.setText(err);
                            toast(err);
                            downloading = false;
                        });
                        return;
                    }
                }
                // ---- 校验：SHA256 必须与 version.json 一致 ----
                String wantSha = info.optString("sha256", "");
                if (!wantSha.isEmpty()) {
                    String gotSha = sha256Hex(apk);
                    if (!wantSha.equalsIgnoreCase(gotSha)) {
                        apk.delete();
                        final String err = "安装包校验失败（SHA256 不一致），请重试";
                        ui.post(() -> {
                            tvPercent.setText("下载失败");
                            tvTip.setText(err);
                            toast(err);
                            downloading = false;
                        });
                        return;
                    }
                }
                // ---- 校验：下载包签名必须与当前 App 一致 ----
                if (!signatureMatches(apk)) {
                    apk.delete();
                    final String err = "安装包签名不一致，拒绝安装";
                    ui.post(() -> {
                        tvPercent.setText("下载失败");
                        tvTip.setText(err);
                        toast(err);
                        downloading = false;
                    });
                    return;
                }

                final long totalBytes = realSize;
                final File apkFinal = apk;
                final String verNew = info.optString("versionName", "");
                final String verCur = info.optString("currentVersion", "");
                ui.post(() -> {
                    tvPercent.setText("下载完成");
                    bar.setProgress(100);
                    tvSize.setText(fmt(totalBytes) + " / " + fmt(totalBytes));
                    tvTip.setText("安装包已保存：" + apkFinal.getName());

                    new android.app.AlertDialog.Builder(act)
                            .setTitle("下载完成")
                            .setMessage((verCur.isEmpty() ? "" : "当前 " + verCur + " → ")
                                    + verNew + "\n" + fmt(totalBytes) + " · 覆盖安装\n\n"
                                    + "安装包：" + apkFinal.getName())
                            .setNegativeButton("稍后", (d, w) -> toast("已保存到 App 下载目录，可稍后手动安装"))
                            .setPositiveButton("立即安装", (d, w) -> installFile(apkFinal))
                            .show();
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                ui.post(() -> {
                    tvPercent.setText("下载失败");
                    tvTip.setText(msg);
                    toast("下载失败：" + msg);
                });
            } finally {
                try { if (in != null) in.close(); } catch (Exception ignored) {}
                try { if (out != null) out.close(); } catch (Exception ignored) {}
            }
        }).start();
    }

    /** 检查文件头是不是 ZIP（APK 是 zip 格式，头两字节 PK） */
    private boolean isValidZip(File f) {
        java.io.FileInputStream fis = null;
        try {
            if (f.length() < 1024) return false;
            fis = new java.io.FileInputStream(f);
            byte[] head = new byte[4];
            if (fis.read(head) != 4) return false;
            return head[0] == 0x50 && head[1] == 0x4B;   // 'P' 'K'
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fis != null) fis.close(); } catch (Exception ignored) {}
        }
    }

    /** 计算文件 SHA256 */
    private static String sha256Hex(File f) {
        java.io.FileInputStream fis = null;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            fis = new java.io.FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            char[] hex = "0123456789abcdef".toCharArray();
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(hex[(b >> 4) & 0xF]);
                sb.append(hex[b & 0xF]);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (fis != null) fis.close(); } catch (Exception ignored) {}
        }
    }

    /** 对比当前 App 与待安装 APK 的签名证书 */
    private boolean signatureMatches(File apk) {
        try {
            android.content.pm.PackageManager pm = act.getPackageManager();
            int flags = android.os.Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo cur = pm.getPackageInfo(act.getPackageName(), flags);
            android.content.pm.PackageInfo next = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (cur == null || next == null) return false;
            java.util.Set<String> a = signerSet(cur);
            java.util.Set<String> b = signerSet(next);
            return !a.isEmpty() && a.equals(b);
        } catch (Throwable t) {
            return false;
        }
    }

    private static java.util.Set<String> signerSet(android.content.pm.PackageInfo pi) {
        java.util.Set<String> set = new java.util.HashSet<>();
        try {
            android.content.pm.Signature[] arr = null;
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.content.pm.SigningInfo si = pi.signingInfo;
                if (si != null) {
                    arr = si.hasMultipleSigners()
                            ? si.getApkContentsSigners()
                            : si.getSigningCertificateHistory();
                }
            } else {
                arr = pi.signatures;
            }
            if (arr != null) {
                for (android.content.pm.Signature s : arr) {
                    set.add(android.util.Base64.encodeToString(s.toByteArray(), android.util.Base64.NO_WRAP));
                }
            }
        } catch (Throwable ignored) {}
        return set;
    }

    private void showProgress(long done, long total) {
        if (total > 0) {
            int pct = (int) (done * 100 / total);
            if (pct > 100) pct = 100;
            bar.setProgress(pct);
            tvPercent.setText("正在下载 " + pct + "%");
            tvSize.setText(fmt(done) + " / " + fmt(total));
        } else {
            tvPercent.setText("正在下载");
            tvSize.setText(fmt(done));
        }
    }

    /** 用自定义 FileProvider 打开安装器 */
    private void installFile(File apk) {
        try {
            if (!signatureMatches(apk)) {
                tvTip.setText("安装包签名不一致，拒绝安装");
                toast("安装包签名不一致，拒绝安装");
                return;
            }
            if (android.os.Build.VERSION.SDK_INT >= 26
                    && !act.getPackageManager().canRequestPackageInstalls()) {
                tvTip.setText("需要允许「安装未知应用」");
                android.content.Intent set = new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + act.getPackageName()));
                set.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(set);
                toast("请打开「允许安装应用」后，再点一次检查更新");
                return;
            }
            Uri uri = ApkFileProvider.uriFor(act, apk);
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception e) {
            tvTip.setText("调起安装失败：" + e.getMessage());
        }
    }

    private String fmt(long bytes) {
        if (bytes <= 0) return "0 KB";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.CHINA, "%.0f KB", bytes / 1024.0);
        return String.format(java.util.Locale.CHINA, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(act, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
