package io.github.sfour1977.pixelsig.render;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import io.github.sfour1977.pixelsig.core.IconState;

/**
 * 塞进 SystemUI 那个 mobile_signal ImageView 的 Drawable。
 * 支持 ImageView 的 imageTintList（若系统设了），否则用 setIconColor 给的颜色。
 */
public final class PixelSignalDrawable extends Drawable {

    private final StackedSignalRenderer renderer = new StackedSignalRenderer();
    private final RectF tmp = new RectF();
    private final int intrinsicPx;

    private IconState state = IconState.EMPTY;
    private RenderOptions options = new RenderOptions();
    private int iconColor = Color.WHITE;
    private ColorStateList tint;
    private ColorFilter colorFilter;
    private int alpha = 255;

    public PixelSignalDrawable(Context context) {
        intrinsicPx = Math.round(24f * context.getResources().getDisplayMetrics().density);
    }

    public void setState(IconState newState) {
        if (newState != null && !newState.equals(state)) {
            state = newState;
            invalidateSelf();
        }
    }

    public IconState getIconState() {
        return state;
    }

    public void setOptions(RenderOptions newOptions) {
        if (newOptions != null && !newOptions.same(options)) {
            options = newOptions;
            invalidateSelf();
        }
    }

    public void setIconColor(int color) {
        if (color != iconColor) {
            iconColor = color;
            invalidateSelf();
        }
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            return;
        }
        int color = tint != null ? tint.getColorForState(getState(), iconColor) : iconColor;
        if (alpha != 255) {
            color = Color.argb(Color.alpha(color) * alpha / 255,
                    Color.red(color), Color.green(color), Color.blue(color));
        }
        tmp.set(b);
        renderer.draw(canvas, tmp, state, options, color, colorFilter);
    }

    @Override
    public void setAlpha(int alpha) {
        if (this.alpha != alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        this.colorFilter = colorFilter;
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        this.tint = tint;
        invalidateSelf();
    }

    @Override
    public void setTint(int tintColor) {
        this.tint = ColorStateList.valueOf(tintColor);
        invalidateSelf();
    }

    @Override
    public int getIntrinsicWidth() {
        return intrinsicPx;
    }

    @Override
    public int getIntrinsicHeight() {
        return intrinsicPx;
    }
}
