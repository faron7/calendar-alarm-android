package com.bellcalendar.alarm.ai;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 生成「给 AI 的连接凭证」整段文字。
 * 一段话里把地址、密钥、时区、接口清单、字段说明、示例都写全，
 * 用户复制后直接发给 AI，AI 不用再问任何东西就能增删改日程。
 */
public class ApiCredentials {

    public static String build(Context c, String ip, int port, String key) {
        String base = "http://" + ip + ":" + port;
        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date(System.currentTimeMillis()));
        String version = "1.04";
        try {
            version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }

        StringBuilder b = new StringBuilder();
        b.append("【日历闹钟 · 接口版】AI 连接凭证（v").append(version).append("）\n\n");

        // 这条必须放在最前面：AI 读到遮罩现象时才知道是正常设计，不会中断操作或误报故障
        b.append("★★★★ 先看这条（会影响你的操作方式）★★★★\n");
        b.append("你每调用一次接口，手机端会立刻弹出一层全屏遮罩（深色背景、大字「AI 正在操作日程」），\n");
        b.append("此时手机界面被锁住、点什么都没反应——这是「设计如此」，为了防止人和你同时改同一条提醒、\n");
        b.append("互相覆盖。它不是报错，也不是 APP 崩了，不需要你或用户做任何处理。\n");
        b.append("请把要做的操作「连续做完」，不要在第一次请求之后就停下来问用户怎么了；\n");
        b.append("你停手满 60 秒后遮罩自动消失，手机恢复可用。\n\n");

        b.append("服务地址：").append(base).append("\n");
        b.append("访问密钥：").append(key).append("\n");
        b.append("服务器时间：").append(now).append("　时区：").append(ApiData.timeZoneText()).append("\n");
        b.append("服务所在局域网：").append(ip).append("\n\n");

        b.append("—— 使用限制（务必先看）——\n");
        b.append("1. 只有本手机 APP 停留在前台（屏幕亮着、日历闹钟界面可见）时接口才可用；\n");
        b.append("   APP 退到后台或被锁屏，请求会被拒绝（错误码 app_not_foreground）。\n");
        b.append("2. 只有与手机处于同一局域网（同一 WiFi）的设备才能访问，跨网段一律拒绝。\n");
        b.append("3. 密钥本次开启有效，重新点「生成连接信息」会换新密钥，旧密钥立即作废。\n");
        b.append("4. 每调一次接口，手机界面立刻上锁（见开头那条说明），60 秒没新请求自动解锁；\n");
        b.append("   用户也可在遮罩上点「结束 AI 会话」立刻解锁，但会话随之结束、密钥作废。\n");
        b.append("5. 想少锁几次：能用一次请求做完的别拆成好几次；不要高频轮询，需要时效就隔 30 秒以上。\n\n");

        b.append("—— 失败时按错误码处理（不要瞎猜）——\n");
        b.append("not_in_lan          你不在手机所在 WiFi 网段 → 告诉用户「请确认电脑/手机连的是同一个 WiFi」\n");
        b.append("invalid_key         密钥不对或复制时被截断 → 请用户重新点按钮、把整段文字重新发给你\n");
        b.append("app_not_foreground  手机 APP 不在前台（切走了/锁屏了）→ 请用户把手机切回「日历闹钟」并点亮屏幕，再重试\n");
        b.append("service_stopped     接口被停（用户点了停止，或密钥连错 8 次自动关闭）→ 请用户重新生成凭证\n");
        b.append("past_time           给的时间已经过去 → 用返回里的 serverTime 重新算一个将来时间再提交\n");
        b.append("not_found           id 不存在（可能已被删）→ 重新 GET /api/alarms 取最新 id\n\n");

        b.append("—— 调用方式 ——\n");
        b.append("所有请求加请求头：X-Api-Key: ").append(key).append("\n");
        b.append("（也可写成 URL 参数：").append(base).append("/api/alarms?key=").append(key).append("）\n");
        b.append("返回统一 JSON：成功 {\"ok\":true,...}；失败 {\"ok\":false,\"error\":\"...\",\"message\":\"...\"}\n\n");

        b.append("—— 接口清单 ——\n");
        b.append("GET    /api/ping            连通检测，返回服务器时间、时区、提醒总数\n");
        b.append("GET    /api/alarms          列出全部提醒\n");
        b.append("GET    /api/alarms/{id}     查询单条\n");
        b.append("POST   /api/alarms          新建\n");
        b.append("PUT    /api/alarms/{id}     修改（只传要改的字段）\n");
        b.append("DELETE /api/alarms/{id}     删除\n\n");

        b.append("—— 提醒字段（JSON）——\n");
        b.append("title       必填，事项名称，最多 30 字\n");
        b.append("times       必填，提醒时间数组，1~5 个；写法：\"2026-12-12 09:00\"（按上面时区）或毫秒时间戳\n");
        b.append("note        备注，可选，最多 100 字\n");
        b.append("monthly     是否每月循环，true/false，默认 false\n");
        b.append("important   是否重要提醒，true/false，默认 true（同步到系统日历日程的「重要提醒」开关）\n");
        b.append("snoozeMin   贪睡间隔分钟，可选 0/5/10/15/30/60，默认 0（只响一次）\n");
        b.append("snoozeTimes 贪睡次数，0~5，默认 0\n");
        b.append("vibrate     是否振动，默认 true\n");
        b.append("active      是否启用，默认 true\n");
        b.append("提示：新建/改时间时传的时间必须是将来时间，否则返回 past_time 并附带当前服务器时间。\n\n");

        b.append("—— 示例 ——\n");
        b.append("查列表：\n");
        b.append("curl -H \"X-Api-Key: ").append(key).append("\" \"").append(base).append("/api/alarms\"\n\n");
        b.append("新建：\n");
        b.append("curl -X POST -H \"X-Api-Key: ").append(key).append("\" -H \"Content-Type: application/json\" ")
                .append("\"").append(base).append("/api/alarms\" ")
                .append("-d '{\"title\":\"开会\",\"times\":[\"2026-12-12 09:00\"],\"monthly\":false}'\n\n");
        b.append("改时间：\n");
        b.append("curl -X PUT -H \"X-Api-Key: ").append(key).append("\" -H \"Content-Type: application/json\" ")
                .append("\"").append(base).append("/api/alarms/{id}\" ")
                .append("-d '{\"times\":[\"2026-12-13 10:30\"]}'\n\n");
        b.append("删除：\n");
        b.append("curl -X DELETE -H \"X-Api-Key: ").append(key).append("\" \"").append(base).append("/api/alarms/{id}\"\n\n");

        b.append("—— 给 AI 的操作要求 ——\n");
        b.append("1. 先 GET /api/ping 确认连得上（连不上就别猜，直接告诉我报错信息，并对照上面的错误码说明）；\n");
        b.append("   注意：ping 一旦成功，手机端就已经进入遮罩锁定态（返回里 uiLocked=true），这是预期的。\n");
        b.append("2. 增删改一律走上面的接口，id 只能从 /api/alarms 的返回里取，不要自己编；\n");
        b.append("3. 时间按上面时区转成 \"yyyy-MM-dd HH:mm\"，必须晚于服务器时间；\n");
        b.append("4. 每次操作后把接口返回的 ok 和结果告诉我，失败就把 message 原文发我；\n");
        b.append("5. 要做的操作请连续一次做完，不要长时间反复轮询：每调一次接口手机端就被锁一次，\n");
        b.append("   这期间手机上什么都不能点。做完就停手，手机端会在 60 秒后自动解锁；\n");
        b.append("6. 想知道手机端是否还锁着，GET /api/ping 看 uiLocked 字段即可（这会重新计时 60 秒，别频繁调）。\n");
        b.append("7. 如果 ping 成功、接口也返回 ok，但用户说手机上没有反应，请让用户确认：\n");
        b.append("   他打开的是不是「接口版」APP（首页底部有蓝色「接口服务」按钮，标准版没有这个按钮、也没有接口）。\n");

        return b.toString();
    }
}
