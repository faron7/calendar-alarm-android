package com.bellcalendar.alarm.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.ui.RingActivity;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.DndUtil;

import java.io.IOException;

/**
 * 响铃前台服务：
 * 1. startForeground 后立刻拉起全屏响铃页（前台服务可启动 Activity，绕过后台限制）
 * 2. 循环播放铃声 + 振动，直到用户点掉/贪睡
 * 3. 通知带 fullScreenIntent（锁屏也能弹出）
 * 4. 持有 WakeLock 保证 CPU 不睡
 */
public class RingService extends Service {

    public static final String EXTRA_ID = "alarm_id";

    private static volatile long sCurrentId = -1;

    public static boolean isRinging() { return sCurrentId >= 0; }
    public static long currentId() { return sCurrentId; }

    private MediaPlayer player;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long firedAt;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bellcalendar:ring");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        long id = intent.getLongExtra(EXTRA_ID, -1);
        if (id < 0) { stopSelf(); return START_NOT_STICKY; }

        AlarmStore.Alarm a = AlarmStore.get(this, id);
        if (a == null || !a.active || a.completed) { stopSelf(); return START_NOT_STICKY; }

        sCurrentId = id;
        firedAt = System.currentTimeMillis();
        createChannel();
        startForeground((int) (id % Integer.MAX_VALUE) + 200000, buildNotification(a));

        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(15 * 60 * 1000L);

        // ★ 关键：前台服务已就绪，此时 post 一个 Activity 启动，能绕过后台启动限制
        handler.post(() -> openRingScreen(a));

        play(a);
        return START_STICKY;
    }

    /** 拉起全屏响铃页（前台服务启动 Activity 是允许的） */
    private void openRingScreen(AlarmStore.Alarm a) {
        try {
            Intent ring = new Intent(this, RingActivity.class);
            ring.putExtra(RingActivity.EXTRA_ID, a.id);
            ring.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(ring);
        } catch (Exception ignored) {
            // 万一被拦，还有通知的 fullScreenIntent 兜底
        }
    }

    private Notification buildNotification(AlarmStore.Alarm a) {
        Intent full = new Intent(this, RingActivity.class);
        full.putExtra(RingActivity.EXTRA_ID, a.id);
        full.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent fullPi = PendingIntent.getActivity(this, 9001, full, piFlags);

        // 通知本身点击也进响铃页
        PendingIntent tapPi = PendingIntent.getActivity(this, 9002, full, piFlags);

        return new NotificationCompat.Builder(this, "ring_channel")
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(a.title)
                .setContentText(a.note == null || a.note.isEmpty()
                        ? "到点提醒 · 不操作会反复响" : a.note)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setOngoing(true)
                .setAutoCancel(false)
                .setFullScreenIntent(fullPi, true)
                .setContentIntent(tapPi)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen(firedAt)
                .build();
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("ring_channel") == null) {
            NotificationChannel ch = new NotificationChannel("ring_channel",
                    "响铃中", NotificationManager.IMPORTANCE_MAX);
            ch.setDescription("提醒到点后的响铃通道（全屏弹出）");
            ch.setBypassDnd(true);
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
    }

    private void play(AlarmStore.Alarm a) {
        boolean dndOnly = DndUtil.isDndNow(this);
        if (!dndOnly) startRingtone(a);
        if (a.vibrate) startVibrate();
    }

    private void startRingtone(AlarmStore.Alarm a) {
        stopRingtone();
        Uri uri = (a.ringUri == null || a.ringUri.isEmpty())
                ? android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
                : Uri.parse(a.ringUri);
        player = new MediaPlayer();
        try {
            AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(uri, "r");
            if (afd != null) {
                player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
            } else {
                player.setDataSource(this, uri);
            }
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception e) {
            releasePlayer();
        }
    }

    private static final long[] PATTERN = {0, 800, 500, 800, 500, 800};

    private void startVibrate() {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(PATTERN, 0));
            } else {
                vibrator.vibrate(PATTERN, -1);
            }
        } catch (Exception ignored) {
        }
    }

    private void stopRingtone() {
        if (player != null) {
            try { if (player.isPlaying()) player.stop(); } catch (Exception ignored) {}
            releasePlayer();
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopRingtone();
        if (vibrator != null) vibrator.cancel();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        sCurrentId = -1;
        super.onDestroy();
    }
}
