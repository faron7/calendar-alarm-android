package com.bellcalendar.alarm.ai;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.ui.MainActivity;
import com.bellcalendar.alarm.spi.UpdateBridges;

/**
 * 开机自动检查更新（仅接口版）：系统每次启动查一次 GitHub，
 * 发现新版本就发一条通知；点通知回到主界面并直接弹出更新对话框
 * （走 {@link com.bellcalendar.alarm.spi.UpdateBridge#check} 的完整下载安装流程）。
 *
 * <p>每个开机周期最多查一次（节流在 AiUpdateBridge.checkOnBoot 里用
 * elapsedRealtime 归零天然区分重启）；连不上 GitHub 时静默失败，不打扰用户。</p>
 *
 * <p>Android 13+ 发通知需要 POST_NOTIFICATIONS 运行时权限：没授权时系统直接丢弃
 * 通知（不崩溃），用户打开应用时主界面会申请该权限，之后的开机检查即可送达。</p>
 */
public class BootUpdateReceiver extends BroadcastReceiver {

    private static final String CHANNEL_ID = "update_notify";
    private static final int NOTIF_ID = 2001;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }
        String ver = UpdateBridges.checkOnBoot();
        if (ver == null) return;   // 无新版 / 连不上 / 本次开机已查过

        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (android.os.Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "版本更新", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("发现新版本时提醒更新");
            nm.createNotificationChannel(ch);
        }

        Intent open = new Intent(context, MainActivity.class);
        open.putExtra(MainActivity.EXTRA_SHOW_UPDATE, true);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("发现新版本 v" + ver)
                .setContentText("「日历闹钟」有新版本，点击查看并更新")
                .setAutoCancel(true)
                .setSilent(true)          // 开机时只静默亮通知，不响铃
                .setContentIntent(pi);
        nm.notify(NOTIF_ID, b.build());
    }
}
