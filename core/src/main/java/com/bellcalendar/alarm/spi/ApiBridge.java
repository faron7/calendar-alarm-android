package com.bellcalendar.alarm.spi;

import android.app.Activity;
import android.view.View;
import android.widget.Button;

/**
 * 接口版能力桥（core 与 app-ai 之间的唯一契约）。
 *
 * <p>为什么要这一层：核心模块（core）里没有、也不该有 AI / 网络相关代码——
 * 本地版（app-local）根本不带这些类。首页那个「接口服务」按钮、AI 操作遮罩这些
 * 只属于接口版（app-ai）的界面，由接口版在启动时把自己注册进来，core 只管调用。</p>
 *
 * <p>本地版不注册 → {@link ApiBridges#get()} 返回 null，core 把所有接口相关入口
 * 当成「不存在」处理（按钮直接隐藏），编译期也不会牵扯到任何网络代码。</p>
 */
public interface ApiBridge {

    /**
     * 接管首页的接口入口（按钮 + 版本标识）。
     *
     * @param host         宿主 Activity
     * @param button       首页的「接口服务」按钮，核心模块只负责显示/隐藏
     * @param badge        标题栏的「接口版」标识
     * @param onDataChanged 接口改完日程后回调，让首页列表刷新（传 null 表示不关心）
     */
    void bindEntry(Activity host, Button button, View badge, Runnable onDataChanged);

    /** 宿主回到前台：接回刷新回调、恢复屏幕常亮 */
    void onHostResume(Activity host);

    /** 宿主离开前台：断开刷新回调、注销锁定监听 */
    void onHostPause(Activity host);

    /** 给界面挂上「AI 操作中」遮罩，返回句柄；界面销毁时调用 {@link LockOverlay#detach()} */
    LockOverlay attachLock(Activity host);

    /** 锁定期间拦返回键；需要拦下时返回 true */
    boolean blockBack(Activity host);

    /** 遮罩句柄：只暴露 detach，具体实现（全屏 Dialog）留在接口版里 */
    interface LockOverlay {
        void detach();
    }
}
