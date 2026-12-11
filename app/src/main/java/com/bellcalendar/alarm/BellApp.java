package com.bellcalendar.alarm;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import com.bellcalendar.alarm.api.AppState;
import com.bellcalendar.alarm.service.GuardService;
import com.bellcalendar.alarm.util.IconUpdater;

public class BellApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // 切换桌面图标里的日期为当天
        try { IconUpdater.update(this); } catch (Exception ignored) {}
        // APP 进程一创建就启动常驻守护服务，提高优先级 + 周期重注册闹钟
        try { GuardService.start(this); } catch (Exception ignored) {}
        // 接口版：跟踪前后台状态，接口只在这里判定为「前台」时才允许改动日程
        if (BuildConfig.API_EDITION) {
            registerActivityLifecycleCallbacks(new ForegroundTracker());
        }
    }

    /** 统计已 start 的界面数量 → AppState.isForeground() */
    private static class ForegroundTracker implements ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { AppState.activityStarted(); }
        @Override public void onActivityResumed(Activity a) { }
        @Override public void onActivityPaused(Activity a) { }
        @Override public void onActivityStopped(Activity a) { AppState.activityStopped(); }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
    }
}
