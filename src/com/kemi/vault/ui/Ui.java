package com.kemi.vault.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.Paint;
import android.graphics.PathMeasure;
import android.graphics.Path;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.View.MeasureSpec;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 界面小工具。
 *
 * 因为这台机器上没法用 Compose / Material 那些库（没 Gradle），
 * 所以配色、圆角、间距全靠这里手写，保证观感统一。
 */
public final class Ui {

    // ---- 配色 ----
    //
    // 整体是「彩色背景 + 浅色磨砂气泡」的路线（跟 QQ 聊天气泡一个观感）：
    // 气泡是半透明白，底下的渐变透上来，所以每换一个背景色气泡都跟着变。
    // 文字跟着翻成深色 —— 浅底配深字才看得清，这是这套方案的根。

    public static final int BG = 0xFF101014;          // 兜底底色
    public static final int SURFACE = 0xFF26262F;      // 卡片（深色兜底，气泡走 glass）
    public static final int SURFACE_2 = 0xFF32323D;    // 输入框（深色兜底）

    public static final int ACCENT = 0xFF2E2273;       // 主色（紫）
    public static final int TEXT = 0xFF0D0D14;         // 主文字（近黑，气泡通透后需要更实）
    public static final int TEXT_DIM = 0xFF2E2E40;     // 次要文字（深灰，只用于气泡内）
    // 直接压在渐变背景上的文字必须用白色。
    // 气泡是浅色、气泡外是彩色深底，两套底色同时存在，
    // 一套文字色不可能两边都兼顾 —— 所以分成 OnBg / 气泡内 两套。
    public static final int TEXT_ON_BG = 0xFFFFFFFF;   // 背景上的文字（白）
    public static final int TEXT_ON_BG_DIM = 0xE6FFFFFF; // 背景上的次要文字（白 90%）
    public static final int LINK = 0xFF1A3D7A;          // 网址 / 链接（深蓝，气泡内用）
    public static final int DANGER = 0xFF6B0C0C;       // 危险红
    public static final int OK = 0xFF06301E;           // 通过绿
    public static final int WARN = 0xFF472300;         // 警告黄（气泡内）
    // 背景上的亮色版强度/错误色（U02：深色版压渐变下半截看不见）
    public static final int DANGER_ON_BG = 0xFFFFB3B3;
    public static final int WARN_ON_BG = 0xFFFFD28A;
    public static final int OK_ON_BG = 0xFF9FE8C0;
    public static final int INFO_ON_BG = 0xFFA8D8FF;
    // hint 加深一档（星语 V4）：旧 #4A4A5E 压新浅玻璃卡最差 3.92:1，
    // #3A3A52 五套最差 5.00:1
    public static final int HINT = 0xFF3A3A52;
    public static final int DIVIDER = 0x1F000000;      // 卡内分隔线 12% 黑（U07）

    // ---- 液态玻璃（星语 §5.4 保守版，压暗 B 落地后调回更透）----
    //
    // 1.8.0 无压暗底时顶栏提到 66%→60% 扛对比度；第二批压暗 B
    // （Wallpaper 顶部遮罩 0.78→0 @42% 屏高）落地后调回星语
    // 原参数：顶栏 48%→40%、chip 未选 42%、次按钮 48%→42%。
    // 独立复算（压暗底、含顶部高光、未模糊最亮点保守扫描，
    // REVIEW-183-B 逐点复算）：顶栏白字 11.06–11.66:1、
    // 次级 90% 字 9.31–9.79:1；chip 42% 全屏 5.62–6.89:1；
    // 次按钮 48%→42% 全屏 5.08–5.96:1；底栏 52%→46% 白字
    // 10.25–11.68:1；浅卡深字 8.77–9.59:1、次级
    // 6.02–6.58:1。五套全过 4.5:1。
    // 星V2/V5 销账（1.8.4）：压暗遮罩只到屏高 42%，滚动区
    // 气泡外裸白字滚到屏中曾只有 2.23–3.33:1。字段名/
    // 提示小字/强度文案等一律进 LABEL_GLASS 深玻璃衬底
    // （label()/onBgBackdrop()），不再裸压壁纸；深字只进
    // 浅玻璃卡。衬底 58% 全屏复算：白字 8.16–9.47:1、
    // 次级 90% 6.99–8.05:1、亮色强度字最差（危险粉）
    // 4.80:1，五套全过。
    public static final int GLASS_DARK = 0xFF120E22;   // 深玻璃基色（深紫黑）
    public static final int TOP_GLASS_TOP = 0x7A120E22;    // 顶栏 48%
    public static final int TOP_GLASS_BOTTOM = 0x66120E22; // 顶栏 40%
    public static final int BAR_GLASS_TOP = 0x85120E22;    // 底栏 52%
    public static final int BAR_GLASS_BOTTOM = 0x75120E22; // 底栏 46%
    public static final int CHIP_GLASS = 0x6B120E22;       // chip 未选 42%
    public static final int LABEL_GLASS = 0x94120E22;      // 字段名/提示衬底 58%（星V2/V5）
    /** 解锁页头卡 58/52（1.9.0，菜菜裁定：该页去 scrim 后要靠这档保住副标题对比度） */
    public static final int UNLOCK_HEAD_TOP = 0x94120E22;
    public static final int UNLOCK_HEAD_BOTTOM = 0x85120E22;
    /** 解锁页输入行 64/58（1.9.0，比头卡再深一档，读作凹进去的输入口） */
    public static final int UNLOCK_INPUT_TOP = 0xA3120E22;
    public static final int UNLOCK_INPUT_BOTTOM = 0x94120E22;
    public static final int BTN_GLASS_TOP = 0x7A120E22;    // 次按钮 48%
    public static final int BTN_GLASS_BOTTOM = 0x6B120E22; // 次按钮 42%
    public static final int UNDO_GLASS_TOP = 0xCC120E22;   // 撤销条 80%（压浅卡也要过）
    public static final int UNDO_GLASS_BOTTOM = 0xC2120E22;// 撤销条 76%
    public static final int GLASS_LINE_DARK = 0x59FFFFFF;  // 深玻璃描边（白 35%）
    public static final int BUBBLE_TOP = 0xB8FFFFFF;   // 浅玻璃卡顶部（72% 白）
    public static final int BUBBLE_BOTTOM = 0x9EFFFFFF;// 浅玻璃卡底部（62% 白）
    public static final int BUBBLE_LINE = 0x66FFFFFF;  // 描边（40% 白）
    public static final int SLOT_TOP = 0xB8FFFFFF;     // 输入框顶部（72% 白）
    public static final int SLOT_BOTTOM = 0x9EFFFFFF;  // 输入框底部（62% 白）

    // 圆角 token（星V7 收敛，1.8.4 全仓字面量收完）：值不变
    // 只换引用。字号阶梯大改不做（星M4 待议，逐页迁移口径）。
    // R_DIALOG 与 res/drawable/dialog_bg.xml 的 28dp 必须同步
    // （xml 引不了 Java 常量，改一处改两处）。
    public static final float R_CARD = 16f;   // 1.9.7 老大：26 太大看着怪，收小两档（直径 52>行高 48）
    /** 条目行圆角（1.8.7 C3-2；1.9.7 随大卡收小 18→12） */
    public static final float R_ROW = 12f;
    public static final float R_BAR = 30f;
    public static final float R_DIALOG = 28f;
    public static final float R_UNDO = 20f;
    public static final float R_BTN = 16f;
    public static final float R_INPUT = 12f;
    public static final float R_BADGE = 10f;
    public static final float R_CHIP = 9f;
    public static final float R_SMALL = 8f;
    public static final float R_TAG = 7f;
    public static final float R_MICRO = 2f;
    public static final float R_PILL = 999f;

    // ---- 字阶 token（星M4，1.8.9 全仓迁移）----
    // 值与 1.8.8 现行字号逐一相同，只收口引用不改观感；
    // 以后调字阶改这里一处。各页禁止再写字号字面量
    // （徽章字随字数缩放的 T_BADGE_MIN 除外同属 token）。
    public static final float T_CAPTION = 11f;      // 计数/脚注
    public static final float T_LABEL = 12f;        // 字段名/提示
    public static final float T_BODY_S = 13f;       // 次级正文/chip
    public static final float T_BODY = 14f;         // 正文/行值
    public static final float T_BUTTON = 15f;       // 按钮/输入框/顶栏操作
    public static final float T_ROW_TITLE = 16f;    // 列表行标题
    public static final float T_PAGE_TITLE = 17f;   // 顶栏标题/生成结果
    public static final float T_ICON = 18f;         // 图标字形档（遗留）
    public static final float T_APP_TITLE = 20f;    // 主页/二维码标题
    public static final float T_STAT = 22f;         // 体检统计数字
    public static final float T_DETAIL_TITLE = 26f; // 详情大标题
    public static final float T_DISPLAY = 30f;      // 解锁页品牌字
    public static final float T_TOTP = 32f;         // 动态验证码大字
    public static final float T_BADGE_MIN = 10f;    // 多字徽章下限

    // ---- 间距 token（星M4，1.8.9）----
    // 4dp 网格 + 既有页面边距 18/卡内边距 14 两个具名值
    // （改成 16/20 会动全部页面留白口径，本批不改数值）。
    public static final float SPACE_XS = 4f;
    public static final float SPACE_S = 8f;
    public static final float SPACE_M = 12f;
    public static final float SPACE_L = 16f;
    public static final float SPACE_XL = 20f;
    public static final float SPACE_XXL = 24f;
    public static final float PAGE_PAD = 18f;
    public static final float CARD_PAD = 14f;
    public static final float TOUCH_MIN = 48f;

    // ---- 紧凑口径 token（1.9.6 设置页定版，1.9.8 编辑/详情统一引用）----
    // 分区名与卡片上下距 1dp（≈3px @density 3.0，老大「留 3px」）；
    // 大卡上下内边距 2+2；小项圆点直径 10；开关视觉 48×27（原 64×36
    // 缩小四分之一，触控仍 64×48）。新页面只引 token，不另起数值。
    public static final float COMPACT_SECTION_GAP = 1f;
    public static final float COMPACT_CARD_PAD_V = 2f;
    public static final float COMPACT_DOT = 10f;
    public static final float COMPACT_SWITCH_W = 48f;
    public static final float COMPACT_SWITCH_H = 27f;

    private Ui() {
    }

    // ---- 强调色随背景套系（星V6，第二批）----
    // 每套一个深色强调（浅卡上文字/焦点环）+ 主按钮渐变
    // 两端（白字压渐变）。独立复算（REVIEW-183-B）：主按钮
    // 白字含高光 5.27–6.64:1；强调色压浅卡 5.84–6.61:1，
    // 五套全过
    // 4.5:1。ACCENT 常量保留作紫曜默认/无 Context 兜底。
    public static int accent(Context c) {
        switch (Wallpaper.current(c)) {
            case Wallpaper.DEEP_BLUE: return 0xFF14365E;
            case Wallpaper.VIOLET:    return 0xFF4A1E52;
            case Wallpaper.MINIMAL:   return 0xFF2B2E38;
            case Wallpaper.FOREST:    return 0xFF0F3D2E;
            default:                  return ACCENT;
        }
    }

    /** 主按钮渐变顶端（随套系） */
    public static int accentGradTop(Context c) {
        switch (Wallpaper.current(c)) {
            case Wallpaper.DEEP_BLUE: return 0xFF2F6FB4;
            case Wallpaper.VIOLET:    return 0xFF8A4FA3;
            case Wallpaper.MINIMAL:   return 0xFF5A5E6E;
            case Wallpaper.FOREST:    return 0xFF2E7D5B;
            default:                  return 0xFF6553D6;
        }
    }

    /** 主按钮渐变底端（随套系） */
    public static int accentGradBottom(Context c) {
        switch (Wallpaper.current(c)) {
            case Wallpaper.DEEP_BLUE: return 0xFF1E4E86;
            case Wallpaper.VIOLET:    return 0xFF653275;
            case Wallpaper.MINIMAL:   return 0xFF3F434F;
            case Wallpaper.FOREST:    return 0xFF1E5C42;
            default:                  return 0xFF4A3BA8;
        }
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    /**
     * v3 分类随库：显示分类前对齐定义（B-1）。
     * 只有分类门控开着（打开老库且未覆盖替换/未首次落盘）
     * 才把 SP 定义灌入；门控关时以库内定义为准、SP 只是
     * 缓存——SP 里多出的 id 是已删/残留，不许灌回库内
     * 复活，SP 旧名也不许盖库内新名（B-3R 双标志）。
     * 分类增删改走 Vault API + syncFromVault，不走这里。
     */
    public static void ensureCategoriesInVault(Context c,
                                               com.kemi.vault.data.Vault vault) {
        com.kemi.vault.data.FieldStore.reconcileCategories(c, vault);
    }

    /** 置顶小标（单条）：深紫字压浅紫底，对比度达标 */
    public static TextView pinBadge(Context c) {
        return pinBadge(c, false);
    }

    /**
     * 置顶小标。group=true 是分组卡头标：组里只要有一条置顶
     * 整组靠前，标「含置顶」免得误读为整组置顶（建议 4）；
     * 组内已置顶的账号行仍挂单条「置顶」标。
     */
    public static TextView pinBadge(Context c, boolean group) {
        TextView t = text(c, group ? "含置顶" : "置顶", T_CAPTION, accent(c));
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundRect((accent(c) & 0x00FFFFFF) | 0x26000000, R_PILL, c));
        t.setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
        t.setContentDescription(group ? "组内含置顶条目" : "已置顶");
        return t;
    }

    /** 圆角纯色背景 */
    /**
     * 对话框圆角主题 id。
     *
     * 为什么不在代码里直接写 Ui.dialogTheme(this)：
     * 构建脚本是先编译 Java（第 2 步）再处理资源生成 R 类（第 3、4 步），
     * 编译时 R 还不存在，写了就报「package R does not exist」。
     * 用 getIdentifier 在运行时按名字查，避开这个时序问题。
     */
    // 星V6：弹层 colorAccent 随壁纸套系（styles.xml 五套
    // KemiDialog*，只差 colorAccent 一项，与 accent() 同色）。
    private static final int[] cachedDialogThemes = {-1, -1, -1, -1, -1};
    public static int dialogTheme(Context c) {
        int kind = Wallpaper.current(c);
        if (kind < 0 || kind >= cachedDialogThemes.length) kind = 0;
        if (cachedDialogThemes[kind] >= 0) return cachedDialogThemes[kind];
        String name;
        switch (kind) {
            case Wallpaper.DEEP_BLUE: name = "KemiDialogDeepBlue"; break;
            case Wallpaper.VIOLET:    name = "KemiDialogViolet"; break;
            case Wallpaper.MINIMAL:   name = "KemiDialogMinimal"; break;
            case Wallpaper.FOREST:    name = "KemiDialogForest"; break;
            default:                  name = "KemiDialog"; break;
        }
        try {
            cachedDialogThemes[kind] = c.getResources().getIdentifier(
                    name, "style", c.getPackageName());
        } catch (Exception e) {
            cachedDialogThemes[kind] = 0;
        }
        return cachedDialogThemes[kind];
    }

    /** 已包装过回调的对话框窗口，避免重复包装 */
    private static final java.util.Map<android.view.Window, Boolean> TOUCH_WRAPPED =
            java.util.Collections.synchronizedMap(
                    new java.util.WeakHashMap<android.view.Window, Boolean>());

    /** S5：对话框窗口也要 FLAG_SECURE（Activity 的 flag 管不到弹窗窗口） */
    public static android.app.AlertDialog showSecure(android.app.AlertDialog d) {
        // B-1：对话框里的触摸/按键不进 Activity 分发，单独包装窗口回调
        // 刷新闲置计时；输入框文本变化同样算活动。
        com.kemi.vault.App.get().touchActivity();
        // FLAG_SECURE + 真模糊在 show 之前设好（星语注：先 show 后设
        // flag 有同帧泄露面）。弹层是三处真模糊之一：API 31+ 窗口
        // blur-behind 24dp，API<31 退为半透明浅玻璃+系统压暗。
        try {
            android.view.Window w = d.getWindow();
            if (w != null) {
                w.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                        android.view.WindowManager.LayoutParams.FLAG_SECURE);
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                    w.getAttributes().setBlurBehindRadius(
                            dp(d.getContext(), 24));
                    w.setAttributes(w.getAttributes());
                }
            }
        } catch (Exception ignored) { }
        d.show();
        // 弹层入场：淡入 + scale 0.98→1，180ms（星语 §5.5）
        try {
            if (d.getWindow() != null) {
                Motion.dialogIn(d.getWindow().getDecorView());
            }
        } catch (Exception ignored) { }
        try {
            android.view.Window w = d.getWindow();
            if (w != null) {
                BaseActivity.attachTextWatchers(w.getDecorView());
                final android.view.Window.Callback cb = w.getCallback();
                if (cb != null && TOUCH_WRAPPED.put(w, Boolean.TRUE) == null) {
                    w.setCallback((android.view.Window.Callback)
                            java.lang.reflect.Proxy.newProxyInstance(
                            Ui.class.getClassLoader(),
                            new Class<?>[]{android.view.Window.Callback.class},
                            (proxy, method, args) -> {
                                String n = method.getName();
                                if (n.startsWith("dispatch")) {
                                    com.kemi.vault.App.get().touchActivity();
                                }
                                try {
                                    return method.invoke(cb, args);
                                } catch (java.lang.reflect.InvocationTargetException e) {
                                    throw e.getCause();
                                }
                            }));
                }
            }
        } catch (Exception ignored) { }
        return d;
    }

    /**
     * U12：自定义弹层内容包一层内滚，弹层总高≤52% 屏高
     * （老大半屏口径）。cap 在 onMeasure 里算：总高预算
     * 52% 先扣标题+按钮预留（约 112dp），余下才是内容区
     * 上限；旧版 post 一次性改高只 cap 内容本身、不含
     * 标题按钮，总高实际超半屏，且旋转/键盘后不重算。
     * 内容矮时按内容高，不撑满。
     */
    public static ScrollView dialogScroll(Context c, View content) {
        ScrollView sv = new CappedScrollView(c);
        // 子视图满宽：不传参默认 WRAP_CONTENT，密码行这类
        // 权重布局会塌成按钮宽（三处密码框并入时抓出）
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.setMinimumHeight(0);
        return sv;
    }

    /** 内容区上限 = 52% 屏高 − 标题/按钮预留，onMeasure 每次重算 */
    static final class CappedScrollView extends ScrollView {
        CappedScrollView(Context c) { super(c); }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int screenH = getResources().getDisplayMetrics().heightPixels;
            int reserve = dp(getContext(), 112);
            int cap = Math.max(dp(getContext(), 96),
                    (int) (screenH * 0.52f) - reserve);
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int capped = mode == MeasureSpec.UNSPECIFIED
                    ? MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
                    : MeasureSpec.makeMeasureSpec(
                            Math.min(size, cap), MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, capped);
        }
    }

    /** 高度有上限的 FrameLayout（pinnedTop 顶栏兜底用） */
    static final class CappedFrameLayout extends FrameLayout {
        int maxHeightPx = -1;
        CappedFrameLayout(Context c) { super(c); }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (maxHeightPx > 0
                    && MeasureSpec.getMode(heightMeasureSpec)
                            != MeasureSpec.EXACTLY) {
                int size = MeasureSpec.getMode(heightMeasureSpec)
                        == MeasureSpec.UNSPECIFIED
                        ? maxHeightPx
                        : Math.min(MeasureSpec.getSize(heightMeasureSpec),
                                maxHeightPx);
                heightMeasureSpec = MeasureSpec.makeMeasureSpec(
                        size, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /** X02：校验不过不关框。validator 返回 true 才 dismiss */
    public static void keepOpen(android.app.AlertDialog d, java.util.function.BooleanSupplier validator) {
        android.widget.Button pos = d.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        if (pos == null) return;
        pos.setOnClickListener(v -> { if (validator.getAsBoolean()) d.dismiss(); });
    }

    /** A01/A02：给文字按钮补角色+描述+焦点 */
    public static void asButton(View v, String desc) {
        v.setFocusable(true);
        v.setClickable(true);
        if (desc != null) v.setContentDescription(desc);
        // 星A2：容器型按钮隐藏子元素，读屏只停靠一次
        if (v instanceof ViewGroup) {
            v.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                ((ViewGroup) v).getChildAt(i).setImportantForAccessibility(
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
        }
        // 星A6：键盘/读屏焦点可见描边（foreground 不盖原背景，API 23+）
        if (android.os.Build.VERSION.SDK_INT >= 23 && v.getForeground() == null) {
            android.graphics.drawable.StateListDrawable fg =
                    new android.graphics.drawable.StateListDrawable();
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.RECTANGLE);
            ring.setCornerRadius(dp(v.getContext(), R_BTN));
            ring.setStroke(dp(v.getContext(), 2), accent(v.getContext()));
            fg.addState(new int[]{android.R.attr.state_focused}, ring);
            fg.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
            v.setForeground(fg);
        }
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
    }

    /** 星A2/A3：可勾选控件（chip/开关）补 checkable+checked 状态语义 */
    public static void asCheckable(View v, String desc, boolean checked) {
        asButton(v, desc);
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
                info.setCheckable(true);
                info.setChecked(checked);
            }
        });
    }

    /** 星A4：标签与输入框绑定，读屏聚焦输入框时能读出字段名。
     *  星N10：赋 id 会让框架层级状态把 EditText 文本存进
     *  系统保管的 Bundle（明文落盘面），绑定时一并关掉
     *  状态保存，内容恢复走 fillFromEntry，不靠 Bundle。 */
    public static void bindLabel(TextView label, View input) {
        if (label == null || input == null) return;
        if (input.getId() == View.NO_ID) input.setId(View.generateViewId());
        input.setSaveEnabled(false);
        label.setLabelFor(input.getId());
    }

    /** U05：小 pill 触控目标 48dp。玻璃描边白 35%，深/浅底都立得住 */
    public static TextView pill(Context c, String label, int textColor, int bgColor) {
        TextView t = text(c, label, T_BODY_S, textColor);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundRectStroke(bgColor, R_PILL, GLASS_LINE_DARK, 1, c));
        pressable(t);
        t.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        t.setMinHeight(dp(c, 48));
        t.setMinWidth(dp(c, 48));
        asButton(t, label);
        return t;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(DIVIDER);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    public static GradientDrawable roundRect(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    /**
     * 磨砂气泡背景：上下渐变（浅卡白 72%→62%）+ 近白描边。
     * 一道均匀的半透明看着像糊了层灰，只有上亮下暗才有
     * 玻璃的厚度感；描边是边缘反光。
     */
    /** 浅玻璃卡面：白 72%→62% + 白 40% 描边 + 顶部高光，不模糊 */
    public static Drawable bubble(float radiusDp, Context c) {
        return new GlassDrawable(c, BUBBLE_TOP, BUBBLE_BOTTOM,
                BUBBLE_LINE, radiusDp);
    }

    /** 输入框：与卡面同档浅玻璃，靠描边和内凹位置区分 */
    public static Drawable slot(float radiusDp, Context c) {
        return new GlassDrawable(c, SLOT_TOP, SLOT_BOTTOM,
                BUBBLE_LINE, radiusDp);
    }

    /** 兼容旧调用：普通玻璃 */
    public static Drawable glass(float radiusDp, Context c) {
        return bubble(radiusDp, c);
    }

    public static Drawable glass(int color, float radiusDp, Context c) {
        return new GlassDrawable(c, color, color, BUBBLE_LINE, radiusDp);
    }

    /** 卡片 / 面板统一走浅玻璃 */
    public static Drawable cardBubble(float radiusDp, Context c) {
        return bubble(radiusDp, c);
    }

    /** 列表行卡：圆角随 R_CARD（1.9.7 卡 16/栏 30，浮层仍更圆） */
    public static Drawable cardStardust(Context c) {
        return bubble(R_CARD, c);
    }

    /** 条目行卡（1.8.7 C3-2）：R_ROW=12 浅玻璃（1.9.7 收小） */
    public static Drawable cardRow(Context c) {
        return bubble(R_ROW, c);
    }

    /**
     * 自绘图标（星M7/U15 图标统一，1.8.9）：描边 1.8dp
     * 圆头，与底栏钥匙/齿轮、顶栏 ⋯/排序钮同一笔画语言。
     * 替代各 ROM 字形不一的 ‹ › ▾ × ＋ − 等文字图标；
     * 阴/阳是老大定的显隐语义字，不在此列、保持文字。
     * 纯装饰：无障碍语义由所在按钮的描述承担。
     */
    public static final class IconView extends View {
        public static final int BACK = 0;
        public static final int CHEVRON_RIGHT = 1;
        public static final int CARET_DOWN = 2;
        public static final int CARET_UP = 3;
        public static final int CLOSE = 4;
        public static final int PLUS = 5;
        public static final int MINUS = 6;
        public static final int CHECK = 7;
        public static final int KEY = 8;
        public static final int SEARCH = 9;

        private int kind;
        private final int color;
        private final float sizeDp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public IconView(Context c, int kind, int color, float sizeDp) {
            super(c);
            this.kind = kind;
            this.color = color;
            this.sizeDp = sizeDp;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        public void setKind(int kind) {
            if (this.kind != kind) {
                this.kind = kind;
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int s = dp(getContext(), sizeDp);
            setMeasuredDimension(
                    MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY
                            ? MeasureSpec.getSize(wSpec) : s,
                    MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY
                            ? MeasureSpec.getSize(hSpec) : s);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context c = getContext();
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) / 2f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(dp(c, 1.8f));
            paint.setColor(color);
            Path path = new Path();
            switch (kind) {
                case BACK:
                    path.moveTo(cx + r * 0.35f, cy - r * 0.65f);
                    path.lineTo(cx - r * 0.35f, cy);
                    path.lineTo(cx + r * 0.35f, cy + r * 0.65f);
                    canvas.drawPath(path, paint);
                    break;
                case CHEVRON_RIGHT:
                    path.moveTo(cx - r * 0.35f, cy - r * 0.65f);
                    path.lineTo(cx + r * 0.35f, cy);
                    path.lineTo(cx - r * 0.35f, cy + r * 0.65f);
                    canvas.drawPath(path, paint);
                    break;
                case CARET_DOWN:
                    path.moveTo(cx - r * 0.6f, cy - r * 0.3f);
                    path.lineTo(cx, cy + r * 0.35f);
                    path.lineTo(cx + r * 0.6f, cy - r * 0.3f);
                    canvas.drawPath(path, paint);
                    break;
                case CARET_UP:
                    path.moveTo(cx - r * 0.6f, cy + r * 0.3f);
                    path.lineTo(cx, cy - r * 0.35f);
                    path.lineTo(cx + r * 0.6f, cy + r * 0.3f);
                    canvas.drawPath(path, paint);
                    break;
                case CLOSE:
                    canvas.drawLine(cx - r * 0.55f, cy - r * 0.55f,
                            cx + r * 0.55f, cy + r * 0.55f, paint);
                    canvas.drawLine(cx + r * 0.55f, cy - r * 0.55f,
                            cx - r * 0.55f, cy + r * 0.55f, paint);
                    break;
                case PLUS:
                    canvas.drawLine(cx - r * 0.65f, cy, cx + r * 0.65f, cy, paint);
                    canvas.drawLine(cx, cy - r * 0.65f, cx, cy + r * 0.65f, paint);
                    break;
                case MINUS:
                    canvas.drawLine(cx - r * 0.65f, cy, cx + r * 0.65f, cy, paint);
                    break;
                case CHECK:
                    path.moveTo(cx - r * 0.65f, cy + r * 0.05f);
                    path.lineTo(cx - r * 0.2f, cy + r * 0.5f);
                    path.lineTo(cx + r * 0.65f, cy - r * 0.5f);
                    canvas.drawPath(path, paint);
                    break;
                case SEARCH:
                    canvas.drawCircle(cx - r * 0.18f, cy - r * 0.18f,
                            r * 0.55f, paint);
                    canvas.drawLine(cx + r * 0.25f, cy + r * 0.25f,
                            cx + r * 0.7f, cy + r * 0.7f, paint);
                    break;
                case KEY:
                default:
                    canvas.drawCircle(cx - r * 0.45f, cy, r * 0.52f, paint);
                    canvas.drawLine(cx + r * 0.05f, cy, cx + r * 0.95f, cy, paint);
                    canvas.drawLine(cx + r * 0.62f, cy, cx + r * 0.62f,
                            cy + r * 0.42f, paint);
                    canvas.drawLine(cx + r * 0.95f, cy, cx + r * 0.95f,
                            cy + r * 0.55f, paint);
                    break;
            }
        }
    }

    /** 顶栏返回钮（自绘 ‹ + 文字，48dp 触控，六页共用） */
    public static LinearLayout backButton(Context c) {
        LinearLayout row = row(c);
        row.setMinimumHeight(dp(c, TOUCH_MIN));
        row.setMinimumWidth(dp(c, TOUCH_MIN));
        row.setPadding(0, dp(c, SPACE_M), dp(c, SPACE_L), dp(c, SPACE_M));
        row.addView(new IconView(c, IconView.BACK, TEXT_ON_BG_DIM, 20f));
        TextView label = text(c, "返回", T_BUTTON, TEXT_ON_BG_DIM);
        label.setTypeface(label.getTypeface(),
                android.graphics.Typeface.BOLD);
        row.addView(label);
        pressable(row);
        asButton(row, "返回");
        return row;
    }

    /** 48dp 图标钮（自绘图标居中，底由调用方给） */
    public static FrameLayout iconButton(Context c, int kind, int color,
                                         String desc, Drawable bg) {
        FrameLayout btn = new FrameLayout(c);
        btn.setBackground(bg);
        btn.setMinimumWidth(dp(c, TOUCH_MIN));
        btn.setMinimumHeight(dp(c, TOUCH_MIN));
        IconView icon = new IconView(c, kind, color, 20f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(c, 20), dp(c, 20));
        lp.gravity = Gravity.CENTER;
        btn.addView(icon, lp);
        pressable(btn);
        asButton(btn, desc);
        return btn;
    }

    /** 「＋ 再添加…」pill 行（自绘加号 + 文字，48dp） */
    public static LinearLayout addAction(Context c, String label, String desc) {
        LinearLayout row = row(c);
        row.setBackground(roundRectStroke(CHIP_GLASS, R_PILL,
                GLASS_LINE_DARK, 1, c));
        row.setPadding(dp(c, CARD_PAD), dp(c, 6),
                dp(c, CARD_PAD), dp(c, 6)); // 1.9.8 紧凑（触控 minHeight 48 不变）
        row.setMinimumHeight(dp(c, TOUCH_MIN));
        row.addView(new IconView(c, IconView.PLUS, TEXT_ON_BG, 16f));
        TextView t = text(c, label, T_BODY_S, TEXT_ON_BG);
        t.setPadding(dp(c, SPACE_S), 0, 0, 0);
        row.addView(t);
        pressable(row);
        asButton(row, desc);
        return row;
    }

    /**
     * 骨架卡容器（1.8.9 复核 B1）：脉冲是 INFINITE 动画，
     * 卡片一旦脱离窗口就自停——只靠调用方 removeAllViews
     * 撤卡时若没先停，脱树后 onPause 的 cancelAll(decorView)
     * 遍历不到，动画永不停且强引用 Activity。detach 自停
     * 兜底任何调用方；调用方撤卡前仍先 cancelAll（卡还没
     * 挂上窗口就被撤时 detach 不触发，那条靠 cancelAll）。
     */
    private static final class SkeletonCard extends LinearLayout {
        SkeletonCard(Context c) {
            super(c);
        }

        @Override
        protected void onDetachedFromWindow() {
            Motion.stopPulse(this);
            super.onDetachedFromWindow();
        }
    }

    /**
     * 加载骨架卡（星M6，1.8.9）：浅玻璃卡 + 灰条占位，
     * 形状贴近待确认卡（标题/两行/按钮）。脉冲走
     * Motion.pulse（减动效静态），detach 自停（见
     * SkeletonCard）；读屏只读一句状态，占位条不逐个停靠。
     * 占位条宽按卡片可用宽比例（weight），分屏/多窗口
     * 不按整屏宽算、不溢出卡片。
     */
    public static LinearLayout skeletonCard(Context c, String statusDesc) {
        LinearLayout card = new SkeletonCard(c);
        styleCard(card, c);
        card.setContentDescription(statusDesc);
        card.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        float[] widths = {0.45f, 0.82f, 0.62f};
        for (int i = 0; i < widths.length; i++) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            View bar = new View(c);
            bar.setBackground(roundRect(0x1F000000, R_SMALL, c));
            row.addView(bar, new LinearLayout.LayoutParams(
                    0, dp(c, i == 0 ? 16 : 12), widths[i]));
            row.addView(new View(c), new LinearLayout.LayoutParams(
                    0, 1, 1f - widths[i]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = dp(c, SPACE_M);
            card.addView(row, lp);
        }
        View btnBar = new View(c);
        btnBar.setBackground(roundRect(0x14000000, R_BTN, c));
        btnBar.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, TOUCH_MIN));
        blp.topMargin = dp(c, SPACE_L);
        card.addView(btnBar, blp);
        Motion.pulse(card);
        return card;
    }

    /**
     * 顶栏 ⋯ 圆钮（1.8.7 C1-2/C1-5）：视觉 42dp、触控 48dp，
     * 回收站有货时右上标 8dp 红点。深玻璃圆底+白描边，
     * 三点自绘（字形 ⋯ 在各 ROM 位置不一）。
     */
    public static final class OverflowButton extends View {
        private int dotCount = 0;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public OverflowButton(Context c) {
            super(c);
            setMinimumWidth(dp(c, 48));
            setMinimumHeight(dp(c, 48));
        }

        public void setDotCount(int n) {
            if (dotCount != n) {
                dotCount = n;
                invalidate();
            }
        }

        public int getDotCount() {
            return dotCount;
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int s = dp(getContext(), 48);
            setMeasuredDimension(
                    MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY
                            ? MeasureSpec.getSize(wSpec) : s,
                    MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY
                            ? MeasureSpec.getSize(hSpec) : s);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context c = getContext();
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = dp(c, 21);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x2EFFFFFF);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(c, 1));
            paint.setColor(0x47FFFFFF);
            canvas.drawCircle(cx, cy, r - dp(c, 0.5f), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            float dotR = dp(c, 2.2f);
            float gap = dp(c, 7);
            canvas.drawCircle(cx - gap, cy, dotR, paint);
            canvas.drawCircle(cx, cy, dotR, paint);
            canvas.drawCircle(cx + gap, cy, dotR, paint);
            if (dotCount > 0) {
                paint.setColor(0xFFE5484D);
                canvas.drawCircle(cx + r * 0.72f, cy - r * 0.72f,
                        dp(c, 4), paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(c, 1.5f));
                paint.setColor(0xFFFFFFFF);
                canvas.drawCircle(cx + r * 0.72f, cy - r * 0.72f,
                        dp(c, 4), paint);
            }
        }
    }

    /**
     * 排序圆图标钮（1.8.7 C2-1）：视觉 40dp、触控 48dp，
     * 上下箭头自绘（⇅ 字形各 ROM 不一），深玻璃圆底。
     */
    public static final class SortButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public SortButton(Context c) {
            super(c);
            setMinimumWidth(dp(c, 48));
            setMinimumHeight(dp(c, 48));
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int s = dp(getContext(), 48);
            setMeasuredDimension(
                    MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY
                            ? MeasureSpec.getSize(wSpec) : s,
                    MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY
                            ? MeasureSpec.getSize(hSpec) : s);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context c = getContext();
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = dp(c, 20);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(CHIP_GLASS);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(c, 1));
            paint.setColor(0x47FFFFFF);
            canvas.drawCircle(cx, cy, r - dp(c, 0.5f), paint);
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeWidth(dp(c, 1.8f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            float dx = dp(c, 4.5f);
            float dy = dp(c, 7);
            float ah = dp(c, 3.5f);
            // 左箭头向上、右箭头向下
            canvas.drawLine(cx - dx, cy + dy, cx - dx, cy - dy, paint);
            canvas.drawLine(cx - dx - ah, cy - dy + ah, cx - dx, cy - dy, paint);
            canvas.drawLine(cx - dx + ah, cy - dy + ah, cx - dx, cy - dy, paint);
            canvas.drawLine(cx + dx, cy - dy, cx + dx, cy + dy, paint);
            canvas.drawLine(cx + dx - ah, cy + dy - ah, cx + dx, cy + dy, paint);
            canvas.drawLine(cx + dx + ah, cy + dy - ah, cx + dx, cy + dy, paint);
        }
    }

    /** 深玻璃面（顶栏档 48%→40%，压暗 B 后调回） */
    public static Drawable darkGlass(float radiusDp, Context c) {
        return new GlassDrawable(c, TOP_GLASS_TOP, TOP_GLASS_BOTTOM,
                GLASS_LINE_DARK, radiusDp);
    }

    /** 深玻璃面（底栏档 52%→46%） */
    public static Drawable barGlass(float radiusDp, Context c) {
        return new GlassDrawable(c, BAR_GLASS_TOP, BAR_GLASS_BOTTOM,
                GLASS_LINE_DARK, radiusDp);
    }

    /**
     * 把内容包进深玻璃浮动面板：模糊壁纸层（API 31+）+ 深玻璃染色层
     * + 内容。模糊只作用于壁纸切片层，文字永远锐利；API &lt; 31 无
     * 模糊层，退为半透明染色+描边+高光，参数与 31+ 完全一致。
     * backdrop=true 只给钉住不滚的顶/底栏用（壁纸切片对得齐）；
     * 滚动区里的面板传 false，只染色不模糊（切片会随滚动错位）。
     */
    public static FrameLayout glassPanel(Context c, View content,
                                         boolean bottomBar, boolean backdrop) {
        CappedFrameLayout panel = new CappedFrameLayout(c);
        // 星M9 浮层层级：描边+高光之外补一层柔和投影（6dp）。
        // 面板本身无 background，elevation 必须靠 outline
        // 出影（1.8.3 只设 elevation 大概率无影）：补圆角
        // outlineProvider 并按 outline 裁剪，内容方角不溢出
        // 圆角面板。真机待验影的浓淡（REVIEW-183-B）。
        panel.setElevation(dp(c, 6));
        final float panelRadiusPx = dp(c, R_BAR);
        panel.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(),
                        view.getHeight(), panelRadiusPx);
            }
        });
        panel.setClipToOutline(true);
        // 真机 bug（1.8.4，1.8.5 修）：染色/模糊层以前是
        // MATCH_PARENT×MATCH_PARENT 的空 View。FrameLayout
        // 第一遍测量会先量它，父级给 AT_MOST（剩余高度）时
        // 空 View 的 onMeasure 按 getDefaultSize 返回整个
        // spec 尺寸，于是面板被撑满剩余高度——解锁页头部
        // 面板占满一屏（手机框套手机框），密码卡/按钮被顶
        // 到屏外只剩图标；顶/底栏同理被撑高。填充层改用
        // FillView/GlassBackdropView 的 fillMeasure：第一遍
        // AT_MOST/UNSPECIFIED 量 0 不参与定高，FrameLayout
        // 第二遍按内容定出的面板尺寸 EXACTLY 重测时量满
        // （布局阶段用的是 measured 尺寸，不会按
        // MATCH_PARENT 拉伸——恒量 0 会让玻璃层永不绘制，
        // 独立复核 BLOCKING 抓出）。面板高度只由内容决定；
        // 层序不变（模糊→染色→内容）。
        if (backdrop) {
            panel.addView(new GlassBackdropView(c, R_BAR),
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
        }
        View tint = new FillView(c);
        tint.setBackground(bottomBar ? barGlass(R_BAR, c) : darkGlass(R_BAR, c));
        tint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(tint, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        panel.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        // 预设默认 LayoutParams（满宽×内容高）防调用方漏传
        // 时宽度塌缩成内容宽（Detail/Qr 头部中招过）；
        // 调用方显式传参时 addView 以显式为准，不受影响；
        // 父容器类型不同时 ViewGroup 会按宽高转换参数类型。
        panel.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return panel;
    }

    /** 壁纸切换后刷新全部模糊层切片（BaseActivity.onResume 调） */
    public static void refreshGlassBackdrops(View root) {
        if (root == null) return;
        if (root instanceof GlassBackdropView) root.invalidate();
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                refreshGlassBackdrops(g.getChildAt(i));
            }
        }
    }

    /**
     * 玻璃填充层（染色/模糊）的测量：只接受 EXACTLY 尺寸。
     * 第一遍父级给 AT_MOST/UNSPECIFIED 时量 0，不参与面板
     * 定高（普通空 View 会量出整个 spec 把面板撑满剩余
     * 高度，1.8.4 真机 bug）；FrameLayout 第二遍按内容定出
     * 的面板尺寸 EXACTLY 重测 MATCH_PARENT 子 View 时量满，
     * 布局阶段用 measured 尺寸铺满绘制。面板双向 EXACTLY
     * 时第一遍即拿到 EXACTLY，同样铺满。
     */
    static int fillMeasureSize(int spec) {
        return MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(spec) : 0;
    }

    /** 只铺满父容器、不参与定尺寸的填充层（玻璃染色用）。 */
    static final class FillView extends View {
        FillView(Context c) { super(c); }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(fillMeasureSize(widthMeasureSpec),
                    fillMeasureSize(heightMeasureSpec));
        }
    }

    /**
     * 顶/底栏模糊层：画一幅与窗口对齐的壁纸切片，API 31+ 用
     * RenderEffect.createBlurEffect(24dp) 模糊这一层本身。
     * 栏是钉住的、底下只有静态壁纸，切片即真实背景；
     * 不截屏、不持续重绘——只在布局变化/回前台时 invalidate。
     */
    static final class GlassBackdropView extends View {
        private final float radiusPx;

        GlassBackdropView(Context c, float radiusDp) {
            super(c);
            radiusPx = dp(c, radiusDp);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            // 圆角裁剪，模糊不溢出面板
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(),
                            view.getHeight(), radiusPx);
                }
            });
            setClipToOutline(true);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                try {
                    float r = dp(c, 24);
                    setRenderEffect(android.graphics.RenderEffect
                            .createBlurEffect(r, r,
                                    android.graphics.Shader.TileMode.CLAMP));
                } catch (Exception ignored) {
                    // 模糊建不起来就退回未模糊切片，染色层参数不变
                }
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            // 模糊层只铺满面板画壁纸切片，不参与定高：
            // 测量规则见 fillMeasureSize（1.8.4 真机 bug）。
            setMeasuredDimension(fillMeasureSize(widthMeasureSpec),
                    fillMeasureSize(heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            View root = getRootView();
            if (root == null || root.getWidth() <= 0) return;
            int[] loc = new int[2];
            getLocationInWindow(loc);
            Drawable wp = Wallpaper.create(getContext(),
                    Wallpaper.current(getContext()));
            wp.setBounds(0, 0, root.getWidth(), root.getHeight());
            int save = canvas.save();
            canvas.translate(-loc[0], -loc[1]);
            wp.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    /** 圆角 + 描边的背景 */
    public static GradientDrawable roundRectStroke(int color, float radiusDp, int strokeColor,
                                                    float strokeDp, Context c) {
        GradientDrawable d = roundRect(color, radiusDp, c);
        d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    /** 一个标准卡片容器 */
    public static LinearLayout card(Context c) {
        LinearLayout ll = new LinearLayout(c);
        styleCard(ll, c);
        return ll;
    }

    /** 紧凑卡（1.9.6 设置页口径）：左右 CARD_PAD，上下 2+2 紧贴首末行。
     *  描边渐隐/圆角 R_CARD 不变，底部无白条；行触控高仍 48。 */
    public static LinearLayout compactCard(Context c) {
        LinearLayout ll = card(c);
        ll.setPadding(dp(c, CARD_PAD), dp(c, COMPACT_CARD_PAD_V),
                dp(c, CARD_PAD), dp(c, COMPACT_CARD_PAD_V));
        return ll;
    }

    /** 标准卡片样式（card 与 SkeletonCard 共用，防两处漂移） */
    private static void styleCard(LinearLayout ll, Context c) {
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setBackground(bubble(R_CARD, c));
        // 内边距 14（CARD_PAD）：配合选项行间距收紧，整体更贴合
        int p = dp(c, CARD_PAD);
        ll.setPadding(p, p, p, p);
        // 1.8.9 层级：浅卡补 2dp 柔影，与深玻璃顶/底栏
        // 6dp 投影拉开浮层/内容两档，不再全靠描边分层
        elevate(ll, R_CARD, 2f);
    }

    /** 给玻璃面补圆角 outline + elevation 柔影（不裁剪内容） */
    public static void elevate(View v, float radiusDp, float elevationDp) {
        if (v == null) return;
        final float radiusPx = dp(v.getContext(), radiusDp);
        v.setElevation(dp(v.getContext(), elevationDp));
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(),
                        view.getHeight(), radiusPx);
            }
        });
    }

    /**
     * 空状态小卡片（星M6 轻量）：深玻璃卡 + 标题 + 引导 +
     * 明确按钮。按钮走 primaryButton（48dp、读屏描述齐），
     * 卡片本体不冒充按钮，读屏停靠顺序标题→引导→按钮。
     * out[0]=标题、out[1]=引导、out[2]=按钮，供调用方换文案。
     */
    public static LinearLayout emptyStateCard(Context c, TextView[] out) {
        LinearLayout card = column(c);
        card.setBackground(darkGlass(R_CARD, c));
        int p = dp(c, 20);
        card.setPadding(p, p, p, p);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        // 1.8.9 空状态图标牌：主色玻璃圆 + 自绘钥匙，
        // 与底栏密码本图标同形，空状态不再只有文字
        FrameLayout medallion = new FrameLayout(c);
        medallion.setBackground(new GlassDrawable(c,
                accentGradTop(c), accentGradBottom(c),
                GLASS_LINE_DARK, R_PILL));
        medallion.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        IconView keyIcon = new IconView(c, IconView.KEY,
                Color.WHITE, 26f);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                dp(c, 26), dp(c, 26));
        iconLp.gravity = Gravity.CENTER;
        medallion.addView(keyIcon, iconLp);
        LinearLayout.LayoutParams medLp = new LinearLayout.LayoutParams(
                dp(c, 56), dp(c, 56));
        medLp.gravity = Gravity.CENTER_HORIZONTAL;
        medLp.bottomMargin = dp(c, SPACE_L);
        card.addView(medallion, medLp);
        TextView title = labelOnBg(c, "", T_PAGE_TITLE);
        title.setGravity(Gravity.CENTER);
        card.addView(title);
        TextView guide = text(c, "", T_BODY_S, TEXT_ON_BG_DIM);
        guide.setGravity(Gravity.CENTER);
        guide.setLineSpacing(0, 1.35f);
        guide.setPadding(0, dp(c, 8), 0, dp(c, 16));
        card.addView(guide);
        TextView btn = primaryButton(c, "");
        pressable(btn);
        card.addView(btn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        if (out != null && out.length >= 3) {
            out[0] = title; out[1] = guide; out[2] = btn;
        }
        return card;
    }

    /** 竖排容器 */
    public static LinearLayout column(Context c) {
        LinearLayout ll = new LinearLayout(c);
        ll.setOrientation(LinearLayout.VERTICAL);
        return ll;
    }

    /** 横排容器 */
    public static LinearLayout row(Context c) {
        LinearLayout ll = new LinearLayout(c);
        ll.setOrientation(LinearLayout.HORIZONTAL);
        ll.setGravity(Gravity.CENTER_VERTICAL);
        return ll;
    }

    /** 文字 */
    public static TextView text(Context c, String s, float sizeSp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        return t;
    }

    /**
     * 一个方形勾选框，跟整体风格一致。
     * 系统默认 CheckBox 是 Material 绿，和这里不搭，自己染个色。
     *
     * 全仓四处（EditActivity 邮箱/手机/QQ/微信可选字段）都在
     * LABEL_GLASS 深衬底 pill 内，tint 必须按深衬底配
     * （REVIEW-184 BLOCKING-1：旧未选 #4A4A58/已选深 accent()
     * 对衬底只有 1.00–2.02:1，框被衬底吞掉）。改未选白 90%
     * 描边、已选 accentGradTop 填充+白勾。复算（1080×2400
     * 壁纸逐点合成+58% 衬底、全屏最差，紫曜/深海/夜色/
     * 极简/森野）：未选描边对衬底 7.98/7.82/8.07/7.97/
     * 7.02:1，已选白勾对填充 5.58/5.18/5.63/6.44/5.00:1，
     * 状态图形均过 3:1；填充边界对衬底最差 1.45–1.77:1，
     * 已选态靠白勾+标题文案辨认，不靠填充边界。
     */
    public static android.widget.CheckBox check(Context c) {
        android.widget.CheckBox cb = new android.widget.CheckBox(c);
        cb.setButtonTintList(new android.content.res.ColorStateList(
                new int[][]{
                    {android.R.attr.state_checked},
                    {-android.R.attr.state_checked}
                },
                new int[]{accentGradTop(c), TEXT_ON_BG_DIM}));
        int p = dp(c, 2);
        cb.setPadding(p, p, p, p);
        return cb;
    }

    /**
     * 压在背景上的文字（字段名、分区标题这类）。
     *
     * 这类字没有气泡托底，直接铺在彩色渐变上，笔画细了就发飘，
     * 所以白字 + 加粗 + 深色阴影三件一起上。
     * 气泡里的字不加粗 —— 有浅色底托着，正常粗细反而更清爽。
     */
    public static TextView labelOnBg(Context c, String s, float sizeSp) {
        TextView t = text(c, s, sizeSp, TEXT_ON_BG);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setShadowLayer(dp(c, 1.5f), 0, dp(c, 1), 0x66000000);
        return t;
    }

    public static TextView label(Context c, String s) {
        TextView t = labelOnBg(c, s, T_LABEL);
        // 星V2/V5：字段名进深玻璃 pill 衬底（同设置分区标题
        // 做法），滚到屏高 42% 遮罩归零处也不裸压亮光晕。
        // 上下间距改走 margin，padding 只留 pill 内边距。
        t.setBackground(roundRectStroke(LABEL_GLASS, R_PILL,
                GLASS_LINE_DARK, 1, c));
        // 1.9.8 编辑页紧凑：pill 内距 6→2，字段名贴输入框
        // （下距 6→1dp≈3px，同设置页分区名口径），组间上距 12→6。
        t.setPadding(dp(c, 10), dp(c, COMPACT_CARD_PAD_V),
                dp(c, 10), dp(c, COMPACT_CARD_PAD_V));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 6);
        lp.bottomMargin = dp(c, COMPACT_SECTION_GAP);
        t.setLayoutParams(lp);
        return t;
    }

    /**
     * 星V2/V5：滚动区气泡外白字/次级字/亮色字统一衬底。
     * 调用前先 setPadding 定好原间距，这里叠加内边距并铺
     * LABEL_GLASS 深玻璃（58%）+ 白描边；全屏最差复算见
     * 类头玻璃参数注释。已带背景的控件（chip/按钮）不用。
     */
    public static void onBgBackdrop(View v, float radiusDp) {
        if (v == null) return;
        Context c = v.getContext();
        v.setBackground(roundRectStroke(LABEL_GLASS, radiusDp,
                GLASS_LINE_DARK, 1, c));
        // 1.9.8 衬底上下内距 6→2（同紧凑卡 2+2），底色/对比度不变
        v.setPadding(v.getPaddingLeft() + dp(c, 10),
                v.getPaddingTop() + dp(c, COMPACT_CARD_PAD_V),
                v.getPaddingRight() + dp(c, 10),
                v.getPaddingBottom() + dp(c, COMPACT_CARD_PAD_V));
    }

    /** U01：气泡卡/对话框内的字段标签——深字，别用白字 label() */
    public static TextView labelInCard(Context c, String s) {
        TextView t = text(c, s, T_LABEL, TEXT_DIM);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(dp(c, 2), dp(c, COMPACT_CARD_PAD_V), 0,
                dp(c, COMPACT_CARD_PAD_V)); // 1.9.8 紧凑（原 10/5）
        return t;
    }

    /**
     * 把「固定顶栏 + 可滚动内容」组装起来。
     *
     * 之前每页都是把顶栏塞进 ScrollView 的最上面，一滚就跟着跑掉了，
     * 想返回或者切页得先滑回顶部。这里统一改成：
     *   外层 LinearLayout（竖）
     *     ├─ 顶栏（固定，不参与滚动）
     *     └─ ScrollView（只滚内容）
     *
     * 背景铺在外层容器上，滚动区透明，所以换壁纸时整页一起变。
     */
    public static LinearLayout pinnedTop(Context c, View top, ScrollView scroll) {
        LinearLayout outer = new LinearLayout(c);
        outer.setOrientation(LinearLayout.VERTICAL);
        // 顶栏统一包进深玻璃浮动面板（模糊层+染色层），各页不用各自改；
        // top 原有 padding 成为面板内边距
        FrameLayout panel = glassPanel(c, top, false, true);
        // 顶栏高度兜底 40% 屏高：正常顶栏约 60–90dp 远低
        // 于此（大字体也够），只防异常内容把滚动区挤没
        if (panel instanceof CappedFrameLayout) {
            ((CappedFrameLayout) panel).maxHeightPx = (int) (
                    c.getResources().getDisplayMetrics().heightPixels * 0.40f);
        }
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panelLp.setMargins(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 4));
        outer.addView(panel, panelLp);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        outer.addView(scroll, slp);
        return outer;
    }

    /**
     * 三格顶栏：左边返回、中间居中标题、右边操作。
     *
     * 用 FrameLayout 叠两层实现真居中 —— 左中右全挤在一个水平 LinearLayout 里，
     * 标题会因为左右宽度不等而偏，不是正中间。
     */
    public static View topBar(Context c, View left, String title, View right) {
        FrameLayout wrap = new FrameLayout(c);

        // 底层：居中的标题
        TextView t = labelOnBg(c, title, T_PAGE_TITLE);
        t.setGravity(Gravity.CENTER);
        // 标题可能是条目名（详情页直接拿条目标题当顶栏标题），
        // 太长时不截断会换行、把左右按钮那一层顶乱。单行 + 末尾省略
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(dp(c, 72), dp(c, 6), dp(c, 72), dp(c, 6)); // 1.9.5 紧凑顶栏（原 14/14 叠外层成大胶囊）
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        wrap.addView(t, clp);

        // 上层：左右两端
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (left != null) row.addView(left);
        row.addView(flexible(c));
        if (right != null) row.addView(right);
        wrap.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // 星A6：读屏先读左右按钮、再读标题（标题在底层，默认会被先遍历）
        if (android.os.Build.VERSION.SDK_INT >= 22) {
            row.setId(View.generateViewId());
            t.setAccessibilityTraversalAfter(row.getId());
        }

        return wrap;
    }

    /** 统一样式的输入框 */
    public static EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        // REVIEW-181：不设 contentDescription(hint)——它会抢占
        // labelFor 绑定、读屏重复读。字段名靠 bindLabel 的
        // labelFor，无标签的框由调用方显式 setContentDescription。
        e.setHintTextColor(HINT);
        e.setTextColor(TEXT);
        e.setTextSize(T_BUTTON);
        e.setBackground(slot(R_INPUT, c));
        int ph = dp(c, 12), pv = dp(c, 10);
        e.setPadding(ph, pv, ph, pv);
        e.setMinHeight(dp(c, 48)); // U05
        e.setSingleLine(true);
        // 星N10 加固：一处收口，全仓输入框默认不进系统
        // Bundle 状态保存，不靠「无 id」隐含前提；日后赋 id
        // 做无障碍绑定也不会重开明文落盘面。bindLabel 那行
        // 保留作双保险，labelFor 绑定不受影响。
        e.setSaveEnabled(false);
        // 本 APP 是密码管理器，自己的输入框不该被任何自动填充服务接管。
        // 不标记的话系统会在新建页弹「可密」自己的填充选项，
        // 一点就把上一条记录的密码糊进来了。
        disableAutofill(e);
        return e;
    }

    /** 让系统不再把这个框当成可填充目标（API 26+） */
    public static void disableAutofill(android.view.View v) {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            v.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
    }

    /**
     * 密码输入框 + 右边的「阴 / 阳」按钮（阴＝藏、阳＝露）。
     *
     * 这里记录一个**踩得很深的坑**，别再走回去：
     *
     * 判断输入框当前是明文还是密文，不能这样写：
     *     (e.getInputType() & InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) != 0
     *
     * 因为两个常量是重叠的：
     *     TYPE_TEXT_VARIATION_PASSWORD         = 0x80
     *     TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x90
     * 密文状态下 inputType 是 0x81（CLASS_TEXT 0x01 | PASSWORD 0x80），
     * 而 0x81 & 0x90 == 0x80 != 0 —— 于是永远判定成「已可见」，
     * 点一下切到的还是密文，表现就是**点了完全没反应**。
     *
     * 前几版可密一直在怀疑坐标算错、点击区太小、事件被拦截，
     * 全找错方向了。根子是这个位判断。
     *
     * 现在改成一个自己维护的 boolean，状态完全可控，不碰位运算。
     *
     * @param out 出参，out[0] 是输入框
     */
    public static LinearLayout passwordRow(Context c, String hint, EditText[] out) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(slot(R_INPUT, c));
        row.setMinimumHeight(dp(c, 48));

        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(HINT);
        e.setTextColor(TEXT);
        e.setTextSize(T_BUTTON);
        e.setSingleLine(true);
        e.setBackground(null);
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 6), dp(c, 10));
        e.setSaveEnabled(false); // 星N10 加固：同 input() 一处收口
        disableAutofill(e);
        row.addView(e, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView eye = new TextView(c);
        eye.setText("阴");
        eye.setTextSize(T_BODY_S);
        eye.setTextColor(accent(c));
        eye.setGravity(Gravity.CENTER);
        // 之前铺的是深色兜底 SURFACE，压在白色气泡上变成一块黑，
        // 里面的紫字完全看不见。改成淡淡的白纱 + 细描边，融进气泡。
        eye.setBackground(roundRectStroke(0x33FFFFFF, R_SMALL, 0x40FFFFFF, 1, c));
        int ph = dp(c, 10), pv = dp(c, 6);
        eye.setPadding(ph, pv, ph, pv);
        eye.setMinHeight(dp(c, 48)); eye.setMinWidth(dp(c, 56)); // U05/A05
        asButton(eye, "显示密码");
        LinearLayout.LayoutParams eyeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eyeLp.rightMargin = dp(c, 8);
        row.addView(eye, eyeLp);

        // 唯一的状态来源。初始为密文（hidden = true）
        final boolean[] hidden = {true};
        applyPasswordType(e, true);
        e.setPrivateImeOptions("nm");

        eye.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hidden[0] = !hidden[0];
                applyPasswordType(e, hidden[0]);
                eye.setText(hidden[0] ? "阴" : "阳");
                eye.setContentDescription(hidden[0] ? "显示密码" : "隐藏密码");
                eye.announceForAccessibility(hidden[0] ? "密码已隐藏" : "密码已显示");
                // 换 inputType 会把光标挪到开头，挪回末尾
                android.text.Editable t = e.getText();
                if (t instanceof android.text.Spannable) {
                    e.setSelection(t.length());
                }
            }
        });

        if (out != null && out.length > 0) out[0] = e;
        return row;
    }

    /** 按 hidden 设置输入类型。true = 密文（圆点），false = 明文 */
    private static void applyPasswordType(EditText e, boolean hidden) {
        int base = android.text.InputType.TYPE_CLASS_TEXT;
        e.setInputType(hidden
                ? base | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                : base | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
    }

    /** 多行输入框 */
    public static EditText multiline(Context c, String hint) {
        EditText e = input(c, hint);
        e.setSingleLine(false);
        e.setMinLines(3);
        e.setGravity(Gravity.TOP | Gravity.START);
        return e;
    }

    /** 主按钮 */
    public static TextView primaryButton(Context c, String label) {
        TextView b = text(c, label, T_BUTTON, Color.WHITE);
        // 按钮文字保持加粗：按钮上是白字压彩色实底，
        // 不加粗会显得轻，压不住那块底
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        // 主按钮渐变实底 + 白描边 + 高光（玻璃语言的实心版），
        // 渐变随背景套系（星V6）：白字含高光 5.27–6.64:1，
        // 五套全过 4.5:1
        b.setBackground(new GlassDrawable(c, accentGradTop(c),
                accentGradBottom(c), GLASS_LINE_DARK, R_BTN));
        int pv = dp(c, 13);
        b.setPadding(dp(c, 16), pv, dp(c, 16), pv);
        b.setMinHeight(dp(c, 48)); // U05
        asButton(b, label);
        pressable(b);
        return b;
    }

    /** 次要按钮（描边） */
    public static TextView secondaryButton(Context c, String label) {
        // 次按钮压在渐变背景上（星语 V2）：旧淡白纱白字亮区最差
        // 1.36:1。现深玻璃 48%→42%（压暗 B 后调回）+ 白描边
        // + 高光，白字含高光全屏 5.08–5.96:1，五套全过。
        TextView b = text(c, label, T_BUTTON, TEXT_ON_BG);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setBackground(new GlassDrawable(c, BTN_GLASS_TOP, BTN_GLASS_BOTTOM,
                GLASS_LINE_DARK, R_BTN));
        int pv = dp(c, 13);
        b.setPadding(dp(c, 16), pv, dp(c, 16), pv);
        b.setMinHeight(dp(c, 48)); // U05
        asButton(b, label);
        pressable(b);
        return b;
    }

    /**
     * 浅色面上的次要按钮（气泡卡片内、对话框内用）。
     *
     * secondaryButton 是「白字 + 半透明白底」，那是给深色渐变背景设计的，
     * 放进浅色气泡卡片或浅色对话框里就成了白字压白底、几乎看不见
     * （详情页「复制验证码」、待确认页「丢掉」、生成器「换一个」都中过招）。
     * 在浅色面上要用这一套：深字 + 淡淡的深色描边，底色只压一层极淡的暗纱。
     */
    public static TextView surfaceButton(Context c, String label) {
        TextView b = text(c, label, T_BUTTON, TEXT);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x1A000000, 0x0D000000});
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(c, R_BTN));
        bg.setStroke(dp(c, 1.5f), 0x664A4A58);
        b.setBackground(bg);
        int pv = dp(c, 13);
        b.setPadding(dp(c, 16), pv, dp(c, 16), pv);
        b.setMinHeight(dp(c, 48)); // U05
        asButton(b, label);
        pressable(b);
        return b;
    }

    /**
     * 危险按钮（星语 V1）：旧版深红字压近透明浅红、再压渐变暗底，
     * 对比度 1.31–1.72:1 等于藏起来。改实底浅红渐变
     * #F9E9E9→#F3DCDC + 深红字 #6B0C0C + 红描边，对比度
     * 最差端 9.56:1（顶 10.61 / 中 10.11 / 底 9.56，含高光
     * 复算）且与底下背景无关；
     * destructive 语义靠红字/红边/文案三重保留（主流密码管理器
     * 的浅底危险钮口径，不用满屏大红块）。
     */
    public static TextView dangerButton(Context c, String label) {
        TextView b = text(c, label, T_BUTTON, DANGER);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setBackground(new GlassDrawable(c, 0xFFF9E9E9, 0xFFF3DCDC,
                0xFFC98A8A, R_BTN));
        int pv = dp(c, 13);
        b.setPadding(dp(c, 16), pv, dp(c, 16), pv);
        b.setMinHeight(dp(c, 48)); // U05
        asButton(b, label);
        pressable(b);
        return b;
    }

    /** 往容器里加一个撑开的间距 */
    public static View spacer(Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        return v;
    }

    /** 横向间距 */
    public static View hspacer(Context c, int widthDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, widthDp), 1));
        return v;
    }

    /** 占满剩余空间 */
    public static View flexible(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    /**
     * 按下反馈（星语 M2）：落下即 scale 0.97 + alpha 0.85，
     * 120ms ease-out，松开回弹；减动效只变 alpha 瞬时落位，
     * 低端机只 alpha 过渡。统一走 Motion 动效门。
     */
    public static void pressable(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        Motion.pressDown(view);
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        Motion.pressUp(view);
                        break;
                }
                return false;
            }
        });
    }

    /** 一个小圆点，用来标条目类型 */
    public static View dot(Context c, int color, int sizeDp) {
        View v = new View(c);
        int s = dp(c, sizeDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        v.setLayoutParams(lp);
        v.setBackground(roundRect(color, sizeDp / 2f, c));
        return v;
    }

    // ---------------- 系统栏避让 ----------------

    /**
     * 让页面的内容躲开状态栏和导航栏。
     *
     * 为什么需要这个：本 APP 的 targetSdk 是 35，而 Android 15 起系统
     * **强制全面屏**——窗口直接铺到状态栏底下，statusBarColor 这个设置
     * 也失效了。如果不做处理，页面第一行文字就会钻到状态栏底下，
     * 被时间、电量那些图标压住。
     *
     * 做法：认了全面屏，但给内容补上系统栏那么高的内边距。
     * 这是 Google 推荐的路子，跟系统较劲反而不可靠。
     *
     * ⚠️ 关键：这里记下 view 的**原始内边距**，每次都用「原始值 + 系统栏高度」
     * 来算。不能拿 view.getPaddingTop() 当基数——那个值在第一次设置后
     * 就已经包含系统栏了，再叠一次会越加越高。
     */
    public static void applySystemBarInsets(final View view) {
        if (view == null) return;

        // 原始内边距，只读一次
        final int baseLeft = view.getPaddingLeft();
        final int baseTop = view.getPaddingTop();
        final int baseRight = view.getPaddingRight();
        final int baseBottom = view.getPaddingBottom();

        // 标记已经处理过，防止重复调用把基数搞乱
        if (view.getTag(BASE_PADDING_TAG) != null) {
            return;
        }
        view.setTag(BASE_PADDING_TAG, new int[]{baseLeft, baseTop, baseRight, baseBottom});

        view.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v,
                                                                 android.view.WindowInsets insets) {
                int[] base = (int[]) v.getTag(BASE_PADDING_TAG);
                if (base == null) base = new int[]{baseLeft, baseTop, baseRight, baseBottom};

                int statusBar = 0;
                int navBar = 0;

                int cutL = 0, cutR = 0, imeB = 0;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars()
                            | android.view.WindowInsets.Type.displayCutout());
                    if (bars != null) {
                        statusBar = bars.top;
                        navBar = bars.bottom;
                        cutL = bars.left; cutR = bars.right;
                    }
                    android.graphics.Insets ime = insets.getInsets(
                            android.view.WindowInsets.Type.ime());
                    if (ime != null) imeB = ime.bottom;
                } else {
                    try {
                        statusBar = insets.getSystemWindowInsetTop();
                        navBar = insets.getSystemWindowInsetBottom();
                    } catch (Exception ignored) {
                    }
                }

                int l = base[0] + cutL;
                int t = base[1] + statusBar;
                int r = base[2] + cutR;
                // U13：键盘弹起时底部避让取 nav/IME 较大者，底栏不被键盘盖
                int b = base[3] + Math.max(navBar, imeB);

                if (v.getPaddingTop() != t || v.getPaddingBottom() != b
                        || v.getPaddingLeft() != l || v.getPaddingRight() != r) {
                    v.setPadding(l, t, r, b);
                }
                return insets;
            }
        });

        // 兜底：setContentView 之后视图还没 attach 到窗口，
        // 这时候 getRootWindowInsets() 一般是 null，所以推迟到第一次布局后再试。
        // 正常情况下 onApplyWindowInsets 会先到，这里只是保险。
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            view.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.view.WindowInsets insets = view.getRootWindowInsets();
                        if (insets != null && view.getPaddingTop() == baseTop) {
                            // 只在还没被 insets 回调处理过时才手动补
                            int statusBar = 0, navBar = 0;
                            if (android.os.Build.VERSION.SDK_INT >= 30) {
                                android.graphics.Insets bars = insets.getInsets(
                                        android.view.WindowInsets.Type.systemBars());
                                if (bars != null) {
                                    statusBar = bars.top;
                                    navBar = bars.bottom;
                                }
                            } else {
                                statusBar = insets.getSystemWindowInsetTop();
                                navBar = insets.getSystemWindowInsetBottom();
                            }
                            view.setPadding(baseLeft, baseTop + statusBar,
                                    baseRight, baseBottom + navBar);
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    private static final int BASE_PADDING_TAG =
        "kemi_base_padding".hashCode();

    /**
     * 状态栏图标用白字。
     * 全面屏下状态栏透明，底下就是我们深色的页面底，
     * 不加这个的话图标是黑的，根本看不见。
     */
    public static void useLightSystemBarIcons(android.app.Activity a) {
        if (a == null) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.Window w = a.getWindow();
                w.setStatusBarColor(Color.TRANSPARENT);
                w.setNavigationBarColor(Color.TRANSPARENT);
                android.view.WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    // false = 浅色图标（白色）用在我们深色背景上
                    c.setSystemBarsAppearance(0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            } else if (android.os.Build.VERSION.SDK_INT >= 23) {
                View decor = a.getWindow().getDecorView();
                int flags = decor.getSystemUiVisibility();
                flags &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                decor.setSystemUiVisibility(flags);
            }
        } catch (Exception ignored) {
        }
    }
}
