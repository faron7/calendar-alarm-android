package com.bellcalendar.alarm.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;

/**
 * 勿扰时段（全局设置）：深夜时段只振动、不响铃。
 * 存 SharedPreferences：dndEnabled / dndStart("HH:mm") / dndEnd("HH:mm")
 */
public class DndUtil {

    private static final String PREFS = "bell_settings";
    private static final String K_ENABLE = "dnd_enable";
    private static final String K_START = "dnd_start"; // "HH:mm"
    private static final String K_END = "dnd_end";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(K_ENABLE, false);
    }

    public static String start(Context c) {
        return prefs(c).getString(K_START, "23:00");
    }

    public static String end(Context c) {
        return prefs(c).getString(K_END, "07:00");
    }

    public static void save(Context c, boolean enable, String start, String end) {
        prefs(c).edit()
                .putBoolean(K_ENABLE, enable)
                .putString(K_START, start)
                .putString(K_END, end)
                .apply();
    }

    /** 当前时间是否在勿扰时段内（支持跨午夜，如 23:00~07:00） */
    public static boolean isDndNow(Context c) {
        if (!enabled(c)) return false;
        Calendar now = Calendar.getInstance();
        int cur = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int s = parse(start(c));
        int e = parse(end(c));
        if (s <= e) return cur >= s && cur < e;
        return cur >= s || cur < e; // 跨午夜
    }

    private static int parse(String hm) {
        if (hm == null || hm.length() < 5) return 23 * 60;
        try {
            return Integer.parseInt(hm.substring(0, 2)) * 60 + Integer.parseInt(hm.substring(3, 5));
        } catch (Exception e) {
            return 23 * 60;
        }
    }
}
