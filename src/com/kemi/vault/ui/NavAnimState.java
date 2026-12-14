package com.kemi.vault.ui;

/**
 * 凹槽底栏切换动画的进程内状态机（1.8.7 C4-8，纯 Java
 * 无 android 依赖，可进纯 JVM 单测；View 层 NotchNavBar
 * 只负责把 ValueAnimator 的回调转发进来）。
 *
 * 为什么单独抽：形变进度跨 Activity 共享（密码本/设置各
 * 一个 NotchNavBar 实例），进度只能有一份权威值。旧实现
 * 把共享进度放静态字段、getProgress() 却返回实例字段，
 * Main 实例恒 0 导致回程 syncTo 永不触发、共享进度卡在
 * 1（复核 B1）；且 ValueAnimator.cancel() 会回调
 * onAnimationEnd，旧 end 监听无条件写终点，把连点反向
 * 的当前帧跳成终点（复核 B2）。本类把两件事收口：
 *
 * - progress() 永远是跨实例共享进度，实例只镜像绘制；
 * - 每次动画发一个代次 token，帧/结束回调只认当前
 *   token：cancel 后 token 作废，迟到的 end 回调被拒，
 *   共享进度保留取消那一帧，连点从当前帧反向；
 * - 新动画开始即作废旧 token（跨实例也算），旧实例
 *   还没 detach 的 animator 再写帧也写不进来。
 *
 * 全部静态：状态本就是进程级的（切页不重建列表、连点
 * 反向靠它续帧）。进程回收后回到 0，目标页 syncTo 时
 * 重新播/落位，不持久化。
 */
public final class NavAnimState {

    /** 到位容差：与目标差 ≤ 此值算已到位（不播、不淡入） */
    public static final float EPS = 0.001f;

    /** 跨 Activity 共享的形变进度 p（0=左选中 1=右选中） */
    private static float sharedProgress = 0f;
    /** 当前动画代次，0=无动画在跑 */
    private static int activeToken = 0;
    /** 当前动画的目标进度（自然结束时落到这里） */
    private static float activeTarget = 0f;
    private static int nextToken = 1;

    private NavAnimState() {}

    /** 目标页对应的进度：side 0=密码本→0，1=设置→1 */
    public static float targetOf(int side) {
        return side == 0 ? 0f : 1f;
    }

    /** 当前共享进度（所有实例读到的都是这一份） */
    public static float progress() {
        return sharedProgress;
    }

    /** 共享进度是否已在目标页（容差内） */
    public static boolean atTarget(int side) {
        return Math.abs(sharedProgress - targetOf(side)) <= EPS;
    }

    /** 是否需要往目标页同步（播动画/落位+页面淡入的判据） */
    public static boolean needsSync(int side) {
        return !atTarget(side);
    }

    /**
     * 开始一段往目标页的动画：作废旧 token（旧 animator
     * 的帧/end 回调从此被拒），返回新 token 给 View 层
     * 捕获进回调。起点即当前共享进度——连点反向时就是
     * 取消保留下来的当前帧，不跳回端点。
     */
    public static int beginAnimation(int side) {
        activeTarget = targetOf(side);
        activeToken = nextToken++;
        if (nextToken <= 0) nextToken = 1; // int 溢出兜底
        return activeToken;
    }

    /** token 是否仍是当前动画 */
    public static boolean isActive(int token) {
        return token != 0 && token == activeToken;
    }

    /** 当前动画的目标进度（无动画时无意义，配合 isActive 用） */
    public static float activeTarget() {
        return activeTarget;
    }

    /**
     * 动画帧回调：只有当前 token 能写共享进度。
     * 返回是否接受（View 层据此决定要不要重绘）。
     */
    public static boolean applyFrame(int token, float p) {
        if (!isActive(token)) return false;
        sharedProgress = p < 0f ? 0f : p > 1f ? 1f : p;
        return true;
    }

    /**
     * 动画结束回调：自然结束（token 仍当前）才落到目标
     * 进度；cancel 触发的 end 回调 token 已作废，被拒，
     * 共享进度保留取消时的当前帧（C4-8 连点硬约束）。
     */
    public static boolean applyEnd(int token) {
        if (!isActive(token)) return false;
        sharedProgress = activeTarget;
        activeToken = 0;
        return true;
    }

    /**
     * 取消当前动画：只作废 token，不动共享进度——当前帧
     * 留给目标页续播/反向。取消的不是当前 token（已被
     * 新动画取代）时什么都不做，不误伤新动画。
     */
    public static void cancel(int token) {
        if (isActive(token)) activeToken = 0;
    }

    /**
     * 直接落位到目标页（已到位清理 / 减动效直切）：
     * 作废任何在跑的动画 token，共享进度定格目标值。
     */
    public static void snapTo(int side) {
        activeToken = 0;
        sharedProgress = targetOf(side);
    }
}
