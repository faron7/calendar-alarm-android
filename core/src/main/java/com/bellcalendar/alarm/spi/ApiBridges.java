package com.bellcalendar.alarm.spi;

import android.app.Activity;

/**
 * {@link ApiBridge} 的全局注册表：接口版启动时 {@link #install} 自己，核心模块按需 {@link #get}。
 * 本地版永远拿不到实例（返回 null），接口相关的所有入口因此自动消失。
 */
public final class ApiBridges {

    private static volatile ApiBridge impl;

    private ApiBridges() {
    }

    /** 接口版 Application 启动时调用 */
    public static void install(ApiBridge bridge) {
        impl = bridge;
    }

    /** 没有接口版时为 null */
    public static ApiBridge get() {
        return impl;
    }

    public static boolean available() {
        return impl != null;
    }

    /** 挂遮罩；本地版直接返回 null */
    public static ApiBridge.LockOverlay attach(Activity a) {
        ApiBridge b = impl;
        return b == null ? null : b.attachLock(a);
    }

    /** 锁定期间拦返回键；需要拦下时返回 true */
    public static boolean blockBack(Activity a) {
        ApiBridge b = impl;
        return b != null && b.blockBack(a);
    }
}
