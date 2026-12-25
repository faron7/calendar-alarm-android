package com.bellcalendar.alarm.ui;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.spi.ApiBridge;
import com.bellcalendar.alarm.spi.ApiBridges;
import com.bellcalendar.alarm.spi.ApiLock;
import com.bellcalendar.alarm.spi.UpdateBridges;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.DndUtil;
import com.bellcalendar.alarm.util.SystemCalendarUtil;

import androidx.core.app.ActivityCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 新建/编辑提醒：定死日期时间，贪睡间隔/次数、铃声、振动可配；
 * 勾选「每月循环」后，每月同一天同一时间重复响（本地闹钟 + 系统日历双通道）。
 */
public class EditActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "alarm_id";

    private AlarmStore.Alarm alarm;
    private EditText etTitle, etNote;
    private Button btnRingtone;
    private CheckBox cbActive, cbVibrate, cbMonthly, cbImportant;
    private Button btnResetDelete;
    private View btnBack;   // Footer「返回」
    private TextView tvPageTitle;
    private LinearLayout timeRows;   // 提醒时间行容器（0~5 行，新建页默认空）
    private boolean isNew;   // true=新建页（只显示重置），false=编辑页（显示删除）
    private Spinner spSnooze, spSnoozeTimes;
    private String ringUri = "";
    private ApiBridge.LockOverlay lockOverlay;   // 接口版：AI 操作中盖在本页上的遮罩（本地版为 null）
    private String openedFingerprint = "";   // 打开本页时的提醒快照，用于发现「保存前被 AI 改过」

    private static final int REQ_RINGTONE = 2001;
    private static final int REQ_EXACT = 2002;
    private static final int REQ_CALENDAR_WRITE = 2003;

    // 贪睡间隔：0=从不（只响一次）
    private final int[] snoozeOpts = {0, 5, 10, 15, 30, 60};
    // 贪睡次数：0=从不，1~5
    private final int[] snoozeTimesOpts = {0, 1, 2, 3, 4, 5};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_edit);
        lockOverlay = ApiBridges.attach(this);   // 接口版：AI 操作期间锁定本页（本地版为 null）

        long id = getIntent().getLongExtra(EXTRA_ID, -1);
        alarm = (id > 0) ? AlarmStore.get(this, id) : null;
        isNew = (alarm == null);   // 新建页 vs 编辑页
        if (alarm == null) {
            alarm = new AlarmStore.Alarm(0, "", 0L, "", 0, 0, "", true, true);
        } else {
            ringUri = alarm.ringUri == null ? "" : alarm.ringUri;
            openedFingerprint = fingerprint(alarm);   // 记下打开时的样子
        }

        etTitle = findViewById(R.id.etTitle);
        etNote = findViewById(R.id.etNote);
        timeRows = findViewById(R.id.timeRows);
        btnRingtone = findViewById(R.id.btnRingtone);
        cbActive = findViewById(R.id.cbActive);
        cbVibrate = findViewById(R.id.cbVibrate);
        cbMonthly = findViewById(R.id.cbMonthly);
        cbImportant = findViewById(R.id.cbImportant);
        spSnooze = findViewById(R.id.spSnooze);
        spSnoozeTimes = findViewById(R.id.spSnoozeTimes);
        btnResetDelete = findViewById(R.id.btnResetDelete);
        btnBack = findViewById(R.id.btnBack);
        tvPageTitle = findViewById(R.id.tvPageTitle);

        // 新建页显示「重置」（没有旧数据可删）；编辑页显示「删除」
        btnResetDelete.setText(isNew ? "重置" : "删除");
        tvPageTitle.setText(isNew ? "新建提醒" : "编辑提醒");
        // 新建页：一条时间都不显示（Alarm 构造函数会把 triggerAt=0 塞进列表，这里必须传 null）
        seedTimeRows(isNew ? null : alarm.triggerAtList);

        etTitle.setText(alarm.title == null ? "" : alarm.title);
        etNote.setText(alarm.note == null ? "" : alarm.note);
        cbActive.setChecked(alarm.active);   // 新建默认勾选（构造器传 true），编辑时显示当前启用状态
        cbVibrate.setChecked(alarm.vibrate);
        cbMonthly.setChecked(alarm.monthly);
        cbImportant.setChecked(alarm.important);   // 默认（新建/老数据）为 true：重要提醒
        btnRingtone.setText((ringUri.isEmpty() ? "系统默认闹铃" : "已选铃声（点我换）"));

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, snoozeLabels());
        spSnooze.setAdapter(adapter);
        spSnooze.setSelection(indexOf(snoozeOpts, alarm.snoozeMin));

        ArrayAdapter<String> timesAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, snoozeTimesLabels());
        spSnoozeTimes.setAdapter(timesAdapter);
        spSnoozeTimes.setSelection(indexOf(snoozeTimesOpts, alarm.snoozeTimes));

        // ★ 联动（整体策略）：间隔和次数必须同为「从不」或同为「非从不」。
        //   任一个选「从不」→ 另一个强制回「从不」；任一个选非「从不」→ 另一个若为「从不」则补默认值。
        spSnooze.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (pos == 0) {
                    spSnoozeTimes.setSelection(0);               // 间隔从不 → 次数也从不
                } else if (spSnoozeTimes.getSelectedItemPosition() == 0) {
                    spSnoozeTimes.setSelection(1);                // 间隔非从不 → 次数至少 1
                }
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        spSnoozeTimes.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (pos == 0) {
                    spSnooze.setSelection(0);                     // 次数从不 → 间隔也从不
                } else if (spSnooze.getSelectedItemPosition() == 0) {
                    spSnooze.setSelection(2);                     // 次数非从不 → 间隔回默认 10 分钟
                }
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        btnRingtone.setOnClickListener(v -> pickRingtone());
        findViewById(R.id.btnSave).setOnClickListener(v -> save());
        btnResetDelete.setOnClickListener(v -> {
            if (isNew) confirmReset();
            else confirmDelete();
        });
        btnBack.setOnClickListener(v -> finish());
        // Header 右上角三个按钮（与首页统一）：从日历导入 / 勿扰时段 / 关于
        findViewById(R.id.btnImport).setOnClickListener(v ->
                startActivity(new Intent(this, ImportActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(v -> showSettings());
        findViewById(R.id.btnAbout).setOnClickListener(v -> showAbout());
        findViewById(R.id.btnAddTime).setOnClickListener(v -> pickDateTimeForNew());
    }

    @Override
    protected void onDestroy() {
        if (lockOverlay != null) {
            lockOverlay.detach();
            lockOverlay = null;
        }
        super.onDestroy();
    }

    /** AI 正在通过接口操作时不许退回列表（退了接口即失效，AI 的操作会中断） */
    @Override
    public void onBackPressed() {
        if (ApiBridges.blockBack(this)) return;
        super.onBackPressed();
    }

    /** 提醒的状态指纹：标题/备注/时间/循环/贪睡/铃声，用来判断「打开本页后是否被 AI 改过」 */
    private static String fingerprint(AlarmStore.Alarm a) {
        if (a == null) return "";
        StringBuilder b = new StringBuilder();
        b.append(a.title == null ? "" : a.title).append('|')
                .append(a.note == null ? "" : a.note).append('|')
                .append(a.monthly ? 1 : 0).append('|')
                .append(a.active ? 1 : 0).append('|')
                .append(a.snoozeMin).append('|')
                .append(a.snoozeTimes).append('|')
                .append(a.vibrate ? 1 : 0).append('|')
                .append(a.important ? 1 : 0).append('|')
                .append(a.ringUri == null ? "" : a.ringUri).append('|');
        if (a.triggerAtList != null) {
            for (Long t : a.triggerAtList) b.append(t).append(',');
        }
        return b.toString();
    }

    /** 回填已有提醒的时间行；新建页默认一行都不显示；0/非法时间一律过滤（不会出现 1970） */
    private void seedTimeRows(List<Long> times) {
        timeRows.removeAllViews();
        if (times == null || times.isEmpty()) return;
        for (Long t : times) {
            if (t == null || t <= 0) continue;
            addTimeRow(t);
        }
    }

    private String[] snoozeLabels() {
        String[] labels = new String[snoozeOpts.length];
        for (int i = 0; i < snoozeOpts.length; i++) {
            labels[i] = snoozeOpts[i] == 0 ? "从不（只响一次）" : snoozeOpts[i] + " 分钟";
        }
        return labels;
    }

    private String[] snoozeTimesLabels() {
        String[] labels = new String[snoozeTimesOpts.length];
        for (int i = 0; i < snoozeTimesOpts.length; i++) {
            labels[i] = snoozeTimesOpts[i] == 0 ? "从不（只响一次）" : snoozeTimesOpts[i] + " 次";
        }
        return labels;
    }

    private int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) if (arr[i] == v) return i;
        return 0;
    }

    /** 添加一个提醒时间行（最多 5 行）：整行显示年月日时分，短按编辑，长按删除 */
    private void addTimeRow(long t) {
        if (t <= 0) return;   // 兜底：0/非法时间不显示行（避免 1970-01-01 这种占位值）
        if (timeRows.getChildCount() >= 5) {
            Toast.makeText(this, "最多 5 个提醒时间", Toast.LENGTH_SHORT).show();
            return;
        }
        // 用固定样式的 XML 行（深色文字 + 浅灰底），不依赖主题里 Button 的默认样式
        View row = getLayoutInflater().inflate(R.layout.item_time_row, timeRows, false);
        TextView tvTime = row.findViewById(R.id.tvRowTime);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        row.setTag(t);
        tvTime.setText(fmtFull(t));

        // 短按整行 → 弹日期时间选择器改这一行
        row.setOnClickListener(v -> pickDateTimeForRow(row));

        // 长按整行 → 弹确认框删除
        row.setOnLongClickListener(v -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("删除这个提醒时间？")
                    .setMessage("「" + fmtFull((Long) row.getTag()) + "」将从这条提醒中移除。")
                    .setPositiveButton("删除", (d, w) -> {
                        timeRows.removeView(row);
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return true;
        });

        timeRows.addView(row);
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    /** 点「+」：弹日期选择 → 时间选择 → 加一行 */
    private void pickDateTimeForNew() {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DAY_OF_YEAR, 1);
        c.set(Calendar.HOUR_OF_DAY, 9);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        new DatePickerDialog(this, (view, y, m, d) -> {
            Calendar c2 = Calendar.getInstance();
            c2.set(Calendar.YEAR, y);
            c2.set(Calendar.MONTH, m);
            c2.set(Calendar.DAY_OF_MONTH, d);
            new TimePickerDialog(EditActivity.this, (v2, hour, min) -> {
                c2.set(Calendar.HOUR_OF_DAY, hour);
                c2.set(Calendar.MINUTE, min);
                c2.set(Calendar.SECOND, 0);
                addTimeRow(c2.getTimeInMillis());
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    /** 点某行时间 → 弹日期时间选择器，改该行 */
    private void pickDateTimeForRow(View row) {
        long t = (Long) row.getTag();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        new DatePickerDialog(this, (view, y, m, d) -> {
            Calendar c2 = Calendar.getInstance();
            c2.set(Calendar.YEAR, y);
            c2.set(Calendar.MONTH, m);
            c2.set(Calendar.DAY_OF_MONTH, d);
            new TimePickerDialog(EditActivity.this, (v2, hour, min) -> {
                c2.set(Calendar.HOUR_OF_DAY, hour);
                c2.set(Calendar.MINUTE, min);
                c2.set(Calendar.SECOND, 0);
                long nt = c2.getTimeInMillis();
                row.setTag(nt);
                TextView tv = row.findViewById(R.id.tvRowTime);
                tv.setText(fmtFull(nt));
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    /** 时间行显示：2026-12-12 09:00（年月日 时分） */
    private String fmtFull(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ms));
    }

    private void pickRingtone() {
        Intent i = RingtonePickerHelper.create(this);
        i.putExtra(RingtonePickerHelper.EXTRA_RINGTONE_TYPE, RingtonePickerHelper.TYPE_ALARM);
        i.putExtra(RingtonePickerHelper.EXTRA_RINGTONE_EXISTING_URI,
                ringUri.isEmpty() ? null : Uri.parse(ringUri));
        startActivityForResult(i, REQ_RINGTONE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_RINGTONE && resultCode == RESULT_OK && data != null) {
            Uri u = data.getParcelableExtra(RingtonePickerHelper.EXTRA_RINGTONE_PICKED_URI);
            ringUri = (u == null) ? "" : u.toString();
            btnRingtone.setText(ringUri.isEmpty() ? "系统默认闹铃" : "已选铃声（点我换）");
        }
    }

    private void save() {
        // ============ 校验 1：事项名称必填 ============
        String title = etTitle.getText().toString().trim();
        if (TextUtils.isEmpty(title)) {
            etTitle.requestFocus();
            Toast.makeText(this, "请填写事项名称", Toast.LENGTH_SHORT).show();
            return;
        }
        if (title.length() > 30) {
            etTitle.requestFocus();
            Toast.makeText(this, "事项名称最多 30 个字", Toast.LENGTH_SHORT).show();
            return;
        }

        // ============ 校验 2：至少一个提醒时间 ============
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < timeRows.getChildCount(); i++) {
            Object tag = timeRows.getChildAt(i).getTag();
            if (tag instanceof Long) times.add((Long) tag);
        }
        if (times.isEmpty()) {
            Toast.makeText(this, "请至少添加一个提醒时间（点下方「+ 添加提醒时间」）",
                    Toast.LENGTH_LONG).show();
            return;
        }

        // ============ 校验 3：提醒时间不能重复 ============
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (Long t : times) {
            if (!seen.add(t)) {
                Toast.makeText(this, "有重复的提醒时间，请修改或长按删除重复项",
                        Toast.LENGTH_LONG).show();
                return;
            }
        }

        // ============ 校验 4：数量上限（兜底，正常加不到第 6 行） ============
        if (times.size() > 5) {
            Toast.makeText(this, "最多只能设 5 个提醒时间", Toast.LENGTH_SHORT).show();
            return;
        }

        // ============ 校验 5：AI 正在通过接口操作 → 手机端不许写（防同时改） ============
        if (ApiLock.isLocked()) {
            Toast.makeText(this, "AI 正在通过接口修改日程，手机端暂时锁定。\n"
                    + "等它完成（或点遮罩上的「结束 AI 会话」）再保存", Toast.LENGTH_LONG).show();
            return;
        }

        // ============ 校验 6：打开本页后这条被 AI 改过/删过（防覆盖） ============
        if (!isNew && alarm.id > 0) {
            AlarmStore.Alarm fresh = AlarmStore.get(this, alarm.id);
            if (fresh == null) {
                new android.app.AlertDialog.Builder(this)
                        .setTitle("这条提醒已被删除")
                        .setMessage("你编辑期间，接口（AI）把这条提醒删掉了。\n\n"
                                + "继续保存会按你现在的填写重新建一条。")
                        .setPositiveButton("重新建一条", (d, w) -> saveWithPastCheck(title, times))
                        .setNegativeButton("放弃", (d, w) -> finish())
                        .show();
                return;
            }
            if (!openedFingerprint.equals(fingerprint(fresh))) {
                new android.app.AlertDialog.Builder(this)
                        .setTitle("这条提醒刚被 AI 改过")
                        .setMessage("打开本页之后，接口（AI）修改了这条提醒。\n\n"
                                + "继续保存会用你现在的填写覆盖 AI 的改动；想先看 AI 改了什么，就放弃并返回列表。")
                        .setPositiveButton("用我的内容覆盖", (d, w) -> saveWithPastCheck(title, times))
                        .setNegativeButton("放弃保存", null)
                        .show();
                return;
            }
        }

        saveWithPastCheck(title, times);
    }

    /** 含过去日期先弹确认框（新建/修改文案不同），确认后按原日期落库；无过去日期直接落库 */
    private void saveWithPastCheck(String title, List<Long> times) {
        long nowCheck = System.currentTimeMillis();
        boolean hasPast = false;
        for (Long t : times) {
            if (t < nowCheck) { hasPast = true; break; }
        }
        if (!hasPast) {
            doSave(title, times);
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("包含过去的日期")
                .setMessage(isNew
                        ? "本次添加的日程包含过去的日期，确认添加吗？\n\n"
                            + "确认后将按所填日期建立，该日程显示为「已过期」，不会响铃。"
                        : "本次修改的日程包含过去的日期，确认修改吗？\n\n"
                            + "确认后将按所填日期保存，该日程显示为「已过期」，不会响铃。")
                .setPositiveButton(isNew ? "确认添加" : "确认修改", (d, w) -> doSave(title, times))
                .setNegativeButton("返回修改", null)
                .show();
    }

    /** 校验（含过去日期确认）全部通过后真正落库：闹钟 + 系统日历 + 小组件三通道一起更新 */
    private void doSave(String title, List<Long> times) {
        alarm.title = title;
        alarm.note = etNote.getText().toString().trim();
        alarm.triggerAtList = times;
        alarm.triggerAt = times.get(0);
        int snoozeMin = snoozeOpts[spSnooze.getSelectedItemPosition()];
        int snoozeTimes = snoozeTimesOpts[spSnoozeTimes.getSelectedItemPosition()];
        // 联动兜底：有一个是「从不」，两个都得是「从不」（只响一次）
        if (snoozeMin == 0 || snoozeTimes == 0) {
            snoozeMin = 0;
            snoozeTimes = 0;
        }
        alarm.snoozeMin = snoozeMin;
        alarm.snoozeTimes = snoozeTimes;
        alarm.ringUri = ringUri;
        alarm.vibrate = cbVibrate.isChecked();
        alarm.active = cbActive.isChecked();   // 启用开关：关掉则只存数据、不排闹钟、不进系统日历
        alarm.monthly = cbMonthly.isChecked();
        alarm.important = cbImportant.isChecked();   // 决定系统日历里那条日程的「重要提醒」开关
        alarm.completed = false;

        // v1.19：不再顺延过去的时间——按用户确认的原日期保存。
        //   过去的时间不注册闹钟（见 AlarmScheduler.schedule）、不写系统日历提醒（见 SystemCalendarUtil），
        //   列表页据 nextTriggerAt 显示为「已过期」。
        // 兼容字段取「下一条要到的时间」：多个时间按录入顺序存，不保证升序；全过去时取最晚那条仍为过去值
        alarm.triggerAt = AlarmStore.nextTriggerAt(alarm, System.currentTimeMillis());

        // Android 12+ 精确闹钟权限
        if (android.os.Build.VERSION.SDK_INT >= 31 && !AlarmScheduler.canExact(this)) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("需要精确闹钟权限")
                    .setMessage("系统闹钟必须走精确闹钟通道才能到点响，请在设置里允许「日历闹钟」使用精确闹钟。")
                    .setPositiveButton("去设置", (d, w) -> AlarmScheduler.openExactSettings(this))
                    .setNegativeButton("先不设", null)
                    .show();
            return;
        }

        // ★ 启用开关决定「闹钟 + 系统日历」两通道是否写入：
        //   停用：只存数据，取消本地闹钟，并删掉这条之前可能存在的系统日历日程（新建时没有则无操作）
        //   启用：排本地闹钟 + 同步系统日历（更新时先删旧事件）；无日历权限也不阻塞本地保存
        String oldIds = alarm.calEventIds;
        if (alarm.active) {
            if (SystemCalendarUtil.hasWritePermission(this)) {
                alarm.calEventIds = SystemCalendarUtil.updateAlarm(this, alarm, oldIds);
            } else {
                // 首次保存，申请写日历权限；授权回调里补写系统日历
                ActivityCompat.requestPermissions(this,
                        new String[]{android.Manifest.permission.WRITE_CALENDAR},
                        REQ_CALENDAR_WRITE);
            }
            AlarmScheduler.schedule(this, alarm);
        } else {
            AlarmScheduler.cancel(this, alarm.id);
            SystemCalendarUtil.deleteForAlarm(this, alarm);
            alarm.calEventIds = "";
        }

        AlarmStore.save(this, alarm);
        String saveTip = !alarm.active ? "\n（已停用：不会响，也不进系统日历）"
                : (alarm.calEventIds.isEmpty() ? "\n（未授权日历，关APP后可能不响）"
                   : "\n（已同步系统日历，关APP也响）");
        Toast.makeText(this, "已保存：" + fmtFull(alarm.triggerAt) + saveTip,
                Toast.LENGTH_LONG).show();
        com.bellcalendar.alarm.widget.AlarmWidget.updateAll(this);
        setResult(RESULT_OK);
        finish();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (code == REQ_CALENDAR_WRITE && g.length > 0
                && g[0] == PackageManager.PERMISSION_GRANTED) {
            // 用户刚授权：仅「启用」的提醒补写进系统日历；停用的一条都不写
            if (alarm.active) {
                String ids = SystemCalendarUtil.writeAlarm(this, alarm);
                alarm.calEventIds = ids;
                AlarmStore.save(this, alarm);
            } else {
                alarm.calEventIds = "";
            }
            com.bellcalendar.alarm.widget.AlarmWidget.updateAll(this);
        }
    }

    /** 编辑页「删除」：弹确认框，确认后才真正删除 */
    private void confirmDelete() {
        if (ApiLock.isLocked()) {
            Toast.makeText(this, "AI 正在通过接口操作，手机端暂时锁定，稍后再删",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("删除这条提醒？")
                .setMessage("删除后系统日历里的对应日程也会一并删除，不可恢复。")
                .setPositiveButton("删除", (d, w) -> {
                    if (alarm.id > 0) {
                        AlarmScheduler.cancel(this, alarm.id);
                        SystemCalendarUtil.deleteForAlarm(this, alarm);
                        AlarmStore.delete(this, alarm.id);
                    }
                    com.bellcalendar.alarm.widget.AlarmWidget.updateAll(this);
                    setResult(RESULT_OK);
                    finish();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 新建页「重置」：弹确认框，确认后把所有字段清回默认值 */
    private void confirmReset() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("重置表单？")
                .setMessage("名称、备注、时间、贪睡、铃声等全部清回默认值。")
                .setPositiveButton("重置", (d, w) -> {
                    etTitle.setText("");
                    etNote.setText("");
                    seedTimeRows(null);   // 清空所有时间行
                    spSnooze.setSelection(0);          // 间隔：从不
                    spSnoozeTimes.setSelection(0);     // 次数：从不
                    cbActive.setChecked(true);         // 启用：默认勾选
                    cbVibrate.setChecked(true);
                    cbMonthly.setChecked(false);
                    cbImportant.setChecked(true);
                    ringUri = "";
                    btnRingtone.setText("系统默认闹铃");
                    Toast.makeText(this, "已重置", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== Header 右上角三按钮（与首页统一） ====================

    /** 勿扰时段设置：与首页 showSettings 相同逻辑 */
    private void showSettings() {
        final android.widget.CheckBox cb = new android.widget.CheckBox(this);
        cb.setText("勿扰时段（深夜只振动、不响铃）");
        cb.setChecked(DndUtil.enabled(this));
        final android.widget.TextView tvTime = new android.widget.TextView(this);
        tvTime.setText("当前时段：" + DndUtil.start(this) + " ~ " + DndUtil.end(this));
        tvTime.setPadding(40, 20, 40, 10);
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
        new android.app.AlertDialog.Builder(this)
                .setTitle("勿扰时段设置")
                .setView(box)
                .setPositiveButton("保存时段...",
                        (d, w) -> pickDndTimes(cb.isChecked()))
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 关于：与首页 showAbout 相同逻辑（作者信息、版本号、检查更新、许可证） */
    private static final String PROJECT_URL = "https://github.com/faron7/calendar-alarm-android";

    private void showAbout() {
        View box = getLayoutInflater().inflate(R.layout.dialog_about, null);
        ((TextView) box.findViewById(R.id.tvAboutVer)).setText(versionText());
        box.findViewById(R.id.tvAboutEdition)
                .setVisibility(ApiBridges.get() != null ? View.VISIBLE : View.GONE);
        box.findViewById(R.id.tvAboutGithub).setOnClickListener(v -> openUrl(PROJECT_URL));
        box.findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> {
            if (UpdateBridges.available()) {
                UpdateBridges.check(this, false);
            } else {
                openUrl(PROJECT_URL + "/releases");
            }
        });
        box.findViewById(R.id.btnLicense).setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            try (java.io.InputStream in = getResources().openRawResource(R.raw.license);
                 java.io.BufferedReader br = new java.io.BufferedReader(
                         new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            } catch (Exception ignored) {}
            new android.app.AlertDialog.Builder(this)
                    .setTitle("开源许可（MIT）")
                    .setMessage(sb.toString())
                    .setPositiveButton("好的", null)
                    .show();
        });
        new android.app.AlertDialog.Builder(this)
                .setView(box)
                .show();
    }

    /** 勿扰时段起止时间选择（两个 TimePickerDialog 串联） */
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

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "没有找到可用的浏览器\n" + url, Toast.LENGTH_LONG).show();
        }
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

    private static String pad(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }
}
