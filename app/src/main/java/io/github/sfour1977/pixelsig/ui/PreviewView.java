package io.github.sfour1977.pixelsig.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import io.github.sfour1977.pixelsig.core.Config;
import io.github.sfour1977.pixelsig.core.IconState;
import io.github.sfour1977.pixelsig.render.RenderOptions;
import io.github.sfour1977.pixelsig.render.StackedSignalRenderer;

/** 应用内预览：1× 和 5× 各画一遍，完全复用模块里的同一个渲染器。 */
public final class PreviewView extends View {

    private final StackedSignalRenderer renderer = new StackedSignalRenderer();
    private final Paint caption = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private IconState state = IconState.EMPTY;
    private Config config = new Config();

    public PreviewView(Context context) {
        this(context, null);
    }

    public PreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        caption.setColor(0xFF9AA0A6);
        caption.setTextSize(dp(10));
        guide.setColor(0x33FFFFFF);
        guide.setStrokeWidth(dp(0.5f));
        setBackgroundColor(0xFF0E0F12);
    }

    public void setData(IconState state, Config config) {
        this.state = state;
        this.config = config;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float d = getResources().getDisplayMetrics().density;
        boolean light = config.colorMode == 2;
        canvas.drawColor(light ? 0xFFF2F3F5 : 0xFF0E0F12);
        int color = light ? Color.BLACK : Color.WHITE;
        RenderOptions opt = RenderOptions.from(config);

        float top = dp(18);
        float small = 24 * d;

        // 1×：跟状态栏里一样大
        rect.set(dp(20), top, dp(20) + small, top + small);
        renderer.draw(canvas, rect, state, opt, color, null);
        canvas.drawText("1×  系统图标位", dp(20), top + small + dp(18), caption);

        // 5×：放大看几何
        float big = 24 * d * 5f;
        rect.set(getWidth() - dp(24) - big, top, getWidth() - dp(24), top + big);
        renderer.draw(canvas, rect, state, opt, color, null);
        canvas.drawText("5×", getWidth() - dp(24) - big, top + big + dp(18), caption);

        // 内容盒上下界（17dp），用来核对“与相邻图标齐高”
        if (!light) {
            float u = Math.min(small / 24f, small / 17f);
            float boxH = 17 * u;
            float boxTop = top + (small - boxH) / 2f;
            canvas.drawLine(dp(8), boxTop, dp(44), boxTop, guide);
            canvas.drawLine(dp(8), boxTop + boxH, dp(44), boxTop + boxH, guide);
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
