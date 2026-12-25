package io.github.sfour1977.pixelsig.render;

import io.github.sfour1977.pixelsig.core.Config;

/** 把 Config 翻译成绘制参数，渲染层不直接依赖配置存储。 */
public final class RenderOptions {

    public float scale = 1f;
    public float offsetXdp = 0f;
    public float offsetYdp = 0f;
    public float ratScale = 1f;
    public float ratOffsetYdp = 0f;
    public boolean showSecondaryDots = true;
    public boolean showRat = true;
    public boolean showArrows = true;
    public boolean showRoaming = true;
    public boolean roamCarved = false;
    public boolean roamWide = true;
    public boolean roamOnlyPrimary = false;
    public boolean hideRatOnWifi = true;
    public boolean hideArrowsOnWifi = true;
    public boolean showRatOnWifiTraffic = false;
    public boolean showArrowsOnWifiTraffic = false;
    public boolean alignLeft = true;

    public static RenderOptions from(Config c) {
        RenderOptions o = new RenderOptions();
        o.scale = c.autoScale ? 1f : (c.scalePercent / 100f);
        o.offsetXdp = c.offsetXdp;
        o.offsetYdp = c.offsetYdp;
        o.ratScale = c.ratScalePercent / 100f;
        o.ratOffsetYdp = c.ratOffsetYdp;
        o.showSecondaryDots = c.showSecondaryDots;
        o.showRat = c.showRat;
        o.showArrows = c.showArrows;
        o.showRoaming = c.showRoaming;
        o.roamCarved = c.roamCarved;
        o.roamWide = c.roamWide;
        o.roamOnlyPrimary = c.roamOnlyPrimary;
        o.hideRatOnWifi = c.hideRatOnWifi;
        o.hideArrowsOnWifi = c.hideArrowsOnWifi;
        o.showRatOnWifiTraffic = c.showRatOnWifiTraffic;
        o.showArrowsOnWifiTraffic = c.showArrowsOnWifiTraffic;
        o.alignLeft = c.alignLeft;
        return o;
    }

    /** 值相同就不要重绘，避免每 400ms 无意义 invalidate。 */
    public boolean same(RenderOptions o) {
        return o != null
                && scale == o.scale
                && offsetXdp == o.offsetXdp
                && offsetYdp == o.offsetYdp
                && ratScale == o.ratScale
                && ratOffsetYdp == o.ratOffsetYdp
                && showSecondaryDots == o.showSecondaryDots
                && showRat == o.showRat
                && showArrows == o.showArrows
                && showRoaming == o.showRoaming
                && roamCarved == o.roamCarved
                && roamWide == o.roamWide
                && roamOnlyPrimary == o.roamOnlyPrimary
                && hideRatOnWifi == o.hideRatOnWifi
                && hideArrowsOnWifi == o.hideArrowsOnWifi
                && showRatOnWifiTraffic == o.showRatOnWifiTraffic
                && showArrowsOnWifiTraffic == o.showArrowsOnWifiTraffic
                && alignLeft == o.alignLeft;
    }
}
