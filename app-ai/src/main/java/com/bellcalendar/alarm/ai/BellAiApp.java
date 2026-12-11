package com.bellcalendar.alarm.ai;

import com.bellcalendar.alarm.BellApp;

/**
 * 接口版的 Application：先把接口能力注册进桥，再走核心模块的通用启动流程
 * （图标日期、守护服务、前台状态跟踪）。本地版用的还是 {@link BellApp} 本身。
 */
public class BellAiApp extends BellApp {

    @Override
    public void onCreate() {
        AiApiBridge.install();
        super.onCreate();
    }
}
