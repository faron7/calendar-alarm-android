package com.bellcalendar.alarm.util;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import java.util.Calendar;

/**
 * 动态日期图标：31 个 activity-alias 分别对应日期 1~31 的图标，
 * 每天只启用当天日期对应的那个，实现桌面图标里的数字自动变成当天日期。
 *
 * 华为等 launcher 对 alias 切换有缓存：进程被杀再恢复时图标可能不刷新，
 * 因此 onCreate / onResume / BellApp.onCreate / GuardService 都会调用 update()，
 * 这里保证：当天日期没变就什么都不做（幂等），变了才切 alias；
 * 切换失败时把异常打到日志而不是静默吞掉，方便真机排查。
 */
public class IconUpdater {

    /**
     * 日期 alias 的完整类名前缀。注意：不能用 getPackageName() 拼接——
     * 组件类名由 manifest 的 namespace 决定（com.bellcalendar.alarm），
     * 而接口版 applicationId 是 com.bellcalendar.alarm.api，两者不一致，
     * 拼出来的名字对不上真实组件，setComponentEnabledSetting 会静默失败。
     */
    private static final String ALIAS_CLASS_PREFIX = "com.bellcalendar.alarm.ui.MainActivity_day";

    /** 上次已切换到的日期（1~31）。只在本进程内有效，跨进程由各调用点重复调用 update 兜底。 */
    private static int lastAppliedDay = -1;

    /** 应用启动 / 回到前台 / 日期变化时调用，切换到当天日期图标 */
    public static void update(Context c) {
        try {
            int day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
            // 幂等：日期没变就不碰 PackageManager，避免无谓的 launcher 刷新
            if (day == lastAppliedDay) return;
            String target = ALIAS_CLASS_PREFIX + String.format("%02d", day);
            PackageManager pm = c.getPackageManager();

            // 关闭所有非当天的 alias（只切一次即可，重复调用无副作用）
            for (int d = 1; d <= 31; d++) {
                String name = ALIAS_CLASS_PREFIX + String.format("%02d", d);
                int want = name.equals(target)
                        ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                // 跳过已经是目标状态的，减少 launcher 刷新次数
                int cur = pm.getComponentEnabledSetting(new ComponentName(c, name));
                if (cur != want) {
                    pm.setComponentEnabledSetting(new ComponentName(c, name), want,
                            PackageManager.DONT_KILL_APP);
                }
            }
            lastAppliedDay = day;
        } catch (Exception e) {
            // 之前静默吞掉导致"图标不更新"难排查；现在打到日志，出问题能看到原因
            android.util.Log.e("IconUpdater", "切换日期图标失败：day="
                    + Calendar.getInstance().get(Calendar.DAY_OF_MONTH), e);
        }
    }
}
