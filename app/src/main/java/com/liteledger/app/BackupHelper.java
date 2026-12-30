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
 * 针对 Android 10+ 分区存储与部分 ROM MediaStore 查询特性做了安全原子替换：
 * 1. Android 10+ 先通过 MediaStore 创建 IS_PENDING = 1 的新备份文件完整写入并置 IS_PENDING = 0，
 *    成功后再清理旧副本并重命名为目标文件名，避免中途强杀破坏主备份；
 * 2. Android 9 及以下先写入 .tmp 文件并 flush + fd.sync()，再原子 renameTo(target)。
 */
final class BackupHelper {

    private static final String TAG = "Gouji2Backup";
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
        ContentResolver cr = c.getContentResolver();
        Uri collection = MediaStore.Files.getContentUri("external");
        Uri pendingUri = null;
        try {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR + "/" + SUB);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);

            pendingUri = cr.insert(collection, v);
            if (pendingUri == null) return false;

            if (!writeBytes(c, pendingUri, bytes)) {
                safeDelete(cr, pendingUri);
                return false;
            }

            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(pendingUri, ready, null, null);

            purgeOthers(c, collection, name, SUB, pendingUri);
            pruneOldCopies(name);
            renameTo(c, pendingUri, name);
            return true;
        } catch (Throwable t) {
            if (pendingUri != null) {
                safeDelete(cr, pendingUri);
            }
            Log.w(TAG, "writeFile failed: " + name, t);
            return false;
        }
    }

    private static void safeDelete(ContentResolver cr, Uri uri) {
        try {
            cr.delete(uri, null, null);
        } catch (Throwable ignored) { }
    }

    private static boolean writeLegacyFile(Context c, String name, String content) {
        File tmp = null;
        try {
            File base = Environment.getExternalStoragePublicDirectory(DIR);
            File dir = new File(base, SUB);
            if (!dir.exists() && !dir.mkdirs()) {
                File ext = c.getExternalFilesDir("backups");
                if (ext == null) return false;
                dir = ext;
            }
            File target = new File(dir, name);
            tmp = new File(dir, name + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) { }
            }
            if (!tmp.renameTo(target)) {
                if (target.exists() && target.delete() && tmp.renameTo(target)) {
                    return true;
                }
                tmp.delete();
                return false;
            }
            return true;
        } catch (Throwable t) {
            if (tmp != null && tmp.exists()) {
                try { tmp.delete(); } catch (Throwable ignored) { }
            }
            Log.w(TAG, "writeLegacyFile failed: " + name, t);
            return false;
        }
    }

    private static boolean writeBytes(Context c, Uri uri, byte[] data) {
        try (OutputStream os = c.getContentResolver().openOutputStream(uri, "w")) {
            if (os == null) return false;
            os.write(data);
            os.flush();
            if (os instanceof FileOutputStream) {
                try {
                    ((FileOutputStream) os).getFD().sync();
                } catch (Throwable ignored) { }
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "writeBytes failed " + uri, t);
            return false;
        }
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
