package io.github.sfour1977.pixelsig.util;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import io.github.sfour1977.pixelsig.LogProvider;

/**
 * SystemUI → 模块 App 的日志镜像。SystemUI 通常写不了 /data/system，
 * 这里每 2.5 秒把新日志通过 ContentProvider 推过去，App 侧不需要 root 就能导出。
 */
public final class LogMirror {

    private static final Uri URI = Uri.parse("content://" + LogProvider.AUTHORITY);

    private static Context context;
    private static final StringBuilder BUFFER = new StringBuilder();
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private static final Runnable FLUSH = new Runnable() {
        @Override
        public void run() {
            flush();
        }
    };

    private LogMirror() {
    }

    public static void init(Context ctx) {
        context = ctx.getApplicationContext();
    }

    public static void append(String text) {
        if (context == null || text == null || text.isEmpty()) {
            return;
        }
        synchronized (BUFFER) {
            BUFFER.append(text);
            if (BUFFER.length() > 300000) {
                BUFFER.delete(0, BUFFER.length() - 150000);
            }
        }
        HANDLER.removeCallbacks(FLUSH);
        HANDLER.postDelayed(FLUSH, 1200);
    }

    private static void flush() {
        String chunk;
        synchronized (BUFFER) {
            if (BUFFER.length() == 0) {
                return;
            }
            chunk = BUFFER.toString();
            BUFFER.setLength(0);
        }
        try {
            ContentValues values = new ContentValues();
            values.put("text", chunk);
            context.getContentResolver().insert(URI, values);
        } catch (Throwable ignored) {
            // App 没装/被禁用时静默失败，文件日志仍然在
        }
    }
}
