package com.ylzy.autosign;

import android.app.Activity;
import android.app.AlertDialog;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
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
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.os.Message;
import android.webkit.PermissionRequest;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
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
    // 更新检查多地址兜底：GitHub raw 失败就试 GitHub Pages
    private static final String[] UPDATE_URLS = {
        "https://raw.githubusercontent.com/bai24221/baimochu/main/version.json",  // 无 CDN 缓存，首选
        "https://bai24221.github.io/baimochu/version.json",                       // Pages 备用
        "https://ghproxy.net/https://raw.githubusercontent.com/bai24221/baimochu/main/version.json",
        "https://gh-proxy.com/https://raw.githubusercontent.com/bai24221/baimochu/main/version.json",
        "https://github.moeyy.xyz/https://raw.githubusercontent.com/bai24221/baimochu/main/version.json",
    };
    // ---- 主题色（运行时从配置加载）----
    private int BG_TOP, BG_BOT, CARD, BLOCK, TXT_MAIN, TXT_SUB, GREEN, BLUE, STROKE, ORANGE, RED;
    private boolean isDark = true;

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

    public static volatile boolean foreground = false;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private boolean uiAlive() {
        return !isFinishing() && !isDestroyed();
    }

    private void postUi(Runnable r) {
        if (!uiAlive()) return;
        ui.post(() -> { if (uiAlive()) r.run(); });
    }

    private void postUiDelayed(Runnable r, long ms) {
        if (!uiAlive()) return;
        ui.postDelayed(() -> { if (uiAlive()) r.run(); }, ms);
    }
    private Api api = new Api();
    private FrameLayout root;
    private FrameLayout contentArea;      // 页面内容区（导航栏之上）
    private LinearLayout navBar;
    private TextView navHome, navSchedule, navLearn, navExpress, navSetup;
    private TextView dayStatus;
    private TextView weekBtn;
    private java.util.List<Object[]> homeWorksCache = null;
    private java.util.List<String[]> todayCoursesCache = null;
    private LinearLayout homeTodayBox = null;
    private String homeDayKey = "";
    private java.util.List<CxApi.Course> cxCoursesCache = null;
    /** 学习通页面返回栈：每进入一层子页，压入上一级的重建动作 */
    private final java.util.ArrayDeque<Runnable> cxBack = new java.util.ArrayDeque<>();
    private String tomorrowCache = null;
    private int cachedDayIdx = -1;
    private String renderedDay = "";
    private LinearLayout todayBoxRef = null;
    private TextView todayBoxHeadRef = null;

    private WebView learnView;
    private WebView webViewRef;   // openInWeb 打开的那个
    private CxApi cxApi;
    private ValueCallback<android.net.Uri[]> pendingFileChooser;
    private boolean learnJumped = false;
    private boolean nameFetching = false;
    private boolean fitApplied = false;

    /** 判断是不是课程详情页（这类页面是 PC 版式） */
    private boolean isCoursePage(String url) {
        if (url == null) return false;
        return url.contains("studentstudy")
                || url.contains("mycourse/studentcourse")
                || url.contains("knowledge/cards")
                || url.contains("work/selectWorkQuestionYiPiYue");
    }

    /** 课程页：量出页宽，按比例缩放，让它整页可见 */
    private void fitCoursePage(WebView wv) {
        String js = "(function(){var d=document.documentElement,b=document.body;"
                + "return String(Math.max(d?d.scrollWidth:0,d?d.clientWidth:0,b?b.scrollWidth:0)||0);})()";
        wv.evaluateJavascript(js, raw -> {
            try {
                String v = raw == null ? "0" : raw.replace("\"", "").trim();
                float pageW = Float.parseFloat(v);
                float density = getResources().getDisplayMetrics().density;
                float screenDp = getResources().getDisplayMetrics().widthPixels / density;
                if (density <= 0 || screenDp <= 0 || pageW <= screenDp + 4) {
                    fitApplied = true;
                    return;
                }
                int percent = (int) (screenDp * 100f / pageW);
                percent = Math.max(45, Math.min(100, percent));
                fitApplied = true;
                wv.setInitialScale(percent);
                String cur = wv.getUrl();
                if (cur != null) wv.loadUrl(cur);
            } catch (Exception ignored) {
                fitApplied = true;
            }
        });
    }

    /** 让图片不拦截点击（学习通课程卡片的图片是独立点击区） */
    private static final String JS_NO_IMG_TAP =
            "(function(){"
          + "if(document.getElementById('dsh-noimg'))return;"
          + "var st=document.createElement('style');st.id='dsh-noimg';"
          + "st.innerHTML='img,video{pointer-events:none !important;}';"
          + "(document.head||document.documentElement).appendChild(st);"
          + "})()";
    private static final int REQ_WEB_FILE = 2001;
    private int currentTab = 0;           // 0=课表 1=设置
    private boolean petSubPage = false;
    private boolean petWorkshopPage = false;
    private int pendingPetTab = -1;
    private int workshopTab = 0;
    private String workshopQuery = "";
    private java.util.List<PetWorkshop.Entry> workshopEntries = new java.util.ArrayList<>();
    private String user, pass;
    private boolean guestMode = false;
    private boolean loading = false;
    private int scheduleReqId = 0;
    private final List<TextView> marqueeViews = new ArrayList<>();
    private int selectedWeek = 0;   // 0 = 跟随平台当前周
    private int curWeekNo = 0;

    // ---- 单日课表 ----
    private View weekPrevBtn, weekNextBtn;
    private TextView weekText;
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
        foreground = true;
        PetService.sync(this);
        if (pendingPetTab >= 0 && currentTab >= 0) postUi(this::applyPendingPetTab);
        root.postDelayed(() -> {
            for (TextView tv : marqueeViews) { tv.setSelected(false); tv.setSelected(true); }
        }, 200);
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        PetService.sync(this);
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
        SecurePrefs.init(this);
        Api.initAuth(this);
        applyTheme();
        user = SecurePrefs.getString(this, "user", "");
        pass = SecurePrefs.getString(this, "pass", "");
        guestMode = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("guest_mode", false);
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

        // 底部导航栏已移除：导航全部收敛到左侧抽屉菜单
        navBar = null;

        root.addView(shell);
        buildDrawer();
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(0);   // 深色背景用浅色状态栏图标
            getWindow().setStatusBarColor(BG_TOP);
        }
        handlePetIntent(getIntent());
        showSplash();
        checkUpdate();
        postUiDelayed(nowLineTicker, 1000);
    }

    /** 每分钟按系统时间刷新首页「现在」时间线位置与时刻 */
    private final Runnable nowLineTicker = new Runnable() {
        @Override
        public void run() {
            try {
                String todayKey = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
                int dow = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK);
                int idx = (dow + 5) % 7;
                if (currentTab == 0 && homeTodayBox != null && homeTodayBox.isAttachedToWindow()) {
                    if (!todayKey.equals(homeDayKey)) {
                        // 跨天：首页重新加载今天的日期/课表
                        showHome();
                    } else if (todayCoursesCache != null && cachedDayIdx == idx) {
                        renderTodayCourses(homeTodayBox, todayCoursesCache, tomorrowCache, null);
                    }
                }
            } catch (Throwable ignored) {}
            long now = System.currentTimeMillis();
            long delay = 60000 - (now % 60000) + 500;
            postUiDelayed(this, delay);
        }
    };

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

            boolean sawLatest = false;
            for (String u : UPDATE_URLS) {
                try {
                    org.json.JSONObject j = Api.getAbs(u);
                    int remote = j.optInt("versionCode", 0);
                    String url = j.optString("url", "");
                    if (remote <= 0 || url.isEmpty()) continue;
                    if (remote > local) {
                        j.put("url", url);
                        j.put("currentVersion", ln);
                        final org.json.JSONObject payload = j;
                        postUi(() -> new UpdateDialog(MainActivity.this, payload).show());
                        return;
                    }
                    sawLatest = true;
                } catch (Exception ignored) {
                    // 换下一个地址
                }
            }
            if (sawLatest) postUi(() -> toast("已是最新版本 " + ln));
            else postUi(() -> toast("检查失败，网络不通"));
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
                    if (remote <= 0 || url.isEmpty()) continue;
                    if (remote <= local) continue;
                    j.put("url", url);
                    j.put("currentVersion", localName);
                    final org.json.JSONObject payload = j;
                    postUi(() -> new UpdateDialog(MainActivity.this, payload).show());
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
            // 深色下卡片用更高的透明度，保证层次可见
            int ca = Math.max(22, a + 14);
            CARD  = (ca << 24) | 0x00FFFFFF;
            BLOCK = ((ca * 3 / 4) << 24) | 0x00FFFFFF;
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
        isDark = dark;
        int accent = ACCENTS[Math.max(0, Math.min(ACCENTS.length - 1, accentIdx))];
        BLUE = accent;
        GREEN = accent;
        ORANGE = dark ? 0xFFFFA940 : 0xFFE8890C;
        RED = 0xFFFF6B6B;

        // 导航栏跟随主题
        if (navBar != null) {
            navBar.setBackgroundColor(dark ? 0xFF12151C : 0xFFFFFFFF);
            refreshNav();
        }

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
            if (Build.VERSION.SDK_INT >= 26) {
                getWindow().setNavigationBarColor(dark ? 0xFF12151C : 0xFFFFFFFF);
                int flags = getWindow().getDecorView().getSystemUiVisibility();
                if (dark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                getWindow().getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Exception ignored) {}
        // 抽屉是 onCreate 时建好的，主题/配色/卡片浓度变了要按新颜色重建
        if (root != null && drawerPanel != null) rebuildDrawer();
    }

    /** 底部导航栏 */
    private LinearLayout buildNavBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        // 导航栏背景：深色用不透明深底，浅色用白底，避免白边
        bar.setBackgroundColor(isDark ? Color.parseColor("#12151C") : Color.parseColor("#FFFFFF"));
        bar.setPadding(0, dp(6), 0, dp(6));
        bar.setElevation(0);

        navHome     = navItem("🏠", "首页");
        navSchedule = navItem("📅", "课表");
        navLearn    = navItem("📚", "学习通");
        navExpress  = navItem("📦", "快递");
        navSetup    = navItem("⚙", "设置");
        navHome.setOnClickListener(v -> switchTab(0));
        navSchedule.setOnClickListener(v -> switchTab(1));
        navLearn.setOnClickListener(v -> switchTab(2));
        navExpress.setOnClickListener(v -> switchTab(3));
        navSetup.setOnClickListener(v -> switchTab(4));

        bar.addView(navHome,     new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(navSchedule, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(navLearn,    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(navExpress,  new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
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
                if (tab != 1) dayWatch.removeCallbacksAndMessages(null);
                if (tab == 0) showHome();
                else if (tab == 1) showSchedule();
                else if (tab == 2) showLearn();
                else if (tab == 3) showExpress();
                else if (tab == 5) showElectricity();
                else if (tab == 6) showAppearance();
                else showSettings();
    }

    private void refreshNav() {
        if (navSchedule == null) return;
        navHome.setTextColor(currentTab == 0 ? BLUE : TXT_SUB);
        navSchedule.setTextColor(currentTab == 1 ? BLUE : TXT_SUB);
        navLearn.setTextColor(currentTab == 2 ? BLUE : TXT_SUB);
        navExpress.setTextColor(currentTab == 3 ? BLUE : TXT_SUB);
        navSetup.setTextColor(currentTab == 4 ? BLUE : TXT_SUB);
    }

    private boolean sessionTried = false;

    /** 已存密码自动重登：严格走 gateLogin，退避期内不会向学习通发请求 */
    private String ensureApiSession() {
        if (api == null) api = new Api();
        if (api.hasToken()) return null;
        if (guestMode || user == null || user.isEmpty() || pass == null || pass.isEmpty()) {
            return "请先登录";
        }
        try {
            org.json.JSONObject r = api.gateLogin(user, pass);
            if (api.hasToken()) return null;
            String msg = r.optString("msg", "登录失败");
            return msg.isEmpty() ? "登录失败" : msg;
        } catch (Throwable e) {
            String m = e.getMessage();
            return "登录失败：" + (m == null || m.isEmpty() ? e.getClass().getSimpleName() : m);
        }
    }

    /** 打开 App 时登录一次；之后所有页面直接用会话，不再登录 */
    private void openWithSession() {
        if (sessionTried || api.hasToken()) {
            sessionTried = true;
            if (getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("guard_enabled", true)) {
                startGuardService();
            }
            showHome();
            applyPendingPetTab();
            return;
        }
        sessionTried = true;
        new Thread(() -> {
            String msg = null;
            try {
                JSONObject r = api.gateLogin(user, pass);
                String gate = r.optString("gate", "");
                if (!"cached".equals(gate)) {
                    JSONObject d = r.optJSONObject("data");
                    boolean ok = d != null && !d.optString("access_token", "").isEmpty();
                    if (ok) {
                        String rn = api.realName();
                        if (rn != null && !rn.isEmpty()) {
                            SecurePrefs.putString(this, "realName", rn);
                        }
                    } else {
                        msg = r.optString("msg", "账号或密码错误");
                    }
                }
            } catch (Throwable e) {
                msg = "网络不通";
            }
            final String m = msg;
            postUi(() -> {
                if (m != null && !m.isEmpty()) {
                    getSharedPreferences("cfg", MODE_PRIVATE).edit()
                            .putBoolean("guard_enabled", false).apply();
                    stopGuardService();
                    toast("登录未成功：" + m);
                    showLogin();
                    return;
                }
                if (getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("guard_enabled", true)) {
                    startGuardService();
                }
                rebuildDrawer();
                showHome();
                applyPendingPetTab();
            });
        }).start();
    }

    /** 启动动画：校徽缩放淡入 → 文字渐显 → 切主界面 */
    private void showSplash() {
        drawerEnabled = false;
        final LinearLayout s = column();
        s.setGravity(Gravity.CENTER);
        s.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BG_TOP, BG_TOP, BG_BOT}));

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
        name.setText("智慧校园");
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
                if (user.isEmpty() || pass.isEmpty()) {
                    if (guestMode) showHome(); else showLogin();
                } else openWithSession();
                checkNotice();
            }, 280);
        }, 1350);
    }

    // ================= 设置页 =================
    /** 登录页：App 首次打开、退出登录后都进这里 */
    private void showLogin() {
        currentTab = -1;
        drawerEnabled = false;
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
        sub.setText("填入学号密码登录智慧校园");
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

        Button save = primary("登录");
        save.setOnClickListener(v -> {
            String u = etU.getText().toString().trim();
            String p = etP.getText().toString();
            if (u.isEmpty() || p.isEmpty()) { toast("学号密码都要填"); return; }
            api = new Api();
            final String loginUser = u, loginPass = p;

            // 先登录验证，成功后才保存账号、启动守护并进入首页
            toast("正在登录…");
            new Thread(() -> {
                String rn = "";
                String err = "";
                try {
                    Api.logoutAuth();                 // 换账号/重填：清旧会话与退避
                    sessionTried = true;
                    JSONObject r = api.login(loginUser, loginPass);
                    JSONObject d = r.optJSONObject("data");
                    boolean ok = d != null && !d.optString("access_token", "").isEmpty();
                    if (ok) {
                        rn = api.realName();
                        if (rn == null) rn = "";
                    } else {
                        err = r.optString("msg", "账号或密码错误");
                    }
                } catch (Throwable e) {
                    err = e.getClass().getSimpleName() + ": " + e.getMessage();
                }
                final String nameF = rn;
                final String errF = err;
                postUi(() -> {
                    if (!errF.isEmpty()) {
                        toast("登录失败：" + errF);
                        return;
                    }
                    user = loginUser;
                    pass = loginPass;
                    SecurePrefs.putString(this, "user", loginUser);
                    SecurePrefs.putString(this, "pass", loginPass);
                    if (!nameF.isEmpty()) SecurePrefs.putString(this, "realName", nameF);
                    getSharedPreferences("cfg", MODE_PRIVATE).edit()
                            .putBoolean("relogin", false).putBoolean("guest_mode", false)
                            .putBoolean("guard_enabled", true).apply();
                    toast(nameF.isEmpty() ? "登录成功" : "欢迎回来，" + nameF);
                    startGuardService();
                    guestMode = false;
                    rebuildDrawer();
                    showHome();
                });
            }).start();
        });
        col.addView(save);

        Button skip = ghost("暂不登录");
        skip.setOnClickListener(v -> {
            getSharedPreferences("cfg", MODE_PRIVATE).edit()
                    .putBoolean("guest_mode", true).putBoolean("guard_enabled", false).apply();
            guestMode = true;
            sessionTried = true;
            rebuildDrawer();
            showHome();
        });
        col.addView(skip);

        sv.addView(col);
        contentArea.addView(sv, fullParams());
        refreshNav();
    }

    /** 设置页：用户卡片 + 功能列表 */
    private void showSettings() {
        currentTab = 4;
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        refreshNav();
        contentArea.removeAllViews();

        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(18), dp(24), dp(18), dp(24));

        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT_MAIN);
        title.setPadding(dp(12), 0, 0, 0);
        LinearLayout setHead = new LinearLayout(this);
        setHead.setOrientation(LinearLayout.HORIZONTAL);
        setHead.setGravity(Gravity.CENTER_VERTICAL);
        setHead.setPadding(dp(2), 0, 0, dp(16));
        setHead.addView(title);
        col.addView(setHead);

        // 账号信息已移到抽屉菜单；这里只在缺少姓名时后台补取一次
        final String savedName = SecurePrefs.getString(this, "realName", "");
        if (savedName.isEmpty() && !user.isEmpty() && !pass.isEmpty() && !nameFetching) {
            nameFetching = true;
            new Thread(() -> {
                try {
                    if (api == null) api = new Api();
                    if (!api.hasToken()) return;
                    String rn = api.realName();
                    if (rn != null && !rn.isEmpty()) {
                        SecurePrefs.putString(this, "realName", rn);
                        postUi(() -> rebuildDrawer());
                    }
                } catch (Exception ignored) {
                } finally {
                    nameFetching = false;
                }
            }).start();
        }

        // ---- 功能列表 ----
        final SharedPreferences cfgSp = getSharedPreferences("cfg", MODE_PRIVATE);
        final boolean loggedIn = !guestMode && !user.isEmpty() && !pass.isEmpty();

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(roundRect(CARD, 18, 0));
        list.setPadding(0, dp(4), 0, dp(4));

        // 自动签到守护开关
        LinearLayout guardRow = new LinearLayout(this);
        guardRow.setOrientation(LinearLayout.HORIZONTAL);
        guardRow.setGravity(Gravity.CENTER_VERTICAL);
        guardRow.setPadding(dp(18), dp(14), dp(18), dp(14));
        LinearLayout guardTxt = new LinearLayout(this);
        guardTxt.setOrientation(LinearLayout.VERTICAL);
        TextView gt = new TextView(this);
        gt.setText("自动签到守护");
        gt.setTextSize(15);
        gt.setTextColor(TXT_MAIN);
        guardTxt.addView(gt);
        TextView gsub = new TextView(this);
        gsub.setText(loggedIn ? "后台自动签到服务" : "请先登录");
        gsub.setTextSize(12);
        gsub.setTextColor(TXT_SUB);
        gsub.setPadding(0, dp(3), 0, 0);
        guardTxt.addView(gsub);
        guardRow.addView(guardTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final android.widget.Switch gsw = new android.widget.Switch(this);
        gsw.setChecked(loggedIn && cfgSp.getBoolean("guard_enabled", true));
        try {
            gsw.setThumbTintList(android.content.res.ColorStateList.valueOf(BLUE));
            gsw.setTrackTintList(android.content.res.ColorStateList.valueOf(withAlpha(BLUE, 0.5f)));
        } catch (Throwable ignored) {}
        gsw.setOnClickListener(v -> {
            boolean want = gsw.isChecked();
            if (!loggedIn) {
                gsw.setChecked(false);
                toast("请先登录");
                return;
            }
            cfgSp.edit().putBoolean("guard_enabled", want).apply();
            if (want) startGuardService(); else stopGuardService();
        });
        guardRow.addView(gsw);
        list.addView(guardRow);
        list.addView(divider());

        list.addView(settingRow("电池优化", "", true, v -> askBattery()));
        list.addView(divider());

        boolean notifyOn = false;
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) notifyOn = nm.areNotificationsEnabled();
        } catch (Throwable ignored) {}
        list.addView(settingRow("通知", notifyOn ? "已开启" : "已关闭", true, v -> askNotification()));
        list.addView(divider());

        list.addView(settingRow("检查更新", "", false, v -> manualCheckUpdate()));
        list.addView(divider());

        String curVer = "";
        try { curVer = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        list.addView(settingRow("关于 智慧校园", curVer, true, v -> showAbout()));

        col.addView(list);

        // 底部留白，避免内容被 logo 挡住
        View bottomPad = new View(this);
        bottomPad.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110)));
        col.addView(bottomPad);

        sv.addView(col);
        contentArea.addView(sv, fullParams());

        // ---- 校徽固定在页面最底部 ----
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(0, 0, 0, dp(14));

        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.logo_circle);
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
        logo.setAlpha(0.4f);
        footer.addView(logo);

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.gravity = Gravity.BOTTOM;
        footer.setLayoutParams(flp);
        footer.setOnClickListener(v -> {});
        contentArea.addView(footer);
    }

    private LinearLayout settingRow(String title, String value, boolean showArrow, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(17), dp(18), dp(17));
        row.setOnClickListener(onClick);
        row.setClickable(true);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(title.startsWith("退出") ? RED : TXT_MAIN);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!value.isEmpty()) {
            TextView v = new TextView(this);
            v.setText(value);
            v.setTextSize(13);
            v.setTextColor(TXT_SUB);
            v.setPadding(0, 0, dp(6), 0);
            row.addView(v);
        }
        if (showArrow) {
            TextView a = new TextView(this);
            a.setText("›");
            a.setTextSize(18);
            a.setTextColor(TXT_SUB);
            row.addView(a);
        }
        return row;
    }

    private View divider() {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(dp(18), 0, dp(18), 0);
        v.setLayoutParams(lp);
        v.setBackgroundColor(STROKE);
        return v;
    }

    /** 标题 + 副标题的可点击信息行（关于页原作者信息用） */
    private LinearLayout infoRow(String title, String sub, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(18), dp(12), dp(18), dp(12));
        row.setOnClickListener(onClick);
        row.setClickable(true);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(TXT_MAIN);
        row.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(12);
            s.setTextColor(TXT_SUB);
            s.setPadding(0, dp(3), 0, 0);
            row.addView(s);
        }
        return row;
    }

    /** 关于页 */
    private void showAbout() {
        settingsSubPage = true;
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(18), dp(24), dp(18), dp(24));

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

        TextView t = new TextView(this);
        t.setText("关于 智慧校园");
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(14), 0, 0, 0);
        head.addView(t);
        col.addView(head);

        String curVer = "";
        int code = 0;
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            curVer = pi.versionName; code = pi.versionCode;
        } catch (Exception ignored) {}

        // 功能卡片
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(CARD, 18, 0));
        card.setPadding(0, dp(4), 0, dp(4));
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp2.setMargins(0, dp(18), 0, 0);
        card.setLayoutParams(clp2);

        card.addView(settingRow("版本", curVer + " (" + code + ")", false, v -> {}));
        card.addView(divider());
        card.addView(settingRow("检查更新", "", true, v -> manualCheckUpdate()));
        card.addView(divider());

        // 自动检查更新：开关行
        final SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(dp(18), dp(14), dp(18), dp(14));

        LinearLayout autoTxt = new LinearLayout(this);
        autoTxt.setOrientation(LinearLayout.VERTICAL);
        TextView at = new TextView(this);
        at.setText("自动检查更新");
        at.setTextSize(15);
        at.setTextColor(TXT_MAIN);
        autoTxt.addView(at);
        TextView asub = new TextView(this);
        asub.setText("每天检查一次");
        asub.setTextSize(12);
        asub.setTextColor(TXT_SUB);
        asub.setPadding(0, dp(3), 0, 0);
        autoTxt.addView(asub);
        autoRow.addView(autoTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(sp.getBoolean("auto_update", true));
        try {
            sw.setThumbTintList(android.content.res.ColorStateList.valueOf(BLUE));
            sw.setTrackTintList(android.content.res.ColorStateList.valueOf(withAlpha(BLUE, 0.5f)));
        } catch (Throwable ignored) {}
        sw.setOnCheckedChangeListener((btn, checked) ->
                sp.edit().putBoolean("auto_update", checked).apply());
        autoRow.addView(sw);
        card.addView(autoRow);
        card.addView(divider());

        card.addView(settingRow("给 智慧校园 点个 star", "", true, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/bai24221/baimochu")));
            } catch (Exception e) {
                toast("请手动访问：https://github.com/bai24221/baimochu");
            }
        }));
        card.addView(divider());

        card.addView(settingRow("开源许可", "", true, v -> showLicenseDialog()));
        col.addView(card);

        // 智慧校园 原作者
        col.addView(sectionLabel("智慧校园 原作者"));
        LinearLayout authorCard = new LinearLayout(this);
        authorCard.setOrientation(LinearLayout.VERTICAL);
        authorCard.setBackground(roundRect(CARD, 18, 0));
        authorCard.setPadding(0, dp(4), 0, dp(4));

        TextView authorLine = new TextView(this);
        authorLine.setText("huahuikuxie");
        authorLine.setTextSize(15);
        authorLine.setTextColor(TXT_MAIN);
        authorLine.setPadding(dp(18), dp(12), dp(18), dp(12));
        authorCard.addView(authorLine);
        authorCard.addView(divider());

        authorCard.addView(infoRow("项目仓库", "https://github.com/bai24221/baimochu", v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("repo", "https://github.com/bai24221/baimochu"));
            toast("仓库链接已复制");
        }));
        authorCard.addView(divider());

        authorCard.addView(infoRow("QQ", "2422108305", v -> {
            String[] urls = {
                    "mqqapi://card/show_pslcard?src_type=internal&version=1&card_type=person&uin=2422108305&source=qrcode",
                    "mqq://card/show_pslcard?src_type=internal&source=sharecard&version=1&uin=2422108305"
            };
            for (String u : urls) {
                try {
                    Intent q = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u));
                    q.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(q);
                    return;
                } catch (Exception ignored) {}
            }
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("qq", "2422108305"));
            toast("未安装 QQ，QQ 号已复制");
        }));
        authorCard.addView(divider());

        authorCard.addView(infoRow("邮箱", "huahuikuxie@163.com", v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("email", "huahuikuxie@163.com"));
            toast("邮箱已复制");
        }));
        col.addView(authorCard);

        // 底部声明 + 校徽放在滚动内容最末尾，滑到底才显示
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(0, dp(28), 0, dp(24));

        TextView disclaimer = new TextView(this);
        disclaimer.setText("本应用基于学校系统构建•非学校官方应用");
        disclaimer.setTextSize(11);
        disclaimer.setTextColor(isDark ? Color.WHITE : Color.BLACK);
        disclaimer.setGravity(Gravity.CENTER);
        disclaimer.setPadding(0, 0, 0, dp(8));
        footer.addView(disclaimer);

        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.logo_circle);
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
        logo.setAlpha(0.4f);
        footer.addView(logo);
        col.addView(footer);

        sv.addView(col);
        contentArea.addView(sv, fullParams());
    }

    /** 开源许可弹窗：自定义 Dialog，背景跟随主题 */
    private void showLicenseDialog() {
        final String repo = "https://github.com/bai24221/baimochu/tree/main/src";
        int dlgBg = isDark ? Color.parseColor("#1A1D23") : Color.WHITE;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(dlgBg, 20, 0));
        box.setPadding(dp(24), dp(22), dp(24), dp(16));

        TextView title = new TextView(this);
        title.setText("开源许可");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT_MAIN);
        box.addView(title);

        TextView body = new TextView(this);
        body.setText("本项目仅供个人学习与日常使用。\n\n"
                + "禁止用于任何商业用途，禁止以任何形式转售、出租、收费或变相牟利。\n\n"
                + "违反上述条款者，作者将依法追究法律责任。");
        body.setTextSize(13);
        body.setTextColor(TXT_SUB);
        body.setLineSpacing(dp(5), 1f);
        body.setPadding(0, dp(16), 0, 0);
        box.addView(body);

        TextView link = new TextView(this);
        String text = "查看源代码 →";
        android.text.SpannableString ss = new android.text.SpannableString(text);
        ss.setSpan(new android.text.style.ClickableSpan() {
            @Override public void onClick(View widget) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(repo)));
                } catch (Exception e) {
                    toast("请手动访问：" + repo);
                }
            }
            @Override public void updateDrawState(android.text.TextPaint ds) {
                ds.setColor(BLUE);
                ds.setUnderlineText(true);
            }
        }, 0, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        link.setText(ss);
        link.setTextSize(14);
        link.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        link.setPadding(0, dp(20), 0, dp(4));
        box.addView(link);

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextSize(15);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setTextColor(BLUE);
        close.setGravity(Gravity.END);
        close.setPadding(dp(4), dp(18), dp(4), dp(4));

        final android.app.Dialog dlg = new android.app.Dialog(this);
        close.setOnClickListener(v -> dlg.dismiss());
        box.addView(close);

        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setContentView(box);
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    /** 个性化：深浅色 / 配色 / 卡片浓度 */
    private void showAppearance() {
        currentTab = 6;
        petSubPage = false;
        petWorkshopPage = false;
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(20), dp(28), dp(20), dp(24));

        // 顶部：标题（个性化从抽屉进入，不保留返回按钮）
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("个性化");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT_MAIN);
        title.setPadding(dp(4), 0, 0, 0);
        head.addView(title);
        col.addView(head);

        final SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);

        // ---------- 宠物 ----------
        col.addView(sectionLabel("宠物"));
        col.addView(petEntryRow());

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
        appearanceSeek = seek;
        seek.setMax(32);          // 4% ~ 36%
        seek.setProgress(Math.max(0, card - 4));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        seek.setLayoutParams(slp);
        try {
            seek.setProgressTintList(android.content.res.ColorStateList.valueOf(BLUE));
            seek.setThumbTintList(android.content.res.ColorStateList.valueOf(BLUE));
        } catch (Throwable ignored) {}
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


    // ================= 桌宠 =================
    private static final int REQ_PET_IMPORT = 3101;
    private boolean workshopLoaded = false;
    private boolean workshopLoading = false;

    private View petEntryRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(roundRect(CARD, 16, 0));
        TextView ic = new TextView(this);
        ic.setText("☺");
        ic.setTextSize(22);
        ic.setTextColor(Color.WHITE);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(roundRect(0xFF4B4477, 20, 0));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        row.addView(ic);
        TextView title = new TextView(this);
        title.setText("宠物");
        title.setTextSize(15);
        title.setTextColor(TXT_MAIN);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(12), 0, 0, 0);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = new TextView(this);
        value.setText(PetPrefs.name(this, PetPrefs.currentId(this)));
        value.setTextSize(13);
        value.setTextColor(TXT_SUB);
        row.addView(value);
        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(TXT_SUB);
        arrow.setPadding(dp(8), 0, 0, 0);
        row.addView(arrow);
        row.setOnClickListener(v -> showPetSettings());
        return row;
    }

    private LinearLayout petPageHeader(String title, View.OnClickListener back) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView b = new TextView(this);
        b.setText("←");
        b.setTextSize(20);
        b.setTextColor(TXT_MAIN);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundRect(CARD, 20, 0));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        b.setOnClickListener(back);
        head.addView(b);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(14), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return head;
    }

    private View petActionCard(String icon, String title, String sub, View.OnClickListener click) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(roundRect(CARD, 16, 0));
        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(20);
        ic.setTextColor(TXT_SUB);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(roundRect(STROKE, 18, 0));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        card.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(TXT_MAIN);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView st = new TextView(this);
            st.setText(sub);
            st.setTextSize(12);
            st.setTextColor(TXT_SUB);
            st.setPadding(0, dp(3), 0, 0);
            texts.addView(st);
        }
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView a = new TextView(this);
        a.setText("›");
        a.setTextSize(20);
        a.setTextColor(TXT_SUB);
        card.addView(a);
        card.setOnClickListener(click);
        return card;
    }

    private View petTile(String id, String label, boolean selected, boolean imported) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(4), dp(4), dp(4), dp(4));
        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(CARD);
        if (selected) { bg.setStroke(dp(2), BLUE); } else { bg.setStroke(dp(1), STROKE); }
        box.setBackground(bg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        box.setLayoutParams(blp);
        if (PetPrefs.NONE.equals(id)) {
            TextView none = new TextView(this);
            none.setText("—");
            none.setTextSize(26);
            none.setTextColor(TXT_SUB);
            none.setGravity(Gravity.CENTER);
            box.addView(none, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            ImageView iv = new ImageView(this);
            int fc = PetPrefs.animFrameCount(this, id);
            if (fc > 1) {
                android.graphics.drawable.AnimationDrawable ad = new android.graphics.drawable.AnimationDrawable();
                for (int fi = 0; fi < fc; fi++) {
                    android.graphics.Bitmap fb = PetPrefs.animFrame(this, id, fi);
                    if (fb != null) ad.addFrame(new android.graphics.drawable.BitmapDrawable(getResources(), fb), 170);
                }
                if (ad.getNumberOfFrames() > 0) {
                    iv.setImageDrawable(ad);
                    ad.start();
                } else iv.setImageBitmap(PetPrefs.loadBitmap(this, id));
            } else iv.setImageBitmap(PetPrefs.loadBitmap(this, id));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(78), dp(78));
            ilp.gravity = Gravity.CENTER;
            box.addView(iv, ilp);
        }
        cell.addView(box);
        TextView nm = new TextView(this);
        nm.setText(label);
        nm.setTextSize(12);
        nm.setGravity(Gravity.CENTER);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        nm.setTextColor(selected ? BLUE : TXT_MAIN);
        nm.setPadding(0, dp(6), 0, 0);
        cell.addView(nm);
        cell.setOnClickListener(v -> {
            PetPrefs.setCurrentId(this, id);
            PetService.sync(this);
            showPetSettings();
        });
        if (imported) {
            cell.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle("删除宠物")
                        .setMessage("删除导入的「" + label + "」？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d, w) -> {
                            PetPrefs.deleteImported(this, id);
                            if (id.equals(PetPrefs.currentId(this))) {
                                PetPrefs.setCurrentId(this, PetPrefs.DEFAULT_ID);
                            }
                            PetService.sync(this);
                            showPetSettings();
                        }).show();
                return true;
            });
        }
        return cell;
    }

    private LinearLayout petGridRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private void showPetSettings() {
        currentTab = 6;
        petSubPage = true; petWorkshopPage = false;
        drawerEnabled = false;
        settingsSubPage = false;
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(20), dp(26), dp(20), dp(30));
        col.addView(petPageHeader("宠物", v -> showAppearance()));

        // 选择网格
        final String current = PetPrefs.currentId(this);
        java.util.List<String[]> tiles = new java.util.ArrayList<>();
        for (String[] b : PetPrefs.BUILTINS) tiles.add(new String[]{b[0], b[1], "0"});
        for (String id : PetPrefs.importedIds(this)) tiles.add(new String[]{id, PetPrefs.name(this, id), "1"});
        tiles.add(new String[]{PetPrefs.NONE, "不显示", "0"});
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int start = 0; start < tiles.size() + 1; start += 3) {
            LinearLayout row = petGridRow();
            for (int i = start; i < start + 3; i++) {
                View cell;
                if (i < tiles.size()) {
                    String[] item = tiles.get(i);
                    cell = petTile(item[0], item[1], current.equals(item[0]), "1".equals(item[2]));
                } else if (i == tiles.size()) {
                    cell = petImportTile();
                } else {
                    cell = new View(this);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                row.addView(cell, lp);
            }
            grid.addView(row);
        }
        col.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView footer = new TextView(this);
        footer.setText("导入你自己的像素宠物：一个 zip，里面是 pack.json 和序列帧 PNG。长按导入的宠物可以删除。");
        footer.setTextSize(11);
        footer.setTextColor(TXT_SUB);
        footer.setPadding(dp(4), dp(10), dp(4), dp(14));
        col.addView(footer);

        col.addView(petActionCard("📖", "让 AI 做一只宠物", "把 GIF、表情包或主题转成宠物包", v ->
                new AlertDialog.Builder(this).setTitle("制作宠物包")
                        .setMessage("请使用 dsh-go 的宠物制作/导入流程生成 zip 宠物包，再回到这里点击「导入」。")
                        .setPositiveButton("知道了", null).show()));

        View spacer1 = new View(this); spacer1.setLayoutParams(new LinearLayout.LayoutParams(1, dp(12)));
        col.addView(spacer1);
        col.addView(petActionCard("▣", "创意工坊", "找别人做的宠物和伙伴", v -> showPetWorkshop()));

        if (!PetPrefs.NONE.equals(current)) {
            // 大小
            col.addView(sectionLabel("大小"));
            LinearLayout sizeCard = new LinearLayout(this);
            sizeCard.setOrientation(LinearLayout.VERTICAL);
            sizeCard.setBackground(roundRect(CARD, 16, 0));
            sizeCard.setPadding(dp(12), dp(12), dp(12), dp(12));
            LinearLayout sizeRow = new LinearLayout(this);
            sizeRow.setOrientation(LinearLayout.HORIZONTAL);
            String[] names = {"小", "标准", "大", "自定义"};
            String[] vals = {"small", "standard", "large", "custom"};
            String curSize = getSharedPreferences("cfg", MODE_PRIVATE).getString("pet_size", "standard");
            for (int i = 0; i < names.length; i++) {
                final String v = vals[i];
                TextView c = chip(names[i], curSize.equals(v));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                lp.setMargins(0, 0, dp(6), 0);
                c.setLayoutParams(lp);
                c.setOnClickListener(x -> {
                    getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("pet_size", v).apply();
                    PetService.sync(this);
                    showPetSettings();
                });
                sizeRow.addView(c);
            }
            sizeCard.addView(sizeRow);
            if ("custom".equals(curSize)) {
                final TextView hv = new TextView(this);
                final int[] h = {getSharedPreferences("cfg", MODE_PRIVATE).getInt("pet_custom_height", 72)};
                hv.setText(h[0] + " dp");
                hv.setTextColor(TXT_SUB); hv.setTextSize(12); hv.setPadding(0, dp(10), 0, 0);
                sizeCard.addView(hv);
                android.widget.SeekBar sb = new android.widget.SeekBar(this);
                sb.setMax(120); sb.setProgress(Math.max(0, Math.min(120, h[0] - 40)));
                sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(android.widget.SeekBar s, int p, boolean fromUser) { hv.setText((p + 40) + " dp"); }
                    @Override public void onStartTrackingTouch(android.widget.SeekBar s) {}
                    @Override public void onStopTrackingTouch(android.widget.SeekBar s) {
                        getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("pet_custom_height", s.getProgress() + 40).apply();
                        PetService.sync(MainActivity.this);
                    }
                });
                sizeCard.addView(sb);
            }
            col.addView(sizeCard);

            // 开关与显示设置
            col.addView(sectionLabel("显示"));
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundRect(CARD, 16, 0));
            card.setPadding(dp(14), dp(8), dp(14), dp(8));
            final SharedPreferences cf = getSharedPreferences("cfg", MODE_PRIVATE);
            card.addView(petSwitchRow("安静模式", "只做动作，不冒气泡", cf.getBoolean("pet_quiet", false), false,
                    (btn, on) -> cf.edit().putBoolean("pet_quiet", on).apply()));
            card.addView(petSwitchRow("App 外显示", "", PetPrefs.overlayEnabled(this), false,
                    (btn, on) -> {
                        cf.edit().putBoolean("pet_overlay", on).apply();
                        if (on && !android.provider.Settings.canDrawOverlays(this)) requestOverlayPermission();
                        else PetService.sync(this);
                    }));
            // 显示时机
            LinearLayout timingRow = new LinearLayout(this);
            timingRow.setOrientation(LinearLayout.HORIZONTAL);
            timingRow.setGravity(Gravity.CENTER_VERTICAL);
            timingRow.setPadding(0, dp(10), 0, dp(10));
            TextView tt = new TextView(this); tt.setText("显示时机"); tt.setTextSize(14); tt.setTextColor(TXT_MAIN);
            timingRow.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final String[] tmNames = {"有事时显示", "一直显示"};
            final String[] tmVals = {"active", "always"};
            String curT = cf.getString("pet_timing", "always");
            for (int i = 0; i < 2; i++) {
                final String v = tmVals[i];
                TextView c = chip(tmNames[i], curT.equals(v));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(92), dp(34));
                lp.setMargins(dp(4), 0, 0, 0);
                c.setLayoutParams(lp);
                c.setTextSize(11);
                c.setOnClickListener(x -> {
                    cf.edit().putString("pet_timing", v).apply();
                    PetService.sync(this); showPetSettings();
                });
                timingRow.addView(c);
            }
            card.addView(timingRow);
            card.addView(petSwitchRow("闲着时变淡", "没事时宠物会淡一些，少挡屏幕", cf.getBoolean("pet_fade", true), false,
                    (btn, on) -> {
                        cf.edit().putBoolean("pet_fade", on).apply();
                        PetService.sync(this);
                    }));
            TextView overlayMode = new TextView(this);
            overlayMode.setText("悬浮窗里显示：像素宠物");
            overlayMode.setTextSize(13);
            overlayMode.setTextColor(TXT_SUB);
            overlayMode.setPadding(0, dp(10), 0, dp(12));
            card.addView(overlayMode);
            col.addView(card);
        }
        if (PetPrefs.overlayEnabled(this) && !android.provider.Settings.canDrawOverlays(this)) {
            col.addView(petActionCard("⚠", "悬浮窗权限未开启", "点击授权后才能在其他应用上显示桌宠", v -> requestOverlayPermission()));
        }

        sv.addView(col);
        contentArea.addView(sv, fullParams());
    }

    private View petImportTile() {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(4), dp(4), dp(4), dp(4));
        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12)); bg.setColor(CARD); bg.setStroke(dp(1), STROKE);
        box.setBackground(bg);
        box.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)));
        TextView plus = new TextView(this);
        plus.setText("+"); plus.setTextSize(30); plus.setTextColor(TXT_SUB); plus.setGravity(Gravity.CENTER);
        box.addView(plus, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cell.addView(box);
        TextView nm = new TextView(this); nm.setText("导入"); nm.setTextSize(12); nm.setGravity(Gravity.CENTER);
        nm.setTextColor(TXT_SUB); nm.setPadding(0, dp(6), 0, 0);
        cell.addView(nm);
        cell.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/zip");
                startActivityForResult(i, REQ_PET_IMPORT);
            } catch (Exception e) { toast("打不开文件选择器"); }
        });
        return cell;
    }

    private interface PetSwitchCallback { void onChanged(android.widget.Switch sw, boolean on); }

    private View petSwitchRow(String title, String sub, boolean checked, boolean half, PetSwitchCallback cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout left = column();
        TextView t = new TextView(this); t.setText(title); t.setTextSize(14); t.setTextColor(TXT_MAIN);
        left.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView st = new TextView(this); st.setText(sub); st.setTextSize(11); st.setTextColor(TXT_SUB);
            st.setPadding(0, dp(3), 0, 0); left.addView(st);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(checked);
        try { sw.setThumbTintList(android.content.res.ColorStateList.valueOf(BLUE)); } catch (Throwable ignored) {}
        sw.setOnCheckedChangeListener((b, on) -> cb.onChanged(sw, on));
        row.addView(sw);
        return row;
    }

    private void requestOverlayPermission() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
            toast("请允许「智慧校园」显示在其他应用上层");
        } catch (Exception e) { toast("请到系统设置中开启悬浮窗权限"); }
    }

    private void showPetWorkshop() {
        currentTab = 6;
        petWorkshopPage = true; petSubPage = false;
        drawerEnabled = false;
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(20), dp(26), dp(20), dp(30));
        LinearLayout whead = petPageHeader("创意工坊", v -> showPetSettings());
        TextView refresh = new TextView(this);
        refresh.setText("↻");
        refresh.setTextSize(24);
        refresh.setTextColor(TXT_MAIN);
        refresh.setGravity(Gravity.CENTER);
        refresh.setBackground(roundRect(CARD, 20, 0));
        refresh.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        refresh.setOnClickListener(v -> { workshopLoaded = false; showPetWorkshop(); });
        whead.addView(refresh);
        col.addView(whead);

        TextView sub = new TextView(this);
        sub.setText("大家做的主题、宠物和伙伴，挑喜欢的装上");
        sub.setTextSize(13); sub.setTextColor(TXT_SUB); sub.setPadding(0, dp(12), 0, dp(10));
        col.addView(sub);

        LinearLayout pubRow = new LinearLayout(this);
        pubRow.setOrientation(LinearLayout.HORIZONTAL);
        pubRow.setGravity(Gravity.END);
        TextView pub = new TextView(this);
        pub.setText("＋ 投稿");
        pub.setTextSize(13);
        pub.setTextColor(BLUE);
        pub.setPadding(dp(8), dp(4), dp(8), dp(8));
        pub.setOnClickListener(v -> toast("投稿请继续使用 dsh-go 创意工坊账号与接口"));
        pubRow.addView(pub);
        col.addView(pubRow);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        String[] tn = {"发现", "已安装", "我的投稿"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView c = chip(tn[i], workshopTab == i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            lp.setMargins(0, 0, dp(6), 0);
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> { workshopTab = idx; showPetWorkshop(); });
            tabs.addView(c);
        }
        col.addView(tabs);

        LinearLayout catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catRow.setPadding(0, dp(10), 0, 0);
        String[] cats = {"全部", "像素宠物", "伙伴", "主题"};
        for (int i = 0; i < cats.length; i++) {
            TextView c = chip(cats[i], i == 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            lp.setMargins(0, 0, dp(5), 0);
            c.setTextSize(11);
            c.setLayoutParams(lp);
            catRow.addView(c);
        }
        col.addView(catRow);
        TextView tags = new TextView(this);
        tags.setText("#像素  #可爱  #绝区零  #AI娘  #Dsh-go");
        tags.setTextSize(11); tags.setTextColor(TXT_SUB); tags.setPadding(0, dp(10), 0, dp(4));
        col.addView(tags);

        if (workshopTab == 0) {
            LinearLayout searchRow = new LinearLayout(this);
            searchRow.setOrientation(LinearLayout.HORIZONTAL);
            searchRow.setPadding(0, dp(12), 0, dp(6));
            final EditText search = new EditText(this);
            search.setHint("搜索作品、作者或标签");
            search.setText(workshopQuery);
            search.setTextSize(13); search.setSingleLine(true);
            search.setBackground(roundRect(CARD, 12, 0));
            search.setPadding(dp(12), dp(8), dp(12), dp(8));
            searchRow.addView(search, new LinearLayout.LayoutParams(0, dp(42), 1f));
            Button go = primary("搜索");
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(72), dp(42));
            glp.setMargins(dp(8), 0, 0, 0);
            go.setLayoutParams(glp);
            go.setOnClickListener(v -> { workshopQuery = search.getText().toString().trim(); showPetWorkshop(); });
            searchRow.addView(go);
            col.addView(searchRow);
            if (!workshopLoaded && !workshopLoading) {
                workshopLoading = true;
                TextView load = new TextView(this); load.setText("正在读取创意工坊…"); load.setTextColor(TXT_SUB); load.setTextSize(13);
                col.addView(load);
                new Thread(() -> {
                    final java.util.List<PetWorkshop.Entry> list;
                    final String err;
                    try { list = PetWorkshop.fetchPets(); err = null; }
                    catch (Throwable e) { postUi(() -> { workshopLoading = false; toast("创意工坊读取失败：" + e.getMessage()); showPetWorkshop(); }); return; }
                    postUi(() -> { workshopEntries = list; workshopLoaded = true; workshopLoading = false; showPetWorkshop(); });
                }).start();
            } else if (workshopLoaded) {
                String q = workshopQuery.toLowerCase(java.util.Locale.ROOT);
                int shown = 0;
                for (PetWorkshop.Entry e : workshopEntries) {
                    if (!q.isEmpty()) {
                        boolean hit = (e.title + " " + e.author + " " + e.tags).toLowerCase(java.util.Locale.ROOT).contains(q);
                        if (!hit) continue;
                    }
                    col.addView(workshopCard(e));
                    if (++shown >= 40) break;
                }
                if (shown == 0) {
                    TextView empty = new TextView(this); empty.setText("没有找到匹配的宠物"); empty.setTextColor(TXT_SUB);
                    empty.setPadding(0, dp(20), 0, dp(20)); col.addView(empty);
                }
            }
        } else if (workshopTab == 1) {
            java.util.List<String> ids = PetPrefs.importedIds(this);
            TextView info = new TextView(this); info.setTextSize(13); info.setTextColor(TXT_SUB);
            info.setText("已安装的导入宠物：" + ids.size()); info.setPadding(0, dp(12), 0, dp(8));
            col.addView(info);
            for (String id : ids) {
                final String pid = id;
                LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10)); row.setBackground(roundRect(CARD, 12, 0));
                TextView nm = new TextView(this); nm.setText(PetPrefs.name(this, pid)); nm.setTextColor(TXT_MAIN); nm.setTextSize(14);
                row.addView(nm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.setOnClickListener(v -> { PetPrefs.setCurrentId(this, pid); PetService.sync(this); showPetWorkshop(); });
                row.setOnLongClickListener(v -> {
                    new AlertDialog.Builder(this).setTitle("删除宠物").setMessage("删除导入的「" + PetPrefs.name(this, pid) + "」？")
                            .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> {
                                PetPrefs.deleteImported(this, pid);
                                if (pid.equals(PetPrefs.currentId(this))) PetPrefs.setCurrentId(this, PetPrefs.DEFAULT_ID);
                                PetService.sync(this); showPetWorkshop();
                            }).show();
                    return true;
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, dp(4), 0, dp(4)); row.setLayoutParams(lp);
                col.addView(row);
            }
        } else {
            TextView msg = new TextView(this);
            msg.setText("我的投稿：继续使用 dsh-go 创意工坊的投稿接口与账号。当前客户端先支持浏览、下载、安装和已安装管理。");
            msg.setTextSize(13); msg.setTextColor(TXT_SUB); msg.setPadding(0, dp(20), 0, dp(20));
            col.addView(msg);
        }
        sv.addView(col);
        contentArea.addView(sv, fullParams());
    }

    private View workshopCard(final PetWorkshop.Entry e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(10), dp(10), dp(10));
        card.setBackground(roundRect(CARD, 14, 0));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(72)));
        card.addView(iv);
        if (e.previewPath != null && !e.previewPath.isEmpty()) {
            new Thread(() -> {
                final android.graphics.Bitmap b = PetWorkshop.loadPreview(e.previewPath);
                postUi(() -> { if (b != null) iv.setImageBitmap(b); });
            }).start();
        }
        LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, 0, 0);
        TextView title = new TextView(this); title.setText(e.title); title.setTextSize(14); title.setTextColor(TXT_MAIN);
        title.setTypeface(Typeface.DEFAULT_BOLD); title.setSingleLine(true); title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        TextView meta = new TextView(this);
        meta.setText((e.author == null || e.author.isEmpty() ? "佚名" : e.author) + " · 像素宠物" + (e.size > 0 ? " · " + (e.size / 1024) + "KB" : ""));
        meta.setTextSize(11); meta.setTextColor(TXT_SUB); meta.setPadding(0, dp(3), 0, 0);
        texts.addView(meta);
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button install = primary("安装");
        install.setTextSize(12);
        install.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(36)));
        install.setOnClickListener(v -> {
            install.setEnabled(false); install.setText("…");
            new Thread(() -> {
                try {
                    final String id = PetWorkshop.downloadAndInstall(this, e);
                    postUi(() -> { PetPrefs.setCurrentId(this, id); PetService.sync(this); toast("已安装：" + e.title); workshopTab = 1; showPetWorkshop(); });
                } catch (Throwable ex) {
                    postUi(() -> { install.setEnabled(true); install.setText("安装"); toast("安装失败：" + ex.getMessage()); });
                }
            }).start();
        });
        card.addView(install);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5)); card.setLayoutParams(lp);
        return card;
    }

    private void importPetZip(final android.net.Uri uri) {
        new Thread(() -> {
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                final String id = PetPrefs.importZip(this, in);
                if (in != null) in.close();
                postUi(() -> { PetPrefs.setCurrentId(this, id); PetService.sync(this); toast("宠物导入成功：" + PetPrefs.name(this, id)); showPetSettings(); });
            } catch (Throwable e) {
                postUi(() -> toast("导入失败：" + e.getMessage()));
            }
        }).start();
    }

    private void handlePetIntent(Intent it) {
        if (it == null) return;
        if ("com.ylzy.autosign.PET_NAV".equals(it.getAction())) {
            pendingPetTab = it.getIntExtra("pet_tab", 0);
            it.setAction(null);
            setIntent(it);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handlePetIntent(intent);
        if (pendingPetTab >= 0 && currentTab >= 0) applyPendingPetTab();
    }

    private void applyPendingPetTab() {
        if (pendingPetTab < 0 || currentTab < 0) return;
        int tab = pendingPetTab; pendingPetTab = -1;
        closeDrawer();
        if (currentTab == tab) currentTab = -1;
        switchTab(tab);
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
        v.setTextColor(selected ? onAccent() : TXT_MAIN);
        v.setBackground(roundRect(selected ? BLUE : CARD, 12, 0));
        if (selected) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    // ================= 快递 =================
    private static final String PKG_PDD = "com.xunmeng.pinduoduo";
    private static final String PKG_TB  = "com.taobao.taobao";
    private static final String URI_PDD_IDCODE =
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11";
    private static final String URI_TB_IDCODE =
            "taobao://m.taobao.com/tbopen/index.html?h5Url="
            + "https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717"
            + "%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue";
    /** 拼多多待取 */
    private static final String URI_PDD_PENDING =
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package";
    /** 淘宝待取 */
    private static final String URI_TB_PENDING =
            "taobao://m.taobao.com/tbopen/index.html?h5Url="
            + "https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333"
            + "%2Flast-mile-fe%2Fm-end-school-tab%2Fhome";

    private LinearLayout.LayoutParams toolLp(int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(left, dp(5), right, dp(5));
        return lp;
    }

    private View toolCard(String icon, String title, String sub,
                          String[] uris, String pkg, String appName) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(CARD, 16, 0));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(20);
        card.addView(ic);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(0, dp(8), 0, 0);
        card.addView(t);

        TextView st = new TextView(this);
        st.setText(sub);
        st.setTextSize(11);
        st.setTextColor(TXT_SUB);
        st.setPadding(0, dp(3), 0, 0);
        card.addView(st);

        card.setOnClickListener(v -> openMulti(uris, pkg, appName));
        return card;
    }

    /** 依次尝试多个深链，失败退回 App 首页 */
    private void openMulti(String[] uris, String pkg, String name) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
        } catch (Exception e) {
            toast("未安装" + name);
            return;
        }
        for (String uri : uris) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri));
                i.setPackage(pkg);
                if (i.resolveActivity(getPackageManager()) != null) {
                    startActivity(i);
                    return;
                }
            } catch (Exception ignored) {}
        }
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                startActivity(launch);
                toast("已打开" + name + "，请手动进入");
                return;
            }
        } catch (Exception ignored) {}
        toast("打开失败，请手动进入" + name);
    }


    // ===== 学习通 WebView：照搬 PalmZZU 的适配经验 =====

    /** 修复 javascript: 占位链接——页面点击被 preventDefault 吞掉的问题 */
    private static final String JS_FIX_JS_HREF =
            "(function(){try{" +
            "if(window.__fyJsHrefFix)return 'done';window.__fyJsHrefFix=1;" +
            "document.addEventListener('click',function(e){" +
            "var n=e.target,a=null;" +
            "while(n&&n!==document){if(n.tagName==='A'){a=n;break;}n=n.parentNode;}" +
            "if(!a)return;" +
            "var h=(a.getAttribute('href')||'').toLowerCase();" +
            "if(h.indexOf('javascript:')!==0)return;" +
            "if(!(a.getAttribute('onclick')||'').length)return;" +
            "e.preventDefault();" +
            "},true);" +
            "}catch(err){}})()";

    /** 登录页收敛：隐藏「其他登录方式」，只留手机号登录 */
    private static final String JS_PHONE_LOGIN_ONLY =
            "(function(){try{" +
            "var host=location.hostname.toLowerCase();" +
            "if(/(^|[.])chaoxing[.](com|cn)$/.test(host)){" +
            "var other=document.querySelector('.otherLogin');" +
            "if(other)other.style.display='none';" +
            "}" +
            "}catch(e){}})()";

    /** 登录页健康检查：只读诊断，不改页面 */
    private static final String JS_LOGIN_HEALTH =
            "(function(){try{" +
            "if(!document.querySelector('#phone')&&!document.querySelector('.lg-container'))return 'skip';" +
            "var fns=(typeof loginByPhoneAndPwd==='function'&&typeof toRegister==='function'" +
            "&&typeof otherLogin==='function');" +
            "if(!fns)return 'missing';" +
            "return (typeof jQuery!=='undefined')?'ok':'nojq';" +
            "}catch(e){return 'missing';}})()";

    /** 快递页 */
    private void showExpress() {
        currentTab = 3;
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        contentArea.removeAllViews();

        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(18), dp(24), dp(18), dp(24));

        TextView title = new TextView(this);
        title.setText("快递");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT_MAIN);
        title.setPadding(dp(4), 0, 0, dp(16));
        col.addView(title);

        // ---- 取件工具：2x2 网格 ----
        TextView t1 = new TextView(this);
        t1.setText("取件工具");
        t1.setTextSize(13);
        t1.setTextColor(TXT_SUB);
        t1.setPadding(dp(4), 0, 0, dp(4));
        col.addView(t1);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(toolCard("\uD83D\uDCE6", "拼多多身份", "取件时出示",
                new String[]{URI_PDD_IDCODE}, PKG_PDD, "拼多多"), toolLp(0, dp(5)));
        row1.addView(toolCard("\uD83D\uDCCB", "拼多多待取", "待取快递列表",
                new String[]{URI_PDD_PENDING}, PKG_PDD, "拼多多"), toolLp(dp(5), 0));
        col.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(toolCard("\uD83C\uDFAB", "淘宝身份码", "取件时出示",
                new String[]{URI_TB_IDCODE}, PKG_TB, "淘宝"), toolLp(0, dp(5)));
        row2.addView(toolCard("\uD83D\uDCCB", "淘宝待取", "待取快递列表",
                new String[]{URI_TB_PENDING}, PKG_TB, "淘宝"), toolLp(dp(5), 0));
        col.addView(row2);

        // ---- 单号查询 ----
        LinearLayout qcard = new LinearLayout(this);
        qcard.setOrientation(LinearLayout.VERTICAL);
        qcard.setBackground(roundRect(CARD, 18, 0));
        qcard.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlp.setMargins(0, dp(16), 0, 0);
        qcard.setLayoutParams(qlp);

        TextView t2 = new TextView(this);
        t2.setText("查物流");
        t2.setTextSize(13);
        t2.setTextColor(TXT_SUB);
        t2.setPadding(0, 0, 0, dp(10));
        qcard.addView(t2);

        final EditText etNo = input("输入运单号");
        qcard.addView(etNo);

        // 快递公司选择
        final String[] comNames = {"自动识别", "顺丰", "中通", "圆通", "韵达", "申通", "京东", "极兔", "邮政EMS"};
        final String[] comCodes = {"auto", "shunfeng", "zhongtong", "yuantong", "yunda", "shentong", "jd", "jtexpress", "ems"};
        final int[] sel = {0};

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(8), 0, dp(8));
        final TextView[] chipViews = new TextView[comNames.length];
        for (int i = 0; i < comNames.length; i++) {
            final int idx = i;
            final TextView chip = chip(comNames[i], i == 0);
            chip.setTextSize(11);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            clp.setMargins(0, 0, dp(6), 0);
            chip.setPadding(dp(10), 0, dp(10), 0);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(v -> {
                sel[0] = idx;
                for (int k = 0; k < chipViews.length; k++) {
                    TextView c = chipViews[k];
                    boolean on = (k == idx);
                    c.setTextColor(on ? onAccent() : TXT_MAIN);
                    c.setBackground(roundRect(on ? BLUE : CARD, 12, 0));
                }
            });
            chipViews[i] = chip;
            chips.addView(chip);
        }
        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        expressChipsHsv = hsv;
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.addView(chips);
        qcard.addView(hsv);

        final LinearLayout resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL);
        resultBox.setPadding(0, dp(6), 0, 0);

        Button query = primary("查询物流");
        query.setOnClickListener(v -> {
            String no = etNo.getText().toString().trim();
            if (no.isEmpty()) { toast("请输入运单号"); return; }
            queryExpress(no, comCodes[sel[0]], resultBox);
        });
        qcard.addView(query);
        qcard.addView(resultBox);

        col.addView(qcard);

        sv.addView(col);
        contentArea.addView(sv, fullParams());
        refreshNav();
    }

    /** 取件码入口行 */
    private LinearLayout pickupRow(String name, String desc, String pkg, String uri,
                                   String webFallback, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(36), dp(36));
        dlp.setMargins(0, 0, dp(12), 0);
        dot.setLayoutParams(dlp);
        dot.setBackground(roundRect(color, 10, 0));
        row.addView(dot);

        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(15);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setTextColor(TXT_MAIN);
        txt.addView(n);
        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(11);
        d.setTextColor(TXT_SUB);
        d.setPadding(0, dp(2), 0, 0);
        txt.addView(d);
        row.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView go = new TextView(this);
        go.setText("打开");
        go.setTextSize(13);
        go.setTextColor(onAccent());
        go.setGravity(Gravity.CENTER);
        go.setBackground(roundRect(BLUE, 14, 0));
        go.setPadding(dp(16), dp(7), dp(16), dp(7));
        go.setOnClickListener(v -> fireDeepLink(pkg, uri, name, webFallback));
        row.addView(go);
        return row;
    }

    /** 唤起目标 App（预校验 + 回退网页） */
    private void fireDeepLink(String pkg, String uri, String appName, String webFallback) {
        boolean installed;
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            installed = true;
        } catch (Exception e) {
            installed = false;
        }
        if (!installed) {
            toast("未安装" + appName.replace("身份码", ""));
            if (webFallback != null) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(webFallback)));
                } catch (Exception ignored) {}
            }
            return;
        }

        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri));
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) == null) {
                // deep link 不通，回退网页
                if (webFallback != null) {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(webFallback)));
                    toast("已改用网页打开");
                } else {
                    toast("无法打开" + appName);
                }
                return;
            }
            startActivity(i);
        } catch (Exception e) {
            toast("打开失败：" + e.getMessage());
        }
    }

    /** 查物流（快递100） */
    private interface ExpressCallback { void onResult(org.json.JSONObject res); }

    private WebView expressWv;
    private int expressWvStep = 0;

    private void queryExpress(final String no, final String com, final LinearLayout box) {
        box.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("查询中…");
        loading.setTextSize(13);
        loading.setTextColor(TXT_SUB);
        loading.setPadding(0, dp(10), 0, 0);
        box.addView(loading);

        // 用隐藏 WebView（Chromium 网络栈）走百度的快递服务，能通过它的风控校验
        queryBaiduExpressWeb(no, new ExpressCallback() {
            @Override public void onResult(org.json.JSONObject res) {
                if (res != null) {
                    org.json.JSONArray arr = res.optJSONArray("data");
                    if (arr != null && arr.length() > 0) {
                        String c = res.optString("com", "");
                        String n = res.optString("name", c);
                        renderExpress(box, no, c, n, arr, res.optInt("state", 0));
                        return;
                    }
                }
                queryKuaidiExpress(no, com, box);
            }
        });
    }

    /** 快递100 回退查询：自动识别后只查该公司，过滤演示数据 */
    private void queryKuaidiExpress(final String no, final String com, final LinearLayout box) {
        new Thread(() -> {
            String okCom = null;
            String okName = null;
            org.json.JSONArray data = null;
            int state = -1;
            java.util.LinkedHashMap<String, String> codes = new java.util.LinkedHashMap<>();
            if ("auto".equals(com)) {
                try {
                    String au = "https://www.kuaidi100.com/autonumber/autoComNum?resultv2=1&text="
                            + java.net.URLEncoder.encode(no, "UTF-8");
                    org.json.JSONObject ajo = new org.json.JSONObject(httpGetText(au));
                    org.json.JSONArray auto = ajo.optJSONArray("auto");
                    if (auto != null) {
                        for (int i = 0; i < auto.length(); i++) {
                            org.json.JSONObject a = auto.optJSONObject(i);
                            if (a == null) continue;
                            String c = a.optString("comCode", "");
                            if (!c.isEmpty() && !codes.containsKey(c)) {
                                codes.put(c, a.optString("name", c));
                            }
                        }
                    }
                } catch (Exception ignored) {}
                if (codes.isEmpty()) {
                    String[][] fallback = {
                            {"shunfeng", "顺丰"}, {"zhongtong", "中通"}, {"yuantong", "圆通"},
                            {"yunda", "韵达"}, {"shentong", "申通"}, {"jd", "京东"},
                            {"jtexpress", "极兔"}, {"ems", "邮政EMS"}, {"youzhengguonei", "邮政快递包裹"},
                    };
                    for (String[] f : fallback) {
                        if (!codes.containsKey(f[0])) codes.put(f[0], f[1]);
                    }
                }
            } else {
                codes.put(com, com);
            }
            for (java.util.Map.Entry<String, String> e : codes.entrySet()) {
                String c = e.getKey();
                try {
                    String u = "https://www.kuaidi100.com/query?type=" + c
                            + "&postid=" + java.net.URLEncoder.encode(no, "UTF-8")
                            + "&temp=" + Math.random();
                    org.json.JSONObject jo = new org.json.JSONObject(httpGetText(u));
                    org.json.JSONArray arr = jo.optJSONArray("data");
                    if (arr != null && arr.length() > 0 && !isDemoExpress(arr)) {
                        org.json.JSONObject firstObj = arr.optJSONObject(0);
                        String first = firstObj == null ? "" : firstObj.optString("context", "");
                        if (!first.contains("查无结果")) {
                            okCom = c;
                            okName = e.getValue();
                            data = arr;
                            state = jo.optInt("state", 0);
                            break;
                        }
                    }
                } catch (Exception ignored) {}
            }
            final String fc = okCom;
            final String fn = okName;
            final org.json.JSONArray fd = data;
            final int fs = state;
            postUi(() -> renderExpress(box, no, fc, fn, fd, fs));
        }).start();
    }

    private void finishExpressWv() {
        if (expressWv != null) {
            try {
                if (expressWv.getParent() instanceof ViewGroup) {
                    ((ViewGroup) expressWv.getParent()).removeView(expressWv);
                }
            } catch (Throwable ignored) {}
            try { expressWv.destroy(); } catch (Throwable ignored) {}
            expressWv = null;
        }
    }

    /** 隐藏 WebView：百度搜索页拿 dataUrl → 打开 wise_express JSON 页读回文本 */
    private void queryBaiduExpressWeb(final String no, final ExpressCallback cb) {
        finishExpressWv();
        final String ua = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
        final WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUserAgentString(ua);
        wv.setBackgroundColor(Color.TRANSPARENT);
        expressWv = wv;
        expressWvStep = 1;
        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (expressWv != wv) return;
                if (expressWvStep == 1) {
                    expressWvStep = 2;
                    String js = "(function(){var h=document.documentElement.innerHTML;"
                            + "var k='alayn.baidu.com/express/appdetail/wise_express';"
                            + "var i=h.indexOf(k);if(i<0)return '';"
                            + "var s=h.lastIndexOf('https://',i);if(s<0)return '';"
                            + "var e=h.indexOf('\"',i);if(e<0)return '';"
                            + "return h.substring(s,e);})()";
                    view.evaluateJavascript(js, raw -> {
                        if (expressWv != wv) return;
                        String u = "";
                        try {
                            Object v = new org.json.JSONTokener(raw).nextValue();
                            if (v instanceof String) u = (String) v;
                        } catch (Throwable ignored) {}
                        if (u == null || !u.startsWith("http")) {
                            finishExpressWv();
                            cb.onResult(null);
                            return;
                        }
                        try {
                            String api = u.replace("&amp;", "&").replace("\\u0026", "&");
                            api += "&nu=" + java.net.URLEncoder.encode(no.toLowerCase(), "UTF-8")
                                    + "&com=kuaidi100";
                            expressWvStep = 3;
                            view.loadUrl(api);
                        } catch (Throwable e) {
                            finishExpressWv();
                            cb.onResult(null);
                        }
                    });
                } else if (expressWvStep == 3) {
                    expressWvStep = 4;
                    view.evaluateJavascript(
                            "document.documentElement?document.documentElement.innerText:''", raw -> {
                        if (expressWv != wv) return;
                        String body = "";
                        try {
                            Object v = new org.json.JSONTokener(raw).nextValue();
                            if (v instanceof String) body = (String) v;
                        } catch (Throwable ignored) {}
                        org.json.JSONObject res = parseBaiduExpressJson(body);
                        finishExpressWv();
                        cb.onResult(res);
                    });
                }
            }

            @Override public void onReceivedError(WebView view, android.webkit.WebResourceRequest req,
                                                  android.webkit.WebResourceError err) {
                if (expressWv == wv && req != null && req.isForMainFrame()) {
                    finishExpressWv();
                    cb.onResult(null);
                }
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(1, 1);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        root.addView(wv, lp);
        try {
            wv.loadUrl("https://www.baidu.com/s?wd="
                    + java.net.URLEncoder.encode("快递单号查询 " + no, "UTF-8"));
        } catch (Throwable e) {
            finishExpressWv();
            cb.onResult(null);
        }
    }

    private org.json.JSONObject parseBaiduExpressJson(String body) {
        try {
            if (body == null) return null;
            int brace = body.indexOf('{');
            if (brace < 0) return null;
            org.json.JSONObject root = new org.json.JSONObject(body.substring(brace));
            org.json.JSONObject data = root.optJSONObject("data");
            if (data == null || "1".equals(data.optString("hitAntibot", ""))) return null;
            org.json.JSONObject info = data.optJSONObject("info");
            if (info == null) return null;
            org.json.JSONArray ctx = info.optJSONArray("context");
            if (ctx == null || ctx.length() == 0) return null;
            org.json.JSONArray out = new org.json.JSONArray();
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA);
            for (int i = 0; i < ctx.length(); i++) {
                org.json.JSONObject o = ctx.optJSONObject(i);
                if (o == null) continue;
                long ts = o.optLong("time", 0);
                org.json.JSONObject row = new org.json.JSONObject();
                row.put("time", ts > 0 ? fmt.format(new java.util.Date(ts * 1000L)) : "");
                row.put("context", o.optString("desc", ""));
                out.put(row);
            }
            if (out.length() == 0) return null;
            String com = data.optString("com", "");
            org.json.JSONObject res = new org.json.JSONObject();
            res.put("data", out);
            res.put("com", com);
            res.put("name", baiduCarrierName(com));
            res.put("state", baiduState(info.optString("current", "")));
            return res;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 百度快递服务接口：先取搜索页里的 dataUrl/tokenV2，再查 alayn wise_express */
    private org.json.JSONObject queryBaiduExpress(String no) {
        String ua = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String search = "https://www.baidu.com/s?wd="
                        + java.net.URLEncoder.encode("快递单号查询 " + no, "UTF-8");
                String page = httpGetText(search, ua, null);
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\"dataUrl\":\"(https://alayn\\.baidu\\.com/express/[^\"]+)\"")
                        .matcher(page);
                if (!m.find()) continue;
                String api = m.group(1).replace("&amp;", "&").replace("\\u0026", "&");
                api += "&nu=" + java.net.URLEncoder.encode(no.toLowerCase(), "UTF-8")
                        + "&com=kuaidi100";
                String body = httpGetText(api, ua, "https://www.baidu.com/");
                org.json.JSONObject root = new org.json.JSONObject(body);
                org.json.JSONObject data = root.optJSONObject("data");
                if (data == null || "1".equals(data.optString("hitAntibot", ""))) continue;
                org.json.JSONObject info = data.optJSONObject("info");
                if (info == null) continue;
                org.json.JSONArray ctx = info.optJSONArray("context");
                if (ctx == null || ctx.length() == 0) continue;

                org.json.JSONArray out = new org.json.JSONArray();
                java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA);
                for (int i = 0; i < ctx.length(); i++) {
                    org.json.JSONObject o = ctx.optJSONObject(i);
                    if (o == null) continue;
                    long ts = o.optLong("time", 0);
                    org.json.JSONObject row = new org.json.JSONObject();
                    row.put("time", ts > 0 ? fmt.format(new java.util.Date(ts * 1000L)) : "");
                    row.put("context", o.optString("desc", ""));
                    out.put(row);
                }
                if (out.length() == 0) continue;
                String com = data.optString("com", "");
                org.json.JSONObject res = new org.json.JSONObject();
                res.put("data", out);
                res.put("com", com);
                res.put("name", baiduCarrierName(com));
                res.put("state", baiduState(info.optString("current", "")));
                return res;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private String baiduCarrierName(String com) {
        String c = com == null ? "" : com.toLowerCase(java.util.Locale.US);
        switch (c) {
            case "jt": return "极兔速递";
            case "sf": return "顺丰速运";
            case "zto": case "zt": return "中通快递";
            case "yto": case "yt": return "圆通速递";
            case "yd": return "韵达快递";
            case "sto": case "st": return "申通快递";
            case "jd": return "京东物流";
            case "ems": case "yz": return "邮政EMS";
            default: return com == null || com.isEmpty() ? "快递" : com;
        }
    }

    private int baiduState(String cur) {
        if (cur == null) return 0;
        if (cur.contains("签收")) return 3;
        if (cur.contains("派送") || cur.contains("派件")) return 5;
        if (cur.contains("退回") || cur.contains("退签")) return 6;
        if (cur.contains("疑难")) return 2;
        if (cur.contains("揽收") || cur.contains("取件")) return 1;
        return 0;
    }

    /** 快递100 对错误/不支持的公司偶尔会返回演示数据：识别并丢弃 */
    private boolean isDemoExpress(org.json.JSONArray arr) {
        if (arr == null || arr.length() == 0) return false;
        java.util.HashSet<String> seconds = new java.util.HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String ctx = o.optString("context", "");
            if (ctx.contains("000-0000-0001") || ctx.contains("小周")) return true;
            String t = o.optString("time", "");
            if (t.length() >= 19) seconds.add(t.substring(14, 19));
        }
        // 演示数据的事件时间都是“同一秒 + 整点间隔”，真实物流几乎不会如此
        return arr.length() >= 3 && seconds.size() == 1;
    }

    /** GET 请求（默认快递100的 UA / Referer） */
    private String httpGetText(String url) throws Exception {
        return httpGetText(url,
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
                "https://www.kuaidi100.com/");
    }

    private String httpGetText(String url, String ua, String referer) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                new java.net.URL(url).openConnection();
        conn.setRequestProperty("User-Agent", ua);
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        if (referer != null) conn.setRequestProperty("Referer", referer);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        int code = conn.getResponseCode();
        java.io.InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) { conn.disconnect(); return ""; }
        java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        conn.disconnect();
        return sb.toString();
    }

    private void renderExpress(LinearLayout box, String no, String com, String name,
                               org.json.JSONArray data, int state) {
        box.removeAllViews();

        if (data == null) {
            TextView t = new TextView(this);
            t.setText("没查到物流信息，可能是单号有误或快递公司选错了。");
            t.setTextSize(13);
            t.setTextColor(TXT_SUB);
            t.setPadding(0, dp(12), 0, 0);
            box.addView(t);
            return;
        }

        String[] comName = {"顺丰", "中通", "圆通", "韵达", "申通", "京东", "极兔", "邮政EMS"};
        String[] comCode = {"shunfeng", "zhongtong", "yuantong", "yunda", "shentong", "jd", "jtexpress", "ems"};
        String shown = (name != null && !name.isEmpty()) ? name : com;
        for (int i = 0; i < comCode.length; i++) {
            if (comCode[i].equals(com)) { shown = comName[i]; break; }
        }

        java.util.List<org.json.JSONObject> items = new java.util.ArrayList<>();
        for (int k = 0; k < data.length(); k++) {
            org.json.JSONObject o = data.optJSONObject(k);
            if (o != null) items.add(o);
        }
        // 按时间倒序：最新一条在最上面并高亮（有的渠道返回的是旧→新）
        java.util.Collections.sort(items, (a, b) -> {
            String ta = a.optString("time", "");
            String tb = b.optString("time", "");
            int cmp = tb.compareTo(ta);
            if (cmp != 0) return cmp;
            return b.optString("ftime", "").compareTo(a.optString("ftime", ""));
        });

        // 状态：已签收 / 待签收（到目的地附近但还没签收）/ 运输中
        String latest = items.isEmpty() ? "" : items.get(0).optString("context", "");
        boolean signed = state == 3
                || latest.contains("已签收") || latest.contains("签收成功")
                || latest.contains("已妥投") || latest.contains("代签收")
                || (latest.contains("签收") && !latest.contains("待签收") && !latest.contains("未签收"));
        String st;
        if (signed) {
            st = "已签收";
        } else if (state == 5 || latest.contains("派送") || latest.contains("派件")
                || latest.contains("待取") || latest.contains("驿站") || latest.contains("快递柜")
                || latest.contains("代收") || latest.contains("目的地")
                || (latest.contains("营业点") && !latest.contains("揽收") && !latest.contains("取件"))) {
            st = "待签收";
        } else {
            st = "运输中";
        }
        int stColor = st.equals("已签收") ? GREEN : (st.equals("待签收") ? BLUE : ORANGE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(12), 0, dp(8));

        TextView hc = new TextView(this);
        hc.setText(shown + " · " + no);
        hc.setTextSize(14);
        hc.setTypeface(Typeface.DEFAULT_BOLD);
        hc.setTextColor(TXT_MAIN);
        head.addView(hc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView hs = new TextView(this);
        hs.setText(st);
        hs.setTextSize(12);
        hs.setTextColor(stColor);
        head.addView(hs);
        box.addView(head);

        final java.util.List<View> rows = new java.util.ArrayList<>();
        int limit = Math.min(items.size(), 20);
        for (int i = 0; i < limit; i++) {
            org.json.JSONObject o = items.get(i);
            String time = o.optString("time", "");
            String ctx = o.optString("context", "");

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(6), 0, dp(6));

            View dot = new View(this);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
            dlp.setMargins(0, dp(6), dp(10), 0);
            dot.setLayoutParams(dlp);
            dot.setBackground(roundRect(i == 0 ? BLUE : TXT_SUB, 3, 0));
            row.addView(dot);

            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            TextView c1 = new TextView(this);
            c1.setText(ctx);
            c1.setTextSize(13);
            c1.setTextColor(i == 0 ? TXT_MAIN : TXT_SUB);
            tx.addView(c1);
            TextView c2 = new TextView(this);
            c2.setText(time);
            c2.setTextSize(11);
            c2.setTextColor(TXT_SUB);
            c2.setPadding(0, dp(2), 0, 0);
            tx.addView(c2);
            row.addView(tx);
            rows.add(row);
            box.addView(row);
        }
        if (limit > 0) {
            final boolean[] expanded = {true};
            TextView toggle = new TextView(this);
            toggle.setText("收起 ∧");
            toggle.setTextSize(13);
            toggle.setTypeface(Typeface.DEFAULT_BOLD);
            toggle.setTextColor(BLUE);
            toggle.setPadding(dp(2), dp(8), 0, dp(4));
            toggle.setOnClickListener(v -> {
                expanded[0] = !expanded[0];
                for (int k = 0; k < rows.size(); k++) {
                    rows.get(k).setVisibility(expanded[0] ? View.VISIBLE : View.GONE);
                }
                toggle.setText(expanded[0] ? "收起 ∧" : "展开 ∨");
            });
            box.addView(toggle);
        }
    }

    /** 退出学习通登录 */

    /** 处理学习通里的各种跳转 */
    private boolean handleLearnUrl(WebView view, String url) {
        if (url == null) return false;
        // javascript: / about: / data: 交给 WebView 自己处理
        if (url.startsWith("javascript:") || url.startsWith("about:") || url.startsWith("data:")) {
            return false;
        }
        // 外部 App（微信、支付宝）→ 用系统打开
        if (url.startsWith("weixin://") || url.startsWith("alipays://")
                || url.startsWith("alipay://") || url.startsWith("mqq://")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (Exception ignored) {}
            return true;
        }
        // http/https 都留在 WebView 里
        return false;
    }

    private static final int REQ_PICK_AVATAR = 1001;

    /** 从相册选头像 */
    private void pickAvatar() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, "选择头像"), REQ_PICK_AVATAR);
        } catch (Exception e) {
            toast("打不开相册：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        // 头像选择
        if (requestCode == REQ_PICK_AVATAR && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            saveAvatar(data.getData());
        }

        // 扫码结果
        if (requestCode == REQ_SCAN && resultCode == RESULT_OK && data != null) {
            String txt = data.getStringExtra(ScanActivity.EXTRA_RESULT);
            handleScanText(txt);
        }

        // 宠物包导入
        if (requestCode == REQ_PET_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importPetZip(data.getData());
        }

        // 学习通网页里的文件选择 / 拍照上传
        if (requestCode == REQ_WEB_FILE) {
            if (pendingFileChooser != null) {
                android.net.Uri[] result = null;
                if (resultCode == RESULT_OK) {
                    result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                }
                pendingFileChooser.onReceiveValue(result == null
                        ? new android.net.Uri[0] : result);
                pendingFileChooser = null;
            }
        }
    }

    /** 复制并压缩头像到 App 私有目录 */
    private void saveAvatar(android.net.Uri uri) {
        new Thread(() -> {
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(in);
                if (in != null) in.close();
                if (bm == null) { postUi(() -> toast("图片读取失败")); return; }

                int side = Math.min(bm.getWidth(), bm.getHeight());
                int x = (bm.getWidth() - side) / 2;
                int y = (bm.getHeight() - side) / 2;
                android.graphics.Bitmap crop = android.graphics.Bitmap.createBitmap(bm, x, y, side, side);
                android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(crop, 256, 256, true);

                java.io.FileOutputStream fos = new java.io.FileOutputStream(getFilesDir() + "/avatar.png");
                scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 92, fos);
                fos.close();

                postUi(() -> {
                    toast("头像已更新");
                    rebuildDrawer();
                });
            } catch (Exception e) {
                postUi(() -> toast("保存失败：" + e.getMessage()));
            }
        }).start();
    }

    /** 退出登录：清账号 + 停守护 + 回登录页 */
    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出登录")
                .setMessage("将清除保存的学号密码，并停止自动签到守护。\n下次打开 App 需要重新填写。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确定退出", (d, w) -> {
                    stopGuardService();
                    Api.logoutAuth();
                    SecurePrefs.remove(this, "user");
                    SecurePrefs.remove(this, "pass");
                    SecurePrefs.remove(this, "realName");
                    SecurePrefs.remove(this, "auth_token");
                    SecurePrefs.remove(this, "auth_expire");
                    SecurePrefs.remove(this, "auth_lock_until");
                    SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
                    SharedPreferences.Editor ed = sp.edit()
                            .remove("relogin").remove("guest_mode")
                            .remove("running").putBoolean("guard_enabled", false);
                    // 只清自动签到记录（done_/brief_），保留主题、电费房间、学习通登录等其它设置
                    for (String k : new java.util.ArrayList<>(sp.getAll().keySet())) {
                        if (k.startsWith("done_") || k.startsWith("brief_")) ed.remove(k);
                    }
                    ed.apply();
                    user = ""; pass = "";
                    guestMode = false;
                    api = new Api();
                    toast("已退出登录");
                    rebuildDrawer();
                    showLogin();
                })
                .show();
    }

    // ═══════════ 学习通（原生） ═══════════
    /** 列表里的灰色提示文字 */
    private void status2(LinearLayout box, String msg) {
        TextView v = new TextView(this);
        v.setText(msg);
        v.setTextSize(13);
        v.setTextColor(TXT_SUB);
        v.setPadding(dp(4), dp(16), dp(4), dp(16));
        box.addView(v);
    }

    // ═══════════ 学习通（原生） ═══════════

    private void showLearn() {
        cxBack.clear();
        renderLearnRoot();
    }

    /** 渲染学习通根页面（我的课程 / 登录），不动返回栈 */
    private void renderLearnRoot() {
        currentTab = 2;
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        refreshNav();
        contentArea.removeAllViews();

        if (cxApi == null) cxApi = new CxApi();
        cxApi.cookie = SecurePrefs.getString(this, "cx_cookie", "");

        if (cxApi.loggedIn()) showCxCourses(); else showCxLogin();
        refreshNav();
    }

    /** 学习通返回上一级：没有上一级时回首页 */
    private void goCxBack() {
        if (!cxBack.isEmpty()) {
            Runnable prev = cxBack.pop();
            prev.run();
        } else {
            switchTab(0);
        }
    }

    private void showCxLogin() {
        contentArea.removeAllViews();
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(30), dp(50), dp(30), dp(30));

        TextView icon = new TextView(this);
        icon.setText("\uD83D\uDCDA");
        icon.setTextSize(52);
        icon.setGravity(Gravity.CENTER);
        col.addView(icon);

        TextView t = new TextView(this);
        t.setText("学习通");
        t.setTextSize(22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(14), 0, dp(6));
        col.addView(t);

        TextView sub = new TextView(this);
        sub.setText("输入手机号和密码，登录后直接看课程和作业");
        sub.setTextSize(12);
        sub.setTextColor(TXT_SUB);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, 0, 0, dp(26));
        col.addView(sub);

        LinearLayout card = card();
        final EditText etPhone = input("手机号 / 超星号");
        final EditText etPwd = input("学习通密码");
        etPwd.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(etPhone);
        card.addView(etPwd);
        col.addView(card);

        final Button login = primary("登录");
        login.setOnClickListener(v -> {
            final String ph = etPhone.getText().toString().trim();
            final String pw = etPwd.getText().toString();
            if (ph.isEmpty() || pw.isEmpty()) { toast("手机号和密码都要填"); return; }
            login.setEnabled(false);
            login.setText("登录中…");
            new Thread(() -> {
                final boolean ok = cxApi.login(ph, pw);
                postUi(() -> {
                    if (ok) {
                        SecurePrefs.putString(this, "cx_cookie", cxApi.cookie);
                        SecurePrefs.putString(this, "cx_phone", ph);
                        toast("登录成功");
                        showLearn();
                    } else {
                        login.setEnabled(true);
                        login.setText("登录");
                        String msg = cxApi.loginError;
                        toast(msg == null || msg.isEmpty() ? "登录失败，检查账号密码" : "登录失败：" + msg);
                    }
                });
            }).start();
        });
        col.addView(login);

        TextView hint = new TextView(this);
        hint.setText("账号密码只保存在本机");
        hint.setTextSize(11);
        hint.setTextColor(TXT_SUB);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(16), 0, 0);
        col.addView(hint);

        contentArea.addView(col, fullParams());
    }

    private void showCxCourses() {
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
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
        t.setPadding(dp(12), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView scan = new TextView(this);
        scan.setText("扫一扫");
        scan.setTextSize(13);
        scan.setTextColor(BLUE);
        scan.setPadding(dp(10), dp(4), dp(10), dp(4));
        scan.setOnClickListener(v -> startScan());
        head.addView(scan);

        TextView logout = new TextView(this);
        logout.setText("退出");
        logout.setTextSize(13);
        logout.setTextColor(TXT_SUB);
        logout.setPadding(dp(10), dp(4), 0, dp(4));
        logout.setOnClickListener(v -> {
            SecurePrefs.remove(this, "cx_cookie");
            cxApi = new CxApi();
            CookieManager.getInstance().removeAllCookies(null);
            toast("已退出学习通");
            showLearn();
        });
        head.addView(logout);
        col.addView(head);

        // 下拉刷新提示
        final TextView refreshTip = new TextView(this);
        refreshTip.setText("↓ 下拉刷新");
        refreshTip.setTextSize(11);
        refreshTip.setTextColor(TXT_SUB);
        refreshTip.setGravity(Gravity.CENTER);
        refreshTip.setPadding(0, dp(4), 0, dp(4));
        col.addView(refreshTip, 1);

        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(12), 0, 0);
        col.addView(listBox);

        sv.addView(col);

        final float[] startY = {0};
        final boolean[] pulled = {false};
        sv.setOnTouchListener((v, e) -> {
            int act = e.getAction();
            if (act == android.view.MotionEvent.ACTION_DOWN) {
                startY[0] = e.getY();
                pulled[0] = false;
            } else if (act == android.view.MotionEvent.ACTION_MOVE) {
                if (startY[0] > 0 && sv.getScrollY() == 0) {
                    float dy = e.getY() - startY[0];
                    if (dy > 60) {
                        refreshTip.setText(dy > 180 ? "| 松开刷新" : "↓ 继续下拉");
                        refreshTip.setTextColor(dy > 180 ? BLUE : TXT_SUB);
                        if (dy > 180) pulled[0] = true;
                    }
                }
            } else if (act == android.view.MotionEvent.ACTION_UP
                    || act == android.view.MotionEvent.ACTION_CANCEL) {
                if (pulled[0]) {
                    pulled[0] = false;
                    cxCoursesCache = null;
                    toast("刷新中…");
                    showCxCourses();
                    return true;
                }
                refreshTip.setText("↓ 下拉刷新");
                refreshTip.setTextColor(TXT_SUB);
            }
            return false;
        });

        contentArea.addView(sv, fullParams());

        final TextView loading = new TextView(this);
        loading.setText("正在读取课程…");
        loading.setTextSize(13);
        loading.setTextColor(TXT_SUB);
        loading.setPadding(dp(4), dp(12), 0, dp(12));
        listBox.addView(loading);

        new Thread(() -> {
            final java.util.List<CxApi.Course> list = (cxCoursesCache != null && !cxCoursesCache.isEmpty())
                    ? cxCoursesCache : cxApi.courses();
            cxCoursesCache = list;
            postUi(() -> {
                listBox.removeAllViews();
                if (list.isEmpty()) {
                    status2(listBox, "没读到课程。登录可能已失效，退出后重新登录。");
                    return;
                }
                for (CxApi.Course c : list) listBox.addView(courseCard(c));
            });
        }).start();
    }

    private static final int REQ_SCAN = 3001;
    private static final int REQ_NOTIFY = 3002;

    /** 拉取远程公告（notice.json），有新公告就弹 */
    private void checkNotice() {
        new Thread(() -> {
            try {
                org.json.JSONObject o = Api.getAbs("https://raw.githubusercontent.com/bai24221/baimochu/main/notice.json");
                if (o == null) return;
                if (!o.optBoolean("enabled", false)) return;

                final String id = o.optString("id", "");
                if (id.isEmpty()) return;

                String seen = getSharedPreferences("cfg", MODE_PRIVATE).getString("notice_seen", "");
                if (id.equals(seen)) return;   // 看过了

                final String title = o.optString("title", "公告");
                final String content = o.optString("content", "");
                final String button = o.optString("button", "我知道了");
                if (content.isEmpty()) return;

                postUi(() -> showNoticeDialog(id, title, content, button));
            } catch (Throwable ignored) {}
        }).start();
    }

    /** 公告弹窗 */
    private void showNoticeDialog(final String id, String title, String content, String button) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(isDark ? Color.parseColor("#1A1D23") : Color.WHITE, 20, 0));
        box.setPadding(dp(24), dp(22), dp(24), dp(16));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        box.addView(t);

        TextView body = new TextView(this);
        body.setText(content);
        body.setTextSize(13);
        body.setTextColor(TXT_SUB);
        body.setLineSpacing(dp(5), 1f);
        body.setPadding(0, dp(16), 0, dp(8));
        box.addView(body);

        TextView ok = new TextView(this);
        ok.setText(button);
        ok.setTextSize(15);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        ok.setTextColor(BLUE);
        ok.setGravity(Gravity.END);
        ok.setPadding(dp(4), dp(18), dp(4), dp(4));

        final android.app.Dialog dlg = new android.app.Dialog(this);
        ok.setOnClickListener(v -> {
            getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("notice_seen", id).apply();
            dlg.dismiss();
        });
        box.addView(ok);

        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setContentView(box);
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    /** 打开扫码：优先用学习通自带的扫一扫 */
    private void startScan() {
        final String pkg = "com.chaoxing.mobile";
        try {
            getPackageManager().getPackageInfo(pkg, 0);
        } catch (Exception e) {
            toast("未安装学习通 App");
            return;
        }

        // ① 直接打开学习通扫一扫（带 VIEW action 更容易被接受）
        String[][] tries = {
                {"com.chaoxing.mobile.main.ui.ScanQrCodeMiddleActivity", "android.intent.action.VIEW"},
                {"com.chaoxing.mobile.main.ui.ScanQrCodeMiddleActivity", null},
                {"com.chaoxing.study.scan.JumpToScanActivity", null},
                {"com.chaoxing.study.ShortcutActivity", null},
        };
        for (String[] t : tries) {
            try {
                Intent i = new Intent();
                if (t[1] != null) i.setAction(t[1]);
                i.setClassName(pkg, t[0]);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (i.resolveActivity(getPackageManager()) != null) {
                    startActivity(i);
                    return;
                }
            } catch (Exception ignored) {}
        }

        // 退而求其次：打开学习通首页
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                toast("已打开学习通，请点「扫一扫」");
                return;
            }
        } catch (Exception ignored) {}

        // 最后才用自己的相机扫码
        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_SCAN);
            return;
        }
        try {
            startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
        } catch (Exception e) {
            toast("打不开扫码：" + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_SCAN) {
            if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                startScan();
            } else {
                toast("需要相机权限才能扫码");
            }
        } else if (req == REQ_NOTIFY) {
            boolean granted = res.length > 0
                    && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            toast(granted ? "通知已允许" : "通知已拒绝，可在系统设置中开启");
            if (currentTab == 4) showSettings();
        }
    }

    /** 处理扫码结果 */
    private static boolean isChaoxingHost(String url) {
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost();
            if (host == null) return false;
            host = host.toLowerCase(java.util.Locale.US);
            return host.equals("chaoxing.com") || host.endsWith(".chaoxing.com")
                    || host.equals("xuexitong.com") || host.endsWith(".xuexitong.com");
        } catch (Throwable t) {
            return false;
        }
    }

    /** WebView 外部协议白名单：未知 scheme 直接拦截，避免触发任意 Activity */
    private boolean handleWebViewScheme(String u) {
        if (u == null) return false;
        String scheme;
        try {
            scheme = android.net.Uri.parse(u).getScheme();
        } catch (Throwable t) {
            return true;
        }
        if (scheme == null) return true;
        scheme = scheme.toLowerCase(java.util.Locale.US);
        if (scheme.equals("javascript") || scheme.equals("about") || scheme.equals("data")) {
            return false;
        }
        if (scheme.equals("http") || scheme.equals("https")) return false;
        if (scheme.equals("weixin") || scheme.equals("alipays") || scheme.equals("alipay")
                || scheme.equals("mqq") || scheme.equals("chaoxingshareback")) {
            try {
                Intent ext = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u));
                if (scheme.equals("chaoxingshareback")) ext.setPackage("com.chaoxing.mobile");
                startActivity(ext);
            } catch (Exception ignored) {}
        }
        return true;
    }

    private void handleScanText(String text) {
        if (text == null || text.isEmpty()) return;
        final String raw = text.trim();

        if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            toast("不是有效的二维码");
            return;
        }
        // 只有学习通域名才带 Cookie 处理；其他域名一律交系统浏览器
        if (!isChaoxingHost(raw)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(raw)));
            } catch (Exception ignored) {}
            return;
        }
        // 强制 HTTPS，避免学习通 Cookie 走明文
        final String url;
        try {
            android.net.Uri u = android.net.Uri.parse(raw);
            url = "https".equalsIgnoreCase(u.getScheme()) ? raw
                    : u.buildUpon().scheme("https").build().toString();
        } catch (Throwable t) {
            toast("链接无效");
            return;
        }
        // 学习通登录 / 授权类链接：App 内网页打开（带登录态）
        if (url.contains("toauthlogin") || url.contains("authlogin")
                || url.contains("passport2.chaoxing.com")
                || url.contains("passport.chaoxing.com")
                || url.contains("ssologin")) {
            openInWeb(url, "扫码登录");
            return;
        }

        toast("正在处理…");
        new Thread(() -> {
            final String resp;
            try {
                resp = cxApi.getWithCookie(url);
            } catch (Throwable e) {
                postUi(() -> toast("签到失败：" + e.getMessage()));
                return;
            }
            postUi(() -> {
                String r = resp == null ? "" : resp;
                if (r.contains("签到成功") || r.contains("已签到")) {
                    toast("✅ 签到成功");
                } else if (r.contains("失败") || r.contains("过期") || r.contains("不存在")) {
                    toast("签到失败：二维码可能已过期");
                } else {
                    // 有些签到页需要点按钮，用网页打开让用户确认
                    toast("已打开签到页，请确认");
                    openInWeb(url, "扫码签到");
                }
            });
        }).start();
    }

    private void releaseWebViewRef() {
        WebView old = webViewRef;
        webViewRef = null;
        if (old != null) {
            try {
                old.stopLoading();
                old.loadUrl("about:blank");
                old.removeAllViews();
                old.destroy();
            } catch (Throwable ignored) {}
        }
    }

    /** 用 WebView 打开一个地址（带学习通 Cookie） */
    private void openInWeb(String url, String title) {
        releaseWebViewRef();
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
        back.setOnClickListener(v -> goCxBack());
        head.addView(back);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        head.addView(t);
        col.addView(head);

        WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setSupportMultipleWindows(true);                 // 支持 target=_blank
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        try { if (Build.VERSION.SDK_INT >= 29) ws.setForceDark(WebSettings.FORCE_DARK_OFF); } catch (Exception ignored) {}
        wv.setBackgroundColor(Color.WHITE);
        ws.setUserAgentString("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36");

        try {
            if (cxApi != null && cxApi.cookie != null && !cxApi.cookie.isEmpty()) {
                for (String kv : cxApi.cookie.split(";")) {
                    String[] kvp = kv.trim().split("=", 2);
                    if (kvp.length == 2) {
                        CookieManager.getInstance().setCookie("https://mooc1.chaoxing.com", kvp[0] + "=" + kvp[1]);
                        CookieManager.getInstance().setCookie("https://mobilelearn.chaoxing.com", kvp[0] + "=" + kvp[1]);
                        CookieManager.getInstance().setCookie("https://passport2.chaoxing.com", kvp[0] + "=" + kvp[1]);
                        CookieManager.getInstance().setCookie("https://i.chaoxing.com", kvp[0] + "=" + kvp[1]);
                    }
                }
            }
        } catch (Exception ignored) {}
        CookieManager.getInstance().flush();

        // 顶部加载提示
        final TextView loadTip = new TextView(this);
        loadTip.setText("正在加载…");
        loadTip.setTextSize(12);
        loadTip.setTextColor(TXT_SUB);
        loadTip.setGravity(Gravity.CENTER);
        loadTip.setPadding(0, dp(6), 0, dp(6));
        col.addView(loadTip);

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String u) {
                return handleWebViewScheme(u);
            }

            @Override
            public void onPageFinished(WebView view, String u) {
                super.onPageFinished(view, u);
                loadTip.setVisibility(View.GONE);
                CookieManager.getInstance().flush();
            }

            @Override
            public void onReceivedError(WebView view, int code, String desc, String failingUrl) {
                super.onReceivedError(view, code, desc, failingUrl);
                loadTip.setText("页面加载失败：" + desc);
                loadTip.setVisibility(View.VISIBLE);
            }
        });
        webViewRef = wv;
        wv.setWebChromeClient(new WebChromeClient() {
            // JS 报错时提示出来，方便定位按钮点不动的原因
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage msg) {
                if (msg != null && msg.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                    String m = msg.message();
                    if (m != null && m.length() > 0) {
                        android.util.Log.w("YLZY-WEB", "JS error: " + m);
                    }
                }
                return super.onConsoleMessage(msg);
            }

            // target=_blank / window.open：不新开窗口，当前 WebView 直接打开
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, android.os.Message resultMsg) {
                WebView.HitTestResult r = view.getHitTestResult();
                String target = r != null ? r.getExtra() : null;
                if (target != null && target.startsWith("http")) {
                    view.loadUrl(target);
                    return true;
                }
                return false;
            }
        });
        wv.loadUrl(url);
        col.addView(wv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentArea.addView(col, fullParams());

        // 10 秒还没加载完就提示
        postUiDelayed(() -> {
            if (loadTip.getVisibility() == View.VISIBLE) {
                loadTip.setText("加载较慢，可以点「网页」用浏览器打开");
            }
        }, 10000);
    }

    private View courseCard(final CxApi.Course c) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(roundRect(CARD, 14, 0));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(5), 0, dp(5));
        card.setPadding(dp(14), dp(15), dp(14), dp(15));
        card.setLayoutParams(clp);

        View bar = new View(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), dp(36));
        blp.setMargins(0, 0, dp(12), 0);
        bar.setLayoutParams(blp);
        bar.setBackground(roundRect(BLUE, 2, 0));
        card.addView(bar);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);

        TextView nm = new TextView(this);
        nm.setText(c.name);
        nm.setTextSize(15);
        nm.setTypeface(Typeface.DEFAULT_BOLD);
        nm.setTextColor(TXT_MAIN);
        nm.setMaxLines(2);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(nm);

        String sub = c.teacher;   // 课程卡片只显示教师，不再显示班级信息
        if (!sub.isEmpty()) {
            TextView st = new TextView(this);
            st.setText(sub);
            st.setTextSize(12);
            st.setTextColor(TXT_SUB);
            st.setPadding(0, dp(4), 0, 0);
            mid.addView(st);
        }
        card.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(TXT_SUB);
        card.addView(arrow);

        card.setOnClickListener(v -> {
            final CxApi.Course course = c;
            cxBack.push(() -> renderLearnRoot());
            showCxTasks(course);
        });
        return card;
    }

    /** 原生任务列表（对应学习通「任务」tab） */
    private void showCxTasks(final CxApi.Course c) {
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(18), dp(16), dp(20));

        // 顶部：返回 + 课程名
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(TXT_MAIN);
        back.setGravity(Gravity.CENTER);
        back.setBackground(roundRect(CARD, 20, 0));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        back.setOnClickListener(v -> goCxBack());
        head.addView(back);

        TextView t = new TextView(this);
        t.setText(c.name);
        t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView web = new TextView(this);
        web.setText("网页");
        web.setTextSize(12);
        web.setTextColor(BLUE);
        web.setPadding(dp(8), dp(6), dp(2), dp(6));
        web.setOnClickListener(v -> {
            cxBack.push(() -> showCxTasks(c));
            openCxCourse(c);
        });
        head.addView(web);
        col.addView(head);

        // ── 固定入口（总是显示）──
        LinearLayout fixed = new LinearLayout(this);
        fixed.setOrientation(LinearLayout.VERTICAL);
        fixed.setBackground(roundRect(CARD, 14, 0));
        fixed.setPadding(0, dp(4), 0, dp(4));

        fixed.addView(fixedEntry("\uD83D\uDCAC", "讨论", Color.parseColor("#3FD9C4"),
                v -> {
                    cxBack.push(() -> showCxTasks(c));
                    openDiscussion(c);
                }));
        View line1 = new View(this);
        LinearLayout.LayoutParams l1p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        l1p.setMargins(dp(58), 0, dp(10), 0);
        line1.setLayoutParams(l1p);
        line1.setBackgroundColor(STROKE);
        fixed.addView(line1);

        fixed.addView(fixedEntry("\uD83D\uDCDD", "作业", Color.parseColor("#3FD9C4"),
                v -> {
                    cxBack.push(() -> showCxTasks(c));
                    showCxWork(c);
                }));
        View line2 = new View(this);
        LinearLayout.LayoutParams l2p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        l2p.setMargins(dp(58), 0, dp(10), 0);
        line2.setLayoutParams(l2p);
        line2.setBackgroundColor(STROKE);
        fixed.addView(line2);
        fixed.addView(fixedEntry("\uD83D\uDCDD", "考试", Color.parseColor("#E8452B"),
                v -> {
                    cxBack.push(() -> showCxTasks(c));
                    showCxExams(c);
                }));

        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(10), 0, dp(4));
        col.addView(fixed, flp);

        // 任务列表区
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(6), 0, 0);
        col.addView(box);

        sv.addView(col);
        contentArea.addView(sv, fullParams());

        TextView loading = new TextView(this);
        loading.setText("正在读取任务…");
        loading.setTextSize(13);
        loading.setTextColor(TXT_SUB);
        loading.setPadding(dp(6), dp(14), 0, dp(14));
        box.addView(loading);

        new Thread(() -> {
            final java.util.List<CxApi.Task> list = cxApi.tasks(c);
            postUi(() -> {
                box.removeAllViews();
                if (list.isEmpty()) {
                    status2(box, "暂无进行中的任务");
                    return;
                }
                for (CxApi.Task task : list) box.addView(taskRow(task, c));
            });
        }).start();
    }

    /** 把链接交给学习通 App（依次尝试：带链接打开 → 打开首页） */
    private void openChaoxingApp(String url) {
        final String pkg = "com.chaoxing.mobile";
        try {
            getPackageManager().getPackageInfo(pkg, 0);
        } catch (Exception e) {
            toast("未安装学习通 App，请先安装后再扫登录码");
            return;
        }

        // ① 带链接打开（学习通会显示确认登录页）
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            toast("已交给学习通，请点「确认登录」");
            return;
        } catch (Exception ignored) {}

        // ② 退而求其次：打开学习通首页
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                toast("已打开学习通，请用「扫一扫」扫登录码");
                return;
            }
        } catch (Exception ignored) {}

        toast("打不开学习通");
    }

    /** 点作业/考试 → 打开学习通 App */
    private void openInChaoxingApp(String url, String title) {
        final String pkg = "com.chaoxing.mobile";
        try {
            getPackageManager().getPackageInfo(pkg, 0);
        } catch (Exception e) {
            toast("未安装学习通 App");
            return;
        }
        // 优先用学习通分享回调深链打开具体作业/考试页
        if (url != null && !url.isEmpty()) {
            String deep = "chaoxingshareback://jump?sharebacktype=1"
                    + "&url=" + android.net.Uri.encode(url)
                    + "&title=" + android.net.Uri.encode(title == null ? "" : title);
            // ① 直接指定学习通的 JumpActivity（最可靠）
            try {
                Intent d = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(deep));
                d.setClassName("com.chaoxing.mobile",
                        "com.chaoxing.mobile.activity.JumpActivity");
                d.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(d);
                return;
            } catch (Throwable ignored) {}
            // ② 退回按 package + scheme 启动
            try {
                Intent d = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(deep));
                d.setPackage(pkg);
                d.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(d);
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
        } catch (Exception ignored) {}
        toast("打不开学习通");
    }

    /** 打开讨论区 */
    private void openDiscussion(final CxApi.Course c) {
        toast("正在打开讨论区…");
        new Thread(() -> {
            final String url = cxApi.discussionUrl(c);
            postUi(() -> openInChaoxingApp(url, c.name + " · 讨论"));
        }).start();
    }

    /** 固定入口行（讨论 / 作业考试） */
    private LinearLayout fixedEntry(String icon, String title, int color, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(18);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(roundRect(color, 10, 0));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        row.addView(ic);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(TXT_SUB);
        row.addView(arrow);

        row.setOnClickListener(onClick);
        return row;
    }

    /** 一条任务 */
    private View taskRow(final CxApi.Task task, final CxApi.Course course) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(13), dp(6), dp(13));

        // 左侧类型标签
        TextView tag = new TextView(this);
        String kind = task.kind.isEmpty() ? "任务" : task.kind;
        String shortKind = kind.length() > 3 ? kind.substring(0, 2) : kind;
        tag.setText(shortKind);
        tag.setTextSize(11);
        tag.setTextColor(Color.WHITE);
        tag.setGravity(Gravity.CENTER);
        tag.setBackground(roundRect(kindColor(kind), 8, 0));
        tag.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        row.addView(tag);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, 0, 0);

        TextView title = new TextView(this);
        title.setText(task.title);
        title.setTextSize(14);
        title.setTextColor(TXT_MAIN);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(title);

        if (!task.end.isEmpty()) {
            TextView et = new TextView(this);
            et.setText("结束时间：" + task.end);
            et.setTextSize(11);
            et.setTextColor(TXT_SUB);
            et.setPadding(0, dp(4), 0, 0);
            mid.addView(et);
        }
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(18);
        arrow.setTextColor(TXT_SUB);
        row.addView(arrow);

        row.setOnClickListener(v -> {
            if (task.url != null && !task.url.isEmpty()) {
                openInChaoxingApp(task.url, task.title);
            } else {
                cxBack.push(() -> showCxTasks(course));
                openCxCourse(course);
            }
        });
        // 分隔线
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(row);
        View line = new View(this);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        llp.setMargins(dp(60), 0, 0, 0);
        line.setLayoutParams(llp);
        line.setBackgroundColor(STROKE);
        wrap.addView(line);
        return wrap;
    }

    private int kindColor(String kind) {
        if (kind.contains("签到")) return Color.parseColor("#FF6B6B");
        if (kind.contains("作业") || kind.contains("考试")) return Color.parseColor("#4B8CF7");
        if (kind.contains("讨论")) return Color.parseColor("#3FD9C4");
        if (kind.contains("练习")) return Color.parseColor("#FBBF24");
        if (kind.contains("抢答")) return Color.parseColor("#FFA940");
        return Color.parseColor("#94A3B8");
    }

    private void openCxCourse(final CxApi.Course c) {
        releaseWebViewRef();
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
        back.setOnClickListener(v -> goCxBack());
        head.addView(back);

        TextView t = new TextView(this);
        t.setText(c.name);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView workBtn = new TextView(this);
        workBtn.setText("作业");
        workBtn.setTextSize(12);
        workBtn.setTextColor(BLUE);
        workBtn.setPadding(dp(10), dp(6), dp(2), dp(6));
        workBtn.setOnClickListener(v -> {
            cxBack.push(() -> openCxCourse(c));
            showCxWork(c);
        });
        head.addView(workBtn);
        col.addView(head);

        WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportMultipleWindows(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setSupportMultipleWindows(true);                 // 支持 target=_blank
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        try { if (Build.VERSION.SDK_INT >= 29) ws.setForceDark(WebSettings.FORCE_DARK_OFF); } catch (Exception ignored) {}
        wv.setBackgroundColor(Color.WHITE);
        ws.setUserAgentString("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36");

        for (String kv : cxApi.cookie.split(";")) {
            String[] kvp = kv.trim().split("=", 2);
            if (kvp.length == 2) {
                CookieManager.getInstance().setCookie("https://mooc1.chaoxing.com", kvp[0] + "=" + kvp[1]);
                CookieManager.getInstance().setCookie("https://mobilelearn.chaoxing.com", kvp[0] + "=" + kvp[1]);
                CookieManager.getInstance().setCookie("https://i.chaoxing.com", kvp[0] + "=" + kvp[1]);
            }
        }
        CookieManager.getInstance().flush();

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleWebViewScheme(url);
            }
        });
        wv.setWebChromeClient(new WebChromeClient());
        webViewRef = wv;
        wv.loadUrl(cxApi.courseUrl(c));
        col.addView(wv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentArea.addView(col, fullParams());
    }

    /** 原生考试列表 */
    /** 作业列表（原生渲染，点击直达具体作业） */
    private void showCxWork(final CxApi.Course c) {
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(18), dp(16), dp(20));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(TXT_MAIN);
        back.setGravity(Gravity.CENTER);
        back.setBackground(roundRect(CARD, 20, 0));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        back.setOnClickListener(v -> goCxBack());
        head.addView(back);

        TextView t = new TextView(this);
        t.setText(c.name + " · 作业");
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(t);
        col.addView(head);

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(12), 0, 0);
        col.addView(box);

        sv.addView(col);
        contentArea.addView(sv, fullParams());

        TextView loading = new TextView(this);
        loading.setText("正在读取作业…");
        loading.setTextSize(13);
        loading.setTextColor(TXT_SUB);
        loading.setPadding(dp(4), dp(12), 0, dp(12));
        box.addView(loading);

        new Thread(() -> {
            final java.util.List<CxApi.WorkItem> list = cxApi.workItems(c);
            postUi(() -> {
                box.removeAllViews();
                if (list.isEmpty()) {
                    status2(box, "这门课暂时没有作业");
                    return;
                }
                for (CxApi.WorkItem w : list) {
                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.HORIZONTAL);
                    card.setGravity(Gravity.CENTER_VERTICAL);
                    card.setBackground(roundRect(CARD, 14, 0));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(0, dp(5), 0, dp(5));
                    card.setPadding(dp(14), dp(14), dp(14), dp(14));
                    card.setLayoutParams(lp);

                    TextView tag = new TextView(this);
                    tag.setText("作业");
                    tag.setTextSize(11);
                    tag.setTextColor(Color.WHITE);
                    tag.setGravity(Gravity.CENTER);
                    boolean pending = w.status.contains("未交") || w.status.contains("待做");
                    tag.setBackground(roundRect(pending ? Color.parseColor("#4B8CF7") : Color.parseColor("#94A3B8"), 8, 0));
                    tag.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
                    card.addView(tag);

                    LinearLayout mid = new LinearLayout(this);
                    mid.setOrientation(LinearLayout.VERTICAL);
                    mid.setPadding(dp(12), 0, 0, 0);

                    TextView nm = new TextView(this);
                    nm.setText(w.title);
                    nm.setTextSize(14);
                    nm.setTypeface(Typeface.DEFAULT_BOLD);
                    nm.setTextColor(TXT_MAIN);
                    nm.setMaxLines(2);
                    mid.addView(nm);

                    TextView info = new TextView(this);
                    String sub = w.status;
                    if (!w.remain.isEmpty()) sub = sub.isEmpty() ? w.remain : sub + " · " + w.remain;
                    info.setText(sub);
                    info.setTextSize(11);
                    info.setTextColor(pending ? Color.parseColor("#FFA940") : TXT_SUB);
                    info.setPadding(0, dp(4), 0, 0);
                    mid.addView(info);

                    card.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView arrow = new TextView(this);
                    arrow.setText("›");
                    arrow.setTextSize(18);
                    arrow.setTextColor(TXT_SUB);
                    card.addView(arrow);

                    final String wUrl = w.url;
                    final String wTitle = w.title;
                    card.setOnClickListener(v -> openInChaoxingApp(wUrl, wTitle));
                    box.addView(card);
                }
            });
        }).start();
    }

    /** 原生考试列表 */
    /** 原生考试列表 */
    private void showCxExams(final CxApi.Course c) {
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(18), dp(20), dp(18), dp(20));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(TXT_MAIN);
        back.setGravity(Gravity.CENTER);
        back.setBackground(roundRect(CARD, 20, 0));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        back.setOnClickListener(v -> goCxBack());
        head.addView(back);

        TextView t = new TextView(this);
        t.setText(c.name + " · 考试");
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TXT_MAIN);
        t.setPadding(dp(12), 0, 0, 0);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(t);
        col.addView(head);

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(14), 0, 0);
        col.addView(box);

        sv.addView(col);
        contentArea.addView(sv, fullParams());

        TextView loading = new TextView(this);
        loading.setText("正在读取考试…");
        loading.setTextSize(13);
        loading.setTextColor(TXT_SUB);
        loading.setPadding(dp(4), dp(12), 0, dp(12));
        box.addView(loading);

        new Thread(() -> {
            final java.util.List<CxApi.Work> list = cxApi.exams(c);
            postUi(() -> {
                box.removeAllViews();
                if (list.isEmpty()) {
                    status2(box, "这门课暂时没有考试");
                    return;
                }
                for (CxApi.Work w : list) {
                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setBackground(roundRect(CARD, 14, 0));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(0, dp(5), 0, dp(5));
                    card.setPadding(dp(14), dp(13), dp(14), dp(13));
                    card.setLayoutParams(lp);

                    TextView nm = new TextView(this);
                    nm.setText(w.title);
                    nm.setTextSize(14);
                    nm.setTypeface(Typeface.DEFAULT_BOLD);
                    nm.setTextColor(TXT_MAIN);
                    nm.setMaxLines(2);
                    card.addView(nm);

                    TextView info = new TextView(this);
                    info.setText("考试时间 " + w.deadline + "  ·  " + w.status);
                    info.setTextSize(11);
                    info.setTextColor(w.status.contains("待做")
                            ? Color.parseColor("#FFA940") : TXT_SUB);
                    info.setPadding(0, dp(5), 0, 0);
                    card.addView(info);

                    final String examUrl = (w.url != null && !w.url.isEmpty())
                            ? w.url : cxApi.examPageUrl(c);
                    final String examTitle = w.title;
                    card.setOnClickListener(v -> openInChaoxingApp(examUrl, examTitle));
                    box.addView(card);
                }
            });
        }).start();
    }

    /** 原生作业列表 */
    /** 首页：今日课程 + 待办作业 */
    private void showHome() {
        try {
            showHomeInner();
        } catch (Throwable e) {
            // 把错误直接显示在页面上，方便定位
            try {
                contentArea.removeAllViews();
                ScrollView sv = new ScrollView(this);
                TextView err = new TextView(this);
                StringBuilder sb = new StringBuilder();
                sb.append("首页出错：\n").append(e.getClass().getName()).append("\n");
                sb.append(e.getMessage()).append("\n\n");
                StackTraceElement[] st = e.getStackTrace();
                for (int i = 0; i < Math.min(6, st.length); i++) {
                    sb.append(st[i].toString()).append("\n");
                }
                err.setText(sb.toString());
                err.setTextSize(11);
                err.setTextColor(0xFFFF6B6B);
                err.setPadding(dp(16), dp(16), dp(16), dp(16));
                sv.addView(err);
                contentArea.addView(sv, fullParams());
            } catch (Throwable ignored) {}
        }
    }

    private void showHomeInner() {
        currentTab = 0;
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        homeDayKey = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        refreshNav();
        contentArea.removeAllViews();

        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(20), dp(16), dp(20));

        // 下拉刷新提示（默认隐藏）
        final TextView refreshTip = new TextView(this);
        refreshTip.setText("↓ 松开刷新");
        refreshTip.setTextSize(13);
        refreshTip.setTextColor(BLUE);
        refreshTip.setGravity(Gravity.CENTER);
        refreshTip.setPadding(0, 0, 0, dp(8));
        refreshTip.setVisibility(View.GONE);
        col.addView(refreshTip);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(menuButton());

        TextView title = new TextView(this);
        title.setText("首页");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TXT_MAIN);
        title.setPadding(dp(12), 0, 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView hint = new TextView(this);
        hint.setText("下拉刷新");
        hint.setTextSize(11);
        // 反着主题来，保证看得清
        hint.setTextColor(isDark ? Color.parseColor("#CCFFFFFF") : Color.parseColor("#CC333333"));
        hint.setPadding(0, dp(2), dp(4), 0);
        titleRow.addView(hint);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, 0, dp(14));
        col.addView(titleRow, tlp);

        // ── 今日课程卡片 ──
        LinearLayout todayCard = new LinearLayout(this);
        todayCard.setOrientation(LinearLayout.VERTICAL);
        todayCard.setBackground(roundRect(CARD, 18, 0));
        todayCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        java.util.Calendar cal = java.util.Calendar.getInstance();
        int dow = cal.get(java.util.Calendar.DAY_OF_WEEK);
        int idx = (dow + 5) % 7;   // 周一=0
        String[] wd = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
        String dateStr = (cal.get(java.util.Calendar.MONTH) + 1) + "月"
                + cal.get(java.util.Calendar.DAY_OF_MONTH) + "日 " + wd[idx];

        LinearLayout todayHead = new LinearLayout(this);
        todayHead.setOrientation(LinearLayout.HORIZONTAL);
        todayHead.setGravity(Gravity.CENTER_VERTICAL);

        TextView td = new TextView(this);
        td.setText("📅 今天");
        td.setTextSize(14);
        td.setTypeface(Typeface.DEFAULT_BOLD);
        td.setTextColor(TXT_MAIN);
        todayHead.addView(td);

        weekBtn = new TextView(this);
        weekBtn.setText(curWeekNo > 0 ? (" 第" + curWeekNo + "周") : "");
        weekBtn.setTextSize(11);
        weekBtn.setTextColor(TXT_SUB);
        todayHead.addView(weekBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tdate = new TextView(this);
        tdate.setText(dateStr);
        tdate.setTextSize(11);
        tdate.setTextColor(TXT_SUB);
        todayHead.addView(tdate);
        todayCard.addView(todayHead);

        // 课程状态提示（全部上完时显示）
        dayStatus = new TextView(this);
        dayStatus.setTextSize(11);
        dayStatus.setTextColor(TXT_SUB);
        dayStatus.setPadding(0, dp(8), 0, 0);
        dayStatus.setVisibility(View.GONE);
        todayCard.addView(dayStatus);

        final LinearLayout todayList = new LinearLayout(this);
        todayList.setOrientation(LinearLayout.VERTICAL);
        todayList.setPadding(0, dp(10), 0, 0);
        todayCard.addView(todayList);
        homeTodayBox = todayList;

        col.addView(todayCard);

        // ── 待办作业 ──
        TextView secTitle = new TextView(this);
        secTitle.setText("作业 / 考试");
        secTitle.setTextSize(13);
        secTitle.setTextColor(TXT_SUB);
        secTitle.setTypeface(Typeface.DEFAULT_BOLD);
        secTitle.setPadding(dp(4), dp(22), 0, dp(8));
        col.addView(secTitle);

        final LinearLayout homeworkBox = new LinearLayout(this);
        homeworkBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(homeworkBox);

        sv.addView(col);

        // 下拉刷新
        final float[] startY = {0};
        final boolean[] pulled = {false};
        sv.setOnTouchListener((v, e) -> {
            int act = e.getAction();
            if (act == android.view.MotionEvent.ACTION_DOWN) {
                startY[0] = e.getY();
                pulled[0] = false;
            } else if (act == android.view.MotionEvent.ACTION_MOVE) {
                if (startY[0] > 0 && sv.getScrollY() == 0) {
                    float dy = e.getY() - startY[0];
                    if (dy > 60) {
                        refreshTip.setVisibility(View.VISIBLE);
                        refreshTip.setText(dy > 180 ? "| 松开刷新" : "↓ 继续下拉");
                        refreshTip.setTextColor(dy > 180 ? BLUE : TXT_SUB);
                        if (dy > 180) pulled[0] = true;
                    }
                }
            } else if (act == android.view.MotionEvent.ACTION_UP
                    || act == android.view.MotionEvent.ACTION_CANCEL) {
                refreshTip.setVisibility(View.GONE);
                if (pulled[0]) {
                    pulled[0] = false;
                    homeWorksCache = null;   // 强制重新拉
                    todayCoursesCache = null;
                    toast("刷新中…");
                    showHome();
                    return true;
                }
            }
            return false;
        });

        contentArea.addView(sv, fullParams());

        if (guestMode) {
            addLoginPrompt(todayList, true);
            addLoginPrompt(homeworkBox, true);
        } else {
            // 填充今日课程
            fillTodayCourses(todayList, idx);

            // 填充作业（需要学习通登录）
            fillHomeWorks(homeworkBox);
        }
    }

    /** 今日课程（异步从平台拉） */
    /** 渲染今日课程（缓存和网络共用） */
    private void renderTodayCourses(final LinearLayout box,
                                    final java.util.List<String[]> data,
                                    final String tomorrowF,
                                    final String errF) {
            box.removeAllViews();
            if (errF != null) {
                TextView e = new TextView(this);
                e.setText("课表加载失败：" + errF);
                e.setTextSize(12);
                e.setTextColor(TXT_SUB);
                e.setPadding(dp(4), dp(8), 0, dp(4));
                box.addView(e);
                return;
            }
            // 先更新顶部周次（无论今天有没有课都要更新）
            if (weekBtn != null) {
                weekBtn.setText(curWeekNo > 0 ? (" 第" + curWeekNo + "周") : "");
            }

            if (data.isEmpty()) {
                TextView e = new TextView(this);
                e.setText("今天没有课");
                e.setTextSize(13);
                e.setTextColor(TXT_SUB);
                e.setPadding(dp(4), dp(8), 0, dp(4));
                box.addView(e);
                return;
            }

            // 当前时间（分钟），用于「现在」时间线的位置与下课判断
            java.util.Calendar nowCal = java.util.Calendar.getInstance();
            int nowMin = nowCal.get(java.util.Calendar.HOUR_OF_DAY) * 60
                    + nowCal.get(java.util.Calendar.MINUTE);

            // 判断今天的课是否都上完了
            try {
                String lastEnd = "";
                if (!data.isEmpty()) {
                    String t = data.get(data.size() - 1)[2];
                    int d2 = t.indexOf('-');
                    if (d2 > 0) lastEnd = t.substring(d2 + 1).trim();
                }
                int lastEndMin = parseHHMM(lastEnd);
                if (lastEndMin > 0 && nowMin > lastEndMin) {
                    dayStatus.setText("今天的课已上完");
                    dayStatus.setVisibility(View.VISIBLE);
                } else {
                    dayStatus.setVisibility(View.GONE);
                }
            } catch (Exception ignored) {}

            // 外面包一层：底层画一条贯穿竖线，上层放课程行
            FrameLayout timelineWrap = new FrameLayout(this);
            final LinearLayout courseList = new LinearLayout(this);
            courseList.setOrientation(LinearLayout.VERTICAL);

            // 不画贯穿竖线，只保留每个课程前的圆点

            timelineWrap.addView(courseList);
            box.addView(timelineWrap);

            boolean nowInserted = false;
            for (int i = 0; i < data.size(); i++) {
                String[] c = data.get(i);
                String timeStr = c[2] == null ? "" : c[2].trim();
                String tStart = timeStr, tEnd = "";
                int dash = timeStr.indexOf('-');
                if (dash > 0) {
                    tStart = timeStr.substring(0, dash).trim();
                    tEnd = timeStr.substring(dash + 1).trim();
                }
                // 「现在」线：插在第一门尚未结束的课之前；
                // 正在上的课也算在其后（即线在该节课上方），全部结束则放到最后一门之后。
                int endMin = parseHHMM(tEnd);
                if (!nowInserted && endMin > 0 && nowMin < endMin) {
                    courseList.addView(nowLine());
                    nowInserted = true;
                }

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(7), 0, dp(7));
                row.setMinimumHeight(dp(56));

                // 左侧：开始时间 / 结束时间（两行小字）
                LinearLayout timeCol = new LinearLayout(this);
                timeCol.setOrientation(LinearLayout.VERTICAL);
                timeCol.setLayoutParams(new LinearLayout.LayoutParams(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView ts = new TextView(this);
                ts.setText(tStart);
                ts.setTextSize(13);
                ts.setTextColor(BLUE);
                timeCol.addView(ts);

                if (!tEnd.isEmpty()) {
                    TextView te = new TextView(this);
                    te.setText(tEnd);
                    te.setTextSize(10);
                    te.setTextColor(TXT_SUB);
                    te.setPadding(0, dp(2), 0, 0);
                    timeCol.addView(te);
                }
                row.addView(timeCol);

                int lineColor = isDark ? 0xFFFFFFFF : 0xFF000000;

                // 中：只画圆点（竖线由外层贯穿线负责）
                FrameLayout axisBox = new FrameLayout(this);
                axisBox.setLayoutParams(new LinearLayout.LayoutParams(dp(16), ViewGroup.LayoutParams.MATCH_PARENT));

                TextView dot = new TextView(this);
                dot.setText("●");
                dot.setTextSize(8);
                dot.setTextColor(lineColor);
                dot.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(10), dp(10));
                dotLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                dotLp.topMargin = dp(4);
                axisBox.addView(dot, dotLp);

                row.addView(axisBox);

                // 右侧：课程名 + 教室
                LinearLayout mid = new LinearLayout(this);
                mid.setOrientation(LinearLayout.VERTICAL);

                TextView nm = new TextView(this);
                nm.setText(c[0]);
                nm.setTextSize(13.5f);
                nm.setTextColor(TXT_MAIN);
                nm.setMaxLines(2);
                nm.setLineSpacing(0, 1.1f);
                mid.addView(nm);

                if (c[1] != null && !c[1].isEmpty() && !"null".equals(c[1]) && !"-".equals(c[1])) {
                    TextView rm = new TextView(this);
                    rm.setText(c[1]);
                    rm.setTextSize(10.5f);
                    rm.setTextColor(TXT_SUB);
                    rm.setPadding(0, dp(2), 0, 0);
                    mid.addView(rm);
                }
                row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                courseList.addView(row);
            }
            if (!nowInserted) {
                courseList.addView(nowLine());
            }

            // 明天第一节
            String tomorrow = tomorrowF == null ? "" : tomorrowF;
            if (true) {
                LinearLayout tipRow = new LinearLayout(this);
                tipRow.setOrientation(LinearLayout.HORIZONTAL);
                tipRow.setPadding(0, dp(12), 0, dp(4));

                TextView labelT = new TextView(this);
                labelT.setText("明天第一节");
                labelT.setTextSize(11);
                labelT.setTextColor(TXT_SUB);
                labelT.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                tipRow.addView(labelT);
                box.addView(tipRow);

                if (tomorrow.isEmpty()) {
                    TextView none = new TextView(this);
                    none.setText("明天没课");
                    none.setTextSize(12);
                    none.setTextColor(TXT_SUB);
                    none.setPadding(0, dp(4), 0, 0);
                    box.addView(none);
                    return;
                }

                String[] parts = tomorrow.split("\\|");
                LinearLayout tr = new LinearLayout(this);
                tr.setOrientation(LinearLayout.HORIZONTAL);
                tr.setPadding(0, dp(6), 0, 0);

                TextView tt = new TextView(this);
                tt.setText(parts[0]);
                tt.setTextSize(13);
                tt.setTextColor(TXT_SUB);
                tt.setTypeface(Typeface.DEFAULT_BOLD);
                tt.setLayoutParams(new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
                tr.addView(tt);

                TextView od = new TextView(this);
                od.setText("○");
                od.setTextSize(9);
                od.setTextColor(TXT_SUB);
                od.setPadding(0, dp(2), dp(8), 0);
                tr.addView(od);

                LinearLayout tCol = new LinearLayout(this);
                tCol.setOrientation(LinearLayout.VERTICAL);

                TextView tn = new TextView(this);
                tn.setText(parts.length > 1 ? parts[1] : "");
                tn.setTextSize(14);
                tn.setTextColor(TXT_MAIN);
                tCol.addView(tn);

                if (parts.length > 2 && !parts[2].isEmpty() && !"null".equals(parts[2])) {
                    TextView tr2 = new TextView(this);
                    tr2.setText(parts[2]);
                    tr2.setTextSize(11);
                    tr2.setTextColor(TXT_SUB);
                    tr2.setPadding(0, dp(3), 0, 0);
                    tCol.addView(tr2);
                }
                tr.addView(tCol);

                box.addView(tr);
            }
    }

    /** 单独刷新当前周（不管课表有没有缓存） */
    private void refreshCurrentWeek() {
        new Thread(() -> {
            try {
                if (api == null) api = new Api();
                if (!api.hasToken()) return;              // 不再自动登录
                JSONObject wk = api.currentWeek().optJSONObject("data");
                if (wk == null) return;
                final int w = wk.optInt("week", 0);
                if (w <= 0) return;
                curWeekNo = w;
                postUi(() -> {
                    if (weekBtn != null) {
                        weekBtn.setText(" 第" + w + "周");
                    }
                });
            } catch (Throwable ignored) {}
        }).start();
    }

    private void fillTodayCourses(final LinearLayout box, final int dayIdx) {
        // 周次每次都单独刷新（很轻，不受课表缓存影响）
        refreshCurrentWeek();

        // 缓存命中：主线程直接渲染，不发请求（必须在 new Thread 之前！）
        if (todayCoursesCache != null && cachedDayIdx == dayIdx) {
            renderTodayCourses(box, todayCoursesCache, tomorrowCache, null);
            return;
        }

        new Thread(() -> {
            final java.util.List<String[]> list = new java.util.ArrayList<>();
            String err = null;
            String tomorrowInfo = null;
            try {
                if (api == null) api = new Api();
                String authErr = ensureApiSession();
                if (authErr != null) {
                    final String ae = authErr;
                    postUi(() -> renderTodayCourses(box, list, null, ae));
                    return;
                }

                JSONObject wk = api.currentWeek().optJSONObject("data");
                if (wk == null) { err = api.hasToken() ? "读取周次失败" : "登录已失效，请重新登录"; }
                else {
                    String sid = wk.optString("semesterId");
                    int week = wk.optInt("week", 1);
                    curWeekNo = week;   // 让顶部「第N周」能显示
                    JSONObject td = api.timetable(sid, week).optJSONObject("data");
                    JSONArray periods = td != null ? td.optJSONArray("periods") : null;
                    JSONArray limits = td != null && td.optJSONObject("timetable") != null
                            ? td.optJSONObject("timetable").optJSONArray("periodLimits") : null;

                    if (periods == null) { err = "课表为空"; }
                    else {
                        String key = DAY_KEYS_MON[dayIdx];
                        for (int i = 0; i < periods.length(); i++) {
                            JSONObject cell = periods.optJSONObject(i).optJSONObject(key);
                            if (cell == null || cell.optJSONObject("course") == null) continue;
                            String name = cell.optJSONObject("course").optString("label");
                            JSONArray rooms = cell.optJSONArray("rooms");
                            String room = rooms != null && rooms.length() > 0
                                    ? rooms.optJSONObject(0).optString("label") : "";
                            list.add(new String[]{name, room, periodTime(limits, i)});
                        }
                    }
                }
                // 顺带取「明天第一节」（必须在后台线程，否则被 NetworkOnMainThread 拦）
                try {
                    tomorrowInfo = getTomorrowFirstCourse();
                } catch (Throwable ignored) {}

            } catch (Exception e) {
                err = e.getMessage();
            }

            final String errF = err;
            final java.util.List<String[]> data = list;
            final String tomorrowF = tomorrowInfo;
            todayCoursesCache = data;
            tomorrowCache = tomorrowF;
            cachedDayIdx = dayIdx;
            postUi(() -> renderTodayCourses(box, data, tomorrowF, errF));
        }).start();
    }

    /** 判断是否未完成（待做/未交 且 不是已完成/待批阅） */
    private boolean isPending(String status) {
        String st = status == null ? "" : status;
        boolean finished = st.contains("已完成") || st.contains("已交")
                || st.contains("已批阅") || st.contains("待批阅")
                || st.contains("已过期") || st.contains("已结束");
        boolean pending = st.contains("待做") || st.contains("未交")
                || st.contains("未提交") || st.contains("未完成");
        return pending && !finished;
    }

    /** 判断现在是否落在 tEnd 和 nextStart 之间 */
    private boolean isNowBetween(String tEnd, String nextStart) {
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            int nowMin = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
            int endMin = parseHHMM(tEnd);
            int nextMin = parseHHMM(nextStart);
            if (endMin < 0 || nextMin < 0) return false;
            return nowMin > endMin && nowMin < nextMin;
        } catch (Exception e) {
            return false;
        }
    }

    private int parseHHMM(String s) {
        try {
            String t = s.trim();
            if (t.isEmpty()) return -1;
            String[] p = t.split(":");
            if (p.length < 2) return -1;
            return Integer.parseInt(p[0].trim()) * 60 + Integer.parseInt(p[1].trim());
        } catch (Exception e) {
            return -1;
        }
    }

    /** 「现在」时间线 */
    private LinearLayout nowLine() {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(4), 0, dp(4));

        java.util.Calendar c = java.util.Calendar.getInstance();
        String nowStr = String.format(java.util.Locale.US, "%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));

        TextView tm = new TextView(this);
        tm.setText(nowStr);
        tm.setTextSize(11);
        tm.setTextColor(BLUE);
        tm.setLayoutParams(new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        line.addView(tm);

        View bar = new View(this);
        bar.setBackgroundColor(BLUE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(1), 1f);
        blp.setMargins(0, 0, dp(8), 0);
        bar.setLayoutParams(blp);
        line.addView(bar);

        TextView lb = new TextView(this);
        lb.setText("现在");
        lb.setTextSize(11);
        lb.setTextColor(BLUE);
        line.addView(lb);
        return line;
    }

    /** 明天第一节：[时间, 课程名] */
    private String getTomorrowFirstCourse() {
        try {
            if (api == null) api = new Api();
            if (!api.hasToken()) return null;
            JSONObject wk = api.currentWeek().optJSONObject("data");
            if (wk == null) return null;
            String sid = wk.optString("semesterId");
            int week = wk.optInt("week", 1);
            JSONObject td = api.timetable(sid, week).optJSONObject("data");
            if (td == null) return null;
            JSONArray periods = td.optJSONArray("periods");
            JSONArray limits = td.optJSONObject("timetable") != null
                    ? td.optJSONObject("timetable").optJSONArray("periodLimits") : null;
            if (periods == null) return null;

            int tomorrowIdx = (java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7 + 1;
            tomorrowIdx = tomorrowIdx % 7;
            String key = DAY_KEYS_MON[tomorrowIdx];
            for (int i = 0; i < periods.length(); i++) {
                JSONObject cell = periods.optJSONObject(i).optJSONObject(key);
                if (cell == null || cell.optJSONObject("course") == null) continue;
                String name = cell.optJSONObject("course").optString("label");
                JSONArray rooms2 = cell.optJSONArray("rooms");
                String roomN = rooms2 != null && rooms2.length() > 0
                        ? rooms2.optJSONObject(0).optString("label") : "";
                String time = periodTime(limits, i);
                int d = time.indexOf('-');
                if (d > 0) time = time.substring(0, d).trim();
                return time + "|" + name + "|" + roomN;
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** 首页的作业列表（优先用缓存，避免每次切 Tab 都重新请求） */
    private void fillHomeWorks(final LinearLayout box) {
        if (cxApi == null) cxApi = new CxApi();
        cxApi.cookie = SecurePrefs.getString(this, "cx_cookie", "");

        if (!cxApi.loggedIn()) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundRect(CARD, 14, 0));
            card.setPadding(dp(14), dp(14), dp(14), dp(14));

            TextView t = new TextView(this);
            t.setText("登录学习通后可查看作业");
            t.setTextSize(13);
            t.setTextColor(TXT_SUB);
            card.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView go = new TextView(this);
            go.setText("去登录 ›");
            go.setTextSize(13);
            go.setTextColor(BLUE);
            go.setOnClickListener(v -> switchTab(2));
            card.addView(go);
            box.addView(card);
            return;
        }

        // 有缓存先直接渲染（秒出）
        if (homeWorksCache != null) {
            renderHomeWorks(homeWorksCache, box);
            // 后台静默更新，不打断阅读
            loadHomeWorksQuietly();
            return;
        }

        TextView loading = new TextView(this);
        loading.setText("正在读取作业…");
        loading.setTextSize(12);
        loading.setTextColor(TXT_SUB);
        loading.setPadding(dp(4), dp(10), 0, dp(10));
        box.addView(loading);

        new Thread(() -> {
            final java.util.List<Object[]> items = fetchHomeWorks();
            homeWorksCache = items;
            postUi(() -> renderHomeWorks(items, box));
        }).start();
    }

    /** 后台静默拉一次，有变化才刷新界面 */
    private void loadHomeWorksQuietly() {
        new Thread(() -> {
            final java.util.List<Object[]> items = fetchHomeWorks();
            final int oldSize = homeWorksCache == null ? -1 : homeWorksCache.size();
            homeWorksCache = items;
            if (items.size() != oldSize && currentTab == 0) {
                postUi(this::showHome);
            }
        }).start();
    }

    /** 真正去拉作业 + 考试 */
    private java.util.List<Object[]> fetchHomeWorks() {
        java.util.List<Object[]> items = new java.util.ArrayList<>();
        try {
            java.util.List<CxApi.Course> cs = cxApi.courses();
            for (CxApi.Course c : cs) {
                java.util.List<CxApi.Work> ws = cxApi.works(c);
                for (CxApi.Work w : ws) {
                    if (isPending(w.status)) {
                        items.add(new Object[]{c.name, w.title, w.deadline, w.status, c, "作业"});
                    }
                }
                java.util.List<CxApi.Work> es = cxApi.exams(c);
                for (CxApi.Work w : es) {
                    if (isPending(w.status)) {
                        items.add(new Object[]{c.name, w.title, w.deadline, w.status, c, "考试"});
                    }
                }
            }
        } catch (Throwable ignored) {}
        return items;
    }

    /** 渲染作业列表 */
    private void renderHomeWorks(java.util.List<Object[]> items, LinearLayout box) {
        box.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无待办作业");
            empty.setTextSize(13);
            empty.setTextColor(TXT_SUB);
            empty.setPadding(dp(4), dp(10), 0, dp(10));
            box.addView(empty);
            return;
        }
        for (Object[] it : items) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundRect(CARD, 14, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(4), 0, dp(4));
            card.setPadding(dp(14), dp(13), dp(14), dp(13));
            card.setLayoutParams(lp);

            LinearLayout titleRow2 = new LinearLayout(this);
            titleRow2.setOrientation(LinearLayout.HORIZONTAL);
            titleRow2.setGravity(Gravity.CENTER_VERTICAL);

            boolean isExam = "考试".equals(String.valueOf(it[5]));
            if (isExam) {
                TextView tag = new TextView(this);
                tag.setText("考试");
                tag.setTextSize(10);
                tag.setTextColor(Color.WHITE);
                tag.setGravity(Gravity.CENTER);
                tag.setBackground(roundRect(Color.parseColor("#E8452B"), 6, 0));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(32), dp(18));
                tp.setMargins(0, 0, dp(8), 0);
                tag.setLayoutParams(tp);
                titleRow2.addView(tag);
            }

            TextView nm = new TextView(this);
            nm.setText(String.valueOf(it[1]));
            nm.setTextSize(14);
            nm.setTypeface(Typeface.DEFAULT_BOLD);
            nm.setTextColor(TXT_MAIN);
            nm.setMaxLines(2);
            titleRow2.addView(nm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(titleRow2);

            TextView info = new TextView(this);
            String prefix = isExam ? "考试时间 " : "截止 ";
            info.setText(String.valueOf(it[0]) + " · " + prefix + it[2] + " · " + it[3]);
            info.setTextSize(11);
            info.setTextColor(Color.parseColor("#FFA940"));
            info.setPadding(0, dp(5), 0, 0);
            card.addView(info);

            final CxApi.Course course = (CxApi.Course) it[4];
            final boolean examItem = isExam;
            card.setOnClickListener(v -> {
                switchTab(2);
                cxBack.push(() -> {
                    if (currentTab != 0) switchTab(0);
                });
                if (examItem) showCxExams(course); else showCxWork(course);
            });
            box.addView(card);
        }
    }

    /** 判断现在是否落在 tEnd 和 nextStart 之间 */

    private void showSchedule() {
        currentTab = 1;
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        dayWatch.removeCallbacksAndMessages(null);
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

        weekPrevBtn = weekNavButton(R.drawable.ic_chevron_left, v -> switchWeek(-1));

        weekText = new TextView(this);
        weekText.setTextSize(16);
        weekText.setTextColor(TXT_MAIN);
        weekText.setTypeface(Typeface.DEFAULT_BOLD);
        weekText.setGravity(Gravity.CENTER);
        weekText.setText("加载中…");
        weekText.setOnClickListener(v -> pickWeek());
        weekText.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        weekNextBtn = weekNavButton(R.drawable.ic_chevron_right, v -> switchWeek(1));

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
        tip.setTextColor(TXT_SUB);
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
                        allCourses.clear();      // 清缓存，刷新才真的重新拉数据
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

        if (guestMode) {
            weekText.setText("登录后查看");
            if (head != null) head.setText("登录后查看");
            todayBox.removeAllViews();
            addLoginPrompt(todayBox, false);
            return;
        }

        // 缓存命中且同周 → 直接渲染，不发请求

        if (!allCourses.isEmpty() && shownWeek == (selectedWeek > 0 ? selectedWeek : curWeekNo)) {

            renderDay(head, todayBox);

        } else {

            loadSchedule(head, todayBox);

        }

        // 跨天/跨周自动重载：每分钟检查日期是否变了
        dayWatch.removeCallbacksAndMessages(null);
        final Runnable watcher = new Runnable() {
            @Override public void run() {
                String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
                if (!renderedDay.isEmpty() && !today.equals(renderedDay)) {
                    if (currentTab == 1) {
                        api = new Api();
                        selectedWeek = 0;
                        showSchedule();
                    }
                    return;
                }
                dayWatch.postDelayed(this, 60_000);
            }
        };
        dayWatch.postDelayed(watcher, 60_000);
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
            // 优先直接请求系统把本应用加入电池优化白名单；不支持时再打开列表手动设置
            try {
                Intent req = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(req);
                toast("请允许「智慧校园」忽略电池优化");
                return;
            } catch (Exception ignored) {}
            Intent i = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            startActivity(i);
            toast("在列表里找到「智慧校园」，选「不优化」");
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {}
            toast("请到设置 → 电池 → 应用耗电管理里允许后台运行");
        }
    }

    private void maybeRequestNotifyPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
            if (sp.getBoolean("notify_asked", false)) return;
            sp.edit().putBoolean("notify_asked", true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
        } catch (Throwable ignored) {}
    }

    private void startGuardService() {
        maybeRequestNotifyPermission();
        try {
            Intent i = new Intent(this, SignService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception ignored) {}
    }

    private void stopGuardService() {
        try { stopService(new Intent(this, SignService.class)); } catch (Exception ignored) {}
    }

    /** 设置页「通知」：请求系统允许/拒绝通知，已处理过则跳到系统通知设置 */
    private void askNotification() {
        if (Build.VERSION.SDK_INT >= 33) {
            SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED
                    || sp.getBoolean("notify_asked", false)) {
                openNotificationSettings();
                return;
            }
            sp.edit().putBoolean("notify_asked", true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
        } else {
            openNotificationSettings();
        }
    }

    private void openNotificationSettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception ignored) {}
        }
    }


    private String periodTime(JSONArray limits, int i) {
        if (limits == null || i >= limits.length()) return "";
        JSONObject pt = limits.optJSONObject(i).optJSONObject("periodTime");
        if (pt == null) return "";
        return pt.optString("timeStr", "").replace(',', '-');
    }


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
                if (wd != null) wd.setTextColor(onAccent());
                if (ddv != null) ddv.setTextColor(onAccent());
            } else if (today) {
                cell.setBackground(roundRect(withAlpha(BLUE, 0.12f), 12, 0));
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
            wrap.setBackground(roundRect(isDark ? 0x14FFFFFF : Color.WHITE, 12, 0));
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
                    || "COMPENSATE".equals(status) || "ED".equals(status)
                    || "LOA".equals(status) || signed;
            long nowMs = System.currentTimeMillis();

            if (done) {
                st.setText("已签到");
                st.setTextColor(GREEN);
            } else if ("DISABLED".equals(status)) {
                st.setText("—");
                st.setTextColor(TXT_SUB);
            } else if (isToday && begin > 0 && nowMs < begin) {
                st.setText("—");
                st.setTextColor(TXT_SUB);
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
                st.setTextColor(ORANGE);
            } else {
                st.setText("—");
                st.setTextColor(TXT_SUB);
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


    private void loadSchedule(TextView head, LinearLayout todayBox) {
        final int reqId = ++scheduleReqId;
        loading = true;
        new Thread(() -> {
            try {
                String authErr = ensureApiSession();
                if (authErr != null) {
                    final String ae = authErr;
                    postUi(() -> head.setText(ae));
                    loading = false;
                    return;
                }
                JSONObject wk = api.currentWeek().optJSONObject("data");
                if (wk == null) {
                    postUi(() -> head.setText(api.hasToken() ? "课表接口异常，稍后重试" : "登录已失效，请重新登录"));
                    loading = false;
                    return;
                }
                String sid = wk.optString("semesterId");
                int curWeek = wk.optInt("week");
                int week = selectedWeek > 0 ? selectedWeek : curWeek;
                curWeekNo = curWeek;
                curSemesterId = sid;
                if (selectedWeek <= 0) selectedWeek = curWeek;
                shownWeek = week;

                JSONObject td = api.timetable(sid, week).optJSONObject("data");
                if (td == null) {
                    postUi(() -> head.setText("课表接口异常，稍后重试"));
                    loading = false;
                    return;
                }
                JSONArray periods = td.optJSONArray("periods");
                if (periods == null) periods = new JSONArray();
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
                if (reqId != scheduleReqId) return;   // 已被新请求取代，丢弃
                postUi(() -> renderDay(head, todayBox));
            } catch (Exception e) {
                String m = e.getMessage() == null ? "网络异常" : e.getMessage();
                final String msg = m.contains("502") || m.contains("html") || m.contains("Gateway")
                        ? "学校平台暂时不可用" : m;
                if (reqId == scheduleReqId) {
                    postUi(() -> {
                        try {
                            head.setText("课表加载失败：" + msg);
                            head.setOnClickListener(v -> {
                                head.setOnClickListener(null);
                                allCourses.clear();
                                showSchedule();
                            });
                        } catch (Throwable ignored) {}
                    });
                }
            } finally {
                if (reqId == scheduleReqId) loading = false;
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

    private void switchWeek(int dir) {
        if (guestMode) { toast("请先登录"); return; }
        int cur = selectedWeek > 0 ? selectedWeek : curWeekNo;
        int target = cur + dir;
        if (target < 1) { toast("已经是第 1 周"); return; }
        if (target > maxWeek) { toast("已经是最后一周"); return; }
        selectedWeek = target;
        api = new Api();
        showSchedule();
    }


    private void pickWeek() {
        if (guestMode) { toast("请先登录"); return; }
        new Thread(() -> {
            try {
                String authErr = ensureApiSession();
                if (authErr != null) { final String ae = authErr; postUi(() -> toast("登录未成功：" + ae)); return; }
                String sid = curSemesterId;
                if (sid == null || sid.isEmpty()) {
                    JSONObject wk = api.currentWeek().optJSONObject("data");
                    if (wk == null) { postUi(() -> toast("读取周次失败，请稍后重试")); return; }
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
                postUi(() -> showWeekPicker(fmin, fmax));
            } catch (Exception e) {
                postUi(() -> toast("周次加载失败：" + e.getMessage()));
            }
        }).start();
    }

    private LinearLayout[] dayCells = new LinearLayout[7];
    private int selectedDay = -1;
    private long weekBeginMs = 0;
    private int maxWeek = 20;
    private int shownWeek = 0;
    private String curSemesterId = "";
    private long dayStartOf(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private void doSign(String activityId, String course, double lat, double lng) {
        if (activityId == null || activityId.isEmpty()) { toast("缺少活动ID"); return; }
        toast("正在签到 " + course + " …");
        new Thread(() -> {
            try {
                org.json.JSONObject r = api.checkIn(activityId, course, lat, lng);
                boolean ok = r.optBoolean("success", false) || "0".equals(r.optString("status"));
                String msg = r.optString("msg", "");
                postUi(() -> {
                    if (ok) {
                        toast("签到成功：" + course);
                        allCourses.clear();      // 清掉课表缓存，强制重新拉取签到状态
                        showSchedule();          // 重新加载
                    } else {
                        toast("签到失败：" + msg);
                    }
                });
            } catch (Exception e) {
                postUi(() -> toast("签到出错：" + e.getMessage()));
            }
        }).start();
    }

    private long parseDateOnly(String s) {
        if (s == null || s.length() < 10) return 0;
        try { return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).parse(s.substring(0, 10)).getTime(); }
        catch (Exception e) { return 0; }
    }

    private long parseTime(String s) {
        if (s == null || s.length() < 19) return 0;
        try { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).parse(s).getTime(); }
        catch (Exception e) { return 0; }
    }

    @Override
    public void onBackPressed() {
        if (drawerOpen || drawerDragging || drawerProgress > 0.01f) {
            closeDrawer();
            return;
        }
        // 内嵌网页能后退 → 先网页后退
        if (webViewRef != null && webViewRef.isAttachedToWindow() && webViewRef.canGoBack()) {
            webViewRef.goBack();
            return;
        }
        // 学习通原生 WebView 能后退 → 后退
        if (learnView != null && learnView.isAttachedToWindow() && learnView.canGoBack()) {
            learnView.goBack();
            return;
        }
        // 学习通子页面 → 返回上一级
        if (currentTab == 2 && !cxBack.isEmpty()) {
            cxBack.pop().run();
            return;
        }
        // 宠物创意工坊 → 宠物页；宠物页 → 个性化
        if (petWorkshopPage) { showPetSettings(); return; }
        if (petSubPage) { showAppearance(); return; }
        // 设置子页（关于 / 外观）→ 回设置
        if (settingsSubPage) {
            showSettings();
            return;
        }
        // 登录页：返回直接退出，不跳过登录进首页
        if (currentTab == -1) {
            if (guestMode) {
                showHome();
                return;
            }
            super.onBackPressed();
            return;
        }
        // 不在首页 → 回首页
        if (currentTab != 0) {
            switchTab(0);
            return;
        }
        super.onBackPressed();
    }

    /** 未登录占位：可选「登录后查看」标题 +「前往登录页面」跳转 */
    private void addLoginPrompt(LinearLayout box, boolean withTitle) {
        if (withTitle) {
            TextView t = new TextView(this);
            t.setText("登录后查看");
            t.setTextSize(14);
            t.setTextColor(TXT_SUB);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(18), 0, dp(2));
            box.addView(t);
        }
        TextView go = new TextView(this);
        go.setText("前往登录页面");
        go.setTextSize(13);
        go.setTextColor(BLUE);
        go.setGravity(Gravity.CENTER);
        go.setPadding(0, dp(8), 0, dp(14));
        go.setOnClickListener(v -> showLogin());
        box.addView(go);
    }

    // ═══════════ 左侧菜单抽屉 ═══════════

    private View drawerScrim;
    private LinearLayout drawerPanel;
    private ValueAnimator drawerAnim;
    private float drawerProgress = 0f;
    private float drawerDownX, drawerDownY, drawerStartProgress;
    private boolean drawerOpen = false;
    private boolean drawerDragging = false;
    private boolean drawerEnabled = false;
    /** 当前是否在设置子页（关于 / 外观），返回键先回设置 */
    private boolean settingsSubPage = false;
    /** 拖动这些控件时不要让右滑手势打开抽屉 */
    private View appearanceSeek = null;
    private View expressChipsHsv = null;
    private boolean drawerSwipeBlocked = false;
    private int drawerWidthPx = 0;
    private final List<LinearLayout> drawerMenuItems = new ArrayList<>();
    private final List<Integer> drawerMenuTabs = new ArrayList<>();

    private void buildDrawer() {
        drawerWidthPx = Math.round(getResources().getDisplayMetrics().widthPixels * 0.60f);
        drawerScrim = new View(this);
        drawerScrim.setBackgroundColor(0xFF000000);
        drawerScrim.setAlpha(0f);
        drawerScrim.setVisibility(View.GONE);
        drawerScrim.setOnClickListener(v -> closeDrawer());
        root.addView(drawerScrim, fullParams());

        drawerPanel = buildDrawerPanel();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                drawerWidthPx, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = Gravity.START;
        drawerPanel.setTranslationX(-drawerWidthPx);
        drawerPanel.setVisibility(View.GONE);
        root.addView(drawerPanel, lp);
    }

    /** 外观设置变化后按当前主题重建抽屉（不改变开关状态与进度）。 */
    private void rebuildDrawer() {
        if (root == null || drawerPanel == null) return;
        boolean visible = drawerProgress > 0.001f;
        float tx = (drawerProgress - 1f) * (drawerWidthPx + dp(20));
        root.removeView(drawerPanel);
        drawerMenuItems.clear();
        drawerMenuTabs.clear();
        drawerPanel = buildDrawerPanel();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                drawerWidthPx, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = Gravity.START;
        drawerPanel.setTranslationX(tx);
        drawerPanel.setVisibility(visible ? View.VISIBLE : View.GONE);
        root.addView(drawerPanel, lp);
        refreshDrawerSelection();
    }

    private TextView menuButton() {
        TextView b = new TextView(this);
        b.setText("☰");
        b.setTextSize(20);
        b.setTextColor(TXT_MAIN);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundRect(CARD, 22, 0));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        b.setOnClickListener(v -> openDrawer());
        return b;
    }

    private LinearLayout buildDrawerPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(isDark ? 0xFF12151C : 0xFFF7F9FE);
        bg.setCornerRadii(new float[]{0, 0, dp(24), dp(24), dp(24), dp(24), 0, 0});
        panel.setBackground(bg);
        panel.setElevation(dp(16));
        panel.setPadding(dp(14), dp(18), dp(14), dp(14));
        panel.setClickable(true);

        // 品牌区
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(6), 0, dp(6), dp(16));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo_circle);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        brand.addView(logo);
        LinearLayout brandTxt = new LinearLayout(this);
        brandTxt.setOrientation(LinearLayout.VERTICAL);
        brandTxt.setPadding(dp(10), 0, 0, 0);
        TextView bn = new TextView(this);
        bn.setText("智慧校园");
        bn.setTextSize(18);
        bn.setTypeface(Typeface.DEFAULT_BOLD);
        bn.setTextColor(TXT_MAIN);
        brandTxt.addView(bn);
        TextView bs = new TextView(this);
        bs.setText("玉林职业技术学院");
        bs.setTextSize(11);
        bs.setTextColor(TXT_SUB);
        brandTxt.addView(bs);
        brand.addView(brandTxt);
        panel.addView(brand);

        // ---- 我的账号信息 ----
        LinearLayout myHead = new LinearLayout(this);
        myHead.setOrientation(LinearLayout.HORIZONTAL);
        myHead.setGravity(Gravity.CENTER_VERTICAL);
        myHead.setPadding(dp(6), 0, dp(6), dp(6));
        ImageView myIcon = new ImageView(this);
        myIcon.setImageResource(R.drawable.ic_person_outline);
        myIcon.setColorFilter(TXT_MAIN);
        myIcon.setBackground(null);
        myIcon.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
        myHead.addView(myIcon);
        TextView myLabel = new TextView(this);
        myLabel.setText("我的");
        myLabel.setTextSize(14);
        myLabel.setTypeface(Typeface.DEFAULT_BOLD);
        myLabel.setTextColor(TXT_MAIN);
        myLabel.setPadding(dp(6), 0, 0, 0);
        myHead.addView(myLabel);
        panel.addView(myHead);

        LinearLayout userCard = new LinearLayout(this);
        userCard.setOrientation(LinearLayout.HORIZONTAL);
        userCard.setGravity(Gravity.CENTER_VERTICAL);
        userCard.setBackground(roundRect(CARD, 14, 0));
        userCard.setPadding(dp(10), dp(8), dp(10), dp(8));

        final int avatarSize = dp(40);
        final String avatarFile = getFilesDir() + "/avatar.png";
        android.graphics.Bitmap bmAvatar = new java.io.File(avatarFile).exists()
                ? android.graphics.BitmapFactory.decodeFile(avatarFile) : null;
        android.view.View avatarView;
        if (bmAvatar != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmAvatar);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(null);
            avatarView = iv;
        } else {
            TextView av = new TextView(this);
            av.setText("点击\n切换");
            av.setTextSize(10);
            av.setGravity(Gravity.CENTER);
            av.setTextColor(BLUE);
            av.setBackground(null);
            avatarView = av;
        }
        avatarView.setLayoutParams(new LinearLayout.LayoutParams(avatarSize, avatarSize));
        avatarView.setOnClickListener(v -> {
            closeDrawer();
            pickAvatar();
        });
        userCard.addView(avatarView);

        LinearLayout uname = new LinearLayout(this);
        uname.setOrientation(LinearLayout.VERTICAL);
        uname.setPadding(dp(10), 0, 0, 0);
        String savedName = SecurePrefs.getString(this, "realName", "");
        String showName = guestMode ? "未登录"
                : (!savedName.isEmpty() ? savedName : (user.isEmpty() ? "未登录" : user));
        TextView nm = new TextView(this);
        nm.setText(showName);
        nm.setTextSize(13);
        nm.setTypeface(Typeface.DEFAULT_BOLD);
        nm.setTextColor(TXT_MAIN);
        uname.addView(nm);
        TextView sid = new TextView(this);
        sid.setText(user.isEmpty() ? "" : user);
        sid.setTextSize(11);
        sid.setTextColor(TXT_SUB);
        sid.setPadding(0, dp(2), 0, 0);
        uname.addView(sid);
        userCard.addView(uname, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView switchAcc = new TextView(this);
        switchAcc.setText(guestMode ? "去登录" : "切换账号");
        switchAcc.setTextSize(11);
        switchAcc.setTextColor(guestMode ? BLUE : RED);
        switchAcc.setPadding(dp(6), dp(4), dp(2), dp(4));
        switchAcc.setOnClickListener(v -> {
            closeDrawer();
            if (guestMode) showLogin(); else confirmLogout();
        });
        userCard.addView(switchAcc);

        LinearLayout.LayoutParams uclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uclp.setMargins(0, 0, 0, dp(10));
        panel.addView(userCard, uclp);

        // 菜单项：底部导航的选项 + 电费 + 个性化
        int[] tabs = {0, 1, 2, 3, 5, 6};
        String[] icons = {"🏠", "📅", "📚", "📦", "⚡", "🎨"};
        String[] labels = {"首页", "课表", "学习通", "快递", "电费", "个性化"};
        for (int i = 0; i < tabs.length; i++) {
            final int tab = tabs[i];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(13), dp(14), dp(13));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(4));
            row.setLayoutParams(rlp);
            row.setClickable(true);
            if (tab == 6) {
                // 个性化：调色盘图标
                ImageView ic = new ImageView(this);
                ic.setImageResource(R.drawable.ic_palette);
                ic.setColorFilter(TXT_MAIN);
                ic.setPadding(dp(4), dp(4), dp(4), dp(4));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(28), dp(28));
                ilp.setMargins(0, 0, dp(4), 0);
                row.addView(ic, ilp);
            } else {
                TextView ic = new TextView(this);
                ic.setText(icons[i]);
                ic.setTextSize(16);
                ic.setGravity(Gravity.CENTER);
                row.addView(ic, new LinearLayout.LayoutParams(
                        dp(32), ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            TextView lb = new TextView(this);
            lb.setText(labels[i]);
            lb.setTextSize(15);
            lb.setTextColor(TXT_MAIN);
            row.addView(lb);
            row.setOnClickListener(v -> {
                if (currentTab == tab) {
                    // 已在同一 tab（例如学习通子页）时也回到该页根页面
                    if (tab == 0) showHome();
                    else if (tab == 1) showSchedule();
                    else if (tab == 2) showLearn();
                    else if (tab == 3) showExpress();
                    else if (tab == 5) showElectricity();
                    else if (tab == 6) showAppearance();
                    else showSettings();
                } else {
                    switchTab(tab);
                }
                closeDrawer();
            });
            drawerMenuItems.add(row);
            drawerMenuTabs.add(tab);
            panel.addView(row);
        }

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        panel.addView(spacer);

        // 底部：运行状态 + 右下角设置齿轮
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(8), dp(8), dp(2), dp(2));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView is = new TextView(this);
        is.setText("智慧校园 · 运行中");
        is.setTextSize(11);
        is.setTextColor(TXT_SUB);
        info.addView(is);
        bottom.addView(info, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings_outline);
        gear.setColorFilter(TXT_MAIN);
        gear.setBackground(roundRect(isDark ? 0xFF1F2430 : 0xFFFFFFFF, 22, 0));
        gear.setPadding(dp(10), dp(10), dp(10), dp(10));
        gear.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        gear.setClickable(true);
        gear.setOnClickListener(v -> {
            closeDrawer();
            showSettings();
        });
        bottom.addView(gear);

        panel.addView(bottom);
        return panel;
    }

    private void refreshDrawerSelection() {
        for (int i = 0; i < drawerMenuItems.size(); i++) {
            boolean sel = i < drawerMenuTabs.size() && drawerMenuTabs.get(i) == currentTab;
            LinearLayout row = drawerMenuItems.get(i);
            row.setBackground(sel
                    ? roundRect(withAlpha(BLUE, isDark ? 0.22f : 0.12f), 16, 0) : null);
            for (int c = 0; c < row.getChildCount(); c++) {
                View v = row.getChildAt(c);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(sel ? BLUE : TXT_MAIN);
                }
            }
        }
    }

    private void applyDrawerProgress(float p) {
        drawerProgress = Math.max(0f, Math.min(1f, p));
        if (drawerPanel == null) return;
        boolean vis = drawerProgress > 0.001f;
        drawerPanel.setVisibility(vis ? View.VISIBLE : View.GONE);
        drawerScrim.setVisibility(vis ? View.VISIBLE : View.GONE);
        drawerPanel.setTranslationX((drawerProgress - 1f) * (drawerWidthPx + dp(20)));
        drawerScrim.setAlpha(drawerProgress * 0.35f);
    }

    private void openDrawer() {
        if (!drawerEnabled || drawerPanel == null) return;
        animateDrawer(1f, 240);
    }

    private void closeDrawer() {
        if (drawerPanel == null) return;
        animateDrawer(0f, 200);
    }

    private void animateDrawer(float target, int duration) {
        if (drawerAnim != null) drawerAnim.cancel();
        drawerOpen = target > 0.5f;
        if (drawerOpen) refreshDrawerSelection();
        ValueAnimator a = ValueAnimator.ofFloat(drawerProgress, target);
        a.setDuration(duration);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(anim -> applyDrawerProgress((Float) anim.getAnimatedValue()));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (drawerProgress <= 0.001f && drawerPanel != null) {
                    drawerPanel.setVisibility(View.GONE);
                    drawerScrim.setVisibility(View.GONE);
                }
            }
        });
        drawerAnim = a;
        a.start();
    }

    private void cancelChildTouch(MotionEvent ev) {
        MotionEvent cancel = MotionEvent.obtain(ev);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private boolean hitInView(View v, MotionEvent ev) {
        if (v == null || !v.isAttachedToWindow() || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        float x = ev.getRawX(), y = ev.getRawY();
        return x >= loc[0] && x <= loc[0] + v.getWidth()
                && y >= loc[1] && y <= loc[1] + v.getHeight();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (drawerPanel != null) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    drawerDownX = ev.getRawX();
                    drawerDownY = ev.getRawY();
                    drawerDragging = false;
                    drawerStartProgress = drawerProgress;
                    drawerSwipeBlocked = hitInView(appearanceSeek, ev) || hitInView(expressChipsHsv, ev);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (drawerEnabled) {
                        float dx = ev.getRawX() - drawerDownX;
                        float dy = ev.getRawY() - drawerDownY;
                        if (!drawerDragging) {
                            if (!drawerOpen && drawerProgress < 0.01f && !drawerSwipeBlocked
                                    && dx > dp(24) && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                                if (drawerAnim != null) drawerAnim.cancel();
                                drawerDragging = true;
                                drawerStartProgress = 0f;
                                cancelChildTouch(ev);
                                refreshDrawerSelection();
                            } else if (drawerOpen && dx < -dp(24)
                                    && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                                if (drawerAnim != null) drawerAnim.cancel();
                                drawerDragging = true;
                                drawerStartProgress = drawerProgress;
                                cancelChildTouch(ev);
                            }
                        }
                        if (drawerDragging) {
                            applyDrawerProgress(drawerStartProgress
                                    + dx / Math.max(1, drawerWidthPx));
                            return true;
                        }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (drawerDragging) {
                        drawerDragging = false;
                        float dx = ev.getRawX() - drawerDownX;
                        if (drawerProgress >= 0.5f || (dx > dp(40) && drawerProgress > 0.15f)) {
                            animateDrawer(1f, 200);
                        } else {
                            animateDrawer(0f, 180);
                        }
                        return true;
                    }
                    break;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    // ═══════════ 电费 ═══════════

    private static final String ELEC_ROOM_NO = "elec_room_no";
    private static final String ELEC_ROOM_NAME = "elec_room_name";
    private static final String ELEC_ROOM_FULL = "elec_room_full";
    private static final String ELEC_METER_ID = "elec_meter_id";

    private LinearLayout elecBody;
    private LinearLayout elecChartBox;
    private TextView elecPill;
    private TextView elecHint;
    private List<ElectricityApi.Day> elecDays = new ArrayList<>();
    private int elecSelected = 0;
    private String elecUnit = "度";
    private String elecFirstDate = "";
    private String elecLastDate = "";

    /** 电费页：顶部标题 + 刷新，正文根据是否选过房间显示看板或选房流程。 */
    private void showElectricity() {
        cxBack.clear();
        settingsSubPage = false;
        drawerEnabled = true;
        contentArea.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = column();
        col.setPadding(dp(16), dp(24), dp(16), dp(24));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("电费");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(BLUE);
        title.setPadding(dp(4), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        elecHint = new TextView(this);
        elecHint.setText("下拉刷新");
        elecHint.setTextSize(11);
        elecHint.setTextColor(TXT_SUB);
        elecHint.setPadding(0, 0, dp(4), 0);
        head.addView(elecHint);
        col.addView(head);

        elecBody = column();
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(16), 0, 0);
        elecBody.setLayoutParams(blp);
        col.addView(elecBody);

        sv.addView(col);
        contentArea.addView(sv, fullParams());

        // 下拉刷新
        final float[] startY = {0};
        final boolean[] pulled = {false};
        sv.setOnTouchListener((v, e) -> {
            int act = e.getAction();
            if (act == MotionEvent.ACTION_DOWN) {
                startY[0] = e.getY();
                pulled[0] = false;
            } else if (act == MotionEvent.ACTION_MOVE) {
                if (startY[0] > 0 && sv.getScrollY() == 0) {
                    float dy = e.getY() - startY[0];
                    if (dy > 60 && elecHint != null) {
                        elecHint.setText(dy > 180 ? "松开刷新" : "继续下拉");
                        elecHint.setTextColor(dy > 180 ? BLUE : TXT_SUB);
                        if (dy > 180) pulled[0] = true;
                    }
                }
            } else if (act == MotionEvent.ACTION_UP
                    || act == MotionEvent.ACTION_CANCEL) {
                if (pulled[0]) {
                    pulled[0] = false;
                    if (elecHint != null) {
                        elecHint.setText("刷新中…");
                        elecHint.setTextColor(BLUE);
                    }
                    elecBody.removeAllViews();
                    elecBody.addView(elecLoading("正在刷新…"));
                    renderElectricity(true);
                    return true;
                }
                if (elecHint != null) {
                    elecHint.setText("下拉刷新");
                    elecHint.setTextColor(TXT_SUB);
                }
            }
            return false;
        });
        renderElectricity(true);
    }

    private void renderElectricity(boolean reload) {
        if (elecBody == null) return;
        String meterId = SecurePrefs.getString(this, ELEC_METER_ID, "");
        elecBody.removeAllViews();
        if (meterId.isEmpty()) {
            showElectricRoomPicker();
            return;
        }
        elecBody.addView(elecLoading("正在查询电费…"));
        new Thread(() -> {
            try {
                final ElectricityApi.Report rep = ElectricityApi.fetch(meterId);
                postUi(() -> {
                    if (elecBody != null) showElectricDashboard(rep);
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() == null ? "网络不通" : e.getMessage();
                postUi(() -> {
                    if (elecBody != null) showElectricError(msg);
                });
            }
        }).start();
    }

    private TextView elecLoading(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(TXT_SUB);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(48), 0, dp(48));
        return t;
    }

    private void showElectricError(String msg) {
        if (elecBody == null) return;
        if (elecHint != null) {
            elecHint.setText("下拉刷新");
            elecHint.setTextColor(TXT_SUB);
        }
        elecBody.removeAllViews();
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundRect(CARD, 22, 0));
        c.setPadding(dp(18), dp(20), dp(18), dp(20));
        TextView t = new TextView(this);
        t.setText("电费查询失败：" + msg);
        t.setTextSize(14);
        t.setTextColor(TXT_MAIN);
        c.addView(t);
        TextView retry = new TextView(this);
        retry.setText("重试");
        retry.setTextSize(14);
        retry.setTextColor(BLUE);
        retry.setPadding(0, dp(12), 0, 0);
        retry.setOnClickListener(v -> renderElectricity(true));
        c.addView(retry);
        TextView change = new TextView(this);
        change.setText("更换房间");
        change.setTextSize(14);
        change.setTextColor(TXT_SUB);
        change.setPadding(0, dp(10), 0, 0);
        change.setOnClickListener(v -> { clearElectricRoom(); showElectricRoomPicker(); });
        c.addView(change);
        elecBody.addView(c);
    }

    private void clearElectricRoom() {
        SecurePrefs.remove(this, ELEC_ROOM_NO);
        SecurePrefs.remove(this, ELEC_ROOM_NAME);
        SecurePrefs.remove(this, ELEC_ROOM_FULL);
        SecurePrefs.remove(this, ELEC_METER_ID);
    }

    /** 选房第 1 步：宿舍楼列表。 */
    private void showElectricRoomPicker() {
        if (elecBody == null) return;
        elecBody.removeAllViews();
        elecBody.addView(elecLoading("正在加载宿舍楼…"));
        new Thread(() -> {
            try {
                final List<ElectricityApi.Building> list = ElectricityApi.buildings();
                postUi(() -> {
                    if (elecBody == null) return;
                    elecBody.removeAllViews();
                    TextView hint = new TextView(this);
                    hint.setText("选择宿舍楼");
                    hint.setTextSize(13);
                    hint.setTextColor(TXT_SUB);
                    hint.setPadding(dp(4), 0, 0, dp(8));
                    elecBody.addView(hint);
                    LinearLayout box = new LinearLayout(this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setBackground(roundRect(CARD, 18, 0));
                    box.setPadding(0, dp(4), 0, dp(4));
                    for (int i = 0; i < list.size(); i++) {
                        final ElectricityApi.Building b = list.get(i);
                        if (i > 0) box.addView(divider());
                        box.addView(settingRow(b.name, "", true, v -> showElectricFloors(b)));
                    }
                    elecBody.addView(box);
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() == null ? "网络不通" : e.getMessage();
                postUi(() -> { if (elecBody != null) showElectricError(msg); });
            }
        }).start();
    }

    /** 选房第 2 步：楼层（只有一层时直接进房间列表）。 */
    private void showElectricFloors(ElectricityApi.Building b) {
        if (b.storys <= 1) {
            showElectricRooms(b, b.floorBegin);
            return;
        }
        elecBody.removeAllViews();
        TextView hint = new TextView(this);
        hint.setText("选择楼层 · " + b.name);
        hint.setTextSize(13);
        hint.setTextColor(TXT_SUB);
        hint.setPadding(dp(4), 0, 0, dp(8));
        elecBody.addView(hint);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(CARD, 18, 0));
        box.setPadding(0, dp(4), 0, dp(4));
        for (int i = 0; i < b.storys; i++) {
            final int floor = b.floorBegin + i;
            if (i > 0) box.addView(divider());
            box.addView(settingRow("第 " + floor + " 层", "", true,
                    v -> showElectricRooms(b, floor)));
        }
        elecBody.addView(box);
    }

    /** 选房第 3 步：房间列表。 */
    private void showElectricRooms(ElectricityApi.Building b, int floor) {
        elecBody.removeAllViews();
        elecBody.addView(elecLoading("正在加载房间…"));
        new Thread(() -> {
            try {
                final List<ElectricityApi.Room> rooms = ElectricityApi.rooms(b.id, floor);
                postUi(() -> {
                    if (elecBody == null) return;
                    elecBody.removeAllViews();
                    TextView hint = new TextView(this);
                    hint.setText("选择房间 · " + b.name);
                    hint.setTextSize(13);
                    hint.setTextColor(TXT_SUB);
                    hint.setPadding(dp(4), 0, 0, dp(8));
                    elecBody.addView(hint);
                    if (rooms.isEmpty()) {
                        TextView empty = new TextView(this);
                        empty.setText("该楼层暂无房间信息");
                        empty.setTextSize(14);
                        empty.setTextColor(TXT_SUB);
                        elecBody.addView(empty);
                    } else {
                        LinearLayout box = new LinearLayout(this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setBackground(roundRect(CARD, 18, 0));
                        box.setPadding(0, dp(4), 0, dp(4));
                        for (int i = 0; i < rooms.size(); i++) {
                            final ElectricityApi.Room r = rooms.get(i);
                            if (i > 0) box.addView(divider());
                            box.addView(settingRow(r.roomName, "", true,
                                    v -> chooseElectricRoom(r, b, floor)));
                        }
                        elecBody.addView(box);
                    }
                    TextView back = new TextView(this);
                    back.setText("← 返回选择宿舍楼");
                    back.setTextSize(13);
                    back.setTextColor(TXT_SUB);
                    back.setPadding(dp(4), dp(16), 0, 0);
                    back.setOnClickListener(v -> showElectricRoomPicker());
                    elecBody.addView(back);
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() == null ? "网络不通" : e.getMessage();
                postUi(() -> { if (elecBody != null) showElectricError(msg); });
            }
        }).start();
    }

    /** 选房第 4 步：取电表并保存，随后直接查询。 */
    private void chooseElectricRoom(ElectricityApi.Room r, ElectricityApi.Building b, int floor) {
        elecBody.removeAllViews();
        elecBody.addView(elecLoading("正在读取电表…"));
        new Thread(() -> {
            try {
                final String[] m = ElectricityApi.meterOfRoom(r.roomNo);
                final String full = (m.length > 1 && m[1] != null && !m[1].isEmpty())
                        ? m[1] : r.roomFull;
                SecurePrefs.putString(this, ELEC_ROOM_NO, r.roomNo);
                SecurePrefs.putString(this, ELEC_ROOM_NAME, b.name + " " + r.roomName);
                SecurePrefs.putString(this, ELEC_ROOM_FULL, full);
                SecurePrefs.putString(this, ELEC_METER_ID, m[0]);
                final ElectricityApi.Report rep = ElectricityApi.fetch(m[0]);
                postUi(() -> {
                    if (elecBody != null) showElectricDashboard(rep);
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() == null ? "网络不通" : e.getMessage();
                postUi(() -> { if (elecBody != null) showElectricError(msg); });
            }
        }).start();
    }

    private String elecShortDate(String s) {
        if (s == null) return "";
        if (s.length() >= 10) return s.substring(5, 10);   // YYYY-MM-DD → MM-DD
        return s;
    }

    private String elecShortTime(String s) {
        if (s == null) return "";
        if (s.length() >= 16) {
            return s.substring(5, 7) + "/" + s.substring(8, 10) + " " + s.substring(11, 16);
        }
        if (s.length() >= 10) return s.substring(5, 7) + "/" + s.substring(8, 10);
        return s;
    }

    /** 看板：按截图风格渲染。 */
    private void showElectricDashboard(ElectricityApi.Report rep) {
        if (elecBody == null) return;
        if (elecHint != null) {
            elecHint.setText("下拉刷新");
            elecHint.setTextColor(TXT_SUB);
        }
        elecBody.removeAllViews();
        elecDays = rep.days == null ? new ArrayList<>() : rep.days;
        elecUnit = (rep.unit == null || rep.unit.isEmpty()) ? "度" : rep.unit;
        elecSelected = Math.max(0, elecDays.size() - 1);
        elecFirstDate = elecDays.isEmpty() ? "" : elecShortDate(elecDays.get(0).date);
        elecLastDate = elecDays.isEmpty() ? "" : elecShortDate(elecDays.get(elecDays.size() - 1).date);

        // 近 7 日均量
        double avg7 = 0;
        int cnt = 0;
        for (int i = Math.max(0, elecDays.size() - 7); i < elecDays.size(); i++) {
            avg7 += elecDays.get(i).value;
            cnt++;
        }
        if (cnt > 0) avg7 = avg7 / cnt;
        int leftDays = avg7 > 0 ? (int) Math.floor(rep.balance / avg7) : 0;

        // ---- 第一行：剩余电量 + 右侧两卡 ----
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(176));
        tlp.setMargins(0, 0, 0, dp(12));
        top.setLayoutParams(tlp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setBackground(roundRect(CARD, 22, 0));
        left.setPadding(dp(16), dp(16), dp(14), dp(14));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1.55f);
        llp.setMargins(0, 0, dp(10), 0);
        top.addView(left, llp);

        LinearLayout lrow = new LinearLayout(this);
        lrow.setOrientation(LinearLayout.HORIZONTAL);
        lrow.setGravity(Gravity.CENTER_VERTICAL);
        TextView balLabel = new TextView(this);
        balLabel.setText("剩余电量");
        balLabel.setTextSize(14);
        balLabel.setTextColor(TXT_MAIN);
        lrow.addView(balLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView bolt = new TextView(this);
        bolt.setText("⚡");
        bolt.setTextSize(17);
        bolt.setTextColor(BLUE);
        bolt.setGravity(Gravity.CENTER);
        bolt.setBackground(roundRect(withAlpha(BLUE, isDark ? 0.25f : 0.12f), 19, 0));
        bolt.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        lrow.addView(bolt);
        left.addView(lrow);

        LinearLayout numRow = new LinearLayout(this);
        numRow.setOrientation(LinearLayout.HORIZONTAL);
        numRow.setGravity(Gravity.BOTTOM);
        numRow.setPadding(0, dp(6), 0, 0);
        TextView balNum = new TextView(this);
        balNum.setText(String.format(Locale.US, "%.2f", rep.balance));
        balNum.setTextSize(34);
        balNum.setTypeface(Typeface.DEFAULT_BOLD);
        balNum.setTextColor(BLUE);
        numRow.addView(balNum);
        TextView balUnit = new TextView(this);
        balUnit.setText(elecUnit);
        balUnit.setTextSize(15);
        balUnit.setTextColor(TXT_MAIN);
        balUnit.setPadding(dp(4), 0, 0, dp(4));
        numRow.addView(balUnit);
        left.addView(numRow);

        TextView timePill = new TextView(this);
        timePill.setText("⏱ 数据截至 " + elecShortTime(rep.readTime));
        timePill.setTextSize(11);
        timePill.setTextColor(TXT_SUB);
        timePill.setBackground(roundRect(isDark ? 0x22FFFFFF : 0xFFF0F2F7, 13, 0));
        timePill.setPadding(dp(10), dp(5), dp(10), dp(5));
        LinearLayout.LayoutParams tplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tplp.setMargins(0, dp(10), 0, 0);
        timePill.setLayoutParams(tplp);
        left.addView(timePill);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        top.addView(right, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout daysCard = elecMiniCard();
        daysCard.addView(elecBigNumber(String.valueOf(leftDays), "天"));
        daysCard.addView(elecSubLabel("预计可用天数"));
        right.addView(daysCard, elecMiniLp(true));

        LinearLayout monthCard = elecMiniCard();
        monthCard.addView(elecBigNumber(String.format(Locale.US, "%.2f", rep.monthUse),
                rep.monthUnit == null || rep.monthUnit.isEmpty() ? elecUnit : rep.monthUnit));
        monthCard.addView(elecSubLabel("本月已用"));
        right.addView(monthCard, elecMiniLp(false));

        elecBody.addView(top);

        // ---- 第二张卡：近 7 日均量 + 柱状图 ----
        LinearLayout chartCard = new LinearLayout(this);
        chartCard.setOrientation(LinearLayout.VERTICAL);
        chartCard.setBackground(roundRect(CARD, 22, 0));
        chartCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout chartHead = new LinearLayout(this);
        chartHead.setOrientation(LinearLayout.HORIZONTAL);
        chartHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView avgText = new TextView(this);
        avgText.setText(String.format(Locale.US, "近 7 日均量 %.2f %s", avg7, elecUnit));
        avgText.setTextSize(15);
        avgText.setTypeface(Typeface.DEFAULT_BOLD);
        avgText.setTextColor(TXT_MAIN);
        chartHead.addView(avgText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView untilText = new TextView(this);
        untilText.setText("用量统计至 " + elecLastDate);
        untilText.setTextSize(11);
        untilText.setTextColor(TXT_SUB);
        chartHead.addView(untilText);
        chartCard.addView(chartHead);

        elecChartBox = new LinearLayout(this);
        elecChartBox.setOrientation(LinearLayout.HORIZONTAL);
        elecChartBox.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(102));
        cblp.setMargins(0, dp(16), 0, dp(10));
        elecChartBox.setLayoutParams(cblp);
        chartCard.addView(elecChartBox);

        LinearLayout chartFoot = new LinearLayout(this);
        chartFoot.setOrientation(LinearLayout.HORIZONTAL);
        chartFoot.setGravity(Gravity.CENTER_VERTICAL);
        TextView firstTv = new TextView(this);
        firstTv.setText(elecFirstDate);
        firstTv.setTextSize(11);
        firstTv.setTextColor(TXT_SUB);
        chartFoot.addView(firstTv);

        elecPill = new TextView(this);
        elecPill.setTextSize(12);
        elecPill.setTextColor(BLUE);
        elecPill.setGravity(Gravity.CENTER);
        elecPill.setBackground(roundRect(withAlpha(BLUE, isDark ? 0.20f : 0.12f), 13, 0));
        elecPill.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.weight = 1f;
        LinearLayout pillWrap = new LinearLayout(this);
        pillWrap.setGravity(Gravity.CENTER);
        pillWrap.addView(elecPill);
        chartFoot.addView(pillWrap, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView lastTv = new TextView(this);
        lastTv.setText(elecLastDate);
        lastTv.setTextSize(11);
        lastTv.setTextColor(TXT_SUB);
        chartFoot.addView(lastTv);
        chartCard.addView(chartFoot);

        elecBody.addView(chartCard);

        // 底部：当前房间 + 更换
        LinearLayout footRow = new LinearLayout(this);
        footRow.setOrientation(LinearLayout.HORIZONTAL);
        footRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(dp(4), dp(12), dp(4), 0);
        footRow.setLayoutParams(flp);

        TextView roomTv = new TextView(this);
        String saved = SecurePrefs.getString(this, ELEC_ROOM_NAME, "");
        roomTv.setText(saved);
        roomTv.setTextSize(12);
        roomTv.setTextColor(TXT_SUB);
        footRow.addView(roomTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView change = new TextView(this);
        change.setText("更换房间");
        change.setTextSize(12);
        change.setTextColor(BLUE);
        change.setOnClickListener(v -> { clearElectricRoom(); showElectricRoomPicker(); });
        footRow.addView(change);
        elecBody.addView(footRow);

        buildElecChart();
        updateElecPill();
    }

    private LinearLayout elecMiniCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundRect(CARD, 22, 0));
        c.setPadding(dp(14), dp(12), dp(12), dp(12));
        return c;
    }

    private LinearLayout.LayoutParams elecMiniLp(boolean top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        if (top) {
            lp.setMargins(0, 0, 0, dp(10));
        }
        return lp;
    }

    private LinearLayout elecBigNumber(String num, String unit) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        TextView n = new TextView(this);
        n.setText(num);
        n.setTextSize(23);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setTextColor(TXT_MAIN);
        row.addView(n);
        TextView u = new TextView(this);
        u.setText(unit);
        u.setTextSize(12);
        u.setTextColor(TXT_MAIN);
        u.setPadding(dp(3), 0, 0, dp(2));
        row.addView(u);
        return row;
    }

    private TextView elecSubLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTextColor(TXT_SUB);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    private void buildElecChart() {
        if (elecChartBox == null) return;
        elecChartBox.removeAllViews();
        if (elecDays == null || elecDays.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无每日用量数据");
            empty.setTextSize(12);
            empty.setTextColor(TXT_SUB);
            empty.setGravity(Gravity.CENTER);
            empty.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            elecChartBox.addView(empty);
            return;
        }
        double max = 0.01;
        for (ElectricityApi.Day d : elecDays) max = Math.max(max, d.value);

        for (int i = 0; i < elecDays.size(); i++) {
            final int idx = i;
            ElectricityApi.Day d = elecDays.get(i);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            col.setClickable(true);

            TextView dot = new TextView(this);
            dot.setText("•");
            dot.setTextSize(15);
            dot.setTextColor(BLUE);
            dot.setGravity(Gravity.CENTER);
            dot.setVisibility(i == elecSelected ? View.VISIBLE : View.INVISIBLE);
            col.addView(dot, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(13)));

            View bar = new View(this);
            int h = dp(8 + (int) (66 * d.value / max));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(13), h);
            blp.gravity = Gravity.CENTER_HORIZONTAL;
            blp.bottomMargin = dp(2);
            bar.setLayoutParams(blp);
            int color = i == elecSelected ? BLUE
                    : (isDark ? 0x33FFFFFF : 0xFFE7EAF1);
            bar.setBackground(roundRect(color, 7, 0));
            col.addView(bar);

            col.setOnClickListener(v -> {
                elecSelected = idx;
                buildElecChart();
                updateElecPill();
            });
            elecChartBox.addView(col);
        }
    }

    private void updateElecPill() {
        if (elecPill == null || elecDays == null || elecDays.isEmpty()) return;
        int idx = Math.max(0, Math.min(elecSelected, elecDays.size() - 1));
        ElectricityApi.Day d = elecDays.get(idx);
        elecPill.setText(String.format(Locale.US, "%s · %.2f %s",
                elecShortDate(d.date), d.value, elecUnit));
    }

    /** 课表左右切换周次的圆形按钮：矢量箭头居中、粗线条、随主题强调色 */
    private View weekNavButton(int iconRes, View.OnClickListener onClick) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(roundRect(CARD, 20, 0));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        box.setOnClickListener(onClick);
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(BLUE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(24), dp(24));
        lp.gravity = Gravity.CENTER;
        box.addView(iv, lp);
        return box;
    }

    // ═══════════ UI 辅助 ═══════════

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 带透明度的颜色（用于强调色的浅底） */
    private int withAlpha(int color, float alpha) {
        int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f);
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /** 强调色背景上的文字颜色：亮色用深字，深色用白字 */
    private int onAccent() {
        int r = (BLUE >> 16) & 0xFF;
        int g = (BLUE >> 8) & 0xFF;
        int b = BLUE & 0xFF;
        double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return lum > 0.62 ? 0xFF06211E : Color.WHITE;
    }

    private void toast(String msg) {
        try {
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        // 不设 LayoutParams：由父容器（ScrollView 或 FrameLayout）自己定，避免类型冲突
        return l;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(roundRect(CARD, 16, 0));
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        l.setLayoutParams(lp);
        return l;
    }

    private EditText input(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(15);
        e.setTextColor(TXT_MAIN);
        e.setHintTextColor(TXT_SUB);
        e.setBackgroundColor(Color.TRANSPARENT);
        e.setPadding(dp(4), dp(12), dp(4), dp(12));
        e.setSingleLine(true);
        return e;
    }

    private Button primary(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(15);
        b.setTextColor(onAccent());
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundRect(BLUE, 14, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.setMargins(0, dp(8), 0, dp(8));
        b.setLayoutParams(lp);
        return b;
    }

    private Button ghost(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(TXT_MAIN);
        b.setBackground(roundRect(CARD, 14, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable roundRect(int fill, int radiusDp, int strokeWidthDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) {
            d.setStroke(dp(strokeWidthDp), STROKE);
        }
        return d;
    }

    private FrameLayout.LayoutParams fullParams() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
