package io.github.sfour1977.pixelsig.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.telephony.PhoneStateListener;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;
import io.github.sfour1977.pixelsig.util.XLog;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 双卡状态源。全部走公开 API，不依赖 SystemUI 内部字段：
 *  - 默认数据卡：SubscriptionManager.getDefaultDataSubscriptionId()
 *  - 每张卡信号/制式：createForSubscriptionId(subId) + PhoneStateListener
 *  - 5G/5GA：TelephonyDisplayInfo.overrideNetworkType（NSA 底层报 LTE，必须看它）
 *  - WiFi：ConnectivityManager 的 WiFi NetworkCallback（事件驱动；注册失败才退回轮询）
 *  - 上下行：TelephonyManager.getDataActivity() 轮询（系统没有对应回调），
 *    但只在“结果真的会被画出来”时才读，WiFi 下制式标和箭头都被隐藏时直接跳过
 *
 * 功耗相关（2.5.5）：
 *  - 去掉了每 1.5 秒一次的 getAllNetworks()/getNetworkCapabilities() IPC，WiFi 改事件驱动
 *  - 漫游查询 6s→30s，订阅兜底 15s→60s（SIM 广播 / 订阅回调仍即时刷新）
 *  - 状态没变时不分配 IconState、不回调
 *  - 缓存每张卡的 TelephonyManager，不再每次轮询都 createForSubscriptionId
 */
public final class SignalRepository {

    public interface Listener {
        void onChanged(IconState state);
    }

    private static final long TICK_MS = 1500L;
    /** 漫游变化慢：每 20 个心跳（约 30 秒）查一次。 */
    private static final int ROAM_TICKS = 20;
    /** 订阅兜底：每 40 个心跳（约 60 秒）查一次；SIM 广播 / 订阅回调会提前置 dirty。 */
    private static final int SUBS_TICKS = 40;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SubscriptionManager subscriptionManager;
    private final TelephonyManager telephonyManager;
    private final ConnectivityManager connectivityManager;
    private final Listener listener;

    private final Map<Integer, Slot> slots = new LinkedHashMap<>();
    private int tickCount;
    private final Set<Integer> skippedSubs = new HashSet<>();
    private final Map<Integer, PhoneStateListener> phoneListeners = new HashMap<>();

    private boolean wifi;
    private int dataActivity = TelephonyManager.DATA_ACTIVITY_NONE;
    private boolean dataEnabled = true;
    private IconState last = IconState.EMPTY;
    private boolean started;
    private final PowerManager powerManager;
    private boolean interactive;
    private boolean tickerScheduled;
    private boolean subsDirty;
    private int subTick;
    private Config config = new Config();

    /** WiFi 存在性事件驱动；只有注册失败时才在心跳里轮询 refreshConnectivity()。 */
    private boolean wifiEventDriven;
    private final Set<Network> wifiNetworks = new HashSet<>();

    public SignalRepository(Context context, Listener listener) {
        this.context = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        this.listener = listener;
        this.subscriptionManager =
                (SubscriptionManager) this.context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
        this.telephonyManager =
                (TelephonyManager) this.context.getSystemService(Context.TELEPHONY_SERVICE);
        this.connectivityManager =
                (ConnectivityManager) this.context.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.powerManager =
                (PowerManager) this.context.getSystemService(Context.POWER_SERVICE);
    }

    /** App 改了设置后同步过来：状态源据此决定上下行/数据开关还需不需要轮询。 */
    public void setConfig(Config next) {
        if (next == null) {
            return;
        }
        config = next;
        if (started) {
            refreshActivity();
            publish();
        }
    }

    public void start() {
        if (started || subscriptionManager == null || telephonyManager == null) {
            return;
        }
        started = true;
        interactive = powerManager == null || powerManager.isInteractive();
        try {
            subscriptionManager.addOnSubscriptionsChangedListener(
                    context.getMainExecutor(), subscriptionsChanged);
        } catch (Throwable ignored) {
            // 没有权限时靠亮屏兜底轮询
        }
        registerWifiCallback();
        registerSystemReceiver();
        refreshSubscriptions();
        refreshConnectivity();
        refreshActivity();
        refreshRoaming();
        publish();
        scheduleTicker(0);
    }

    public void stop() {
        started = false;
        tickerScheduled = false;
        main.removeCallbacks(ticker);
        if (wifiEventDriven && connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(wifiCallback);
            } catch (Throwable ignored) {
            }
            wifiEventDriven = false;
        }
        wifiNetworks.clear();
        try {
            context.unregisterReceiver(systemReceiver);
        } catch (Throwable ignored) {
        }
        try {
            subscriptionManager.removeOnSubscriptionsChangedListener(subscriptionsChanged);
        } catch (Throwable ignored) {
        }
        for (Map.Entry<Integer, PhoneStateListener> e : phoneListeners.entrySet()) {
            try {
                TelephonyManager tm = telephonyManager.createForSubscriptionId(e.getKey());
                tm.listen(e.getValue(), PhoneStateListener.LISTEN_NONE);
            } catch (Throwable ignored) {
            }
        }
        phoneListeners.clear();
        slots.clear();
    }

    private void scheduleTicker(long delayMs) {
        if (!started || !interactive || tickerScheduled) {
            return;
        }
        tickerScheduled = true;
        main.postDelayed(ticker, delayMs);
    }

    private void registerSystemReceiver() {
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction("android.intent.action.SIM_STATE_CHANGED");
            filter.addAction("android.telephony.action.SIM_CARD_STATE_CHANGED");
            filter.addAction("android.telephony.action.SIM_SLOT_STATE_CHANGED");
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(systemReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(systemReceiver, filter);
            }
        } catch (Throwable t) {
            XLog.e("register system receiver", t);
        }
    }

    private void registerWifiCallback() {
        if (connectivityManager == null) {
            return;
        }
        try {
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build();
            connectivityManager.registerNetworkCallback(request, wifiCallback, main);
            wifiEventDriven = true;
        } catch (Throwable t) {
            // 注册不了就退回每 1.5 秒 getAllNetworks() 的旧路径
            wifiEventDriven = false;
            XLog.e("register wifi callback", t);
        }
    }

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                interactive = false;
                tickerScheduled = false;
                main.removeCallbacks(ticker);
                return;
            }
            if (Intent.ACTION_SCREEN_ON.equals(action)) {
                interactive = true;
                subsDirty = true;
                refreshSubscriptions();
                refreshConnectivity();
                refreshActivity();
                refreshRoaming();
                publish();
                scheduleTicker(0);
                return;
            }
            // SIM 状态/卡槽广播：立刻查一次，不等兜底
            subsDirty = true;
            if (interactive) {
                refreshSubscriptions();
                publish();
            }
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tickerScheduled = false;
            if (!started || !interactive) {
                return;
            }
            // 软卡检测：默认 60 秒兜底一次；SIM 广播/订阅变化会提前置 dirty
            if (subsDirty || ++subTick % SUBS_TICKS == 0) {
                refreshSubscriptions();
                subsDirty = false;
            }
            if (!wifiEventDriven) {
                refreshConnectivity();
            }
            refreshActivity();
            // 漫游变化慢，20 个心跳（约 30 秒）查一次即可
            if (++tickCount % ROAM_TICKS == 0) {
                refreshRoaming();
            }
            publish();
            scheduleTicker(TICK_MS);
        }
    };

    private final SubscriptionManager.OnSubscriptionsChangedListener subscriptionsChanged =
            new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override
                public void onSubscriptionsChanged() {
                    // 回调由 getMainExecutor() 派发，已在主线程
                    refreshSubscriptions();
                    refreshActivity();
                    publish();
                }
            };

    /** WiFi 有无由系统事件驱动：只有网络增删才回调，稳态下零轮询。 */
    private final ConnectivityManager.NetworkCallback wifiCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    if (wifiNetworks.add(network)) {
                        onWifiMaybeChanged();
                    }
                }

                @Override
                public void onLost(Network network) {
                    if (wifiNetworks.remove(network)) {
                        onWifiMaybeChanged();
                    }
                }
            };

    private void onWifiMaybeChanged() {
        boolean next = !wifiNetworks.isEmpty();
        if (next == wifi) {
            return;
        }
        wifi = next;
        // WiFi 一变，上下行/数据开关要不要轮询也跟着变，立刻重读一次
        refreshActivity();
        publish();
    }

    private void refreshSubscriptions() {
        java.util.List<android.telephony.SubscriptionInfo> infos;
        try {
            infos = subscriptionManager.getActiveSubscriptionInfoList();
        } catch (Throwable t) {
            infos = null;
        }
        Set<Integer> alive = new HashSet<>();
        if (infos != null) {
            for (android.telephony.SubscriptionInfo info : infos) {
                int id = info.getSubscriptionId();
                if (id == SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    continue;
                }
                int simSlot = info.getSimSlotIndex();
                int simState = -1;
                try {
                    simState = telephonyManager.getSimState(simSlot);
                } catch (Throwable ignored) {
                }
                // 软关闭的卡仍可能留在 active 列表里：先问隐藏的启用状态，再看 SIM state
                Boolean enabled = isSubscriptionEnabled(id);
                boolean off = enabled != null && !enabled;
                if (!off && (simState == TelephonyManager.SIM_STATE_ABSENT
                        || simState == TelephonyManager.SIM_STATE_NOT_READY
                        || simState == TelephonyManager.SIM_STATE_PERM_DISABLED)) {
                    off = true;
                }
                if (off) {
                    if (skippedSubs.add(id)) {
                        XLog.i("sub " + id + " off slot=" + simSlot + " state=" + simState
                                + " enabled=" + enabled + ", treated as single");
                    }
                    continue;
                }
                skippedSubs.remove(id);
                alive.add(id);
                boolean roaming = info.getDataRoaming() == 1;
                if (!slots.containsKey(id)) {
                    addSlot(id, roaming);
                }
                // 已存在的卡不再用 SubscriptionInfo.getDataRoaming 覆盖：
                // 它和 isNetworkRoaming() 经常相反，会造成 R 反复闪烁。
            }
        }
        Iterator<Map.Entry<Integer, Slot>> it = slots.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Slot> e = it.next();
            if (!alive.contains(e.getKey())) {
                removeSlot(e.getKey());
                it.remove();
            }
        }
    }

    /** 公开 API 没有启用状态，SystemUI 里反射隐藏方法；拿不到就返回 null。 */
    private java.lang.reflect.Method subEnabledMethod;
    private boolean subEnabledResolved;

    private Boolean isSubscriptionEnabled(int subId) {
        if (!subEnabledResolved) {
            subEnabledResolved = true;
            try {
                subEnabledMethod = SubscriptionManager.class
                        .getMethod("isSubscriptionEnabled", int.class);
            } catch (Throwable ignored) {
                subEnabledMethod = null;
            }
        }
        if (subEnabledMethod == null) {
            return null;
        }
        try {
            Object result = subEnabledMethod.invoke(subscriptionManager, subId);
            return result instanceof Boolean ? (Boolean) result : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void refreshRoaming() {
        for (Slot slot : slots.values()) {
            try {
                boolean r = slotTm(slot).isNetworkRoaming();
                int bit = r ? 1 : 0;
                if (bit == slot.roamCandidate) {
                    if (slot.roamCount < 3) {
                        slot.roamCount++;
                    }
                } else {
                    slot.roamCandidate = bit;
                    slot.roamCount = 1;
                }
                // 连续两次一致才切换，避免语音漫游状态单次抖动导致 R 闪烁
                if (slot.roamCount >= 2 && slot.roaming != r) {
                    slot.roaming = r;
                    XLog.i("roam sub=" + slot.subId + " -> " + r);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private TelephonyManager slotTm(Slot slot) {
        if (slot.tm == null) {
            slot.tm = telephonyManager.createForSubscriptionId(slot.subId);
        }
        return slot.tm;
    }

    private void addSlot(int subId, boolean roaming) {
        Slot slot = new Slot(subId);
        slot.roaming = roaming;
        slot.roamCandidate = roaming ? 1 : 0;
        slot.roamCount = 2;
        try {
            TelephonyManager tm = slotTm(slot);
            try {
                boolean netRoaming = tm.isNetworkRoaming();
                slot.roaming = netRoaming;
                slot.roamCandidate = netRoaming ? 1 : 0;
                slot.roamCount = 2;
            } catch (Throwable ignored) {
            }
            SignalStrength ss = tm.getSignalStrength();
            slot.level = ss == null ? 0 : ss.getLevel();
            int netType = 0;
            try {
                netType = tm.getDataNetworkType();
            } catch (Throwable ignored) {
            }
            slot.netType = netType;
            slot.rat = Rat.from(netType, 0);
        } catch (Throwable ignored) {
        }

        PhoneStateListener l = new PhoneStateListener() {
            @Override
            public void onSignalStrengthsChanged(SignalStrength signalStrength) {
                final int level = signalStrength == null ? 0 : signalStrength.getLevel();
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    updateSignal(subId, level);
                } else {
                    main.post(() -> updateSignal(subId, level));
                }
            }

            @Override
            public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
                if (info == null) {
                    return;
                }
                final int override = info.getOverrideNetworkType();
                final int netType = info.getNetworkType();
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    updateDisplay(subId, netType, override);
                } else {
                    main.post(() -> updateDisplay(subId, netType, override));
                }
            }
        };
        try {
            slotTm(slot).listen(
                    l,
                    PhoneStateListener.LISTEN_SIGNAL_STRENGTHS
                            | PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED);
            phoneListeners.put(subId, l);
        } catch (Throwable ignored) {
        }
        slots.put(subId, slot);
    }

    private void updateSignal(int subId, int level) {
        Slot s = slots.get(subId);
        if (s == null || s.level == level) {
            return;
        }
        s.level = level;
        publish();
    }

    private void updateDisplay(int subId, int netType, int override) {
        Slot s = slots.get(subId);
        if (s == null) {
            return;
        }
        Rat rat = Rat.from(netType, override);
        if (s.netType == netType && s.override == override && s.rat == rat) {
            return;
        }
        s.override = override;
        s.netType = netType;
        s.rat = rat;
        publish();
    }

    private void removeSlot(int subId) {
        PhoneStateListener l = phoneListeners.remove(subId);
        if (l != null) {
            try {
                Slot s = slots.get(subId);
                TelephonyManager tm = s != null && s.tm != null
                        ? s.tm : telephonyManager.createForSubscriptionId(subId);
                tm.listen(l, PhoneStateListener.LISTEN_NONE);
            } catch (Throwable ignored) {
            }
        }
    }

    private void refreshConnectivity() {
        boolean found = false;
        if (connectivityManager != null) {
            try {
                for (Network n : connectivityManager.getAllNetworks()) {
                    NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(n);
                    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        found = true;
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        wifi = found;
    }

    /**
     * 只读“真的会画出来”的状态：
     *  - 上下行箭头被隐藏（WiFi 下且没开流量重现）时，getDataActivity 的返回值不会影响图标
     *  - 制式标被 WiFi 隐藏、也没开流量重现时，isDataEnabled 同理
     * 跳过时把 dataActivity 归零，避免残留旧值。
     */
    private void refreshActivity() {
        if (needTraffic()) {
            try {
                dataActivity = telephonyManager.getDataActivity();
            } catch (Throwable t) {
                dataActivity = TelephonyManager.DATA_ACTIVITY_NONE;
            }
        } else {
            dataActivity = TelephonyManager.DATA_ACTIVITY_NONE;
        }
        if (needDataEnabled()) {
            try {
                dataEnabled = telephonyManager.isDataEnabled();
            } catch (Throwable ignored) {
                // 权限/版本拿不到时不强行隐藏制式标
                dataEnabled = true;
            }
        }
    }

    private boolean needTraffic() {
        Config c = config;
        if (c.showArrows) {
            // 蜂窝、WiFi 不隐藏箭头、或开了“WiFi 有流量时重现箭头”都需要真实流量
            if (!wifi || !c.hideArrowsOnWifi || c.showArrowsOnWifiTraffic) {
                return true;
            }
        }
        // 制式标的“WiFi 有流量时重现”
        return c.showRat && wifi && c.hideRatOnWifi && c.showRatOnWifiTraffic;
    }

    private boolean needDataEnabled() {
        Config c = config;
        if (!wifi) {
            return c.showRat || c.showArrows;
        }
        boolean ratOnWifi = c.showRat && (!c.hideRatOnWifi || c.showRatOnWifiTraffic);
        return ratOnWifi || needTraffic();
    }

    private void publish() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::publish);
            return;
        }
        int dataSubId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
        try {
            dataSubId = subscriptionManager.getDefaultDataSubscriptionId();
        } catch (Throwable ignored) {
        }

        // 主卡 = 默认数据卡；没有就取 subId 最小的。副卡 = 剩下 subId 最小的。
        // 直接遍历，不新建 List、不排序、不分配 IconState（值没变时）。
        Slot primary = null;
        for (Slot s : slots.values()) {
            if (s.subId == dataSubId) {
                primary = s;
                break;
            }
            if (primary == null || s.subId < primary.subId) {
                primary = s;
            }
        }
        Slot secondary = null;
        for (Slot s : slots.values()) {
            if (s == primary) {
                continue;
            }
            if (secondary == null || s.subId < secondary.subId) {
                secondary = s;
            }
        }

        boolean dual = secondary != null;
        int pLevel = clampLevel(primary == null ? 0 : primary.level);
        int sLevel = clampLevel(secondary == null ? 0 : secondary.level);
        Rat rat = primary == null ? Rat.NONE : primary.rat;
        boolean tx = dataActivity == TelephonyManager.DATA_ACTIVITY_OUT
                || dataActivity == TelephonyManager.DATA_ACTIVITY_INOUT;
        boolean rx = dataActivity == TelephonyManager.DATA_ACTIVITY_IN
                || dataActivity == TelephonyManager.DATA_ACTIVITY_INOUT;
        boolean pRoam = primary != null && primary.roaming;
        boolean sRoam = secondary != null && secondary.roaming;

        if (last.dual == dual
                && last.primaryLevel == pLevel
                && last.secondaryLevel == sLevel
                && last.rat == rat
                && last.wifi == wifi
                && last.tx == tx
                && last.rx == rx
                && last.dataEnabled == dataEnabled
                && last.primaryRoaming == pRoam
                && last.secondaryRoaming == sRoam) {
            return;
        }
        last = new IconState(dual, pLevel, sLevel, rat, wifi, tx, rx, dataEnabled, pRoam, sRoam);
        try {
            listener.onChanged(last);
        } catch (Throwable ignored) {
        }
    }

    private static int clampLevel(int v) {
        return v < 0 ? 0 : (v > 4 ? 4 : v);
    }

    private static final class Slot {
        final int subId;
        TelephonyManager tm;
        int level;
        boolean roaming;
        int roamCandidate = -1;
        int roamCount;
        int netType;
        int override;
        Rat rat = Rat.NONE;

        Slot(int subId) {
            this.subId = subId;
        }
    }
}