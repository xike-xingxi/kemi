package com.kemi.vault.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * 透明液态玻璃凹槽双页底栏（1.8.7 C4）。
 *
 * 样式/几何：菜菜 5798895 定稿（底座 56dp、凹槽 r42、
 * fillet r22、选中块 inset 6.5、＋钮 r34 圆心与顶边齐平、
 * 白 22%→10% 染色 + 白 56% 描边、＋钮主色 64% + 双层高光环）。
 * 切换动效：蒂可模板面团形变（拉伸/压扁/过凹口腰部凹陷、
 * 连点从当前帧反向、减动效直接切），时长老大口径 600ms，
 * 曲线 cubic-bezier(0.65,0,0.35,1)，腰高见
 * NavGeometry.WAIST_H_DP（12dp 可调常量）。
 *
 * 切页方案①：Main/Settings 独立 Activity 共用本组件，
 * 点另一页由 Activity 启动/finish（overridePendingTransition
 * 0,0），目标页 syncTo() 时从共享进度播面团动画——列表
 * 不重建、滚动与筛选不丢。共享进度是进程内静态量：
 * 连点反向时目标页从当前帧继续，不跳回起点。
 *
 * 测量（1.8.5 教训）：本组件高度恒为 90dp（＋钮凸出
 * 34 + 底座 56），onMeasure 直接定死，不用 MATCH_PARENT
 * 空填充层参与定高；模糊/染色层只铺满底座矩形绘制。
 * 凹槽是凹形，clipToOutline 做不了（L-1），一律
 * canvas.clipPath(barPath) 自绘；不用 elevation+outline
 * 投影（L-4，凹槽处会出方形硬边），柔影用描边+高光代替。
 */
public final class NotchNavBar extends FrameLayout {

    public interface Listener {
        /** 点了某一页（side 0=密码本 1=设置）；同页点击也回调，Activity 自行忽略 */
        void onSelect(int side);
        /** 点了中间＋钮 */
        void onPlus();
    }

    /** 系统栏 inset 变化回调（Activity 同步列表底留白，C5） */
    public interface InsetListener {
        void onInsetBottomDp(float insetBottomDp);
    }

    private static final String[] NAMES = {"密码本", "设置"};

    private final BarCanvasView canvasView;
    private final View[] tabViews = new View[2];
    private final PlusView plusView;
    private Listener listener;
    private InsetListener insetListener;
    private int currentSide = 0;
    /**
     * 本实例绘制用的进度镜像，权威值在 NavAnimState 的
     * 跨 Activity 共享进度里（复核 B1：两份进度各读各的
     * 会让回程动画永不触发）。新实例从共享当前帧起画，
     * 重建/切页不闪回端点。
     */
    private float progress = NavAnimState.progress();
    private int pressedSide = -1;
    private ValueAnimator animator;
    /** 本实例当前动画在 NavAnimState 里的代次 token，0=无 */
    private int animToken = 0;
    private float density;

    public NotchNavBar(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        setClipChildren(false);
        setClipToPadding(false);

        // 第一层：背后模糊切片（API 31+ RenderEffect 18dp，
        // 复用 GlassBackdropView 的壁纸切片思路；切片按窗口
        // 坐标对齐，底栏窄 36dp 的偏移由 getLocationInWindow
        // 吸收，见 L-3）。API<31 无模糊层，染色参数不变。
        BackdropView backdrop = new BackdropView(c);
        addView(backdrop, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 第二层：染色/选中面团/描边/图标文字自绘
        canvasView = new BarCanvasView(c);
        addView(canvasView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 第三层：左右 tab 热区（以凹口为界，不与＋钮抢点击；
        // 高 56dp ≥48dp，宽半区）
        for (int side = 0; side < 2; side++) {
            View tab = new View(c);
            final int s = side;
            tab.setOnClickListener(v -> {
                if (listener != null) listener.onSelect(s);
            });
            // 按压反馈：画布在该页可读区中心叠一层白晕
            // （图标文字在画布层，缩放热区本身看不见）
            tab.setOnTouchListener((v, e) -> {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        pressedSide = s;
                        canvasView.invalidate();
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        pressedSide = -1;
                        canvasView.invalidate();
                        break;
                    default:
                        break;
                }
                return false;
            });
            tabViews[side] = tab;
            addView(tab, new LayoutParams(0, 0));
        }

        // 第四层：＋圆钮独立 View 叠在底座之上（C4-6）
        plusView = new PlusView(c);
        plusView.setOnClickListener(v -> {
            if (listener != null) listener.onPlus();
        });
        Ui.pressable(plusView);
        Ui.asButton(plusView, "新建条目");
        addView(plusView, new LayoutParams(0, 0));

        updateTabDescriptions();
        installInsets();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setInsetListener(InsetListener l) {
        insetListener = l;
    }

    public int getCurrentSide() {
        return currentSide;
    }

    /**
     * 当前形变进度：读跨 Activity 共享进度，不读实例镜像
     * （复核 B1——动画跑在目标页实例上，本实例镜像可能
     * 还停在旧端点，拿它判回程会恒判「已到位」）。
     */
    public float getProgress() {
        return NavAnimState.progress();
    }

    /** 共享进度是否还没到目标页（Activity 判淡入/同步用） */
    public boolean needsSyncTo(int side) {
        return NavAnimState.needsSync(side);
    }

    /**
     * 把底栏同步到目标页：共享进度与目标不一致时播 600ms
     * 面团动画（从当前帧出发，连点反向不跳）；减动效
     * （Motion.OFF）直接落位，FADE_ONLY 直接落位（页面
     * 淡入由 Activity 按 REDUCED_FADE_MS 做）。
     * 已到位只清理落位不播；已在往同一目标播不重启。
     */
    public void syncTo(int side) {
        currentSide = side;
        updateTabDescriptions();
        if (NavAnimState.atTarget(side)) {
            cancelAnimator();
            NavAnimState.snapTo(side);
            renderProgress(NavAnimState.progress());
            return;
        }
        int mode = Motion.mode(getContext());
        if (mode != Motion.FULL) {
            cancelAnimator();
            NavAnimState.snapTo(side);
            renderProgress(NavAnimState.progress());
            return;
        }
        if (animator != null && NavAnimState.isActive(animToken)
                && NavAnimState.activeTarget()
                        == NavAnimState.targetOf(side)) {
            return; // 已在往同一目标播（如 onResume 重复 sync）
        }
        animateProgress(side);
        announceForAccessibility(NAMES[side] + "，已选中");
    }

    private void animateProgress(int side) {
        cancelAnimator();
        float from = NavAnimState.progress();
        float to = NavAnimState.targetOf(side);
        // token 捕获进回调：被取消/取代后迟到的帧与 end
        // 回调凭 token 被状态机拒绝，不写共享进度（B2）
        final int token = NavAnimState.beginAnimation(side);
        animToken = token;
        renderProgress(from);
        animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(NavGeometry.reverseDurationMs(from, to));
        animator.setInterpolator(t -> NavGeometry.ease(t));
        animator.addUpdateListener(a -> {
            if (NavAnimState.applyFrame(token,
                    (Float) a.getAnimatedValue())) {
                renderProgress(NavAnimState.progress());
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                // cancel() 也会回调这里：先认实例引用，再认
                // token——取消路径两道守卫都过不去，共享进度
                // 保留当前帧，不跳终点（复核 B2）
                if (a != animator) return;
                animator = null;
                if (animToken == token) animToken = 0;
                if (NavAnimState.applyEnd(token)) {
                    renderProgress(NavAnimState.progress());
                }
            }
        });
        animator.start();
    }

    /** 只更新本实例绘制镜像并重绘，不写共享进度 */
    private void renderProgress(float p) {
        progress = p;
        canvasView.invalidate();
    }

    private void cancelAnimator() {
        // 先置空引用、作废 token 再 cancel：cancel 同步回调
        // onAnimationEnd 时守卫已生效，当前帧不被跳终点
        ValueAnimator old = animator;
        animator = null;
        int token = animToken;
        animToken = 0;
        NavAnimState.cancel(token);
        if (old != null) old.cancel();
    }

    @Override
    protected void onDetachedFromWindow() {
        // 共享进度保留当前帧：切页/连点反向从这里继续
        cancelAnimator();
        super.onDetachedFromWindow();
    }

    private void updateTabDescriptions() {
        for (int side = 0; side < 2; side++) {
            boolean sel = side == currentSide;
            Ui.asButton(tabViews[side],
                    NAMES[side] + (sel ? "，已选中" : ""));
            final boolean selected = sel;
            tabViews[side].setSelected(selected);
            tabViews[side].setAccessibilityDelegate(
                    new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(
                        View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName("android.widget.Button");
                    info.setSelected(selected);
                    info.setCheckable(true);
                    info.setChecked(selected);
                }
            });
        }
    }

    /**
     * 测量写死：宽取父级给的（屏宽-36dp 边距由 LayoutParams
     * margin 承担），高恒 90dp（34 凸出 + 56 底座）。
     * 不接受 MATCH_PARENT 高度把栏撑满一屏（1.8.4 教训）。
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (MeasureSpec.getMode(widthMeasureSpec)
                == MeasureSpec.UNSPECIFIED || w <= 0) {
            w = Ui.dp(getContext(), 354);
        }
        int h = Ui.dp(getContext(), NavGeometry.R_BTN + NavGeometry.NAV_H);
        setMeasuredDimension(w, h);
        int barH = Ui.dp(getContext(), NavGeometry.NAV_H);
        int top = Ui.dp(getContext(), NavGeometry.R_BTN);
        int cx = w / 2;
        int btnR = Ui.dp(getContext(), NavGeometry.R_BTN);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child == tabViews[0]) {
                child.measure(
                        MeasureSpec.makeMeasureSpec(cx - btnR,
                                MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(barH,
                                MeasureSpec.EXACTLY));
            } else if (child == tabViews[1]) {
                child.measure(
                        MeasureSpec.makeMeasureSpec(w - cx - btnR,
                                MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(barH,
                                MeasureSpec.EXACTLY));
            } else if (child == plusView) {
                child.measure(
                        MeasureSpec.makeMeasureSpec(btnR * 2,
                                MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(btnR * 2,
                                MeasureSpec.EXACTLY));
            } else {
                child.measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(top + barH,
                                MeasureSpec.EXACTLY));
            }
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int top = Ui.dp(getContext(), NavGeometry.R_BTN);
        int barH = Ui.dp(getContext(), NavGeometry.NAV_H);
        int cx = w / 2;
        int btnR = Ui.dp(getContext(), NavGeometry.R_BTN);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child == tabViews[0]) {
                child.layout(0, top, cx - btnR, top + barH);
            } else if (child == tabViews[1]) {
                child.layout(cx + btnR, top, w, top + barH);
            } else if (child == plusView) {
                child.layout(cx - btnR, 0, cx + btnR, btnR * 2);
            } else {
                child.layout(0, 0, w, top + barH);
            }
        }
    }

    /**
     * 自己吃系统栏 inset（C4-9）：只调自己的底边距
     * max(24dp, inset+8dp)，不给自绘 View 加 padding
     * （L-5，padding 会让 clipPath 与内容错位）。
     */
    private void installInsets() {
        setOnApplyWindowInsetsListener((v, insets) -> {
            int navBar = 0;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars());
                if (bars != null) navBar = bars.bottom;
            } else {
                try {
                    navBar = insets.getSystemWindowInsetBottom();
                } catch (Exception ignored) {
                }
            }
            float insetDp = navBar / density;
            ViewGroup.LayoutParams lp = getLayoutParams();
            if (lp instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) lp;
                int want = Ui.dp(getContext(),
                        NavGeometry.bottomMarginDp(insetDp));
                if (flp.bottomMargin != want) {
                    flp.bottomMargin = want;
                    setLayoutParams(flp);
                }
            }
            if (insetListener != null) {
                insetListener.onInsetBottomDp(insetDp);
            }
            return insets;
        });
    }

    /** 往父 FrameLayout 里放底栏的标准姿势（左右 18、底 24 起） */
    public static FrameLayout.LayoutParams layoutParams(Context c) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(Ui.dp(c, NavGeometry.NAV_MARGIN_H), 0,
                Ui.dp(c, NavGeometry.NAV_MARGIN_H),
                Ui.dp(c, NavGeometry.NAV_BOTTOM_MIN));
        return lp;
    }

    // ---- 底座 Path（菜菜 5798895 几何，dp→px 在调用方缩放）----

    /**
     * 底座外轮廓 Path。坐标系：原点在底座左上，单位 px，
     * scale = px/dp。顺时针：顶边→左 fillet→凹槽弧
     * （sweep -139.8°，5798895 修正）→右 fillet→右端半圆
     * →底边→左端半圆。forceMoveTo=false 保证弧段相连。
     */
    static Path buildBarPath(float wDp, float scale) {
        float w = wDp * scale;
        float h = NavGeometry.NAV_H * scale;
        float cx = w / 2f;
        float rEnd = NavGeometry.R_END * scale;
        float dx = (float) NavGeometry.filletDx() * scale;
        Path path = new Path();
        path.moveTo(rEnd, 0);
        path.lineTo(cx - dx, 0);
        // 左 fillet：圆心 (cx-dx,22) r22，-90° 起扫 +69.9° 到左切点
        path.arcTo(oval(cx - dx, 22f * scale,
                NavGeometry.R_FILLET * scale), -90f, 69.9f, false);
        // 凹槽：圆心 (cx,0) r42，159.9° 扫 -139.8° 过槽底到右切点
        path.arcTo(oval(cx, 0, NavGeometry.R_CRADLE * scale),
                159.9f, -139.8f, false);
        // 右 fillet：200.1° 扫 +69.9° 回顶边
        path.arcTo(oval(cx + dx, 22f * scale,
                NavGeometry.R_FILLET * scale), 200.1f, 69.9f, false);
        path.lineTo(w - rEnd, 0);
        path.arcTo(oval(w - rEnd, h / 2f, rEnd), -90f, 180f, false);
        path.lineTo(rEnd, h);
        path.arcTo(oval(rEnd, h / 2f, rEnd), 90f, 180f, false);
        path.close();
        return path;
    }

    /**
     * 静止选中块 Path（C4-4，1.9.4 收圆）：inset 6.5
     * 四边等距，左侧起点 (rEnd,6.5)→顶边→fillet r15.5
     * →凹槽弧 r48.5 只扫 -34.7° 到 (X_STOP,39.6)→
     * cubicTo 收底→底边→左端半圆 r21.5。旧 quadTo
     * （控制点先小凸 1.5 再收 8）在弧端切线（下右
     * 35°）与控制点方向（近竖直）之间折出约 55° 尖角，
     * 底座描边被删后衬成对话气泡式尖角尾巴（真机
     * 1.9.3）；新 cubic 首控制点沿弧端切线走 8dp、
     * 末控制点与底边同高，静止态是圆润鼻端（最右
     * 约 X_STOP+1.8），且全程距凹槽圆心 ≥48.5，
     * 凹口间隙不小于 inset。右侧关于 cx 镜像。
     */
    static Path buildSelectedPath(float wDp, float scale, int side) {
        float w = wDp * scale;
        float h = NavGeometry.NAV_H * scale;
        float cx = w / 2f;
        float rEnd = NavGeometry.R_END * scale;
        float inset = NavGeometry.INSET * scale;
        float dx = (float) NavGeometry.filletDx() * scale;
        float xStop = NavGeometry.xStop(wDp) * scale;
        float yb = h - inset;
        Path path = new Path();
        path.moveTo(rEnd, inset);
        path.lineTo(cx - dx, inset);
        path.arcTo(oval(cx - dx, 22f * scale,
                NavGeometry.selectedFilletR() * scale), -90f, 69.9f, false);
        path.arcTo(oval(cx, 0, NavGeometry.selectedCradleR() * scale),
                159.9f, -34.7f, false);
        // 收底收圆（1.9.4）：弧端 (xStop,39.6) 切线方向
        // (sin125.2°, -cos125.2°)=(0.82,0.58)，首控制点
        // 沿切线 8dp 保切线连续不折角；末控制点与底边
        // 同高，终点收 14dp，底边切线水平。鼻端最右约
        // xStop+1.8dp 且圆润，无尖角尾巴。
        path.cubicTo(xStop + 6.5f * scale, 44.2f * scale,
                xStop - 6f * scale, yb, xStop - 14f * scale, yb);
        path.lineTo(rEnd, yb);
        path.arcTo(oval(rEnd, h / 2f, rEnd - inset), 90f, 180f, false);
        path.close();
        if (side == 1) {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(-1f, 1f, cx, 0);
            path.transform(m);
        }
        return path;
    }

    /**
     * 动效中间帧选中块 Path：沿 NavGeometry 上下边界采样
     * 72 点，quadTo 平滑连接（面团形变，蒂可模板）。
     * 静止两端不用这个，走 buildSelectedPath 的定稿弧段。
     */
    static Path buildFlowPath(float wDp, float scale, float p) {
        float[] lr = NavGeometry.flowInterval(wDp, p);
        int n = 72;
        float[] xs = new float[n + 1];
        float[] tops = new float[n + 1];
        float[] bots = new float[n + 1];
        for (int i = 0; i <= n; i++) {
            float x = lr[0] + (lr[1] - lr[0]) * i / n;
            xs[i] = x * scale;
            tops[i] = NavGeometry.topYAt(x, wDp, p) * scale;
            bots[i] = NavGeometry.bottomYAt(x, wDp, p) * scale;
        }
        Path path = new Path();
        path.moveTo(xs[0], tops[0]);
        for (int i = 1; i < n; i++) {
            float mx = (xs[i] + xs[i + 1]) / 2f;
            float my = (tops[i] + tops[i + 1]) / 2f;
            path.quadTo(xs[i], tops[i], mx, my);
        }
        path.lineTo(xs[n], tops[n]);
        path.lineTo(xs[n], bots[n]);
        for (int i = n - 1; i > 0; i--) {
            float mx = (xs[i] + xs[i - 1]) / 2f;
            float my = (bots[i] + bots[i - 1]) / 2f;
            path.quadTo(xs[i], bots[i], mx, my);
        }
        path.lineTo(xs[0], bots[0]);
        path.close();
        return path;
    }

    private static RectF oval(float cx, float cy, float r) {
        return new RectF(cx - r, cy - r, cx + r, cy + r);
    }

    // ---- 背后模糊切片层 ----

    private final class BackdropView extends View {
        BackdropView(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                try {
                    float r = Ui.dp(c, 18);
                    setRenderEffect(android.graphics.RenderEffect
                            .createBlurEffect(r, r,
                                    android.graphics.Shader.TileMode.CLAMP));
                } catch (Exception ignored) {
                    // 模糊建不起来退回未模糊切片，染色参数不变
                }
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            View root = getRootView();
            if (root == null || root.getWidth() <= 0) return;
            float wDp = getWidth() / density;
            int top = Ui.dp(getContext(), NavGeometry.R_BTN);
            int save = canvas.save();
            canvas.translate(0, top);
            canvas.clipPath(buildBarPath(wDp, density));
            int[] loc = new int[2];
            getLocationInWindow(loc);
            android.graphics.drawable.Drawable wp = Wallpaper.create(
                    getContext(), Wallpaper.current(getContext()));
            wp.setBounds(0, 0, root.getWidth(), root.getHeight());
            canvas.translate(-loc[0], -loc[1] - top);
            wp.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    // ---- 染色/面团/描边/图标文字层 ----

    private final class BarCanvasView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint textPaint =
                new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);

        BarCanvasView(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context c = getContext();
            float wDp = getWidth() / density;
            if (wDp <= 0) return;
            int top = Ui.dp(c, NavGeometry.R_BTN);
            float barH = NavGeometry.NAV_H * density;
            Path barPath = buildBarPath(wDp, density);

            int save = canvas.save();
            canvas.translate(0, top);
            canvas.clipPath(barPath);

            // 1.9.1 去掉整条底座白色渐变填充（条形遮片感），
            // 只删白雾 fill；底座描边 1.9.4 恢复（见下）。
            paint.setStyle(Paint.Style.FILL);

            // 选中面团：静止用定稿弧段，中间帧用采样形变。
            // 填充主色玻璃渐变（五套壁纸合成白字对比度
            // 约 5.0–6.3:1，蒂可模板同款；定稿图浅紫配白字
            // 实测 3.6–3.95:1，过不了 4.5:1 硬规矩，
            // 形状/几何仍菜菜版）。
            Path selPath;
            if (progress <= 0.001f) {
                selPath = buildSelectedPath(wDp, density, 0);
            } else if (progress >= 0.999f) {
                selPath = buildSelectedPath(wDp, density, 1);
            } else {
                selPath = buildFlowPath(wDp, density, progress);
            }
            int gradTop = (Ui.accentGradTop(c) & 0x00FFFFFF) | 0xE6000000;
            int gradBottom = (Ui.accentGradBottom(c) & 0x00FFFFFF) | 0xE6000000;
            paint.setShader(new LinearGradient(0, 0, 0, barH,
                    gradTop, gradBottom, Shader.TileMode.CLAMP));
            canvas.drawPath(selPath, paint);
            paint.setShader(null);
            // 选中块描边白 35% 1dp + 顶部高光
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(0x59FFFFFF);
            canvas.drawPath(selPath, paint);

            canvas.restoreToCount(save);

            // 1.9.4 恢复底座白描边（白 56% 1dp 沿凹槽
            // barPath，取回蒂可支 1.9.2/菜菜裁定画法）：
            // 描边是凹槽胶囊轮廓本体不是遮片，1.9.1 去
            // 白雾时连描边一起删过头，真机底栏无轮廓、
            // ＋钮与未选中图标裸在背景上。描边画在裁剪
            // 外，整圈均匀（含凹口托钮段）。
            int save2 = canvas.save();
            canvas.translate(0, top);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(0x8FFFFFFF);
            canvas.drawPath(barPath, paint);
            canvas.restoreToCount(save2);

            if (pressedSide >= 0) {
                float pcx = NavGeometry.readableCenter(wDp, pressedSide)
                        * density;
                float pcy = top + NavGeometry.NAV_H * density / 2f;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x26FFFFFF);
                canvas.drawCircle(pcx, pcy, 24f * density, paint);
            }
            drawTabs(canvas, wDp, top);
        }

        private void drawTabs(Canvas canvas, float wDp, int top) {
            Context c = getContext();
            float cy = top + NavGeometry.NAV_H * density / 2f;
            for (int side = 0; side < 2; side++) {
                float selectedness = side == 0 ? 1f - progress : progress;
                float centerX = NavGeometry.readableCenter(wDp, side) * density;
                float iconSize = (22f - 2f * selectedness) * density;
                // 标签透明度：选中全显，中段两边都收起只剩图标
                float labelAlpha = clamp01((selectedness - 0.5f) * 2f);
                float fontScale = c.getResources().getConfiguration()
                        .fontScale;
                textPaint.setTextSize(Ui.T_BUTTON * density * fontScale);
                String label = NAMES[side];
                float labelW = textPaint.measureText(label);
                // 大字体不撑高、不溢出可读区：超宽单行省略
                float maxLabelW = NavGeometry.xStop(wDp) * density
                        - iconSize - 18f * density;
                if (labelW > maxLabelW && maxLabelW > 0) {
                    label = android.text.TextUtils.ellipsize(label,
                            textPaint, maxLabelW,
                            android.text.TextUtils.TruncateAt.END).toString();
                    labelW = textPaint.measureText(label);
                }
                float gap = 6f * density;
                float groupW = iconSize + (labelW + gap) * labelAlpha;
                float iconCx = centerX - groupW / 2f + iconSize / 2f;
                int iconAlpha = (int) (255 * (0.80f + 0.20f * selectedness)); // 1.9.4 未选中 68%→80%（同 1.9.2）
                drawIcon(canvas, side, iconCx, cy, iconSize, iconAlpha);
                if (labelAlpha > 0.01f) {
                    textPaint.setAlpha((int) (255 * labelAlpha));
                    textPaint.setShadowLayer(density, 0, density,
                            0x40000000);
                    Paint.FontMetrics fm = textPaint.getFontMetrics();
                    float baseline = cy - (fm.ascent + fm.descent) / 2f;
                    canvas.drawText(label,
                            iconCx + iconSize / 2f + gap, baseline,
                            textPaint);
                    textPaint.setShadowLayer(0, 0, 0, 0);
                    textPaint.setAlpha(255);
                }
            }
        }

        /** 图标自绘：左钥匙（密码本）、右齿轮（设置），描边圆头 */
        private void drawIcon(Canvas canvas, int side, float cx, float cy,
                              float size, int alpha) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(1.8f * density);
            paint.setColor((alpha << 24) | 0x00FFFFFF);
            float r = size / 2f;
            if (side == 0) {
                // 钥匙：圆环 + 横杆 + 两齿
                canvas.drawCircle(cx - r * 0.45f, cy, r * 0.52f, paint);
                canvas.drawLine(cx + r * 0.05f, cy, cx + r * 0.95f, cy, paint);
                canvas.drawLine(cx + r * 0.62f, cy, cx + r * 0.62f,
                        cy + r * 0.42f, paint);
                canvas.drawLine(cx + r * 0.95f, cy, cx + r * 0.95f,
                        cy + r * 0.55f, paint);
            } else {
                // 齿轮：外圈 + 内圆 + 八齿（辐条穿外圈读作齿）
                canvas.drawCircle(cx, cy, r * 0.72f, paint);
                canvas.drawCircle(cx, cy, r * 0.34f, paint);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float x0 = cx + (float) Math.cos(a) * r * 0.62f;
                    float y0 = cy + (float) Math.sin(a) * r * 0.62f;
                    float x1 = cx + (float) Math.cos(a) * r * 0.95f;
                    float y1 = cy + (float) Math.sin(a) * r * 0.95f;
                    canvas.drawLine(x0, y0, x1, y1, paint);
                }
            }
        }

        private float clamp01(float v) {
            return v < 0f ? 0f : v > 1f ? 1f : v;
        }
    }

    // ---- ＋圆钮（C4-6：主色 64% + 双层高光环 + 顶部弧高光）----

    private final class PlusView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        PlusView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context c = getContext();
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = NavGeometry.R_BTN * density;
            // 主色 64% 半透液态玻璃渐变
            int top = (Ui.accentGradTop(c) & 0x00FFFFFF) | 0xA3000000;
            int bottom = (Ui.accentGradBottom(c) & 0x00FFFFFF) | 0xA3000000;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, cy - r, 0, cy + r,
                    top, bottom, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setShader(null);
            // 内衬白 10%
            paint.setColor(0x1AFFFFFF);
            canvas.drawCircle(cx, cy, r - density, paint);
            // 双层白高光环：外环白 70%、内环白 24%，各 1dp
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(0xB3FFFFFF);
            canvas.drawCircle(cx, cy, r - density / 2f, paint);
            paint.setColor(0x3DFFFFFF);
            canvas.drawCircle(cx, cy, r - 3f * density, paint);
            // 顶部一段白 55% 弧形高光
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(2f * density);
            paint.setColor(0x8CFFFFFF);
            RectF arc = new RectF(cx - r + 4f * density, cy - r + 4f * density,
                    cx + r - 4f * density, cy + r - 4f * density);
            canvas.drawArc(arc, 200f, 140f, false, paint);
            // ＋：白、笔画 2.4dp、臂长 10dp
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeWidth(2.4f * density);
            float arm = 10f * density;
            canvas.drawLine(cx - arm, cy, cx + arm, cy, paint);
            canvas.drawLine(cx, cy - arm, cx, cy + arm, paint);
        }
    }
}
