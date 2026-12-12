package com.bellcalendar.alarm.ai;

import android.content.Context;

import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.SystemCalendarUtil;
import com.bellcalendar.alarm.widget.AlarmWidget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 接口版的数据层：JSON ⇄ 提醒对象，并把改动真正落到「闹钟 + 系统日历 + 小组件」三个通道。
 * 与界面里保存走同一套逻辑，所以接口改完手机到点一样会响。
 */
public class ApiData {

    public static final int MAX_TIMES = 5;
    public static final int MAX_TITLE = 30;
    public static final int MAX_NOTE = 100;

    /** 界面线程也可能同时在写 alarms.json，统一加锁，避免互相踩 */
    private static final Object LOCK = new Object();

    static final int[] SNOOZE_MINS = {0, 5, 10, 15, 30, 60};

    // ==================== 时间处理 ====================

    public static String fmtTime(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ms));
    }

    public static String fmtTimeFull(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ms));
    }

    public static String timeZoneText() {
        TimeZone tz = TimeZone.getDefault();
        int offMin = tz.getOffset(System.currentTimeMillis()) / 60000;
        int h = offMin / 60, m = Math.abs(offMin % 60);
        return tz.getID() + String.format(Locale.CHINA, "（GMT%+03d:%02d）", h, m);
    }

    /**
     * 解析时间：支持毫秒/秒时间戳、字符串时间戳、"yyyy-MM-dd HH:mm(:ss)"、ISO 的 T 分隔写法。
     * 统一按手机本地时区解释，返回毫秒。
     */
    static long parseTime(Object v) throws ApiException {
        if (v == null) throw new ApiException(400, "bad_time", "时间为空");
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            return normalizeEpoch(n);
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) throw new ApiException(400, "bad_time", "时间为空");
        if (s.matches("\\d{10,14}")) {
            try {
                return normalizeEpoch(Long.parseLong(s));
            } catch (NumberFormatException e) {
                throw new ApiException(400, "bad_time", "时间戳无法识别：" + s);
            }
        }
        String[] pats = {
                "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm",
                "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm",
                "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm",
                "yyyy年MM月dd日 HH:mm"
        };
        for (String p : pats) {
            SimpleDateFormat f = new SimpleDateFormat(p, Locale.CHINA);
            f.setLenient(false);
            ParsePosition pos = new ParsePosition(0);
            Date d = f.parse(s, pos);
            // 必须整串都解析掉，避免 "2026-12-12 09:00 备注" 这种误判成合法时间
            if (d != null && pos.getIndex() == s.length()) return d.getTime();
        }
        throw new ApiException(400, "bad_time",
                "时间格式无法识别：" + s + "。请用 \"2026-12-12 09:00\" 或毫秒时间戳");
    }

    private static long normalizeEpoch(long n) throws ApiException {
        if (n <= 0) throw new ApiException(400, "bad_time", "时间必须大于 0");
        // 十位数按「秒」处理（<= 9999999999 约等于 2286 年之前）
        if (n < 10000000000L) n = n * 1000L;
        return n;
    }

    // ==================== 对象 → JSON ====================

    public static JSONObject toJson(AlarmStore.Alarm a) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", a.id);
            o.put("title", a.title == null ? "" : a.title);
            List<Long> times = (a.triggerAtList == null || a.triggerAtList.isEmpty())
                    ? Collections.singletonList(a.triggerAt) : a.triggerAtList;
            JSONArray ts = new JSONArray();
            JSONArray tsText = new JSONArray();
            for (Long t : times) {
                ts.put(t == null ? 0L : t.longValue());
                tsText.put(fmtTime(t == null ? 0L : t));
            }
            o.put("times", ts);
            o.put("timesText", tsText);
            o.put("note", a.note == null ? "" : a.note);
            o.put("monthly", a.monthly);
            o.put("important", a.important);   // 重要提醒：系统日历那条日程的「重要提醒」开关
            o.put("snoozeMin", a.snoozeMin);
            o.put("snoozeTimes", a.snoozeTimes);
            o.put("vibrate", a.vibrate);
            o.put("active", a.active);
            o.put("completed", a.completed);
            long now = System.currentTimeMillis();
            long next = AlarmStore.nextTriggerAt(a, now);
            o.put("nextAt", next);
            o.put("nextAtText", fmtTime(next));
            o.put("calSynced", a.calEventIds != null && !a.calEventIds.isEmpty());
        } catch (Exception ignored) {
        }
        return o;
    }

    public static JSONArray listJson(Context c) {
        JSONArray arr = new JSONArray();
        for (AlarmStore.Alarm a : AlarmStore.sorted(c)) arr.put(toJson(a));
        return arr;
    }

    // ==================== 增 / 改 / 删 ====================

    /** 新建（JSON 里的字段全部按可选处理，但 title 与 times 必填） */
    public static AlarmStore.Alarm create(Context c, JSONObject in) throws ApiException {
        synchronized (LOCK) {
            AlarmStore.Alarm a = new AlarmStore.Alarm();
            a.title = "";
            a.note = "";
            a.ringUri = "";
            a.vibrate = true;
            a.active = true;
            a.monthly = false;
            a.important = true;   // 与界面一致：默认开「重要提醒」
            a.snoozeMin = 0;
            a.snoozeTimes = 0;
            a.completed = false;
            a.triggerAtList = new ArrayList<>();
            a.triggerAt = 0L;

            applyFields(a, in, true);
            validate(a, true);   // 新建：时间必须是将来

            long id = AlarmStore.save(c, a);
            a.id = id;
            persist(c, a, "");
            return a;
        }
    }

    /** 修改（只改传进来的字段；times 传了就整组替换） */
    public static AlarmStore.Alarm update(Context c, long id, JSONObject in) throws ApiException {
        synchronized (LOCK) {
            AlarmStore.Alarm a = AlarmStore.get(c, id);
            if (a == null) throw new ApiException(404, "not_found", "没有 id=" + id + " 的提醒");
            String oldCalIds = a.calEventIds == null ? "" : a.calEventIds;

            applyFields(a, in, false);
            // 这次明确传了时间，才校验「必须是将来」；只改标题时不去约束历史时间
            boolean timesProvided = in.has("times") || in.has("triggerAtList")
                    || in.has("triggerAt") || in.has("time");
            validate(a, timesProvided);

            persist(c, a, oldCalIds);
            return a;
        }
    }

    /** 删除，返回 false 表示 id 不存在 */
    public static boolean delete(Context c, long id) {
        synchronized (LOCK) {
            AlarmStore.Alarm a = AlarmStore.get(c, id);
            if (a == null) return false;
            AlarmScheduler.cancel(c, id);
            try { SystemCalendarUtil.deleteForAlarm(c, a); } catch (Exception ignored) { }
            AlarmStore.delete(c, id);
            try { AlarmWidget.updateAll(c); } catch (Exception ignored) { }
            return true;
        }
    }

    // ==================== 字段解析与校验 ====================

    private static void applyFields(AlarmStore.Alarm a, JSONObject in, boolean isCreate) throws ApiException {
        if (in == null) in = new JSONObject();

        if (in.has("title")) {
            String t = String.valueOf(in.opt("title")).trim();
            if (t.isEmpty()) throw new ApiException(400, "bad_title", "title（事项名称）不能为空");
            if (t.length() > MAX_TITLE) throw new ApiException(400, "bad_title", "title 最多 " + MAX_TITLE + " 个字");
            a.title = t;
        } else if (isCreate) {
            throw new ApiException(400, "bad_title", "缺少 title（事项名称）");
        }

        // 时间：三种写法都收 —— times 数组 / triggerAtList 数组 / triggerAt 单值
        JSONArray timesArr = null;
        if (in.has("times")) timesArr = in.optJSONArray("times");
        else if (in.has("triggerAtList")) timesArr = in.optJSONArray("triggerAtList");

        if (timesArr != null) {
            List<Long> list = new ArrayList<>();
            for (int i = 0; i < timesArr.length(); i++) {
                list.add(parseTime(timesArr.opt(i)));
            }
            a.triggerAtList = list;
        } else if (in.has("triggerAt") || in.has("time")) {
            Object v = in.has("triggerAt") ? in.opt("triggerAt") : in.opt("time");
            List<Long> list = new ArrayList<>();
            list.add(parseTime(v));
            a.triggerAtList = list;
        } else if (isCreate) {
            throw new ApiException(400, "bad_time", "缺少 times（提醒时间数组，1~5 个）");
        }

        if (in.has("note")) {
            String n = in.optString("note", "").trim();
            if (n.length() > MAX_NOTE) throw new ApiException(400, "bad_note", "note 最多 " + MAX_NOTE + " 个字");
            a.note = n;
        }
        if (in.has("monthly")) a.monthly = in.optBoolean("monthly", a.monthly);
        if (in.has("important")) a.important = in.optBoolean("important", a.important);
        if (in.has("vibrate")) a.vibrate = in.optBoolean("vibrate", a.vibrate);
        if (in.has("active")) a.active = in.optBoolean("active", a.active);
        if (in.has("snoozeMin")) {
            int v = in.optInt("snoozeMin", 0);
            boolean ok = false;
            for (int x : SNOOZE_MINS) if (x == v) ok = true;
            if (!ok) throw new ApiException(400, "bad_snooze",
                    "snoozeMin 只能是 0/5/10/15/30/60（0 = 只响一次）");
            a.snoozeMin = v;
        }
        if (in.has("snoozeTimes")) {
            int v = in.optInt("snoozeTimes", 0);
            if (v < 0 || v > 5) throw new ApiException(400, "bad_snooze", "snoozeTimes 只能是 0~5");
            a.snoozeTimes = v;
        }
        // 与界面一致的联动兜底：只要有一个是 0，就按「只响一次」处理
        if (a.snoozeMin == 0 || a.snoozeTimes == 0) {
            a.snoozeMin = 0;
            a.snoozeTimes = 0;
        }
    }

    private static void validate(AlarmStore.Alarm a, boolean requireFuture) throws ApiException {
        if (a.title == null || a.title.trim().isEmpty()) {
            throw new ApiException(400, "bad_title", "title（事项名称）不能为空");
        }
        List<Long> times = a.triggerAtList;
        if (times == null || times.isEmpty()) {
            throw new ApiException(400, "bad_time", "至少要有 1 个提醒时间");
        }
        if (times.size() > MAX_TIMES) {
            throw new ApiException(400, "too_many_times", "最多只能设 " + MAX_TIMES + " 个提醒时间");
        }
        HashSet<Long> seen = new HashSet<>();
        long now = System.currentTimeMillis();
        for (Long t : times) {
            if (t == null || t <= 0) throw new ApiException(400, "bad_time", "提醒时间不合法");
            if (!seen.add(t)) throw new ApiException(400, "dup_time", "有重复的提醒时间：" + fmtTime(t));
            // 新建、或这次明确改了时间，才要求必须是将来时间
            if (requireFuture && t <= now + 5000) {
                throw new ApiException(400, "past_time",
                        "提醒时间已过去：" + fmtTime(t) + "。服务器当前时间 "
                                + fmtTimeFull(now) + "（" + timeZoneText() + "），请改成将来时间");
            }
        }
    }

    // ==================== 落盘：闹钟 + 系统日历 + 小组件 ====================

    private static void persist(Context c, AlarmStore.Alarm a, String oldCalIds) {
        if (a.active && !a.completed) {
            AlarmStore.save(c, a);
            AlarmScheduler.schedule(c, a);
            if (SystemCalendarUtil.hasWritePermission(c)) {
                try {
                    a.calEventIds = SystemCalendarUtil.updateAlarm(c, a, oldCalIds);
                } catch (Exception e) {
                    a.calEventIds = "";
                }
            }
            AlarmStore.save(c, a);
        } else {
            AlarmScheduler.cancel(c, a.id);
            try { SystemCalendarUtil.deleteForAlarm(c, a); } catch (Exception ignored) { }
            a.calEventIds = "";
            AlarmStore.save(c, a);
        }
        try { AlarmWidget.updateAll(c); } catch (Exception ignored) { }
    }
}
