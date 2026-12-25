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

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

public class AnnivWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_OPEN_TASKS = "com.liteledger.app.ACTION_OPEN_TASKS";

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
        ComponentName cn = new ComponentName(context, AnnivWidgetProvider.class);
        int[] ids = mgr.getAppWidgetIds(cn);
        if (ids == null || ids.length == 0) return;
        for (int id : ids) {
            updateOne(context, mgr, id);
        }
    }

    private static void updateOne(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_anniv);
        SharedPreferences sp = context.getSharedPreferences(LedgerWidgetProvider.PREF_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(LedgerWidgetProvider.KEY_SNAPSHOT, "");

        String mainTitle = "双人纪念日";
        String mainDays = "点此添加";
        String nextText = "打开待办管理纪念日";

        if (raw != null && !raw.isEmpty()) {
            try {
                JSONObject o = new JSONObject(raw);
                String t = o.optString("annivMainTitle", "");
                String d = o.optString("annivMainDays", "");
                String n = o.optString("annivNextText", "");
                String snapDate = o.optString("snapshotDate", "").trim();
                String targetDateStr = o.optString("annivMainTargetDate", "").trim();
                boolean isLunar = o.optBoolean("annivMainIsLunar", false);
                String mode = o.optString("annivMainMode", "").trim();
                if (mode.isEmpty()) mode = o.optString("annivMainType", "countdown").trim();

                if (!t.isEmpty()) {
                    LocalDate today = LocalDate.now();
                    boolean crossedDay = !today.toString().equals(snapDate);
                    if (crossedDay && !isLunar && !targetDateStr.isEmpty()) {
                        String recalc = recomputeDaysText(targetDateStr, mode, today);
                        if (recalc != null && !recalc.isEmpty()) {
                            d = recalc;
                        }
                    }
                    String subTarget = o.optString("annivSubTargetDate", "").trim();
                    boolean subIsLunar = o.optBoolean("annivSubIsLunar", false);
                    String subMode = o.optString("annivSubMode", "countdown").trim();
                    if (crossedDay && !subIsLunar && !subTarget.isEmpty() && !n.isEmpty()) {
                        String subRecalc = recomputeDaysText(subTarget, subMode, today);
                        int sep = n.indexOf(" · ");
                        if (subRecalc != null && !subRecalc.isEmpty() && sep > 0) {
                            n = n.substring(0, sep) + " · " + subRecalc;
                        }
                    }
                    if (!d.isEmpty()) {
                        mainTitle = t;
                        mainDays = d;
                        nextText = n;
                    }
                }
            } catch (Exception ignored) { }
        }

        views.setTextViewText(R.id.waMainTitle, mainTitle);
        views.setTextViewText(R.id.waMainDays, mainDays);
        if (nextText != null && !nextText.isEmpty()) {
            views.setViewVisibility(R.id.waNextText, View.VISIBLE);
            views.setTextViewText(R.id.waNextText, nextText);
        } else {
            views.setViewVisibility(R.id.waNextText, View.GONE);
        }

        Intent intent = new Intent(context, MainActivity.class);
        intent.setAction(ACTION_OPEN_TASKS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context, 201, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widgetAnnivRoot, pi);

        mgr.updateAppWidget(widgetId, views);
    }

    private static String recomputeDaysText(String targetDateStr, String mode, LocalDate today) {
        try {
            LocalDate target = LocalDate.parse(targetDateStr);
            if ("since".equalsIgnoreCase(mode) || "countup".equalsIgnoreCase(mode)) {
                long diff = ChronoUnit.DAYS.between(target, today);
                if (diff >= 0) {
                    return "第 " + (diff + 1) + " 天";
                }
                return "还有 " + (-diff) + " 天";
            }
            if ("yearly".equalsIgnoreCase(mode) || "annual".equalsIgnoreCase(mode)) {
                int m = target.getMonthValue();
                int day = target.getDayOfMonth();
                LocalDate occ = safeDate(today.getYear(), m, day);
                if (occ.isBefore(today)) {
                    occ = safeDate(today.getYear() + 1, m, day);
                }
                long diff = ChronoUnit.DAYS.between(today, occ);
                return diff == 0 ? "就是今天" : ("还有 " + diff + " 天");
            }
            long diff = ChronoUnit.DAYS.between(today, target);
            if (diff == 0) return "就是今天";
            if (diff > 0) return "还有 " + diff + " 天";
            return "已过 " + (-diff) + " 天";
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static LocalDate safeDate(int year, int month, int day) {
        int maxDay = YearMonth.of(year, month).lengthOfMonth();
        return LocalDate.of(year, month, Math.min(day, maxDay));
    }
}
