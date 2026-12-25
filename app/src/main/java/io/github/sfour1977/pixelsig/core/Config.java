package io.github.sfour1977.pixelsig.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/**
 * 模块配置。App 和 SystemUI 各存一份（跨进程不能直接读对方 SharedPreferences）：
 *  - App 改了之后用显式广播把 JSON 推给 SystemUI；
 *  - SystemUI 侧收到后写进自己的 prefs，进程重启也能恢复；
 *  - 默认值就是“自适应系统图标槽”，不需要用户调任何东西。
 */
public final class Config {

    public static final String PREFS = "pixelsig";
    public static final String KEY = "config";

    public static final String ACTION_CONFIG = "io.github.sfour1977.pixelsig.ACTION_CONFIG";
    public static final String ACTION_STATE = "io.github.sfour1977.pixelsig.ACTION_STATE";
    public static final String EXTRA_CONFIG = "config";
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_INFO = "info";

    /** 总开关：关掉后把系统原来的 drawable / 制式 / 箭头放回去。 */
    public boolean enabled = true;

    /** true = 按系统图标槽自适应；false = 用 scalePercent 手动缩放。默认 80。 */
    public boolean autoScale = true;
    /** 手动缩放百分比，50..140（作用于整张堆叠图：柱、点、制式标、箭头一起）。 */
    public int scalePercent = 80;

    /** 制式标相对大小，80..140（默认比原来大一点）。 */
    public int ratScalePercent = 125;
    /** 制式标上下微调，-4..4 dp。 */
    public int ratOffsetYdp = -2;

    /** 自定义信号区宽度（dp），12..30；customSlotWidth 打开才生效。 */
    public boolean customSlotWidth = true;
    public int slotWidthDp = 17;

    /** 紧凑间距：把副卡空位宽度收成 0，让左右图标靠过来。 */
    public boolean compactGap = true;

    /** 左对齐：内容盒贴住图标槽左边，减少左侧空白（右侧留白交给布局）。 */
    public boolean alignLeft = true;

    /** 隐藏系统信号区里除信号柱以外的装饰（箭头、文字、漫游等，按容器兜底）。 */
    public boolean hideExtras = true;

    /** 水平/垂直微调，单位 dp，-6..6。 */
    public int offsetXdp = -1;
    public int offsetYdp = 0;

    /** 防烧屏：每 10 分钟把整张图在垂直方向微移约 1–2px。 */
    public boolean burnInShift = true;

    /** 双卡时是否画副卡四颗点。 */
    public boolean showSecondaryDots = true;
    /** 制式标总开关。 */
    public boolean showRat = true;
    /** 在制式标右上角显示数据卡槽号（1/2）。 */
    /** 上下行箭头总开关。 */
    public boolean showArrows = true;
    /** 漫游标识总开关（柱上雕 R / 副卡最后一点镂空）。 */
    public boolean showRoaming = true;
    /** 漫游样式 A：柱内雕刻 R（整根保留）。 */
    public boolean roamCarved = false;
    /** 漫游样式 B：柱体断开，独立加宽 R。 */
    public boolean roamWide = true;
    /** 只显示数据卡的漫游标志，副卡不做镂空。 */
    public boolean roamOnlyPrimary = false;
    /** WiFi 连接时隐藏制式标（有真实移动流量时临时显示）。 */
    public boolean hideRatOnWifi = true;
    /** WiFi 连接时隐藏上下行箭头（有真实移动流量时临时显示）。 */
    public boolean hideArrowsOnWifi = true;

    /** 0=跟随系统 tint，1=强制白，2=强制黑。 */
    public int colorMode = 0;

    /** 双卡时把副卡那个独立图标藏掉，两张卡共用一个槽位。 */
    public boolean hideSecondSimIcon = true;
    /** 隐藏 ROM 自带的制式文字（我们自己在图标里画）。 */
    public boolean hideSystemRat = true;
    /** 隐藏 ROM 自带的上下行箭头（我们自己在图标里画）。 */
    public boolean hideSystemArrows = true;
    /** 测试：把信号容器与 WiFi 图标的顺序对调（暂不启用）。 */
    public boolean swapWithWifi = false;
    /** WiFi 下检测到真实移动流量时，临时重现制式标。默认关。 */
    public boolean showRatOnWifiTraffic = false;
    /** WiFi 下检测到真实移动流量时，临时重现上下行箭头。默认关。 */
    public boolean showArrowsOnWifiTraffic = false;

    public Config copy() {
        Config c = new Config();
        c.enabled = enabled;
        c.autoScale = autoScale;
        c.scalePercent = scalePercent;
        c.ratScalePercent = ratScalePercent;
        c.ratOffsetYdp = ratOffsetYdp;
        c.customSlotWidth = customSlotWidth;
        c.slotWidthDp = slotWidthDp;
        c.compactGap = compactGap;
        c.alignLeft = alignLeft;
        c.hideExtras = hideExtras;
        c.offsetXdp = offsetXdp;
        c.offsetYdp = offsetYdp;
        c.burnInShift = burnInShift;
        c.showSecondaryDots = showSecondaryDots;
        c.showRat = showRat;
        c.showArrows = showArrows;
        c.showRoaming = showRoaming;
        c.roamCarved = roamCarved;
        c.roamWide = roamWide;
        c.roamOnlyPrimary = roamOnlyPrimary;
        c.hideRatOnWifi = hideRatOnWifi;
        c.hideArrowsOnWifi = hideArrowsOnWifi;
        c.colorMode = colorMode;
        c.hideSecondSimIcon = hideSecondSimIcon;
        c.hideSystemRat = hideSystemRat;
        c.hideSystemArrows = hideSystemArrows;
        c.swapWithWifi = swapWithWifi;
        c.showRatOnWifiTraffic = showRatOnWifiTraffic;
        c.showArrowsOnWifiTraffic = showArrowsOnWifiTraffic;
        return c;
    }

    public void clamp() {
        // 这三个开关已经从 UI 移除，行为固定；旧配置里的 false 一律纠正
        enabled = true;
        hideSecondSimIcon = true;
        showSecondaryDots = true;
        swapWithWifi = false;
        // 这些开关已从 UI 移除，行为固定在默认值
        compactGap = true;
        alignLeft = true;
        hideExtras = true;
        hideSystemRat = true;
        hideSystemArrows = true;
        if (scalePercent < 50) {
            scalePercent = 50;
        }
        if (scalePercent > 140) {
            scalePercent = 140;
        }
        if (offsetXdp < -6) {
            offsetXdp = -6;
        }
        if (offsetXdp > 6) {
            offsetXdp = 6;
        }
        if (offsetYdp < -6) {
            offsetYdp = -6;
        }
        if (offsetYdp > 6) {
            offsetYdp = 6;
        }
        if (colorMode < 0 || colorMode > 2) {
            colorMode = 0;
        }
        if (ratScalePercent < 80) {
            ratScalePercent = 80;
        }
        if (ratScalePercent > 140) {
            ratScalePercent = 140;
        }
        if (ratOffsetYdp < -4) {
            ratOffsetYdp = -4;
        }
        if (ratOffsetYdp > 4) {
            ratOffsetYdp = 4;
        }
        if (slotWidthDp < 12) {
            slotWidthDp = 12;
        }
        if (slotWidthDp > 30) {
            slotWidthDp = 30;
        }
    }

    public String toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("enabled", enabled);
            o.put("preset", 1);
            o.put("autoScale", autoScale);
            o.put("scalePercent", scalePercent);
            o.put("ratScalePercent", ratScalePercent);
            o.put("ratOffsetYdp", ratOffsetYdp);
            o.put("customSlotWidth", customSlotWidth);
            o.put("slotWidthDp", slotWidthDp);
            o.put("compactGap", compactGap);
            o.put("alignLeft", alignLeft);
            o.put("hideExtras", hideExtras);
            o.put("offsetXdp", offsetXdp);
            o.put("offsetYdp", offsetYdp);
            o.put("burnInShift", burnInShift);
            o.put("hideRatOnWifi", hideRatOnWifi);
            o.put("hideArrowsOnWifi", hideArrowsOnWifi);
            o.put("showSecondaryDots", showSecondaryDots);
            o.put("showRat", showRat);
            o.put("showArrows", showArrows);
            o.put("showRoaming", showRoaming);
            o.put("roamCarved", roamCarved);
            o.put("roamWide", roamWide);
            o.put("roamOnlyPrimary", roamOnlyPrimary);
            o.put("colorMode", colorMode);
            o.put("hideSecondSimIcon", hideSecondSimIcon);
            o.put("hideSystemRat", hideSystemRat);
            o.put("hideSystemArrows", hideSystemArrows);
            o.put("swapWithWifi", swapWithWifi);
            o.put("showRatOnWifiTraffic", showRatOnWifiTraffic);
            o.put("showArrowsOnWifiTraffic", showArrowsOnWifiTraffic);
            return o.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static Config fromJson(String json) {
        Config c = new Config();
        if (json == null || json.isEmpty()) {
            return c;
        }
        try {
            JSONObject o = new JSONObject(json);
            c.enabled = o.optBoolean("enabled", c.enabled);
            c.autoScale = o.optBoolean("autoScale", c.autoScale);
            c.scalePercent = o.optInt("scalePercent", c.scalePercent);
            c.ratScalePercent = o.optInt("ratScalePercent", c.ratScalePercent);
            c.ratOffsetYdp = o.optInt("ratOffsetYdp", c.ratOffsetYdp);
            c.customSlotWidth = o.optBoolean("customSlotWidth", c.customSlotWidth);
            c.slotWidthDp = o.optInt("slotWidthDp", c.slotWidthDp);
            c.compactGap = o.optBoolean("compactGap", c.compactGap);
            c.alignLeft = o.optBoolean("alignLeft", c.alignLeft);
            c.hideExtras = o.optBoolean("hideExtras", c.hideExtras);
            c.offsetXdp = o.optInt("offsetXdp", c.offsetXdp);
            c.offsetYdp = o.optInt("offsetYdp", c.offsetYdp);
            c.burnInShift = o.optBoolean("burnInShift", c.burnInShift);
            c.showSecondaryDots = o.optBoolean("showSecondaryDots", c.showSecondaryDots);
            c.showRat = o.optBoolean("showRat", c.showRat);
            c.showArrows = o.optBoolean("showArrows", c.showArrows);
            c.showRoaming = o.optBoolean("showRoaming", c.showRoaming);
            c.roamCarved = o.optBoolean("roamCarved", c.roamCarved);
            c.roamWide = o.optBoolean("roamWide", c.roamWide);
            c.roamOnlyPrimary = o.optBoolean("roamOnlyPrimary", c.roamOnlyPrimary);
            // 兼容旧版的单一 hideOnWifi
            c.hideRatOnWifi = o.optBoolean("hideRatOnWifi",
                    o.optBoolean("hideOnWifi", c.hideRatOnWifi));
            c.hideArrowsOnWifi = o.optBoolean("hideArrowsOnWifi",
                    o.optBoolean("hideOnWifi", c.hideArrowsOnWifi));
            c.colorMode = o.optInt("colorMode", c.colorMode);
            c.hideSecondSimIcon = o.optBoolean("hideSecondSimIcon", c.hideSecondSimIcon);
            c.hideSystemRat = o.optBoolean("hideSystemRat", c.hideSystemRat);
            c.hideSystemArrows = o.optBoolean("hideSystemArrows", c.hideSystemArrows);
            c.swapWithWifi = o.optBoolean("swapWithWifi", c.swapWithWifi);
            c.showRatOnWifiTraffic = o.optBoolean("showRatOnWifiTraffic", c.showRatOnWifiTraffic);
            c.showArrowsOnWifiTraffic = o.optBoolean("showArrowsOnWifiTraffic", c.showArrowsOnWifiTraffic);
            if (!o.has("preset")) {
                // 旧配置一次性迁移到这一版约定的固定值
                c.autoScale = true;
                c.customSlotWidth = true;
                c.slotWidthDp = 17;
                c.offsetXdp = -1;
                c.ratScalePercent = 125;
                c.ratOffsetYdp = -2;
            }
        } catch (Throwable ignored) {
        }
        c.clamp();
        return c;
    }

    public void save(Context context) {
        clamp();
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
            sp.edit().putString(KEY, toJson()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static Config load(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
            return fromJson(sp.getString(KEY, null));
        } catch (Throwable t) {
            return new Config();
        }
    }
}
