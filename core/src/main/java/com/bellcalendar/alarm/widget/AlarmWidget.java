package com.bellcalendar.alarm.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.ui.MainActivity;
import com.bellcalendar.alarm.util.AlarmStore;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;

/**
 * 横向长条小组件（4 列 × 1 行）：顶部「近期日程」标题行单独占满整行，
 * 下方内容行左右两侧各一条整高翻页竖条（‹ ›）翻页查看全部提醒；
 * 每列日期与事项统一左对齐，事项最多两行、超长省略。页码按小组件实例 id 存 SharedPreferences。
 */
public class AlarmWidget {

    private static final int PAGE_SIZE = 4;
    private static final String PREFS = "alarm_widget_pages";

    /** 浅色轮换：浅蓝/浅绿/浅黄/浅粉/浅橙/浅紫/浅青/浅红，按列序稳定取色（刷新不闪）；
     *  与 drawable/bg_col_0..7 一一对应（RemoteViews 用 setBackgroundResource 换圆角卡片底） */
    private static final int[] PALETTE = {
            R.drawable.bg_col_0, R.drawable.bg_col_1, R.drawable.bg_col_2, R.drawable.bg_col_3,
            R.drawable.bg_col_4, R.drawable.bg_col_5, R.drawable.bg_col_6, R.drawable.bg_col_7
    };
    private static final int BG_EMPTY = R.drawable.bg_col_empty;

    public static void updateAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, AlarmWidgetProvider.class));
        for (int id : ids) updateOne(c, m, id);
    }

    /** 全部未完成提醒的总页数（每页 4 条，至少 1 页）——Provider 翻页取模用 */
    public static int totalPages(Context c) {
        int n = 0;
        for (AlarmStore.Alarm a : AlarmStore.sorted(c)) {
            if (!a.completed) n++;
        }
        return Math.max(1, (int) Math.ceil(n / (double) PAGE_SIZE));
    }

    private static void updateOne(Context c, AppWidgetManager m, int widgetId) {
        List<AlarmStore.Alarm> upcoming = new java.util.ArrayList<>();
        for (AlarmStore.Alarm a : AlarmStore.sorted(c)) {
            if (!a.completed) upcoming.add(a);
        }
        int totalPages = totalPages(c);
        SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
        int page = sp.getInt("w" + widgetId, 0);
        // 页码归一（循环翻页 + 防御老数据/异常页码）：负数、超界都拉回有效区间
        page = ((page % totalPages) + totalPages) % totalPages;

        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_alarm);

        // 翻页按钮
        Intent prev = new Intent(c, AlarmWidgetProvider.class)
                .setAction(AlarmWidgetProvider.ACTION_LIST_PREV)
                .putExtra(AlarmWidgetProvider.EXTRA_WIDGET_ID, widgetId);
        v.setOnClickPendingIntent(R.id.btnPrev, PendingIntent.getBroadcast(c,
                widgetId * 10 + 1, prev,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        Intent next = new Intent(c, AlarmWidgetProvider.class)
                .setAction(AlarmWidgetProvider.ACTION_LIST_NEXT)
                .putExtra(AlarmWidgetProvider.EXTRA_WIDGET_ID, widgetId);
        v.setOnClickPendingIntent(R.id.btnNext, PendingIntent.getBroadcast(c,
                widgetId * 10 + 2, next,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // 整体点按打开 APP
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.widgetRoot, PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // 渲染 4 列（每列：月-日 时:分 + 事项名，底色按列序取浅色圆角卡）
        SimpleDateFormat tf = new SimpleDateFormat("M-d HH:mm", Locale.CHINA);
        int[] colIds = {R.id.col0, R.id.col1, R.id.col2, R.id.col3};
        int[] timeIds = {R.id.time0, R.id.time1, R.id.time2, R.id.time3};
        int[] titleIds = {R.id.title0, R.id.title1, R.id.title2, R.id.title3};
        if (upcoming.isEmpty()) {
            // 空态：第一列提示「暂无近期日程」，其余列留空（事不忘风格空态）
            v.setTextViewText(timeIds[0], "");
            v.setTextViewText(titleIds[0], "暂无近期日程");
            v.setInt(titleIds[0], "setTextColor", 0xFFB0BEC5);
            for (int i = 0; i < PAGE_SIZE; i++) {
                v.setInt(colIds[i], "setBackgroundResource", BG_EMPTY);
            }
        } else {
            for (int i = 0; i < PAGE_SIZE; i++) {
                int idx = page * PAGE_SIZE + i;
                if (idx < upcoming.size()) {
                    AlarmStore.Alarm a = upcoming.get(idx);
                    // 显示下一条要到的时间：全局取最小未来时间（录入顺序不保证升序）
                    long shownAt = AlarmStore.nextTriggerAt(a, System.currentTimeMillis());
                    v.setTextViewText(timeIds[i], tf.format(shownAt));
                    v.setTextViewText(titleIds[i], a.title);
                    v.setInt(colIds[i], "setBackgroundResource", PALETTE[idx % PALETTE.length]);
                } else {
                    v.setTextViewText(timeIds[i], "");
                    v.setTextViewText(titleIds[i], "");
                    v.setInt(colIds[i], "setBackgroundResource", BG_EMPTY);
                }
            }
        }
        // 头部计数徽章：全部未完成提醒总数（事不忘风格）
        v.setTextViewText(R.id.tvCount, upcoming.size() + "项");
        v.setTextViewText(R.id.tvPage, (page + 1) + "/" + totalPages);
        m.updateAppWidget(widgetId, v);
    }

    /** 翻页后刷新单个小组件（由 Provider 调用） */
    public static void updateOne(Context c, int widgetId) {
        updateOne(c, AppWidgetManager.getInstance(c), widgetId);
    }
}
