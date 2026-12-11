package com.bellcalendar.alarm.spi;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 接口操作期间的「手机端锁定」状态机（接口版专用）。
 *
 * 目的：AI 通过接口改日程时，手机上不能再同时改同一份数据，否则两边互相覆盖。
 * 规则：
 *   · AI 每发来一次「通过全部校验」的接口请求 → 上锁（界面弹遮罩、屏蔽手机端操作）；
 *   · AI 停止请求满 {@link #IDLE_UNLOCK_MS} 秒（视为它做完了）→ 自动解锁；
 *   · 用户在遮罩上点「结束 AI 会话」→ 立即解锁（同时停掉接口服务）；
 *   · 接口服务被停止（含密钥连续错 8 次自动关闭）→ 立即解锁。
 *
 * 状态变更一律抛到主线程；界面可随时注册/注销监听器（Activity 销毁时务必注销）。
 */
public final class ApiLock {

    /** 界面监听：锁定状态或「最近操作」有变化时回调（主线程） */
    public interface Listener {
        void onApiLockChanged(boolean locked);
    }

    /** AI 静默多久算它做完了（毫秒） */
    public static final long IDLE_UNLOCK_MS = 60_000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile boolean locked = false;
    private static volatile boolean sessionActive = false;  // 接口会话是否开着（关了就一律不锁）
    private static volatile long lastRequestElapsed = 0L;   // SystemClock.elapsedRealtime()，用于算静默时长
    private static volatile String lastAction = "";         // 最近一次接口动作，如「AI 新建了「开会」」
    private static volatile long lastActionAt = 0L;         // 墙上时间，仅用于界面显示

    /** 静默计时：到时仍未收到新请求就解锁，否则按剩余时长重新排一次 */
    private static final Runnable IDLE_CHECK = new Runnable() {
        @Override
        public void run() {
            if (!locked) return;
            long idle = SystemClock.elapsedRealtime() - lastRequestElapsed;
            if (idle >= IDLE_UNLOCK_MS - 500L) {
                unlock("idle");
            } else {
                MAIN.postDelayed(this, Math.max(2000L, IDLE_UNLOCK_MS - idle));
            }
        }
    };

    private ApiLock() {
    }

    // ==================== 由接口层调用 ====================

    /**
     * 接口会话开启（startSession 成功）→ 之后的请求才允许上锁。
     * sessionActive 必须**立刻**置位：接口线程可能在主线程处理这条 post 之前就收到了第一个请求
     * （以前是纯 post，一旦先后顺序反过来，首个请求就被 sessionActive=false 吃掉，遮罩不出现）。
     */
    public static void sessionStarted() {
        sessionActive = true;
        MAIN.post(() -> sessionActive = true);
    }

    /**
     * 接口收到一次「通过全部校验」的请求：上锁并刷新「最近操作」。
     * action 允许为空（为空则只刷新静默计时，不改文案）。
     *
     * 注意：状态字段在这里**同步**置位，只有界面刷新才 post 到主线程。
     * 否则同一个请求里 ping 读到的 uiLocked 会是 false（AI 会以为没锁），
     * 而且主线程稍有卡顿时遮罩会延迟出现。
     */
    public static void noteRequest(String action) {
        // 会话已经结束（用户点了停止）后，迟到的请求不再把界面锁起来
        if (!sessionActive) return;
        lastRequestElapsed = SystemClock.elapsedRealtime();
        if (action != null && !action.isEmpty()) {
            lastAction = action;
            lastActionAt = System.currentTimeMillis();
        }
        locked = true;
        MAIN.post(() -> {
            if (!locked) return;    // 期间已被 stopSession/手动解锁，就别再排计时
            MAIN.removeCallbacks(IDLE_CHECK);
            MAIN.postDelayed(IDLE_CHECK, IDLE_UNLOCK_MS);
            dispatch();
        });
    }

    /** 接口服务被停止（用户点停止 / 密钥错误过多 / 重新开启会话前）→ 立即解锁 */
    public static void sessionStopped() {
        sessionActive = false;
        MAIN.post(() -> {
            sessionActive = false;
            unlock("stopped");
        });
    }

    /** 用户在遮罩上点「结束 AI 会话」→ 立即解锁（调用方负责停服务） */
    public static void forceUnlock() {
        MAIN.post(() -> unlock("manual"));
    }

    /**
     * 遮罩自检：不依赖接口、不依赖 AI，直接在手机上锁住界面 holdMs 毫秒再自动解锁。
     * 用来分辨「遮罩本身没显示」还是「AI 的请求根本没到手机」。
     * 长按首页的接口按钮触发。
     */
    public static void demoLock(long holdMs) {
        final long hold = Math.max(1500L, holdMs);
        MAIN.post(() -> {
            lastRequestElapsed = SystemClock.elapsedRealtime();
            lastAction = "遮罩自检：AI 操作期间手机端就是这样被锁住的";
            lastActionAt = System.currentTimeMillis();
            locked = true;
            MAIN.removeCallbacks(IDLE_CHECK);
            MAIN.postDelayed(() -> unlock("demo"), hold);
            dispatch();
        });
    }

    // ==================== 给界面读的状态 ====================

    public static boolean isLocked() {
        return locked;
    }

    public static String lastAction() {
        return lastAction;
    }

    public static long lastActionAt() {
        return lastActionAt;
    }

    /** 距离自动解锁还剩多少毫秒（已锁定时才有意义） */
    public static long idleRemainMs() {
        if (!locked) return 0L;
        long idle = SystemClock.elapsedRealtime() - lastRequestElapsed;
        return Math.max(0L, IDLE_UNLOCK_MS - idle);
    }

    // ==================== 监听器 ====================

    public static void addListener(Listener l) {
        if (l == null) return;
        LISTENERS.addIfAbsent(l);
        // 新界面接入时立即对齐一次当前状态（必须是主线程回调）
        MAIN.post(() -> l.onApiLockChanged(locked));
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    // ==================== 内部 ====================

    /** 只在主线程调用 */
    private static void unlock(String reason) {
        MAIN.removeCallbacks(IDLE_CHECK);
        boolean was = locked;
        locked = false;
        // idle 解锁后保留上一次动作文案（界面淡出时还能看到"AI 刚才做了什么"），
        // 但 stopped/manual 表示会话已结束，文案一并清掉
        if (!"idle".equals(reason)) {
            lastAction = "";
            lastActionAt = 0L;
        }
        if (was) dispatch();
    }

    /** 只在主线程调用 */
    private static void dispatch() {
        for (Listener l : LISTENERS) {
            try {
                l.onApiLockChanged(locked);
            } catch (Exception ignored) {
            }
        }
    }
}
