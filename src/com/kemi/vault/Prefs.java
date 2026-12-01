package com.kemi.vault;

import android.content.Context;
import android.content.SharedPreferences;

/** 非敏感的设置项存在这里。敏感的东西一律进加密库。 */
public final class Prefs {
    private static final String FILE = "prefs";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------------- 验证时机 ----------------
    //
    // 定义「什么时候需要重新输主密码 / 验指纹」。
    //
    // 用一套新的 key（reauthMode），不再复用老的 autoLockSeconds。
    // 老 key 的语义是「多少秒后自动锁」，0 表示关；新语义里 0 是「每次离开都验证」，
    // 直接改会导致老用户的设置被误读成最严的那档。

    /** 每次离开 APP 就要验证 */
    public static final int REAUTH_EVERY_TIME = 0;
    /** 离开 30 秒后 */
    public static final int REAUTH_30S = 1;
    /** 离开 1 分钟后 */
    public static final int REAUTH_1M = 2;
    /** 离开 5 分钟后 */
    public static final int REAUTH_5M = 3;
    /** 只在 APP 进程重启后验证（切后台不锁） */
    public static final int REAUTH_RESTART_ONLY = 4;
    /** 从不主动验证 */
    public static final int REAUTH_NEVER = 5;

    public static int getReauthMode(Context c) {
        // 老版本没这个 key，按原来「自动锁定」的秒数折算过去，
        // 别让宝宝升级后行为突变
        if (!sp(c).contains("reauthMode")) {
            int old = sp(c).getInt("autoLockSeconds", 120);
            if (old <= 0) return REAUTH_NEVER;
            if (old <= 30) return REAUTH_30S;
            if (old <= 60) return REAUTH_1M;
            return REAUTH_5M;
        }
        return sp(c).getInt("reauthMode", REAUTH_1M);
    }

    public static void setReauthMode(Context c, int mode) {
        sp(c).edit().putInt("reauthMode", mode).apply();
    }

    /** 这个模式对应的等待秒数；不按秒算的模式返回 -1 */
    public static int reauthDelaySeconds(int mode) {
        switch (mode) {
            case REAUTH_EVERY_TIME: return 0;
            case REAUTH_30S: return 30;
            case REAUTH_1M: return 60;
            case REAUTH_5M: return 300;
            default: return -1;
        }
    }

    public static String reauthModeName(Context c, int mode) {
        switch (mode) {
            case REAUTH_EVERY_TIME: return "每次离开都验证";
            case REAUTH_30S: return "离开 30 秒后";
            case REAUTH_1M: return "离开 1 分钟后";
            case REAUTH_5M: return "离开 5 分钟后";
            case REAUTH_RESTART_ONLY: return "仅重启 APP 后";
            case REAUTH_NEVER: return "从不";
            default: return "离开 1 分钟后";
        }
    }

    public static boolean isClipboardClearEnabled(Context c) {
        return sp(c).getBoolean("clipClear", true);
    }

    public static void setClipboardClearEnabled(Context c, boolean b) {
        sp(c).edit().putBoolean("clipClear", b).apply();
    }

    public static int getClipboardClearSeconds(Context c) {
        return sp(c).getInt("clipClearSec", 30);
    }

    public static void setClipboardClearSeconds(Context c, int s) {
        sp(c).edit().putInt("clipClearSec", s).apply();
    }

    /** 背景样式（Wallpaper 里那几种），全 APP 共用 */
    public static int getWallpaper(Context c) {
        return sp(c).getInt("wallpaper", 0);
    }

    public static void setWallpaper(Context c, int kind) {
        sp(c).edit().putInt("wallpaper", kind).apply();
    }

    // ---------------- 解锁失败限流 ----------------
    //
    // PBKDF2 本身约 0.5 秒是第一层刹车；这里再记连续失败次数，
    // 解锁页据此做递增等待，抬高「借到手机连猜」的门槛。

    /** 连续输错主密码的次数（成功一次清零） */
    public static int getUnlockFailCount(Context c) {
        return sp(c).getInt("unlockFailCount", 0);
    }

    /** 最近一次输错的时间戳（毫秒） */
    public static long getUnlockFailAt(Context c) {
        return sp(c).getLong("unlockFailAt", 0L);
    }

    public static void recordUnlockFail(Context c) {
        sp(c).edit()
                .putInt("unlockFailCount", getUnlockFailCount(c) + 1)
                .putLong("unlockFailAt", System.currentTimeMillis())
                .apply();
    }

    public static void resetUnlockFails(Context c) {
        sp(c).edit().remove("unlockFailCount").remove("unlockFailAt").apply();
    }

    /**
     * 现在还要等多少秒才能再试。连错不到 5 次不等待；
     * 之后 2、4、8…秒递增，封顶 60 秒。
     */
    public static int unlockWaitSeconds(Context c) {
        int n = getUnlockFailCount(c);
        if (n < 5) return 0;
        int wait = 1 << Math.min(n - 4, 6);   // 5 次起 2 秒，之后翻倍，最大 64
        if (wait > 60) wait = 60;
        long elapsed = (System.currentTimeMillis() - getUnlockFailAt(c)) / 1000L;
        long left = wait - elapsed;
        return left > 0 ? (int) left : 0;
    }

    /** 上次导出/导入的目录提示 */
    public static String getLastDir(Context c) {
        return sp(c).getString("lastDir", null);
    }

    public static void setLastDir(Context c, String p) {
        sp(c).edit().putString("lastDir", p).apply();
    }
}
