package com.kemi.vault.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * APP 背景。
 *
 * 全部用代码画，不嵌图片：
 *   - 图片会让 APK 变大，不同屏幕比例还会被裁切
 *   - 深色渐变在任何分辨率下都不会糊
 *
 * 每种背景 = 一条竖向渐变（底色）+ 一到两团径向光晕（氛围）。
 * 光晕画在角落，不压住中间的文字和卡片。
 *
 * 选择存在 Prefs 里，全 APP 共用一套，设置页改完立即生效。
 */
public final class Wallpaper {

    /** 深紫黑 → 深蓝（默认） */
    public static final int PURPLE_BLUE = 0;
    /** 纯深蓝 */
    public static final int DEEP_BLUE = 1;
    /** 深紫 → 黑 */
    public static final int VIOLET = 2;
    /** 极简深灰 */
    public static final int MINIMAL = 3;
    /** 墨绿 → 深青 */
    public static final int FOREST = 4;

    public static final int COUNT = 5;

    private Wallpaper() {}

    public static String name(int kind) {
        switch (kind) {
            case DEEP_BLUE: return "深海";
            case VIOLET:    return "夜色";
            case MINIMAL:   return "极简";
            case FOREST:    return "森野";
            default:        return "紫曜";
        }
    }

    /** 给设置页做预览用的一对颜色（上、下） */
    public static int previewTop(int kind) {
        switch (kind) {
            case DEEP_BLUE: return 0xFF4A86D9;   // 亮蓝
            case VIOLET:    return 0xFF9B6BC8;   // 亮紫
            case MINIMAL:   return 0xFF9EA2B0;   // 中灰
            case FOREST:    return 0xFF4AAA85;   // 亮青绿
            default:        return 0xFF8A6AD9;
        }
    }

    public static int previewBottom(int kind) {
        switch (kind) {
            // 底部压深：提亮之后上下两色太接近，渐变看不出来了。
            // 拉开色差才有明显的过渡。
            case DEEP_BLUE: return 0xFF1E3A66;   // 深蓝
            case VIOLET:    return 0xFF5A2A55;   // 深紫红
            case MINIMAL:   return 0xFF3A3C46;   // 深灰
            case FOREST:    return 0xFF1E4A3A;   // 深墨绿
            default:        return 0xFF3E1F63;
        }
    }

    /** 光晕颜色（带透明度） */
    private static int glowCenter(int kind) {
        switch (kind) {
            // 光晕加强：渐变拉开之后还需要一团亮区，
            // 否则整页只是上亮下暗，没有「光从某处照过来」的感觉
            case DEEP_BLUE: return 0x99FFFFFF;
            case VIOLET:    return 0x99FFFFFF;
            case MINIMAL:   return 0x77FFFFFF;
            case FOREST:    return 0x99FFFFFF;
            default:        return 0xAAFFFFFF;
        }
    }

    /**
     * 光晕位置常量表（相对宽高比例，蒂P10）：旧版每次
     * draw 都 new float[]，常量表零分配。下标=kind，
     * 值与旧 switch 逐一相同，视觉零变化。
     */
    private static final float[][] GLOW_POS = {
            {0.82f, 0.06f}, // PURPLE_BLUE
            {0.85f, 0.08f}, // DEEP_BLUE
            {0.15f, 0.05f}, // VIOLET
            {0.5f, 0f},     // MINIMAL
            {0.8f, 0.15f},  // FOREST
    };

    private static float[] glowPos(int kind) {
        return GLOW_POS[kind >= 0 && kind < GLOW_POS.length ? kind : 0];
    }

    /**
     * 生成一个可以当背景铺的 Drawable。
     *
     * 用自定义 Drawable 而不是静态 GradientDrawable，是因为
     * 光晕要按控件实际尺寸算位置 —— 高度一变就得重画，
     * Drawable 每次 draw 都能拿到当时的 bounds。
     */
    public static Drawable create(final Context c, final int kind) {
        // 1.9.1：默认不铺顶部 42% 黑色 scrim（星稀：顶部深色还在）。
        return create(c, kind, false);
    }

    /**
     * withTopScrim=false 时不铺顶部压暗遮罩（解锁页专用：该页
     * 顶部已有深玻璃头卡，再叠 42% 高的黑带就是一条横贯全屏的黑蒙版，
     * 1.8.8 真机反馈。头卡同步加深到 58/52 保住对比度，见 Ui.UNLOCK_HEAD_*）。
     */
    public static Drawable create(final Context c, final int kind,
                                  final boolean withTopScrim) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private Shader base;
            private Shader glow;
            private Shader scrim;
            /** 上一次画的高度。键盘弹出会改高度，变了就得重算渐变 */
            private int lastH = -1;
            private int lastW = -1;

            @Override
            public void draw(Canvas canvas) {
                android.graphics.Rect b = getBounds();
                int w = b.width();
                int h = b.height();
                if (w <= 0 || h <= 0) return;

                // 高度变了要重做 shader：
                // 否则键盘弹出把可视区压短，渐变还按旧高度算，会出现一道断层
                if (h != lastH || w != lastW) { // P10 缓存键含宽，旋转/分屏光晕不偏
                    base = null;
                    glow = null;
                    scrim = null;
                    lastH = h;
                    lastW = w;
                }

                // 底色：竖直渐变
                if (base == null) {
                    base = new LinearGradient(0, 0, 0, h,
                            previewTop(kind), previewBottom(kind), Shader.TileMode.CLAMP);
                }
                paint.setShader(base);
                paint.setAlpha(255);
                canvas.drawRect(b, paint);

                // 光晕：径向渐变，半径取屏宽的一半左右
                float[] pos = glowPos(kind);
                float cx = w * pos[0];
                float cy = h * pos[1];
                // 半径放大到 0.72：光晕铺得更开，过渡更柔，不会只亮一小块
                float radius = Math.max(w, h) * 0.72f;
                if (glow == null) {
                    glow = new RadialGradient(cx, cy, radius,
                            new int[]{glowCenter(kind), 0x00000000},
                            new float[]{0f, 1f}, Shader.TileMode.CLAMP);
                }
                paint.setShader(glow);
                canvas.drawRect(b, paint);

                // 压暗方案 B（星语第二批，U03）：顶部渐变遮罩，
                // 黑 alpha 0.78（屏顶）→ 0（屏高 42% 处）。光晕
                // 中心正压标题区，无遮罩时白字最差 1.53–1.65:1；
                // 叠遮罩后标题区白字 5.36–6.30:1、次级 90% 字
                // 4.71–5.48:1，五套全过 4.5:1（独立复算口径同
                // 台账 §2）。一处绘制全页生效，不碰配色表；
                // 下半屏与卡片区保留原亮度。玻璃层因此可调回
                // 更透（Ui 顶栏 48%→40%、chip 42%）。
                if (withTopScrim) {
                if (scrim == null) {
                    scrim = new LinearGradient(0, 0, 0, h * 0.42f,
                            0xC7000000, 0x00000000, Shader.TileMode.CLAMP);
                }
                paint.setShader(scrim);
                // 蒂P10：遮罩 42% 以下 alpha 恒 0，只画上
                // 42% 区域，少一层全屏过度绘制，像素不变
                canvas.drawRect(b.left, b.top, b.right,
                        b.top + h * 0.42f, paint);
                paint.setShader(null);
                }
            }

            @Override
            public void setAlpha(int alpha) {
                // 背景不调透明度
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter cf) {
            }

            @Override
            @SuppressWarnings("deprecation")
            public int getOpacity() {
                return android.graphics.PixelFormat.OPAQUE;
            }
        };
    }

    /** 把背景铺到一个 View 上 */
    public static void apply(View v, Context c, int kind) {
        if (v == null) return;
        v.setBackground(create(c, kind));
    }

    public static void apply(View v, Context c, int kind, boolean withTopScrim) {
        if (v == null) return;
        v.setBackground(create(c, kind, withTopScrim));
    }

    /** 当前选中的背景（从偏好读） */
    public static int current(Context c) {
        return com.kemi.vault.Prefs.getWallpaper(c);
    }

    /** 直接把当前背景铺上去 */
    public static void applyCurrent(View v, Context c) {
        apply(v, c, current(c));
    }

    public static void applyCurrent(View v, Context c, boolean withTopScrim) {
        apply(v, c, current(c), withTopScrim);
    }
}
