package com.kemi.vault;

import android.app.Application;
import com.kemi.vault.data.Vault;

/**
 * 全局持有当前解锁的库，以及自动锁定的计时。
 *
 * 库放在这里而不是每个 Activity 各拿一份，
 * 是为了锁定时能一句话把全应用的明文清干净。
 */
public class App extends Application {

    private static App instance;
    private Vault vault;
    /** 上次整个 APP 退到后台的时间 */
    private long backgroundedAt = 0L;
    /** 当前有几层界面在前台。0 = APP 整体在后台 */
    private int startedCount = 0;
    /** 已经因为「离开太久」锁过一次，避免重复锁 */
    private boolean lockedByBackground = false;

    public static App get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        registerActivityLifecycleCallbacks(new LifecycleWatcher());
    }

    /**
     * 统一盯住前后台切换。
     *
     * 为什么不继续让每个 Activity 自己在 onPause/onResume 里记时间：
     * 之前 EditActivity 就漏了没调 onEnterBackground，编辑条目时切后台，
     * 回来居然不用验证。页面一多必漏，所以改成全局监听，一次到位。
     *
     * 关键点：不看「某个 Activity 是否暂停」，而看「还有没有 Activity 在前台」。
     * 这样从主界面跳设置页不会被误判成离开 APP。
     */
    private class LifecycleWatcher implements ActivityLifecycleCallbacks {
        @Override
        public void onActivityStarted(android.app.Activity activity) {
            startedCount++;
        }

        @Override
        public void onActivityStopped(android.app.Activity activity) {
            startedCount--;
            if (startedCount <= 0) {
                startedCount = 0;
                // 真的整个 APP 退到后台了
                backgroundedAt = System.currentTimeMillis();
            }
        }

        @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
        @Override public void onActivityResumed(android.app.Activity a) {}
        @Override public void onActivityPaused(android.app.Activity a) {}
        @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
        @Override public void onActivityDestroyed(android.app.Activity a) {}
    }

    /**
     * 回到前台时该不该重新验证。
     *
     * @return true 表示已经把库锁掉了，调用方应该跳去解锁页
     */
    public boolean requireReauthIfNeeded() {
        int mode = Prefs.getReauthMode(this);

        // 「仅重启」和「从不」：切后台回来不锁。
        // 这里顺手把时间戳清了：否则它会一直积着，
        // 万一用户之后改成「离开 30 秒验证」，一回来就被立刻锁——很莫名。
        if (mode == Prefs.REAUTH_RESTART_ONLY || mode == Prefs.REAUTH_NEVER) {
            backgroundedAt = 0L;
            lockedByBackground = false;
            return false;
        }

        if (backgroundedAt <= 0 || vault == null) {
            return false;
        }

        int delay = Prefs.reauthDelaySeconds(mode);
        long elapsed = (System.currentTimeMillis() - backgroundedAt) / 1000L;

        if (delay >= 0 && elapsed >= delay) {
            lock();
            backgroundedAt = 0L;
            lockedByBackground = true;
            return true;
        }
        return false;
    }

    public Vault getVault() {
        return vault;
    }

    public void setVault(Vault v) {
        this.vault = v;
        // 刚验证完进来，把「离开时刻」清掉。
        // 不清的话，跳主界面时 requireReauthIfNeeded 会拿旧时间戳算一遍，
        // 立刻又把库锁回去，变成解锁→跳转→再锁的死循环。
        this.backgroundedAt = 0L;
        this.lockedByBackground = false;
    }

    public boolean hasVault() {
        return vault != null && vault.isUnlocked();
    }

    /** 锁定并清空 */
    public void lock() {
        if (vault != null) {
            vault.lock();
            vault = null;
        }
    }

    /**
     * 老接口，留着给已有调用点。
     * 真正的前后台判断已经交给 LifecycleWatcher，这里不再记时间，
     * 免得两套逻辑打架。
     */
    @Deprecated
    public void onEnterBackground() {
        // 由 ActivityLifecycleCallbacks 统一处理
    }

    /** 老接口：改成走新逻辑 */
    @Deprecated
    public boolean onEnterForeground() {
        return requireReauthIfNeeded();
    }
}
