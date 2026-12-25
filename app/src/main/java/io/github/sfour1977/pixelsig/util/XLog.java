package io.github.sfour1977.pixelsig.util;

import android.util.Log;

import io.github.sfour1977.pixelsig.BuildInfo;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * logcat + 落盘。落盘路径按优先级尝试，SystemUI 是 system uid，
 * /data/local/tmp 通常写不进去，所以第一选择是 /data/system。
 * 用户有 root，可以用 su -c "cat /data/system/pixelsig.log" 取。
 */
public final class XLog {

    private static final Object LOCK = new Object();
    private static final String[] CANDIDATES = {
            "/data/system/pixelsig.log",
            "/data/local/tmp/pixelsig.log",
    };
    /** SimpleDateFormat 非线程安全，按线程复用，避免每条日志都 new 一个。 */
    private static final ThreadLocal<SimpleDateFormat> TIME_FORMAT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US));

    private static File file;
    private static boolean probed;

    private XLog() {
    }

    public static void init() {
        init(null);
    }

    /** SystemUI 侧拿到 Context 后再补一个一定可写的兜底路径。 */
    public static void init(android.content.Context context) {
        synchronized (LOCK) {
            probed = true;
            java.util.List<File> candidates = new java.util.ArrayList<>();
            for (String path : CANDIDATES) {
                candidates.add(new File(path));
            }
            if (context != null) {
                try {
                    File dir = context.getFilesDir();
                    if (dir != null) {
                        candidates.add(new File(dir, "pixelsig.log"));
                    }
                } catch (Throwable ignored) {
                }
            }
            for (File f : candidates) {
                try {
                    File parent = f.getParentFile();
                    if (parent == null || !parent.exists()) {
                        continue;
                    }
                    if (f.exists() || f.createNewFile()) {
                        if (f.length() > 512 * 1024) {
                            // 只保留最近一段，避免一年多以后变成几十 MB
                            try (FileWriter w = new FileWriter(f, false)) {
                                w.write("--- truncated ---\n");
                            }
                        }
                        file = f;
                        break;
                    }
                } catch (Throwable ignored) {
                    // 下一个候选
                }
            }
        }
    }

    public static void i(String msg) {
        Log.i(BuildInfo.TAG, msg);
        write("I", msg, null);
    }

    public static void e(String msg, Throwable t) {
        Log.e(BuildInfo.TAG, msg, t);
        write("E", msg, t);
    }

    /** 大段 dump：logcat 分块，文件一次写完。 */
    public static void block(String text) {
        if (text == null) {
            return;
        }
        int step = 3000;
        for (int i = 0; i < text.length(); i += step) {
            Log.i(BuildInfo.TAG, text.substring(i, Math.min(text.length(), i + step)));
        }
        write("D", text, null);
    }

    private static void write(String level, String msg, Throwable t) {
        synchronized (LOCK) {
            if (!probed) {
                init();
            }
            String time = TIME_FORMAT.get().format(new Date());
            StringBuilder sb = new StringBuilder();
            sb.append(time).append(' ').append(level).append(' ').append(msg).append('\n');
            if (t != null) {
                sb.append("    ").append(t.getClass().getName()).append(": ").append(t.getMessage())
                        .append('\n');
                StackTraceElement[] st = t.getStackTrace();
                for (int i = 0; i < st.length && i < 12; i++) {
                    sb.append("      at ").append(st[i]).append('\n');
                }
            }
            if (file != null) {
                try (FileWriter w = new FileWriter(file, true)) {
                    w.write(sb.toString());
                } catch (Throwable ignored) {
                    // 写不进去就只剩 logcat + 镜像
                }
            }
            // 同时镜像到模块 App：SystemUI 一般写不了 /data/system，这条路不需要 root
            LogMirror.append(sb.toString());
        }
    }

    public static String path() {
        synchronized (LOCK) {
            return file == null ? "(none)" : file.getAbsolutePath();
        }
    }
}
