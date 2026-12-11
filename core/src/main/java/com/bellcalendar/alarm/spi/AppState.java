package com.bellcalendar.alarm.spi;

/**
 * APP 前后台状态：只有「至少有一个界面处于前台可见」时，接口才允许改动日程。
 * 由核心模块 BellApp 注册的 ActivityLifecycleCallbacks 维护，只统计已 start 的 Activity 数量。
 */
public class AppState {

    private static int started = 0;
    private static volatile boolean foreground = false;

    public static synchronized void activityStarted() {
        started++;
        foreground = true;
    }

    public static synchronized void activityStopped() {
        started = Math.max(0, started - 1);
        foreground = started > 0;
    }

    public static boolean isForeground() {
        return foreground;
    }
}
