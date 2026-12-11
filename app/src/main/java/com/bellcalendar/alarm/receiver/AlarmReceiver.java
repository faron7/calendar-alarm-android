package com.bellcalendar.alarm.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.bellcalendar.alarm.service.RingService;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;

/**
 * 闹钟到点：启动前台响铃服务。
 * 同时接收主闹钟(ACTION_FIRE)和备闹钟(ACTION_BACKUP)，任一触发都响。
 */
public class AlarmReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.bellcalendar.FIRE";
    public static final String EXTRA_ID = "alarm_id";
    public static final String EXTRA_ROW = "alarm_row";   // 多时间提醒：第几行（0 起）

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!ACTION_FIRE.equals(action) && !AlarmScheduler.ACTION_BACKUP.equals(action)) return;

        long id = intent.getLongExtra(EXTRA_ID, -1);
        int rowIdx = intent.getIntExtra(EXTRA_ROW, 0);
        if (id < 0) return;

        AlarmStore.Alarm a = AlarmStore.get(context, id);
        if (a == null || !a.active || a.completed) {
            AlarmScheduler.cancel(context, id);
            return;
        }
        // 每月重复：这次响完就把「本次到点的时间」推到下个月同一天，再注册下一次的闹钟。
        // 无论用户点「知道了」还是贪睡，下个月的闹钟都已经在路上了。
        if (a.monthly && !a.triggerAtList.isEmpty() && rowIdx < a.triggerAtList.size()) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(a.triggerAtList.get(rowIdx));
            c.add(java.util.Calendar.MONTH, 1);
            a.triggerAtList.set(rowIdx, c.getTimeInMillis());
            // triggerAt 是兼容字段：同步成「下一条要到的时间」（本次推完可能不是最早的那个）
            a.triggerAt = AlarmStore.nextTriggerAt(a, System.currentTimeMillis());
            AlarmStore.save(context, a);
            AlarmScheduler.schedule(context, a);
        }
        // 已在这个提醒响铃中，忽略重复触发（主备闹钟可能先后到）
        if (RingService.isRinging() && RingService.currentId() == id) return;

        Intent svc = new Intent(context, RingService.class);
        svc.putExtra(RingService.EXTRA_ID, id);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(svc);
        } else {
            context.startService(svc);
        }
    }
}
