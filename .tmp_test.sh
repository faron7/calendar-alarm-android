echo "--- case B: with account params ---"
content insert --uri 'content://com.android.calendar/extendedproperties?caller_is_syncadapter=true&account_name=local&account_type=LOCAL' --bind event_id:i:1 --bind name:s:agenda_info --bind value:s:'{"need_alarm":true}'
echo "rc=$?"
echo "--- query ---"
content query --uri content://com.android.calendar/extendedproperties --projection event_id:name:value
