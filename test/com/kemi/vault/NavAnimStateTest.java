package com.kemi.vault;

import com.kemi.vault.ui.NavAnimState;
import com.kemi.vault.ui.NavGeometry;

/**
 * 1.8.7 C4-8 底栏动画状态机单测（复核 B1/B2 补修）：
 * 去程/回程/再去程的共享进度状态、cancel 保留当前帧、
 * 连点反向起点=当前帧、旧 token 迟到回调被拒、减动效
 * 直接落位。View 层（ValueAnimator 回调顺序、detach
 * 时机）纯 JVM 测不了，靠 NotchNavBar 的守卫代码走查；
 * 这里测的是它转发进来的全部状态决策。
 */
public class NavAnimStateTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }
    static boolean near(double a, double b, double eps) {
        return Math.abs(a - b) <= eps;
    }

    public static void main(String[] a) {
        // ---- 起点：密码本选中，共享进度 0 ----
        NavAnimState.snapTo(0);
        check("初始共享进度=0", NavAnimState.progress() == 0f);
        check("初始已在密码本侧", NavAnimState.atTarget(0)
                && !NavAnimState.needsSync(0));
        check("初始需往设置同步（去程判据）",
                NavAnimState.needsSync(1));

        // ---- 去程：密码本→设置 600ms，中途帧写共享进度 ----
        int go = NavAnimState.beginAnimation(1);
        check("去程 token 有效且目标=1", NavAnimState.isActive(go)
                && NavAnimState.activeTarget() == 1f);
        check("去程起点=当前帧 0", NavAnimState.progress() == 0f);
        check("去程帧 0.5 被接受", NavAnimState.applyFrame(go, 0.5f)
                && near(NavAnimState.progress(), 0.5, 0.0001));
        check("中途两侧都未到位", NavAnimState.needsSync(0)
                && NavAnimState.needsSync(1));
        check("去程自然结束落到 1", NavAnimState.applyEnd(go)
                && NavAnimState.progress() == 1f);
        check("到设置侧后不再需同步（重建不误播淡入判据）",
                !NavAnimState.needsSync(1));
        check("到设置侧后需往密码本同步（回程判据，B1）",
                NavAnimState.needsSync(0));

        // ---- 回程：设置→密码本滑回 ----
        int back = NavAnimState.beginAnimation(0);
        check("回程起点=1", NavAnimState.progress() == 1f
                && NavAnimState.activeTarget() == 0f);
        NavAnimState.applyFrame(back, 0.4f);
        check("回程自然结束落到 0", NavAnimState.applyEnd(back)
                && NavAnimState.progress() == 0f
                && NavAnimState.atTarget(0));

        // ---- 再去程：回程落位后共享进度不卡死，能再播 ----
        check("回程后可再去设置（不卡在 1，B1）",
                NavAnimState.needsSync(1));
        int go2 = NavAnimState.beginAnimation(1);
        NavAnimState.applyFrame(go2, 0.8f);
        check("再去程自然结束落到 1", NavAnimState.applyEnd(go2)
                && NavAnimState.progress() == 1f);

        // ---- cancel 保留当前帧（B2）：取消后 end 回调被拒 ----
        int back2 = NavAnimState.beginAnimation(0);
        NavAnimState.applyFrame(back2, 0.6f);
        NavAnimState.cancel(back2);
        check("cancel 后共享进度保留当前帧 0.6",
                near(NavAnimState.progress(), 0.6, 0.0001));
        check("cancel 触发的 end 回调被拒、不跳终点 0",
                !NavAnimState.applyEnd(back2)
                && near(NavAnimState.progress(), 0.6, 0.0001));
        check("cancel 后迟到帧被拒",
                !NavAnimState.applyFrame(back2, 0.1f)
                && near(NavAnimState.progress(), 0.6, 0.0001));
        check("cancel 后无动画在跑", !NavAnimState.isActive(back2));

        // ---- 连点反向：从当前帧出发，时长按剩余距离 ----
        float reverseFrom = NavAnimState.progress();
        int reverse = NavAnimState.beginAnimation(1);
        check("连点反向起点=当前帧 0.6（不跳端点）",
                near(reverseFrom, 0.6, 0.0001)
                && near(NavAnimState.progress(), 0.6, 0.0001));
        check("连点反向时长按剩余距离 0.4→240ms",
                NavGeometry.reverseDurationMs(reverseFrom, 1f) == 240);
        NavAnimState.applyFrame(reverse, 0.9f);
        check("连点反向自然结束落到 1",
                NavAnimState.applyEnd(reverse)
                && NavAnimState.progress() == 1f);

        // ---- 中途连点返回（去程未完就回）：当前帧反向 ----
        NavAnimState.snapTo(0);
        int go3 = NavAnimState.beginAnimation(1);
        NavAnimState.applyFrame(go3, 0.5f);
        NavAnimState.cancel(go3); // detach 取消，保留 0.5
        float backFrom = NavAnimState.progress();
        int back3 = NavAnimState.beginAnimation(0);
        check("中途连点返回起点=当前帧 0.5、时长 300ms",
                near(backFrom, 0.5, 0.0001)
                && NavGeometry.reverseDurationMs(backFrom, 0f) == 300);
        check("中途连点返回自然结束落到 0",
                NavAnimState.applyEnd(back3)
                && NavAnimState.progress() == 0f);

        // ---- 旧 token 被新动画取代：迟到回调全拒、不误伤 ----
        int stale = NavAnimState.beginAnimation(1);
        NavAnimState.applyFrame(stale, 0.4f);
        int fresh = NavAnimState.beginAnimation(0);
        check("新动画作废旧 token", !NavAnimState.isActive(stale)
                && NavAnimState.isActive(fresh));
        check("旧 token 迟到帧被拒",
                !NavAnimState.applyFrame(stale, 0.9f)
                && near(NavAnimState.progress(), 0.4, 0.0001));
        check("旧 token 迟到 end 被拒、不跳旧终点 1",
                !NavAnimState.applyEnd(stale)
                && near(NavAnimState.progress(), 0.4, 0.0001));
        NavAnimState.cancel(stale);
        check("取消旧 token 不误伤新动画",
                NavAnimState.isActive(fresh)
                && NavAnimState.applyFrame(fresh, 0.2f));
        check("新动画自然结束落到 0", NavAnimState.applyEnd(fresh)
                && NavAnimState.progress() == 0f);

        // ---- 减动效直接落位：snap 作废在跑动画 ----
        int go4 = NavAnimState.beginAnimation(1);
        NavAnimState.applyFrame(go4, 0.7f);
        NavAnimState.snapTo(1);
        check("减动效落位到 1", NavAnimState.progress() == 1f
                && NavAnimState.atTarget(1));
        check("落位后旧动画帧/end 全拒",
                !NavAnimState.applyFrame(go4, 0.2f)
                && !NavAnimState.applyEnd(go4)
                && NavAnimState.progress() == 1f);
        NavAnimState.snapTo(0);
        check("减动效回程落位到 0", NavAnimState.progress() == 0f
                && !NavAnimState.needsSync(0));

        // ---- 到位容差边界 ----
        int go5 = NavAnimState.beginAnimation(1);
        NavAnimState.applyFrame(go5, NavAnimState.EPS);
        check("容差内算已到位（不播/不淡入）",
                NavAnimState.atTarget(0) && !NavAnimState.needsSync(0));
        NavAnimState.applyFrame(go5, 0.002f);
        check("超容差需同步", NavAnimState.needsSync(0));
        NavAnimState.cancel(go5);
        check("容差外 cancel 仍保留当前帧",
                near(NavAnimState.progress(), 0.002, 0.0001));

        // ---- 帧值钳制 + 收尾复位 ----
        int go6 = NavAnimState.beginAnimation(1);
        NavAnimState.applyFrame(go6, 1.2f);
        check("帧值钳制到 1", NavAnimState.progress() == 1f);
        NavAnimState.applyEnd(go6);
        NavAnimState.snapTo(0);
        check("收尾共享进度复位 0", NavAnimState.progress() == 0f);

        System.out.println("===== NavAnimStateTest: " + passed
                + " 通过 / " + failed + " 失败 =====");
        if (failed > 0) System.exit(1);
    }
}
