package com.bellcalendar.alarm.spi;

import android.app.Activity;

/**
 * 「检查更新」能力桥（core 与 app-ai 之间的契约，与 {@link ApiBridge} 同一套模式）。
 *
 * <p>为什么要这一层：本地版（app-local）刻意不声明 INTERNET 权限，dex 里也不能有网络代码；
 * 所以版本检查、下载、安装引导全部放在接口版（app-ai），由它在启动时注册进来。
 * 核心模块只保留一个「入口」——关于页的按钮和启动时的静默检查，不碰任何网络 API。</p>
 *
 * <p>本地版不注册 → {@link UpdateBridges#available()} 为 false，
 * 按钮退化为用浏览器打开 GitHub Releases 页（联网的是浏览器，不是本应用）。</p>
 */
public interface UpdateBridge {

    /**
     * 检查 GitHub 上的最新版本。
     *
     * @param host   宿主 Activity，用于弹窗与拉起安装界面
     * @param silent true = 启动时的静默检查（仅发现新版才提示，且有检查间隔节流）；
     *               false = 用户在关于页主动点击（无论结果都给出反馈）
     */
    void check(Activity host, boolean silent);
}
