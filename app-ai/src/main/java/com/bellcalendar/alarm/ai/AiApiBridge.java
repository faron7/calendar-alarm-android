package com.bellcalendar.alarm.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.bellcalendar.alarm.spi.ApiBridge;
import com.bellcalendar.alarm.spi.ApiBridges;
import com.bellcalendar.alarm.spi.ApiLock;

/**
 * 接口版对核心模块的实现：把首页那个「接口服务」按钮、连接凭证弹窗、
 * 屏幕常亮、返回键拦截这些只属于接口版的活儿全揽过来。
 *
 * <p>核心模块（core）里没有一行网络代码，本地版也就不会带上任何接口相关的东西。</p>
 */
public final class AiApiBridge implements ApiBridge {

    private static final int DIALOG_HEIGHT_DP = 400;

    /** 凭证弹窗：一旦上锁必须收起，否则它是独立窗口，会压在遮罩上面 */
    private AlertDialog dialog;
    private Button button;
    private Activity host;          // bindEntry 时记下；不要从 button.getContext() 取——它可能是 ContextThemeWrapper
    private Runnable onDataChanged;
    private boolean listening;      // 是否已把 lockListener 挂到 ApiLock 上

    /** 锁定状态一变就同步按钮文案、屏幕常亮、收起凭证弹窗 */
    private final ApiLock.Listener lockListener = locked -> {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        syncButton();
        syncKeepScreenOn(host);
        if (locked) dismissDialog();
    };

    /** 由接口版 Application 调用一次 */
    public static void install() {
        ApiBridges.install(new AiApiBridge());
    }

    // ==================== ApiBridge 实现 ====================

    @Override
    public void bindEntry(Activity host, Button button, View badge, Runnable onDataChanged) {
        this.host = host;
        this.button = button;
        this.onDataChanged = onDataChanged;
        button.setOnClickListener(v -> showDialog(host));
        addLockListener();
        syncButton();
    }

    @Override
    public void onHostResume(Activity host) {
        // 接回「接口改动 → 列表刷新」的回调，并恢复常亮
        ApiServer.get(host).setOnChanged(() -> {
            if (onDataChanged != null) onDataChanged.run();
        });
        addLockListener();
        syncKeepScreenOn(host);
        syncButton();
    }

    @Override
    public void onHostPause(Activity host) {
        // 接口仍可运行（密钥不变），只是不在前台时不再回调刷新
        ApiServer.get(host).setOnChanged(null);
        removeLockListener();
        dismissDialog();     // 避免窗口泄漏：界面走了，弹窗必须跟着走
    }

    @Override
    public LockOverlay attachLock(Activity host) {
        return ApiLockOverlay.attach(host);
    }

    @Override
    public boolean blockBack(Activity host) {
        if (!ApiLock.isLocked()) return false;
        Toast.makeText(host, "AI 正在通过接口操作，请等它完成；急用手机就点遮罩上的「结束 AI 会话」",
                Toast.LENGTH_SHORT).show();
        return true;
    }

    // ==================== 按钮与弹窗 ====================

    private void syncButton() {
        if (button == null || host == null) return;
        if (host.isFinishing() || host.isDestroyed()) return;
        ApiServer sv = ApiServer.get(host);
        if (ApiLock.isLocked()) {
            button.setText("● 接口运行中（AI 正在操作，界面已锁定）");
            return;
        }
        button.setText(sv.isRunning()
                ? "● 接口运行中 " + sv.getLanIp() + ":" + sv.getPort() + "（点此查看/停止）"
                : "接口服务 · 生成给 AI 的连接信息");
    }

    private void syncKeepScreenOn(Activity host) {
        boolean on = ApiServer.get(host).isRunning();
        if (on) {
            host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /** 点按钮：开启（或续用）会话 → 弹出一整段可直接发给 AI 的文字 */
    private void showDialog(Activity host) {
        ApiServer sv = ApiServer.get(host);
        String key = sv.isRunning() ? sv.getKey() : null;
        if (key == null || key.isEmpty()) {
            key = sv.startSession();
            if (key == null) {
                new AlertDialog.Builder(host)
                        .setTitle("接口无法启动")
                        .setMessage("没有检测到局域网地址。\n\n请先连接 WiFi，再点一次按钮。\n"
                                + "若已连 WiFi 仍失败，可能是该 WiFi 开了「AP 隔离 / 客户端隔离」，"
                                + "或系统禁止了本机监听端口，换个网络再试。")
                        .setPositiveButton("知道了", null)
                        .show();
                return;
            }
            syncKeepScreenOn(host);
            syncButton();
        }

        final String text = ApiCredentials.build(host, sv.getLanIp(), sv.getPort(), key);

        TextView tv = new TextView(host);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setTextColor(0xFF263238);
        tv.setPadding(dp(host, 14), dp(host, 10), dp(host, 14), dp(host, 10));

        ScrollView sc = new ScrollView(host);
        sc.addView(tv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout box = new FrameLayout(host);
        box.addView(sc, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(host, DIALOG_HEIGHT_DP)));

        dialog = new AlertDialog.Builder(host)
                .setTitle("接口已开启 · 复制连接信息发给 AI")
                .setView(box)
                .setPositiveButton("复制整段", (d, w) -> copyText(host, text))
                .setNeutralButton("停止接口", (d, w) -> {
                    ApiServer.get(host).stopSession();
                    syncKeepScreenOn(host);
                    syncButton();
                    Toast.makeText(host, "接口已停止，密钥已作废", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("关闭", null)
                .create();
        dialog.setOnDismissListener(d -> dialog = null);
        dialog.show();
    }

    private void dismissDialog() {
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
        dialog = null;
    }

    private void copyText(Activity host, String text) {
        ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("日历闹钟接口凭证", text));
        Toast.makeText(host, "已复制。发给 AI 后请让手机停在这个界面（别切走、别锁屏），接口才有效",
                Toast.LENGTH_LONG).show();
    }

    // ==================== 内部工具 ====================

    private void addLockListener() {
        if (listening) return;
        ApiLock.addListener(lockListener);
        listening = true;
    }

    private void removeLockListener() {
        if (!listening) return;
        ApiLock.removeListener(lockListener);
        listening = false;
    }

    private static int dp(Activity host, int v) {
        return Math.round(host.getResources().getDisplayMetrics().density * v);
    }
}
