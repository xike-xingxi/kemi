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
            // 星语 B1 配套：从后台回到前台且还在宽限期内，离开
            // 时刻就此作废——前台停留改由闲置线管。不清的话它
            // 会一直积着：认证框在前台停一会儿点「填入」会被
            // 旧离开时刻误判超时，隔很久切个页面也会被陈旧
            // 时间戳突然锁掉。已到期的不清，留给各页 onResume
            // 的 requireReauthIfNeeded/认证页复查去锁。
            if (startedCount == 0 && backgroundedAt > 0 && !isReauthDue()) {
                backgroundedAt = 0L;
                lockedByBackground = false;
            }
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
        @Override public void onActivityResumed(android.app.Activity a) {
            onForegroundResumed(a);
        }
        @Override public void onActivityPaused(android.app.Activity a) {
            onForegroundPaused(a);
        }
        @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
        @Override public void onActivityDestroyed(android.app.Activity a) {
            onForegroundPaused(a);
        }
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

        if (com.kemi.vault.util.LockPolicy.isBackgroundDue(
                delay, backgroundedAt, System.currentTimeMillis())) {
            lock();
            backgroundedAt = 0L;
            lockedByBackground = true;
            return true;
        }
        return false;
    }

    /** S2：只判断是否到期、不锁库。Autofill/认证页先查它，到期按锁库处理 */
    public boolean isReauthDue() {
        if (vault == null) return false;
        int delay = Prefs.reauthDelaySeconds(Prefs.getReauthMode(this));
        return com.kemi.vault.util.LockPolicy.isBackgroundDue(
                delay, backgroundedAt, System.currentTimeMillis());
    }

    /** 前台闲置计时（S2）：页面有操作就 touch，闲置达档位自动锁 */
    private long lastActiveAt = System.currentTimeMillis();
    public void touchActivity() { lastActiveAt = System.currentTimeMillis(); }
    public boolean isIdleDue() {
        if (vault == null) return false;
        int delay = Prefs.reauthDelaySeconds(Prefs.getReauthMode(this));
        // 每次离开/仅重启/从不：前台不闲置锁（LockPolicy 内含）
        return com.kemi.vault.util.LockPolicy.isIdleDue(
                delay, lastActiveAt, System.currentTimeMillis());
    }

    /**
     * 此刻能不能把明文交出去（星语 B1）：Autofill 认证页在
     * onResume 与点「填入」时、服务侧组装回填 Dataset 前，
     * 都必须现查这一句，不许用页面打开时的旧结论。
     */
    public boolean canFillNow() {
        int delay = Prefs.reauthDelaySeconds(Prefs.getReauthMode(this));
        return com.kemi.vault.util.LockPolicy.canFill(
                hasVault(), delay, backgroundedAt, lastActiveAt,
                System.currentTimeMillis());
    }

    /**
     * B-1：页面有未保存输入时闲置锁的守卫（编辑页实现）。
     * 选「暂缓锁定」而不是「刷新计时」：刷新等于每轮再送一个完整闲置
     * 窗口，脏页面开着就永远不锁；暂缓只是推迟到保存/放弃之后，
     * 期间真有操作照样走 touchActivity 正常续命，不丢输入也不白送窗口。
     */
    public interface IdleLockGuard {
        boolean hasUnsavedInput();
    }

    /** 当前前台页（弱引用，不持有已销毁 Activity） */
    private java.lang.ref.WeakReference<android.app.Activity> foreground;
    private final android.os.Handler idleHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable idleTick = new Runnable() {
        @Override public void run() {
            android.app.Activity a = foreground == null ? null : foreground.get();
            if (a == null || a.isFinishing() || a.isDestroyed()) return;
            if (isIdleDue()
                    && !"com.kemi.vault.ui.UnlockActivity".equals(a.getClass().getName())) {
                if (a instanceof IdleLockGuard
                        && ((IdleLockGuard) a).hasUnsavedInput()) {
                    // 未保存输入在手：暂缓本轮，下一轮再查（不刷新计时）
                    idleHandler.postDelayed(this, 10000);
                    return;
                }
                lock();
                android.widget.Toast.makeText(a, "长时间没操作，已自动锁定",
                        android.widget.Toast.LENGTH_LONG).show();
                android.content.Intent i = new android.content.Intent();
                i.setClassName(a, "com.kemi.vault.ui.UnlockActivity");
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                a.startActivity(i);
                return;
            }
            idleHandler.postDelayed(this, 10000);
        }
    };

    /** 只在有页面 resumed 时 tick；页面 paused 立刻停，不叠加循环 */
    private void onForegroundResumed(android.app.Activity a) {
        foreground = new java.lang.ref.WeakReference<>(a);
        touchActivity();
        idleHandler.removeCallbacks(idleTick);
        idleHandler.postDelayed(idleTick, 10000);
    }

    private void onForegroundPaused(android.app.Activity a) {
        if (foreground != null && foreground.get() == a) {
            foreground = null;
            idleHandler.removeCallbacks(idleTick);
        }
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
        this.lastActiveAt = System.currentTimeMillis();
    }

    public boolean hasVault() {
        return vault != null && vault.isUnlocked();
    }

    /** 锁定并清空 */
    public void lock() {
        // 星N8：锁库立刻清自己放进剪贴板的那份，不等定时器
        com.kemi.vault.util.ClipboardUtil.clearIfOurs(this);
        com.kemi.vault.ui.MainActivity.clearUiStateOnLock();
        if (vault != null) {
            // 星N17：分类定义已在库内（门控关）时清 SP 明文名
            // 缓存；老库迁移未落盘前 SP 是唯一定义源，绝不清
            com.kemi.vault.data.FieldStore.clearCacheOnLock(this, vault);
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
