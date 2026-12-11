package com.bellcalendar.alarm.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.bellcalendar.alarm.service.GuardService;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;

import java.util.List;

/**
 * 开机/更新/时间变化后：重注册所有未完成的闹钟，并拉起守护服务。
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        // 开机/应用更新后拉起常驻守护服务
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            try { GuardService.start(context); } catch (Exception ignored) {}
        }

        // 重注册所有闹钟
        List<AlarmStore.Alarm> list = AlarmStore.active(context);
        for (AlarmStore.Alarm a : list) {
            AlarmScheduler.schedule(context, a);
        }
    }
}
