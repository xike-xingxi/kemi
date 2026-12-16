package com.kemi.vault.ui;

/**
 * 凹槽双页底栏的纯几何/形变函数（1.8.7 C4，无 android 依赖，
 * 可进纯 JVM 单测）。坐标一律 dp、View 内坐标、左上 (0,0)、
 * y 向下；底座宽 w 由实际测量派生（390dp 屏 w=354），
 * 高固定 NAV_H=56。样式几何以菜菜 5798895 最终版为准，
 * 切换动效用蒂可模板（面团形变滑动）+ 老大口径 600ms。
 */
public final class NavGeometry {

    // ---- 菜菜定稿尺寸（C4-2）----
    public static final float NAV_MARGIN_H = 18f;
    public static final float NAV_H = 56f;
    public static final float NAV_BOTTOM_MIN = 24f;
    public static final float R_END = 28f;        // = NAV_H/2
    public static final float R_BTN = 34f;        // ＋钮半径（直径 68）
    public static final float R_CRADLE = 42f;     // 凹槽半径（56 的 75%）
    public static final float R_FILLET = 22f;     // 凹槽与顶边外切过渡
    public static final float INSET = 6.5f;       // 选中块法向内缩
    public static final float X_STOP_RATIO = 0.421f;

    // ---- 蒂可动效模板参数（老大口径：600ms 面团丝滑）----
    /** 全程切换时长；连点反向按剩余距离等比缩短（见 reverseDurationMs） */
    public static final int DURATION_MS = 600;
    /** 减动效时页面淡入时长（C4-8 硬约束） */
    public static final int REDUCED_FADE_MS = 160;
    /**
     * 中段腰高（具名可调常量）。菜菜 C4.6 写 7.5dp，但按其
     * 内腔几何（选中块凹槽半径 48.5、下界 49.5）中心腰高
     * 只有 1.0dp，近乎断开，与「面团丝滑、两头鼓中间细」
     * 观感冲突（REQ §3 冲突 #8）。取 12dp：约为选中块高
     * 43dp 的 28%，细得明显但不断开，钻过凹槽时仍是一整块
     * 面团；中段肚底 y=47.35（压扁 10% 后），腰顶
     * y=47.35-12=35.35，仍在＋钮底（y=34）下方 1.35dp，
     * 不与圆钮重叠。真机嫌粗/细只改这一处。
     */
    public static final float WAIST_H_DP = 12f;
    /** 前缘领先/后缘跟进的相位差幅度（中段拉长约 33%） */
    public static final float PHASE_LEAD = 0.12f;
    /** 中段压扁幅度（蒂可模板 10%） */
    public static final float SQUASH = 0.10f;
    /** 落点回弹收形幅度，上限 2%（老大口径） */
    public static final float REBOUND_MAX = 0.02f;

    private NavGeometry() {}

    /** 凹槽打断顶边的半宽 dx=sqrt((42+22)^2-22^2)=sqrt(64^2-22^2) */
    public static double filletDx() {
        double sum = R_CRADLE + R_FILLET;
        return Math.sqrt(sum * sum - R_FILLET * R_FILLET);
    }

    /** 底座凹槽切点相对 cx 的横偏移 60.1*42/64 */
    public static double cradleTangentDx() {
        return filletDx() * R_CRADLE / (R_CRADLE + R_FILLET);
    }

    /** 底座凹槽切点 y：22*42/64 */
    public static double cradleTangentY() {
        return R_FILLET * R_CRADLE / (R_CRADLE + R_FILLET);
    }

    /** 选中块凹槽半径（内缩放大）48.5 */
    public static float selectedCradleR() {
        return R_CRADLE + INSET;
    }

    /** 选中块 fillet 半径 15.5 */
    public static float selectedFilletR() {
        return R_FILLET - INSET;
    }

    /** 选中块切点相对 cx 横偏移 60.1*48.5/64 */
    public static double selectedTangentDx() {
        return filletDx() * selectedCradleR() / (R_CRADLE + R_FILLET);
    }

    /** 选中块切点 y：22*48.5/64 */
    public static double selectedTangentY() {
        return R_FILLET * selectedCradleR() / (R_CRADLE + R_FILLET);
    }

    /** 选中块内侧止点 X_STOP=0.421*w（390 屏 w=354 时 ≈149） */
    public static float xStop(float w) {
        return X_STOP_RATIO * w;
    }

    /** 槽底距底座底的通道高：56-42=14 */
    public static float cradleChannelH() {
        return NAV_H - R_CRADLE;
    }

    /** 可读区中心 x：side 0=密码本（左），1=设置（右） */
    public static float readableCenter(float w, int side) {
        float stop = xStop(w);
        return side == 0 ? stop / 2f : w - stop / 2f;
    }

    /**
     * 底座顶边在 x 处的 y（自查三条的函数版）：
     * x=cx 时 y=42（槽底）；x=cx±39.4 时 y=14.4（切点）；
     * x=cx±60.1 时 y=0（fillet 接回顶边）。
     */
    public static float barTopY(float x, float w) {
        float cx = w / 2f;
        double adx = Math.abs(x - cx);
        double dx = filletDx();
        if (adx >= dx) return 0f;
        double tanDx = cradleTangentDx();
        if (adx <= tanDx) {
            // 凹槽圆弧：圆心 (cx,0)、r=42
            return (float) Math.sqrt(Math.max(0,
                    R_CRADLE * R_CRADLE - adx * adx));
        }
        // fillet 圆弧：圆心 (cx±dx,22)、r=22，上半弧
        double fx = dx - adx;
        return (float) (R_FILLET - Math.sqrt(Math.max(0,
                R_FILLET * R_FILLET - fx * fx)));
    }

    /**
     * 选中块内腔顶边在 x 处的 y（静态选中块口径）：
     * 顶边 6.5 → fillet（r=15.5）→ 凹槽弧（r=48.5）。
     * 中心 y=48.5、下界 49.5，腰高只有 1.0dp——这正是
     * REQ §3 冲突 #8 的矛盾源，动效不直接用这条弧过中心，
     * 见 cavityTopY(x,w,p) 的浅弧腰部。
     */
    public static float cavityTopY(float x, float w) {
        float cx = w / 2f;
        double adx = Math.abs(x - cx);
        double dx = filletDx();
        if (adx >= dx) return INSET;
        double tanDx = selectedTangentDx();
        if (adx <= tanDx) {
            double r = selectedCradleR();
            return (float) Math.sqrt(Math.max(0, r * r - adx * adx));
        }
        double fx = dx - adx;
        double r = selectedFilletR();
        return (float) (R_FILLET - Math.sqrt(Math.max(0, r * r - fx * fx)));
    }

    /**
     * 动效中的顶边：凹槽区把内腔弧混向一条浅弧——浅弧过
     * 两侧切点 (cx±45.5,16.7)、中心顶 = 肚底-WAIST_H_DP，
     * 保证中段腰高恒为 WAIST_H_DP（12dp）且腰顶是贴合
     * 凹口的弧、不是平台。混合权重随 sin(πp) 隆起：
     * 静止两端权重 0（顶边=静态内腔弧，与定稿路径衔接），
     * 中段权重 1（完整浅弧腰）。fillet 区不混，切点连续。
     */
    public static float cavityTopY(float x, float w, float p) {
        float base = cavityTopY(x, w);
        float cx = w / 2f;
        double adx = Math.abs(x - cx);
        if (adx > selectedTangentDx()) return base;
        double blend = 1.0 - Math.pow(1.0 - Math.sin(Math.PI * clamp01(p)), 2);
        if (blend <= 0) return base;
        float bellyBottom = NAV_H / 2f
                + (NAV_H / 2f - INSET) * bellyHeightScale(p);
        double capTop = bellyBottom - WAIST_H_DP;
        double tanDx = selectedTangentDx();
        double tanY = selectedTangentY();
        // 过切点与 (cx,capTop) 的圆：圆心 (cx,cy0)
        double cy0 = (capTop * capTop - tanDx * tanDx - tanY * tanY)
                / (2 * (capTop - tanY));
        double rw = capTop - cy0;
        double shallow = cy0 + Math.sqrt(Math.max(0, rw * rw - adx * adx));
        return (float) (base * (1 - blend) + shallow * blend);
    }

    // ---- 动效插值（蒂可模板，600ms）----

    /**
     * 缓动曲线 cubic-bezier(0.65,0,0.35,1)：慢起、快过中间、
     * 慢落点，两端导数为 0，比 easeInOutCubic 更丝滑且对称，
     * 连点反向时速度衔接不跳。纯函数二分求解贝塞尔参数。
     */
    public static float ease(float t) {
        t = clamp01(t);
        if (t == 0f || t == 1f) return t;
        double lo = 0, hi = 1, u = t;
        for (int i = 0; i < 24; i++) {
            u = (lo + hi) / 2;
            double x = bezier(u, 0.65, 0.35);
            if (x < t) lo = u; else hi = u;
        }
        return (float) bezier(u, 0.0, 1.0);
    }

    private static double bezier(double u, double c1, double c2) {
        double v = 1 - u;
        return 3 * v * v * u * c1 + 3 * v * u * u * c2 + u * u * u;
    }

    /**
     * 形变进度 p（0=密码本选中，1=设置选中，已缓动）下的
     * 选中块区间 [L,R]：前缘领先、后缘跟进，中段拉长；
     * 落点前 20% 有 ≤2% 的回弹收形（区间先微收再 settle
     * 到静止位，不越过 INSET 内缩界）。
     * 返回 float[]{L, R}（dp，View 内坐标）。
     */
    public static float[] flowInterval(float w, float p) {
        p = clamp01(p);
        float stop = xStop(w);
        float l0 = INSET, r0 = stop;
        float l1 = w - stop, r1 = w - INSET;
        double lead = PHASE_LEAD * Math.sin(Math.PI * p);
        float pFront = clamp01((float) (p + lead));
        float pBack = clamp01((float) (p - lead));
        // 左→右时右缘是前缘、左缘是后缘；p 反向减小即原路
        // 退回，连点反向不跳帧（同一条形变轨迹往返）。
        float left = lerp(l0, l1, pBack);
        float right = lerp(r0, r1, pFront);
        float rebound = landingRebound(p);
        if (rebound > 0f) {
            float c = (left + right) / 2f;
            float half = (right - left) / 2f * (1f - rebound);
            left = c - half;
            right = c + half;
        }
        return new float[]{left, right};
    }

    /**
     * 落点回弹：p∈[0.8,1]（及对称的 [0,0.2] 回左落点）内
     * 正弦隆起，峰值 REBOUND_MAX=2%，两端为 0。
     */
    public static float landingRebound(float p) {
        p = clamp01(p);
        double local;
        if (p > 0.8f) local = (p - 0.8) / 0.2;
        else if (p < 0.2f) local = (0.2 - p) / 0.2;
        else return 0f;
        if (local <= 0.001 || local >= 0.999) return 0f;
        return (float) (REBOUND_MAX * Math.sin(Math.PI * local));
    }

    /**
     * 两肚高度缩放：中段压扁 SQUASH=10%（液体感），落点
     * 回弹 +≤2% 收形，静止两端恒为 1。
     */
    public static float bellyHeightScale(float p) {
        p = clamp01(p);
        double squash = SQUASH * Math.sin(Math.PI * p);
        return (float) (1.0 - squash + landingRebound(p));
    }

    /** 左端圆度：静止左选中=1（外侧半圆），右选中=0（内侧斜坡） */
    public static float leftRoundness(float p) {
        return 1f - clamp01(p);
    }

    /** 右端圆度：与左端互补 */
    public static float rightRoundness(float p) {
        return clamp01(p);
    }

    /**
     * 采样选中块上下边界（动效逐帧重画用）：在区间 [L,R]
     * 上均匀采 n 点，返回 float[n][2] 的 {x, yTop} 与
     * 对应 yBottom 由 bottomYAt 同 x 算。顶边 = 内腔顶边
     * （含腰部封顶）与两端圆头/斜坡的合成；两肚压扁只
     * 作用于肚顶/肚底，不压腰（腰高恒 WAIST_H_DP）。
     */
    public static float topYAt(float x, float w, float p) {
        float[] lr = flowInterval(w, p);
        return topYAt(x, w, p, lr[0], lr[1]);
    }

    static float topYAt(float x, float w, float p, float left, float right) {
        float scale = bellyHeightScale(p);
        float bellyTop = NAV_H / 2f - (NAV_H / 2f - INSET) * scale;
        float y = Math.max(bellyTop, cavityTopY(x, w, p));
        // 两端合成：圆头时顶边向中线收（半圆），斜坡时顶边
        // 保持内腔弧线（静止内侧形态），按圆度插值。
        float rEnd = (NAV_H / 2f - INSET) * scale;
        y = Math.max(y, endTopY(x - left, rEnd, leftRoundness(p)));
        y = Math.max(y, endTopY(right - x, rEnd, rightRoundness(p)));
        return y;
    }

    public static float bottomYAt(float x, float w, float p) {
        float[] lr = flowInterval(w, p);
        return bottomYAt(x, w, p, lr[0], lr[1]);
    }

    static float bottomYAt(float x, float w, float p, float left, float right) {
        float scale = bellyHeightScale(p);
        float bellyBottom = NAV_H / 2f + (NAV_H / 2f - INSET) * scale;
        float y = bellyBottom;
        float rEnd = (NAV_H / 2f - INSET) * scale;
        y = Math.min(y, endBottomY(x - left, rEnd, leftRoundness(p), w, p, x));
        y = Math.min(y, endBottomY(right - x, rEnd, rightRoundness(p), w, p, x));
        // 底边不许越过顶边（斜坡尖端两边相接闭合）
        float top = topYAt(x, w, p, left, right);
        return Math.max(y, top);
    }

    /** 距端点 d 处圆头顶边 y；圆度 0 时不约束（返回 -inf 语义用 0） */
    private static float endTopY(float d, float rEnd, float roundness) {
        if (roundness <= 0f || d >= rEnd) return 0f;
        d = Math.max(0f, d);
        double dy = Math.sqrt(Math.max(0,
                (double) rEnd * rEnd - (rEnd - d) * (rEnd - d)));
        float roundY = (float) (NAV_H / 2f - dy);
        // 圆度插值：0=顶边平直（bellyTop 由外层 max 兜底），
        // 1=完整半圆。中间值是面团肚的半圆头。
        float flatY = NAV_H / 2f - rEnd;
        return lerp(flatY, roundY, roundness);
    }

    /**
     * 距端点 d 处底边 y：圆头时向中线收；内侧端（圆度 0）
     * 在最后 14dp 内底边平滑升向顶边但不闭合到尖点
     * （1.9.4 收圆）：端点处底边停在顶-底间距 45% 处，
     * 与顶边之间留约 4.4dp 钝端，采样路径的竖直端段
     * + quadTo 平滑读作圆润鼻端，与静止 cubic 收圆
     * 衔接，落点不 snap 出尖角。旧版最后 8dp 以
     * pow(d/8,0.65) 升到顶边闭合，端点导数无穷大，
     * 形变近落点帧与静止态同为尖角尾巴。smoothstep
     * 两端导数为 0，底边接回肚底无折角。
     */
    private static float endBottomY(float d, float rEnd, float roundness,
                                    float w, float p, float x) {
        d = Math.max(0f, d);
        float bellyBottom = NAV_H / 2f + rEnd;
        float y = bellyBottom;
        if (d < rEnd && roundness > 0f) {
            double dy = Math.sqrt(Math.max(0,
                    (double) rEnd * rEnd - (rEnd - d) * (rEnd - d)));
            float roundY = (float) (NAV_H / 2f + dy);
            y = Math.min(y, lerp(bellyBottom, roundY, roundness));
        }
        if (d < 14f) {
            float top = Math.max(NAV_H / 2f - rEnd, cavityTopY(x, w, p));
            float t = d / 14f;
            float smooth = t * t * (3f - 2f * t);
            float slopeY = top + (bellyBottom - top)
                    * (0.45f + 0.55f * smooth);
            y = Math.min(y, lerp(slopeY, bellyBottom, roundness));
        }
        return y;
    }

    /** 中段腰高实测（p=0.5、x=cx 处底-顶），单测断言用 */
    public static float waistHeightAtMid(float w) {
        float cx = w / 2f;
        return bottomYAt(cx, w, 0.5f) - topYAt(cx, w, 0.5f);
    }

    /**
     * 连点反向时长：按剩余距离等比缩短 600ms 全程，
     * 下限 180ms 免得近距离反向快得看不见形变。
     */
    public static int reverseDurationMs(float fromP, float toP) {
        float dist = Math.abs(clamp01(toP) - clamp01(fromP));
        return Math.max(180, Math.round(DURATION_MS * dist));
    }

    /** 底边距屏底：max(24dp, 系统栏 inset + 8dp)（C4-2/C4-9） */
    public static float bottomMarginDp(float insetBottomDp) {
        return Math.max(NAV_BOTTOM_MIN, insetBottomDp + 8f);
    }

    /**
     * 列表/空卡底留白（C5）：屏高 − (底座顶边 − 34) + 8，
     * 390×844 屏 = 844−(764−34)+8 = 122。inset 变大时
     * 底座上移、留白等量增加，公式随 bottomMargin 派生：
     * 留白 = bottomMargin + NAV_H + R_BTN + 8。
     * （24+56+34+8=122，与定稿一致。）
     */
    public static float contentBottomPadDp(float insetBottomDp) {
        return bottomMarginDp(insetBottomDp) + NAV_H + R_BTN + 8f;
    }

    static float clamp01(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
