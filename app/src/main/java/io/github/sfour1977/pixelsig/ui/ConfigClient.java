package io.github.sfour1977.pixelsig.ui;

import android.content.Context;
import android.content.Intent;

import io.github.sfour1977.pixelsig.core.Config;

/** App → SystemUI 的配置通道（显式广播，不依赖对方进程里有什么类）。 */
public final class ConfigClient {

    private static final String[] TARGETS = {
            "com.android.systemui",
            "com.hihonor.systemui",
    };

    private ConfigClient() {
    }

    public static void send(Context context, Config config) {
        String json = config.toJson();
        for (String pkg : TARGETS) {
            try {
                Intent intent = new Intent(Config.ACTION_CONFIG);
                intent.setPackage(pkg);
                intent.putExtra(Config.EXTRA_CONFIG, json);
                context.sendBroadcast(intent);
            } catch (Throwable ignored) {
            }
        }
    }
}
