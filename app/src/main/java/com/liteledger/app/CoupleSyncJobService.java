package com.liteledger.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 纯原生 JobScheduler 后台同步服务（零第三方依赖）：
 * 1. 每 15 分钟拉取双人 Gist（优先 Gitee，失败自动降级 GitHub）；
 * 2. 检出 TA 的新留言与新派待办，在高优通知渠道弹出可点击直达的系统通知；
 * 3. 顺手汇总 TA 今日支出并刷新桌面账本小组件的双人状态栏（零额外网络请求）。
 */
public class CoupleSyncJobService extends JobService {

    public static final String PREF_NAME = "liteledger_couple_bg";
    public static final String CH_COUPLE_INTERACT = "liteledger_couple_interact";
    public static final int JOB_ID = 9101;

    private static final long PERIOD_MS = 15L * 60L * 1000L;
    private static final int HTTP_TIMEOUT_MS = 8000;
    private static final int MAX_NOTIFIED_IDS = 200;
    private static final int MAX_SEEN_IDS = 500;
    private static final int MAX_NOTIFS_PER_POLL = 5;
    private static final long MAX_GIST_BYTES = 10L * 1024L * 1024L;
    private static final String UA = "LiteLedger/1.3 (Android)";

    private volatile boolean cancelled = false;
    private Thread workerThread;

    public static void ensureChannel(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CH_COUPLE_INTERACT) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CH_COUPLE_INTERACT,
                    "双人互动提醒",
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("对方在账单下留言或给你发来新提醒时及时通知");
            nm.createNotificationChannel(ch);
        }
    }

    public static void updateConfig(Context ctx, String jsonStr) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (jsonStr == null || jsonStr.trim().isEmpty()) {
            clearConfigAndCancel(ctx, sp);
            return;
        }
        try {
            JSONObject cfg = new JSONObject(jsonStr);
            boolean enabled = cfg.optBoolean("enabled", false);
            String myRole = cfg.optString("myRole", "me").trim();
            if (!"her".equals(myRole)) myRole = "me";
            String otherRole = "her".equals(myRole) ? "me" : "her";

            String partnerName = cfg.optString("partnerName", "").trim();
            if (partnerName.isEmpty()) partnerName = "TA";

            String giteeToken = cfg.optString("giteeToken", "").trim();
            String giteeGistId = cfg.optString("giteeGistId", "").trim();
            String githubToken = cfg.optString("githubToken", "").trim();
            String githubGistId = cfg.optString("githubGistId", "").trim();

            String partnerOutFile = cfg.optString("partnerOutFile", "").trim();
            if (partnerOutFile.isEmpty()) partnerOutFile = otherRole + "_out.json";

            String partnerFile = cfg.optString("partnerFile", "").trim();
            if (partnerFile.isEmpty()) partnerFile = otherRole + ".json";

            boolean hasGitee = !giteeToken.isEmpty() && !giteeGistId.isEmpty();
            boolean hasGithub = !githubToken.isEmpty() && !githubGistId.isEmpty();
            if (!enabled || (!hasGitee && !hasGithub)) {
                clearConfigAndCancel(ctx, sp);
                return;
            }

            boolean configChanged = !sp.getBoolean("enabled", false)
                    || !myRole.equals(sp.getString("myRole", ""))
                    || !giteeToken.equals(sp.getString("giteeToken", ""))
                    || !giteeGistId.equals(sp.getString("giteeGistId", ""))
                    || !githubToken.equals(sp.getString("githubToken", ""))
                    || !githubGistId.equals(sp.getString("githubGistId", ""))
                    || !partnerOutFile.equals(sp.getString("partnerOutFile", ""))
                    || !partnerFile.equals(sp.getString("partnerFile", ""));

            SharedPreferences.Editor ed = sp.edit()
                    .putBoolean("enabled", true)
                    .putString("myRole", myRole)
                    .putString("partnerName", partnerName)
                    .putString("giteeToken", giteeToken)
                    .putString("giteeGistId", giteeGistId)
                    .putString("githubToken", githubToken)
                    .putString("githubGistId", githubGistId)
                    .putString("partnerOutFile", partnerOutFile)
                    .putString("partnerFile", partnerFile);

            JSONArray seenRx = cfg.optJSONArray("seenReactionIds");
            if (seenRx != null) {
                ed.putString("seenReactionIds", trimJsonArrayStr(seenRx, MAX_SEEN_IDS));
            }
            JSONArray seenTasks = cfg.optJSONArray("seenTaskIds");
            if (seenTasks != null) {
                ed.putString("seenTaskIds", trimJsonArrayStr(seenTasks, MAX_SEEN_IDS));
            }
            ed.apply();

            ensureChannel(ctx);
            scheduleJob(ctx, configChanged);
        } catch (Throwable ignored) { }
    }

    public static void rescheduleIfEnabled(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            if (!sp.getBoolean("enabled", false)) return;
            boolean hasGitee = !sp.getString("giteeToken", "").isEmpty() && !sp.getString("giteeGistId", "").isEmpty();
            boolean hasGithub = !sp.getString("githubToken", "").isEmpty() && !sp.getString("githubGistId", "").isEmpty();
            if (!hasGitee && !hasGithub) return;
            ensureChannel(ctx);
            scheduleJob(ctx, false);
        } catch (Throwable ignored) { }
    }

    private static void clearConfigAndCancel(Context ctx, SharedPreferences sp) {
        try {
            sp.edit()
                    .putBoolean("enabled", false)
                    .remove("myRole")
                    .remove("partnerName")
                    .remove("giteeToken")
                    .remove("giteeGistId")
                    .remove("githubToken")
                    .remove("githubGistId")
                    .remove("partnerOutFile")
                    .remove("partnerFile")
                    .remove("seenReactionIds")
                    .remove("seenTaskIds")
                    .apply();
        } catch (Throwable ignored) { }
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Throwable ignored) { }
    }

    private static void scheduleJob(Context ctx, boolean forceReschedule) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            if (!forceReschedule && js.getPendingJob(JOB_ID) != null) {
                return;
            }
            ComponentName cn = new ComponentName(ctx, CoupleSyncJobService.class);
            JobInfo info = new JobInfo.Builder(JOB_ID, cn)
                    .setPeriodic(PERIOD_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            js.schedule(info);
        } catch (Throwable ignored) { }
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        cancelled = false;
        final SharedPreferences sp = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!sp.getBoolean("enabled", false)) {
            return false;
        }
        workerThread = new Thread(() -> {
            try {
                runSync(sp);
            } catch (Throwable ignored) {
            } finally {
                try {
                    jobFinished(params, false);
                } catch (Throwable ignored) { }
            }
        }, "liteledger-couple-bg");
        workerThread.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        cancelled = true;
        Thread t = workerThread;
        if (t != null) {
            try {
                t.interrupt();
            } catch (Throwable ignored) { }
        }
        return false;
    }

    private void runSync(SharedPreferences sp) {
        String myRole = sp.getString("myRole", "me");
        String partnerName = sp.getString("partnerName", "TA");
        if (partnerName == null || partnerName.trim().isEmpty()) partnerName = "TA";

        String giteeToken = sp.getString("giteeToken", "");
        String giteeGistId = sp.getString("giteeGistId", "");
        String githubToken = sp.getString("githubToken", "");
        String githubGistId = sp.getString("githubGistId", "");
        String partnerOutFile = sp.getString("partnerOutFile", "her".equals(myRole) ? "me_out.json" : "her_out.json");
        String partnerFile = sp.getString("partnerFile", "her".equals(myRole) ? "me.json" : "her.json");

        JSONObject gist = fetchGistJson(giteeGistId, giteeToken, githubGistId, githubToken);
        if (gist == null || cancelled) return;

        JSONObject files = gist.optJSONObject("files");
        if (files == null) return;

        // 1. 顺便汇总对方今日支出，更新小组件双人状态栏（零额外请求）
        String resolvedPartnerName = updatePartnerWidgetFromFiles(files, partnerFile, partnerName);
        if (resolvedPartnerName != null && !resolvedPartnerName.trim().isEmpty()) {
            partnerName = resolvedPartnerName.trim();
        }

        if (cancelled) return;

        // 2. 检测对方新留言与新派待办
        JSONObject outFileObj = files.optJSONObject(partnerOutFile);
        if (outFileObj == null) return;
        String outContent = outFileObj.optString("content", "");
        if (outContent == null || outContent.trim().isEmpty()) return;

        JSONObject pOut;
        try {
            pOut = new JSONObject(outContent);
        } catch (Throwable t) {
            return;
        }

        Set<String> seenReactions = parseJsonIdSet(sp.getString("seenReactionIds", "[]"));
        Set<String> seenTasks = parseJsonIdSet(sp.getString("seenTaskIds", "[]"));
        LinkedHashSet<String> notifiedReactions = parseJsonIdOrderedSet(sp.getString("notifiedReactionIds", "[]"));
        LinkedHashSet<String> notifiedTasks = parseJsonIdOrderedSet(sp.getString("notifiedTaskIds", "[]"));

        List<ReactionCandidate> rxList = collectUnseenReactions(pOut, myRole, partnerName, seenReactions, notifiedReactions);
        List<TaskCandidate> taskList = collectUnseenTasks(pOut, partnerName, seenTasks, seenReactions, notifiedTasks);

        if (rxList.isEmpty() && taskList.isEmpty()) return;
        if (!canPostNotifications()) return;

        ensureChannel(this);
        boolean dirtyNotified = false;

        // 按 recordId 合并同账单多条留言，避免刷屏轰炸
        if (!rxList.isEmpty()) {
            Collections.sort(rxList, (a, b) -> Long.compare(a.ts, b.ts));
            LinkedHashMap<String, ReactionGroup> grouped = new LinkedHashMap<>();
            for (ReactionCandidate rc : rxList) {
                for (String k : rc.trackKeys) {
                    if (k != null && !k.isEmpty()) {
                        notifiedReactions.add(k);
                        dirtyNotified = true;
                    }
                }
                String groupKey = (rc.recordId != null && !rc.recordId.isEmpty()) ? rc.recordId : ("_rx_" + rc.primaryKey);
                ReactionGroup grp = grouped.get(groupKey);
                if (grp == null) {
                    grp = new ReactionGroup();
                    grp.recordId = rc.recordId;
                    grouped.put(groupKey, grp);
                }
                grp.count++;
                grp.latest = rc;
            }

            List<ReactionGroup> groups = new ArrayList<>(grouped.values());
            Collections.sort(groups, (a, b) -> Long.compare(b.latest.ts, a.latest.ts));
            int posted = 0;
            for (ReactionGroup grp : groups) {
                if (posted >= MAX_NOTIFS_PER_POLL || cancelled) break;
                ReactionCandidate latest = grp.latest;
                String sender = (latest.fromName != null && !latest.fromName.isEmpty()) ? latest.fromName : partnerName;
                String title = sender + "给你留言了";
                String body = latest.summary;
                if (body == null || body.isEmpty()) body = "点此查看 TA 的留言";
                if (grp.count > 1) {
                    body = "[" + grp.count + "条] " + body;
                }
                int notifId = 600000 + (((grp.recordId != null ? grp.recordId : latest.primaryKey).hashCode() & 0x7fffffff) % 50000);
                Intent intent = new Intent(this, MainActivity.class);
                intent.setAction(MainActivity.ACTION_OPEN_PARTNER_CHAT);
                if (grp.recordId != null && !grp.recordId.isEmpty()) {
                    intent.putExtra(MainActivity.EXTRA_RECORD_ID, grp.recordId);
                }
                postNotification(notifId, title, body, intent);
                posted++;
            }
        }

        if (!taskList.isEmpty()) {
            Collections.sort(taskList, (a, b) -> Long.compare(b.ts, a.ts));
            int posted = 0;
            for (TaskCandidate tc : taskList) {
                notifiedTasks.add(tc.id);
                dirtyNotified = true;
                if (posted >= MAX_NOTIFS_PER_POLL || cancelled) continue;
                String sender = (tc.fromName != null && !tc.fromName.isEmpty()) ? tc.fromName : partnerName;
                String title = sender + "给你发了新提醒";
                String body = (tc.title != null && !tc.title.isEmpty()) ? tc.title : "点此查看 TA 发来的待办";
                int notifId = 650000 + ((tc.id.hashCode() & 0x7fffffff) % 50000);
                Intent intent = new Intent(this, MainActivity.class);
                intent.setAction(MainActivity.ACTION_OPEN_PARTNER_TASKS);
                postNotification(notifId, title, body, intent);
                posted++;
            }
        }

        if (dirtyNotified) {
            sp.edit()
                    .putString("notifiedReactionIds", toTrimmedJsonArrayStr(notifiedReactions, MAX_NOTIFIED_IDS))
                    .putString("notifiedTaskIds", toTrimmedJsonArrayStr(notifiedTasks, MAX_NOTIFIED_IDS))
                    .apply();
        }
    }

    private String updatePartnerWidgetFromFiles(JSONObject files, String partnerFile, String fallbackPartnerName) {
        if (partnerFile == null || partnerFile.isEmpty()) return fallbackPartnerName;
        JSONObject pFileObj = files.optJSONObject(partnerFile);
        if (pFileObj == null) return fallbackPartnerName;
        String content = pFileObj.optString("content", "");
        if (content == null || content.trim().isEmpty()) return fallbackPartnerName;

        try {
            JSONObject pSnap = new JSONObject(content);
            String resolvedName = fallbackPartnerName;
            JSONObject profile = pSnap.optJSONObject("profile");
            if (profile != null) {
                String nick = profile.optString("nickname", "").trim();
                if (!nick.isEmpty() && ("TA".equals(fallbackPartnerName) || fallbackPartnerName.isEmpty())) {
                    resolvedName = nick;
                }
            }

            String today = ReminderScheduler.todayStr();
            long partnerTodayCents = 0L;
            JSONArray ledger = pSnap.optJSONArray("ledger");
            if (ledger != null) {
                for (int i = 0; i < ledger.length(); i++) {
                    JSONObject r = ledger.optJSONObject(i);
                    if (r == null) continue;
                    if (!"expense".equals(r.optString("type", ""))) continue;
                    if (r.optBoolean("isPrivate", false)) continue;
                    if (!today.equals(r.optString("date", ""))) continue;
                    long cents = r.has("cents") ? r.optLong("cents", 0L) : r.optLong("amountCents", 0L);
                    if (cents > 0L) partnerTodayCents += cents;
                }
            }

            SharedPreferences wsp = getSharedPreferences(LedgerWidgetProvider.PREF_NAME, Context.MODE_PRIVATE);
            wsp.edit()
                    .putLong(LedgerWidgetProvider.KEY_PARTNER_TODAY_CENTS, partnerTodayCents)
                    .putString(LedgerWidgetProvider.KEY_PARTNER_TODAY_DATE, today)
                    .putLong(LedgerWidgetProvider.KEY_PARTNER_BG_TS, System.currentTimeMillis())
                    .apply();
            LedgerWidgetProvider.updateAll(this);
            return resolvedName;
        } catch (Throwable ignored) {
            return fallbackPartnerName;
        }
    }

    private List<ReactionCandidate> collectUnseenReactions(
            JSONObject pOut,
            String myRole,
            String defaultPartnerName,
            Set<String> seen,
            Set<String> notified
    ) {
        List<ReactionCandidate> out = new ArrayList<>();

        // 格式 1：若存在直接的 reactions 数组
        JSONArray directRx = pOut.optJSONArray("reactions");
        if (directRx != null) {
            for (int i = 0; i < directRx.length(); i++) {
                JSONObject item = directRx.optJSONObject(i);
                if (item == null) continue;
                String fromMember = item.optString("from_member_id", "");
                if (!fromMember.isEmpty() && fromMember.equals(myRole)) continue;
                String recId = item.optString("record_id", item.optString("recordId", "")).trim();
                String eventKey = item.optString("eventKey", "").trim();
                String id = item.optString("id", "").trim();
                long ts = item.optLong("ts", item.optLong("updated_at", 0L));
                String primaryKey = !eventKey.isEmpty() ? eventKey : (!id.isEmpty() ? id : ("rx:" + recId + ":" + ts));
                if (primaryKey.isEmpty()) continue;

                if (isSeenOrNotified(seen, notified, primaryKey, id, eventKey)) continue;

                String tag = item.optString("tag", "").trim();
                String note = item.optString("note", item.optString("text", item.optString("reply", ""))).trim();
                String summary = combineTagAndText(tag, note);
                if (summary.isEmpty()) continue;

                ReactionCandidate rc = new ReactionCandidate();
                rc.primaryKey = primaryKey;
                rc.recordId = recId;
                rc.fromName = item.optString("from_name", item.optString("fromName", defaultPartnerName)).trim();
                rc.summary = summary;
                rc.ts = ts;
                rc.trackKeys.add(primaryKey);
                if (!id.isEmpty()) rc.trackKeys.add(id);
                out.add(rc);
            }
        }

        // 格式 2：reactionsOnPartner 对象（轻记实际结构）
        JSONObject rxMap = pOut.optJSONObject("reactionsOnPartner");
        if (rxMap != null) {
            Iterator<String> keys = rxMap.keys();
            while (keys.hasNext()) {
                String recId = keys.next();
                JSONObject rx = rxMap.optJSONObject(recId);
                if (rx == null) continue;
                String tag = rx.optString("tag", "").trim();
                String note = rx.optString("note", "").trim();
                String summary = combineTagAndText(tag, note);
                if (summary.isEmpty()) continue;

                long ts = rx.optLong("updated_at", 0L);
                String eventKey = "rx:" + recId + ":" + ts;
                String legacyId = "legacy_rx_" + recId;
                if (isSeenOrNotified(seen, notified, eventKey, legacyId, recId)) continue;

                ReactionCandidate rc = new ReactionCandidate();
                rc.primaryKey = eventKey;
                rc.recordId = recId;
                rc.fromName = rx.optString("from_name", defaultPartnerName).trim();
                rc.summary = summary;
                rc.ts = ts;
                rc.trackKeys.add(eventKey);
                out.add(rc);
            }
        }

        // 格式 3：repliesOnSelf 对象（轻记实际结构）
        JSONObject rpMap = pOut.optJSONObject("repliesOnSelf");
        if (rpMap != null) {
            Iterator<String> keys = rpMap.keys();
            while (keys.hasNext()) {
                String recId = keys.next();
                JSONObject rep = rpMap.optJSONObject(recId);
                if (rep == null) continue;
                String reply = rep.optString("reply", "").trim();
                if (reply.isEmpty()) continue;

                long ts = rep.optLong("reply_at", 0L);
                String eventKey = "rp:" + recId + ":" + ts;
                String legacyId = "legacy_rp_" + recId;
                if (isSeenOrNotified(seen, notified, eventKey, legacyId, null)) continue;

                ReactionCandidate rc = new ReactionCandidate();
                rc.primaryKey = eventKey;
                rc.recordId = recId;
                rc.fromName = defaultPartnerName;
                rc.summary = reply;
                rc.ts = ts;
                rc.trackKeys.add(eventKey);
                out.add(rc);
            }
        }

        // 格式 4：comments 对象（轻记对话流实际结构）
        JSONObject commentsMap = pOut.optJSONObject("comments");
        if (commentsMap != null) {
            Iterator<String> keys = commentsMap.keys();
            while (keys.hasNext()) {
                String recId = keys.next();
                JSONArray arr = commentsMap.optJSONArray(recId);
                if (arr == null) continue;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.optJSONObject(i);
                    if (c == null) continue;
                    String fromMember = c.optString("from_member_id", "");
                    if (!fromMember.isEmpty() && fromMember.equals(myRole)) continue;
                    String cid = c.optString("id", "").trim();
                    String text = c.optString("text", "").trim();
                    if (cid.isEmpty() || text.isEmpty()) continue;

                    String eventKey = "cm:" + cid;
                    if (isSeenOrNotified(seen, notified, eventKey, cid, null)) continue;

                    ReactionCandidate rc = new ReactionCandidate();
                    rc.primaryKey = eventKey;
                    rc.recordId = recId;
                    rc.fromName = c.optString("from_name", defaultPartnerName).trim();
                    rc.summary = text;
                    rc.ts = c.optLong("ts", 0L);
                    rc.trackKeys.add(eventKey);
                    rc.trackKeys.add(cid);
                    out.add(rc);
                }
            }
        }

        return out;
    }

    private List<TaskCandidate> collectUnseenTasks(
            JSONObject pOut,
            String defaultPartnerName,
            Set<String> seenTasks,
            Set<String> seenReactions,
            Set<String> notified
    ) {
        List<TaskCandidate> out = new ArrayList<>();
        JSONArray arr = pOut.optJSONArray("tasksForPartner");
        if (arr == null) return out;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject pt = arr.optJSONObject(i);
            if (pt == null) continue;
            String id = pt.optString("id", "").trim();
            if (id.isEmpty()) continue;
            String ptKey = "pt:" + id;
            if (isSeenOrNotified(seenTasks, notified, id, ptKey, null) || seenReactions.contains(ptKey)) continue;

            TaskCandidate tc = new TaskCandidate();
            tc.id = id;
            tc.title = pt.optString("title", "").trim();
            tc.fromName = pt.optString("from_name", defaultPartnerName).trim();
            tc.ts = pt.optLong("created_at", 0L);
            out.add(tc);
        }
        return out;
    }

    private static boolean isSeenOrNotified(Set<String> seen, Set<String> notified, String k1, String k2, String k3) {
        if (k1 != null && !k1.isEmpty() && (seen.contains(k1) || notified.contains(k1))) return true;
        if (k2 != null && !k2.isEmpty() && (seen.contains(k2) || notified.contains(k2))) return true;
        if (k3 != null && !k3.isEmpty() && (seen.contains(k3) || notified.contains(k3))) return true;
        return false;
    }

    private static String combineTagAndText(String tag, String text) {
        if (!tag.isEmpty() && !text.isEmpty()) return tag + " " + text;
        if (!text.isEmpty()) return text;
        return tag;
    }

    private JSONObject fetchGistJson(String giteeGistId, String giteeToken, String githubGistId, String githubToken) {
        if (giteeGistId != null && !giteeGistId.isEmpty() && giteeToken != null && !giteeToken.isEmpty()) {
            try {
                String url = "https://gitee.com/api/v5/gists/"
                        + URLEncoder.encode(giteeGistId, "UTF-8")
                        + "?access_token=" + URLEncoder.encode(giteeToken, "UTF-8");
                JSONObject res = httpGetJson(url, null);
                if (res != null && res.optJSONObject("files") != null) {
                    return res;
                }
            } catch (Throwable ignored) { }
        }
        if (cancelled) return null;
        if (githubGistId != null && !githubGistId.isEmpty() && githubToken != null && !githubToken.isEmpty()) {
            try {
                String url = "https://api.github.com/gists/" + URLEncoder.encode(githubGistId, "UTF-8");
                JSONObject res = httpGetJson(url, "token " + githubToken);
                if (res != null && res.optJSONObject("files") != null) {
                    return res;
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private JSONObject httpGetJson(String urlStr, String authHeader) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");
            if (authHeader != null && !authHeader.isEmpty()) {
                conn.setRequestProperty("Authorization", authHeader);
            }
            int code = conn.getResponseCode();
            if (code != 200) return null;
            long contentLen = conn.getContentLengthLong();
            if (contentLen > MAX_GIST_BYTES) return null;
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                long total = 0L;
                int n;
                while ((n = is.read(buf)) != -1) {
                    if (cancelled) return null;
                    total += n;
                    if (total > MAX_GIST_BYTES) return null;
                    bos.write(buf, 0, n);
                }
                return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean canPostNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private void postNotification(int notifId, String title, String text, Intent openIntent) {
        try {
            if (!canPostNotifications()) return;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(
                    this, notifId, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CH_COUPLE_INTERACT)
                    : new Notification.Builder(this);
            nb.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            nm.notify(notifId, nb.build());
        } catch (Throwable ignored) { }
    }

    private static Set<String> parseJsonIdSet(String jsonArrStr) {
        Set<String> set = new HashSet<>();
        if (jsonArrStr == null || jsonArrStr.isEmpty()) return set;
        try {
            JSONArray arr = new JSONArray(jsonArrStr);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) set.add(s);
            }
        } catch (Throwable ignored) { }
        return set;
    }

    private static LinkedHashSet<String> parseJsonIdOrderedSet(String jsonArrStr) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (jsonArrStr == null || jsonArrStr.isEmpty()) return set;
        try {
            JSONArray arr = new JSONArray(jsonArrStr);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) set.add(s);
            }
        } catch (Throwable ignored) { }
        return set;
    }

    private static String trimJsonArrayStr(JSONArray arr, int maxKeep) {
        int len = arr.length();
        int start = Math.max(0, len - maxKeep);
        JSONArray out = new JSONArray();
        for (int i = start; i < len; i++) {
            String s = arr.optString(i, "").trim();
            if (!s.isEmpty()) out.put(s);
        }
        return out.toString();
    }

    private static String toTrimmedJsonArrayStr(LinkedHashSet<String> set, int maxKeep) {
        List<String> list = new ArrayList<>(set);
        int start = Math.max(0, list.size() - maxKeep);
        JSONArray arr = new JSONArray();
        for (int i = start; i < list.size(); i++) {
            arr.put(list.get(i));
        }
        return arr.toString();
    }

    private static class ReactionCandidate {
        String primaryKey;
        String recordId;
        String fromName;
        String summary;
        long ts;
        final List<String> trackKeys = new ArrayList<>();
    }

    private static class ReactionGroup {
        String recordId;
        int count;
        ReactionCandidate latest;
    }

    private static class TaskCandidate {
        String id;
        String title;
        String fromName;
        long ts;
    }
}
