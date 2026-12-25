package com.bellcalendar.alarm.widget;

import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;

/**
 * 1×4 提醒列表小组件 Provider：
 * - 系统刷新 → updateAll
 * - 下方内容行左右两侧翻页竖条（‹ ›）→ 翻页（改 SharedPreferences 页码后刷新单实例）
 */
public class AlarmWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_LIST_PREV = "com.bellcalendar.LIST_PREV";
    public static final String ACTION_LIST_NEXT = "com.bellcalendar.LIST_NEXT";
    public static final String EXTRA_WIDGET_ID = "widget_id";

    @Override
    public void onUpdate(Context context, android.appwidget.AppWidgetManager manager, int[] appWidgetIds) {
        AlarmWidget.updateAll(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null) return;
        String action = intent.getAction();
        int widgetId = intent.getIntExtra(EXTRA_WIDGET_ID, -1);
        if (widgetId < 0) return;

        if (ACTION_LIST_PREV.equals(action) || ACTION_LIST_NEXT.equals(action)) {
            // 翻页（循环）：读当前页码 → ±1 → 按总页数取模循环（末页下一页回首页、首页上一页回末页）→ 存回 → 刷新
            // 存盘前就归一，避免「数据变化后存盘页码过期」导致按钮看似失效
            android.content.SharedPreferences sp = context.getSharedPreferences(
                    "alarm_widget_pages", 0);
            int page = sp.getInt("w" + widgetId, 0);
            int totalPages = AlarmWidget.totalPages(context);
            int delta = ACTION_LIST_NEXT.equals(action) ? 1 : -1;
            page = ((page + delta) % totalPages + totalPages) % totalPages;
            sp.edit().putInt("w" + widgetId, page).apply();
            AlarmWidget.updateOne(context, widgetId);
        }
    }
}
