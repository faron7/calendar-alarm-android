package com.bellcalendar.alarm.ui;

import android.content.Context;
import android.content.Intent;

/**
 * 系统铃声选择器（RingtoneManager ACTION_RINGTONE_PICKER）的封装。
 * minSdk 26，直接用字面常量避免版本问题。
 */
public class RingtonePickerHelper {

    public static final String ACTION = "android.intent.action.RINGTONE_PICKER";
    public static final String EXTRA_RINGTONE_TYPE = "android.intent.extra.ringtone.TYPE";
    public static final String EXTRA_RINGTONE_EXISTING_URI = "android.intent.extra.ringtone.EXISTING_URI";
    public static final String EXTRA_RINGTONE_PICKED_URI = "android.intent.extra.ringtone.PICKED_URI";
    public static final String EXTRA_RINGTONE_DEFAULT_URI = "android.intent.extra.ringtone.DEFAULT_URI";

    public static final int TYPE_ALARM = 4; // RingtoneManager.TYPE_ALARM

    public static Intent create(Context c) {
        return new Intent(ACTION);
    }
}
