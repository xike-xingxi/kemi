package com.kemi.vault;

import com.kemi.vault.ui.NavGeometry;

/**
 * 1.8.7 C4 凹槽底栏几何/形变纯函数单测（L-7）：
 * 菜菜 5798895 几何断言（dx/切点/槽底通道/X_STOP）
 * + 蒂可模板动效（600ms/缓动/腰高/拉伸压扁/回弹/反向）。
 */
public class NavGeometryTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }
    static boolean near(double a, double b, double eps) {
        return Math.abs(a - b) <= eps;
    }

    public static void main(String[] a) {
        float w = 354f; // 390dp 屏底座宽
        float cx = w / 2f;

        // ---- 菜菜几何自查三条 ----
        check("C4 dx=60.1", near(NavGeometry.filletDx(), 60.1, 0.05));
        check("C4 切点横偏移 39.4",
                near(NavGeometry.cradleTangentDx(), 39.4, 0.05));
        check("C4 切点 y=14.4",
                near(NavGeometry.cradleTangentY(), 14.4, 0.05));
        check("C4 选中切点横偏移 45.5",
                near(NavGeometry.selectedTangentDx(), 45.5, 0.05));
        check("C4 选中切点 y=16.7",
                near(NavGeometry.selectedTangentY(), 16.7, 0.05));
        check("C4 X_STOP=149@390屏", near(NavGeometry.xStop(w), 149, 0.1));
        check("C4 槽底通道 14dp",
                near(NavGeometry.cradleChannelH(), 14, 0.001));
        check("C4 自查 x=cx 顶边 y=42",
                near(NavGeometry.barTopY(cx, w), 42, 0.05));
        check("C4 自查 x=cx-39.4 顶边 y=14.4",
                near(NavGeometry.barTopY(cx - 39.44f, w), 14.4, 0.1));
        check("C4 自查 x=cx+60.1 顶边 y=0",
                near(NavGeometry.barTopY(cx + 60.1f, w), 0, 0.05));
        check("C4 可读区中心左 74.5",
                near(NavGeometry.readableCenter(w, 0), 74.5, 0.1));
        check("C4 可读区中心右 w-74.5",
                near(NavGeometry.readableCenter(w, 1), w - 74.5, 0.1));
        check("C4 内腔中心 y=48.5（冲突#8 的 1.0dp 腰源头）",
                near(NavGeometry.cavityTopY(cx, w), 48.5, 0.05));
        check("C4 选中块 X_STOP 处 y=39.6",
                near(NavGeometry.cavityTopY(NavGeometry.xStop(w), w),
                        39.6, 0.1));

        // ---- C5 留白公式 ----
        check("C5 内容底留白 122dp（inset=0）",
                near(NavGeometry.contentBottomPadDp(0), 122, 0.001));
        check("C5 底边距 max(24,inset+8)",
                near(NavGeometry.bottomMarginDp(0), 24, 0.001)
                        && near(NavGeometry.bottomMarginDp(30), 38, 0.001));
        check("C5 inset 变大留白等量增加",
                near(NavGeometry.contentBottomPadDp(30), 136, 0.001));

        // ---- 动效参数（老大口径）----
        check("动效时长 600ms", NavGeometry.DURATION_MS == 600);
        check("减动效淡入 160ms", NavGeometry.REDUCED_FADE_MS == 160);
        check("腰高常量 12dp（10-14 量级）",
                NavGeometry.WAIST_H_DP >= 10 && NavGeometry.WAIST_H_DP <= 14);
        check("中段腰高实测=12dp",
                near(NavGeometry.waistHeightAtMid(w), 12, 0.05));

        // ---- 缓动 cubic-bezier(0.65,0,0.35,1) ----
        check("缓动端点 0/1", NavGeometry.ease(0) == 0
                && NavGeometry.ease(1) == 1);
        check("缓动中点 0.5（对称曲线）",
                near(NavGeometry.ease(0.5f), 0.5, 0.001));
        check("缓动慢起：ease(0.25)<0.25",
                NavGeometry.ease(0.25f) < 0.25f);
        check("缓动慢落：ease(0.75)>0.75",
                NavGeometry.ease(0.75f) > 0.75f);
        boolean mono = true;
        float prev = -1;
        for (int i = 0; i <= 20; i++) {
            float e = NavGeometry.ease(i / 20f);
            if (e < prev) mono = false;
            prev = e;
        }
        check("缓动单调不回头", mono);

        // ---- 面团形变区间 ----
        float[] rest0 = NavGeometry.flowInterval(w, 0f);
        float[] rest1 = NavGeometry.flowInterval(w, 1f);
        float[] mid = NavGeometry.flowInterval(w, 0.5f);
        check("静止左区间 [6.5,149]",
                near(rest0[0], 6.5, 0.01) && near(rest0[1], 149, 0.1));
        check("静止右区间镜像 [205,347.5]",
                near(rest1[0], 205, 0.1) && near(rest1[1], 347.5, 0.01));
        float restW = rest0[1] - rest0[0];
        float midW = mid[1] - mid[0];
        check("中段拉长约 33%（面团）",
                midW > restW * 1.25f && midW < restW * 1.45f);
        check("中段区间跨过中心（两头鼓）",
                mid[0] < cx && mid[1] > cx);
        check("形变不越 inset 界",
                mid[0] >= NavGeometry.INSET
                        && mid[1] <= w - NavGeometry.INSET);
        check("中段压扁 10%",
                near(NavGeometry.bellyHeightScale(0.5f), 0.90, 0.001));
        check("静止两端高度缩放=1",
                near(NavGeometry.bellyHeightScale(0f), 1, 0.001)
                        && near(NavGeometry.bellyHeightScale(1f), 1, 0.001));
        check("落点回弹峰值≤2%",
                NavGeometry.landingRebound(0.9f) <= 0.02f
                        && NavGeometry.landingRebound(0.9f) > 0.015f);
        check("回弹两端为 0",
                NavGeometry.landingRebound(0f) == 0
                        && NavGeometry.landingRebound(1f) == 0
                        && NavGeometry.landingRebound(0.5f) == 0);
        check("圆度互补：左静止左圆右坡、右静止反之",
                NavGeometry.leftRoundness(0) == 1
                        && NavGeometry.rightRoundness(0) == 0
                        && NavGeometry.leftRoundness(1) == 0
                        && NavGeometry.rightRoundness(1) == 1);

        // ---- 上下边界健全性（全程采样不翻转/不 NaN）----
        boolean sane = true;
        for (int pi = 0; pi <= 10; pi++) {
            float p = pi / 10f;
            float[] lr = NavGeometry.flowInterval(w, p);
            for (int i = 0; i <= 40; i++) {
                float x = lr[0] + (lr[1] - lr[0]) * i / 40f;
                float top = NavGeometry.topYAt(x, w, p);
                float bot = NavGeometry.bottomYAt(x, w, p);
                if (Float.isNaN(top) || Float.isNaN(bot)
                        || bot < top - 0.01f
                        || top < 0 || bot > NavGeometry.NAV_H) {
                    sane = false;
                }
            }
        }
        check("全程边界不翻转/不越界/无 NaN", sane);
        check("腰顶不与＋钮重叠（腰顶 y>钮底 34）",
                NavGeometry.topYAt(cx, w, 0.5f) > NavGeometry.R_BTN);

        // ---- 1.9.4 内侧端收圆（去尖角尾巴）----
        float stopX = NavGeometry.xStop(w);
        float endTop = NavGeometry.topYAt(stopX, w, 0f);
        float endBot = NavGeometry.bottomYAt(stopX, w, 0f);
        check("1.9.4 静止内侧端钝端不闭尖（端高>3dp）",
                endBot - endTop > 3f);
        check("1.9.4 内侧端 14dp 外底边回肚底 49.5",
                near(NavGeometry.bottomYAt(stopX - 14f, w, 0f),
                        49.5, 0.05));
        float[] lrNear = NavGeometry.flowInterval(w, 0.02f);
        check("1.9.4 近落点帧内侧端不闭尖",
                NavGeometry.bottomYAt(lrNear[1], w, 0.02f)
                        - NavGeometry.topYAt(lrNear[1], w, 0.02f) > 2f);
        float[] lrNearR = NavGeometry.flowInterval(w, 0.98f);
        check("1.9.4 右落点近帧内侧端不闭尖",
                NavGeometry.bottomYAt(lrNearR[0], w, 0.98f)
                        - NavGeometry.topYAt(lrNearR[0], w, 0.98f) > 2f);

        // ---- 连点反向时长 ----
        check("全程反向 600ms",
                NavGeometry.reverseDurationMs(0f, 1f) == 600);
        check("半程反向 300ms",
                NavGeometry.reverseDurationMs(0.5f, 0f) == 300);
        check("近距离反向下限 180ms",
                NavGeometry.reverseDurationMs(0.95f, 1f) == 180);

        System.out.println("===== NavGeometryTest: " + passed
                + " 通过 / " + failed + " 失败 =====");
        if (failed > 0) System.exit(1);
    }
}
