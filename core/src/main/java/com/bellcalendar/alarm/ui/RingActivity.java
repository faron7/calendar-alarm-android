package com.bellcalendar.alarm.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.service.RingService;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.DndUtil;
import com.bellcalendar.alarm.util.SystemCalendarUtil;

import java.text.SimpleDateFormat;
import java.util.Locale;

/**
 * 响铃页：锁屏可见、屏幕常亮。
 * - 知道了：直接标记完成并停止服务
 * - 稍后再提醒：贪睡 N 分钟后再次触发
 */
public class RingActivity extends Activity {

    public static final String EXTRA_ID = "alarm_id";
    public static final String EXTRA_AT = "alarm_at";   // 本次到点的时间戳（多时间提醒定位用）

    private AlarmStore.Alarm alarm;
    private TextView tvTitle, tvNote, tvElapsed, tvDnd;
    private Button btnDismiss, btnSnooze;
    private final Handler h = new Handler(Looper.getMainLooper());
    private long firedAt;
    private long firedTime;   // 本次到点的时间戳（多时间提醒定位用）
    private boolean dismissed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        // ★ 锁屏也能弹出显示、点亮屏幕、常亮 —— 全屏响铃的关键
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        Window win = getWindow();
        win.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | android.view.WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | android.view.WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON);

        setContentView(R.layout.activity_ring);

        long id = getIntent().getLongExtra(EXTRA_ID, -1);
        if (id < 0) { finish(); return; }
        alarm = AlarmStore.get(this, id);
        if (alarm == null) { finish(); return; }

        firedAt = System.currentTimeMillis();
        // 本次到点的时间（多时间提醒用它定位要移除的那一行；响铃页计时仍从当前时刻起算）
        firedTime = getIntent().getLongExtra(EXTRA_AT, firedAt);
        if (RingService.isRinging() && RingService.currentId() == id) {
            // 以后台方式拉起时，尽量对齐服务端触发时间
        }

        tvTitle = findViewById(R.id.tvTitle);
        tvNote = findViewById(R.id.tvNote);
        tvElapsed = findViewById(R.id.tvElapsed);
        tvDnd = findViewById(R.id.tvDnd);
        btnDismiss = findViewById(R.id.btnDismiss);
        btnSnooze = findViewById(R.id.btnSnooze);

        tvTitle.setText(alarm.title);
        tvNote.setText(alarm.note == null || alarm.note.isEmpty()
                ? getString(R.string.ring_note_default) : alarm.note);
        SimpleDateFormat df = new SimpleDateFormat("HH:mm", Locale.CHINA);
        // 显示「本次响的时间」而不是 triggerAt：多时间提醒里 triggerAt 只是兼容字段，
        // 补响时它可能指向别的日期，写出来会误导（08:00 的铃显示 20:00）。
        tvNote.append("（" + df.format(firedTime > 0 ? firedTime : alarm.triggerAt) + "）");

        if (DndUtil.isDndNow(this)) {
            tvDnd.setVisibility(View.VISIBLE);
        }

        h.postDelayed(tick, 1000);
        btnDismiss.setOnClickListener(v -> onDismiss());
        btnSnooze.setOnClickListener(v -> showSnoozeDialog());
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (dismissed) return;
            long s = (System.currentTimeMillis() - firedAt) / 1000;
            int m = (int) (s / 60), sec = (int) (s % 60);
            tvElapsed.setText(String.format(Locale.CHINA, "已响 %d 分 %d 秒", m, sec));
            h.postDelayed(this, 1000);
        }
    };

    private void onDismiss() {
        dismissed = true;
        h.removeCallbacks(tick);
        // 多时间提醒：移除本次到点的时间；全部响完才标记完成
        boolean removed = alarm.triggerAtList.remove((Long) firedTime);
        if (!removed) {
            // 兜底：补响（过期提醒在启动时补弹）等路径可能没带 EXTRA_AT，
            // settledTime 落到了「当前时刻」，列表里根本没有这一项。
            // 这时移除「最近的已过时间」，否则这一条永远不 completed，每次开 APP 都会再弹。
            long now = System.currentTimeMillis();
            long pick = Long.MIN_VALUE;
            for (Long t : alarm.triggerAtList) {
                if (t != null && t <= now && t > pick) pick = t;
            }
            if (pick != Long.MIN_VALUE) alarm.triggerAtList.remove((Long) pick);
        }
        if (alarm.triggerAtList.isEmpty()) {
            alarm.triggerAt = 0;
            alarm.completed = true;
            AlarmStore.save(this, alarm);
            AlarmScheduler.cancel(this, alarm.id);
        } else {
            // triggerAt 是兼容字段：同步成「下一条要到的时间」（不一定是列表第一项）
            alarm.triggerAt = AlarmStore.nextTriggerAt(alarm, System.currentTimeMillis());
            AlarmStore.save(this, alarm);
        }
        stopService(new Intent(this, RingService.class));
        com.bellcalendar.alarm.widget.AlarmWidget.updateAll(this);
        finish();
    }

    private void showSnoozeDialog() {
        final int[] opts = {5, 10, 15, 30, 60};
        final String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) labels[i] = opts[i] + " 分钟后再响";
        new AlertDialog.Builder(this)
                .setTitle("稍后再提醒")
                .setItems(labels, (d, which) -> snoozeAndFinish(opts[which]))
                .show();
    }

    /** 贪睡：保存一条未来时间的新记录（不能覆盖！），并同步写系统日历，APP 被杀也照响 */
    private void snoozeAndFinish(int min) {
        dismissed = true;
        h.removeCallbacks(tick);
        AlarmStore.Alarm copy = new AlarmStore.Alarm(alarm.id, alarm.title,
                System.currentTimeMillis() + min * 60000L, alarm.note,
                min, alarm.snoozeTimes, alarm.ringUri, alarm.vibrate, alarm.active);
        copy.completed = false;
        copy.important = alarm.important;   // 贪睡副本沿用原提醒的「重要提醒」开关
        if (alarm.monthly) {
            // ★ 每月重复的贪睡必须另建新记录：save() 按 id 覆盖，
            //   若沿用原 id 会把「下个月的月闹钟」覆盖成今天的一次性副本，下个月就哑了。
            copy.id = 0;  // save() 会分配一个新的唯一 ID
        }
        AlarmStore.save(this, copy);
        AlarmScheduler.schedule(this, copy);
        // ★ 系统日历也写一条贪睡后的提醒：否则 APP 一旦被杀，贪睡就哑了
        if (SystemCalendarUtil.hasWritePermission(this)) {
            copy.calEventIds = SystemCalendarUtil.writeAlarm(this, copy);
            AlarmStore.save(this, copy);
        }
        stopService(new Intent(this, RingService.class));
        com.bellcalendar.alarm.widget.AlarmWidget.updateAll(this);
        finish();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(tick);
        super.onDestroy();
    }
}
