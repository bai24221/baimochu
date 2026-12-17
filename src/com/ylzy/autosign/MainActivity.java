package com.ylzy.autosign;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.view.animation.OvershootInterpolator;
import android.view.animation.DecelerateInterpolator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    // 更新检查多地址兜底：GitHub Pages 国内不稳，失败就试自己的服务器
    private static final String[] UPDATE_URLS = {
        "http://8.160.113.83:8080/version.json",   // 自己的服务器：无缓存、最快
        "http://8.160.113.83/version.json",
        "https://raw.githubusercontent.com/bai24221/baimochu/main/version.json",
        "https://bai24221.github.io/baimochu/version.json",
    };
    // ---- 主题色（运行时从配置加载）----
    private int BG_TOP, BG_BOT, CARD, BLOCK, TXT_MAIN, TXT_SUB, GREEN, BLUE, STROKE, ORANGE, RED;

    // 九套强调色
    private static final int[] ACCENTS = {
            0xFF3FD9C4,  // 青绿
            0xFF4B8CF7,  // 蓝
            0xFFA78BFA,  // 紫
            0xFFFFA940,  // 橙
            0xFFF472B6,  // 粉
            0xFF4ADE80,  // 绿
            0xFFEF4444,  // 红
            0xFF94A3B8,  // 石墨
            0xFFFBBF24,  // 琥珀
    };
    private static final String[] ACCENT_NAMES = {
            "青绿", "蓝", "紫", "橙", "粉", "绿", "红", "石墨", "琥珀"
    };
    // 课程块配色（循环使用）
    private static final int[] COURSE_COLORS = {
            Color.parseColor("#4B8CF7"),   // 蓝
            Color.parseColor("#FFA940"),   // 橙
            Color.parseColor("#A78BFA"),   // 紫
            Color.parseColor("#3FD9C4"),   // 青
            Color.parseColor("#F472B6"),   // 粉
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Api api = new Api();
    private FrameLayout root;
    private FrameLayout contentArea;      // 页面内容区（导航栏之上）
    private LinearLayout navBar;
    private TextView navSchedule, navLearn, navSetup;
    private WebView learnView;
    private int currentTab = 0;           // 0=课表 1=设置
    private String user, pass;
    private boolean loading = false;
    private final List<TextView> marqueeViews = new ArrayList<>();
    private String renderedDay = "";
    private int selectedWeek = 0;   // 0 = 跟随平台当前周
    private int curWeekNo = 0;
    private String curSemesterId = "";

    // ---- 单日课表 ----
    private TextView weekPrevBtn, weekNextBtn, weekText;
    private LinearLayout[] dayCells = new LinearLayout[7];
    private int selectedDay = -1;                       // 0=周一 … 6=周日，-1 表示今天
    private long weekBeginMs = 0;                       // 本周一 00:00
    private int maxWeek = 20;                           // 学期最大周次
    private int shownWeek = 0;                          // 当前正在显示的周次
    private final List<JSONObject> allCourses = new ArrayList<>();  // 每项带 day 字段
    private final Handler dayWatch = new Handler(Looper.getMainLooper());

    private static final String[] DAY_KEYS = {"sunday","monday","tuesday","wednesday","thursday","friday","saturday"};
    private static final String[] DAY_CN = {"周日","周一","周二","周三","周四","周五","周六"};
    // 周一在前
    private static final String[] DAY_KEYS_MON = {"monday","tuesday","wednesday","thursday","friday","saturday","sunday"};
    private static final String[] DAY_CN_MON = {"周一","周二","周三","周四","周五","周六","周日"};

    @Override
    protected void onResume() {
        super.onResume();
        root.postDelayed(() -> {
            for (TextView tv : marqueeViews) { tv.setSelected(false); tv.setSelected(true); }
        }, 200);
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) {
            for (TextView tv : marqueeViews) { tv.setSelected(false); tv.setSelected(true); }
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        applyTheme();
        user = getSharedPreferences("cfg", MODE_PRIVATE).getString("user", "");
        pass = getSharedPreferences("cfg", MODE_PRIVATE).getString("pass", "");
        root = new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BG_TOP, BG_BOT}));
        setContentView(root);

        // ---- 骨架：内容区 + 底部导航 ----
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        contentArea = new FrameLayout(this);
        shell.addView(contentArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        navBar = buildNavBar();
        shell.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));

        root.addView(shell);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(0);   // 深色背景用浅色状态栏图标
            getWindow().setStatusBarColor(BG_TOP);
        }
        showSplash();
        checkUpdate();
    }

    /** 检查更新：拉 version.json，比对 versionCode */
    /** 用户手动点「检查更新」 */
    private void manualCheckUpdate() {
        toast("正在检查更新…");
        new Thread(() -> {
            int local = 0;
            String localName = "";
            try {
                android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                local = pi.versionCode;
                localName = pi.versionName;
            } catch (Exception ignored) {}
            final String ln = localName;

            for (String u : UPDATE_URLS) {
                try {
                    org.json.JSONObject j = Api.getAbs(u);
                    int remote = j.optInt("versionCode", 0);
                    if (remote <= 0) continue;
                    if (remote > local) {
                        String url = j.optString("url", "");
                        if (url.contains("github.io") || url.contains("githubusercontent")) {
                            url = "http://8.160.113.83:8080/app.apk";
                        }
                        j.put("url", url);
                        j.put("currentVersion", ln);
                        final org.json.JSONObject payload = j;
                        ui.post(() -> new UpdateDialog(MainActivity.this, payload).show());
                    } else {
                        ui.post(() -> toast("已是最新版本 " + ln));
                    }
                    return;
                } catch (Exception ignored) {
                    // 换下一个地址
                }
            }
            ui.post(() -> toast("检查失败，网络不通"));
        }).start();
    }

    private void checkUpdate() {
        new Thread(() -> {
            int local = 0;
            String localName = "";
            try {
                android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                local = pi.versionCode;
                localName = pi.versionName;
            } catch (Exception ignored) {}

            for (String u : UPDATE_URLS) {
                try {
                    org.json.JSONObject j = Api.getAbs(u);
                    int remote = j.optInt("versionCode", 0);
                    String url = j.optString("url", "");
                    if (remote <= 0 || remote <= local || url.isEmpty()) return;
                    // 下载地址若指向 GitHub，优先换成服务器地址（更快更稳）
                    if (url.contains("github.io") || url.contains("githubusercontent")) {
                        url = url.replaceAll("https://[^/]+/baimochu/app.apk", "http://8.160.113.83:8080/app.apk");
                        url = url.replaceAll("https://raw\\.githubusercontent\\.com/bai24221/baimochu/main/app.apk", "http://8.160.113.83:8080/app.apk");
                    }
                    j.put("url", url);
                    j.put("currentVersion", localName);
                    final org.json.JSONObject payload = j;
                    ui.post(() -> new UpdateDialog(MainActivity.this, payload).show());
                    return;
                } catch (Exception e) {
                    // 换下一个地址
                }
            }
        }).start();
    }

    /** 根据配置应用主题 */
    private void applyTheme() {
        SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
        int mode = sp.getInt("theme_mode", 2);   // 0=跟随系统 1=浅色 2=深色
        boolean dark;
        if (mode == 0) {
            int ui = getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            dark = (ui == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        } else {
            dark = (mode == 2);
        }
        int accentIdx = sp.getInt("theme_accent", 0);
        int cardPct = sp.getInt("theme_card", 8);       // 4~40

        int a = Math.max(6, Math.min(255, cardPct * 255 / 100));
        if (dark) {
            BG_TOP = 0xFF0A0C10;
            BG_BOT = 0xFF12151C;
            CARD  = (a << 24) | 0x00FFFFFF;
            BLOCK = ((a * 3 / 4) << 24) | 0x00FFFFFF;
            TXT_MAIN = 0xFFF2F5FA;
            TXT_SUB  = 0xFF8B94A3;
            STROKE   = 0x1FFFFFFF;
        } else {
            BG_TOP = 0xFFEEF3FF;
            BG_BOT = 0xFFF7F8FC;
            CARD  = 0xFFFFFFFF;
            BLOCK = 0xFFF1F4FA;
            TXT_MAIN = 0xFF1F2330;
            TXT_SUB  = 0xFF9AA1AE;
            STROKE   = 0xFFE3E8F2;
        }
        int accent = ACCENTS[Math.max(0, Math.min(ACCENTS.length - 1, accentIdx))];
        BLUE = accent;
        GREEN = accent;
        ORANGE = dark ? 0xFFFFA940 : 0xFFE8890C;
        RED = 0xFFFF6B6B;

        // 背景渐变与状态栏同步
        if (root != null) {
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{BG_TOP, BG_BOT}));
        }
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                getWindow().setStatusBarColor(BG_TOP);
            }
        } catch (Exception ignored) {}
    }

    /** 底部导航栏 */
    private LinearLayout buildNavBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(roundRect(Color.parseColor("#0AFFFFFF"), 0, 0));
        bar.setPadding(0, dp(6), 0, dp(6));
        // 顶部一条细线
        bar.setElevation(dp(8));

        navSchedule = navItem("📅", "课表");
        navLearn    = navItem("📚", "学习通");
        navSetup    = navItem("⚙", "设置");
        navSchedule.setOnClickListener(v -> switchTab(0));
        navLearn.setOnClickListener(v -> switchTab(1));
        navSetup.setOnClickListener(v -> switchTab(2));

        bar.addView(navSchedule, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(navLearn,    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(navSetup,    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return bar;
    }

    private TextView navItem(String icon, String label) {
        TextView t = new TextView(this);
        t.setText(icon + "\n" + label);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0, 0.95f);
        t.setTextColor(TXT_SUB);
        return t;
    }

    private void switchTab(int tab) {
        if (currentTab == tab) return;
        // 离开学习通时把 WebView 摘下来，保留实例（不丢登录态）
        if (learnView != null && learnView.getParent() != null) {
            ((ViewGroup) learnView.getParent()).removeView(learnView);
        }
        currentTab = tab;
        if (tab == 0) showSchedule();
        else if (tab == 1) showLearn();
        else showSettings();
    }

    private void refreshNav() {
        if (navSchedule == null) return;
        navSchedule.setTextColor(currentTab == 0 ? BLUE : TXT_SUB);
        navLearn.setTextColor(currentTab == 1 ? BLUE : TXT_SUB);
        navSetup.setTextColor(currentTab == 2 ? BLUE : TXT_SUB);
    }

    /** 启动动画：校徽缩放淡入 → 文字渐显 → 切主界面 */
    private void showSplash() {
        final LinearLayout s = column();
        s.setGravity(Gravity.CENTER);
        s.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.WHITE, BG_TOP, BG_BOT}));

        final ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        int size = dp(112);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        logo.setLayoutParams(lp);
        logo.setAlpha(0f);
        logo.setScaleX(0.55f);
        logo.setScaleY(0.55f);
        s.addView(logo);

        final TextView name = new TextView(this);
        name.setText("智慧校园签到");
        name.setTextSize(22);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(TXT_MAIN);
        name.setGravity(Gravity.CENTER);
        name.setAlpha(0f);
        name.setPadding(0, dp(22), 0, 0);
        s.addView(name);

        final TextView sub = new TextView(this);
        sub.setText("自动签到 · 课表提醒");
        sub.setTextSize(13);
        sub.setTextColor(TXT_SUB);
        sub.setGravity(Gravity.CENTER);
        sub.setAlpha(0f);
        sub.setPadding(0, dp(8), 0, 0);
        s.addView(sub);

        root.addView(s, fullParams());

        logo.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(480)
                .setInterpolator(new OvershootInterpolator(1.15f))
                .start();
        name.animate().alpha(1f).setStartDelay(220).setDuration(400)
                .setInterpolator(new DecelerateInterpolator()).start();
        sub.animate().alpha(1f).setStartDelay(380).setDuration(400)
                .setInterpolator(new DecelerateInterpolator()).start();

        root.postDelayed(() -> {
            if (s.getParent() != null) {
                s.animate().alpha(0f).setDuration(260).start();
            }
            root.postDelayed(() -> {
                root.removeView(s);
                if (user.isEmpty() || pass.isEmpty()) showLogin(); else showSchedule();
            }, 280);
        }, 1350);
    }

    // ================= 设置页 =================
    /** 登录页：App 首次打开、退出登录后都进这里 */
    private void showLogin() {
        currentTab = -1;
        if (navBar != null) navBar.setVisibility(View.GONE);
        refreshNav();
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(22), dp(40), dp(22), dp(20));

        TextView h = new TextView(this);
        h.setText("智慧校园");
        h.setTextSize(26);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(TXT_MAIN);
        col.addView(h);

        TextView sub = new TextView(this);
        sub.setText("填一次学号密码，守护会自动签到");
        sub.setTextSize(13);
        sub.setTextColor(TXT_SUB);
        sub.setPadding(0, dp(6), 0, dp(22));
        col.addView(sub);

        LinearLayout card = card();
        EditText etU = input("学号");
        etU.setText(user);
        card.addView(etU);
        EditText etP = input("密码");
        etP.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etP.setText(pass);
        card.addView(etP);
        col.addView(card);

        Button save = primary("保存并启动守护");
        save.setOnClickListener(v -> {
            String u = etU.getText().toString().trim();
            String p = etP.getText().toString();
            if (u.isEmpty() || p.isEmpty()) { toast("学号密码都要填"); return; }
            user = u; pass = p;
            getSharedPreferences("cfg", MODE_PRIVATE).edit()
                    .putString("user", u).putString("pass", p).putBoolean("relogin", true).apply();
            Intent i = new Intent(this, SignService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            api = new Api();
            showSchedule();
        });
        col.addView(save);

        Button batt = ghost("关闭电池优化（重要）");
        batt.setOnClickListener(v -> askBattery());
        col.addView(batt);

        sv.addView(col);
        contentArea.addView(sv, fullParams());
        refreshNav();
    }

    /** 设置页：版本更新 + 退出登录 */
    private void showSettings() {
        currentTab = 2;
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        refreshNav();
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(22), dp(40), dp(22), dp(20));

        TextView h = new TextView(this);
        h.setText("设置");
        h.setTextSize(26);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(TXT_MAIN);
        col.addView(h);

        String curVer = "";
        try { curVer = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        TextView sub = new TextView(this);
        sub.setText("当前版本 " + curVer + " · 账号 " + (user.isEmpty() ? "未登录" : user));
        sub.setTextSize(13);
        sub.setTextColor(TXT_SUB);
        sub.setPadding(0, dp(6), 0, dp(22));
        col.addView(sub);

        Button appearance = ghost("外观设置");
        appearance.setOnClickListener(v -> showAppearance());
        col.addView(appearance);

        Button checkBtn = ghost("检查更新");
        checkBtn.setTextColor(BLUE);
        checkBtn.setOnClickListener(v -> manualCheckUpdate());
        col.addView(checkBtn);

        Button logout = ghost("退出登录 / 切换账号");
        logout.setTextColor(RED);
        logout.setOnClickListener(v -> confirmLogout());
        col.addView(logout);

        sv.addView(col);
        contentArea.addView(sv, fullParams());
        refreshNav();
    }

    /** 学习通：已登录走原生列表，未登录走网页登录 */
    private void showLearn() {
        currentTab = 1;
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        contentArea.removeAllViews();

        if (learnLoggedIn()) {
            showLearnCourses();
        } else {
            showLearnLogin();
        }
        refreshNav();
    }

    /** 是否已登录学习通（Cookie 里有 _uid 就算） */
    private boolean learnLoggedIn() {
        try {
            String ck = CookieManager.getInstance().getCookie("https://mooc1.chaoxing.com");
            return ck != null && ck.contains("_uid=");
        } catch (Exception e) { return false; }
    }

    /** 未登录：一个按钮，点了开 WebView 登录 */
    private void showLearnLogin() {
        contentArea.removeAllViews();
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(30), dp(60), dp(30), dp(30));

        TextView icon = new TextView(this);
        icon.setText("📚");
        icon.setTextSize(56);
        icon.setGravity(Gravity.CENTER);
        col.addView(icon);

        TextView t = new TextView(this);
        t.setText("登录学习通");
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(16), 0, dp(8));
        col.addView(t);

        TextView sub = new TextView(this);
        sub.setText("用手机号 + 验证码登录，只需一次\n登录后课程和作业直接在这里看");
        sub.setTextSize(13);
        sub.setTextColor(TXT_SUB);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, 0, 0, dp(28));
        col.addView(sub);

        Button go = primary("开始登录");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(200), dp(50));
        go.setLayoutParams(lp);
        go.setOnClickListener(v -> openLearnWeb());
        col.addView(go);

        contentArea.addView(col, fullParams());
    }

    /** 打开学习通网页登录 */
    private void openLearnWeb() {
        contentArea.removeAllViews();
        if (learnView == null) {
            learnView = new WebView(this);
            WebSettings ws = learnView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setDatabaseEnabled(true);
            ws.setAllowFileAccess(true);
            ws.setLoadWithOverviewMode(true);
            ws.setUseWideViewPort(true);
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            ws.setUserAgentString(ws.getUserAgentString().replace("; wv", ""));
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(learnView, true);
            learnView.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    CookieManager.getInstance().flush();
                    // 登录成功后（出现 _uid）自动切到原生列表
                    if (learnLoggedIn()) {
                        ui.postDelayed(() -> { if (currentTab == 1) showLearn(); }, 800);
                    }
                }
            });
            learnView.loadUrl("https://passport2.chaoxing.com/login?fid=&refer=");
        }
        contentArea.addView(learnView, fullParams());
        refreshNav();
    }

    /** 已登录：用 WebView 加载课程页，提取数据后原生渲染 */
    private void showLearnCourses() {
        contentArea.removeAllViews();
        LinearLayout col = column();
        col.setPadding(dp(18), dp(24), dp(18), dp(24));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView t = new TextView(this);
        t.setText("我的课程");
        t.setTextSize(22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView logout = new TextView(this);
        logout.setText("退出");
        logout.setTextSize(13);
        logout.setTextColor(TXT_SUB);
        logout.setOnClickListener(v -> {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
            toast("已退出学习通");
            showLearn();
        });
        head.addView(logout);
        col.addView(head);

        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(12), 0, 0);

        final TextView status = new TextView(this);
        status.setText("正在读取课程…");
        status.setTextSize(13);
        status.setTextColor(TXT_SUB);
        status.setPadding(0, dp(10), 0, dp(10));
        listBox.addView(status);

        col.addView(listBox);
        contentArea.addView(col, fullParams());
        refreshNav();

        loadCoursesFromWeb(status, listBox);
    }

    /** 后台 WebView 打开课程页，注入 JS 提取课程 */
    private void loadCoursesFromWeb(TextView status, LinearLayout listBox) {
        final WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUserAgentString(ws.getUserAgentString().replace("; wv", ""));
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);

        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url.contains("passport") || url.contains("login")) {
                    // 掉登录了
                    status.setText("登录已失效，请退出后重新登录");
                    return;
                }
                injectCourseExtractor(view, status, listBox);
            }
        });
        wv.loadUrl("https://mooc1.chaoxing.com/visit/courses");
    }

    /** 注入 JS：抓页面里所有带 courseid 的链接 */
    private void injectCourseExtractor(WebView wv, TextView status, LinearLayout listBox) {
        String js = "(function(){"
                + "var out=[];var seen={};"
                + "document.querySelectorAll('a[href*=\"courseid=\"]').forEach(function(a){"
                + "  var n=(a.innerText||'').trim().split('\n')[0].trim();"
                + "  var h=a.href||'';"
                + "  if(!n||!h)return;"
                + "  if(seen[h])return; seen[h]=1;"
                + "  out.push({name:n,href:h});"
                + "});"
                + "return JSON.stringify(out);"
                + "})()";

        wv.evaluateJavascript(js, value -> {
            try {
                String raw = value;
                if (raw != null && raw.length() > 1 && raw.startsWith("\"")) {
                    raw = new org.json.JSONTokener(raw).nextValue().toString();
                }
                org.json.JSONArray arr = new org.json.JSONArray(raw == null ? "[]" : raw);
                ui.post(() -> renderCourses(arr, status, listBox));
            } catch (Exception e) {
                status.setText("解析失败：" + e.getMessage());
            }
        });
    }

    private void renderCourses(org.json.JSONArray arr, TextView status, LinearLayout listBox) {
        listBox.removeAllViews();
        if (arr == null || arr.length() == 0) {
            status2(listBox, "没读到课程。可能是页面结构变了，或课程页还没加载完。");
            return;
        }
        status.setVisibility(View.GONE);

        int colors = COURSE_COLORS.length;
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String name = o.optString("name");
            final String href = o.optString("href", "");
            final int accent = COURSE_COLORS[i % colors];

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundRect(CARD, 14, 0));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, dp(5), 0, dp(5));
            card.setPadding(dp(14), dp(16), dp(14), dp(16));
            card.setLayoutParams(clp);

            View bar = new View(this);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), dp(26));
            blp.setMargins(0, 0, dp(12), 0);
            bar.setLayoutParams(blp);
            bar.setBackground(roundRect(accent, 2, 0));
            card.addView(bar);

            TextView nm = new TextView(this);
            nm.setText(name);
            nm.setTextSize(15);
            nm.setTypeface(Typeface.DEFAULT_BOLD);
            nm.setTextColor(TXT_MAIN);
            nm.setMaxLines(2);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(nm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView arrow = new TextView(this);
            arrow.setText("›");
            arrow.setTextSize(20);
            arrow.setTextColor(TXT_SUB);
            card.addView(arrow);

            card.setOnClickListener(v -> openCourseInWeb(href, name));
            listBox.addView(card);
        }
    }

    private void status2(LinearLayout box, String msg) {
        TextView v = new TextView(this);
        v.setText(msg);
        v.setTextSize(13);
        v.setTextColor(TXT_SUB);
        v.setPadding(0, dp(16), 0, dp(16));
        box.addView(v);
    }

    /** 用 WebView 打开课程详情 */
    private void openCourseInWeb(String url, String title) {
        contentArea.removeAllViews();
        LinearLayout col = column();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(14), dp(14), dp(14), dp(10));

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(TXT_MAIN);
        back.setGravity(Gravity.CENTER);
        back.setBackground(roundRect(CARD, 20, 0));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        back.setOnClickListener(v -> showLearn());
        head.addView(back);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        head.addView(t);
        col.addView(head);

        WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setUserAgentString(ws.getUserAgentString().replace("; wv", ""));
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
        wv.setWebViewClient(new WebViewClient());
        wv.loadUrl(url);
        col.addView(wv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentArea.addView(col, fullParams());
    }

    /** 外观设置：深浅色 / 配色 / 卡片浓度 */
    private void showAppearance() {
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(20), dp(28), dp(20), dp(24));

        // 顶部：返回 + 标题
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(TXT_MAIN);
        back.setGravity(Gravity.CENTER);
        back.setBackground(roundRect(CARD, 22, 0));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        back.setOnClickListener(v -> showSettings());
        head.addView(back);

        TextView title = new TextView(this);
        title.setText("外观设置");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT_MAIN);
        title.setPadding(dp(14), 0, 0, 0);
        head.addView(title);
        col.addView(head);

        final SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
        int mode = sp.getInt("theme_mode", 2);
        int accentIdx = sp.getInt("theme_accent", 0);
        int card = sp.getInt("theme_card", 8);

        // ---------- 深浅色 ----------
        col.addView(sectionLabel("深浅色"));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] modeNames = {"跟随系统", "始终浅色", "始终深色"};
        for (int i = 0; i < 3; i++) {
            final int m = i;
            TextView b = chip(modeNames[i], mode == i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            lp.setMargins(0, 0, dp(8), 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> {
                sp.edit().putInt("theme_mode", m).apply();
                applyTheme();
                showAppearance();
            });
            modeRow.addView(b);
        }
        col.addView(modeRow);

        // ---------- 配色 ----------
        col.addView(sectionLabel("配色"));
        LinearLayout colorWrap = new LinearLayout(this);
        colorWrap.setOrientation(LinearLayout.VERTICAL);
        for (int row = 0; row < 2; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 5; c++) {
                final int idx = row * 5 + c;
                if (idx >= ACCENTS.length) { line.addView(new View(this),
                        new LinearLayout.LayoutParams(0, 1, 1f)); continue; }
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                clp.setMargins(0, 0, 0, dp(12));
                cell.setLayoutParams(clp);

                TextView dot = new TextView(this);
                dot.setBackground(roundRect(ACCENTS[idx], 18, 0));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(34), dp(34));
                dot.setLayoutParams(dlp);
                if (idx == accentIdx) {
                    dot.setText("✓");
                    dot.setTextColor(Color.WHITE);
                    dot.setTextSize(16);
                    dot.setGravity(Gravity.CENTER);
                }
                cell.addView(dot);

                TextView nm = new TextView(this);
                nm.setText(ACCENT_NAMES[idx]);
                nm.setTextSize(10);
                nm.setTextColor(idx == accentIdx ? ACCENTS[idx] : TXT_SUB);
                nm.setGravity(Gravity.CENTER);
                nm.setPadding(0, dp(5), 0, 0);
                cell.addView(nm);

                cell.setOnClickListener(v -> {
                    sp.edit().putInt("theme_accent", idx).apply();
                    applyTheme();
                    showAppearance();
                });
                line.addView(cell);
            }
            colorWrap.addView(line);
        }
        col.addView(colorWrap);

        // ---------- 卡片浓度 ----------
        col.addView(sectionLabel("卡片浓度"));
        LinearLayout cardRow = new LinearLayout(this);
        cardRow.setOrientation(LinearLayout.HORIZONTAL);
        cardRow.setGravity(Gravity.CENTER_VERTICAL);

        android.widget.SeekBar seek = new android.widget.SeekBar(this);
        seek.setMax(32);          // 4% ~ 36%
        seek.setProgress(Math.max(0, card - 4));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        seek.setLayoutParams(slp);
        cardRow.addView(seek);

        final TextView cardVal = new TextView(this);
        cardVal.setText(card + "%");
        cardVal.setTextSize(13);
        cardVal.setTextColor(TXT_MAIN);
        cardVal.setPadding(dp(12), 0, 0, 0);
        cardRow.addView(cardVal);
        col.addView(cardRow);

        seek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                cardVal.setText((p + 4) + "%");
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {
                sp.edit().putInt("theme_card", sb.getProgress() + 4).apply();
                applyTheme();
                showAppearance();
            }
        });

        TextView hint = new TextView(this);
        hint.setText("卡片浓度越高，深色背景上的层次越明显");
        hint.setTextSize(11);
        hint.setTextColor(TXT_SUB);
        hint.setPadding(0, dp(10), 0, 0);
        col.addView(hint);

        sv.addView(col);
        contentArea.addView(sv, fullParams());
    }

    private TextView sectionLabel(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(13);
        v.setTextColor(TXT_SUB);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(22), 0, dp(10));
        return v;
    }

    private TextView chip(String text, boolean selected) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(13);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(selected ? Color.parseColor("#06211E") : TXT_MAIN);
        v.setBackground(roundRect(selected ? BLUE : CARD, 12, 0));
        if (selected) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    /** 退出登录：清账号 + 停守护 + 回登录页 */
    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出登录")
                .setMessage("将清除保存的学号密码，并停止自动签到守护。\n下次打开 App 需要重新填写。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确定退出", (d, w) -> {
                    try { stopService(new Intent(this, SignService.class)); } catch (Exception ignored) {}
                    getSharedPreferences("cfg", MODE_PRIVATE).edit().clear().apply();
                    user = ""; pass = "";
                    api = new Api();
                    toast("已退出登录");
                    showLogin();
                })
                .show();
    }

    // ================= 课表页 =================
    private void showSchedule() {
        currentTab = 0;
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        refreshNav();
        contentArea.removeAllViews();
        LinearLayout page = column();

        // 顶栏
        FrameLayout bar = new FrameLayout(this);
        bar.setPadding(dp(14), dp(18), dp(14), dp(10));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        View leftSpacer = new View(this);
        leftSpacer.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        titleRow.addView(leftSpacer);

        TextView t = new TextView(this);
        t.setText("课表");
        t.setTextSize(19);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        t.setLayoutParams(tlp);
        titleRow.addView(t);

        // 右上角留空，仅用于让标题保持居中
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        titleRow.addView(spacer);

        bar.addView(titleRow);
        page.addView(bar);

        final TextView pullHint = new TextView(this);
        pullHint.setText("↓ 松开刷新");
        pullHint.setTextSize(13);
        pullHint.setTextColor(BLUE);
        pullHint.setGravity(Gravity.CENTER);
        pullHint.setPadding(0, dp(10), 0, dp(10));
        pullHint.setVisibility(View.GONE);
        page.addView(pullHint);

        final ScrollView sv = new ScrollView(this);
        LinearLayout content = column();
        content.setPadding(dp(14), dp(6), dp(14), dp(24));

        // ---------- 周次切换行 ----------
        LinearLayout weekBar = new LinearLayout(this);
        weekBar.setOrientation(LinearLayout.HORIZONTAL);
        weekBar.setGravity(Gravity.CENTER_VERTICAL);
        weekBar.setPadding(dp(4), dp(4), dp(4), dp(6));

        weekPrevBtn = new TextView(this);
        weekPrevBtn.setText("‹");
        weekPrevBtn.setTextSize(24);
        weekPrevBtn.setGravity(Gravity.CENTER);
        weekPrevBtn.setTextColor(BLUE);
        weekPrevBtn.setBackground(roundRect(CARD, 20, 0));
        weekPrevBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        weekPrevBtn.setOnClickListener(v -> switchWeek(-1));

        weekText = new TextView(this);
        weekText.setTextSize(16);
        weekText.setTextColor(TXT_MAIN);
        weekText.setTypeface(Typeface.DEFAULT_BOLD);
        weekText.setGravity(Gravity.CENTER);
        weekText.setText("加载中…");
        weekText.setOnClickListener(v -> pickWeek());
        weekText.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        weekNextBtn = new TextView(this);
        weekNextBtn.setText("›");
        weekNextBtn.setTextSize(24);
        weekNextBtn.setGravity(Gravity.CENTER);
        weekNextBtn.setTextColor(BLUE);
        weekNextBtn.setBackground(roundRect(CARD, 20, 0));
        weekNextBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        weekNextBtn.setOnClickListener(v -> switchWeek(1));

        weekBar.addView(weekPrevBtn);
        weekBar.addView(weekText);
        weekBar.addView(weekNextBtn);
        content.addView(weekBar);

        // ---------- 一周日期横条 ----------
        LinearLayout dayBar = new LinearLayout(this);
        dayBar.setOrientation(LinearLayout.HORIZONTAL);
        dayBar.setPadding(0, 0, 0, dp(6));

        for (int i = 0; i < 7; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(2), dp(7), dp(2), dp(7));
            cell.setBackground(roundRect(Color.parseColor("#00000000"), 12, 0));

            TextView wd = new TextView(this);
            wd.setText(DAY_CN_MON[i]);
            wd.setTextSize(11);
            wd.setTextColor(TXT_SUB);
            wd.setGravity(Gravity.CENTER);
            wd.setTag("wd");
            cell.addView(wd);

            TextView dd = new TextView(this);
            dd.setText("—");
            dd.setTextSize(15);
            dd.setTypeface(Typeface.DEFAULT_BOLD);
            dd.setTextColor(TXT_MAIN);
            dd.setGravity(Gravity.CENTER);
            dd.setPadding(0, dp(2), 0, 0);
            dd.setTag("dd");
            cell.addView(dd);

            cell.setOnClickListener(v -> { selectedDay = idx; renderDay(null, todayBoxRef); });
            dayBar.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            dayCells[i] = cell;
        }
        content.addView(dayBar);

        // 主卡片
        LinearLayout mainCard = card();
        mainCard.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(this);
        label.setText("🎓  课表签到");
        label.setTextSize(13);
        label.setTextColor(TXT_SUB);
        labelRow.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tip = new TextView(this);
        tip.setText("下拉可刷新");
        tip.setTextSize(11);
        tip.setTextColor(Color.parseColor("#B9C2D0"));
        labelRow.addView(tip);
        mainCard.addView(labelRow);

        TextView head = new TextView(this);
        head.setTextSize(16);
        head.setTextColor(TXT_MAIN);
        head.setPadding(0, dp(10), 0, dp(12));
        head.setText("加载中…");
        mainCard.addView(head);

        LinearLayout todayBox = new LinearLayout(this);
        todayBox.setOrientation(LinearLayout.VERTICAL);
        mainCard.addView(todayBox);

        content.addView(mainCard);

        sv.addView(content);

        final float[] startY = {0};
        final boolean[] armed = {false};
        sv.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    startY[0] = e.getY();
                    armed[0] = sv.getScrollY() == 0;
                    pullHint.setVisibility(View.GONE);
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (armed[0] && sv.getScrollY() == 0) {
                        float dy = e.getY() - startY[0];
                        pullHint.setVisibility(dy > dp(70) ? View.VISIBLE : View.GONE);
                    } else {
                        pullHint.setVisibility(View.GONE);
                    }
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (pullHint.getVisibility() == View.VISIBLE) {
                        pullHint.setVisibility(View.GONE);
                        api = new Api();
                        toast("刷新中…");
                        showSchedule();
                    }
                    break;
            }
            return false;
        });

        page.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        contentArea.addView(page, fullParams());
        refreshNav();

        loadSchedule(head, todayBox);

        // 跨天/跨周自动重载：每分钟检查日期是否变了
        dayWatch.removeCallbacksAndMessages(null);
        final Runnable watcher = new Runnable() {
            @Override public void run() {
                String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
                if (!renderedDay.isEmpty() && !today.equals(renderedDay)) {
                    api = new Api();
                    showSchedule();
                    return;
                }
                dayWatch.postDelayed(this, 60_000);
            }
        };
        dayWatch.postDelayed(watcher, 60_000);
    }

    private void loadSchedule(TextView head, LinearLayout todayBox) {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            try {
                if (!api.hasToken()) {
                    JSONObject r = api.login(user, pass);
                    JSONObject d = r.optJSONObject("data");
                    if (d == null || d.optString("access_token", "").isEmpty()) {
                        ui.post(() -> head.setText("登录失败：" + r.optString("msg")));
                        loading = false;
                        return;
                    }
                }
                JSONObject wk = api.currentWeek().optJSONObject("data");
                String sid = wk.optString("semesterId");
                int curWeek = wk.optInt("week");
                int week = selectedWeek > 0 ? selectedWeek : curWeek;
                curWeekNo = curWeek;
                curSemesterId = sid;
                if (selectedWeek <= 0) selectedWeek = curWeek;
                shownWeek = week;

                JSONObject td = api.timetable(sid, week).optJSONObject("data");
                JSONArray periods = td.optJSONArray("periods");
                JSONArray limits = td.optJSONObject("timetable") != null
                        ? td.optJSONObject("timetable").optJSONArray("periodLimits") : null;

                Date now = new Date();
                long beginMs = parseDateOnly(wk.optString("beginDate"));
                if (beginMs == 0) beginMs = now.getTime() - (now.getDay() == 0 ? 6 : now.getDay() - 1) * 86400000L;
                weekBeginMs = beginMs + (long) (week - curWeek) * 7L * 86400000L;

                allCourses.clear();
                for (int d = 0; d < 7; d++) {
                    String k = DAY_KEYS_MON[d];
                    for (int i = 0; i < periods.length(); i++) {
                        JSONObject cell = periods.optJSONObject(i).optJSONObject(k);
                        if (cell == null || cell.optJSONObject("course") == null) continue;
                        JSONObject item = new JSONObject();
                        item.put("day", d);
                        item.put("num", i + 1);
                        item.put("name", cell.optJSONObject("course").optString("label"));
                        JSONArray rooms = cell.optJSONArray("rooms");
                        item.put("room", rooms != null && rooms.length() > 0
                                ? rooms.optJSONObject(0).optString("label") : "-");
                        item.put("time", periodTime(limits, i));
                        item.put("activityId", cell.optString("activityId", ""));
                        item.put("signed", cell.optBoolean("signed", false));
                        allCourses.add(item);
                    }
                }

                // 今天额外查签到窗口（用于「未签到」按钮和窗口时间）
                boolean isCurWeek = (week == curWeek);
                if (isCurWeek) {
                    int todayIdx = (now.getDay() + 6) % 7;   // 周一=0
                    for (JSONObject it : allCourses) {
                        if (it.optInt("day") != todayIdx) continue;
                        String aid = it.optString("activityId");
                        if (aid.isEmpty()) continue;
                        JSONObject pre = api.preInfo(aid).optJSONObject("data");
                        if (pre == null) continue;
                        it.put("status", pre.optString("status", ""));
                        it.put("begin", pre.optString("beginTime", ""));
                        it.put("end", pre.optString("endTime", ""));
                        it.put("checkIn", pre.optString("checkInTime", ""));
                        JSONArray coords = pre.optJSONArray("coordinates");
                        if (coords != null && coords.length() > 0) {
                            JSONObject c0 = coords.optJSONObject(0);
                            it.put("lat", c0.optDouble("latitude", 0));
                            it.put("lng", c0.optDouble("longitude", 0));
                        }
                    }
                }

                if (selectedDay < 0) selectedDay = (now.getDay() + 6) % 7;
                ui.post(() -> renderDay(head, todayBox));
            } catch (Exception e) {
                ui.post(() -> head.setText("加载失败：" + e.getMessage()));
            }
            loading = false;
        }).start();
    }

    /** 切换周次：dir = -1 上一周，+1 下一周 */
    private void switchWeek(int dir) {
        int cur = selectedWeek > 0 ? selectedWeek : curWeekNo;
        int target = cur + dir;
        if (target < 1) { toast("已经是第 1 周"); return; }
        if (target > maxWeek) { toast("已经是最后一周"); return; }
        selectedWeek = target;
        api = new Api();
        showSchedule();
    }

    private LinearLayout todayBoxRef = null;

    /** 渲染指定的一天（周次统一取 shownWeek） */
    private void renderDay(TextView head, LinearLayout todayBox) {
        if (todayBox == null) return;
        todayBoxRef = todayBox;
        if (head != null) todayBoxHeadRef = head;
        final TextView headView = todayBoxHeadRef;

        Date now = new Date();
        long dayMs = weekBeginMs + (long) selectedDay * 86400000L;
        Date dd = new Date(dayMs);
        boolean isToday = (dayMs == dayStartOf(now.getTime()));

        // ---- 周次文字 ----
        if (weekText != null) {
            boolean isCurWeek = (shownWeek == curWeekNo);
            weekText.setText("第 " + shownWeek + " 周" + (isCurWeek ? "（本周）" : ""));
        }
        if (weekPrevBtn != null) weekPrevBtn.setAlpha(shownWeek <= 1 ? 0.3f : 1f);
        if (weekNextBtn != null) weekNextBtn.setAlpha(shownWeek >= maxWeek ? 0.3f : 1f);

        // ---- 日期横条 ----
        for (int i = 0; i < 7; i++) {
            LinearLayout cell = dayCells[i];
            if (cell == null) continue;
            long ms = weekBeginMs + (long) i * 86400000L;
            Date cd = new Date(ms);
            TextView wd = (TextView) cell.findViewWithTag("wd");
            TextView ddv = (TextView) cell.findViewWithTag("dd");
            if (wd != null) wd.setText(DAY_CN_MON[i]);
            if (ddv != null) ddv.setText(String.valueOf(cd.getDate()));

            boolean sel = (i == selectedDay);
            boolean today = (ms == dayStartOf(System.currentTimeMillis()));
            if (sel) {
                cell.setBackground(roundRect(BLUE, 12, 0));
                if (wd != null) wd.setTextColor(Color.parseColor("#06211E"));
                if (ddv != null) ddv.setTextColor(Color.parseColor("#06211E"));
            } else if (today) {
                cell.setBackground(roundRect(Color.parseColor("#1F3FD9C4"), 12, 0));
                if (wd != null) wd.setTextColor(BLUE);
                if (ddv != null) ddv.setTextColor(BLUE);
            } else {
                cell.setBackground(roundRect(Color.parseColor("#00000000"), 12, 0));
                if (wd != null) wd.setTextColor(TXT_SUB);
                if (ddv != null) ddv.setTextColor(TXT_MAIN);
            }
        }

        List<JSONObject> list = new ArrayList<>();
        for (JSONObject it : allCourses) if (it.optInt("day") == selectedDay) list.add(it);

        if (headView != null) {
            headView.setText(isToday ? "今日 " + list.size() + " 门" : "共 " + list.size() + " 门");
        }

        todayBox.removeAllViews();
        marqueeViews.clear();

        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(isToday ? "今天没课，休息吧" : "这天没课");
            empty.setTextSize(14);
            empty.setTextColor(TXT_SUB);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(24), 0, dp(24));
            todayBox.addView(empty);
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(BLOCK, 16, 0));
        box.setPadding(dp(6), dp(6), dp(6), dp(6));

        int colorIdx = 0;
        for (JSONObject it : list) {
            int accent = COURSE_COLORS[colorIdx % COURSE_COLORS.length];
            colorIdx++;

            LinearLayout wrap = new LinearLayout(this);
            wrap.setOrientation(LinearLayout.HORIZONTAL);
            wrap.setGravity(Gravity.CENTER_VERTICAL);
            wrap.setBackground(roundRect(Color.parseColor("#0DFFFFFF"), 12, 0));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.setMargins(0, dp(3), 0, dp(3));
            wrap.setLayoutParams(wlp);

            View colorBar = new View(this);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), dp(28));
            barLp.setMargins(dp(8), 0, dp(2), 0);
            colorBar.setLayoutParams(barLp);
            colorBar.setBackground(roundRect(accent, 2, 0));
            wrap.addView(colorBar);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(11), dp(10), dp(11));

            LinearLayout left = column();
            TextView name = new TextView(this);
            name.setText(it.optString("name"));
            name.setTextSize(15);
            name.setTextColor(TXT_MAIN);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            left.addView(name);

            TextView sub = new TextView(this);
            sub.setText("第" + it.optInt("num") + "节 " + it.optString("time") + " · " + it.optString("room"));
            sub.setTextSize(12);
            sub.setTextColor(TXT_SUB);
            sub.setPadding(0, dp(3), 0, 0);
            sub.setSingleLine(true);
            sub.setHorizontallyScrolling(true);
            sub.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            sub.setMarqueeRepeatLimit(-1);
            sub.setSelected(true);
            marqueeViews.add(sub);
            left.addView(sub);
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // ---- 右侧状态 ----
            TextView st = new TextView(this);
            st.setTextSize(13);
            String status = it.optString("status", "");
            boolean signed = it.optBoolean("signed", false);
            long begin = parseTime(it.optString("begin"));
            long end = parseTime(it.optString("end"));
            String checkIn = it.optString("checkIn", "");

            boolean done = "NORMAL".equals(status) || "LATE".equals(status)
                    || "COMPENSATE".equals(status) || signed;
            long nowMs = System.currentTimeMillis();

            if (done) {
                st.setText("已签到");
                st.setTextColor(GREEN);
            } else if (isToday && begin > 0 && nowMs < begin) {
                st.setText("—");
                st.setTextColor(Color.parseColor("#C5CCD8"));
            } else if (isToday && begin > 0 && nowMs >= begin && nowMs <= end) {
                // 窗口内：可点击签到
                st.setText("立即签到");
                st.setTextColor(Color.WHITE);
                st.setTypeface(Typeface.DEFAULT_BOLD);
                st.setBackground(roundRect(GREEN, 14, 0));
                st.setPadding(dp(14), dp(7), dp(14), dp(7));
                final String aid = it.optString("activityId");
                final String cname = it.optString("name");
                final double lat = it.optDouble("lat", 0);
                final double lng = it.optDouble("lng", 0);
                st.setOnClickListener(v -> doSign(aid, cname, lat, lng));
                row.addView(st);
                wrap.addView(row, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                box.addView(wrap);
                continue;
            } else if (isToday && begin > 0) {
                st.setText("未签到");
                st.setTextColor(Color.parseColor("#E8890C"));
            } else {
                st.setText("—");
                st.setTextColor(Color.parseColor("#C5CCD8"));
            }
            st.setPadding(dp(8), 0, 0, 0);
            row.addView(st);
            wrap.addView(row, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(wrap);
        }
        todayBox.addView(box);

        root.postDelayed(() -> {
            for (TextView tv : marqueeViews) { tv.setSelected(false); tv.setSelected(true); }
        }, 120);
    }

    private TextView todayBoxHeadRef = null;

    private long dayStartOf(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private void pickWeek() {
        new Thread(() -> {
            try {
                String sid = curSemesterId;
                if (sid == null || sid.isEmpty()) {
                    JSONObject wk = api.currentWeek().optJSONObject("data");
                    sid = wk.optString("semesterId");
                }
                JSONArray arr = api.weekOptions(sid).optJSONArray("data");
                int min = Integer.MAX_VALUE, max = 0;
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        int w = arr.optJSONObject(i).optInt("week", 0);
                        if (w > 0) { if (w < min) min = w; if (w > max) max = w; }
                    }
                }
                if (max == 0) { min = 1; max = 20; }
                maxWeek = max;
                final int fmin = min, fmax = max;
                ui.post(() -> showWeekPicker(fmin, fmax));
            } catch (Exception e) {
                ui.post(() -> toast("周次加载失败：" + e.getMessage()));
            }
        }).start();
    }

    private void showWeekPicker(int min, int max) {
        final NumberPicker np = new NumberPicker(this);
        np.setMinValue(min);
        np.setMaxValue(max);
        np.setValue(selectedWeek > 0 ? selectedWeek : Math.max(min, Math.min(max, curWeekNo)));
        np.setWrapSelectorWheel(false);
        np.setFormatter(v -> "第 " + v + " 周");

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("请选择周次")
                .setView(np)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认", (d, w) -> {
                    selectedWeek = np.getValue();
                    api = new Api();
                    showSchedule();
                })
                .create();
        dlg.show();
    }

    /** 手动签到 */
    private void doSign(String activityId, String course, double lat, double lng) {
        if (activityId == null || activityId.isEmpty()) { toast("缺少活动ID"); return; }
        toast("正在签到 " + course + " …");
        new Thread(() -> {
            try {
                org.json.JSONObject r = api.checkIn(activityId, course, lat, lng);
                boolean ok = r.optBoolean("success", false) || "0".equals(r.optString("status"));
                String msg = r.optString("msg", "");
                ui.post(() -> {
                    if (ok) {
                        toast("签到成功：" + course);
                        api = new Api();
                        showSchedule();          // 刷新页面
                    } else {
                        toast("签到失败：" + msg);
                    }
                });
            } catch (Exception e) {
                ui.post(() -> toast("签到出错：" + e.getMessage()));
            }
        }).start();
    }

    private long parseDateOnly(String s) {
        if (s == null || s.length() < 10) return 0;
        try { return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).parse(s.substring(0, 10)).getTime(); }
        catch (Exception e) { return 0; }
    }

    private String periodTime(JSONArray limits, int i) {
        if (limits == null || i >= limits.length()) return "";
        JSONObject pt = limits.optJSONObject(i).optJSONObject("periodTime");
        if (pt == null) return "";
        return pt.optString("timeStr", "").replace(',', '-');
    }

    private TextView thCell(String s, float w) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(12);
        v.setTextColor(TXT_SUB);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w));
        return v;
    }

    private TextView tdCell(String s, float w, boolean highlight) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(13);
        v.setTextColor(highlight ? TXT_MAIN : Color.parseColor("#4A5160"));
        if (highlight) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setSingleLine(true);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w));
        return v;
    }

    private long parseTime(String s) {
        if (s == null || s.length() < 19) return 0;
        try { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).parse(s).getTime(); }
        catch (Exception e) { return 0; }
    }

    // ================= 小组件 =================
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout card() {
        LinearLayout l = column();
        l.setBackground(roundRect(CARD, 20, 0));
        l.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(14));
        l.setLayoutParams(lp);
        l.setElevation(dp(2));
        return l;
    }

    private EditText input(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(16);
        e.setTextColor(TXT_MAIN);
        e.setHintTextColor(TXT_SUB);
        e.setBackgroundTintList(android.content.res.ColorStateList.valueOf(BLUE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(8));
        e.setLayoutParams(lp);
        return e;
    }

    private Button primary(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor("#06211E"));
        b.setBackground(roundRect(BLUE, 14, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.setMargins(0, dp(6), 0, dp(10));
        b.setLayoutParams(lp);
        return b;
    }

    private Button ghost(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setTextColor(TXT_MAIN);
        b.setBackground(roundRect(CARD, 14, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lp.setMargins(0, 0, 0, dp(10));
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable roundRect(int color, int radiusDp, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        // 深色主题：半透明填充时自动加一层微弱描边，模拟玻璃边缘
        int alpha = Color.alpha(color);
        if (strokeDp > 0) {
            g.setStroke(dp(strokeDp), STROKE);
        } else if (alpha > 0 && alpha < 255) {
            g.setStroke(dp(1), STROKE);
        }
        return g;
    }

    private FrameLayout.LayoutParams fullParams() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void askBattery() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                    toast("已经在白名单里");
                    return;
                }
            }
            // 跳系统「电池优化」列表，用户自己找到本应用设为「不优化」
            // 这样无需申请 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 敏感权限
            Intent i = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            startActivity(i);
            toast("在列表里找到「智慧校园签到」，选「不优化」");
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {}
            toast("请到设置 → 电池 → 应用耗电管理里允许后台运行");
        }
    }

    @Override
    public void onBackPressed() {
        if (currentTab == 1 && learnView != null && learnView.canGoBack()) {
            learnView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (learnView != null) {
            try {
                CookieManager.getInstance().flush();
                learnView.destroy();
            } catch (Exception ignored) {}
        }
        dayWatch.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
