package io.github.sfour1977.pixelsig.hook;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import io.github.sfour1977.pixelsig.BuildInfo;
import io.github.sfour1977.pixelsig.util.XLog;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Locale;

/**
 * 把状态栏视图树写进日志。装不上、找不到 mobile_signal 时，这份 dump 就是下一次修改的依据：
 * 能直接看到 ROM 到底用了什么 id、什么容器、图标多大。
 */
final class Diag {

    private Diag() {
    }

    static void dump(Context context, String reason, String info) {
        StringBuilder sb = new StringBuilder(8192);
        try {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            sb.append("=== PixelSig dump (").append(reason).append(") ===\n");
            sb.append("version=").append(BuildInfo.VERSION_NAME)
                    .append(" pkg=").append(context.getPackageName())
                    .append(" density=").append(dm.density)
                    .append(" ").append(dm.widthPixels).append("x").append(dm.heightPixels)
                    .append('\n');
            sb.append(info).append('\n');

            List<View> roots = roots();
            if (roots == null) {
                sb.append("WindowManagerGlobal unavailable\n");
            } else {
                sb.append("windows=").append(roots.size()).append('\n');
                for (View root : roots) {
                    if (root == null) {
                        continue;
                    }
                    sb.append("window ").append(root.getClass().getName())
                            .append(" id=").append(idName(root))
                            .append(" vis=").append(vis(root)).append('\n');
                    walk(root, 0, sb);
                }
            }
        } catch (Throwable t) {
            sb.append("dump failed: ").append(t).append('\n');
        }
        XLog.block(sb.toString());
    }

    static List<View> roots() {
        try {
            Class<?> cls = Class.forName("android.view.WindowManagerGlobal");
            Object instance = cls.getMethod("getInstance").invoke(null);
            Field field = cls.getDeclaredField("mViews");
            field.setAccessible(true);
            return (List<View>) field.get(instance);
        } catch (Throwable t) {
            XLog.e("read WindowManagerGlobal", t);
            return null;
        }
    }

    private static void walk(View view, int depth, StringBuilder sb) {
        if (depth > 14 || sb.length() > 60000) {
            return;
        }
        indent(depth, sb);
        sb.append(view.getClass().getSimpleName());
        String id = idName(view);
        if (!id.isEmpty()) {
            sb.append('#').append(id);
        }
        sb.append(" ").append(vis(view))
                .append(' ').append(view.getWidth()).append('x').append(view.getHeight())
                .append('@').append(view.getLeft()).append(',').append(view.getTop());
        if (view instanceof ImageView) {
            Drawable d = ((ImageView) view).getDrawable();
            if (d != null) {
                sb.append(" drawable=").append(d.getClass().getSimpleName());
            }
        }
        sb.append('\n');
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) {
                    walk(child, depth + 1, sb);
                }
            }
        }
    }

    private static void indent(int depth, StringBuilder sb) {
        for (int i = 0; i < depth; i++) {
            sb.append("  ");
        }
    }

    private static String vis(View v) {
        switch (v.getVisibility()) {
            case View.VISIBLE:
                return "V";
            case View.INVISIBLE:
                return "I";
            default:
                return "G";
        }
    }

    private static String idName(View view) {
        try {
            int id = view.getId();
            if (id == View.NO_ID) {
                return "";
            }
            String name = view.getResources().getResourceEntryName(id);
            return name == null ? "" : name.toLowerCase(Locale.ROOT);
        } catch (Throwable t) {
            return "";
        }
    }
}
