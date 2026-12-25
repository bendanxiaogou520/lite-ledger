package com.liteledger.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String act = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(act)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(act)
                || Intent.ACTION_TIME_CHANGED.equals(act)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(act)) {
            ReminderScheduler.rescheduleFromPrefs(context);
            CoupleSyncJobService.rescheduleIfEnabled(context);
            LedgerWidgetProvider.updateAll(context);
            AnnivWidgetProvider.updateAll(context);
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(act)) {
                MainActivity.cleanupApkUpdatesDir(context);
            }
        }
    }
}
