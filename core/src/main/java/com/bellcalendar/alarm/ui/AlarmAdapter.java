package com.bellcalendar.alarm.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bellcalendar.alarm.R;
import com.bellcalendar.alarm.util.AlarmStore;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 首页提醒列表适配器（从 MainActivity 拆出来，单独维护）。
 * 显示规则：
 *  - 时间取「下一条要响的时间」（全局最小未来值，不按录入顺序）
 *  - 已完成 / 已停用 / 已过期 → 灰色（分组排序由 AlarmStore.sorted 负责）
 *  - 已停用 → 右侧灰色「已停用」标记（排在启用项下面、已完成项上面）
 *  - 每月循环 → 右侧红色标记
 */
public class AlarmAdapter extends RecyclerView.Adapter<AlarmAdapter.VH> {

    public interface OnEdit { void edit(AlarmStore.Alarm a); }

    public interface OnDelete { void del(AlarmStore.Alarm a); }

    private final OnEdit onEdit;
    private final OnDelete onDelete;
    private List<AlarmStore.Alarm> list = Collections.emptyList();

    public AlarmAdapter(OnEdit e, OnDelete d) {
        onEdit = e;
        onDelete = d;
    }

    public void submit(List<AlarmStore.Alarm> l) {
        list = l == null ? Collections.emptyList() : l;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_alarm, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos) {
        AlarmStore.Alarm a = list.get(pos);
        h.tvTitle.setText(a.title);

        long shownAt = AlarmStore.nextTriggerAt(a, System.currentTimeMillis());
        SimpleDateFormat df = new SimpleDateFormat("MM-dd E HH:mm", Locale.CHINA);
        String time = df.format(shownAt);

        h.tvDisabled.setVisibility(!a.active && !a.completed ? View.VISIBLE : View.GONE);

        if (a.completed) {
            // 响完最后一条时间后 triggerAt 会被清 0（RingActivity.onDismiss），
            // 这时再 format 会显示成 1970-01-01 的「01-01 08:00」，只写「已完成」即可
            h.tvTime.setText(shownAt > 0 ? time + " · 已完成" : "已完成");
            h.tvTime.setTextColor(0xFF9E9E9E);
        } else if (!a.active) {
            // 停用：不响铃，时间仅作参考，整体置灰
            h.tvTime.setText(time + " · 已停用");
            h.tvTime.setTextColor(0xFF9E9E9E);
        } else {
            long diff = shownAt - System.currentTimeMillis();
            String when;
            if (diff < 0) {
                when = "已过期未提醒";
                h.tvTime.setTextColor(0xFF9E9E9E);   // 过期 → 灰色（和响过的一起沉底）
            } else if (diff < 3600000) {
                when = String.format(Locale.CHINA, "%.0f 分钟后", diff / 60000.0);
                h.tvTime.setTextColor(0xFFFB8C00);
            } else {
                when = time;
                h.tvTime.setTextColor(0xFF455A64);
            }
            String snoozeTip = a.snoozeTimes > 0 && a.snoozeMin > 0
                    ? " · 再响" + a.snoozeTimes + "次/" + a.snoozeMin + "分" : " · 仅响一次";
            h.tvTime.setText(when + snoozeTip);
        }

        h.tvNote.setText(a.note == null || a.note.isEmpty() ? "" : a.note);
        h.tvMonthly.setVisibility(a.monthly ? View.VISIBLE : View.GONE);

        h.itemView.setOnClickListener(v -> onEdit.edit(a));
        h.itemView.setOnLongClickListener(v -> {
            onDelete.del(a);
            return true;
        });
    }

    @Override
    public int getItemCount() { return list.size(); }

    public static class VH extends RecyclerView.ViewHolder {
        final TextView tvTitle, tvTime, tvNote, tvMonthly, tvDisabled;

        VH(View v) {
            super(v);
            tvTitle = v.findViewById(R.id.tvTitle);
            tvTime = v.findViewById(R.id.tvTime);
            tvNote = v.findViewById(R.id.tvNote);
            tvMonthly = v.findViewById(R.id.tvMonthly);
            tvDisabled = v.findViewById(R.id.tvDisabled);
        }
    }
}
