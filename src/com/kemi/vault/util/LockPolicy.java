package com.kemi.vault.util;

/**
 * 自动锁定时间判定（纯函数，可单测；App 只负责拿当前时间与档位）。
 *
 * 两条线分开算，别混：
 *   - 离开线：整个 APP 退到后台的时刻 backgroundedAt，离开时长
 *     达到档位秒数就该重新验证。档位 0 = 每次离开都要验证
 *     （只要真退过后台就到期）；档位 -1 = 不按离开算
 *     （仅重启/从不）。
 *   - 闲置线：前台最后一次操作时刻 lastActiveAt，闲置达到档位
 *     秒数就锁。档位 <=0 不做前台闲置锁（每次离开档靠离开线，
 *     仅重启/从不本来就不锁）。
 *
 * 星语 B1 的教训：判定本身没错，错在 Autofill 认证页只在
 * onCreate 查一次。调用方必须在真正交出明文之前复查 canFill，
 * 不能拿页面打开那一刻的结论用到点击那一刻。
 */
public final class LockPolicy {

    private LockPolicy() {
    }

    /** 离开后台是否已到期（该重新验证） */
    public static boolean isBackgroundDue(int delaySeconds,
                                          long backgroundedAtMs,
                                          long nowMs) {
        if (delaySeconds < 0 || backgroundedAtMs <= 0) return false;
        long elapsed = (nowMs - backgroundedAtMs) / 1000L;
        return elapsed >= delaySeconds;
    }

    /** 前台闲置是否已到期（该自动锁定） */
    public static boolean isIdleDue(int delaySeconds,
                                    long lastActiveAtMs,
                                    long nowMs) {
        if (delaySeconds <= 0 || lastActiveAtMs <= 0) return false;
        long elapsed = (nowMs - lastActiveAtMs) / 1000L;
        return elapsed >= delaySeconds;
    }

    /**
     * 此刻能不能把明文交出去（Autofill 回填的最后一道闸）：
     * 库得开着，且离开线、闲置线都没到期。
     */
    /**
     * 解锁失败限流等待秒数（星T6 纯函数，Prefs 委托）：
     * 连错 5 次起 2/4/8…递增，上限 60 秒。
     */
    public static int unlockWaitSeconds(int failCount, long elapsedSec) {
        if (failCount < 5) return 0;
        int wait = 1 << Math.min(failCount - 4, 6);
        if (wait > 60) wait = 60;
        long left = wait - elapsedSec;
        return left > 0 ? (int) left : 0;
    }

    /**
     * 老 autoLockSeconds -> 验证时机档位（星T6 纯函数）：
     * 返回值与 Prefs.REAUTH_* 常量同值（0每次/1=30s/2=1m/
     * 3=5m/4仅重启/5从不），Prefs 委托本函数。
     */
    public static int reauthModeFromLegacySeconds(int oldSeconds) {
        if (oldSeconds <= 0) return 5;
        if (oldSeconds <= 30) return 1;
        if (oldSeconds <= 60) return 2;
        return 3;
    }

    /**
     * 备份提醒是否到期（1.8.8 BUG-4 纯函数）：库里有条目、
     * 距上次加密导出超过 30 天（或从没导出过），且距上次
     * 提醒至少 7 天（节流，不烦人）才提醒。恰好 30 天不算，
     * 第 31 天起算，与设置页副标题「>30 天该备份了」同口径。
     */
    public static boolean backupReminderDue(long lastExportAtMs,
                                            int entryCount,
                                            long lastRemindedAtMs,
                                            long nowMs) {
        if (entryCount <= 0) return false;
        long dayMs = 86400000L;
        boolean stale = lastExportAtMs <= 0
                || nowMs - lastExportAtMs > 30L * dayMs;
        if (!stale) return false;
        return lastRemindedAtMs <= 0
                || nowMs - lastRemindedAtMs >= 7L * dayMs;
    }

    public static boolean canFill(boolean hasVault,
                                  int delaySeconds,
                                  long backgroundedAtMs,
                                  long lastActiveAtMs,
                                  long nowMs) {
        return hasVault
                && !isBackgroundDue(delaySeconds, backgroundedAtMs, nowMs)
                && !isIdleDue(delaySeconds, lastActiveAtMs, nowMs);
    }
}
