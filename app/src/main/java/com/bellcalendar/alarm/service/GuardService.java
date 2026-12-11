package com.bellcalendar.alarm.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.ui.MainActivity;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.IconUpdater;

import java.util.List;

/**
 * 常驻守护服务（国产ROM/鸿蒙保活关键）：
 * 1. 前台服务提高进程优先级，避免被系统冻结/杀掉
 * 2. START_STICKY：被杀后系统自动拉起
 * 3. 周期性（5分钟）重注册所有未完成闹钟，防止系统清理闹钟意图
 * 4. 监听到时间/时区变化、用户解锁时也重注册
 *
 * 通知用 IMPORTANCE_MIN 静默显示，不打扰用户。
 */
public class GuardService extends Service {

    private static final String CHANNEL = "guard_channel";
    private static final int NOTIFY_ID = 1001;
    private static final long REARM_INTERVAL = 5 * 60 * 1000L; // 5分钟

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable rearmTask = new Runnable() {
        @Override
        public void run() {
            rearmAll();
            handler.postDelayed(this, REARM_INTERVAL);
        }
    };

    /** 跨天/时间变化时刷新桌面图标日期（运行时注册，TIME_TICK 类广播 manifest 收不到） */
    private final BroadcastReceiver dateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            IconUpdater.update(c);
            rearmAll();
        }
    };

    public static void start(Context c) {
        Intent i = new Intent(c, GuardService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            c.startForegroundService(i);
        } else {
            c.startService(i);
        }
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTIFY_ID, buildNotification());
        // 跨天/手动改时间时自动刷新桌面图标日期 + 重挂闹钟
        registerReceiver(dateReceiver, new IntentFilter(Intent.ACTION_DATE_CHANGED));
        registerReceiver(dateReceiver, new IntentFilter(Intent.ACTION_TIME_CHANGED));
        IconUpdater.update(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        rearmAll();
        handler.removeCallbacks(rearmTask);
        handler.postDelayed(rearmTask, REARM_INTERVAL);
        // 被杀后自动重启；START_STICKY_COMPATIBILITY 兜底
        return START_STICKY;
    }

    /** 重新注册所有未来时间点的闹钟（系统可能清理过，这里补回来） */
    private void rearmAll() {
        try {
            List<AlarmStore.Alarm> list = AlarmStore.active(this);
            long now = System.currentTimeMillis();
            for (AlarmStore.Alarm a : list) {
                // 未来的闹钟全部重挂（幂等，覆盖式注册）
                if (a.triggerAt > now) {
                    AlarmScheduler.schedule(this, a);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private Notification buildNotification() {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle("日历闹钟 · 守护中")
                .setContentText("保持后台运行，确保闹钟准时响起")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "后台守护", NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("保持闹钟准时，可隐藏此通知");
            nm.createNotificationChannel(ch);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(rearmTask);
        try { unregisterReceiver(dateReceiver); } catch (Exception ignored) {}
        super.onDestroy();
        // 意外被杀时尝试重启（系统允许的情况下）
        if (Build.VERSION.SDK_INT >= 26) {
            try { startForegroundService(new Intent(this, GuardService.class)); }
            catch (Exception ignored) {}
        }
    }
}
