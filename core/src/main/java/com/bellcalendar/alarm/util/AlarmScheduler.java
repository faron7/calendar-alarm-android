package com.bellcalendar.alarm.util;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import com.bellcalendar.alarm.receiver.AlarmReceiver;

/**
 * 闹钟调度：双保险注册
 * - 主闹钟 setAlarmClock：系统级闹钟，不受 Doze 限制，状态栏显示闹钟图标
 * - 备闹钟 setExactAndAllowWhileIdle：国产ROM/鸿蒙下主闹钟可能被冻结时的兜底
 * 两个意图 requestCode 不同、action 不同，互不覆盖；到点任一触发即可响铃。
 */
public class AlarmScheduler {

    public static final String ACTION_BACKUP = "com.bellcalendar.FIRE_BACKUP";

    public static boolean canExact(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        }
        return true;
    }

    public static void openExactSettings(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(android.net.Uri.parse("package:" + c.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        }
    }

    private static PendingIntent receiverIntent(Context c, long alarmId, String action, int rowIdx) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(action);
        i.putExtra(AlarmReceiver.EXTRA_ID, alarmId);
        i.putExtra(AlarmReceiver.EXTRA_ROW, rowIdx);
        // ★ 主闹钟和备闹钟必须用不同 requestCode，否则 PendingIntent 会互相覆盖
        // 区间：主 0~999999，备 1000000~1999999，show 2000000~2999999；多时间行加偏移
        int base = (int) (alarmId % 1000000) + rowIdx * 100000;
        int reqCode = AlarmReceiver.ACTION_FIRE.equals(action) ? base : base + 1000000;
        return PendingIntent.getBroadcast(c, reqCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static PendingIntent receiverIntent(Context c, long alarmId) {
        return receiverIntent(c, alarmId, AlarmReceiver.ACTION_FIRE, 0);
    }

    /** 注册一个提醒的闹钟（主 + 备双保险）；多时间提醒每个时间各注册一次 */
    public static void schedule(Context c, AlarmStore.Alarm a) {
        if (!a.active || a.completed) return;
        if (!canExact(c)) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        // ★ 过去的日期不注册闹钟（v1.19 起）：用户确认后按原日期保存，状态显示「已过期未提醒」。
        //   把过去的时间交给 AlarmManager，它会「立刻响」——这既是「添加完过期日程马上响」，
        //   也是「9:20 闹钟在 21:11 重启后马上响」的成因。这里只跳过注册，不改数据、不顺延日期。
        long now = System.currentTimeMillis();
        if (a.triggerAtList.isEmpty()) a.triggerAtList.add(a.triggerAt);

        // 多时间提醒：每个未来的时间各注册一次（requestCode 加偏移避免互相覆盖）
        java.util.List<Long> times = a.triggerAtList;
        for (int i = 0; i < times.size(); i++) {
            long at = times.get(i);
            if (at <= 0 || at < now) continue;   // 过去/非法时间：不响铃，由列表显示「已过期未提醒」
            // ---- 主闹钟：setAlarmClock ----
            PendingIntent main = receiverIntent(c, a.id, AlarmReceiver.ACTION_FIRE, i);
            Intent show = new Intent(c, com.bellcalendar.alarm.ui.RingActivity.class);
            show.putExtra(com.bellcalendar.alarm.ui.RingActivity.EXTRA_ID, a.id);
            show.putExtra(com.bellcalendar.alarm.ui.RingActivity.EXTRA_AT, at);
            show.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int showCode = (int) (a.id % 1000000) + 2000000 + i * 100000; // 独立区间 + 时间行偏移
            PendingIntent showPi = PendingIntent.getActivity(c, showCode, show,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showPi), main);

            // ---- 备闹钟：setExactAndAllowWhileIdle ----
            PendingIntent backup = receiverIntent(c, a.id, ACTION_BACKUP, i);
            if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, backup);
            }
        }
    }

    public static void cancel(Context c, long alarmId) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int i = 0; i < 5; i++) {
            am.cancel(receiverIntent(c, alarmId, AlarmReceiver.ACTION_FIRE, i));
            am.cancel(receiverIntent(c, alarmId, ACTION_BACKUP, i));
        }
    }

    /** 贪睡：N 分钟后再次触发 */
    public static void snooze(Context c, AlarmStore.Alarm a, long baseTimeMs) {
        long at = baseTimeMs + a.snoozeMin * 60000L;
        AlarmStore.Alarm copy = new AlarmStore.Alarm(a.id, a.title, at, a.note, a.snoozeMin,
                a.snoozeTimes, a.ringUri, a.vibrate, a.active);
        copy.completed = false;
        copy.important = a.important;   // 贪睡副本沿用原提醒的「重要提醒」开关
        AlarmStore.save(c, copy);
        schedule(c, copy);
    }
}
