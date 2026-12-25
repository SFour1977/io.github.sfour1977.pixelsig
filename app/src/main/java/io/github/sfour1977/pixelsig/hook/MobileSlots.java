package io.github.sfour1977.pixelsig.hook;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.widget.ImageView;

import io.github.sfour1977.pixelsig.core.Config;
import io.github.sfour1977.pixelsig.core.IconState;
import io.github.sfour1977.pixelsig.render.PixelSignalDrawable;
import io.github.sfour1977.pixelsig.render.RenderOptions;
import io.github.sfour1977.pixelsig.util.XLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 在 SystemUI 的视图树里找“移动信号”图标，把它换成我们的 Drawable。
 *
 * 只认 id 名（mobile_signal / mobile_type / mobile_inout 这一套），不猜类名，
 * 也不改容器布局：因为整张图仍然画在原来那个 24dp 的图标位里。
 * 双卡时把第二个 mobile 图标整组 GONE 掉，两张卡就共用一个槽位。
 */
final class MobileSlots {

    private static final String TAG = "MobileSlots";
    private static final long WATCHDOG_MS = 60000L;
    private static final long BURN_MS = 10 * 60 * 1000L;
    private static final float[] BURN_DY = {0f, 0.8f, 0f, -0.8f};
    private static final int KIND_RAT = 1;
    private static final int KIND_ARROWS = 2;
    private static final int KIND_EXTRA = 3;
    private static final int KIND_UNIT = 4;

    /** 防止我们自己的 setImageDrawable 再触发钩子。 */
    private static final ThreadLocal<Boolean> GUARD = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private final Context context;
    private final PowerManager powerManager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float density;
    private final SparseArray<String> idNames = new SparseArray<>();
    private final SparseArray<String> idNamesLower = new SparseArray<>();
    /** WeakHashMap 包一层 Set：窗口销毁后 root 可以被回收，不会把整棵旧视图树挂在模块里。 */
    private final Set<View> preDrawRoots =
            Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private final List<Slot> slots = new ArrayList<>();
    /** View -> Slot 的 O(1) 查找（HashMap 按 equals，这里必须用引用语义，避免 View 重写 equals）。 */
    private final Map<View, Slot> slotByView = new IdentityHashMap<>();
    /** 见过的系统制式 / 箭头 View：kind 1=制式标 2=箭头；值是这个 View 原本的可见性。 */
    private final Map<View, Integer> decorKind = new WeakHashMap<>();
    private final Map<View, Integer> decorOriginal = new WeakHashMap<>();
    private final Set<Class<?>> hookedUnits = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<Class<?>> hookedImageClasses = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<java.lang.reflect.Method> hookedImageMethods = new java.util.HashSet<>();
    /** 类名里是否含 SignalUnit 的缓存，避免每次 onAttach 都拼 getSimpleName()。 */
    private final Map<Class<?>, Boolean> unitClassCache = new WeakHashMap<>();
    /** 信号容器 -> 交换前的原始 index，用于还原 */
    private final Map<View, Integer> swappedSignalIndex = new WeakHashMap<>();

    private Config config = new Config();
    private IconState state = IconState.EMPTY;
    private String lastBounds = "?";
    private boolean hooksInstalled;
    private boolean maintaining;
    private int burnStep;
    private float burnY;
    private int configTick;
    /** 配置 / burnY 没变就复用同一份 RenderOptions，避免每次 apply 都 new。 */
    private RenderOptions cachedOptions;
    private float cachedOptionsBurnY = Float.NaN;
    /** watchdog 每分钟置一次：做一遍完整扫描兜底（平时只做轻量校验）。 */
    private boolean deepScan;

    MobileSlots(Context context) {
        this.context = context;
        this.powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        this.density = context.getResources().getDisplayMetrics().density;
    }

    void setConfig(Config next) {
        if (next == null) {
            return;
        }
        boolean changed = !next.toJson().equals(config.toJson());
        config = next;
        if (!changed) {
            return;
        }
        cachedOptions = null;
        if (!next.burnInShift) {
            burnY = 0f;
            burnStep = 0;
        }
        // 先把系统制式/箭头按新设置放回或收起，再重画；这样四个“隐藏系统…”开关都能来回切
        applyDecorations();
        applyState(state);
    }

    private RenderOptions options() {
        if (cachedOptions == null || cachedOptionsBurnY != burnY) {
            RenderOptions opt = RenderOptions.from(config);
            opt.offsetYdp += burnY;
            cachedOptions = opt;
            cachedOptionsBurnY = burnY;
        }
        return cachedOptions;
    }

    void installHooks() {
        if (hooksInstalled) {
            return;
        }
        hooksInstalled = true;

        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        onAttach((View) param.thisObject);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            XLog.e("hook onAttachedToWindow", t);
        }

        try {
            XposedHelpers.findAndHookMethod(View.class, "onDetachedFromWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        onDetach((View) param.thisObject);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            XLog.e("hook onDetachedFromWindow", t);
        }

        try {
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageDrawable",
                    Drawable.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                onDrawableSet((ImageView) param.thisObject);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
        } catch (Throwable t) {
            XLog.e("hook setImageDrawable", t);
        }

        // 有些 ROM 用 setImageResource / setImageIcon 绕开 setImageDrawable
        try {
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageResource", int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                onDrawableSet((ImageView) param.thisObject);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
        } catch (Throwable t) {
            XLog.e("hook setImageResource", t);
        }

        try {
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageIcon",
                    android.graphics.drawable.Icon.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                onDrawableSet((ImageView) param.thisObject);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
        } catch (Throwable t) {
            XLog.e("hook setImageIcon", t);
        }

        // 系统会在每次信号刷新时把 mobile_inout / mobile_signal_type 设回 VISIBLE，
        // 在 setVisibility 返回时立刻压回 GONE，避免看到“第二对箭头”。
        try {
            XposedHelpers.findAndHookMethod(View.class, "setVisibility", int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View view = (View) param.thisObject;
                                if (view.getVisibility() == View.GONE
                                        || !config.hideSecondSimIcon) {
                                    return;
                                }
                                if (decorKind.containsKey(view)) {
                                    applyDecor(view);
                                    return;
                                }
                                for (Slot slot : slots) {
                                    if (slot.hideTarget == view) {
                                        view.setVisibility(View.GONE);
                                        return;
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
        } catch (Throwable t) {
            XLog.e("hook setVisibility", t);
        }

        if (!maintaining) {
            maintaining = true;
            main.postDelayed(watchdog, WATCHDOG_MS);
            main.postDelayed(burnTicker, BURN_MS);
        }
    }

    /** 每 10 分钟把整张图垂直微移 0 / +0.8 / 0 / -0.8dp，防止状态栏固定位置烧屏。 */
    private final Runnable burnTicker = new Runnable() {
        @Override
        public void run() {
            try {
                // 熄屏不重绘、也不打日志（日志镜像会跨进程唤醒模块 App）
                if (powerManager == null || powerManager.isInteractive()) {
                    if (config.burnInShift) {
                        burnStep = (burnStep + 1) % BURN_DY.length;
                        burnY = BURN_DY[burnStep];
                    } else {
                        burnY = 0f;
                        burnStep = 0;
                    }
                    if (!slots.isEmpty()) {
                        applyState(state);
                    }
                }
            } catch (Throwable t) {
                XLog.e("burnTicker", t);
            }
            main.postDelayed(this, BURN_MS);
        }
    };

    /** 兜底：只在亮屏时每 60 秒做一次完整 apply；熄屏完全不跑。 */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            try {
                if (config.enabled && !slots.isEmpty()
                        && (powerManager == null || powerManager.isInteractive())) {
                    deepScan = true;
                    applyAll();
                }
            } catch (Throwable t) {
                XLog.e("watchdog", t);
            }
            main.postDelayed(this, WATCHDOG_MS);
        }
    };

    void maintainNow() {
        if (!config.enabled || slots.isEmpty()) {
            return;
        }
        applyAll();
    }

    void applyState(IconState next) {
        if (next == null) {
            next = IconState.EMPTY;
        }
        state = next;
        if (!config.enabled) {
            restoreAll();
            return;
        }
        if (slots.isEmpty()) {
            return;
        }
        applyAll();
    }

    private void applyAll() {
        // 关闭“共用一个图标位”= 完全交还系统：原 drawable、原可见性、原装饰
        if (!config.hideSecondSimIcon) {
            restoreNative();
            return;
        }
        // 多进程/多套状态栏时，别的进程可能没收到广播：每 ~9 秒从磁盘重读一次配置。
        if (++configTick % 25 == 0) {
            try {
                Config latest = Config.load(context);
                if (!latest.toJson().equals(config.toJson())) {
                    config = latest;
                    cachedOptions = null;
                }
            } catch (Throwable ignored) {
            }
        }
        if (configTick % 300 == 0) {
            sweepExisting();
        }
        boolean deep = deepScan;
        deepScan = false;
        RenderOptions opt = options();
        // 装饰的隐藏交给 setVisibility 钩子即时处理，平时不再每分钟扫一遍；
        // watchdog 触发的 deepScan 才做一次完整兜底扫描。
        // 关键：SystemUI 可能同时存在多套信号区（锁屏 KeyguardStatusBarView、下拉状态栏……），
        // 每一套里都有一份 mobile_signal。必须按 root 分组，各自保留一张卡，
        // 绝不能跨窗口只留一个 —— 否则锁屏那套会被整组藏掉，看起来就是“没有信号”。
        Map<View, List<Slot>> groups = new LinkedHashMap<>();
        for (Slot slot : slots) {
            if (slot.signal == null) {
                continue;
            }
            slot.primary = false;
            View key = clusterKey(slot);
            List<Slot> list = groups.get(key);
            if (list == null) {
                list = new ArrayList<>(2);
                groups.put(key, list);
            }
            list.add(slot);
        }

        for (List<Slot> group : groups.values()) {
            pruneDetached(group);
            if (group.isEmpty()) {
                continue;
            }
            // 主卡位固定取 mobile_combo 的第一个 SignalUnit，跟 attach 顺序无关
            if (group.size() > 1) {
                for (Slot slot : group) {
                    unitOrder(slot);
                }
                group.sort((a, b) -> Integer.compare(a.order, b.order));
            }
            Slot primary = group.get(0);
            primary.primary = true;
            showSlot(primary);
            if (deep || !primary.clusterDecorScanned) {
                scanClusterDecor(primary);
            }
            boolean primaryWasVisible = visibleInTree(primary.signal);
            // 关键：这一组的每个 mobile_signal 都先换成我们的 drawable。
            // 就算后面主卡位判断偏了、该藏的没藏住，可见的那个也不会是系统原图。
            for (Slot slot : group) {
                try {
                    applyDrawable(slot, opt);
                } catch (Throwable t) {
                    XLog.e("applyDrawable", t);
                }
            }
            for (int i = 1; i < group.size(); i++) {
                Slot slot = group.get(i);
                if (deep) {
                    hideDecorations(slot);
                }
                if (config.hideSecondSimIcon) {
                    hideSlot(slot, primary.signal);
                } else {
                    showSlot(slot);
                }
            }
            // 安全阀：藏完第二张卡后主卡也看不见了，说明藏到了共用祖先，撤销
            if (primaryWasVisible && !visibleInTree(primary.signal)) {
                XLog.e("primary went invisible after hiding 2nd sim; undo", null);
                for (int i = 1; i < group.size(); i++) {
                    showSlot(group.get(i));
                }
            }
        }
    }

    /** 测试功能：把信号容器挪到 WiFi 后面；关闭时按原 index 还原。 */
    private void applyWifiSwap() {
        if (!config.swapWithWifi) {
            restoreWifiSwap();
            return;
        }
        for (Slot slot : slots) {
            if (!slot.primary || slot.signal == null) {
                continue;
            }
            View node = clusterKey(slot.signal);
            boolean done = false;
            ViewGroup lastParent = null;
            for (int depth = 0; depth < 4 && !done; depth++) {
                ViewParent p = node.getParent();
                if (!(p instanceof ViewGroup)) {
                    break;
                }
                ViewGroup parent = (ViewGroup) p;
                lastParent = parent;
                View wifi = findWifiChild(parent);
                if (wifi != null && wifi != node
                        && !contains(node, wifi) && !contains(wifi, node)) {
                    done = moveAfter(parent, node, wifi);
                }
                node = parent;
            }
            if (!done) {
                logSwapDiag("no swappable wifi near " + idName(clusterKey(slot.signal))
                        + " parent=" + (lastParent == null ? "null"
                        : lastParent.getClass().getSimpleName() + "#" + idName(lastParent))
                        + " tree=" + (lastParent == null ? "" : tree(lastParent, 2)));
            }
        }
    }

    private boolean moveAfter(ViewGroup parent, View node, View wifi) {
        int ni = parent.indexOfChild(node);
        int wi = parent.indexOfChild(wifi);
        if (ni < 0 || wi < 0 || ni == wi + 1) {
            return ni == wi + 1;
        }
        if (!swappedSignalIndex.containsKey(node)) {
            swappedSignalIndex.put(node, ni);
        }
        ViewGroup.LayoutParams lp = node.getLayoutParams();
        parent.removeView(node);
        int wi2 = parent.indexOfChild(wifi);
        if (lp != null) {
            parent.addView(node, wi2 + 1, lp);
        } else {
            parent.addView(node, wi2 + 1);
        }
        parent.requestLayout();
        XLog.i("wifi swap: moved " + node.getClass().getSimpleName()
                + "#" + idName(node) + " after " + idName(wifi)
                + " in " + parent.getClass().getSimpleName());
        return true;
    }

    private long lastSwapDiag;

    private void logSwapDiag(String message) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastSwapDiag < 10000L) {
            return;
        }
        lastSwapDiag = now;
        XLog.i("wifi swap: " + message);
    }

    private String childIds(ViewGroup group) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(child.getClass().getSimpleName()).append('#').append(idName(child));
        }
        return sb.toString();
    }

    private void restoreWifiSwap() {
        if (swappedSignalIndex.isEmpty()) {
            return;
        }
        for (Map.Entry<View, Integer> e : new ArrayList<>(swappedSignalIndex.entrySet())) {
            View cluster = e.getKey();
            Integer index = e.getValue();
            if (cluster == null || index == null) {
                continue;
            }
            ViewParent p = cluster.getParent();
            if (!(p instanceof ViewGroup)) {
                continue;
            }
            ViewGroup group = (ViewGroup) p;
            ViewGroup.LayoutParams lp = cluster.getLayoutParams();
            group.removeView(cluster);
            int target = Math.min(index, group.getChildCount());
            if (lp != null) {
                group.addView(cluster, target, lp);
            } else {
                group.addView(cluster, target);
            }
            group.requestLayout();
        }
        swappedSignalIndex.clear();
    }

    private View findWifiChild(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child != null && isWifiId(child)) {
                return child;
            }
        }
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child instanceof ViewGroup
                    && findWifiDescendant((ViewGroup) child, 0) != null) {
                return child;
            }
        }
        return null;
    }

    private View findWifiDescendant(ViewGroup group, int depth) {
        if (depth > 3) {
            return null;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            if (isWifiId(child)) {
                return child;
            }
            if (child instanceof ViewGroup) {
                View found = findWifiDescendant((ViewGroup) child, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private boolean isWifiId(View view) {
        String name = idName(view).toLowerCase(Locale.ROOT);
        if (name.contains("airplane") || name.contains("hotspot")
                || name.contains("nointernet") || name.contains("inout")) {
            return false;
        }
        if (name.equals("wifi") || name.equals("wifi_combo")
                || name.equals("wifi_signal") || name.startsWith("wifi_")) {
            return true;
        }
        // 荣耀状态栏里的 WiFi 常常是无 id 的 StatusBarIconView，只能看描述/symbol
        try {
            CharSequence desc = view.getContentDescription();
            if (desc != null) {
                String d = desc.toString().toLowerCase(Locale.ROOT);
                if (d.contains("wi-fi") || d.contains("wifi") || d.contains("wlan")
                        || d.contains("无线")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Object symbol = XposedHelpers.getObjectField(view, "mSymbol");
            if (symbol != null) {
                String s = symbol.toString().toLowerCase(Locale.ROOT);
                if (s.contains("wifi") || s.contains("wlan")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private String tree(ViewGroup group, int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(child.getClass().getSimpleName()).append('#').append(idName(child));
            try {
                CharSequence desc = child.getContentDescription();
                if (desc != null && desc.length() > 0) {
                    sb.append('(').append(desc).append(')');
                }
            } catch (Throwable ignored) {
            }
            if (depth > 0 && child instanceof ViewGroup) {
                sb.append('{').append(tree((ViewGroup) child, depth - 1)).append('}');
            }
        }
        return sb.toString();
    }

    /** 系统箭头有时挂在 SignalClusterView 上、不在单卡容器里，整个信号区再扫一遍。 */
    private void scanClusterDecor(Slot slot) {
        View cluster = slot.cluster;
        if (cluster == null || cluster == slot.signal) {
            // 视图还没挂上（inflation 阶段），等下一次 apply 再扫
            return;
        }
        slot.clusterDecorScanned = true;
        if (cluster instanceof ViewGroup
                && cluster.getClass().getName().toLowerCase(Locale.ROOT).contains("signalcluster")) {
            scanAndHide((ViewGroup) cluster, 0);
        }
    }

    /** 同一套信号区的标识缓存：挂载后父链不变，不必每次 apply 都爬一遍并 toLowerCase。 */
    private View clusterKey(Slot slot) {
        if (slot.cluster != null) {
            return slot.cluster;
        }
        if (slot.signal == null) {
            return null;
        }
        View key = clusterKey(slot.signal);
        if (key == slot.signal) {
            // 还没挂进父链：这次的结果不可靠，不缓存
            return key;
        }
        slot.cluster = key;
        return key;
    }

    /** 一套信号区的标识：优先认 HwOperatorIconParentView / signal_icons，其次 SignalCluster，最后退回 window。 */
    private static View clusterKey(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) {
            View v = (View) parent;
            String cn = v.getClass().getName().toLowerCase(Locale.ROOT);
            if (cn.contains("signalcluster") || cn.contains("operatoriconparent")) {
                return v;
            }
            int id = v.getId();
            if (id != View.NO_ID) {
                try {
                    String name = v.getResources().getResourceEntryName(id)
                            .toLowerCase(Locale.ROOT);
                    if (name.contains("signal_icons") || name.contains("signal_cluster")) {
                        return v;
                    }
                } catch (Throwable ignored) {
                }
            }
            parent = v.getParent();
        }
        return view.getRootView();
    }

    /** 同一套状态栏里，优先踢掉已经 detach 的旧 View，避免它抢到“主卡”位置。 */
    private static void pruneDetached(List<Slot> group) {
        boolean anyAttached = false;
        for (Slot slot : group) {
            if (slot.signal != null && slot.signal.isAttachedToWindow()) {
                anyAttached = true;
                break;
            }
        }
        if (!anyAttached) {
            return;
        }
        for (int i = group.size() - 1; i >= 0; i--) {
            Slot slot = group.get(i);
            if (slot.signal == null || !slot.signal.isAttachedToWindow()) {
                group.remove(i);
            }
        }
    }

    private static boolean visibleInTree(View view) {
        View current = view;
        while (current != null) {
            if (current.getVisibility() != View.VISIBLE) {
                return false;
            }
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return true;
    }

    /** 完全恢复系统原生：原 drawable、原可见性、原装饰，一个都不留我们的痕迹。 */
    private void restoreNative() {
        for (Slot slot : slots) {
            showSlot(slot);
            if (slot.signal != null && slot.original != null
                    && slot.signal.getDrawable() != slot.original) {
                setDrawable(slot.signal, slot.original);
            }
        }
        for (View view : new ArrayList<>(decorKind.keySet())) {
            if (view == null) {
                continue;
            }
            Integer original = decorOriginal.get(view);
            int target = original == null ? View.VISIBLE : original;
            if (view.getVisibility() != target) {
                view.setVisibility(target);
            }
        }
    }

    private void applyDrawable(Slot slot, RenderOptions opt) {
        if (slot.signal == null) {
            return;
        }
        resolveGeometry(slot);
        PixelSignalDrawable drawable = slot.drawable;
        if (drawable == null) {
            drawable = new PixelSignalDrawable(context);
            slot.drawable = drawable;
        }
        drawable.setOptions(opt);
        drawable.setState(state);
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - slot.lastColorCheck > 2000L) {
            slot.lastColorCheck = now;
            slot.color = resolveColor(slot);
        }
        drawable.setIconColor(slot.color);
        if (slot.signal.getDrawable() != drawable) {
            setDrawable(slot.signal, drawable);
        }
        applySlotWidth(slot);
        int w = slot.signal.getWidth();
        int h = slot.signal.getHeight();
        if (w != slot.lastWidth || h != slot.lastHeight) {
            slot.lastWidth = w;
            slot.lastHeight = h;
            lastBounds = w + "x" + h;
        }
        if (!slot.decorScanned && slot.group != null) {
            // group 为空说明还在 inflation 阶段，等 attach 后 group 有了再扫
            slot.decorScanned = true;
            hideDecorations(slot);
        }
    }

    /** 主卡/副卡排序、SignalUnit 宽度调整要用的父链节点，挂载后缓存一次就够。 */
    private void resolveGeometry(Slot slot) {
        if (slot.signal == null) {
            return;
        }
        if (!slot.unitResolved) {
            View u = findAncestorClass(slot.signal, "signalunit");
            if (u != null) {
                slot.unit = u;
                slot.unitResolved = true;
            } else if (slot.signal.isAttachedToWindow()) {
                // 已挂载还找不到，说明 ROM 这层不叫 SignalUnit，之后不用再找
                slot.unitResolved = true;
            }
        }
        if (!slot.comboResolved) {
            ViewGroup c = findCombo(slot.signal);
            if (c != null) {
                slot.combo = c;
                slot.comboResolved = true;
            } else if (slot.signal.isAttachedToWindow()) {
                slot.comboResolved = true;
            }
        }
    }

    /** 自定义信号区宽度：改 ImageView 的 LayoutParams，让父容器重新排版，左右图标才会跟着靠过来/让开。 */
    private void applySlotWidth(Slot slot) {
        if (slot.signal == null) {
            return;
        }
        ViewGroup.LayoutParams lp = slot.signal.getLayoutParams();
        if (lp == null) {
            return;
        }
        if (!config.customSlotWidth) {
            if (slot.originalWidth != Integer.MIN_VALUE) {
                lp.width = slot.originalWidth;
                slot.signal.setLayoutParams(lp);
                slot.originalWidth = Integer.MIN_VALUE;
            }
            return;
        }
        if (slot.originalWidth == Integer.MIN_VALUE) {
            slot.originalWidth = lp.width;
        }
        int px = Math.round(config.slotWidthDp * density);
        if (lp.width != px) {
            lp.width = px;
            slot.signal.setLayoutParams(lp);
        }
        // 容器也跟着设，父级 LinearLayout 才会真正把左右图标挪过来
        if (slot.group != null) {
            ViewGroup.LayoutParams glp = slot.group.getLayoutParams();
            if (glp != null && glp.width != px) {
                glp.width = px;
                slot.group.setLayoutParams(glp);
            }
        }
        // 荣耀的 SignalUnitUCTView 才是真正占位的那一层
        View unit = slot.unit;
        if (unit != null) {
            ViewGroup.LayoutParams ulp = unit.getLayoutParams();
            if (ulp != null && ulp.width != px) {
                ulp.width = px;
                unit.setLayoutParams(ulp);
            }
        }
    }

    private static View findAncestorClass(View view, String needle) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) {
            if (parent.getClass().getName().toLowerCase(Locale.ROOT).contains(needle)) {
                return (View) parent;
            }
            parent = parent.getParent();
        }
        return null;
    }

    private void hideDecorations(Slot slot) {
        if (slot.group == null) {
            return;
        }
        scanAndHide(slot.group, 0);
        hideGroupExtras(slot);
    }

    /**
     * 容器里除了信号柱本身，其它装饰（制式、箭头、漫游、未知小图标）全部收起。
     * 这是对“两对箭头”的兜底：即使 ROM 的 id 完全不认识，只要它在单卡容器里就会被藏掉。
     */
    private void hideGroupExtras(Slot slot) {
        if (slot.group == null || slot.signal == null) {
            return;
        }
        hideExtrasIn(slot.group, slot, 0);
    }

    private void hideExtrasIn(ViewGroup group, Slot slot, int depth) {
        if (depth > 2) {
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null || child == slot.signal) {
                continue;
            }
            if (contains(child, slot.signal)) {
                if (child instanceof ViewGroup) {
                    hideExtrasIn((ViewGroup) child, slot, depth + 1);
                }
                continue;
            }
            if (containsAnySignal(child)) {
                // 不能把另一张卡的图标一起藏了
                continue;
            }
            trackDecor(child, KIND_EXTRA);
        }
    }

    private static boolean contains(View root, View target) {
        if (root == target) {
            return true;
        }
        if (!(root instanceof ViewGroup)) {
            return false;
        }
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (contains(group.getChildAt(i), target)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsAnySignal(View root) {
        for (Slot slot : slots) {
            if (slot.signal != null && contains(root, slot.signal)) {
                return true;
            }
        }
        return false;
    }

    private void scanAndHide(ViewGroup group, int depth) {
        if (depth > 5) {
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            String name = idNameLower(child);
            if (!name.isEmpty()) {
                if (isTypeName(name)) {
                    trackDecor(child, KIND_RAT);
                } else if (isInoutName(name)) {
                    trackDecor(child, KIND_ARROWS);
                }
            }
            if (child instanceof ViewGroup) {
                scanAndHide((ViewGroup) child, depth + 1);
            }
        }
    }

    private void trackDecor(View view, int kind) {
        if (!decorKind.containsKey(view)) {
            decorKind.put(view, kind);
            decorOriginal.put(view, view.getVisibility());
        }
        applyDecor(view);
    }

    private void applyDecor(View view) {
        Integer kind = decorKind.get(view);
        if (kind == null) {
            return;
        }
        boolean hide = config.enabled && config.hideSecondSimIcon
                && ((kind == KIND_RAT && config.hideSystemRat)
                || (kind == KIND_ARROWS && config.hideSystemArrows)
                || (kind == KIND_EXTRA && config.hideExtras)
                || (kind == KIND_UNIT && config.hideSecondSimIcon));
        Integer original = decorOriginal.get(view);
        int target = hide ? View.GONE : (original == null ? View.VISIBLE : original);
        if (view.getVisibility() != target) {
            view.setVisibility(target);
        }
    }

    private void applyDecorations() {
        for (View view : new ArrayList<>(decorKind.keySet())) {
            if (view != null) {
                applyDecor(view);
            }
        }
    }

    private int resolveColor(Slot slot) {
        ImageView view = slot.signal;
        if (config.colorMode == 1) {
            return Color.WHITE;
        }
        if (config.colorMode == 2) {
            return Color.BLACK;
        }
        ColorStateList tint = view.getImageTintList();
        if (tint != null) {
            int c = tint.getColorForState(view.getDrawableState(), Color.WHITE);
            if (Color.alpha(c) != 0) {
                return c;
            }
        }
        try {
            android.view.WindowInsetsController controller = view.getWindowInsetsController();
            if (controller != null) {
                int appearance = controller.getSystemBarsAppearance();
                if ((appearance & android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) != 0) {
                    return Color.BLACK;
                }
            }
        } catch (Throwable ignored) {
        }
        return Color.WHITE;
    }

    private void onAttach(View view) {
        if (GUARD.get()) {
            return;
        }
        Class<?> cls = view.getClass();
        // 荣耀的 TintImageView 会重写 setImageDrawable，基类钩子接不到，逐个类补
        if (view instanceof ImageView) {
            hookImageOverrides(cls);
        }
        // 荣耀把信号柱/箭头/RAT 画在 SignalUnitUCTView.onDraw 里，子 View 只是叠层。
        // 不掐掉这层 onDraw，就会出现“第二对箭头”。
        Boolean isUnit = unitClassCache.get(cls);
        if (isUnit == null) {
            isUnit = cls.getSimpleName().contains("SignalUnit");
            unitClassCache.put(cls, isUnit);
        }
        if (isUnit) {
            hookUnitDraw(cls);
        }
        int id = view.getId();
        if (id == View.NO_ID) {
            return;
        }
        String name = idNameLower(view);
        if (name.isEmpty()) {
            return;
        }

        if (view instanceof ImageView && isSignalName(name)) {
            register((ImageView) view);
        } else if (isTypeName(name)) {
            trackDecor(view, KIND_RAT);
        } else if (isInoutName(name)) {
            trackDecor(view, KIND_ARROWS);
        }
    }

    private void hookImageOverrides(Class<?> cls) {
        if (!hookedImageClasses.add(cls)) {
            return;
        }
        Class<?> current = cls;
        while (current != null && current != ImageView.class) {
            hookDeclaredSetter(current, "setImageDrawable",
                    android.graphics.drawable.Drawable.class);
            hookDeclaredSetter(current, "setImageResource", int.class);
            hookDeclaredSetter(current, "setImageIcon", android.graphics.drawable.Icon.class);
            current = current.getSuperclass();
        }
    }

    private void hookDeclaredSetter(Class<?> cls, String name, Class<?>... params) {
        try {
            java.lang.reflect.Method method = cls.getDeclaredMethod(name, params);
            if (!hookedImageMethods.add(method)) {
                return;
            }
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.thisObject instanceof ImageView) {
                            onDrawableSet((ImageView) param.thisObject);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            XLog.i("hook " + cls.getName() + "#" + name);
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable t) {
            XLog.e("hookDeclaredSetter", t);
        }
    }

    private void hookUnitDraw(Class<?> cls) {
        if (!hookedUnits.add(cls)) {
            return;
        }
        try {
            java.lang.reflect.Method method = null;
            Class<?> current = cls;
            while (current != null && method == null) {
                try {
                    method = current.getDeclaredMethod("onDraw", android.graphics.Canvas.class);
                } catch (NoSuchMethodException e) {
                    current = current.getSuperclass();
                }
            }
            if (method == null) {
                XLog.i("SignalUnit onDraw not found: " + cls.getName());
                return;
            }
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    // 开着模块时，这一层只画背景/高亮；柱、点、制式标、箭头全部由我们的 drawable 负责
                    if (config.enabled && config.hideExtras && config.hideSecondSimIcon) {
                        param.setResult(null);
                    }
                }
            });
            XLog.i("hooked onDraw: " + cls.getName());
        } catch (Throwable t) {
            XLog.e("hookUnitDraw", t);
        }
    }

    private void installPreDraw(View signal) {
        View root = signal.getRootView();
        if (root == null || root == signal) {
            return;
        }
        if (!preDrawRoots.add(root)) {
            return;
        }
        android.view.ViewTreeObserver observer = root.getViewTreeObserver();
        if (!observer.isAlive()) {
            preDrawRoots.remove(root);
            return;
        }
        // 只在状态栏真的要绘制时校验 drawable，空闲时没有任何定时器
        observer.addOnPreDrawListener(() -> {
            try {
                verifyDrawables();
            } catch (Throwable ignored) {
            }
            return true;
        });
    }

    private void verifyDrawables() {
        if (!config.enabled || !config.hideSecondSimIcon) {
            return;
        }
        for (Slot slot : slots) {
            if (slot.signal == null || slot.drawable == null) {
                continue;
            }
            if (slot.signal.getDrawable() != slot.drawable) {
                setDrawable(slot.signal, slot.drawable);
            }
        }
    }

    private void register(ImageView view) {
        hookImageOverrides(view.getClass());
        Slot existing = slotByView.get(view);
        if (existing != null) {
            // 可能是 inflation 阶段先注册的（group 为空），attach 后补上
            if (existing.group == null) {
                existing.group = findGroup(view);
            }
            return;
        }
        Slot slot = new Slot();
        slot.signal = view;
        slot.group = findGroup(view);
        slot.original = view.getDrawable();
        slots.add(slot);
        slotByView.put(view, slot);
        installPreDraw(view);
        preHideSiblingUnits(slot);
        XLog.i("mobile signal view #" + slots.size()
                + " id=" + idName(view)
                + " group=" + (slot.group == null ? "null" : slot.group.getClass().getName())
                + " bounds=" + view.getWidth() + "x" + view.getHeight());

        // 同步应用：趁视图还没画第一帧就换掉 drawable，减少下拉通知中心时闪一下系统原样式
        try {
            applyState(state);
        } catch (Throwable t) {
            XLog.e("apply on attach", t);
        }
    }

    /** 状态栏重建 / 换主题时旧图标会 detach，不注销的话新图标会被当成“第二张卡”藏掉。 */
    private void onDetach(View view) {
        Slot slot = slotByView.remove(view);
        if (slot == null) {
            return;
        }
        slots.remove(slot);
        XLog.i("mobile signal view detached, remaining=" + slots.size());
        main.post(() -> {
            if (!slots.isEmpty()) {
                applyState(state);
            }
        });
    }

    /** 同一 mobile_combo 里的副卡 SignalUnit 先整体收起来，避免它先播一遍入场动画。 */
    private void preHideSiblingUnits(Slot slot) {
        if (!config.hideSecondSimIcon) {
            return;
        }
        ViewGroup combo = findCombo(slot.signal);
        if (combo == null) {
            return;
        }
        // 永远保留 combo 的第一个 SignalUnit 作为主卡位，其余立刻收起，
        // 这样不会出现“副卡先动画、主卡后替换”的先后感。
        boolean keptFirst = false;
        for (int i = 0; i < combo.getChildCount(); i++) {
            View child = combo.getChildAt(i);
            if (child == null || !child.getClass().getSimpleName().contains("SignalUnit")) {
                continue;
            }
            if (!keptFirst) {
                keptFirst = true;
                continue;
            }
            trackDecor(child, KIND_UNIT);
        }
    }

    /** 兜底扫一遍现有窗口：把早于钩子创建、没赶上 onAttach 的 mobile_signal 也接管。 */
    void sweepExisting() {
        try {
            List<View> roots = Diag.roots();
            if (roots == null) {
                return;
            }
            for (View root : new ArrayList<>(roots)) {
                walkExisting(root, 0);
            }
        } catch (Throwable t) {
            XLog.e("sweepExisting", t);
        }
    }

    private void walkExisting(View view, int depth) {
        if (view == null || depth > 24) {
            return;
        }
        if (view instanceof ImageView) {
            String name = idNameLower(view);
            if (isSignalName(name)) {
                register((ImageView) view);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                walkExisting(group.getChildAt(i), depth + 1);
            }
        }
    }

    /** 排序用：主卡位固定取 mobile_combo 里下标最小的那个 SignalUnit。结果按 slot 缓存。 */
    private void unitOrder(Slot slot) {
        if (slot.orderResolved) {
            return;
        }
        resolveGeometry(slot);
        ViewGroup combo = slot.combo;
        View unit = slot.unit;
        if (combo == null || unit == null) {
            // 还没挂上：先按 MAX 排，等 attach 之后下一次 apply 再算最终值
            if (slot.signal != null && slot.signal.isAttachedToWindow()) {
                slot.orderResolved = true;
                slot.order = Integer.MAX_VALUE;
            }
            return;
        }
        for (int i = 0; i < combo.getChildCount(); i++) {
            if (combo.getChildAt(i) == unit) {
                slot.order = i;
                slot.orderResolved = true;
                return;
            }
        }
        slot.order = Integer.MAX_VALUE;
        if (slot.signal != null && slot.signal.isAttachedToWindow()) {
            slot.orderResolved = true;
        }
    }

    private static ViewGroup findCombo(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            int id = group.getId();
            if (id != View.NO_ID) {
                try {
                    if ("mobile_combo".equalsIgnoreCase(
                            group.getResources().getResourceEntryName(id))) {
                        return group;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (group.getClass().getSimpleName().toLowerCase(Locale.ROOT)
                    .contains("mobilecombo")) {
                return group;
            }
            parent = group.getParent();
        }
        return null;
    }

    private void onDrawableSet(ImageView view) {
        if (GUARD.get() || !config.enabled || !config.hideSecondSimIcon) {
            return;
        }
        Slot slot = findSlot(view);
        if (slot == null) {
            // 先按 id 认：inflation 阶段父容器还没挂上，looksMobile 会失败
            String name = idNameLower(view);
            if (isSignalName(name) || looksMobile(view)) {
                register(view);
            }
            return;
        }
        if (slot.drawable == null) {
            slot.drawable = new PixelSignalDrawable(context);
        }
        if (view.getDrawable() != slot.drawable) {
            slot.drawable.setOptions(options());
            slot.drawable.setState(state);
            slot.drawable.setIconColor(resolveColor(slot));
            setDrawable(view, slot.drawable);
        }
    }

    /** 不认识 id 时的兜底判断：drawable 是 SignalDrawable，且自己在/父链在 Mobile 容器里。 */
    private boolean looksMobile(ImageView view) {
        String name = idNameLower(view);
        if (name.contains("type") || name.contains("inout") || name.contains("roam")) {
            // mobile_signal_type / mobile_inout 也是 SignalDrawable，但它们是副 View
            return false;
        }
        Drawable d = view.getDrawable();
        if (d == null || !d.getClass().getName().contains("SignalDrawable")) {
            return false;
        }
        if (view.getClass().getName().toLowerCase(Locale.ROOT).contains("wifi")) {
            return false;
        }
        if (view.getClass().getName().toLowerCase(Locale.ROOT).contains("mobile")) {
            return true;
        }
        ViewParent parent = view.getParent();
        for (int depth = 0; depth < 6 && parent != null; depth++) {
            String cn = parent.getClass().getName().toLowerCase(Locale.ROOT);
            if (cn.contains("mobile")) {
                return true;
            }
            if (parent instanceof View) {
                String pid = idNameLower((View) parent);
                if (pid.contains("mobile")) {
                    return true;
                }
            }
            parent = parent.getParent();
        }
        return false;
    }

    private void setDrawable(ImageView view, Drawable drawable) {
        GUARD.set(Boolean.TRUE);
        try {
            view.setImageDrawable(drawable);
        } catch (Throwable t) {
            XLog.e("setImageDrawable", t);
        } finally {
            GUARD.set(Boolean.FALSE);
        }
    }

    /**
     * 找到“只属于这张卡”的最大容器。从 ImageView 往上走，一旦某个祖先里装着主卡就停，
     * 这样两张卡共用的父容器永远不会被藏 —— 之前就是在这里把两个图标一起藏没的。
     */
    private View computeHideUnit(Slot slot, View primarySignal) {
        View best = null;
        ViewParent parent = slot.signal.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            if (slot.signal != primarySignal && primarySignal != null
                    && isDescendant(primarySignal, group)) {
                break;
            }
            best = group;
            parent = group.getParent();
        }
        return best;
    }

    private static boolean isDescendant(View view, ViewGroup ancestor) {
        ViewParent parent = view.getParent();
        while (parent != null) {
            if (parent == ancestor) {
                return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    private void hideSlot(Slot slot, View primarySignal) {
        View target = slot.hideTarget;
        if (target == null) {
            target = computeHideUnit(slot, primarySignal);
            if (target == null) {
                // 和主卡共用一个父容器：只能把这张卡自己的 ImageView 藏掉
                target = slot.signal;
            }
            slot.hideTarget = target;
            Integer tracked = decorOriginal.get(target);
            slot.hideOriginal = tracked != null ? tracked : target.getVisibility();
            boolean containsPrimary = target instanceof ViewGroup && primarySignal != null
                    && isDescendant(primarySignal, (ViewGroup) target);
            XLog.i("hide 2nd-sim target=" + target.getClass().getName()
                    + " id=" + idName(target)
                    + " containsPrimary=" + containsPrimary);
        }
        if (target.getVisibility() != View.GONE) {
            target.setVisibility(View.GONE);
        }
        if (config.compactGap) {
            ViewGroup.LayoutParams lp = target.getLayoutParams();
            if (lp != null && lp.width != 0) {
                if (slot.hideWidth == Integer.MIN_VALUE) {
                    slot.hideWidth = lp.width;
                }
                lp.width = 0;
                target.setLayoutParams(lp);
            }
        } else if (slot.hideWidth != Integer.MIN_VALUE) {
            ViewGroup.LayoutParams lp = target.getLayoutParams();
            if (lp != null) {
                lp.width = slot.hideWidth;
                target.setLayoutParams(lp);
            }
            slot.hideWidth = Integer.MIN_VALUE;
        }
    }

    private void showSlot(Slot slot) {
        if (slot.hideTarget != null) {
            slot.hideTarget.setVisibility(slot.hideOriginal == -1 ? View.VISIBLE : slot.hideOriginal);
            if (slot.hideWidth != Integer.MIN_VALUE) {
                ViewGroup.LayoutParams lp = slot.hideTarget.getLayoutParams();
                if (lp != null) {
                    lp.width = slot.hideWidth;
                    slot.hideTarget.setLayoutParams(lp);
                }
                slot.hideWidth = Integer.MIN_VALUE;
            }
            slot.hideTarget = null;
            slot.hideOriginal = -1;
        }
    }

    private void restoreAll() {
        applyDecorations();
        for (Slot slot : slots) {
            showSlot(slot);
            if (slot.original != null && slot.signal != null
                    && slot.signal.getDrawable() != slot.original) {
                setDrawable(slot.signal, slot.original);
            }
        }
    }

    private Slot findSlot(View view) {
        return slotByView.get(view);
    }

    private ViewGroup findGroup(View view) {
        ViewParent parent = view.getParent();
        ViewGroup fallback = parent instanceof ViewGroup ? (ViewGroup) parent : null;
        for (int depth = 0; depth < 5 && parent instanceof ViewGroup; depth++) {
            ViewGroup group = (ViewGroup) parent;
            String cn = group.getClass().getName().toLowerCase(Locale.ROOT);
            // 只认 Mobile 容器：往上继续走会碰到 SignalClusterView，那可是连 WiFi 一起的
            if (cn.contains("mobile")) {
                return group;
            }
            parent = group.getParent();
        }
        return fallback;
    }

    private String idName(View view) {
        int id = view.getId();
        if (id == View.NO_ID) {
            return "";
        }
        String cached = idNames.get(id);
        if (cached != null) {
            return cached;
        }
        String name = "";
        try {
            name = view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
        }
        if (name == null) {
            name = "";
        }
        idNames.put(id, name);
        return name;
    }

    /** 小写 id 名单独缓存：onDrawableSet / onAttach 这些高频钩子不用每次都 toLowerCase 分配新串。 */
    private String idNameLower(View view) {
        int id = view.getId();
        if (id == View.NO_ID) {
            return "";
        }
        String cached = idNamesLower.get(id);
        if (cached != null) {
            return cached;
        }
        String lower = idName(view).toLowerCase(Locale.ROOT);
        idNamesLower.put(id, lower);
        return lower;
    }

    private static boolean isSignalName(String n) {
        if (n.contains("wifi") || n.contains("bluetooth") || n.contains("bt_")
                || n.contains("battery") || n.contains("cluster")
                || n.contains("type") || n.contains("inout") || n.contains("roaming")) {
            return false;
        }
        if (n.contains("mobile") && (n.contains("signal") || n.contains("level")
                || n.contains("bar") || n.contains("combo"))) {
            return true;
        }
        return n.equals("signal") || n.startsWith("signal_") || n.endsWith("_signal")
                || n.contains("signal_icon");
    }

    private static boolean isTypeName(String n) {
        return n.contains("mobile") && (n.contains("type") || n.contains("rat"));
    }

    private static boolean isInoutName(String n) {
        if (n.contains("wifi") || n.contains("bluetooth") || n.contains("bt_")) {
            return false;
        }
        // 不强制带 mobile：荣耀可能把箭头叫 signal_inout / data_activity
        return n.contains("inout") || (n.contains("mobile") && n.contains("activity"));
    }

    int slotCount() {
        return slots.size();
    }

    String describe() {
        Slot p = slots.isEmpty() ? null : slots.get(0);
        int count = slots.size();
        String group = p == null || p.group == null ? "none" : p.group.getClass().getSimpleName();
        java.util.HashSet<View> clusters = new java.util.HashSet<>();
        int ours = 0;
        int nativeCount = 0;
        for (Slot slot : slots) {
            if (slot.signal != null) {
                clusters.add(clusterKey(slot.signal));
                if (slot.signal.getDrawable() instanceof PixelSignalDrawable) {
                    ours++;
                } else {
                    nativeCount++;
                }
            }
        }
        return "slots=" + count
                + " clusters=" + clusters.size()
                + " oursDrawable=" + ours
                + " nativeDrawable=" + nativeCount
                + " group=" + group
                + " bounds=" + lastBounds
                + " hidden=" + decorKind.size()
                + " enabled=" + config.enabled;
    }

    private static final class Slot {
        ImageView signal;
        ViewGroup group;
        Drawable original;
        PixelSignalDrawable drawable;
        boolean primary;
        boolean decorScanned;
        boolean clusterDecorScanned;
        int color = Color.WHITE;
        long lastColorCheck;
        View hideTarget;
        int hideOriginal = -1;
        int hideWidth = Integer.MIN_VALUE;
        int originalWidth = Integer.MIN_VALUE;
        // 父链节点缓存（挂载后不变）
        View cluster;
        View unit;
        ViewGroup combo;
        boolean unitResolved;
        boolean comboResolved;
        boolean orderResolved;
        int order = Integer.MAX_VALUE;
        int lastWidth = -1;
        int lastHeight = -1;
    }
}
