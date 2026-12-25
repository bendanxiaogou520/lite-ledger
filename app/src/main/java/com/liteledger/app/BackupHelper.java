package com.liteledger.app;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * 将轻记数据自动/手动写入手机公共目录 `Documents/轻记/`。
 *
 * 针对 Android 10+ 分区存储与部分 ROM MediaStore 查询特性做了同名覆写收敛：
 * 1. 先按 RELATIVE_PATH + stem 查找已有主记录并覆写（"wt" 截断），避免每次新建生成 (1) 副本；
 * 2. 对非媒体文件 (.json) 不设置 IS_PENDING，防止部分 ROM 拒绝清除 pending 状态；
 * 3. 清理同 stem 旧副本后 renameTo 规范文件名。
 */
final class BackupHelper {

    private static final String TAG = "LiteLedgerBackup";
    private static final String DIR = Environment.DIRECTORY_DOCUMENTS;
    static final String SUB = "轻记";
    private static final String MIME_JSON = "application/json";

    static final String F_ALL = "轻记_全量备份.json";
    static final String F_LEDGER = "轻记_备份.json";
    static final String F_ASSETS = "轻记_资产.json";
    static final String F_TASKS = "轻记_待办.json";

    private static final Object LOCK = new Object();

    private BackupHelper() { }

    static boolean writeAllSnapshots(Context c, String allJson, String ledgerJson, String assetJson, String taskJson) {
        synchronized (LOCK) {
            boolean ok = true;
            if (allJson != null && !allJson.isEmpty()) {
                ok &= writeFile(c, F_ALL, MIME_JSON, allJson);
            }
            if (ledgerJson != null && !ledgerJson.isEmpty()) {
                ok &= writeFile(c, F_LEDGER, MIME_JSON, ledgerJson);
            }
            if (assetJson != null && !assetJson.isEmpty()) {
                ok &= writeFile(c, F_ASSETS, MIME_JSON, assetJson);
            }
            if (taskJson != null && !taskJson.isEmpty()) {
                ok &= writeFile(c, F_TASKS, MIME_JSON, taskJson);
            }
            return ok;
        }
    }

    static boolean writeSingleExport(Context c, String fileName, String content) {
        String safeName = sanitizeName(fileName);
        String mime = safeName.endsWith(".csv") ? "text/csv" : MIME_JSON;
        synchronized (LOCK) {
            return writeFile(c, safeName, mime, content == null ? "" : content);
        }
    }

    private static String sanitizeName(String raw) {
        if (raw == null || raw.trim().isEmpty()) return F_ALL;
        String base = raw.trim().replace('\\', '_').replace('/', '_').replace(' ', '_');
        return base.isEmpty() ? F_ALL : base;
    }

    private static boolean writeFile(Context c, String name, String mime, String content) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return writeLegacyFile(c, name, content);
        }
        try {
            Uri collection = MediaStore.Files.getContentUri("external");
            Uri existing = findPrimary(c, collection, name, SUB);
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            if (existing != null && writeBytes(c, existing, bytes)) {
                purgeOthers(c, collection, name, SUB, existing);
                pruneOldCopies(name);
                renameTo(c, existing, name);
                return true;
            }
            purgeByName(c, collection, name, SUB);
            return insertNew(c, collection, name, mime, bytes);
        } catch (Throwable t) {
            Log.w(TAG, "writeFile failed: " + name, t);
            return false;
        }
    }

    private static boolean writeLegacyFile(Context c, String name, String content) {
        try {
            File base = Environment.getExternalStoragePublicDirectory(DIR);
            File dir = new File(base, SUB);
            if (!dir.exists() && !dir.mkdirs()) {
                File ext = c.getExternalFilesDir("backups");
                if (ext == null) return false;
                dir = ext;
            }
            File target = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(target, false)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "writeLegacyFile failed: " + name, t);
            return false;
        }
    }

    private static boolean writeBytes(Context c, Uri uri, byte[] data) {
        try (OutputStream os = c.getContentResolver().openOutputStream(uri, "wt")) {
            if (os == null) return false;
            os.write(data);
            os.flush();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "writeBytes failed " + uri, t);
            return false;
        }
    }

    private static boolean insertNew(Context c, Uri collection, String name, String mime, byte[] bytes) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR + "/" + SUB);
        }
        ContentResolver cr = c.getContentResolver();
        Uri uri = cr.insert(collection, v);
        if (uri == null) return false;
        if (!writeBytes(c, uri, bytes)) {
            try {
                cr.delete(uri, null, null);
            } catch (Throwable ignored) { }
            return false;
        }
        return true;
    }

    private static String stemOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String normDir(String s) {
        if (s == null) return "";
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static Uri findPrimary(Context c, Uri uri, String name, String relDir) {
        String stem = stemOf(name);
        String wantDir = normDir(DIR + "/" + relDir);
        long maxId = -1;
        String[] proj = {
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH
        };
        String selection = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND "
                + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = new String[]{ wantDir + "%", stem + "%" };
        try (Cursor cur = c.getContentResolver().query(uri, proj, selection, selectionArgs, null)) {
            if (cur == null) return null;
            int idCol = cur.getColumnIndexOrThrow(MediaStore.MediaColumns._ID);
            int nmCol = cur.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME);
            int pathCol = cur.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
            while (cur.moveToNext()) {
                String nm = cur.getString(nmCol);
                if (nm == null) continue;
                if (pathCol >= 0) {
                    String rp = cur.getString(pathCol);
                    if (rp == null || !normDir(rp).equals(wantDir)) continue;
                }
                if (!(nm.equals(name) || nm.startsWith(stem + " (") || nm.equals(stem))) continue;
                long id = cur.getLong(idCol);
                if (id > maxId) maxId = id;
            }
        } catch (Throwable t) {
            Log.w(TAG, "findPrimary failed " + name, t);
        }
        return maxId < 0 ? null : ContentUris.withAppendedId(uri, maxId);
    }

    private static void purgeOthers(Context c, Uri uri, String name, String relDir, Uri keep) {
        String stem = stemOf(name);
        String wantDir = normDir(DIR + "/" + relDir);
        String keepStr = String.valueOf(keep);
        try {
            ContentResolver cr = c.getContentResolver();
            ArrayList<String> ids = new ArrayList<>();
            String[] proj = {
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH
            };
            String selection = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND "
                    + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
            String[] selectionArgs = new String[]{ wantDir + "%", stem + "%" };
            try (Cursor cur = cr.query(uri, proj, selection, selectionArgs, null)) {
                if (cur == null) return;
                int idCol = cur.getColumnIndexOrThrow(MediaStore.MediaColumns._ID);
                int nmCol = cur.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME);
                int pathCol = cur.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
                while (cur.moveToNext()) {
                    String nm = cur.getString(nmCol);
                    if (nm == null) continue;
                    if (pathCol >= 0) {
                        String rp = cur.getString(pathCol);
                        if (rp == null || !normDir(rp).equals(wantDir)) continue;
                    }
                    if (nm.equals(name) || nm.startsWith(stem + " (")) {
                        String id = String.valueOf(cur.getLong(idCol));
                        if (!keepStr.endsWith("/" + id) && !ids.contains(id)) {
                            ids.add(id);
                        }
                    }
                }
            }
            for (String id : ids) {
                try {
                    cr.delete(uri, MediaStore.MediaColumns._ID + "=?", new String[]{ id });
                } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            Log.w(TAG, "purgeOthers failed " + name, t);
        }
    }

    private static void purgeByName(Context c, Uri uri, String name, String relDir) {
        String stem = stemOf(name);
        String wantDir = normDir(DIR + "/" + relDir);
        try {
            ContentResolver cr = c.getContentResolver();
            ArrayList<Long> ids = new ArrayList<>();
            String[] proj = {
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH
            };
            String selection = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND "
                    + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
            String[] selectionArgs = new String[]{ wantDir + "%", stem + "%" };
            try (Cursor cur = cr.query(uri, proj, selection, selectionArgs, null)) {
                if (cur == null) return;
                int idCol = cur.getColumnIndexOrThrow(MediaStore.MediaColumns._ID);
                int nmCol = cur.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME);
                int pathCol = cur.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
                while (cur.moveToNext()) {
                    String nm = cur.getString(nmCol);
                    if (nm == null) continue;
                    if (pathCol >= 0) {
                        String rp = cur.getString(pathCol);
                        if (rp == null || !normDir(rp).equals(wantDir)) continue;
                    }
                    if (nm.equals(name) || nm.startsWith(stem + " (")) {
                        ids.add(cur.getLong(idCol));
                    }
                }
            }
            for (Long id : ids) {
                try {
                    cr.delete(uri, MediaStore.MediaColumns._ID + "=?", new String[]{ String.valueOf(id) });
                } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            Log.w(TAG, "purgeByName failed " + name, t);
        }
    }

    private static void pruneOldCopies(String name) {
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(DIR), SUB);
            if (!dir.isDirectory()) return;
            String stem = stemOf(name);
            File[] fs = dir.listFiles();
            if (fs == null) return;
            ArrayList<File> same = new ArrayList<>();
            File best = null;
            for (File f : fs) {
                if (!f.isFile()) continue;
                String nm = f.getName();
                if (!(nm.equals(name) || nm.startsWith(stem + " ("))) continue;
                same.add(f);
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
            if (same.size() <= 1 || best == null) return;
            for (File f : same) {
                if (f != best) {
                    try {
                        f.delete();
                    } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) { }
    }

    private static void renameTo(Context c, Uri uri, String name) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            c.getContentResolver().update(uri, v, null, null);
        } catch (Throwable ignored) { }
    }
}
