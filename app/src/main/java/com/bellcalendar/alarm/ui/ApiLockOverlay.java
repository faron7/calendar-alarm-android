package com.bellcalendar.alarm.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.bellcalendar.alarm.BuildConfig;
import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.api.ApiLock;
import com.bellcalendar.alarm.api.ApiServer;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AI 接口操作期间的界面遮罩（接口版专用）。
 *
 * 用法（每个会被 AI 影响的界面都一样，两行）：
 * <pre>
 *   lockOverlay = ApiLockOverlay.attach(this);   // onCreate 里，setContentView 之后
 *   ...
 *   if (lockOverlay != null) lockOverlay.detach();   // onDestroy 里
 * </pre>
 *
 * ★ 实现方式：**独立的全屏 Dialog 窗口**，不是往 DecorView 里塞 View。
 *   曾经把遮罩 addView 到 DecorView（也试过 android.R.id.content）上：画面能盖住，
 *   但触摸事件照样穿到下面的列表（实测点遮罩空白处会把提醒点开），等于没锁住。
 *   换成 Dialog 窗口后，触摸由窗口自己消费，手机端才是真的点不动。
 *
 * 标准版（BuildConfig.API_EDITION=false）不创建任何东西，attach 返回空壳。
 */
public class ApiLockOverlay implements ApiLock.Listener {

    private static final long TICK_MS = 1000L;

    private final Activity host;
    private final Dialog dialog;         // null = 标准版空壳
    private final View overlay;
    private final TextView tvAction;
    private final TextView tvTime;
    private final TextView tvHint;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ObjectAnimator pulse;

    /** 倒计时刷新（只在遮罩可见时跑） */
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (overlay == null || dialog == null || !dialog.isShowing()) return;
            updateTexts();
            ui.postDelayed(this, TICK_MS);
        }
    };

    private ApiLockOverlay(Activity host, Dialog dialog, View overlay) {
        this.host = host;
        this.dialog = dialog;
        this.overlay = overlay;
        this.tvAction = overlay == null ? null : overlay.findViewById(R.id.tvLockAction);
        this.tvTime = overlay == null ? null : overlay.findViewById(R.id.tvLockTime);
        this.tvHint = overlay == null ? null : overlay.findViewById(R.id.tvLockHint);
    }

    /**
     * 把遮罩挂到当前界面上（全屏 Dialog）。标准版返回空壳。
     * 必须在 setContentView 之后调用；dialog 只在「锁定」时才真正 show。
     */
    public static ApiLockOverlay attach(Activity host) {
        if (!BuildConfig.API_EDITION) return new ApiLockOverlay(host, null, null);

        Dialog d = new Dialog(host, R.style.Theme_BellCalendar_ApiLock);
        View v = LayoutInflater.from(host).inflate(R.layout.overlay_api_lock, null);
        v.setVisibility(View.VISIBLE);   // 布局里的 gone 只是给旧方案用的，Dialog 中必须可见
        d.setContentView(v, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        d.setCancelable(false);              // 返回键 / 点外部都关不掉（会话还在跑）
        d.setCanceledOnTouchOutside(false);

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));  // 底色由布局自己画
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }

        ApiLockOverlay o = new ApiLockOverlay(host, d, v);
        Button btn = v.findViewById(R.id.btnApiUnlock);
        btn.setOnClickListener(b -> o.confirmStop());
        ApiLock.addListener(o);
        o.apply(ApiLock.isLocked());
        return o;
    }

    /** 界面销毁时务必调用，避免窗口泄漏和监听器持有已销毁的 Activity */
    public void detach() {
        ApiLock.removeListener(this);
        ui.removeCallbacks(ticker);
        stopPulse();
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onApiLockChanged(boolean locked) {
        apply(locked);
    }

    // ==================== 状态切换 ====================

    private void apply(boolean locked) {
        if (dialog == null) return;
        ui.removeCallbacks(ticker);

        if (!locked) {
            stopPulse();
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
            }
            return;
        }

        // 界面已经在销毁就别 show，否则会 WindowLeaked
        if (host.isFinishing() || (Build.VERSION.SDK_INT >= 17 && host.isDestroyed())) return;

        updateTexts();
        try {
            if (!dialog.isShowing()) dialog.show();
        } catch (Exception ignored) {
        }
        // 刚显示时布局还没量完，下一帧再刷一次文案
        overlay.post(this::updateTexts);
        startPulse();
        ui.postDelayed(ticker, TICK_MS);
    }

    private void updateTexts() {
        String act = ApiLock.lastAction();
        tvAction.setText(act == null || act.isEmpty() ? "AI 正在通过接口操作" : act);

        long at = ApiLock.lastActionAt();
        if (at > 0) {
            tvTime.setText(new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date(at))
                    + " · 最近一次接口请求");
        } else {
            tvTime.setText("等待 AI 下一次请求…");
        }

        long remain = ApiLock.idleRemainMs();
        if (remain <= 0) {
            tvHint.setText("正在恢复手机操作…");
        } else {
            tvHint.setText("AI 停止请求后 " + ((remain + 999) / 1000) + " 秒自动恢复手机操作；"
                    + "若现在就要用手机，点下面的按钮结束会话");
        }
    }

    // ==================== 徽章呼吸动画 ====================

    private void startPulse() {
        if (overlay == null || pulse != null) return;
        View badge = overlay.findViewById(R.id.tvLockBadge);
        if (badge == null) return;
        pulse = ObjectAnimator.ofFloat(badge, View.ALPHA, 1f, 0.4f);
        pulse.setDuration(900L);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.start();
    }

    private void stopPulse() {
        if (pulse != null) {
            try {
                pulse.cancel();
            } catch (Exception ignored) {
            }
            pulse = null;
        }
        if (overlay != null) {
            View badge = overlay.findViewById(R.id.tvLockBadge);
            if (badge != null) badge.setAlpha(1f);
        }
    }

    // ==================== 用户主动结束会话 ====================

    private void confirmStop() {
        new AlertDialog.Builder(host)
                .setTitle("结束 AI 会话？")
                .setMessage("接口服务会立刻停止、密钥作废，AI 手上还没做完的操作会失败。\n\n"
                        + "如果只是等 AI 一会儿，点「继续等待」即可，它会自己解锁。")
                .setPositiveButton("结束会话", (d, w) -> {
                    ApiServer.get(host).stopSession();   // stopSession 内部会通知解锁
                    ApiLock.forceUnlock();
                    Toast.makeText(host, "AI 会话已结束，手机可以正常操作了",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("继续等待", null)
                .show();
    }
}
