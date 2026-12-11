package com.bellcalendar.alarm.ui;

import android.app.Activity;
import android.widget.Toast;

import com.bellcalendar.alarm.BuildConfig;
import com.bellcalendar.alarm.api.ApiLock;

/**
 * 锁定期间的「返回键」拦截。
 * AI 正在操作时退回上一页/退出 APP，接口会因「不在前台」而失效，AI 手里的操作直接中断，
 * 所以锁定期间统一由这里挡一下，并提示用户怎么解锁。
 */
final class ApiLockGuard {

    private ApiLockGuard() {
    }

    /** 需要拦住本次返回键时返回 true */
    static boolean blockBack(Activity a) {
        if (!BuildConfig.API_EDITION || !ApiLock.isLocked()) return false;
        Toast.makeText(a, "AI 正在通过接口操作，请等它完成；急用手机就点遮罩上的「结束 AI 会话」",
                Toast.LENGTH_SHORT).show();
        return true;
    }
}
