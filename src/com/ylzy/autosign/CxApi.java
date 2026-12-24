package com.ylzy.autosign;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 学习通接口。
 *
 * 登录：POST passport2.chaoxing.com/fanyalogin（密码明文，绕开网页滑块）
 * 课程：GET  mooc1.chaoxing.com/visit/courses（HTML）
 * 作业：GET  mooc1.chaoxing.com/mooc-ans/api/workTestPendingNew（JSON）
 */
class CxApi {

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
          + "(KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36";

    /** 一条 "name=value" 形式的 Cookie 串 */
    String cookie = "";
    String loginError = "";

    static class Course {
        String name = "";
        String courseId = "";
        String clazzId = "";
        String teacher = "";
        String className = "";
        String cover = "";
        boolean hasWork = false;
        boolean hasExam = false;
        java.util.List<String> classCandidates = new java.util.ArrayList<>();
    }

    // ---------------- 登录 ----------------

    boolean login(String phone, String pwd) {
        loginError = "";
        try {
            String form = "fid=-1"
                    + "&uname=" + URLEncoder.encode(phone, "UTF-8")
                    + "&password=" + URLEncoder.encode(pwd, "UTF-8")
                    + "&refer=" + URLEncoder.encode("https://i.chaoxing.com", "UTF-8")
                    + "&t=true&forbidotherlogin=0";

            HttpURLConnection c = (HttpURLConnection)
                    new URL("https://passport2.chaoxing.com/fanyalogin").openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");

            OutputStream os = c.getOutputStream();
            os.write(form.getBytes("UTF-8"));
            os.flush();
            os.close();

            InputStream in = c.getInputStream();
            String body = read(in);

            // 收集 Set-Cookie
            StringBuilder sb = new StringBuilder();
            List<String> setCookies = c.getHeaderFields().get("Set-Cookie");
            if (setCookies != null) {
                for (String sc : setCookies) {
                    int semi = sc.indexOf(';');
                    String kv = semi > 0 ? sc.substring(0, semi) : sc;
                    if (kv.contains("=")) {
                        if (sb.length() > 0) sb.append("; ");
                        sb.append(kv);
                    }
                }
            }
            if (sb.length() > 0) cookie = sb.toString();

            JSONObject jo = new JSONObject(body);
            boolean ok = jo.optBoolean("status", false);
            if (ok && cookie.contains("_uid=")) return true;

            // 有时 status=true 但 cookie 不全，补一次首页请求拿全
            if (ok) {
                get("https://i.chaoxing.com/");
                if (cookie.contains("_uid=")) return true;
                loginError = "登录成功但会话不完整，请重试或到网页端登录";
                return false;
            }
            String msg = jo.optString("msg", "");
            if (msg.contains("验证码") || msg.contains("滑块") || msg.contains("captcha")) {
                loginError = "需要验证码，请先到学习通网页端完成验证";
            } else if (msg.contains("密码") || msg.contains("账号")) {
                loginError = msg;
            } else {
                loginError = msg.isEmpty() ? "账号或密码错误" : msg;
            }
            return false;
        } catch (Exception e) {
            loginError = "网络错误：" + (e.getMessage() == null ? e.toString() : e.getMessage());
            return false;
        }
    }

    boolean loggedIn() {
        return cookie != null && cookie.contains("_uid=");
    }

    // ---------------- 课程列表 ----------------

    List<Course> courses() {
        List<Course> out = new ArrayList<>();
        try {
            String html = get("https://mooc1.chaoxing.com/visit/courses");
            if (html == null || html.isEmpty()) return out;

            String[] blocks = html.split("courseItem");
            for (int i = 1; i < blocks.length; i++) {
                String blk = blocks[i];
                Course co = new Course();

                Matcher mn = Pattern.compile("courseName[^>]*>\\s*([^<]{2,60})").matcher(blk);
                if (mn.find()) co.name = unescape(mn.group(1)).trim();
                if (co.name.isEmpty()) continue;

                Matcher mc = Pattern.compile("courseid=(\\d+)").matcher(blk);
                if (mc.find()) co.courseId = mc.group(1);
                Matcher mz = Pattern.compile("clazzid=(\\d+)").matcher(blk);
                if (mz.find()) co.clazzId = mz.group(1);
                if (co.courseId.isEmpty()) continue;

                Matcher mt = Pattern.compile("teacher[^>]*>\\s*([^<]{1,30})").matcher(blk);
                if (mt.find()) co.teacher = unescape(mt.group(1)).trim();
                Matcher mk = Pattern.compile("(\\d{4}班)").matcher(blk);
                while (mk.find()) {
                    String cls = mk.group(1);
                    if (!co.classCandidates.contains(cls)) co.classCandidates.add(cls);
                }
                Matcher mg = Pattern.compile("(https?://[^\"'\\s]+\\.(?:jpg|png|jpeg))").matcher(blk);
                if (mg.find()) co.cover = mg.group(1);

                out.add(co);
            }

            // 多班合上时（如“计算机2603班、计算机2604班”），优先显示当前账号所在的主班级
            java.util.Map<String, Integer> freq = new java.util.HashMap<>();
            for (Course co : out) {
                for (String cls : co.classCandidates) {
                    freq.put(cls, (freq.containsKey(cls) ? freq.get(cls) : 0) + 1);
                }
            }
            String dominant = "";
            int best = 0;
            for (java.util.Map.Entry<String, Integer> e : freq.entrySet()) {
                if (e.getValue() > best) {
                    best = e.getValue();
                    dominant = e.getKey();
                }
            }
            for (Course co : out) {
                if (!dominant.isEmpty() && co.classCandidates.contains(dominant)) {
                    co.className = dominant;
                } else if (!co.classCandidates.isEmpty()) {
                    co.className = co.classCandidates.get(0);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 查这门课有没有待办作业/考试 */
    void fillPending(Course co) {
        try {
            String json = get("https://mooc1.chaoxing.com/mooc-ans/api/workTestPendingNew?classIds=" + co.clazzId);
            if (json == null || json.isEmpty()) return;
            JSONArray arr = new JSONArray(json);
            boolean hasWork = false, hasExam = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                hasWork |= o.optBoolean("hasWorkMsg", false);
                hasExam |= o.optBoolean("hasExamMsg", false);
            }
            co.hasWork = hasWork;
            co.hasExam = hasExam;
        } catch (Exception ignored) {}
    }

    /** 一条课程任务（讨论/随堂练习/签到/抢答…） */
    static class Task {
        String id = "";
        String type = "";
        String kind = "";
        String title = "";
        String end = "";
        String url = "";
    }

    /** 取某门课的任务列表 */
    List<Task> tasks(Course co) {
        List<Task> out = new ArrayList<>();
        try {
            String url = "https://mobilelearn.chaoxing.com/widget/pcpick/stu/index"
                    + "?courseId=" + co.courseId + "&jclassId=" + co.clazzId;
            String html = get(url);
            if (html == null || html.isEmpty()) return out;
            String fid = "";
            String puid = "";
            try {
                java.util.regex.Matcher mf = java.util.regex.Pattern
                        .compile("id=\"fid\"[^>]*value=\"([^\"]*)\"").matcher(html);
                if (mf.find()) fid = mf.group(1);
                if (fid.isEmpty()) {
                    java.util.regex.Matcher mf2 = java.util.regex.Pattern
                            .compile("value=\"([^\"]*)\"[^>]*id=\"fid\"").matcher(html);
                    if (mf2.find()) fid = mf2.group(1);
                }
                java.util.regex.Matcher mp = java.util.regex.Pattern
                        .compile("id=\"puid\"[^>]*value=\"([^\"]*)\"").matcher(html);
                if (mp.find()) puid = mp.group(1);
                if (puid.isEmpty()) {
                    java.util.regex.Matcher mp2 = java.util.regex.Pattern
                            .compile("value=\"([^\"]*)\"[^>]*id=\"puid\"").matcher(html);
                    if (mp2.find()) puid = mp2.group(1);
                }
            } catch (Exception ignored) {}

            String[] blocks = html.split("<div class=\"Mct\"");
            for (int i = 1; i < blocks.length; i++) {
                String blk = blocks[i];
                Task t = new Task();

                java.util.regex.Matcher mi = java.util.regex.Pattern
                        .compile("activeDetail\\((\\d+),\\s*(\\d+)").matcher(blk);
                if (mi.find()) { t.id = mi.group(1); t.type = mi.group(2); }

                java.util.regex.Matcher mk = java.util.regex.Pattern
                        .compile("<dd[^>]*>([^<]{1,8})</dd>").matcher(blk);
                if (mk.find()) t.kind = unescape(mk.group(1)).trim();

                java.util.regex.Matcher mt = java.util.regex.Pattern
                        .compile("Mct_center[^>]*>\\s*<a[^>]*>([^<]{1,90})</a>",
                                 java.util.regex.Pattern.DOTALL).matcher(blk);
                if (mt.find()) t.title = unescape(mt.group(1)).trim();

                java.util.regex.Matcher me = java.util.regex.Pattern
                        .compile("结束时间[：:]\\s*([0-9\\-: ]{6,20})").matcher(blk);
                if (me.find()) t.end = me.group(1).trim();

                // activeDetail(activeId, appType, 额外URL/null)
                try {
                    java.util.regex.Matcher mu = java.util.regex.Pattern
                            .compile("activeDetail\\(\\s*\\d+\\s*,\\s*\\d+\\s*,\\s*([^)]+)\\)")
                            .matcher(blk);
                    if (mu.find()) {
                        String extra = unescape(mu.group(1)).trim();
                        if (extra.length() >= 2 && (extra.startsWith("'") && extra.endsWith("'")
                                || extra.startsWith("\"") && extra.endsWith("\""))) {
                            extra = extra.substring(1, extra.length() - 1);
                        }
                        if (extra.startsWith("http")) t.url = extra;
                    }
                } catch (Exception ignored) {}

                if (t.url.isEmpty()) {
                    String base = "https://mobilelearn.chaoxing.com";
                    String q = "activeId=" + t.id + "&classId=" + co.clazzId
                            + "&fid=" + fid + "&courseId=" + co.courseId;
                    switch (t.type) {
                        case "11":
                            t.url = base + "/widget/pick/pc/startPick?" + q;
                            break;
                        case "2":
                            t.url = base + "/widget/sign/pcStuSignController/preSign?" + q;
                            break;
                        case "4":
                            t.url = base + "/widget/pcAnswer/teaAnswer?" + q;
                            break;
                        case "23":
                            t.url = base + "/widget/score/pc/queryScore?" + q;
                            break;
                        case "14":
                        case "42":
                            t.url = base + "/page/quiz/stu/answerQuestion?courseId=" + co.courseId
                                    + "&classId=" + co.clazzId + "&activeId=" + t.id
                                    + "&fid=" + fid + "&viewType=1";
                            break;
                        case "43":
                            t.url = base + "/page/qvote/stu/answerQvote?fanyaVersion=1&activeId="
                                    + t.id + "&classId=" + co.clazzId
                                    + "&fid=" + fid + "&courseId=" + co.courseId;
                            break;
                    }
                }

                if (!t.title.isEmpty()) out.add(t);
            }

            // 用原生任务接口补充每条任务真正的 App 内 URL（extraInfo.url）
            if (!puid.isEmpty()) {
                java.util.Map<String, String> appUrls = fetchTaskAppUrls(co, puid);
                for (Task t : out) {
                    String u = appUrls.get(t.id);
                    if (u != null && u.startsWith("http")) t.url = u;
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 原生任务列表接口：ppt/taskAPI/getList，递归提取 ClassTask.extraInfo.url */
    private java.util.Map<String, String> fetchTaskAppUrls(Course co, String puid) {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        int[][] combos = {{0, 0}, {0, 1}, {1, 0}, {1, 1}};
        for (int[] cb : combos) {
            if (!out.isEmpty()) break;
            try {
                String u = "https://mobilelearn.chaoxing.com/ppt/taskAPI/getList"
                        + "?courseId=" + co.courseId + "&classId=" + co.clazzId
                        + "&uid=" + URLEncoder.encode(puid, "UTF-8")
                        + "&status=" + cb[0] + "&type=0&mcode=&role=" + cb[1];
                String js = get(u);
                if (js == null || js.isEmpty()) continue;
                collectTaskUrls(new JSONObject(js), out);
            } catch (Exception ignored) {}
        }
        return out;
    }

    private void collectTaskUrls(Object node, java.util.Map<String, String> out) {
        try {
            if (node instanceof JSONObject) {
                JSONObject o = (JSONObject) node;
                String aid = o.optString("aid", "");
                String extra = o.optString("extraInfo", "");
                if (!aid.isEmpty() && !extra.isEmpty()) {
                    try {
                        JSONObject ex = new JSONObject(extra);
                        String u = ex.optString("url", "");
                        if (u.startsWith("http")) out.put(aid, u);
                    } catch (Exception ignored) {}
                }
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) collectTaskUrls(o.opt(it.next()), out);
            } else if (node instanceof JSONArray) {
                JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) collectTaskUrls(a.opt(i), out);
            }
        } catch (Exception ignored) {}
    }

    /** 作业项（带深链） */
    static class WorkItem {
        String title = "";
        String status = "";
        String remain = "";
        String url = "";
    }

    /** 解析作业列表页，拿到每道作业的深链 */
    List<WorkItem> workItems(Course co) {
        List<WorkItem> out = new ArrayList<>();
        try {
            String html = get(workPageUrl(co));
            if (html == null || html.isEmpty()) return out;

            String[] items = html.split("<li onclick=\"goTask");
            for (int i = 1; i < items.length; i++) {
                String seg = items[i];
                WorkItem w = new WorkItem();

                java.util.regex.Matcher mu = java.util.regex.Pattern
                        .compile("data=\"([^\"]+)\"").matcher(seg);
                if (mu.find()) w.url = mu.group(1).replace("&amp;", "&");
                if (w.url.isEmpty()) continue;

                java.util.regex.Matcher mt = java.util.regex.Pattern
                        .compile("<p>([^<]{1,80})</p>").matcher(seg);
                if (mt.find()) w.title = unescape(mt.group(1)).trim();
                if (w.title.isEmpty()) continue;

                java.util.regex.Matcher ms = java.util.regex.Pattern
                        .compile("<span>([^<]{1,10})</span>").matcher(seg);
                if (ms.find()) w.status = unescape(ms.group(1)).trim();

                java.util.regex.Matcher mr = java.util.regex.Pattern
                        .compile("<span class=\"fr\">([^<]{1,20})</span>").matcher(seg);
                if (mr.find()) w.remain = unescape(mr.group(1)).trim();

                out.add(w);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 作业页地址（学习通移动端页面，带剩余时间） */
    String workPageUrl(Course co) {
        return "https://mobilelearn.chaoxing.com/task/getStuWorkAndExamSkipUrl"
                + "?courseId=" + co.courseId + "&classId=" + co.clazzId;
    }

    /** 考试列表页地址（移动端） */
    String examPageUrl(Course co) {
        return "https://mooc1.chaoxing.com/exam-ans/exam/test"
                + "?classId=" + co.clazzId + "&courseId=" + co.courseId;
    }

    /** 取某门课的考试列表 */
    List<Work> exams(Course co) {
        List<Work> out = new ArrayList<>();
        try {
            String page = get("https://mooc1.chaoxing.com/visit/stucoursemiddle"
                    + "?courseid=" + co.courseId + "&clazzid=" + co.clazzId + "&vc=1");
            String enc = pick(page, "enc=([a-f0-9]{32})");
            String cpi = pick(page, "cpi=(\\d+)");
            String openc = pick(page, "openc=([a-f0-9]{32})");
            if (enc.isEmpty()) return out;

            String url = "https://mooc1.chaoxing.com/exam-ans/exam/test"
                    + "?classId=" + co.clazzId
                    + "&courseId=" + co.courseId
                    + "&ut=s&enc=" + enc
                    + (cpi.isEmpty() ? "" : "&cpi=" + cpi)
                    + (openc.isEmpty() ? "" : "&openc=" + openc);
            String html = get(url);
            if (html == null || html.isEmpty()) return out;

            // 从移动端考试列表拿每场考试自己的跳转链接（data 属性）
            java.util.Map<String, String> examLinks = new java.util.HashMap<>();
            try {
                String mobile = get("https://mooc1.chaoxing.com/mooc-ans/exam/phone/task-list"
                        + "?courseId=" + co.courseId
                        + "&classId=" + co.clazzId
                        + "&cpi=" + (cpi.isEmpty() ? "0" : cpi));
                if (mobile != null && !mobile.isEmpty()) {
                    String[] items = mobile.split("<li onclick=\"goTask");
                    for (int i = 1; i < items.length; i++) {
                        String seg = items[i];
                        java.util.regex.Matcher mu = java.util.regex.Pattern
                                .compile("data=\"([^\"]+)\"").matcher(seg);
                        if (!mu.find()) continue;
                        String dataUrl = unescape(mu.group(1));
                        String title = "";
                        java.util.regex.Matcher mt = java.util.regex.Pattern
                                .compile("<p>([^<]{1,80})</p>").matcher(seg);
                        if (mt.find()) title = unescape(mt.group(1)).trim();
                        if (!title.isEmpty() && dataUrl.startsWith("http")) {
                            examLinks.put(title, dataUrl);
                        }
                    }
                }
            } catch (Exception ignored) {}

            String[] segs = html.split("考试时间");
            for (int i = 1; i < segs.length; i++) {
                String seg = segs[i];
                Work w = new Work();

                // 时间：</span>2026-12-09 08:56 至 2027-01-20 00:00
                java.util.regex.Matcher mt = java.util.regex.Pattern
                        .compile("[：:]?\\s*</span>\\s*([0-9]{4}-[0-9]{2}-[0-9]{2}[^<]{0,30})")
                        .matcher(seg);
                if (mt.find()) w.deadline = mt.group(1).replace("至", "→").trim();

                // 状态：第一个 <strong>
                java.util.regex.Matcher ms = java.util.regex.Pattern
                        .compile("<strong>\\s*([^<]{1,12})").matcher(seg);
                if (ms.find()) w.status = ms.group(1).replace("\u3000", " ").trim();

                // 标题：上一段里最后一个 title="xxx" 或 >xxx</a>
                String before = segs[i - 1];
                java.util.regex.Matcher mn = java.util.regex.Pattern
                        .compile("title=\"([^\"]{2,60})\"[^>]*>").matcher(before);
                String lastTitle = "";
                while (mn.find()) lastTitle = mn.group(1);
                if (lastTitle.isEmpty()) {
                    java.util.regex.Matcher ma = java.util.regex.Pattern
                            .compile(">\\s*([^<>]{2,40})\\s*</a>").matcher(before);
                    while (ma.find()) lastTitle = ma.group(1);
                }
                w.title = unescape(lastTitle).trim();
                if (w.title.isEmpty() || w.deadline.isEmpty()) continue;   // 空段跳过
                if (examLinks.containsKey(w.title)) {
                    w.url = examLinks.get(w.title);
                } else {
                    for (java.util.Map.Entry<String, String> e : examLinks.entrySet()) {
                        if (w.title.contains(e.getKey()) || e.getKey().contains(w.title)) {
                            w.url = e.getValue();
                            break;
                        }
                    }
                }

                out.add(w);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 讨论区地址（同样要先从课程页取 enc/cpi/openc） */
    String bbsidForCourse(Course co) {
        try {
            String js = get("https://mooc1.chaoxing.com/gas/clazz?id=" + co.clazzId
                    + "&fields=id,bbsid&view=json");
            String b = extractBbsid(js);
            if (!b.isEmpty()) return b;
        } catch (Exception ignored) {}
        try {
            String js = get("https://mooc1.chaoxing.com/gas/course?id=" + co.courseId
                    + "&fields=id,bbsid&view=json");
            String b = extractBbsid(js);
            if (!b.isEmpty()) return b;
        } catch (Exception ignored) {}
        return "";
    }

    private String extractBbsid(String js) {
        try {
            if (js == null || js.isEmpty()) return "";
            JSONObject o = new JSONObject(js);
            JSONObject d = o.optJSONObject("data");
            if (d == null) {
                JSONArray arr = o.optJSONArray("data");
                if (arr != null && arr.length() > 0) d = arr.optJSONObject(0);
            }
            if (d != null) {
                String b = d.optString("bbsid", "");
                if (!b.isEmpty()) return b;
            }
            return o.optString("bbsid", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** 讨论区地址（同样要先从课程页取 enc/cpi/openc） */
    String discussionUrl(Course co) {
        try {
            // 优先使用学习通移动端讨论页（groupweb topics.html）
            String bbsid = "";
            try {
                String gas = get("https://mooc1.chaoxing.com/gas/course?id=" + co.courseId
                        + "&fields=id,bbsid&view=json");
                if (gas != null && !gas.isEmpty()) {
                    JSONObject o = new JSONObject(gas);
                    JSONObject d = o.optJSONObject("data");
                    if (d == null) {
                        JSONArray arr = o.optJSONArray("data");
                        if (arr != null && arr.length() > 0) d = arr.optJSONObject(0);
                    }
                    if (d != null) bbsid = d.optString("bbsid", "");
                    if (bbsid.isEmpty()) bbsid = o.optString("bbsid", "");
                }
            } catch (Exception ignored) {}

            String page = get("https://mooc1.chaoxing.com/visit/stucoursemiddle"
                    + "?courseid=" + co.courseId + "&clazzid=" + co.clazzId + "&vc=1");
            String enc = pick(page, "enc=([a-f0-9]{32})");
            String cpi = pick(page, "cpi=(\\d+)");
            String openc = pick(page, "openc=([a-f0-9]{32})");
            if (enc.isEmpty()) return courseUrl(co);
            if (!bbsid.isEmpty()) {
                return "https://groupweb.chaoxing.com/res/app/course/topics.html?bbsid="
                        + URLEncoder.encode(bbsid, "UTF-8")
                        + "&courseId=" + co.courseId
                        + "&chapterId=&classId=" + co.clazzId
                        + "&cpi=" + (cpi.isEmpty() ? "0" : cpi)
                        + "&ut=s&knowledgeEnc=";
            }
            String desktop = "https://mooc1.chaoxing.com/mooc-ans/bbscircle/grouptopic"
                    + "?courseId=" + co.courseId
                    + "&clazzid=" + co.clazzId
                    + "&showChooseClazzId=" + co.clazzId
                    + "&ut=s&enc=" + enc
                    + (cpi.isEmpty() ? "" : "&cpi=" + cpi)
                    + (openc.isEmpty() ? "" : "&openc=" + openc);
            // gas 接口拿不到 bbsid 时，从桌面讨论页 HTML 里再找一次
            try {
                String dh = get(desktop);
                if (dh != null && !dh.isEmpty()) {
                    java.util.regex.Matcher mb = java.util.regex.Pattern
                            .compile("bbsid[\"']?\\s*[:=]\\s*[\"']([^\"']+)").matcher(dh);
                    if (mb.find()) {
                        bbsid = mb.group(1);
                    } else {
                        java.util.regex.Matcher mb2 = java.util.regex.Pattern
                                .compile("bbsid=([^&\"'\\s]+)").matcher(dh);
                        if (mb2.find()) bbsid = mb2.group(1);
                    }
                }
            } catch (Exception ignored) {}
            if (!bbsid.isEmpty()) {
                return "https://groupweb.chaoxing.com/res/app/course/topics.html?bbsid="
                        + URLEncoder.encode(bbsid, "UTF-8")
                        + "&courseId=" + co.courseId
                        + "&chapterId=&classId=" + co.clazzId
                        + "&cpi=" + (cpi.isEmpty() ? "0" : cpi)
                        + "&ut=s&knowledgeEnc=";
            }
            return desktop;
        } catch (Exception e) {
            return courseUrl(co);
        }
    }

    /** 任务详情页地址 */
    String taskUrl(Course co, Task t) {
        return "https://mobilelearn.chaoxing.com/widget/pcpick/stu/index"
                + "?courseId=" + co.courseId + "&jclassId=" + co.clazzId;
    }

    /** 一条作业 */
    static class Work {
        String title = "";
        String deadline = "";
        String status = "";
        String url = "";
    }

    /**
     * 取某门课的作业列表。
     * 必须先打开课程页，从里面拿到 enc / cpi / openc 三个动态参数，
     * 再请求 /work/getAllWork。
     */
    List<Work> works(Course co) {
        List<Work> out = new ArrayList<>();
        try {
            // ① 打开课程页（会 302 到带 enc 的地址）
            String midUrl = "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid="
                    + co.courseId + "&clazzid=" + co.clazzId + "&vc=1";
            String page = get(midUrl);
            if (page == null || page.isEmpty()) return out;

            String enc = pick(page, "enc=([a-f0-9]{32})");
            String cpi = pick(page, "cpi=(\\d+)");
            String openc = pick(page, "openc=([a-f0-9]{32})");
            if (enc.isEmpty()) return out;

            // ② 请求作业列表
            String url = "https://mooc1.chaoxing.com/work/getAllWork"
                    + "?classId=" + co.clazzId
                    + "&courseId=" + co.courseId
                    + "&isdisplaytable=2&mooc=1&ut=s"
                    + "&enc=" + enc
                    + (cpi.isEmpty() ? "" : "&cpi=" + cpi)
                    + (openc.isEmpty() ? "" : "&openc=" + openc);
            String html = get(url);
            if (html == null || html.isEmpty()) return out;

            // ③ 按「截止时间」切块解析
            //    每块结构：标题 ... 开始时间：xxx 截止时间：xxx 作业状态：xxx
            String[] segs = html.split("截止时间");
            for (int i = 1; i < segs.length; i++) {
                String seg = segs[i];
                Work w = new Work();

                // 截止时间：截止时间：</span>2026-12-28 23:59
                java.util.regex.Matcher md = java.util.regex.Pattern
                        .compile("[：:]?\\s*</span>\\s*([0-9]{4}-[0-9]{2}-[0-9]{2}[^<]{0,10})")
                        .matcher(seg);
                if (md.find()) w.deadline = md.group(1).trim();

                // 状态：每段里第一个 <strong>文字</strong>
                java.util.regex.Matcher ms = java.util.regex.Pattern
                        .compile("<strong>\\s*([^<]{1,12})").matcher(seg);
                if (ms.find()) {
                    w.status = ms.group(1).replace("\u3000", " ").trim();
                }

                // 标题 + 链接：上一段里最后一个 </a> 前的文字及其 href
                String before = segs[i - 1];
                java.util.regex.Matcher mu = java.util.regex.Pattern
                        .compile("href=\"([^\"]*/work/[^\"]+)\"").matcher(before);
                String lastUrl = "";
                while (mu.find()) lastUrl = mu.group(1);
                if (!lastUrl.isEmpty()) {
                    String path = lastUrl.replace("&amp;", "&");
                    if (path.startsWith("/")) {
                        w.url = "https://mooc1.chaoxing.com" + path;
                    } else {
                        w.url = path;
                    }
                }
                java.util.regex.Matcher mt = java.util.regex.Pattern
                        .compile("([^<>]{2,40})\\s*</a>").matcher(before);
                String lastTitle = "";
                while (mt.find()) lastTitle = mt.group(1);
                w.title = unescape(lastTitle).trim();

                if (!w.title.isEmpty()) out.add(w);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static String pick(String src, String regex) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(src);
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {}
        return "";
    }

    /** 课程任务页（移动版，显示随堂练习/签到/讨论等活动列表） */
    String courseUrl(Course co) {
        return "https://mobilelearn.chaoxing.com/widget/pcpick/stu/index"
                + "?courseId=" + co.courseId + "&jclassId=" + co.clazzId;
    }

    // ---------------- HTTP ----------------

    /** 带登录态访问任意地址（签到用） */
    String getWithCookie(String url) { return get(url); }

    /** 只有 HTTPS 的学习通域名才能带学习通 Cookie */
    private static boolean isSecureChaoxing(String url) {
        try {
            URL u = new URL(url);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String h = u.getHost();
            if (h == null) return false;
            h = h.toLowerCase(java.util.Locale.US);
            return h.equals("chaoxing.com") || h.endsWith(".chaoxing.com")
                    || h.equals("xuexitong.com") || h.endsWith(".xuexitong.com");
        } catch (Throwable t) {
            return false;
        }
    }

    private String get(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            if (cookie != null && !cookie.isEmpty() && isSecureChaoxing(url)) {
                c.setRequestProperty("Cookie", cookie);
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return "";
            return read(in);
        } catch (Exception e) {
            return "";
        }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
    }
}
