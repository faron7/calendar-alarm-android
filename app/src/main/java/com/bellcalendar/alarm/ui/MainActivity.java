package com.bellcalendar.alarm.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bellcalendar.alarm.BuildConfig;
import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.api.ApiCredentials;
import com.bellcalendar.alarm.api.ApiLock;
import com.bellcalendar.alarm.api.ApiServer;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.DndUtil;
import com.bellcalendar.alarm.util.IconUpdater;
import com.bellcalendar.alarm.util.SystemCalendarUtil;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_NOTIF = 100;
    private static final int REQ_CAL = 101;
    private RecyclerView rv;
    private TextView tvEmpty;
    private TextView tvExactWarn;
    private TextView tvCalStatus;
    private Button btnApi;          // 接口版专属：生成给 AI 的连接信息
    private AlarmAdapter adapter;
    private ApiLockOverlay lockOverlay;   // 接口版：AI 操作中盖在界面上的遮罩
    private AlertDialog apiDialog;        // 凭证弹窗：一旦上锁必须收起，否则弹窗窗口压在遮罩上面

    /** 锁定状态一变就同步按钮文案与屏幕常亮（比如遮罩上点了「结束 AI 会话」） */
    private final ApiLock.Listener apiLockUiSync = locked -> {
        if (!BuildConfig.API_EDITION) return;
        boolean running = ApiServer.get(this).isRunning();
        if (running) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        // 凭证弹窗是独立窗口，层级在 Activity 之上，遮罩盖不住它 → 上锁时先收起来
        if (locked && apiDialog != null && apiDialog.isShowing()) {
            apiDialog.dismiss();
        }
        updateApiButton();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        rv = findViewById(R.id.rv);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvExactWarn = findViewById(R.id.tvExactWarn);
        tvCalStatus = findViewById(R.id.tvCalStatus);

        adapter = new AlarmAdapter(a -> {
            Intent i = new Intent(this, EditActivity.class);
            i.putExtra(EditActivity.EXTRA_ID, a.id);
            startActivity(i);
        }, a -> {
            new AlertDialog.Builder(this)
                    .setTitle("删除提醒")
                    .setMessage("确定删除「" + a.title + "」？")
                    .setPositiveButton("删除", (d, w) -> {
                        AlarmScheduler.cancel(this, a.id);
                        SystemCalendarUtil.deleteForAlarm(this, a);
                        AlarmStore.delete(this, a.id);
                        render();
                        Toast.makeText(this, "提醒已删除，系统日历里的日程也一并清除",
                                Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);

        findViewById(R.id.fabAdd).setOnClickListener(v ->
                startActivity(new Intent(this, EditActivity.class)));
        findViewById(R.id.btnImport).setOnClickListener(v ->
                startActivity(new Intent(this, ImportActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(v -> showSettings());
        findViewById(R.id.btnKeepAlive).setOnClickListener(v -> showCalendarHostGuide());
        findViewById(R.id.btnWidgetTip).setOnClickListener(v ->
                Toast.makeText(this, "长按桌面空白处 → 添加「日历闹钟」小组件，可看到下一条提醒",
                        Toast.LENGTH_SHORT).show());

        setupApiEntry();   // 接口版：入口按钮 + 前台时的数据刷新回调
        lockOverlay = ApiLockOverlay.attach(this);   // 接口版：AI 操作期间锁定界面（标准版为空壳）
        if (BuildConfig.API_EDITION) ApiLock.addListener(apiLockUiSync);

        if (Build.VERSION.SDK_INT >= 31 && !AlarmScheduler.canExact(this)) {
            tvExactWarn.setVisibility(View.VISIBLE);
            tvExactWarn.setOnClickListener(v -> AlarmScheduler.openExactSettings(this));
        }

        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }

        // 首次进入自动申请日历读写权限（托管到系统日历的核心）
        if (!SystemCalendarUtil.hasWritePermission(this)
                || !SystemCalendarUtil.hasReadPermission(this)) {
            ActivityCompat.requestPermissions(this,
                    new String[]{android.Manifest.permission.READ_CALENDAR,
                            android.Manifest.permission.WRITE_CALENDAR}, REQ_CAL);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IconUpdater.update(this);   // 每次打开APP确保桌面图标日期是今天
        render();
        updateCalStatus();
        if (BuildConfig.API_EDITION) {
            // 回到前台：接上「接口改动 → 列表刷新」的回调，并恢复屏幕常亮
            ApiServer.get(this).setOnChanged(this::render);
            if (ApiServer.get(this).isRunning()) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            updateApiButton();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 接口仍可运行（密钥不变），但界面不在前台时不再回调刷新
        if (BuildConfig.API_EDITION) ApiServer.get(this).setOnChanged(null);
    }

    @Override
    protected void onDestroy() {
        // 注销锁定监听，避免遮罩持有已销毁的界面
        if (BuildConfig.API_EDITION) ApiLock.removeListener(apiLockUiSync);
        if (lockOverlay != null) {
            lockOverlay.detach();
            lockOverlay = null;
        }
        super.onDestroy();
    }

    /** AI 正在通过接口操作时不许退出（退了接口就失效，手里的操作会中断） */
    @Override
    public void onBackPressed() {
        if (ApiLockGuard.blockBack(this)) return;
        super.onBackPressed();
    }

    // ==================== 接口版：生成给 AI 的连接信息 ====================

    /** 标准版整块隐藏（按钮 + 版本标识）；接口版显示入口 */
    private void setupApiEntry() {
        btnApi = findViewById(R.id.btnApi);
        View edition = findViewById(R.id.tvEdition);
        if (!BuildConfig.API_EDITION) {
            btnApi.setVisibility(View.GONE);
            edition.setVisibility(View.GONE);
            return;
        }
        edition.setVisibility(View.VISIBLE);
        btnApi.setVisibility(View.VISIBLE);
        btnApi.setOnClickListener(v -> showApiDialog());
        // 长按 = 遮罩自检（不上接口、不用 AI，8 秒后自己解锁），用来确认遮罩本身有没有问题
        btnApi.setOnLongClickListener(v -> {
            ApiLock.demoLock(8000L);
            Toast.makeText(this, "遮罩自检：8 秒后自动恢复（不是接口在跑）", Toast.LENGTH_SHORT).show();
            return true;
        });
        updateApiButton();
    }

    private void updateApiButton() {
        if (btnApi == null || !BuildConfig.API_EDITION) return;
        ApiServer sv = ApiServer.get(this);
        if (ApiLock.isLocked()) {
            btnApi.setText("● 接口运行中（AI 正在操作，界面已锁定）");
            return;
        }
        btnApi.setText(sv.isRunning()
                ? "● 接口运行中 " + sv.getLanIp() + ":" + sv.getPort() + "（点此查看/停止）"
                : "接口服务 · 生成给 AI 的连接信息（长按可自检遮罩）");
    }

    /** 点按钮：开启（或续用）会话 → 弹出一整段可直接发给 AI 的文字 */
    private void showApiDialog() {
        ApiServer sv = ApiServer.get(this);
        String key = sv.isRunning() ? sv.getKey() : null;
        if (key == null || key.isEmpty()) {
            key = sv.startSession();
            if (key == null) {
                new AlertDialog.Builder(this)
                        .setTitle("接口无法启动")
                        .setMessage("没有检测到局域网地址。\n\n请先连接 WiFi，再点一次按钮。\n"
                                + "若已连 WiFi 仍失败，可能是该 WiFi 开了「AP 隔离 / 客户端隔离」，"
                                + "或系统禁止了本机监听端口，换个网络再试。")
                        .setPositiveButton("知道了", null)
                        .show();
                return;
            }
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            updateApiButton();
        }

        final String text = ApiCredentials.build(this, sv.getLanIp(), sv.getPort(), key);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setTextColor(0xFF263238);
        tv.setPadding(dp(14), dp(10), dp(14), dp(10));

        ScrollView sc = new ScrollView(this);
        sc.addView(tv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout box = new FrameLayout(this);
        box.addView(sc, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(400)));

        apiDialog = new AlertDialog.Builder(this)
                .setTitle("接口已开启 · 把整段文字发给 AI")
                .setView(box)
                .setPositiveButton("复制整段", (d, w) -> copyApiText(text))
                .setNeutralButton("停止接口", (d, w) -> {
                    ApiServer.get(this).stopSession();
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    updateApiButton();
                    Toast.makeText(this, "接口已停止，密钥已作废", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("关闭", null)
                .create();
        apiDialog.setOnDismissListener(d -> apiDialog = null);
        apiDialog.show();
    }

    private void copyApiText(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("日历闹钟接口凭证", text));
        Toast.makeText(this, "已复制。发给 AI 后请让手机停在这个界面（别切走、别锁屏），接口才有效",
                Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    /** 顶部绿色状态条：显示系统日历托管是否生效 */
    private void updateCalStatus() {
        if (SystemCalendarUtil.hasWritePermission(this)) {
            tvCalStatus.setVisibility(View.VISIBLE);
            tvCalStatus.setText("✓ 提醒已托管到系统日历，关闭APP到点也会响（点下方按钮可重新同步）");
        } else {
            tvCalStatus.setVisibility(View.VISIBLE);
            tvCalStatus.setBackgroundResource(0);
            tvCalStatus.setBackgroundColor(0x33FF8F00);
            tvCalStatus.setTextColor(0xFFB25000);
            tvCalStatus.setText("⚠ 未获得日历权限，关掉APP后提醒不会响——点下方按钮授权");
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (code == REQ_CAL) {
            boolean ok = g.length > 0;
            for (int r : g) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) {
                // 授权成功：把已有提醒全部补写进系统日历
                int n = SystemCalendarUtil.resyncAll(this);
                Toast.makeText(this, "日历权限已开启，已同步 " + n + " 条提醒到系统日历",
                        Toast.LENGTH_LONG).show();
            }
            updateCalStatus();
        }
    }

    private void render() {
        List<AlarmStore.Alarm> list = AlarmStore.sorted(this);
        adapter.submit(list);
        tvEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        com.bellcalendar.alarm.widget.AlarmWidget.updateAll(this);   // 小组件跟着刷新
    }

    /** 系统日历托管：授权 + 一键把全部提醒同步到系统日历（关APP也响的核心） */
    private void showCalendarHostGuide() {
        if (!SystemCalendarUtil.hasWritePermission(this)
                || !SystemCalendarUtil.hasReadPermission(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("开启系统日历托管")
                    .setMessage("把提醒写进系统日历后，由系统日历负责到点提醒——即使关闭本APP也照样响。\n\n"
                            + "需要「日历读写」权限，点确定后在弹窗里允许即可。")
                    .setPositiveButton("去授权", (d, w) -> ActivityCompat.requestPermissions(this,
                            new String[]{android.Manifest.permission.READ_CALENDAR,
                                    android.Manifest.permission.WRITE_CALENDAR}, REQ_CAL))
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        int n = SystemCalendarUtil.resyncAll(this);
        String msg = "已把 " + n + " 条未完成提醒同步到系统日历。\n\n"
                + "每条提醒会在到点响一次，之后每隔贪睡间隔再响，共 6 次（约1小时）。\n\n"
                + "带 [日历闹钟] 字样的事件就是本APP写入的，可在系统日历里看到。\n"
                + "修改/删除提醒时本APP会自动更新对应事件。";
        new AlertDialog.Builder(this)
                .setTitle("系统日历托管 · 已同步")
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .setNeutralButton("系统日历设置", (d, w) -> openCalendarApp())
                .show();
    }

    /** 尝试打开系统日历 App（让用户设置提醒铃声/音量） */
    private void openCalendarApp() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_APP_CALENDAR);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "请到系统设置里打开「日历」App 设置提醒铃声", Toast.LENGTH_LONG).show();
        }
    }

    private void openBatteryOptimization() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            openAppDetails();
        }
    }

    private void openAppDetails() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "请到系统设置 → 应用 → 日历闹钟 中手动开启", Toast.LENGTH_LONG).show();
        }
    }

    private void showSettings() {
        final android.widget.CheckBox cb = new android.widget.CheckBox(this);
        cb.setText("勿扰时段（深夜只振动、不响铃）");
        cb.setChecked(DndUtil.enabled(this));
        final android.widget.TextView tvTime = new android.widget.TextView(this);
        tvTime.setText("当前时段：" + DndUtil.start(this) + " ~ " + DndUtil.end(this));
        tvTime.setPadding(40, 20, 40, 10);
        // 版本信息：方便确认装的是哪个包
        final android.widget.TextView tvVer = new android.widget.TextView(this);
        tvVer.setText("当前版本：" + versionText());
        tvVer.setPadding(40, 10, 40, 10);
        tvVer.setTextSize(12);
        tvVer.setTextColor(0xFF90A4AE);
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(cb);
        box.addView(tvTime);
        box.addView(tvVer);
        new AlertDialog.Builder(this)
                .setTitle("勿扰时段设置")
                .setView(box)
                .setPositiveButton("保存时段...",
                        (d, w) -> pickDndTimes(cb.isChecked()))
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 版本号文字，如 v3.32（22） */
    private String versionText() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return "v" + pi.versionName + "（" + pi.versionCode + "）";
        } catch (Exception e) {
            return "未知";
        }
    }

    private void pickDndTimes(final boolean enable) {
        final String start0 = DndUtil.start(this);
        final String end0 = DndUtil.end(this);
        int sh = parseInt(start0, 23), sm = parseMin(start0, 0);
        int eh = parseInt(end0, 7), em = parseMin(end0, 0);
        new android.app.TimePickerDialog(this, (v, h, m) -> {
            final String start = pad(h) + ":" + pad(m);
            new android.app.TimePickerDialog(this, (v2, h2, m2) -> {
                String end = pad(h2) + ":" + pad(m2);
                DndUtil.save(this, enable, start, end);
                Toast.makeText(this, "勿扰时段已保存：" + start + " ~ " + end,
                        Toast.LENGTH_SHORT).show();
            }, eh, em, true).show();
        }, sh, sm, true).show();
    }

    private static int parseInt(String hm, int def) {
        if (hm != null && hm.length() >= 2) {
            try { return Integer.parseInt(hm.substring(0, 2)); } catch (Exception ignored) {}
        }
        return def;
    }

    private static int parseMin(String hm, int def) {
        if (hm != null && hm.length() >= 5) {
            try { return Integer.parseInt(hm.substring(3, 5)); } catch (Exception ignored) {}
        }
        return def;
    }

    private static String pad(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }
}
