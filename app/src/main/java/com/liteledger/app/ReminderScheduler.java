package com.liteledger.app;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class ReminderScheduler {

    public static final String PREF_NAME = "liteledger_reminders";
    public static final String KEY_JSON = "reminders_json";
    public static final String KEY_ALARM_IDS = "scheduled_alarm_ids";
    public static final String KEY_LAST_REC_DATE = "last_record_date";

    public static final String CH_TASK = "liteledger_task_remind";
    public static final String CH_DAILY = "liteledger_daily_ledger";
    public static final int DAILY_REQ_CODE = 99001;

    public static void ensureChannels(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CH_TASK) == null) {
            NotificationChannel chTask = new NotificationChannel(CH_TASK, "待办到点提醒", NotificationManager.IMPORTANCE_HIGH);
            chTask.setDescription("待办事项到期通知提醒");
            nm.createNotificationChannel(chTask);
        }
        if (nm.getNotificationChannel(CH_DAILY) == null) {
            NotificationChannel chDaily = new NotificationChannel(CH_DAILY, "每日记账提醒", NotificationManager.IMPORTANCE_DEFAULT);
            chDaily.setDescription("当天未记账时按设定时间温和提醒");
            nm.createNotificationChannel(chDaily);
        }
    }

    public static void syncFromJson(Context ctx, String jsonStr) {
        if (ctx == null || jsonStr == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_JSON, jsonStr).apply();
        rescheduleFromPrefs(ctx);
    }

    public static void rescheduleFromPrefs(Context ctx) {
        if (ctx == null) return;
        ensureChannels(ctx);
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String jsonStr = sp.getString(KEY_JSON, "");
        if (jsonStr == null || jsonStr.isEmpty()) return;

        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Set<String> oldIds = sp.getStringSet(KEY_ALARM_IDS, new HashSet<>());
        if (oldIds != null) {
            for (String codeStr : oldIds) {
                try {
                    int rc = Integer.parseInt(codeStr);
                    PendingIntent pi = PendingIntent.getBroadcast(
                            ctx, rc, new Intent(ctx, ReminderReceiver.class),
                            PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
                    if (pi != null) {
                        am.cancel(pi);
                        pi.cancel();
                    }
                } catch (Exception ignored) { }
            }
        }

        PendingIntent oldDaily = PendingIntent.getBroadcast(
                ctx, DAILY_REQ_CODE, new Intent(ctx, ReminderReceiver.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (oldDaily != null) {
            am.cancel(oldDaily);
            oldDaily.cancel();
        }

        Set<String> nextIds = new HashSet<>();
        try {
            JSONObject root = new JSONObject(jsonStr);
            String lastRecDate = root.optString("lastRecordDate", "");
            sp.edit().putString(KEY_LAST_REC_DATE, lastRecDate).apply();

            long now = System.currentTimeMillis();
            JSONArray tasks = root.optJSONArray("tasks");
            if (tasks != null) {
                for (int i = 0; i < tasks.length(); i++) {
                    JSONObject t = tasks.optJSONObject(i);
                    if (t == null) continue;
                    long triggerAt = t.optLong("triggerAt", 0);
                    if (triggerAt <= now + 5000L) continue;
                    String id = t.optString("id", "t_" + i);
                    int reqCode = (id.hashCode() & 0x7fffffff) % 500000 + 20000;
                    if (reqCode == DAILY_REQ_CODE) reqCode += 1;

                    Intent it = new Intent(ctx, ReminderReceiver.class);
                    it.putExtra("kind", "task");
                    it.putExtra("taskId", id);
                    it.putExtra("title", t.optString("title", "待办提醒"));
                    it.putExtra("sub", t.optString("sub", ""));
                    it.putExtra("notifId", reqCode);

                    PendingIntent pi = PendingIntent.getBroadcast(
                            ctx, reqCode, it, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    scheduleAlarmSafe(am, triggerAt, pi);
                    nextIds.add(String.valueOf(reqCode));
                }
            }

            if (root.optBoolean("dailyEnabled", false)) {
                String dailyTime = root.optString("dailyTime", "21:00");
                boolean hasRecordToday = (lastRecDate != null && !lastRecDate.isEmpty())
                        ? todayStr().equals(lastRecDate)
                        : root.optBoolean("todayHasRecord", false);
                scheduleNextDaily(ctx, am, dailyTime, hasRecordToday);
            }
        } catch (Exception ignored) { }

        sp.edit().putStringSet(KEY_ALARM_IDS, nextIds).apply();
    }

    public static void scheduleNextDaily(Context ctx, AlarmManager am, String dailyTime, boolean forceTomorrow) {
        if (ctx == null || am == null) return;
        int hh = 21, mm = 0;
        try {
            String[] p = dailyTime.split(":");
            hh = Math.min(23, Math.max(0, Integer.parseInt(p[0])));
            mm = Math.min(59, Math.max(0, Integer.parseInt(p[1])));
        } catch (Exception ignored) { }

        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(Calendar.HOUR_OF_DAY, hh);
        cal.set(Calendar.MINUTE, mm);

        long now = System.currentTimeMillis();
        if (forceTomorrow || cal.getTimeInMillis() <= now + 5000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }

        Intent it = new Intent(ctx, ReminderReceiver.class);
        it.putExtra("kind", "daily");
        it.putExtra("dailyTime", String.format(Locale.CHINA, "%02d:%02d", hh, mm));
        it.putExtra("notifId", DAILY_REQ_CODE);

        PendingIntent pi = PendingIntent.getBroadcast(
                ctx, DAILY_REQ_CODE, it, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        scheduleAlarmSafe(am, cal.getTimeInMillis(), pi);
    }

    public static void scheduleAlarmSafe(AlarmManager am, long triggerAtMillis, PendingIntent pi) {
        if (am == null || pi == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
            }
        } catch (SecurityException se) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
            }
        }
    }

    public static String todayStr() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
    }
}
