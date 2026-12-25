package com.liteledger.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

public class ReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        ReminderScheduler.ensureChannels(context);

        String kind = intent.getStringExtra("kind");
        if ("daily".equals(kind)) {
            String dailyTime = intent.getStringExtra("dailyTime");
            if (dailyTime == null || dailyTime.isEmpty()) dailyTime = "21:00";
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            ReminderScheduler.scheduleNextDaily(context, am, dailyTime, true);

            SharedPreferences sp = context.getSharedPreferences(ReminderScheduler.PREF_NAME, Context.MODE_PRIVATE);
            String lastRecDate = sp.getString(ReminderScheduler.KEY_LAST_REC_DATE, "");
            if (ReminderScheduler.todayStr().equals(lastRecDate)) {
                return;
            }
            postNotification(
                    context,
                    ReminderScheduler.CH_DAILY,
                    ReminderScheduler.DAILY_REQ_CODE,
                    "轻记 · 今日还没记账哦",
                    "点一下打开键盘，3 秒记完今天的花销",
                    LedgerWidgetProvider.ACTION_ADD_RECORD
            );
            return;
        }

        if ("task".equals(kind)) {
            String title = intent.getStringExtra("title");
            String sub = intent.getStringExtra("sub");
            int notifId = intent.getIntExtra("notifId", 20001);
            if (title == null || title.isEmpty()) title = "待办事项到期";
            if (sub == null || sub.isEmpty()) sub = "点击打开待办清单查看";
            postNotification(
                    context,
                    ReminderScheduler.CH_TASK,
                    notifId,
                    "待办提醒 · " + title,
                    sub,
                    AnnivWidgetProvider.ACTION_OPEN_TASKS
            );
        }
    }

    private void postNotification(Context ctx, String channelId, int notifId, String title, String text, String action) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.setAction(action);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, notifId, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, channelId)
                : new Notification.Builder(ctx);
        nb.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(pi);

        nm.notify(notifId, nb.build());
    }
}
