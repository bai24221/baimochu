package com.ylzy.autosign;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 玉林职业技术学院 · 能源易支付 2.0 电费查询（只读）。
 * 接口基址 www.gxwzxxkj.cn/ICBS_V2_Server，匿名 JWT（SpecialSignIn）。
 */
public class ElectricityApi {

    static final String BASE = "http://www.gxwzxxkj.cn/ICBS_V2_Server";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private static String jwt = "";

    static class Building {
        String id, name;
        int floorBegin = 1, storys = 1;
    }

    static class Room {
        String roomNo, roomName, roomFull;
    }

    static class Day {
        String date;
        double value;
    }

    static class Report {
        double balance;
        String unit = "度";
        String readTime = "";
        String roomFull = "";
        double monthUse;
        String monthUnit = "度";
        List<Day> days = new ArrayList<>();
    }

    // ---------- 网络 ----------

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        return sb.toString();
    }

    private static String md5(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] dig = md.digest(s.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (byte b : dig) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String token() throws Exception {
        if (jwt != null && jwt.length() > 0) return jwt;
        String p2 = md5(Secrets.ELEC_KEY);
        String url = BASE + "/v3/XINTFLg/SpecialSignIn?p3=1&p2=" + p2 + "&p1=ph";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        JSONObject root = new JSONObject(read(in));
        JSONObject data = root.optJSONObject("Data");
        String t = data != null ? data.optString("access_Jwt", "") : "";
        if (t == null || t.isEmpty()) {
            throw new Exception("电费平台鉴权失败");
        }
        jwt = t;
        return jwt;
    }

    /** GET 业务接口，返回 Data 对象；自动处理 BOM 与 2001 过期重登一次。 */
    private static JSONObject getData(String path) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            String t = token();
            HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Authorization", "Bearer " + t);
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = read(in);
            if (body.startsWith("\uFEFF")) body = body.substring(1);
            if (body.trim().isEmpty()) throw new Exception("电费平台无响应");
            JSONObject root = new JSONObject(body);
            int rc = root.optInt("Code", -1);
            if (rc == 0) {
                JSONObject data = root.optJSONObject("Data");
                return data != null ? data : new JSONObject();
            }
            if (rc == 2001 && attempt == 0) {
                jwt = "";
                continue;
            }
            throw new Exception(root.optString("Mess", "接口错误 " + rc));
        }
        throw new Exception("电费平台请求失败");
    }

    private static JSONObject checkResult(JSONObject data) throws Exception {
        if (data.optInt("Result", 0) != 0) {
            String msg = data.optString("Msg", "");
            if (msg == null || msg.isEmpty() || "成功".equals(msg)) msg = "电费数据获取失败";
            throw new Exception(msg);
        }
        return data;
    }

    // ---------- 业务 ----------

    static List<Building> buildings() throws Exception {
        JSONObject data = checkResult(getData("/v3/XINTF/GetAreaInfo?"));
        JSONArray areas = data.optJSONArray("areaInfoList");
        String areaId = "0001";
        if (areas != null && areas.length() > 0) {
            areaId = areas.optJSONObject(0).optString("AreaID", "0001");
        }
        JSONObject arch = checkResult(getData("/v3/XINTF/GetArchitectureInfo?AreaID=" + areaId));
        JSONArray list = arch.optJSONArray("architectureInfoList");
        List<Building> out = new ArrayList<>();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                Building b = new Building();
                b.id = o.optString("ArchitectureID");
                b.name = o.optString("ArchitectureName");
                b.floorBegin = o.optInt("ArchitectureBegin", 1);
                b.storys = o.optInt("ArchitectureStorys", 1);
                if (!b.id.isEmpty() && !b.name.isEmpty()) out.add(b);
            }
        }
        return out;
    }

    static List<Room> rooms(String buildingId, int floor) throws Exception {
        JSONObject data = checkResult(getData(
                "/v3/XINTF/GetRoomInfo?ArchitectureID=" + buildingId + "&Floor=" + floor));
        JSONArray list = data.optJSONArray("roomInfoList");
        List<Room> out = new ArrayList<>();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                Room r = new Room();
                r.roomNo = o.optString("RoomNo");
                r.roomName = o.optString("RoomName");
                r.roomFull = o.optString("RoomEntierName");
                if (!r.roomNo.isEmpty()) out.add(r);
            }
        }
        return out;
    }

    static String[] meterOfRoom(String roomNo) throws Exception {
        JSONObject data = checkResult(getData("/v3/XINTF/GetRoomMeterInfo?RoomID=" + roomNo));
        JSONArray list = data.optJSONArray("meterList");
        String meterId = "", roomFull = "";
        JSONObject room = data.optJSONObject("roomInfo");
        if (room != null) roomFull = room.optString("RoomEntierName", "");
        if (list != null) {
            String fallback = "";
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("meterId");
                if (id.isEmpty()) continue;
                if (fallback.isEmpty()) fallback = id;
                if ("电表".equals(o.optString("meterType"))) {
                    meterId = id;
                    break;
                }
            }
            if (meterId.isEmpty()) meterId = fallback;
        }
        if (meterId.isEmpty()) throw new Exception("该房间没有电表记录");
        return new String[]{meterId, roomFull};
    }

    private static String dateStr(int y, int m, int d) {
        return y + "-" + m + "-" + d;
    }

    /** 一次取回：余额 + 本月已用 + 近 14 天每日用量。 */
    static Report fetch(String meterId) throws Exception {
        Report rep = new Report();

        JSONObject rv = checkResult(getData("/v3/XINTF/GetReserve?MeterID=" + meterId));
        rep.balance = parseDouble(rv.optString("remainPower"));
        rep.unit = rv.optString("remainName", "度");
        if (rep.unit.isEmpty()) rep.unit = "度";
        // 数据截至：优先用平台本次查询时间 LastQueryDate（每次刷新都会更新），
        // 缺失时回落到电表抄表时间 readTime
        String readTime = rv.optString("readTime", "");
        String lastQuery = rv.optString("LastQueryDate", "");
        rep.readTime = (lastQuery != null && !lastQuery.trim().isEmpty())
                ? lastQuery.trim() : readTime;
        rep.roomFull = rv.optString("U_name", "");

        java.util.Calendar now = java.util.Calendar.getInstance();
        int y = now.get(java.util.Calendar.YEAR);
        int m = now.get(java.util.Calendar.MONTH) + 1;

        int day = now.get(java.util.Calendar.DAY_OF_MONTH);
        String todayStr = dateStr(y, m, day);

        // 「本月已用」：当月月账单月底前常返回 0，直接累加本月每日用量（1 号 → 今天）。
        // 图表取截至昨天的最近 14 天，避免把今天未结束的半日数据画进柱状图。
        boolean gotDays = false;
        try {
            JSONObject dv = checkResult(getData(
                    "/v3/XINTF/GetMeterDayValue?MeterID=" + meterId
                            + "&startDate=" + dateStr(y, m, 1)
                            + "&endDate=" + todayStr));
            JSONArray dvs = dv.optJSONArray("DayValues");
            List<Day> all = new ArrayList<>();
            if (dvs != null) {
                for (int i = 0; i < dvs.length(); i++) {
                    JSONObject o = dvs.optJSONObject(i);
                    if (o == null) continue;
                    Day dd = new Day();
                    dd.date = o.optString("curDayTime", "");
                    dd.value = parseDouble(o.optString("dayValue"));
                    if (!dd.date.isEmpty()) all.add(dd);
                }
            }
            java.util.Collections.sort(all, (a, b) -> a.date.compareTo(b.date));
            if (!all.isEmpty()) {
                gotDays = true;
                double sum = 0;
                for (Day dd : all) sum += dd.value;
                rep.monthUse = sum;
                List<Day> chart = new ArrayList<>();
                for (Day dd : all) {
                    if (!dd.date.equals(todayStr)) chart.add(dd);
                }
                if (chart.isEmpty()) chart = all;
                if (chart.size() > 14) {
                    chart = chart.subList(chart.size() - 14, chart.size());
                }
                rep.days = new ArrayList<>(chart);
            }
        } catch (Exception ignored) {
        }

        if (!gotDays) {
            // 兜底：月账单 + 近 14 天日用量
            String ym = String.format(java.util.Locale.US, "%d%02d", y, m);
            try {
                JSONObject mv = checkResult(getData(
                        "/v3/XINTF/GetMeterMonthValue?MeterID=" + meterId
                                + "&startMonth=" + ym + "&endMonth=" + ym));
                JSONArray mvs = mv.optJSONArray("MonthValues");
                if (mvs != null && mvs.length() > 0) {
                    JSONObject mo = mvs.optJSONObject(0);
                    if (mo != null) {
                        rep.monthUse = parseDouble(mo.optString("ZGross"));
                        String u = mo.optString("dw", "");
                        if (!u.isEmpty()) rep.monthUnit = u;
                    }
                }
            } catch (Exception ignored) {
            }
            java.util.Calendar end = java.util.Calendar.getInstance();
            end.add(java.util.Calendar.DAY_OF_MONTH, -1);
            java.util.Calendar start = (java.util.Calendar) end.clone();
            start.add(java.util.Calendar.DAY_OF_MONTH, -13);
            String sd = dateStr(start.get(java.util.Calendar.YEAR),
                    start.get(java.util.Calendar.MONTH) + 1, start.get(java.util.Calendar.DAY_OF_MONTH));
            String ed = dateStr(end.get(java.util.Calendar.YEAR),
                    end.get(java.util.Calendar.MONTH) + 1, end.get(java.util.Calendar.DAY_OF_MONTH));
            try {
                JSONObject dv = checkResult(getData(
                        "/v3/XINTF/GetMeterDayValue?MeterID=" + meterId
                                + "&startDate=" + sd + "&endDate=" + ed));
                JSONArray dvs = dv.optJSONArray("DayValues");
                if (dvs != null) {
                    for (int i = 0; i < dvs.length(); i++) {
                        JSONObject o = dvs.optJSONObject(i);
                        if (o == null) continue;
                        Day dd = new Day();
                        dd.date = o.optString("curDayTime", "");
                        dd.value = parseDouble(o.optString("dayValue"));
                        if (!dd.date.isEmpty()) rep.days.add(dd);
                    }
                }
            } catch (Exception ignored) {
            }
            java.util.Collections.sort(rep.days, (a, b) -> a.date.compareTo(b.date));
        }
        return rep;
    }

    private static double parseDouble(String s) {
        try {
            if (s == null) return 0d;
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return 0d;
        }
    }
}
