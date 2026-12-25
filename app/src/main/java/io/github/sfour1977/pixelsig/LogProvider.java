package io.github.sfour1977.pixelsig;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

import java.io.File;
import java.io.FileWriter;

/**
 * SystemUI 把日志推到这里（跨进程、不需要 root）。
 * 数据落在模块自己的 filesDir，App 读同一个文件导出即可。
 */
public final class LogProvider extends ContentProvider {

    public static final String AUTHORITY = "io.github.sfour1977.pixelsig.logs";
    public static final String FILE_NAME = "pixelsig-mirror.log";
    private static final long MAX_BYTES = 1024 * 1024;

    private static final Object LOCK = new Object();

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        if (values == null) {
            return null;
        }
        String text = values.getAsString("text");
        if (text == null || text.isEmpty()) {
            return null;
        }
        synchronized (LOCK) {
            try {
                File file = new File(getContext().getFilesDir(), FILE_NAME);
                if (file.length() > MAX_BYTES) {
                    // 只保留最近 1MB，直接重开
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
                try (FileWriter writer = new FileWriter(file, true)) {
                    writer.write(text);
                }
            } catch (Throwable ignored) {
            }
        }
        return uri;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "text/plain";
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        synchronized (LOCK) {
            File file = new File(getContext().getFilesDir(), FILE_NAME);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        return 1;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
