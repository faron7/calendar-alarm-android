package com.bellcalendar.alarm.ui;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.spi.ApiBridge;
import com.bellcalendar.alarm.spi.ApiBridges;
import com.bellcalendar.alarm.spi.UpdateBridges;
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
    private Button btnApi;          // 接口版专属：生成给 AI 的连接信息（本地版直接隐藏）
    private AlarmAdapter adapter;
    private ApiBridge.LockOverlay lockOverlay;   // 接口版：AI 操作中盖在界面上的遮罩，本地版为 null

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        IconUpdater.update(this);   // 冷启动即刷新桌面图标日期（华为 launcher 有缓存，靠多调用点兜底）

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

        View fabAdd = findViewById(R.id.fabAdd);
        // 添加按钮位置：基础 20dp 边距之外，先上移 1/9 屏高，再往上 1/7 屏高
        ViewGroup.MarginLayoutParams fabLp = (ViewGroup.MarginLayoutParams) fabAdd.getLayoutParams();
        int h = getResources().getDisplayMetrics().heightPixels;
        fabLp.bottomMargin = dp(20) + h / 9 + h / 7;
        fabAdd.setLayoutParams(fabLp);
        fabAdd.setOnClickListener(v ->
                startActivity(new Intent(this, EditActivity.class)));
        findViewById(R.id.btnImport).setOnClickListener(v ->
                startActivity(new Intent(this, ImportActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(v -> showSettings());
        findViewById(R.id.btnAbout).setOnClickListener(v -> showAbout());
        findViewById(R.id.btnKeepAlive).setOnClickListener(v -> showCalendarHostGuide());
        findViewById(R.id.btnWidgetTip).setOnClickListener(v ->
                Toast.makeText(this, "长按桌面空白处 → 添加「日历闹钟」小组件，可看到下一条提醒",
                        Toast.LENGTH_SHORT).show());

        setupApiEntry();   // 接口版：把入口交给 app-ai；本地版隐藏
        lockOverlay = ApiBridges.attach(this);   // 接口版：AI 操作期间锁定界面（本地版为 null）

        // 接口版启动时静默检查一次新版本（内部有节流 + 失败静默）；本地版未注册桥，此处无效果
        UpdateBridges.check(this, true);

        // 开机自动检查发现新版本 → 用户点通知跳回来，直接弹出更新对话框（手动模式：给反馈）
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_SHOW_UPDATE, false)
                && UpdateBridges.available()) {
            UpdateBridges.check(this, false);
        }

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
        ApiBridge bridge = ApiBridges.get();
        if (bridge != null) bridge.onHostResume(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 接口仍可运行（密钥不变），但界面不在前台时不再回调刷新
        ApiBridge bridge = ApiBridges.get();
        if (bridge != null) bridge.onHostPause(this);
    }

    @Override
    protected void onDestroy() {
        // 先拆遮罩，避免窗口泄漏与监听器持有已销毁的界面
        if (lockOverlay != null) {
            lockOverlay.detach();
            lockOverlay = null;
        }
        super.onDestroy();
    }

    /** AI 正在通过接口操作时不许退出（退了接口就失效，手里的操作会中断） */
    @Override
    public void onBackPressed() {
        if (ApiBridges.blockBack(this)) return;
        super.onBackPressed();
    }

    // ==================== 接口版入口 ====================

    /**
     * 首页的「接口服务」按钮只属于接口版（app-ai）。
     * core 不知道它长什么样、点了干什么——把按钮交给桥，接口版自己接管；
     * 本地版没有桥，这里就把按钮和「接口版」标识一起隐藏。
     */
    private void setupApiEntry() {
        btnApi = findViewById(R.id.btnApi);
        final View badge = findViewById(R.id.tvEdition);
        ApiBridge bridge = ApiBridges.get();
        if (bridge == null) {
            btnApi.setVisibility(View.GONE);
            badge.setVisibility(View.GONE);
            return;
        }
        badge.setVisibility(View.VISIBLE);
        btnApi.setVisibility(View.VISIBLE);
        bridge.bindEntry(this, btnApi, badge, this::render);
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

    /** dp → px */
    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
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

    // ==================== 关于：作者 / 项目主页 / 联系方式 ====================

    private static final String PROJECT_URL = "https://github.com/faron7/calendar-alarm-android";
    /** 开机自动检查发现新版本后，用户点通知回到本界面时置 true，直接弹出更新对话框 */
    public static final String EXTRA_SHOW_UPDATE = "show_update";

    /** 顶部「i」按钮：作者信息、项目地址、联系方式、版本号 */
    private void showAbout() {
        View box = getLayoutInflater().inflate(R.layout.dialog_about, null);
        ((TextView) box.findViewById(R.id.tvAboutVer)).setText(versionText());
        // 点地址直接跳浏览器。本地版没有 INTERNET 权限也能开——那是浏览器在联网，不是本应用。
        box.findViewById(R.id.tvAboutGithub).setOnClickListener(v -> openProjectPage());

        // 检查更新：接口版走桥（检查+下载+安装），本地版无网络权限 → 打开浏览器到 Releases 页
        box.findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> {
            if (UpdateBridges.available()) {
                UpdateBridges.check(this, false);
            } else {
                openReleasesPage();
            }
        });

        // 开源许可全文（MIT）：APK 内置 LICENSE 副本，满足「所有副本须含许可声明」
        box.findViewById(R.id.btnLicense).setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            try (java.io.InputStream in = getResources().openRawResource(R.raw.license);
                 java.io.BufferedReader br = new java.io.BufferedReader(
                         new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            } catch (Exception ignored) {}
            new AlertDialog.Builder(this)
                    .setTitle("开源许可（MIT）")
                    .setMessage(sb.toString())
                    .setPositiveButton("知道了", null)
                    .show();
        });

        new AlertDialog.Builder(this)
                .setView(box)
                .setPositiveButton("打开项目主页", (d, w) -> openProjectPage())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openProjectPage() {
        openUrl(PROJECT_URL);
    }

    /** 本地版检查更新的降级动作：让浏览器去 GitHub Releases 页看最新版（联网的是浏览器） */
    private void openReleasesPage() {
        openUrl(PROJECT_URL + "/releases");
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "没有找到可用的浏览器\n" + url, Toast.LENGTH_LONG).show();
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
