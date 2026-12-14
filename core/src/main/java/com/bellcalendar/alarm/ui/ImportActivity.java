package com.bellcalendar.alarm.ui;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.spi.ApiBridge;
import com.bellcalendar.alarm.spi.ApiBridges;
import com.bellcalendar.alarm.spi.ApiLock;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;
import com.bellcalendar.alarm.util.SystemCalendarUtil;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 日历接管：读取系统日历未来 N 天的日程，勾选后一键转为强提醒（可提前 N 分钟）。
 */
public class ImportActivity extends AppCompatActivity {

    private static final int REQ_CALENDAR = 300;
    private static final int DAYS = 7;

    /** 与 SystemCalendarUtil.TAG_PREFIX 一致：本 APP 写入系统日历的日程标题前缀 */
    private static final String TAG_PREFIX = "[日历闹钟] ";
    /** 日历标题里「多时间/贪睡再响」后缀，匹配时要去掉 */
    private static final java.util.regex.Pattern SUFFIX_PAT =
            java.util.regex.Pattern.compile("（(?:时间|再响)\\d+）$");

    public static class CalItem {
        public String title;
        public long startMs;
        public CheckBox cb;
        public Spinner spOffset;
    }

    private RecyclerView rv;
    private List<CalItem> items = new ArrayList<>();
    private CalAdapter adapter;
    private ApiBridge.LockOverlay lockOverlay;   // 接口版：AI 操作期间锁定本页（本地版为 null）

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import);
        lockOverlay = ApiBridges.attach(this);

        rv = findViewById(R.id.rv);
        adapter = new CalAdapter(items);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);

        boolean canRead = ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_CALENDAR)
                == PackageManager.PERMISSION_GRANTED;
        boolean canWrite = ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_CALENDAR)
                == PackageManager.PERMISSION_GRANTED;
        String[] need = new String[0];
        if (!canRead && !canWrite) need = new String[]{
                android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR};
        else if (!canRead) need = new String[]{android.Manifest.permission.READ_CALENDAR};
        else if (!canWrite) need = new String[]{android.Manifest.permission.WRITE_CALENDAR};
        if (need.length > 0) {
            ActivityCompat.requestPermissions(this, need, REQ_CALENDAR);
        } else {
            loadEvents();
        }

        findViewById(R.id.btnImport).setOnClickListener(v -> doImport());
        findViewById(R.id.btnRefresh).setOnClickListener(v -> loadEvents());
    }

    @Override
    protected void onDestroy() {
        if (lockOverlay != null) {
            lockOverlay.detach();
            lockOverlay = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (ApiBridges.blockBack(this)) return;
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] p, @NonNull int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (code == REQ_CALENDAR) {
            boolean ok = true;
            for (int r : g) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) loadEvents();
            else Toast.makeText(this, "需要日历读写权限才能导入并托管提醒", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadEvents() {
        items.clear();
        Calendar from = Calendar.getInstance();
        Calendar to = Calendar.getInstance();
        to.add(Calendar.DAY_OF_YEAR, DAYS);

        // 已建好的闹钟集合：标题 + 每个提醒时间 做唯一项。
        // 本 APP 写入系统日历的日程标题带 [日历闹钟] 前缀，命中即视为"已导入过"，从列表里隐藏，
        // 防止同一条日程被反复导入出无数个重复闹钟。
        java.util.Set<String> built = new java.util.HashSet<>();
        for (AlarmStore.Alarm a : AlarmStore.load(this)) {
            for (long t : a.triggerAtList) {
                built.add(a.title + "\u0001" + t);
            }
        }

        Uri uri = CalendarContract.Events.CONTENT_URI;
        String[] proj = {
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.ALL_DAY,
        };
        String sel =                 CalendarContract.Events.DTSTART + " >= ? AND " + CalendarContract.Events.DTSTART + " <= ? AND "
                + CalendarContract.Events.ALL_DAY + " = 0";
        String[] args = {String.valueOf(from.getTimeInMillis()), String.valueOf(to.getTimeInMillis())};
        String sort = CalendarContract.Events.DTSTART + " ASC";

        int hidden = 0;
        try (Cursor cur = getContentResolver().query(uri, proj, sel, args, sort)) {
            SimpleDateFormat df = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
            if (cur != null) {
                int iTitle = cur.getColumnIndex(CalendarContract.Events.TITLE);
                int iStart = cur.getColumnIndex(CalendarContract.Events.DTSTART);
                while (cur.moveToNext()) {
                    String rawTitle = cur.getString(iTitle);
                    long startMs = cur.getLong(iStart);
                    // 本 APP 创建的日程：去掉前缀与「时间N/再响N」后缀后与本地闹钟比对
                    if (rawTitle != null && rawTitle.startsWith(TAG_PREFIX)) {
                        String base = SUFFIX_PAT.matcher(rawTitle.substring(TAG_PREFIX.length())).replaceAll("");
                        if (built.contains(base + "\u0001" + startMs)) {
                            hidden++;
                            continue;   // 已建好闹钟的日程，导入列表里不可见
                        }
                    }
                    CalItem it = new CalItem();
                    it.title = rawTitle == null ? "（无标题）" : rawTitle;
                    it.startMs = startMs;
                    items.add(it);
                }
            }
        } catch (Exception e) {
            Toast.makeText(this, "读取日历失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
        adapter.notifyDataSetChanged();
        if (items.isEmpty()) {
            Toast.makeText(this, hidden > 0
                    ? "未来 " + DAYS + " 天内的日程都已建好闹钟，无需重复导入"
                    : "未来 " + DAYS + " 天内没有带时间的日程", Toast.LENGTH_SHORT).show();
        }
    }

    private void doImport() {
        // AI 正在通过接口写数据时，手机端不许同时导入（会互相覆盖）
        if (ApiLock.isLocked()) {
            Toast.makeText(this, "AI 正在通过接口操作，手机端暂时锁定，稍后再导入",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        int count = 0;
        for (CalItem it : items) {
            if (it.cb == null || !it.cb.isChecked()) continue;
            int offsetMin = offsetOf(it.spOffset);
            long triggerAt = it.startMs - offsetMin * 60000L;
            AlarmStore.Alarm a = new AlarmStore.Alarm(0, it.title, triggerAt, "来自日历", 0, 0, "", true, true);
            if (SystemCalendarUtil.hasWritePermission(this)) {
                a.calEventIds = SystemCalendarUtil.writeAlarm(this, a);
            }
            AlarmStore.save(this, a);
            AlarmScheduler.schedule(this, a);
            count++;
        }
        String msg = count > 0
                ? "已导入 " + count + " 条强提醒并同步到系统日历（关掉APP到点也会响；贪睡可在列表里点开设置）"
                : "还没勾选任何日程";
        new AlertDialog.Builder(this)
                .setTitle("导入完成")
                .setMessage(msg)
                .setPositiveButton("好的", null)
                .show();
    }

    private static int[] OFFSETS = {0, 5, 10, 15, 30};

    private static int offsetOf(Spinner sp) {
        return OFFSETS[sp.getSelectedItemPosition()];
    }

    static class CalAdapter extends RecyclerView.Adapter<CalAdapter.VH> {
        private final List<CalItem> items;
        CalAdapter(List<CalItem> l) { items = l; }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_import, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            CalItem it = items.get(pos);
            ((TextView) h.itemView.findViewById(R.id.tvTitle)).setText(it.title);
            SimpleDateFormat df = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
            ((TextView) h.itemView.findViewById(R.id.tvTime)).setText(df.format(it.startMs));
            it.cb = h.itemView.findViewById(R.id.cbPick);
            it.spOffset = h.itemView.findViewById(R.id.spOffset);
            ArrayAdapter<String> ad = new ArrayAdapter<>(h.itemView.getContext(),
                    android.R.layout.simple_spinner_dropdown_item,
                    new String[]{"到点提醒", "提前5分钟", "提前10分钟", "提前15分钟", "提前30分钟"});
            it.spOffset.setAdapter(ad);
        }

        @Override
        public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            VH(View v) { super(v); }
        }
    }
}
