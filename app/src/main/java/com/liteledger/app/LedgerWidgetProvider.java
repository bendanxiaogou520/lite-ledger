package com.liteledger.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class LedgerWidgetProvider extends AppWidgetProvider {

    public static final String PREF_NAME = "liteledger_widget";
    public static final String KEY_SNAPSHOT = "snapshot_json";
    public static final String KEY_SNAPSHOT_TS = "snapshot_ts";
    public static final String KEY_PARTNER_TODAY_CENTS = "partnerTodayExpenseCents";
    public static final String KEY_PARTNER_TODAY_DATE = "partnerTodayExpenseDate";
    public static final String KEY_PARTNER_BG_TS = "partnerBgUpdatedAt";
    public static final String ACTION_ADD_RECORD = "com.liteledger.app.ACTION_ADD_RECORD";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            updateOne(context, appWidgetManager, appWidgetId);
        }
    }

    public static void updateAll(Context context) {
        if (context == null) return;
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        if (mgr == null) return;
        ComponentName cn = new ComponentName(context, LedgerWidgetProvider.class);
        int[] ids = mgr.getAppWidgetIds(cn);
        if (ids == null || ids.length == 0) return;
        for (int id : ids) {
            updateOne(context, mgr, id);
        }
    }

    private static void updateOne(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_ledger);
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_SNAPSHOT, "");

        long monthExpenseCents = 0;
        long todayExpenseCents = 0;
        long budgetCents = 0;
        boolean coupleEnabled = false;
        String partnerName = "TA";
        long partnerTodayExpenseCents = -1L;

        Date nowDate = new Date();
        String todayStr = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(nowDate);
        String curMonthStr = todayStr.substring(0, 7);

        if (raw != null && !raw.isEmpty()) {
            try {
                JSONObject o = new JSONObject(raw);
                monthExpenseCents = o.optLong("monthExpenseCents", 0);
                todayExpenseCents = o.optLong("todayExpenseCents", 0);
                budgetCents = o.optLong("budgetCents", 0);
                coupleEnabled = o.optBoolean("coupleEnabled", false);
                String pn = o.optString("partnerName", "").trim();
                if (!pn.isEmpty()) partnerName = pn;
                if (o.has("partnerTodayExpenseCents") && !o.isNull("partnerTodayExpenseCents")) {
                    partnerTodayExpenseCents = o.optLong("partnerTodayExpenseCents", -1L);
                }

                String snapDate = o.optString("snapshotDate", "").trim();
                String snapMonth = o.optString("snapshotMonth", "").trim();
                if (snapMonth.isEmpty() && snapDate.length() >= 7) {
                    snapMonth = snapDate.substring(0, 7);
                }
                if (!snapMonth.isEmpty() && !curMonthStr.equals(snapMonth)) {
                    monthExpenseCents = 0L;
                }
                if (!snapDate.isEmpty() && !todayStr.equals(snapDate)) {
                    todayExpenseCents = 0L;
                    if (partnerTodayExpenseCents >= 0L) {
                        partnerTodayExpenseCents = 0L;
                    }
                }
            } catch (Exception ignored) { }
        }

        // 若后台双人同步拿到了今天的更新数据（且不早于快照时间），优先展示最新对方今日花销
        long snapTs = sp.getLong(KEY_SNAPSHOT_TS, 0L);
        long bgTs = sp.getLong(KEY_PARTNER_BG_TS, 0L);
        String bgDate = sp.getString(KEY_PARTNER_TODAY_DATE, "");
        if (todayStr.equals(bgDate) && sp.contains(KEY_PARTNER_TODAY_CENTS) && bgTs >= snapTs) {
            partnerTodayExpenseCents = sp.getLong(KEY_PARTNER_TODAY_CENTS, partnerTodayExpenseCents);
        }

        views.setTextViewText(R.id.wlMonthExpense, fmtYuan(monthExpenseCents));
        if (budgetCents > 0) {
            int pct = (int) Math.min(100, Math.round(monthExpenseCents * 100.0 / budgetCents));
            long remain = budgetCents - monthExpenseCents;
            String sub = "今日 " + fmtYuan(todayExpenseCents)
                    + (remain >= 0 ? " · 预算余 " + fmtYuan(remain) : " · 已超支 " + fmtYuan(-remain));
            views.setTextViewText(R.id.wlSubText, sub);
            views.setViewVisibility(R.id.wlProgress, View.VISIBLE);
            views.setProgressBar(R.id.wlProgress, 100, pct, false);
        } else {
            views.setTextViewText(R.id.wlSubText, "今日支出 " + fmtYuan(todayExpenseCents));
            views.setViewVisibility(R.id.wlProgress, View.GONE);
        }

        if (coupleEnabled && partnerTodayExpenseCents >= 0L) {
            String coupleText = "我 " + fmtYuan(todayExpenseCents)
                    + " · " + partnerName + " " + fmtYuan(partnerTodayExpenseCents);
            views.setTextViewText(R.id.wlCoupleBar, coupleText);
            views.setViewVisibility(R.id.wlCoupleBar, View.VISIBLE);

            Intent openPartner = new Intent(context, MainActivity.class);
            openPartner.setAction(MainActivity.ACTION_OPEN_PARTNER);
            openPartner.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent piPartner = PendingIntent.getActivity(
                    context, 103, openPartner, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.wlCoupleBar, piPartner);
        } else {
            views.setViewVisibility(R.id.wlCoupleBar, View.GONE);
        }

        Intent openApp = new Intent(context, MainActivity.class);
        openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent piOpen = PendingIntent.getActivity(
                context, 101, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widgetLedgerRoot, piOpen);

        Intent addRec = new Intent(context, MainActivity.class);
        addRec.setAction(ACTION_ADD_RECORD);
        addRec.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent piAdd = PendingIntent.getActivity(
                context, 102, addRec, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.wlAddBtn, piAdd);

        mgr.updateAppWidget(widgetId, views);
    }

    private static String fmtYuan(long cents) {
        return String.format(Locale.CHINA, "¥%.2f", Math.max(0L, cents) / 100.0);
    }
}
