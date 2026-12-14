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
    public static final int ACCENT_DIM = 0xFF322573;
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
    public static final int HINT = 0xFF4A4A5E;         // hint（U07：气泡上 5.6:1）
    public static final int DIVIDER = 0x1F000000;      // 卡内分隔线 12% 黑（U07）

    // ---- 磨砂气泡 ----
    //
    // 三个要素缺一不可，少一个就不像玻璃：
    //   1. 半透明白底（底色得浅，深色文字才压得住）
    //   2. 亮白描边（玻璃边缘的反光）
    //   3. 顶部高光（上沿更亮，光从上面来的感觉）
    public static final int BUBBLE_TOP = 0xA6FFFFFF;   // 气泡顶部（65% 白）
    public static final int BUBBLE_BOTTOM = 0x8CFFFFFF;// 气泡底部（55% 白）
    public static final int BUBBLE_LINE = 0x66FFFFFF;  // 描边（40% 白）
    public static final int SLOT_TOP = 0xA6FFFFFF;     // 输入框顶部（65% 白）
    public static final int SLOT_BOTTOM = 0x8CFFFFFF;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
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
    private static int cachedDialogTheme = -1;
    public static int dialogTheme(Context c) {
        if (cachedDialogTheme >= 0) return cachedDialogTheme;
        try {
            cachedDialogTheme = c.getResources().getIdentifier(
                    "KemiDialog", "style", c.getPackageName());
        } catch (Exception e) {
            cachedDialogTheme = 0;
        }
        return cachedDialogTheme;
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
        d.show();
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
        try {
            if (d.getWindow() != null) {
                d.getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                        android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        } catch (Exception ignored) { }
        return d;
    }

    /** U12：自定义弹层内容包一层内滚，最高 52% 屏高（弹层≤半屏口径） */
    public static ScrollView dialogScroll(Context c, View content) {
        ScrollView sv = new ScrollView(c);
        sv.addView(content);
        int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.52f);
        sv.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.setMinimumHeight(0);
        sv.post(() -> {
            if (sv.getHeight() > maxH) {
                ViewGroup.LayoutParams lp = sv.getLayoutParams();
                lp.height = maxH;
                sv.setLayoutParams(lp);
            }
        });
        return sv;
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
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
    }

    /** U05：小 pill 触控目标 48dp */
    public static TextView pill(Context c, String label, int textColor, int bgColor) {
        TextView t = text(c, label, 13f, textColor);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundRect(bgColor, 999, c));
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
     * 磨砂气泡背景。
     *
     * 关键在「上下渐变」：
     *   顶部 85% 白、底部 65% 白。
     * 一道均匀的半透明看着像糊了层灰，只有上亮下暗才有玻璃的厚度感。
     * 再加一圈近白的描边就是边缘反光。
     */
    public static GradientDrawable bubble(float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BUBBLE_TOP, BUBBLE_BOTTOM});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, radiusDp));
        d.setStroke(dp(c, 1.5f), BUBBLE_LINE);
        return d;
    }

    /** 输入框：更实一点的气泡，做出「凹进去」的对比 */
    public static GradientDrawable slot(float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{SLOT_TOP, SLOT_BOTTOM});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, radiusDp));
        d.setStroke(dp(c, 1.5f), BUBBLE_LINE);
        return d;
    }

    /** 兼容旧调用：普通玻璃 */
    public static GradientDrawable glass(float radiusDp, Context c) {
        return bubble(radiusDp, c);
    }

    public static GradientDrawable glass(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        d.setStroke(dp(c, 1.5f), BUBBLE_LINE);
        return d;
    }

    /** 卡片 / 面板统一走气泡 */
    public static GradientDrawable cardBubble(float radiusDp, Context c) {
        return bubble(radiusDp, c);
    }

    public static GradientDrawable cardStardust(Context c) {
        return bubble(14, c);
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
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setBackground(bubble(18, c));
        // 内边距 16 -> 14：配合选项行间距收紧，整体更贴合
        int p = dp(c, 14);
        ll.setPadding(p, p, p, p);
        return ll;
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

    /** 小标题（字段名） */
    /**
     * 一个方形勾选框，跟整体风格一致。
     * 系统默认 CheckBox 是 Material 绿，和这里不搭，自己染个色。
     */
    public static android.widget.CheckBox check(Context c) {
        android.widget.CheckBox cb = new android.widget.CheckBox(c);
        cb.setButtonTintList(new android.content.res.ColorStateList(
                new int[][]{
                    {android.R.attr.state_checked},
                    {-android.R.attr.state_checked}
                },
                new int[]{ACCENT, 0xFF4A4A58}));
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
        TextView t = labelOnBg(c, s, 12f);
        t.setPadding(dp(c, 2), dp(c, 10), 0, dp(c, 5));
        return t;
    }

    /** U01：气泡卡/对话框内的字段标签——深字，别用白字 label() */
    public static TextView labelInCard(Context c, String s) {
        TextView t = text(c, s, 12f, TEXT_DIM);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(dp(c, 2), dp(c, 10), 0, dp(c, 5));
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
        outer.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        TextView t = labelOnBg(c, title, 17f);
        t.setGravity(Gravity.CENTER);
        // 标题可能是条目名（详情页直接拿条目标题当顶栏标题），
        // 太长时不截断会换行、把左右按钮那一层顶乱。单行 + 末尾省略
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(dp(c, 72), dp(c, 14), dp(c, 72), dp(c, 14)); // A04/U05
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

        return wrap;
    }

    /** 统一样式的输入框 */
    public static EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(HINT);
        e.setTextColor(TEXT);
        e.setTextSize(15f);
        e.setBackground(slot(10, c));
        int ph = dp(c, 12), pv = dp(c, 10);
        e.setPadding(ph, pv, ph, pv);
        e.setMinHeight(dp(c, 48)); // U05
        e.setSingleLine(true);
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
     * 密码输入框 + 右边的「显示/隐藏」按钮。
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
        row.setBackground(slot(10, c));
        row.setMinimumHeight(dp(c, 48));

        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(HINT);
        e.setTextColor(TEXT);
        e.setTextSize(15f);
        e.setSingleLine(true);
        e.setBackground(null);
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 6), dp(c, 10));
        disableAutofill(e);
        row.addView(e, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView eye = new TextView(c);
        eye.setText("显示");
        eye.setTextSize(13f);
        eye.setTextColor(ACCENT);
        eye.setGravity(Gravity.CENTER);
        // 之前铺的是深色兜底 SURFACE，压在白色气泡上变成一块黑，
        // 里面的紫字完全看不见。改成淡淡的白纱 + 细描边，融进气泡。
        eye.setBackground(roundRectStroke(0x33FFFFFF, 8, 0x40FFFFFF, 1, c));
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
                eye.setText(hidden[0] ? "显示" : "隐藏");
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

    /** 闭眼图标：一道弧线加睫毛 */
    private static android.graphics.drawable.Drawable drawEyeClosed(Context c) {
        return eyeDrawable(c, false);
    }

    /** 睁眼图标：眼睛轮廓加瞳孔 */
    private static android.graphics.drawable.Drawable drawEyeOpen(Context c) {
        return eyeDrawable(c, true);
    }

    /** 手绘矢量图标，不依赖图片资源 */
    private static android.graphics.drawable.Drawable eyeDrawable(Context c, boolean open) {
        int px = dp(c, 20);
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                px, px, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
        android.graphics.Paint p = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF9A9AA8);
        p.setStyle(android.graphics.Paint.Style.STROKE);
        p.setStrokeWidth(px * 0.075f);
        p.setStrokeCap(android.graphics.Paint.Cap.ROUND);

        float cx = px / 2f, cy = px / 2f;
        float w = px * 0.38f, h = px * 0.24f;

        // 上下两条弧线组成眼形
        android.graphics.RectF top = new android.graphics.RectF(
                cx - w, cy - h * 1.3f, cx + w, cy + h * 1.3f);
        if (open) {
            cv.drawArc(top, 200, 140, false, p);   // 上眼睑
            cv.drawArc(top, 20, 140, false, p);    // 下眼睑
            p.setStyle(android.graphics.Paint.Style.FILL);
            cv.drawCircle(cx, cy, px * 0.115f, p); // 瞳孔
        } else {
            cv.drawArc(top, 20, 140, false, p);    // 闭合的眼
            // 睫毛
            float lashY = cy + h * 0.42f;
            for (int i = -1; i <= 1; i++) {
                float lx = cx + i * w * 0.5f;
                cv.drawLine(lx, lashY, lx, lashY + px * 0.13f, p);
            }
        }
        return new android.graphics.drawable.BitmapDrawable(c.getResources(), bmp);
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
        TextView b = text(c, label, 15f, Color.WHITE);
        // 按钮文字保持加粗：按钮上是白字压彩色实底，
        // 不加粗会显得轻，压不住那块底
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        // 按钮用深一档的紫做实底：白字压在亮紫上对比度不够。
        // 这一档白字对比度约 6:1，够看。
        b.setBackground(roundRect(0xFF5847C4, 12, c));
        int pv = dp(c, 13);
        b.setPadding(dp(c, 16), pv, dp(c, 16), pv);
        b.setMinHeight(dp(c, 48)); // U05
        asButton(b, label);
        pressable(b);
        return b;
    }

    /** 次要按钮（描边） */
    public static TextView secondaryButton(Context c, String label) {
        // 「立即锁定」这类次按钮是直接压在背景上的，
        // 原来透明底 + 深灰边压在浅紫上还行，现在底部压深了就糊。
        // 改成一层淡白纱 + 白描边，跟气泡同一套语言，但薄很多。
        TextView b = text(c, label, 15f, TEXT_ON_BG);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x26FFFFFF});
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(c, 12));
        bg.setStroke(dp(c, 1.5f), 0x59FFFFFF);
        b.setBackground(bg);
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
        TextView b = text(c, label, 15f, TEXT);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x1A000000, 0x0D000000});
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(c, 12));
        bg.setStroke(dp(c, 1.5f), 0x664A4A58);
        b.setBackground(bg);
        int pv = dp(c, 13);
        b.setPadding(dp(c, 16), pv, dp(c, 16), pv);
        b.setMinHeight(dp(c, 48)); // U05
        asButton(b, label);
        pressable(b);
        return b;
    }

    /** 危险按钮 */
    public static TextView dangerButton(Context c, String label) {
        TextView b = text(c, label, 15f, DANGER);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundRectStroke(0x1FFFF0F0, 12, 0x59D06060, 1, c));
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

    /** 给一个 View 加上按下变暗的效果 */
    public static void pressable(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getAction()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        view.setAlpha(0.75f);
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        view.setAlpha(1f);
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
