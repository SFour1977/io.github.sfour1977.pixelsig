package io.github.sfour1977.pixelsig.render;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import io.github.sfour1977.pixelsig.core.IconState;
import io.github.sfour1977.pixelsig.core.Rat;

/**
 * 纯绘制层：不持有 View，不读系统状态，只按 IconState + RenderOptions 画。
 *
 * 设计盒 24 x 17（dp）：横向 = 0.7 边距 + 4.35 箭头列 + 四根柱；纵向 = 柱高（单卡 17 / 双卡 12.5）
 * + 1.1 间隙 + 3.4 点径。
 *
 *  - 四根柱高度固定（0.27/0.55/0.77/1.0），格数只改不透明度 —— 切换信号时轮廓不跳。
 *  - 双卡：柱在上，副卡四点在柱的正下方，点与柱同宽、同列。
 *  - 单卡：柱占满 17，没有点行。
 *  - 制式标与箭头都从内容盒左缘 + EDGE 起画 —— 左缘天然精确对齐。
 *  - 箭头底边压到格子底部：双卡时与副卡点底对齐，单卡时与柱底对齐；高度随柱高缩放。
 *
 * 绘制尺寸始终跟着 ImageView 的 bounds 走，所以默认就是“自适应系统图标槽”；
 * 手动缩放/偏移只在这个基础上乘一个系数。
 */
public final class StackedSignalRenderer {

    public static final float BOX_W = 24f;
    public static final float BOX_H = 17f;

    /** 左侧留给上下行箭头的列宽。 */
    private static final float EDGE = 0.7f;
    private static final float GUTTER = 4.35f;
    private static final float BAR_W = 3.32f;
    private static final float GAP = 1.98f;
    private static final float PITCH = BAR_W + GAP;
    /** 柱区左缘（相对内容盒）。 */
    private static final float BARS_X = EDGE + GUTTER;

    /** 双卡时柱区高度；12.5 + 1.1 + 3.4 = 17。 */
    private static final float DUAL_BARS_H = 12.5f;
    private static final float DUAL_DOT_GAP = 1.1f;
    /** 第 2/3 根各矮 1dp，第 4 根再矮 0.2dp；第 1 根与制式标锚点不动。 */
    private static final float MID_BAR_INSET_DP = 1f;
    private static final float TOP_BAR_INSET_DP = 1.2f;

    /** 四根柱的固定高度比例。 */
    private static final float[] BAR_RATIO = {0.27f, 0.55f, 0.77f, 1.0f};

    /** 未点亮的柱 / 点的透明度。 */
    private static final float DIM = 0.24f;
    /** 未激活箭头的透明度。 */
    private static final float ARROW_DIM = 0.30f;

    /** 制式标的大写高度（dp）。五种制式共用同一 cap 高，所以是“等高绘制”。 */
    private static final float RAT_CAP_DP = 4.4f;
    /** Roboto Medium 的 capHeight / textSize 近似值。 */
    private static final float CAP_RATIO = 0.714f;

    /** CLEAR 的 Xfermode 与取字形墨迹用的 Rect 复用，避免漫游 R 每帧都 new。 */
    private static final PorterDuffXfermode CLEAR_XFERMODE =
            new PorterDuffXfermode(PorterDuff.Mode.CLEAR);

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final Path barPath = new Path();
    private final Rect inkRect = new Rect();

    public StackedSignalRenderer() {
        fill.setStyle(Paint.Style.FILL);
        textPaint.setStyle(Paint.Style.FILL);
        // 制式标加黑：Black 字重比 Medium 粗一档
        textPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        textPaint.setLetterSpacing(-0.01f);
    }

    public void draw(Canvas canvas, RectF bounds, IconState state, RenderOptions opt,
                     int color, ColorFilter filter) {
        if (bounds.width() <= 1f || bounds.height() <= 1f) {
            return;
        }
        if (opt == null) {
            opt = new RenderOptions();
        }
        float baseU = Math.min(bounds.width() / BOX_W, bounds.height() / BOX_H) * 0.985f;
        float u = baseU * opt.scale;
        float leftMargin = opt.alignLeft ? 0f : (bounds.width() - BOX_W * u) / 2f;
        float ox = bounds.left + leftMargin + opt.offsetXdp * baseU;
        float oy = bounds.top + (bounds.height() - BOX_H * u) / 2f + opt.offsetYdp * baseU;

        fill.setColorFilter(filter);
        textPaint.setColorFilter(filter);

        float dotD = BAR_W * u;
        float contentBottom = oy + BOX_H * u;
        boolean dots = state.dual && opt.showSecondaryDots;
        float barsBottom;
        float barsH;
        if (dots) {
            barsBottom = contentBottom - dotD - DUAL_DOT_GAP * u;
            barsH = DUAL_BARS_H * u;
        } else {
            barsH = BOX_H * u;
            barsBottom = contentBottom;
        }

        // 1) 主卡：四根柱；第 2/3 根 −1dp、第 4 根 −1.2dp；漫游时把最高柱顶部 1/3 雕成 R
        for (int i = 0; i < 4; i++) {
            float h = BAR_RATIO[i] * barsH;
            if (i == 1 || i == 2) {
                h = Math.max(h - MID_BAR_INSET_DP * u, h * 0.6f);
            } else if (i == 3) {
                h = Math.max(h - TOP_BAR_INSET_DP * u, h * 0.6f);
            }
            float l = ox + (BARS_X + i * PITCH) * u;
            float r = l + BAR_W * u;
            float t = barsBottom - h;
            fill.setColor(withAlpha(color, i < state.primaryLevel ? 1f : DIM));
            float rad = (r - l) / 2f;
            if (i == 3 && state.primaryRoaming && opt.showRoaming && opt.roamCarved) {
                if (state.primaryLevel < 4) {
                    // 信号未满、柱子变暗时，雕刻的 R 用亮色填充，避免只剩一个黑洞
                    canvas.drawRoundRect(l, t, r, barsBottom, rad, rad, fill);
                    drawBrightRoamingR(canvas, l, r, barsBottom - h / 3f, barsBottom, color);
                } else {
                    // 满格时保持雕刻：整根保留，底部 1/3 挖出 R
                    int layer = canvas.saveLayer(l - u, t - u, r + u, barsBottom + u, null);
                    canvas.drawRoundRect(l, t, r, barsBottom, rad, rad, fill);
                    carveRoamingR(canvas, l, r, barsBottom - h / 3f, barsBottom);
                    canvas.restoreToCount(layer);
                }
            } else if (i == 3 && state.primaryRoaming && opt.showRoaming && opt.roamWide) {
                // 样式 B：柱体平口断开，R 单独占满下 1/3 并拉到柱宽
                float region = h / 3f;
                float gap = Math.min(1.5f * u, region * 0.35f);
                float cut = barsBottom - region - gap;
                // 单条 Path 画“圆顶平底”，避免顶帽与柱身接缝处出现半透明色差
                barPath.reset();
                barPath.moveTo(l, cut);
                barPath.lineTo(l, t + rad);
                barPath.quadTo(l, t, l + rad, t);
                barPath.lineTo(r - rad, t);
                barPath.quadTo(r, t, r, t + rad);
                barPath.lineTo(r, cut);
                barPath.close();
                canvas.drawPath(barPath, fill);
                drawWideRoamingR(canvas, l, r, barsBottom - region, barsBottom,
                        withAlpha(color, 1f));
            } else {
                canvas.drawRoundRect(l, t, r, barsBottom, rad, rad, fill);
            }
        }

        // 2) 副卡：四颗点，与柱同列、同宽；漫游时最后一颗竖着拆成两半
        if (dots) {
            for (int i = 0; i < 4; i++) {
                float cx = ox + (BARS_X + i * PITCH) * u + BAR_W * u / 2f;
                float cy = contentBottom - dotD / 2f;
                fill.setColor(withAlpha(color, i < state.secondaryLevel ? 1f : DIM));
                if (i == 3 && state.secondaryRoaming && opt.showRoaming
                        && !opt.roamOnlyPrimary) {
                    // 外圈跟随信号格变暗；非满格时把中间镂空填亮，和样式 A 的 R 一致
                    float outer = dotD / 2f;
                    float stroke = dotD * 0.28f;
                    boolean full = i < state.secondaryLevel;
                    fill.setColor(withAlpha(color, full ? 1f : DIM));
                    fill.setStyle(Paint.Style.STROKE);
                    fill.setStrokeWidth(stroke);
                    canvas.drawCircle(cx, cy, outer - stroke / 2f, fill);
                    fill.setStyle(Paint.Style.FILL);
                    if (!full) {
                        fill.setColor(withAlpha(color, 1f));
                        canvas.drawCircle(cx, cy, Math.max(0f, outer - stroke), fill);
                    }
                } else {
                    canvas.drawCircle(cx, cy, dotD / 2f, fill);
                }
            }
        }

        // 移动数据开着、且真的在收发，并且对应开关允许时才临时露出来
        boolean traffic = state.dataEnabled && (state.tx || state.rx);
        boolean trafficRat = traffic && opt.showRatOnWifiTraffic;
        boolean trafficArrows = traffic && opt.showArrowsOnWifiTraffic;
        boolean wifiHidesRat = state.wifi && opt.hideRatOnWifi && !trafficRat;
        boolean wifiHidesArrows = state.wifi && opt.hideArrowsOnWifi && !trafficArrows;

        // 第一根柱的顶边：制式标底边和箭头顶边都以它为基准
        float firstBarTop = barsBottom - BAR_RATIO[0] * barsH;

        // 3) 上下行箭头
        if (opt.showArrows && !wifiHidesArrows) {
            drawArrows(canvas, ox + EDGE * u, contentBottom, firstBarTop, u,
                    color, state.tx, state.rx);
        }

        // 4) 制式标：数据开关关掉时不画；WiFi 隐藏时若有真实流量则临时显示
        if (opt.showRat && state.dataEnabled && !wifiHidesRat && state.rat != Rat.NONE) {
            float capPx = RAT_CAP_DP * u * opt.ratScale;
            // 单卡时其余数值沿用当前配置，只有制式标上下比双卡再低 2
            float ratOffset = opt.ratOffsetYdp + (state.dual ? 0f : -2f);
            float baseline = firstBarTop - 0.35f * u + ratOffset * u;
            baseline = Math.max(baseline, oy + capPx);
            drawRat(canvas, ox + EDGE * u, baseline, capPx, state.rat, color);
        }
    }

    /** 漫游：最高一根顶部 1/3 让位给 R。 */
    /** 样式 A 的非满格状态：柱子变暗，但雕刻的 R 用亮色填出来。 */
    private void drawBrightRoamingR(Canvas canvas, float l, float r, float regionTop,
                                    float regionBottom, int color) {
        float region = regionBottom - regionTop;
        if (region <= 0.2f) {
            return;
        }
        float cap = Math.min(region * 0.9f, (r - l) * 0.95f);
        if (cap < 0.8f) {
            return;
        }
        textPaint.setColor(withAlpha(color, 1f));
        textPaint.setTextSize(cap / CAP_RATIO);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextScaleX(1f);
        float baseline = regionBottom - (region - cap) * 0.5f;
        canvas.drawText("R", (l + r) / 2f, baseline, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 样式 A：整根柱保留，底部 1/3 用 CLEAR 雕出 R。 */
    private void carveRoamingR(Canvas canvas, float l, float r, float regionTop,
                               float regionBottom) {
        float region = regionBottom - regionTop;
        if (region <= 0.2f) {
            return;
        }
        float cap = Math.min(region * 0.9f, (r - l) * 0.95f);
        if (cap < 0.8f) {
            return;
        }
        clearPaint.set(textPaint);
        clearPaint.setXfermode(CLEAR_XFERMODE);
        clearPaint.setTextSize(cap / CAP_RATIO);
        clearPaint.setTextAlign(Paint.Align.CENTER);
        float baseline = regionBottom - (region - cap) * 0.5f;
        canvas.drawText("R", (l + r) / 2f, baseline, clearPaint);
        clearPaint.setXfermode(null);
    }

    /** 样式 B：下 1/3 单独放一个加宽加粗的 R，宽度拉到整根柱宽。 */
    private void drawWideRoamingR(Canvas canvas, float l, float r, float regionTop,
                                  float regionBottom, int color) {
        float region = regionBottom - regionTop;
        if (region <= 0.2f) {
            return;
        }
        float cap = region * 0.92f;
        if (cap < 0.8f) {
            return;
        }
        float stroke = cap * 0.06f;
        textPaint.setColor(color);
        textPaint.setTextSize(cap / CAP_RATIO);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextScaleX(1f);
        textPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        textPaint.setStrokeWidth(stroke);
        textPaint.setStrokeJoin(Paint.Join.ROUND);
        Rect ink = inkRect;
        textPaint.getTextBounds("R", 0, 1, ink);
        if (ink.width() > 0) {
            float sx = ((r - l) - stroke) / ink.width();
            textPaint.setTextScaleX(sx);
            float baseline = regionTop + (region - cap) * 0.5f - ink.top;
            canvas.drawText("R", l + stroke / 2f - ink.left * sx, baseline, textPaint);
        }
        textPaint.setTextScaleX(1f);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setStrokeWidth(0f);
    }

    private void drawArrows(Canvas canvas, float x, float bottom, float firstBarTop, float u,
                            int color, boolean tx, boolean rx) {
        // 顶边对齐第一根柱，底边压到格子底；单卡时第一根柱很矮，给一个 5.2dp 下限
        float totalH = Math.max(5.2f * u, Math.min(9.0f * u, bottom - firstBarTop));
        float th = (totalH - 0.6f * u) / 2f;
        float aw = Math.min(totalH * 0.52f, 3.55f * u);
        float upTop = bottom - totalH;
        float upBase = upTop + th;
        float downBase = upBase + 0.6f * u;

        arrowPath.reset();
        arrowPath.moveTo(x, upBase);
        arrowPath.lineTo(x + aw, upBase);
        arrowPath.lineTo(x + aw / 2f, upTop);
        arrowPath.close();
        fill.setColor(withAlpha(color, tx ? 1f : ARROW_DIM));
        canvas.drawPath(arrowPath, fill);

        arrowPath.reset();
        arrowPath.moveTo(x, downBase);
        arrowPath.lineTo(x + aw, downBase);
        arrowPath.lineTo(x + aw / 2f, downBase + th);
        arrowPath.close();
        fill.setColor(withAlpha(color, rx ? 1f : ARROW_DIM));
        canvas.drawPath(arrowPath, fill);
    }

    private void drawRat(Canvas canvas, float x, float baseline, float capPx, Rat rat, int color) {
        textPaint.setTextSize(capPx / CAP_RATIO);
        textPaint.setColor(withAlpha(color, 1f));
        // 五种制式共用同一个 cap 高，基线也同一条
        canvas.drawText(rat.label, x, baseline, textPaint);
    }

    private static int withAlpha(int color, float mul) {
        int a = Math.round(((color >>> 24) & 0xFF) * mul);
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
