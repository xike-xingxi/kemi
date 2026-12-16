package com.kemi.vault.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 液态玻璃面（星语台账 §5.4 保守版，原生手搓不引重库）。
 *
 * 四要素：纵向渐变底（上实下透）+ 顶部高光（白峰值 10%，
 * 到面板高 45% 处渐隐）+ 底部内阴影（黑峰值 5%，面板高
 * 70% 处起渐深，1.8.9 补玻璃厚度）+ 亮白描边 1.5dp
 * （1.9.4 起描边自上而下渐隐到底端 15%：边缘反光
 * 来自上方，旧版均匀描边在填充最透的底边反差最大，
 * 浅卡底部读作一条细长白条，真机 1.9.3 反馈）。
 * 底部阴影对深玻璃白字是加分项；对浅卡深字最差端
 * 复算仍远过 4.5:1（见 IMPL-189 对比度表）。
 * GradientDrawable 叠不出高光渐隐层，所以自绘；
 * shader 按 bounds 缓存，尺寸不变不重建，静态层零每帧开销。
 *
 * 真模糊不在这里：顶/底栏的模糊层是 Ui 里的 backdrop 视图
 * （API 31+ RenderEffect，只模糊壁纸切片层，不碰文字）；
 * 卡片底下只有静态壁纸，模糊无收益，不做（星语 M3 判断）。
 */
public final class GlassDrawable extends Drawable {

    private final int topColor;
    private final int bottomColor;
    private final int strokeColor;
    private final float radiusPx;
    private final float strokePx;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF rectF = new RectF();
    private int alpha = 255;
    private ColorFilter colorFilter;
    private int cachedW = -1;
    private int cachedH = -1;
    private int cachedTop = Integer.MIN_VALUE;

    public GlassDrawable(Context c, int topColor, int bottomColor,
                         int strokeColor, float radiusDp) {
        this.topColor = topColor;
        this.bottomColor = bottomColor;
        this.strokeColor = strokeColor;
        this.radiusPx = Ui.dp(c, radiusDp);
        this.strokePx = Ui.dp(c, 1.5f);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(strokePx);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        int w = b.width();
        int h = b.height();
        if (w <= 0 || h <= 0) return;
        if (w != cachedW || h != cachedH || b.top != cachedTop) {
            cachedW = w;
            cachedH = h;
            cachedTop = b.top;
            fillPaint.setShader(new LinearGradient(
                    0, b.top, 0, b.bottom,
                    topColor, bottomColor, Shader.TileMode.CLAMP));
            // 顶部高光：峰值白 10% → 面板高 45% 处归零
            highlightPaint.setShader(new LinearGradient(
                    0, b.top, 0, b.top + h * 0.45f,
                    0x1AFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            // 底部内阴影：70% 处透明 → 底边黑 5%
            shadePaint.setShader(new LinearGradient(
                    0, b.top + h * 0.70f, 0, b.bottom,
                    0x00000000, 0x0D000000, Shader.TileMode.CLAMP));
            // 描边渐隐：顶端全强度 → 底端 15%（1.9.4 去
            // 卡片底部白条；顶/侧上段轮廓不变，底边只留
            // 微光，层级靠填充+柔影不靠底边亮线）
            int strokeBottom = (strokeColor & 0x00FFFFFF)
                    | ((int) (android.graphics.Color.alpha(strokeColor)
                            * 0.15f) << 24);
            strokePaint.setShader(new LinearGradient(
                    0, b.top, 0, b.bottom,
                    strokeColor, strokeBottom, Shader.TileMode.CLAMP));
        }
        rectF.set(b);
        clipPath.reset();
        clipPath.addRoundRect(rectF, radiusPx, radiusPx, Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(clipPath);
        fillPaint.setAlpha(alpha);
        fillPaint.setColorFilter(colorFilter);
        canvas.drawRect(b, fillPaint);
        highlightPaint.setAlpha(alpha);
        highlightPaint.setColorFilter(colorFilter);
        canvas.drawRect(b, highlightPaint);
        shadePaint.setAlpha(alpha);
        shadePaint.setColorFilter(colorFilter);
        canvas.drawRect(b, shadePaint);
        canvas.restoreToCount(save);

        // 描边画在裁剪外、内缩半个线宽，边缘才锐利不被裁掉一半
        float inset = strokePx / 2f;
        rectF.set(b.left + inset, b.top + inset,
                b.right - inset, b.bottom - inset);
        // shader 已带描边自身 alpha，paint alpha 只乘
        // Drawable 整体 alpha，避免双重衰减
        strokePaint.setAlpha(alpha);
        strokePaint.setColorFilter(colorFilter);
        canvas.drawRoundRect(rectF,
                Math.max(0f, radiusPx - inset),
                Math.max(0f, radiusPx - inset), strokePaint);
    }

    @Override
    public void getOutline(android.graphics.Outline outline) {
        // 头像 clipToOutline 等靠这个拿到圆角轮廓
        outline.setRoundRect(getBounds(), radiusPx);
        outline.setAlpha(1f);
    }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        this.colorFilter = cf;
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
