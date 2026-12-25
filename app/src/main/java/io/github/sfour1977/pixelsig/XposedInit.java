package io.github.sfour1977.pixelsig;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

import io.github.sfour1977.pixelsig.hook.SystemUiBridge;
import io.github.sfour1977.pixelsig.util.XLog;

/** LSPosed 入口：只挂 SystemUI 进程。 */
public final class XposedInit implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) {
        String pkg = lpparam.packageName;
        if (!"com.android.systemui".equals(pkg) && !"com.hihonor.systemui".equals(pkg)) {
            return;
        }
        XLog.init();
        XLog.i("loaded into " + pkg + " v" + BuildInfo.VERSION_NAME);
        try {
            SystemUiBridge.install(lpparam.classLoader);
        } catch (Throwable t) {
            XLog.e("install failed", t);
        }
    }
}
