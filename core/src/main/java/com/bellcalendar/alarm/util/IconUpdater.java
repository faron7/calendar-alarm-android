package com.bellcalendar.alarm.util;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import java.util.Calendar;

/**
 * 动态日期图标：31 个 activity-alias 分别对应日期 1~31 的图标，
 * 每天只启用当天日期对应的那个，实现桌面图标里的数字自动变成当天日期。
 */
public class IconUpdater {

    /**
     * 日期 alias 的完整类名前缀。注意：不能用 getPackageName() 拼接——
     * 组件类名由 manifest 的 namespace 决定（com.bellcalendar.alarm），
     * 而接口版 applicationId 是 com.bellcalendar.alarm.api，两者不一致，
     * 拼出来的名字对不上真实组件，setComponentEnabledSetting 会静默失败。
     */
    private static final String ALIAS_CLASS_PREFIX = "com.bellcalendar.alarm.ui.MainActivity_day";

    /** 应用启动 / 回到前台 / 日期变化时调用，切换到当天日期图标 */
    public static void update(Context c) {
        try {
            int day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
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
        } catch (Exception ignored) {
        }
    }
}
