package com.bellcalendar.alarm.ai;

import com.bellcalendar.alarm.BellApp;
import com.bellcalendar.alarm.spi.UpdateBridges;

/**
 * 接口版的 Application：先把接口能力、检查更新能力注册进桥，再走核心模块的通用启动流程
 * （图标日期、守护服务、前台状态跟踪）。本地版用的还是 {@link BellApp} 本身。
 */
public class BellAiApp extends BellApp {

    @Override
    public void onCreate() {
        AiApiBridge.install();
        UpdateBridges.install(new AiUpdateBridge(this));
        super.onCreate();
    }
}
