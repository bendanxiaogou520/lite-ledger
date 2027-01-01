package com.liteledger.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 轻记（全新版）— 本地优先记账 / 资产 / 待办一体壳 + GitHub 云端前端热更新
 */
public class MainActivity extends Activity {

    private static final String BASE = "file:///android_asset/index.html";
    private static final int BUNDLED_WEB_CODE = BuildConfig.BUNDLED_WEB_CODE;
    private static final String BUNDLED_WEB_VERSION = BuildConfig.BUNDLED_WEB_VERSION;
    private static final int REQ_IMPORT_FILES = 2001;
    private static final int REQ_POST_NOTIF = 2002;
    public static final String ACTION_ADD_TASK = "com.liteledger.app.ACTION_ADD_TASK";
    public static final String ACTION_OPEN_PARTNER = "com.liteledger.app.ACTION_OPEN_PARTNER";
    public static final String ACTION_OPEN_PARTNER_CHAT = "com.liteledger.app.ACTION_OPEN_PARTNER_CHAT";
    public static final String ACTION_OPEN_PARTNER_TASKS = "com.liteledger.app.ACTION_OPEN_PARTNER_TASKS";
    public static final String EXTRA_RECORD_ID = "record_id";

    private static String[] buildManifestUrls() {
        String repo = BuildConfig.OTA_REPO == null ? "" : BuildConfig.OTA_REPO.trim();
        if (repo.isEmpty()) return new String[0];
        return new String[]{
                "https://gh-proxy.org/https://raw.githubusercontent.com/" + repo + "/main/version.json",
                "https://gh-proxy.com/https://raw.githubusercontent.com/" + repo + "/main/version.json",
                "https://fastly.jsdelivr.net/gh/" + repo + "@main/version.json",
                "https://jsd.onmicrosoft.cn/gh/" + repo + "@main/version.json",
                "https://raw.githubusercontent.com/" + repo + "/main/version.json"
        };
    }

    private static final String[] MANIFEST_URLS = buildManifestUrls();

    private static final String UA = "LiteLedger/1.0 (Android)";

    private static final long MAX_IMPORT_FILE_BYTES = 20L * 1024L * 1024L;
    private static final long MAX_IMPORT_TOTAL_BYTES = 40L * 1024L * 1024L;
    private static final long MAX_DOWNLOAD_BYTES = 15L * 1024L * 1024L;
    private WebView web;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final ExecutorService racePool = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    private Runnable otaWatchdog;
    private boolean otaWatchdogExtended = false;
    private boolean usingOtaWeb = false;
    private String pendingInstallApkPath = null;
    private String pendingLaunchAction = null;
    private String pendingLaunchPayload = null;
    private boolean webReady = false;
    private volatile boolean pageFinishedLoading = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("liteledger_prefs", MODE_PRIVATE);

        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false);
        }

        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        pool.execute(() -> {
            cleanupApkUpdatesDir(getApplicationContext());
            CoupleSyncJobService.rescheduleIfEnabled(getApplicationContext());
        });

        web = new WebView(this);
        applySystemBars();
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            s.setAlgorithmicDarkeningAllowed(false);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            s.setForceDark(WebSettings.FORCE_DARK_OFF);
        }

        web.setLongClickable(false);
        web.setOnLongClickListener(v -> true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                pageFinishedLoading = false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageFinishedLoading = true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                String u = req.getUrl().toString();
                String otaPrefix = Uri.fromFile(getOtaDir()).toString();
                return !u.startsWith("file:///android_asset/") && !u.startsWith(otaPrefix);
            }
        });

        web.addJavascriptInterface(new Bridge(this), "LiteLedgerNative");
        handleActionIntent(getIntent());
        web.loadUrl(resolveStartUrl());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleActionIntent(intent);
    }

    private void handleActionIntent(Intent intent) {
        if (intent == null) return;
        String act = intent.getAction();
        String mapped = null;
        String payload = null;
        if (LedgerWidgetProvider.ACTION_ADD_RECORD.equals(act)) {
            mapped = "add_record";
        } else if (ACTION_ADD_TASK.equals(act)) {
            mapped = "add_task";
        } else if (AnnivWidgetProvider.ACTION_OPEN_TASKS.equals(act)) {
            mapped = "open_tasks";
        } else if (ACTION_OPEN_PARTNER.equals(act)) {
            mapped = "open_partner";
        } else if (ACTION_OPEN_PARTNER_CHAT.equals(act)) {
            mapped = "open_partner_chat";
            payload = intent.getStringExtra(EXTRA_RECORD_ID);
        } else if (ACTION_OPEN_PARTNER_TASKS.equals(act)) {
            mapped = "open_partner_tasks";
        }
        if (mapped == null) return;
        if (webReady && web != null) {
            dispatchNativeAction(mapped, payload);
        } else {
            pendingLaunchAction = mapped;
            pendingLaunchPayload = payload;
        }
    }

    private void dispatchNativeAction(String action, String payload) {
        if (action == null) return;
        String arg2 = (payload != null && !payload.isEmpty()) ? ("," + JSONObject.quote(payload)) : "";
        final String js = "if(typeof window.__onNativeAction==='function')window.__onNativeAction("
                + JSONObject.quote(action) + arg2 + ");";
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript(js, null);
        });
    }

    static void cleanupApkUpdatesDir(Context ctx) {
        if (ctx == null) return;
        try {
            File dir = new File(ctx.getCacheDir(), "apk_updates");
            if (!dir.isDirectory()) return;
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                if (f != null && f.isFile()) {
                    f.delete();
                }
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIF) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            final String js = "if(typeof window.__onNotifPermResult==='function')window.__onNotifPermResult(" + (granted ? "true" : "false") + ");";
            runOnUiThread(() -> {
                if (web != null) web.evaluateJavascript(js, null);
            });
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) {
            web.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
        }
        if (pendingInstallApkPath != null) {
            boolean canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || getPackageManager().canRequestPackageInstalls();
            if (canInstall) {
                File f = new File(pendingInstallApkPath);
                pendingInstallApkPath = null;
                if (f.exists()) {
                    triggerApkInstall(f);
                }
            }
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applySystemBars();
        final boolean sysDark = isSystemNightMode();
        runOnUiThread(() -> {
            if (web != null) {
                web.evaluateJavascript(
                        "if(typeof window.__onSystemThemeChanged==='function')window.__onSystemThemeChanged(" + sysDark + ");",
                        null
                );
            }
        });
    }

    private boolean isSystemNightMode() {
        int mask = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean resolveEffectiveDark() {
        String mode = sp != null ? sp.getString("theme_mode", "system") : "system";
        if ("dark".equals(mode)) return true;
        if ("light".equals(mode)) return false;
        return isSystemNightMode();
    }

    private void applySystemBars() {
        boolean isNight = resolveEffectiveDark();
        int bgColor = isNight ? Color.parseColor("#000000") : Color.parseColor("#F2F2F7");

        Window w = getWindow();
        w.getDecorView().setBackgroundColor(bgColor);
        if (web != null) {
            web.setBackgroundColor(bgColor);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController wic = w.getInsetsController();
            if (wic != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                wic.setSystemBarsAppearance(isNight ? 0 : mask, mask);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!isNight) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }

    private File getOtaDir() {
        File dir = new File(getFilesDir(), "web_ota");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private int getCurrentApkCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    private String getCurrentApkVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private void clearOtaStateFiles() {
        try {
            File otaIndex = new File(getOtaDir(), "index.html");
            if (otaIndex.exists()) otaIndex.delete();
            File tmp = new File(getOtaDir(), "index.html.tmp");
            if (tmp.exists()) tmp.delete();
        } catch (Exception ignored) { }
        if (sp != null) {
            sp.edit()
                    .remove("ota_web_code")
                    .remove("ota_web_version")
                    .remove("ota_for_apk_code")
                    .remove("ota_boot_fails")
                    .apply();
        }
    }

    private void cancelOtaWatchdog() {
        if (otaWatchdog != null) {
            mainHandler.removeCallbacks(otaWatchdog);
            otaWatchdog = null;
        }
        otaWatchdogExtended = false;
    }

    private String resolveStartUrl() {
        cancelOtaWatchdog();
        webReady = false;
        pageFinishedLoading = false;
        int apkCode = getCurrentApkCode();
        int forApk = sp.getInt("ota_for_apk_code", 0);
        int otaWebCode = sp.getInt("ota_web_code", 0);
        if (forApk > 0 && forApk < apkCode && otaWebCode <= BUNDLED_WEB_CODE) {
            clearOtaStateFiles();
            otaWebCode = 0;
            forApk = 0;
        }
        File otaIndex = new File(getOtaDir(), "index.html");
        int bootFails = sp.getInt("ota_boot_fails", 0);
        if (otaIndex.exists() && otaIndex.length() > 1024
                && (forApk == 0 || forApk <= apkCode)
                && otaWebCode > BUNDLED_WEB_CODE
                && bootFails < 2) {
            sp.edit().putInt("ota_boot_fails", bootFails + 1).apply();
            usingOtaWeb = true;
            otaWatchdogExtended = false;
            otaWatchdog = () -> {
                if (!usingOtaWeb || webReady || web == null) return;
                if (!pageFinishedLoading && !otaWatchdogExtended) {
                    otaWatchdogExtended = true;
                    mainHandler.postDelayed(otaWatchdog, 6000L);
                    return;
                }
                clearOtaStateFiles();
                usingOtaWeb = false;
                webReady = false;
                pageFinishedLoading = false;
                web.loadUrl(BASE);
            };
            mainHandler.postDelayed(otaWatchdog, 12000L);
            return Uri.fromFile(otaIndex).toString();
        }
        if (bootFails >= 2) {
            clearOtaStateFiles();
        }
        usingOtaWeb = false;
        return BASE;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT_FILES) {
            if (resultCode != RESULT_OK || data == null) {
                deliverImportResult(null, "cancelled");
                return;
            }
            final List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) {
                deliverImportResult(null, "empty");
                return;
            }
            pool.execute(() -> {
                try {
                    JSONArray arr = new JSONArray();
                    long totalBytes = 0L;
                    for (Uri u : uris) {
                        String name = queryDisplayName(u);
                        long declaredSize = queryFileSize(u);
                        if (declaredSize > MAX_IMPORT_FILE_BYTES) {
                            throw new IOException("文件「" + name + "」超过 20 MB 上限，无法导入");
                        }
                        if (declaredSize > 0 && totalBytes + declaredSize > MAX_IMPORT_TOTAL_BYTES) {
                            throw new IOException("所选文件总大小超过 40 MB 上限，请分批导入");
                        }
                        long remainTotal = MAX_IMPORT_TOTAL_BYTES - totalBytes;
                        long limit = Math.min(MAX_IMPORT_FILE_BYTES, remainTotal);
                        byte[] raw = readUriBytes(u, limit, name, remainTotal < MAX_IMPORT_FILE_BYTES);
                        if (raw == null) continue;
                        totalBytes += raw.length;
                        String text = new String(raw, StandardCharsets.UTF_8);
                        if (!text.trim().isEmpty()) {
                            JSONObject item = new JSONObject();
                            item.put("name", name);
                            item.put("text", text);
                            arr.put(item);
                        }
                    }
                    deliverImportResult(arr, null);
                } catch (Throwable t) {
                    deliverImportResult(null, t.getMessage());
                }
            });
        }
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cur = getContentResolver().query(uri,
                new String[]{ OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                String n = cur.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Throwable ignored) { }
        String last = uri.getLastPathSegment();
        return last == null ? "backup.json" : last;
    }

    private long queryFileSize(Uri uri) {
        try (Cursor cur = getContentResolver().query(uri,
                new String[]{ OpenableColumns.SIZE }, null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) {
                return cur.getLong(0);
            }
        } catch (Throwable ignored) { }
        return -1L;
    }

    private byte[] readUriBytes(Uri uri, long maxBytes, String displayName, boolean hitTotalCap) throws IOException {
        try (InputStream is = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            if (is == null) return null;
            byte[] buf = new byte[8192];
            long total = 0L;
            int n;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    if (hitTotalCap) {
                        throw new IOException("所选文件总大小超过 40 MB 上限，请分批导入");
                    }
                    throw new IOException("文件「" + displayName + "」超过 20 MB 上限，无法导入");
                }
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private String readUriText(Uri uri) throws IOException {
        byte[] raw = readUriBytes(uri, MAX_IMPORT_FILE_BYTES, queryDisplayName(uri), false);
        return raw == null ? null : new String(raw, StandardCharsets.UTF_8);
    }

    private void deliverImportResult(JSONArray files, String err) {
        try {
            JSONObject out = new JSONObject();
            out.put("ok", files != null && files.length() > 0);
            if (files != null) out.put("files", files);
            if (err != null) out.put("error", err);
            final String js = "if(typeof window.__onNativeImportFiles==='function')window.__onNativeImportFiles(JSON.parse("
                    + JSONObject.quote(out.toString()) + "));";
            runOnUiThread(() -> {
                if (web != null) web.evaluateJavascript(js, null);
            });
        } catch (Throwable ignored) { }
    }

    public static class Bridge {
        private final MainActivity act;

        Bridge(MainActivity a) {
            this.act = a;
        }

        @JavascriptInterface
        public String getAppInfo() {
            try {
                int apkCode = act.getCurrentApkCode();
                String apkVer = act.getCurrentApkVersion();
                int webCode = BUNDLED_WEB_CODE;
                String webVer = BUNDLED_WEB_VERSION;
                if (act.usingOtaWeb) {
                    webCode = Math.max(BUNDLED_WEB_CODE, act.sp.getInt("ota_web_code", BUNDLED_WEB_CODE));
                    String savedVer = act.sp.getString("ota_web_version", "");
                    if (!savedVer.isEmpty()) webVer = savedVer;
                }
                JSONObject o = new JSONObject();
                o.put("apkCode", apkCode);
                o.put("apkVersion", apkVer);
                o.put("webCode", webCode);
                o.put("webVersion", webVer);
                o.put("usingOta", act.usingOtaWeb);
                o.put("packageName", act.getPackageName());
                o.put("systemDark", act.isSystemNightMode());
                o.put("themeMode", act.sp.getString("theme_mode", "system"));
                o.put("lastBackupAt", act.sp.getString("last_backup_at", ""));
                o.put("backupDir", "Documents/" + BackupHelper.SUB);
                return o.toString();
            } catch (Exception e) {
                return "{\"apkCode\":1,\"apkVersion\":\"1.0.0\",\"webCode\":1,\"webVersion\":\"1.0.0.1\",\"usingOta\":false}";
            }
        }

        @JavascriptInterface
        public int getStatusBarHeight() {
            return readDimenDp("status_bar_height", 28);
        }

        @JavascriptInterface
        public int getNavBarHeight() {
            return readDimenDp("navigation_bar_height", 16);
        }

        private int readDimenDp(String name, int fallback) {
            try {
                int resId = act.getResources().getIdentifier(name, "dimen", "android");
                int px = resId > 0 ? act.getResources().getDimensionPixelSize(resId) : 0;
                float density = act.getResources().getDisplayMetrics().density;
                if (px > 0 && density > 0f) {
                    return (int) Math.ceil(px / density);
                }
            } catch (Exception ignored) { }
            return fallback;
        }

        @JavascriptInterface
        public boolean isSystemDark() {
            return act.isSystemNightMode();
        }

        @JavascriptInterface
        public void setThemeMode(String mode) {
            String normalized = ("dark".equals(mode) || "light".equals(mode)) ? mode : "system";
            act.sp.edit().putString("theme_mode", normalized).apply();
            act.runOnUiThread(act::applySystemBars);
        }

        @JavascriptInterface
        public void haptic() {
            act.runOnUiThread(() -> {
                if (act.web != null) {
                    act.web.performHapticFeedback(
                            HapticFeedbackConstants.CLOCK_TICK,
                            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                    );
                }
            });
        }

        @JavascriptInterface
        public boolean copyText(String text) {
            try {
                ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null) return false;
                cm.setPrimaryClip(ClipData.newPlainText("liteledger_copy", text == null ? "" : text));
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void markWebReady() {
            act.runOnUiThread(() -> {
                act.cancelOtaWatchdog();
                act.sp.edit().putInt("ota_boot_fails", 0).apply();
                act.webReady = true;
                if (act.pendingLaunchAction != null && act.web != null) {
                    String action = act.pendingLaunchAction;
                    String payload = act.pendingLaunchPayload;
                    act.pendingLaunchAction = null;
                    act.pendingLaunchPayload = null;
                    act.dispatchNativeAction(action, payload);
                }
            });
        }

        @JavascriptInterface
        public void syncWidgetSnapshot(final String jsonStr) {
            if (jsonStr == null) return;
            act.getSharedPreferences(LedgerWidgetProvider.PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(LedgerWidgetProvider.KEY_SNAPSHOT, jsonStr)
                    .putLong(LedgerWidgetProvider.KEY_SNAPSHOT_TS, System.currentTimeMillis())
                    .apply();
            act.runOnUiThread(() -> {
                LedgerWidgetProvider.updateAll(act);
                AnnivWidgetProvider.updateAll(act);
            });
        }

        @JavascriptInterface
        public void syncReminders(final String jsonStr) {
            if (jsonStr == null) return;
            act.pool.execute(() -> ReminderScheduler.syncFromJson(act.getApplicationContext(), jsonStr));
        }

        @JavascriptInterface
        public void syncCoupleNotifyConfig(final String jsonStr) {
            act.pool.execute(() -> CoupleSyncJobService.updateConfig(act.getApplicationContext(), jsonStr));
        }

        @JavascriptInterface
        public String getNotificationStatus() {
            try {
                boolean granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                        || ContextCompat.checkSelfPermission(act, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
                JSONObject o = new JSONObject();
                o.put("granted", granted);
                o.put("sdk", Build.VERSION.SDK_INT);
                return o.toString();
            } catch (Exception e) {
                return "{\"granted\":true,\"sdk\":26}";
            }
        }

        @JavascriptInterface
        public void requestNotificationPermission() {
            act.runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (ContextCompat.checkSelfPermission(act, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                        if (act.web != null) act.web.evaluateJavascript("if(typeof window.__onNotifPermResult==='function')window.__onNotifPermResult(true);", null);
                    } else {
                        ActivityCompat.requestPermissions(act, new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIF);
                    }
                } else {
                    if (act.web != null) act.web.evaluateJavascript("if(typeof window.__onNotifPermResult==='function')window.__onNotifPermResult(true);", null);
                }
            });
        }

        @JavascriptInterface
        public void openNotificationSettings() {
            act.runOnUiThread(() -> {
                try {
                    Intent it = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    it.putExtra(Settings.EXTRA_APP_PACKAGE, act.getPackageName());
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    act.startActivity(it);
                } catch (Exception e) {
                    Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.getPackageName()));
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    act.startActivity(it);
                }
            });
        }

        @JavascriptInterface
        public void saveAutoBackup(final String allJson, final String ledgerJson, final String assetJson, final String taskJson) {
            act.pool.execute(() -> {
                boolean ok = BackupHelper.writeAllSnapshots(act, allJson, ledgerJson, assetJson, taskJson);
                String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
                if (ok) {
                    act.sp.edit().putString("last_backup_at", ts).apply();
                }
                try {
                    JSONObject o = new JSONObject();
                    o.put("ok", ok);
                    o.put("time", ts);
                    o.put("dir", "Documents/" + BackupHelper.SUB);
                    final String js = "if(typeof window.__onBackupDone==='function')window.__onBackupDone("
                            + JSONObject.quote(o.toString()) + ");";
                    act.runOnUiThread(() -> {
                        if (act.web != null) act.web.evaluateJavascript(js, null);
                    });
                } catch (Throwable ignored) { }
            });
        }

        @JavascriptInterface
        public void exportBackupFile(final String fileName, final String content, final String callbackId) {
            act.pool.execute(() -> {
                boolean ok = BackupHelper.writeSingleExport(act, fileName, content);
                try {
                    JSONObject o = new JSONObject();
                    o.put("ok", ok);
                    o.put("path", "Documents/" + BackupHelper.SUB + "/" + fileName);
                    act.callBack(callbackId, ok ? 200 : 0, o.toString());
                } catch (Throwable t) {
                    act.callBack(callbackId, 0, errorJson(t.getMessage()));
                }
            });
        }

        @JavascriptInterface
        public void pickImportFiles() {
            act.runOnUiThread(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Uri initial = DocumentsContract.buildDocumentUri(
                                "com.android.externalstorage.documents",
                                "primary:Documents/轻记"
                        );
                        intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial);
                    }
                    act.startActivityForResult(intent, REQ_IMPORT_FILES);
                } catch (Throwable t) {
                    act.deliverImportResult(null, t.getMessage());
                }
            });
        }

        @JavascriptInterface
        public void checkUpdate(final String callbackId) {
            act.pool.execute(() -> {
                try {
                    int curApkCode = act.getCurrentApkCode();
                    String curApkVer = act.getCurrentApkVersion();
                    int curWebCode = act.usingOtaWeb
                            ? Math.max(BUNDLED_WEB_CODE, act.sp.getInt("ota_web_code", BUNDLED_WEB_CODE))
                            : BUNDLED_WEB_CODE;
                    String curWebVer = act.usingOtaWeb
                            ? act.sp.getString("ota_web_version", BUNDLED_WEB_VERSION)
                            : BUNDLED_WEB_VERSION;

                    ManifestWinner winner = act.raceManifestMirrors();
                    if (winner == null) {
                        JSONObject out = new JSONObject();
                        out.put("ok", true);
                        out.put("hasApkUpdate", false);
                        out.put("hasWebUpdate", false);
                        out.put("hasAnyWebUpdate", false);
                        out.put("noManifest", true);
                        out.put("currentApkCode", curApkCode);
                        out.put("currentApkVersion", curApkVer);
                        out.put("currentWebCode", curWebCode);
                        out.put("currentWebVersion", curWebVer);
                        out.put("manifest", new JSONObject());
                        act.callBack(callbackId, 200, out.toString());
                        return;
                    }

                    JSONObject m = winner.manifest;
                    String hitUrl = winner.url;

                    int remoteApkCode = m.optInt("apkCode", 0);
                    int remoteWebCode = m.optInt("webCode", 0);
                    int minApkCode = m.optInt("minApkCode", 1);

                    boolean hasApkUpdate = remoteApkCode > curApkCode;
                    boolean hasAnyWebUpdate = remoteWebCode > curWebCode && curApkCode >= minApkCode;
                    boolean hasWebUpdate = !hasApkUpdate && hasAnyWebUpdate;

                    JSONObject out = new JSONObject();
                    out.put("ok", true);
                    out.put("hasApkUpdate", hasApkUpdate);
                    out.put("hasWebUpdate", hasWebUpdate);
                    out.put("hasAnyWebUpdate", hasAnyWebUpdate);
                    out.put("currentApkCode", curApkCode);
                    out.put("currentApkVersion", curApkVer);
                    out.put("currentWebCode", curWebCode);
                    out.put("currentWebVersion", curWebVer);
                    out.put("manifest", m);
                    out.put("source", hitUrl);
                    act.callBack(callbackId, 200, out.toString());
                } catch (Exception e) {
                    act.callBack(callbackId, 0, errorJson("检查更新失败: " + e.getMessage()));
                }
            });
        }

        @JavascriptInterface
        public void applyWebUpdate(final String urlsJson, final String expectedSha256, final int webCode, final String webVersion, final String callbackId) {
            act.pool.execute(() -> {
                try {
                    String[] urls = parseUrlsJson(urlsJson);
                    if (urls.length == 0) throw new Exception("更新地址为空");
                    String normSha = expectedSha256 == null ? "" : expectedSha256.trim().toLowerCase(Locale.US);
                    if (!isValidSha256(normSha)) {
                        throw new Exception("缺少有效的 SHA-256 校验值");
                    }
                    File otaDir = act.getOtaDir();
                    File target = new File(otaDir, "index.html");
                    String hitUrl = act.raceDownloadWebHtml(urls, target, normSha);

                    act.sp.edit()
                            .putInt("ota_web_code", webCode)
                            .putString("ota_web_version", webVersion == null ? "" : webVersion)
                            .putInt("ota_for_apk_code", act.getCurrentApkCode())
                            .putInt("ota_boot_fails", 0)
                            .apply();

                    JSONObject out = new JSONObject();
                    out.put("ok", true);
                    out.put("webCode", webCode);
                    out.put("webVersion", webVersion == null ? "" : webVersion);
                    out.put("source", hitUrl);
                    act.callBack(callbackId, 200, out.toString());
                } catch (Exception e) {
                    act.callBack(callbackId, 0, errorJson("界面热更新失败: " + e.getMessage()));
                }
            });
        }

        @JavascriptInterface
        public void reloadApp() {
            act.runOnUiThread(() -> {
                act.webReady = false;
                act.pageFinishedLoading = false;
                if (act.web != null) {
                    act.web.loadUrl(act.resolveStartUrl());
                }
            });
        }

        @JavascriptInterface
        public void clearOtaCache() {
            act.runOnUiThread(() -> {
                act.cancelOtaWatchdog();
                act.clearOtaStateFiles();
                act.usingOtaWeb = false;
                act.webReady = false;
                act.pageFinishedLoading = false;
                if (act.web != null) {
                    act.web.loadUrl(BASE);
                }
            });
        }

        @JavascriptInterface
        public void downloadAndInstallApk(final String urlsJson, final String expectedSha256, final String versionName, final String callbackId) {
            act.pool.execute(() -> {
                try {
                    String[] urls = parseUrlsJson(urlsJson);
                    if (urls.length == 0) throw new Exception("安装包地址为空");
                    File dir = new File(act.getCacheDir(), "apk_updates");
                    if (!dir.exists()) dir.mkdirs();
                    String safeVer = (versionName == null || versionName.isEmpty())
                            ? "latest"
                            : versionName.replaceAll("[^0-9A-Za-z._-]", "");
                    File apkFile = new File(dir, "liteledger-" + safeVer + ".apk");
                    act.downloadFileWithProgress(urls, apkFile, expectedSha256, true);

                    act.mainHandler.post(() -> {
                        try {
                            boolean ok = act.triggerApkInstall(apkFile);
                            JSONObject out = new JSONObject();
                            out.put("ok", true);
                            out.put("launched", ok);
                            out.put("needPermission", !ok);
                            act.callBack(callbackId, 200, out.toString());
                        } catch (Exception ex) {
                            act.callBack(callbackId, 0, errorJson("拉起安装失败: " + ex.getMessage()));
                        }
                    });
                } catch (Exception e) {
                    act.callBack(callbackId, 0, errorJson("安装包下载失败: " + e.getMessage()));
                }
            });
        }

        @JavascriptInterface
        public boolean installPendingApk() {
            if (act.pendingInstallApkPath == null) return false;
            File f = new File(act.pendingInstallApkPath);
            if (!f.exists()) return false;
            boolean ok = act.triggerApkInstall(f);
            if (ok) act.pendingInstallApkPath = null;
            return ok;
        }
    }

    static class ManifestWinner {
        JSONObject manifest;
        String url;
    }

    private static boolean isLiveManifestMirror(String url) {
        return url.contains("gh-proxy.org") || url.contains("gh-proxy.com") || url.contains("raw.githubusercontent.com");
    }

    private ManifestWinner raceManifestMirrors() throws Exception {
        if (MANIFEST_URLS.length == 0) return null;
        long ts = System.currentTimeMillis();
        final Object lock = new Object();
        final List<ManifestWinner> candidates = new ArrayList<>();
        final Exception[] lastErr = { null };
        final int[] notFoundCount = { 0 };
        final CountDownLatch liveLatch = new CountDownLatch(1);
        final CountDownLatch allLatch = new CountDownLatch(MANIFEST_URLS.length);

        for (final String baseUrl : MANIFEST_URLS) {
            final String u = baseUrl + (baseUrl.contains("?") ? "&t=" : "?t=") + ts;
            final boolean isLive = isLiveManifestMirror(baseUrl);
            racePool.execute(() -> {
                try {
                    byte[] bytes = downloadBytesSingleUrl(u, 4500, 5500);
                    String raw = new String(bytes, StandardCharsets.UTF_8);
                    JSONObject cand = new JSONObject(raw);
                    if (cand.optInt("schema", 0) >= 1) {
                        ManifestWinner mw = new ManifestWinner();
                        mw.manifest = cand;
                        mw.url = u;
                        synchronized (lock) {
                            candidates.add(mw);
                        }
                        if (isLive) liveLatch.countDown();
                    }
                } catch (Exception ex) {
                    synchronized (lock) {
                        String msg = ex.getMessage();
                        if (msg != null && (msg.contains("HTTP 404") || msg.contains("HTTP 403"))) {
                            notFoundCount[0]++;
                        }
                        lastErr[0] = ex;
                    }
                } finally {
                    allLatch.countDown();
                }
            });
        }

        boolean gotLive = liveLatch.await(2500, TimeUnit.MILLISECONDS);
        if (!gotLive) {
            synchronized (lock) {
                if (candidates.isEmpty()) {
                    allLatch.await(3500, TimeUnit.MILLISECONDS);
                }
            }
        }

        synchronized (lock) {
            if (candidates.isEmpty()) {
                if (notFoundCount[0] > 0) {
                    return null;
                }
                throw (lastErr[0] != null ? lastErr[0] : new Exception("所有更新源均不可达"));
            }
            ManifestWinner best = candidates.get(0);
            for (int i = 1; i < candidates.size(); i++) {
                ManifestWinner c = candidates.get(i);
                int cApk = c.manifest.optInt("apkCode", 0);
                int bApk = best.manifest.optInt("apkCode", 0);
                int cWeb = c.manifest.optInt("webCode", 0);
                int bWeb = best.manifest.optInt("webCode", 0);
                if (cApk > bApk || (cApk == bApk && cWeb > bWeb)
                        || (cApk == bApk && cWeb == bWeb && isLiveManifestMirror(c.url) && !isLiveManifestMirror(best.url))) {
                    best = c;
                }
            }
            return best;
        }
    }

    private static boolean isValidSha256(String hex) {
        if (hex == null || hex.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = hex.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!ok) return false;
        }
        return true;
    }

    private String raceDownloadWebHtml(String[] urls, File destFile, String expectedSha256) throws Exception {
        int limit = Math.min(4, urls.length);
        final String exp = expectedSha256 == null ? "" : expectedSha256.trim().toLowerCase(Locale.US);
        if (!isValidSha256(exp)) {
            throw new Exception("缺少有效的 SHA-256 校验值");
        }
        final AtomicBoolean won = new AtomicBoolean(false);
        final CountDownLatch doneLatch = new CountDownLatch(1);
        final CountDownLatch allLatch = new CountDownLatch(limit);
        final Object lock = new Object();
        final String[] winUrl = { null };
        final byte[][] winBytes = { null };
        final Exception[] lastErr = { null };

        for (int i = 0; i < limit; i++) {
            final String u = urls[i];
            racePool.execute(() -> {
                try {
                    byte[] bytes = downloadBytesSingleUrl(u, 5000, 12000);
                    if (bytes.length < 1024) throw new Exception("文件过小");
                    String head = new String(bytes, 0, Math.min(4096, bytes.length), StandardCharsets.UTF_8);
                    if (!head.contains("<!DOCTYPE html") && !head.contains("<!doctype html")) {
                        throw new Exception("不是有效网页文件");
                    }
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    String actualSha = bytesToHex(md.digest(bytes));
                    if (!exp.equals(actualSha)) {
                        throw new Exception("文件校验不一致");
                    }
                    if (won.compareAndSet(false, true)) {
                        winUrl[0] = u;
                        winBytes[0] = bytes;
                        doneLatch.countDown();
                    }
                } catch (Exception ex) {
                    synchronized (lock) {
                        lastErr[0] = ex;
                    }
                } finally {
                    allLatch.countDown();
                    if (allLatch.getCount() == 0) doneLatch.countDown();
                }
            });
        }

        doneLatch.await(15000, TimeUnit.MILLISECONDS);
        if (!won.get() || winBytes[0] == null) {
            throw (lastErr[0] != null ? lastErr[0] : new Exception("下载界面更新超时"));
        }

        File tmp = new File(destFile.getParentFile(), destFile.getName() + ".tmp");
        if (tmp.exists()) tmp.delete();
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(winBytes[0]);
            fos.flush();
        }
        if (destFile.exists()) destFile.delete();
        if (!tmp.renameTo(destFile)) {
            if (tmp.exists()) tmp.delete();
            throw new Exception("写入更新文件失败");
        }
        return winUrl[0];
    }

    private void downloadFileWithProgress(String[] urls, File destFile, String expectedSha256, boolean notifyProgress) throws Exception {
        Exception lastErr = null;
        String exp = expectedSha256 == null ? "" : expectedSha256.trim().toLowerCase();
        for (String url : urls) {
            HttpURLConnection c = null;
            File tmp = new File(destFile.getParentFile(), destFile.getName() + ".tmp");
            if (tmp.exists()) tmp.delete();
            try {
                c = openFollowRedirect(url, 6000, 30000);
                long total = c.getContentLengthLong();
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                long loaded = 0;
                long lastNotify = 0;
                try (InputStream is = c.getInputStream();
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        fos.write(buf, 0, n);
                        md.update(buf, 0, n);
                        loaded += n;
                        if (notifyProgress) {
                            long now = System.currentTimeMillis();
                            if (now - lastNotify >= 180) {
                                lastNotify = now;
                                notifyApkProgress(loaded, total);
                            }
                        }
                    }
                    fos.flush();
                }
                if (notifyProgress) {
                    notifyApkProgress(loaded, total > 0 ? total : loaded);
                }
                String actualSha = bytesToHex(md.digest());
                if (!exp.isEmpty() && !exp.equals(actualSha)) {
                    tmp.delete();
                    throw new Exception("文件校验不一致");
                }
                if (destFile.exists()) destFile.delete();
                if (!tmp.renameTo(destFile)) {
                    throw new Exception("写入更新文件失败");
                }
                return;
            } catch (Exception e) {
                if (tmp.exists()) tmp.delete();
                lastErr = e;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw (lastErr != null ? lastErr : new Exception("下载更新失败"));
    }

    private void notifyApkProgress(final long loaded, final long total) {
        final int pct = total > 0 ? (int) Math.min(100, Math.round(loaded * 100.0 / total)) : -1;
        final String js = "if(typeof window.__apkProgress==='function')window.__apkProgress(" + pct + "," + loaded + "," + total + ");";
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript(js, null);
        });
    }

    private byte[] downloadBytesSingleUrl(String url, int connectTimeout, int readTimeout) throws Exception {
        HttpURLConnection c = null;
        try {
            c = openFollowRedirect(url, connectTimeout, readTimeout);
            long contentLen = c.getContentLengthLong();
            if (contentLen > MAX_DOWNLOAD_BYTES) {
                throw new IOException("响应体过大，超过 15 MB 上限");
            }
            try (InputStream is = c.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                long total = 0L;
                int n;
                while ((n = is.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_DOWNLOAD_BYTES) {
                        throw new IOException("响应体过大，超过 15 MB 上限");
                    }
                    bos.write(buf, 0, n);
                }
                return bos.toByteArray();
            }
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private HttpURLConnection openFollowRedirect(String rawUrl, int connectTimeout, int readTimeout) throws Exception {
        String cur = rawUrl;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(connectTimeout);
            c.setReadTimeout(readTimeout);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.isEmpty()) throw new Exception("重定向缺少目标地址");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("HTTP " + code);
            }
            return c;
        }
        throw new Exception("重定向次数过多");
    }

    private static String[] parseUrlsJson(String urlsJson) {
        List<String> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(urlsJson);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) list.add(s);
            }
        } catch (Exception ignored) { }
        return list.toArray(new String[0]);
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private boolean triggerApkInstall(File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!getPackageManager().canRequestPackageInstalls()) {
                pendingInstallApkPath = apkFile.getAbsolutePath();
                Intent permIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())
                );
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(permIntent);
                return false;
            }
        }
        Uri contentUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(contentUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        return true;
    }

    private static String errorJson(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("error", msg == null ? "未知错误" : msg);
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"unknown\"}";
        }
    }

    private void callBack(final String id, final int code, final String body) {
        final String js = "if(typeof window.__nativeResult==='function')window.__nativeResult("
                + JSONObject.quote(id) + "," + code + "," + JSONObject.quote(body == null ? "" : body) + ");";
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript(js, null);
        });
    }

    @Override
    public void onBackPressed() {
        if (web != null) {
            web.evaluateJavascript(
                    "(function(){return typeof window.__handleBack==='function'&&window.__handleBack();})()",
                    value -> {
                        if (!"true".equals(value)) {
                            moveTaskToBack(true);
                        }
                    });
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        cancelOtaWatchdog();
        pool.shutdownNow();
        racePool.shutdownNow();
        if (web != null) {
            try {
                web.stopLoading();
                web.removeJavascriptInterface("LiteLedgerNative");
                web.setWebViewClient(null);
                ViewParent parent = web.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(web);
                }
                web.destroy();
            } catch (Throwable ignored) { }
            web = null;
        }
        super.onDestroy();
    }
}
