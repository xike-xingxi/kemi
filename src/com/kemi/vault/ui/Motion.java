package com.kemi.vault.ui;

import android.app.ActivityManager;
import android.content.Context;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

/**
 * 全 App 统一动效门（液态玻璃线，星语台账 §5.5 / M10）。
 *
 * 三档，一处判定，各页面不许散写：
 *   OFF       系统动画缩放为 0（无障碍「移除动画」即此状态）→ 全关，
 *             状态变化瞬时落位，不播任何动画；
 *   FADE_ONLY 低端机（API &lt; 31，或低内存设备，或 heap 上限 ≤128MB）
 *             → 只淡入淡出，不做位移/缩放；
 *   FULL      其余 → 星语清单的保守版动效。
 *
 * 纪律：只动 alpha / translation / scale（合成器属性），不动布局参数；
 * 位移 ≤16dp、scale ≥0.97、无过冲弹跳；全部可中断（新动画先 cancel 旧的）。
 * 密码明文面：BaseActivity.onPause 统一 cancelAll + 复位，切后台/锁定时
 * 不留动画残影；FLAG_SECURE 口径不变。
 *
 * 预留口径（全库体检不在 v3 范围，只留参数不建功能）：
 * 健康分环 600ms ease-out 一次性扫过，减动效时直接定格终值、
 * 读屏读终值；分组卡 stagger 200ms/间隔 32ms。
 */
public final class Motion {

    public static final int OFF = 0;
    public static final int FADE_ONLY = 1;
    public static final int FULL = 2;

    // 星语 §5.5 时长分档（ms）
    public static final int PRESS_MS = 120;
    public static final int PAGE_ENTER_MS = 240;
    public static final int PAGE_EXIT_MS = 180;
    public static final int LIST_ITEM_MS = 200;
    public static final int LIST_STAGGER_MS = 24;
    public static final int UNLOCK_MS = 280;
    public static final int SHAKE_MS = 240;
    public static final int LOCK_FADE_MS = 160;
    public static final int UNDO_IN_MS = 220;
    public static final int UNDO_OUT_MS = 180;
    public static final int DIALOG_MS = 180;
    public static final int CHIP_MS = 160;
    public static final int COPIED_HOLD_MS = 1200;
    /** 体检健康分环预留（功能不在 v3，见类注释） */
    public static final int HEALTH_RING_MS = 600;
    public static final int HEALTH_CARD_STAGGER_MS = 32;

    private static final DecelerateInterpolator EASE_OUT =
            new DecelerateInterpolator(1.6f);

    private static int cachedMode = -1;
    private static long cachedAtMs = 0;

    private Motion() {}

    /** 当前动效档位。1 秒缓存，避免按压等高频路径反复读系统设置。 */
    public static int mode(Context c) {
        long now = System.currentTimeMillis();
        if (cachedMode >= 0 && now - cachedAtMs < 1000) return cachedMode;
        int m = computeMode(c);
        cachedMode = m;
        cachedAtMs = now;
        return m;
    }

    private static int computeMode(Context c) {
        try {
            float animator = Settings.Global.getFloat(c.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            float transition = Settings.Global.getFloat(c.getContentResolver(),
                    Settings.Global.TRANSITION_ANIMATION_SCALE, 1f);
            if (animator == 0f || transition == 0f) return OFF;
        } catch (Exception ignored) {
            // 读不到设置不等于减动效，按正常档走
        }
        if (android.os.Build.VERSION.SDK_INT < 31) return FADE_ONLY;
        try {
            ActivityManager am = (ActivityManager)
                    c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null && (am.isLowRamDevice() || am.getMemoryClass() <= 128)) {
                return FADE_ONLY;
            }
        } catch (Exception ignored) {
        }
        return FULL;
    }

    // ---- 按压反馈（mobile-native §5：落下即给，120ms ease-out）----

    public static void pressDown(View v) {
        if (v == null) return;
        float base = baseAlpha(v);
        int m = mode(v.getContext());
        v.animate().cancel();
        if (m == OFF) {
            v.setAlpha(base * 0.85f);
            return;
        }
        android.view.ViewPropertyAnimator a = v.animate()
                .alpha(base * 0.85f).setDuration(PRESS_MS)
                .setInterpolator(EASE_OUT);
        if (m == FULL) a.scaleX(0.97f).scaleY(0.97f);
        a.start();
    }

    public static void pressUp(View v) {
        if (v == null) return;
        float base = baseAlpha(v);
        int m = mode(v.getContext());
        v.animate().cancel();
        if (m == OFF) {
            v.setAlpha(base);
            v.setScaleX(1f);
            v.setScaleY(1f);
            return;
        }
        v.animate().alpha(base).scaleX(1f).scaleY(1f)
                .setDuration(PRESS_MS).setInterpolator(EASE_OUT).start();
    }

    /** 按压前的 alpha 记在 tag 里，免得把禁用态 0.45 之类冲回 1 */
    private static final int BASE_ALPHA_TAG = "kemi_motion_base_alpha".hashCode();

    private static float baseAlpha(View v) {
        Object tag = v.getTag(BASE_ALPHA_TAG);
        if (tag instanceof Float) return (Float) tag;
        float a = v.getAlpha();
        v.setTag(BASE_ALPHA_TAG, a);
        return a;
    }

    /** 代码里主动改 alpha（如禁用态）后同步基数，别被按压复位冲掉 */
    public static void noteAlpha(View v, float alpha) {
        if (v != null) v.setTag(BASE_ALPHA_TAG, alpha);
    }

    // ---- 通用入场 ----

    /** 淡入（+ FULL 档上移 riseDp）。fromAlpha 起步，避免闪白。 */
    public static void enter(View v, int durationMs, float riseDp) {
        if (v == null) return;
        int m = mode(v.getContext());
        v.animate().cancel();
        if (m == OFF) {
            reset(v);
            return;
        }
        v.setAlpha(0f);
        if (m == FULL && riseDp > 0) {
            v.setTranslationY(Ui.dp(v.getContext(), riseDp));
        } else {
            v.setTranslationY(0f);
        }
        v.animate().alpha(1f).translationY(0f)
                .setDuration(durationMs).setInterpolator(EASE_OUT)
                .withEndAction(() -> reset(v)).start();
    }

    public static void fadeIn(View v, int durationMs) {
        enter(v, durationMs, 0f);
    }

    /**
     * 内容已替换的交叉淡入（1.8.9）：从半透明起步而不是
     * alpha 0——列表/chip/分组展开这类原地换内容，从 0
     * 淡入会先闪一下空白（壁纸），0.35 起步只柔和衔接。
     * OFF 瞬时落位；FADE_ONLY/FULL 同档（只动 alpha）。
     */
    public static void crossFade(View v, int durationMs) {
        if (v == null) return;
        int m = mode(v.getContext());
        v.animate().cancel();
        if (m == OFF) {
            reset(v);
            return;
        }
        float base = baseAlpha(v);
        v.setAlpha(base * 0.35f);
        v.animate().alpha(base).setDuration(durationMs)
                .setInterpolator(EASE_OUT)
                .withEndAction(() -> reset(v)).start();
    }

    // ---- 骨架脉冲（星M6）：只动 alpha，减动效静态 ----

    private static final int PULSE_TAG = "kemi_motion_pulse".hashCode();

    /** 骨架占位呼吸：alpha 0.55↔1，900ms 往返；OFF 不动 */
    public static void pulse(View v) {
        if (v == null || mode(v.getContext()) == OFF) return;
        stopPulse(v);
        android.animation.ObjectAnimator a =
                android.animation.ObjectAnimator.ofFloat(v, "alpha", 0.55f, 1f);
        a.setDuration(900);
        a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        v.setTag(PULSE_TAG, a);
        a.start();
    }

    /** 停骨架脉冲并复位 alpha（内容到位/页面暂停时调） */
    public static void stopPulse(View v) {
        if (v == null) return;
        Object tag = v.getTag(PULSE_TAG);
        if (tag instanceof android.animation.ObjectAnimator) {
            ((android.animation.ObjectAnimator) tag).cancel();
            v.setTag(PULSE_TAG, null);
            v.setAlpha(baseAlphaQuiet(v));
        }
    }

    /** 淡出后 GONE 并复位（撤销条超时/点撤销共用） */
    public static void fadeOutGone(final View v, int durationMs) {
        if (v == null) return;
        int m = mode(v.getContext());
        v.animate().cancel();
        if (m == OFF || v.getVisibility() != View.VISIBLE) {
            v.setVisibility(View.GONE);
            reset(v);
            return;
        }
        v.animate().alpha(0f).setDuration(durationMs)
                .setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    v.setVisibility(View.GONE);
                    reset(v);
                }).start();
    }

    /**
     * 列表入场 stagger：前 8 个可见子项淡入+上移 8dp，间隔 24ms；
     * 其余直接显示。仅首次进入/解锁后调用，搜索过滤重建不播。
     */
    public static void stagger(ViewGroup container) {
        if (container == null) return;
        int m = mode(container.getContext());
        if (m == OFF) return;
        int shown = 0;
        for (int i = 0; i < container.getChildCount() && shown < 8; i++) {
            View child = container.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            // 跳过间隔 spacer（高度 ≤10dp 的空 View），只动画真实行
            if (child.getClass() == View.class) continue;
            final View row = child;
            row.animate().cancel();
            row.setAlpha(0f);
            if (m == FULL) row.setTranslationY(Ui.dp(row.getContext(), 8));
            row.animate().alpha(1f).translationY(0f)
                    .setStartDelay((long) shown * LIST_STAGGER_MS)
                    .setDuration(LIST_ITEM_MS).setInterpolator(EASE_OUT)
                    .withEndAction(() -> reset(row)).start();
            shown++;
        }
    }

    /** 弹层入场：淡入 + scale 0.98→1（键盘弹起不叠位移） */
    public static void dialogIn(View v) {
        if (v == null) return;
        int m = mode(v.getContext());
        if (m == OFF) return;
        v.animate().cancel();
        v.setAlpha(0f);
        if (m == FULL) {
            v.setScaleX(0.98f);
            v.setScaleY(0.98f);
        }
        v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(DIALOG_MS).setInterpolator(EASE_OUT)
                .withEndAction(() -> reset(v)).start();
    }

    /** 解锁失败：输入框左右 6dp 摇 2 次，不红闪全屏 */
    public static void shake(final View v) {
        if (v == null || mode(v.getContext()) != FULL) return;
        float d = Ui.dp(v.getContext(), 6);
        v.animate().cancel();
        android.animation.ObjectAnimator.ofFloat(v, "translationX",
                0f, -d, d, -d * 0.6f, d * 0.6f, 0f)
                .setDuration(SHAKE_MS).start();
    }

    /** 解锁成功：头像/卡片 scale 0.96→1 + 淡入，播完回调进主页 */
    public static void unlockSuccess(final View v, final Runnable done) {
        if (v == null || mode(v.getContext()) != FULL) {
            if (done != null) done.run();
            return;
        }
        v.animate().cancel();
        v.setScaleX(0.96f);
        v.setScaleY(0.96f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(UNLOCK_MS).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    reset(v);
                    if (done != null) done.run();
                }).start();
    }

    /**
     * 复制反馈：按钮文字短暂变「已复制」+ 轻触觉，1200ms 后淡回。
     * 只改文字不弹新层；Toast 口径由各页面原样保留。
     */
    private static final int COPIED_TAG = "kemi_motion_copied".hashCode();

    public static void copied(final TextView btn) {
        if (btn == null) return;
        haptic(btn);
        Object prev = btn.getTag(COPIED_TAG);
        if (prev instanceof Runnable) btn.removeCallbacks((Runnable) prev);
        final CharSequence original = btn.getText();
        if ("已复制".contentEquals(original)) return;
        btn.setText("已复制");
        btn.announceForAccessibility("已复制");
        Runnable restore = () -> {
            btn.setTag(COPIED_TAG, null);
            if ("已复制".contentEquals(btn.getText())) {
                btn.setText(original);
                if (mode(btn.getContext()) != OFF) {
                    btn.setAlpha(0.4f);
                    btn.animate().alpha(baseAlpha(btn)).setDuration(CHIP_MS)
                            .setInterpolator(EASE_OUT).start();
                }
            }
        };
        btn.setTag(COPIED_TAG, restore);
        btn.postDelayed(restore, COPIED_HOLD_MS);
    }

    /** 轻触觉：只用在结果确认点（解锁/复制/删除），跟随系统触觉开关 */
    public static void haptic(View v) {
        if (v == null) return;
        try {
            int type = android.os.Build.VERSION.SDK_INT >= 30
                    ? HapticFeedbackConstants.CONFIRM
                    : HapticFeedbackConstants.KEYBOARD_TAP;
            v.performHapticFeedback(type);
        } catch (Exception ignored) {
        }
    }

    /** 递归取消动画并复位（切后台/锁定清残影，BaseActivity.onPause 调） */
    public static void cancelAll(View root) {
        if (root == null) return;
        stopPulse(root);
        root.animate().cancel();
        reset(root);
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                cancelAll(g.getChildAt(i));
            }
        }
    }

    private static void reset(View v) {
        v.setAlpha(baseAlphaQuiet(v));
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setTranslationX(0f);
        v.setTranslationY(0f);
    }

    private static float baseAlphaQuiet(View v) {
        Object tag = v.getTag(BASE_ALPHA_TAG);
        // 没记过基数的视图默认不透明；动画中途被取消也要复位到 1，
        // 不能把半透明残影留在明文界面上
        return tag instanceof Float ? (Float) tag : 1f;
    }
}
