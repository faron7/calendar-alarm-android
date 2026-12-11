package com.bellcalendar.alarm.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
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
 * 遮罩盖在整个界面的最上层（直接挂在 android.R.id.content 上，不改各页面布局），
 * 自身吃掉所有触摸事件，所以锁定时手机端点不到任何按钮 → 不会与 AI 抢同一份数据。
 * 标准版（BuildConfig.API_EDITION=false）不加载任何东西，attach 返回空壳。
 */
public class ApiLockOverlay implements ApiLock.Listener {

    private static final long TICK_MS = 1000L;

    private final Activity host;
    private final ViewGroup root;        // 遮罩实际挂载的父容器（窗口最上层的 DecorView）
    private final View overlay;          // null = 标准版空壳
    private final TextView tvAction;
    private final TextView tvTime;
    private final TextView tvHint;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ObjectAnimator pulse;

    /** 倒计时刷新（只在遮罩可见时跑） */
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (overlay == null || overlay.getVisibility() != View.VISIBLE) return;
            updateTexts();
            ui.postDelayed(this, TICK_MS);
        }
    };

    private ApiLockOverlay(Activity host, ViewGroup root, View overlay) {
        this.host = host;
        this.root = root;
        this.overlay = overlay;
        this.tvAction = overlay == null ? null : overlay.findViewById(R.id.tvLockAction);
        this.tvTime = overlay == null ? null : overlay.findViewById(R.id.tvLockTime);
        this.tvHint = overlay == null ? null : overlay.findViewById(R.id.tvLockHint);
    }

    /**
     * 把遮罩挂到当前界面的最上层。
     *
     * 挂载点是窗口的 DecorView（不是 android.R.id.content）：
     * content 里可能还有 CoordinatorLayout / FAB / 弹窗锚点等子层级，某些机型/主题下
     * 遮罩会被压在下面或尺寸算不对；DecorView 是整个窗口的根，挂这里必定盖住所有控件和标题栏。
     *
     * 标准版返回空壳（后续调用都是空操作）。必须在 setContentView 之后调用。
     */
    public static ApiLockOverlay attach(Activity host) {
        if (!BuildConfig.API_EDITION) return new ApiLockOverlay(host, null, null);

        ViewGroup decor = (ViewGroup) host.getWindow().getDecorView();
        if (decor == null) return new ApiLockOverlay(host, null, null);

        View v = LayoutInflater.from(host).inflate(R.layout.overlay_api_lock, decor, false);
        decor.addView(v, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        v.setVisibility(View.GONE);

        ApiLockOverlay o = new ApiLockOverlay(host, decor, v);
        Button btn = v.findViewById(R.id.btnApiUnlock);
        btn.setOnClickListener(b -> o.confirmStop());
        ApiLock.addListener(o);
        o.apply(ApiLock.isLocked());
        return o;
    }

    /** 界面销毁时务必调用，避免监听器持有已销毁的 Activity */
    public void detach() {
        ApiLock.removeListener(this);
        ui.removeCallbacks(ticker);
        stopPulse();
        if (overlay != null && overlay.getParent() instanceof ViewGroup) {
            ((ViewGroup) overlay.getParent()).removeView(overlay);
        }
    }

    @Override
    public void onApiLockChanged(boolean locked) {
        apply(locked);
    }

    // ==================== 状态切换 ====================

    private void apply(boolean locked) {
        if (overlay == null) return;
        ui.removeCallbacks(ticker);
        if (!locked) {
            overlay.setVisibility(View.GONE);
            stopPulse();
            return;
        }
        // 万一期间被系统回收过父容器（例如窗口重建），重新挂回窗口根，保证一定盖在最上层
        ensureAttached();
        updateTexts();
        overlay.bringToFront();
        overlay.setVisibility(View.VISIBLE);
        overlay.requestFocus();
        // 先让布局走完一帧再刷新文案，避免刚显示时拿到的是旧尺寸/旧文字
        overlay.post(this::updateTexts);
        startPulse();
        ui.postDelayed(ticker, TICK_MS);
    }

    /** 遮罩被从窗口上摘掉时重新挂回去（幂等） */
    private void ensureAttached() {
        if (overlay == null || root == null) return;
        if (overlay.getParent() == root) return;
        if (overlay.getParent() instanceof ViewGroup) {
            ((ViewGroup) overlay.getParent()).removeView(overlay);
        }
        root.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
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
