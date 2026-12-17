package com.bellcalendar.alarm.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * 系统日历托管：把提醒写进「系统日历」，由系统日历 App / CalendarProvider 调度提醒。
 * 系统日历是系统级组件，不受本 APP 被杀 / 冻结影响，关掉 APP 也照样到点响铃。
 *
 * 反复响的实现：为一条提醒创建「主事件 + N 个按贪睡间隔排列的副本事件」，
 * 其中 N = snoozeTimes（贪睡次数，0=从不）。每个事件各带一条到点提醒（准时，minutes=0）。
 *
 * 到点提醒的正确做法（v2.7 定稿）：
 * 1. 提醒方式必须用 METHOD_ALERT(1)——Android 官方文档明确「设备仅处理
 *    METHOD_DEFAULT(0) 和 METHOD_ALERT(1)，其它类型只是存储不处理」，
 *    所以 METHOD_ALARM(4) 是错的，日程会「有提醒条目但到点不响」。
 * 2. 华为/鸿蒙日历的「重要提醒」开关 = Events 表私有列 hwext_alert_type
 *    （1=重要提醒，0=普通）。真机 2026-12-12 对照验证：need_alarm 是 AOSP
 *    语义、华为不认；important_event_type 是「重要日」星标，也不是它。
 *    开关状态由 Alarm.important 决定，界面上的勾选与系统日历里的日程保持一致。
 *    顺带仍写入 agenda_info/need_alarm，兼容其它认这套语义的 ROM。
 * 3. 时间秒/毫秒必须归零，否则部分 ROM 到点不弹。
 */
public class SystemCalendarUtil {

    private static final String TAG_PREFIX = "[日历闹钟] ";
    /** 华为/鸿蒙日历 Events 表私有列：重要提醒开关（1=重要提醒，0=普通） */
    private static final String HUAWEI_ALERT_TYPE = "hwext_alert_type";

    /** 是否已有写日历权限 */
    public static boolean hasWritePermission(Context c) {
        return PackageManager.PERMISSION_GRANTED ==
                c.checkSelfPermission(android.Manifest.permission.WRITE_CALENDAR);
    }

    /** 是否已有读日历权限 */
    public static boolean hasReadPermission(Context c) {
        return PackageManager.PERMISSION_GRANTED ==
                c.checkSelfPermission(android.Manifest.permission.READ_CALENDAR);
    }

    /**
     * 找一个可写的日历 ID：优先本地日历（local@local），否则取第一个可写日历。
     * 返回 -1 表示没有可写日历（用户系统里没有任何可写账户）。
     */
    public static int findWritableCalendarId(Context c) {
        ContentResolver cr = c.getContentResolver();
        String[] proj = {
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                CalendarContract.Calendars.ACCOUNT_TYPE
        };
        // OWNER = 700，可写
        String sel = CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + " >= ?";
        String[] args = {String.valueOf(CalendarContract.Calendars.CAL_ACCESS_OWNER)};
        int fallback = -1;
        try (Cursor cur = cr.query(CalendarContract.Calendars.CONTENT_URI, proj, sel, args, null)) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    int id = cur.getInt(0);
                    String type = cur.getString(2);
                    if (type != null && type.equalsIgnoreCase("local")) return id; // 优先本地日历
                    if (fallback < 0) fallback = id;
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    /**
     * 把一条提醒写入系统日历，返回写入的事件 ID 列表（逗号分隔字符串）。
     * 若失败返回空串。调用方应把返回值存入 Alarm.calEventIds 以便后续删除。
     */
    public static String writeAlarm(Context c, AlarmStore.Alarm a) {
        if (!hasWritePermission(c) || a == null) return "";
        int calId = findWritableCalendarId(c);
        if (calId < 0) return "";

        ContentResolver cr = c.getContentResolver();
        List<Long> ids = new ArrayList<>();
        String tz = TimeZone.getDefault().getID();
        String title = a.title == null ? "提醒" : a.title;
        // 这条日历所属账户：写 ExtendedProperties 时必须声明「我是同步适配器 + 哪个账户」，
        // 否则 AOSP/鸿蒙的 CalendarProvider 直接拒绝（Only sync adapters may write...）。
        String[] acc = calendarAccount(cr, calId);

        // 贪睡次数：0=从不，只写 1 个事件；1~5 = 再响 N 次，共 N+1 个事件
        int times = Math.max(0, Math.min(5, a.snoozeTimes));
        // ★ 多时间提醒：每个时间各写一条事件（月重复各自带 RRULE）
        java.util.List<Long> timesList = a.triggerAtList.isEmpty()
                ? java.util.Collections.singletonList(a.triggerAt) : a.triggerAtList;
        String desc = (a.note == null ? "" : a.note)
                + "\n（来自「日历闹钟」"
                + (a.monthly ? "，每月重复：之后的每个月这天都会提醒"
                             : (times > 0 ? "，到点未处理会每隔 " + a.snoozeMin + " 分钟再提醒，共 " + times + " 次"
                                          : "，仅到点提醒一次"))
                + "）";

        long nowMs = System.currentTimeMillis();
        for (int ri = 0; ri < timesList.size(); ri++) {
            long base = (timesList.get(ri) / 60000L) * 60000L;
            // v1.19：过去的日期不写系统日历（否则系统日历会把它当成到点事件立即提醒，
            //   且与「已过期未提醒」状态不符）。非月循环直接跳过；月循环若起始日已过，
            //   日历的 RRULE 仍会从下个月开始提醒，属于用户勾选「每月循环」的预期，保留。
            if (base < nowMs && !a.monthly) continue;
            // 每月重复的 RRULE：按该时间的「日」每月重复
            String rrule = null;
            if (a.monthly) {
                java.util.Calendar dc = java.util.Calendar.getInstance();
                dc.setTimeInMillis(base);
                rrule = "FREQ=MONTHLY;BYMONTHDAY=" + dc.get(java.util.Calendar.DAY_OF_MONTH);
            }
            int total = a.monthly ? 1 : 1 + times;
            for (int i = 0; i < total; i++) {
                long start = base + (long) i * a.snoozeMin * 60000L;
                long end = start + 30 * 60000L;   // 日程时长：开始时间往后 30 分钟（单次与每月循环通用）
                ContentValues ev = new ContentValues();
                ev.put(CalendarContract.Events.CALENDAR_ID, calId);
                ev.put(CalendarContract.Events.TITLE, TAG_PREFIX + title + (ri > 0 ? "（时间" + (ri + 1) + "）" : "") + (i > 0 ? "（再响" + i + "）" : ""));
            ev.put(CalendarContract.Events.DESCRIPTION, desc);
            ev.put(CalendarContract.Events.DTSTART, start);
            ev.put(CalendarContract.Events.DTEND, end);
            ev.put(CalendarContract.Events.EVENT_TIMEZONE, tz);
            ev.put(CalendarContract.Events.ALL_DAY, 0);
            ev.put(CalendarContract.Events.HAS_ALARM, 1);
            // ★ 华为/鸿蒙「重要提醒」真正的存储位置（真机 2026-12-12 实测反推）：
            //   Events 表私有列 hwext_alert_type，1=重要提醒，0=普通提醒。
            //   （important_event_type 是「重要日」星标，不是重要提醒，别写错。）
            //   非华为 ROM 没有这一列，insert 会抛未知列异常 → 去掉该列重试。
            ev.put(HUAWEI_ALERT_TYPE, a.important ? 1 : 0);
            if (rrule != null) {
                // ★ 每月重复：RRULE 让日历 App 自己按月展开，每个月都提醒
                ev.put(CalendarContract.Events.RRULE, rrule);
            }
            try {
                Uri uri = cr.insert(CalendarContract.Events.CONTENT_URI, ev);
                if (uri == null) continue;
                long eventId = Long.parseLong(uri.getLastPathSegment());

                // ★ 写入「重要提醒」标记（华为/鸿蒙日历）：
                //   ExtendedProperties 里 NAME="agenda_info"、VALUE={"need_alarm":true}
                //   由这条提醒的 important 开关决定：勾上 → true（静音/免打扰也响），
                //   取消勾选 → false（普通提醒）。每次更新都是删旧写新，所以状态必然同步。
                insertImportantFlag(cr, eventId, a.important, acc);

                // ★ 写入到点提醒（准时）：minutes=0 即「准时」。
                //   方法必须用 METHOD_ALERT(1)：设备只处理 METHOD_DEFAULT(0) 和
                //   METHOD_ALERT(1)，METHOD_ALARM(4) 只是存储、到点不响（v2.6 的错因）。
                boolean remOk = insertReminder(cr, eventId, 0, CalendarContract.Reminders.METHOD_ALERT);
                if (!remOk) {
                    // 兜底：换 METHOD_DEFAULT(0) 再试
                    remOk = insertReminder(cr, eventId, 0, CalendarContract.Reminders.METHOD_DEFAULT);
                }
                if (!remOk) {
                    // 最终兜底：用原始 URI 字符串插入（部分 ROM 的 authority 不同）
                    remOk = insertReminderRaw(cr, eventId);
                }

                ids.add(eventId);
            } catch (Exception e) {
                // 非华为 ROM：没有 hwext_alert_type 这一列 → 去掉后原样重写一次
                if (ev.containsKey(HUAWEI_ALERT_TYPE)) {
                    ev.remove(HUAWEI_ALERT_TYPE);
                    try {
                        Uri uri = cr.insert(CalendarContract.Events.CONTENT_URI, ev);
                        if (uri != null) ids.add(Long.parseLong(uri.getLastPathSegment()));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        }   // ← 外层 for ri（多时间）结束

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(ids.get(i));
        }
        return sb.toString();
    }

    /** 用标准 API 插入提醒，返回是否成功 */
    private static boolean insertReminder(ContentResolver cr, long eventId, int minutes, int method) {
        try {
            ContentValues rem = new ContentValues();
            rem.put(CalendarContract.Reminders.EVENT_ID, eventId);
            rem.put(CalendarContract.Reminders.MINUTES, minutes);
            rem.put(CalendarContract.Reminders.METHOD, method);
            Uri result = cr.insert(CalendarContract.Reminders.CONTENT_URI, rem);
            return result != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 写入「重要提醒」开关（华为/鸿蒙日历）。
     * ExtendedProperties 里 NAME="agenda_info"、VALUE={"need_alarm":true|false}。
     * true = 日程在华为日历里是「重要提醒」，静音/免打扰时仍会响；
     * false = 普通提醒（等价于界面上把「重要提醒」开关关掉）。
     *
     * ★ 关键：extendedproperties 表只允许「同步适配器」写。普通 URI 插入会抛
     *   IllegalArgumentException（Only sync adapters may write...），以前被 catch
     *   静默吞掉，真机上表现为日程的「重要提醒」永远不跟着变。
     *   正确做法：URI 带 caller_is_syncadapter=true，并声明所属账户。
     */
    private static void insertImportantFlag(ContentResolver cr, long eventId, boolean important, String[] acc) {
        String value = important ? "{\"need_alarm\":true}" : "{\"need_alarm\":false}";

        // ① 同步适配器身份写入（AOSP / 鸿蒙标准 CalendarProvider 都认这个）
        try {
            Uri uri = CalendarContract.ExtendedProperties.CONTENT_URI.buildUpon()
                    .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                    .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, acc == null ? "" : acc[0])
                    .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, acc == null ? "" : acc[1])
                    .build();
            ContentValues ext = new ContentValues();
            ext.put(CalendarContract.ExtendedProperties.EVENT_ID, eventId);
            ext.put(CalendarContract.ExtendedProperties.NAME, "agenda_info");
            ext.put(CalendarContract.ExtendedProperties.VALUE, value);
            if (cr.insert(uri, ext) != null) return;
        } catch (Exception ignored) {
            // 落到下面的兜底
        }

        // ② 兜底：部分 ROM（含某些华为版本）对普通应用放行，用不带参数的 URI 再试
        try {
            ContentValues ext = new ContentValues();
            ext.put(CalendarContract.ExtendedProperties.EVENT_ID, eventId);
            ext.put(CalendarContract.ExtendedProperties.NAME, "agenda_info");
            ext.put(CalendarContract.ExtendedProperties.VALUE, value);
            cr.insert(CalendarContract.ExtendedProperties.CONTENT_URI, ext);
        } catch (Exception ignored) {
            // 两种都不支持时只能放弃，不影响日程与到点提醒
        }
    }

    /** 查日历所属账户，返回 {account_name, account_type}；查不到返回两个空串 */
    private static String[] calendarAccount(ContentResolver cr, int calId) {
        String[] proj = {
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.ACCOUNT_TYPE
        };
        try (Cursor cur = cr.query(CalendarContract.Calendars.CONTENT_URI, proj,
                CalendarContract.Calendars._ID + "=?", new String[]{String.valueOf(calId)}, null)) {
            if (cur != null && cur.moveToFirst()) {
                String n = cur.getString(0);
                String t = cur.getString(1);
                return new String[]{n == null ? "" : n, t == null ? "" : t};
            }
        } catch (Exception ignored) {
        }
        return new String[]{"", ""};
    }

    /** 兜底：用原始 URI 字符串插入（部分 ROM 的 authority 不同） */
    private static boolean insertReminderRaw(ContentResolver cr, long eventId) {
        try {
            ContentValues rem = new ContentValues();
            rem.put("event_id", eventId);
            rem.put("minutes", 0);
            rem.put("method", CalendarContract.Reminders.METHOD_ALERT); // 1：设备真正处理的方法
            Uri uri = Uri.parse("content://com.android.calendar/reminders");
            Uri result = cr.insert(uri, rem);
            if (result != null) return true;
            // 再试旧版 authority
            uri = Uri.parse("content://calendar/reminders");
            result = cr.insert(uri, rem);
            return result != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** 按 eventId 列表删除系统日历事件（同时会删掉其提醒） */
    public static void deleteEvents(Context c, String idsCsv) {
        if (!hasWritePermission(c) || idsCsv == null || idsCsv.isEmpty()) return;
        ContentResolver cr = c.getContentResolver();
        for (String s : idsCsv.split(",")) {
            try {
                long id = Long.parseLong(s.trim());
                Uri uri = CalendarContract.Events.CONTENT_URI.buildUpon()
                        .appendPath(String.valueOf(id)).build();
                cr.delete(uri, null, null);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 兜底删除：当 calEventIds 丢失（老数据/未授权时创建）时，
     * 按标题前缀 [日历闹钟] + 事项名匹配删除，确保删提醒时日历日程一定被清掉。
     */
    public static void deleteEventsByTitle(Context c, String title) {
        if (!hasWritePermission(c) || title == null) return;
        ContentResolver cr = c.getContentResolver();
        String[] proj = {CalendarContract.Events._ID};
        String sel = CalendarContract.Events.TITLE + " LIKE ?";
        String[] args = {TAG_PREFIX + title + "%"};
        try (Cursor cur = cr.query(CalendarContract.Events.CONTENT_URI, proj, sel, args, null)) {
            if (cur != null) {
                List<Long> ids = new ArrayList<>();
                while (cur.moveToNext()) ids.add(cur.getLong(0));
                for (long id : ids) {
                    try {
                        cr.delete(CalendarContract.Events.CONTENT_URI.buildUpon()
                                .appendPath(String.valueOf(id)).build(), null, null);
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** 删除一条提醒对应的全部系统日历事件（ID 优先，标题兜底，双保险） */
    public static void deleteForAlarm(Context c, AlarmStore.Alarm a) {
        if (a == null) return;
        deleteEvents(c, a.calEventIds);
        deleteEventsByTitle(c, a.title);
    }

    /**
     * 更新一条提醒在系统日历中的事件：先删旧再写新，返回新的 eventId 列表。
     */
    public static String updateAlarm(Context c, AlarmStore.Alarm a, String oldIdsCsv) {
        deleteEvents(c, oldIdsCsv);
        deleteEventsByTitle(c, a.title);
        return writeAlarm(c, a);
    }

    /**
     * 重新把所有未完成的提醒同步到系统日历（供"一键修复/首次授权后"使用）。
     * 会先清空本 APP 之前写入的事件，避免重复。
     */
    public static int resyncAll(Context c) {
        if (!hasWritePermission(c)) return -1;
        List<AlarmStore.Alarm> list = AlarmStore.active(c);
        int ok = 0;
        for (AlarmStore.Alarm a : list) {
            String ids = updateAlarm(c, a, a.calEventIds);
            a.calEventIds = ids;
            AlarmStore.save(c, a);
            if (!ids.isEmpty()) ok++;
        }
        return ok;
    }
}
