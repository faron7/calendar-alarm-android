package com.bellcalendar.alarm.util;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.bellcalendar.alarm.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 提醒数据存储（JSON 文件，简单可靠，无需 Room）。
 * 提醒是一次性的定死时间：title / triggerAt / note / snoozeMin(间隔) / snoozeTimes(次数) / ringUri / vibrate / active
 * monthly：勾上后每月同一天同一时间重复响（到点自动把 triggerAt 推到下个月）。
 * calEventIds：同步到系统日历的事件 ID 列表（逗号分隔），用于更新/删除系统日历事件
 */
public class AlarmStore {

    public static class Alarm {
        public long id;
        public String title;
        public long triggerAt;   // 触发时间戳（毫秒）＝ triggerAtList 的第一个（兼容旧代码路径）
        public List<Long> triggerAtList = new ArrayList<>();  // 多个提醒时间（1~5 个）
        public String note;
        public int snoozeMin;    // 贪睡间隔（分钟），0=从不（只响一次）
        public int snoozeTimes;  // 贪睡次数：0=从不，1~5
        public String ringUri;   // 铃声 content uri
        public boolean vibrate;
        public boolean active;   // 是否启用
        public boolean completed;
        public boolean monthly;  // 每月重复：勾上后每月同一天同一时间都响
        public boolean important = true;  // 重要提醒：写进系统日历的「重要提醒」开关（静音/免打扰下也响），默认开
        public String calEventIds = "";  // 系统日历事件 ID 列表（逗号分隔）

        public Alarm() {}

        public Alarm(long id, String title, long triggerAt, String note, int snoozeMin,
                     int snoozeTimes, String ringUri, boolean vibrate, boolean active) {
            this.id = id;
            this.title = title;
            this.triggerAt = triggerAt;
            this.triggerAtList.add(triggerAt);
            this.note = note == null ? "" : note;
            this.snoozeMin = snoozeMin;
            this.snoozeTimes = snoozeTimes;
            this.ringUri = ringUri;
            this.vibrate = vibrate;
            this.active = active;
            this.completed = false;
        }
    }

    private static final String FILE = "alarms.json";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static List<Alarm> load(Context c) {
        File f = file(c);
        List<Alarm> list = new ArrayList<>();
        if (!f.exists()) return list;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            String json = new String(buf, 0, off, StandardCharsets.UTF_8);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Alarm a = new Alarm();
                a.id = o.getLong("id");
                a.title = o.getString("title");
                a.triggerAt = o.getLong("triggerAt");
                // 多时间：triggerAtList；老数据只有 triggerAt 时兜底成单元素列表
                a.triggerAtList = new ArrayList<>();
                JSONArray tl = o.optJSONArray("triggerAtList");
                if (tl != null) {
                    for (int k = 0; k < tl.length(); k++) a.triggerAtList.add(tl.getLong(k));
                }
                if (a.triggerAtList.isEmpty()) a.triggerAtList.add(a.triggerAt);
                a.note = o.optString("note", "");
                a.snoozeMin = o.optInt("snoozeMin", 0);
                a.snoozeTimes = o.optInt("snoozeTimes", 0);
                a.ringUri = o.optString("ringUri", "");
                a.vibrate = o.optBoolean("vibrate", true);
                a.active = o.optBoolean("active", true);
                a.completed = o.optBoolean("completed", false);
                a.monthly = o.optBoolean("monthly", false);
                a.important = o.optBoolean("important", true);   // 老数据没有这个字段 → 按默认「重要提醒」处理
                a.calEventIds = o.optString("calEventIds", "");
                list.add(a);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void save(Context c, List<Alarm> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Alarm a : list) {
                JSONObject o = new JSONObject();
                o.put("id", a.id);
                o.put("title", a.title);
                o.put("triggerAt", a.triggerAt);
                JSONArray tl = new JSONArray();
                for (Long t : a.triggerAtList) tl.put(t);
                o.put("triggerAtList", tl);
                o.put("note", a.note == null ? "" : a.note);
                o.put("snoozeMin", a.snoozeMin);
                o.put("snoozeTimes", a.snoozeTimes);
                o.put("ringUri", a.ringUri == null ? "" : a.ringUri);
                o.put("vibrate", a.vibrate);
                o.put("active", a.active);
                o.put("completed", a.completed);
                o.put("monthly", a.monthly);
                o.put("important", a.important);
                o.put("calEventIds", a.calEventIds == null ? "" : a.calEventIds);
                arr.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static long save(Context c, Alarm a) {
        List<Alarm> list = load(c);
        if (a.id <= 0) {
            // 自检修复：批量导入时同一毫秒建多条提醒会 ID 撞车互相覆盖，
            // 取 max(当前时间, 已有最大ID+1) 保证唯一
            long maxId = 0;
            for (Alarm x : list) if (x.id > maxId) maxId = x.id;
            a.id = Math.max(System.currentTimeMillis(), maxId + 1);
        }
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == a.id) { list.set(i, a); found = true; break; }
        }
        if (!found) list.add(a);
        save(c, list);
        return a.id;
    }

    public static Alarm get(Context c, long id) {
        for (Alarm a : load(c)) if (a.id == id) return a;
        return null;
    }

    public static void delete(Context c, long id) {
        List<Alarm> list = load(c);
        list.removeIf(a -> a.id == id);
        save(c, list);
    }

    /**
     * 排序分三组，组内按「最近未响时间」升序：
     *   ① 启用的（active && !completed）
     *   ② 停用的（!active && !completed）—— 用户手动关掉开关的，沉到启用项下面
     *   ③ 已完成的（completed）—— 永远在最后
     * 已过期但应响的提醒仍留在第①组，只是组内靠后（ta<=now）；这样「过期未响」不会混进停用组。
     */
    public static List<Alarm> sorted(Context c) {
        List<Alarm> list = load(c);
        final long now = System.currentTimeMillis();
        Collections.sort(list, (a, b) -> {
            int ga = group(a), gb = group(b);
            if (ga != gb) return Integer.compare(ga, gb);
            long ta = nearestUnfired(a, now);
            long tb = nearestUnfired(b, now);
            boolean aOver = ta <= now, bOver = tb <= now;
            if (aOver != bOver) return aOver ? 1 : -1;   // 同一组内：未过期的在前
            return Long.compare(ta, tb);
        });
        return list;
    }

    /** 排序分组：0=启用（含过期未响）、1=停用、2=已完成 */
    private static int group(Alarm a) {
        if (a.completed) return 2;
        return a.active ? 0 : 1;
    }

    /**
     * 下一条要响的时间：取「所有时间里不早于 now 的最小值」。
     * ★ 必须全局比较，不能只看列表第一个——多个时间是按录入顺序存的，不保证升序
     *   （比如先录 2027-01-02，后录 2026-12-12，先到的应该是 2026-12-12）。
     * 全都已经过去时返回最晚的那个（下次循环/补响的基准）。
     */
    public static long nextTriggerAt(Alarm a, long now) {
        List<Long> l = a.triggerAtList;
        if (l == null || l.isEmpty()) return a.triggerAt;
        long best = Long.MAX_VALUE;
        for (Long t : l) {
            if (t != null && t >= now && t < best) best = t;
        }
        if (best != Long.MAX_VALUE) return best;
        long last = Long.MIN_VALUE;
        for (Long t : l) {
            if (t != null && t > last) last = t;
        }
        return last == Long.MIN_VALUE ? a.triggerAt : last;
    }

    /** 最近一个还没响的时间；全响过了取最晚的那个 */
    private static long nearestUnfired(Alarm a, long now) {
        return nextTriggerAt(a, now);
    }

    public static List<Alarm> active(Context c) {
        List<Alarm> list = new ArrayList<>();
        for (Alarm a : load(c)) if (a.active && !a.completed) list.add(a);
        return list;
    }

    public static List<Alarm> today(Context c) {
        List<Alarm> list = active(c);
        List<Alarm> out = new ArrayList<>();
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA);
        String today = df.format(System.currentTimeMillis());
        for (Alarm a : list) {
            for (Long t : a.triggerAtList.isEmpty()
                    ? java.util.Collections.singletonList(a.triggerAt) : a.triggerAtList) {
                if (df.format(t).equals(today)) { out.add(a); break; }
            }
        }
        return out;
    }
}
