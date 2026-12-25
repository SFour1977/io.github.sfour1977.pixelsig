package io.github.sfour1977.pixelsig.hook;

import android.app.Application;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import io.github.sfour1977.pixelsig.BuildInfo;
import io.github.sfour1977.pixelsig.core.Config;
import io.github.sfour1977.pixelsig.core.IconState;
import io.github.sfour1977.pixelsig.core.SignalRepository;
import io.github.sfour1977.pixelsig.util.LogMirror;
import io.github.sfour1977.pixelsig.util.XLog;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * SystemUI 侧的总装：
 *  - 进程起来后接管 Application，装三个 View 钩子；
 *  - 起状态源（双卡/制式/WiFi）；
 *  - 注册配置广播（App 改设置后实时推过来），并持久化到 SystemUI 自己的 prefs；
 *  - 回一条 ACTION_STATE 给 App，让它知道“已连上系统界面”。
 */
public final class SystemUiBridge {

    private static boolean installed;
    private static SystemUiBridge sInstance;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MobileSlots slots;
    private final SignalRepository repository;

    private Config config;
    private BroadcastReceiver receiver;
    private IconState lastState = IconState.EMPTY;
    private boolean lateStarted;
    private long lastConfigLog;

    private SystemUiBridge(Application app) {
        this.context = app;
        this.config = Config.load(app);
        this.slots = new MobileSlots(app);
        this.repository = new SignalRepository(app, this::onState);
    }

    public static void install(ClassLoader cl) {
        if (installed) {
            return;
        }
        installed = true;

        // 关键：SystemUI 的状态栏视图是在 Application.onCreate 里 inflate 的。
        // 必须在这一步之前装好 View 钩子，否则这批视图 attach 时没人接，下拉先露系统原图。
        try {
            XposedHelpers.findAndHookMethod(Instrumentation.class, "callApplicationOnCreate",
                    Application.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Application app = (Application) param.args[0];
                                if (isTarget(app)) {
                                    attachEarly(app);
                                }
                            } catch (Throwable t) {
                                XLog.e("attach early failed", t);
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (sInstance != null && isTarget((Application) param.args[0])) {
                                    sInstance.startLate();
                                }
                            } catch (Throwable t) {
                                XLog.e("start late failed", t);
                            }
                        }
                    });
        } catch (Throwable t) {
            XLog.e("hook callApplicationOnCreate failed", t);
            try {
                XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Application app = (Application) param.thisObject;
                            attachEarly(app);
                            if (sInstance != null) {
                                sInstance.startLate();
                            }
                        } catch (Throwable e) {
                            XLog.e("attach failed (fallback)", e);
                        }
                    }
                });
            } catch (Throwable e) {
                XLog.e("fallback hook failed", e);
            }
        }

        try {
            XposedBridge.log("[PixelSig] hooks installed");
        } catch (Throwable ignored) {
        }
    }

    private static boolean isTarget(Application app) {
        String pkg = app.getPackageName();
        return "com.android.systemui".equals(pkg) || "com.hihonor.systemui".equals(pkg);
    }

    private static void attachEarly(Application app) {
        if (sInstance != null) {
            return;
        }
        SystemUiBridge bridge = new SystemUiBridge(app);
        sInstance = bridge;
        bridge.startEarly();
    }

    private void startEarly() {
        XLog.init(context);
        LogMirror.init(context);
        XLog.i("early attach " + context.getPackageName() + " v" + BuildInfo.VERSION_NAME);
        try {
            slots.installHooks();
        } catch (Throwable t) {
            XLog.e("installHooks", t);
        }
        try {
            slots.setConfig(config);
        } catch (Throwable t) {
            XLog.e("early setConfig", t);
        }
    }

    private void startLate() {
        if (lateStarted) {
            return;
        }
        lateStarted = true;
        XLog.i("attach SystemUI " + context.getPackageName() + " v" + BuildInfo.VERSION_NAME
                + " config=" + config.toJson());
        try {
            registerConfigReceiver();
        } catch (Throwable t) {
            XLog.e("registerConfigReceiver", t);
        }
        try {
            repository.setConfig(config);
            repository.start();
        } catch (Throwable t) {
            XLog.e("repository.start", t);
        }
        try {
            slots.setConfig(config);
            slots.maintainNow();
            slots.sweepExisting();
        } catch (Throwable t) {
            XLog.e("initial apply", t);
        }
    }

    private void onState(IconState state) {
        lastState = state;
        // publish() 基本都在主线程；已是主线程就直接应用，省掉一次 Handler 往返
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                slots.applyState(state);
            } catch (Throwable t) {
                XLog.e("applyState", t);
            }
            return;
        }
        main.post(() -> {
            try {
                slots.applyState(state);
            } catch (Throwable t) {
                XLog.e("applyState", t);
            }
        });
    }

    private void registerConfigReceiver() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                try {
                    if (intent == null || !Config.ACTION_CONFIG.equals(intent.getAction())) {
                        return;
                    }
                    Config next = Config.fromJson(intent.getStringExtra(Config.EXTRA_CONFIG));
                    config = next;
                    next.save(context);
                    slots.setConfig(next);
                    repository.setConfig(next);
                    slots.applyState(lastState);
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - lastConfigLog > 10000L) {
                        lastConfigLog = now;
                        XLog.i("config " + next.scalePercent + "% slot=" + next.slotWidthDp
                                + " rat=" + next.ratScalePercent + " align=" + next.alignLeft
                                + " swap=" + next.swapWithWifi);
                    }
                    replyState();
                } catch (Throwable t) {
                    XLog.e("config receiver", t);
                }
            }
        };
        IntentFilter filter = new IntentFilter(Config.ACTION_CONFIG);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
        } catch (Throwable t) {
            XLog.e("register config receiver failed", t);
        }
    }

    private void replyState() {
        try {
            Intent out = new Intent(Config.ACTION_STATE);
            out.setPackage(BuildInfo.MODULE_ID);
            out.putExtra(Config.EXTRA_STATE, stateJson());
            out.putExtra(Config.EXTRA_INFO, slots.describe());
            context.sendBroadcast(out);
        } catch (Throwable ignored) {
        }
    }

    private String stateJson() {
        IconState s = lastState;
        return "{\"dual\":" + s.dual
                + ",\"p\":" + s.primaryLevel
                + ",\"s\":" + s.secondaryLevel
                + ",\"rat\":\"" + s.rat.name() + "\""
                + ",\"wifi\":" + s.wifi
                + ",\"tx\":" + s.tx
                + ",\"rx\":" + s.rx + "}";
    }
}
