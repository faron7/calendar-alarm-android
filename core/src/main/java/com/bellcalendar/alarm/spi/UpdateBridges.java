package com.bellcalendar.alarm.spi;

import android.app.Activity;

/**
 * {@link UpdateBridge} 的全局注册表：接口版启动时 {@link #install} 自己，核心模块按需调用。
 * 本地版永远拿不到实例（返回 null），检查更新入口因此自动降级为「打开浏览器」。
 */
public final class UpdateBridges {

    private static volatile UpdateBridge impl;

    private UpdateBridges() {
    }

    /** 接口版 Application 启动时调用 */
    public static void install(UpdateBridge bridge) {
        impl = bridge;
    }

    /** 没有接口版时为 null */
    public static UpdateBridge get() {
        return impl;
    }

    public static boolean available() {
        return impl != null;
    }

    /** 核心模块统一入口：有实现就走实现，没有就由调用方降级 */
    public static void check(Activity a, boolean silent) {
        UpdateBridge b = impl;
        if (b != null) b.check(a, silent);
    }

    /** 开机后台检查：返回新版本号或 null（本地版未注册桥 → null，什么都不做） */
    public static String checkOnBoot() {
        UpdateBridge b = impl;
        return b == null ? null : b.checkOnBoot();
    }
}
