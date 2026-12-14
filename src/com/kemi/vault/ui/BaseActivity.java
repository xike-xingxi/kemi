package com.kemi.vault.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import com.kemi.vault.App;

import java.util.Collections;
import java.util.WeakHashMap;

/**
 * 全部页面的统一基类（B-1 补修）。
 *
 * S2 前台闲置计时的刷新以前只挂在 MainActivity 的 dispatchTouchEvent 上，
 * 在详情/编辑/设置页操作不刷新，默认 1 分钟档会在别的页面把人误锁。
 * 现在触摸、按键、onUserInteraction 在基类统一刷新，任何一页在用都不锁。
 * 软键盘打字时触摸不进 Activity 窗口，再给页面里的 EditText 挂
 * TextWatcher，文本变化同样算活动（对话框的输入框由 Ui.showSecure 挂）。
 */
public abstract class BaseActivity extends Activity {

    /** 已挂过 TextWatcher 的输入框，避免重复挂 */
    private static final java.util.Map<View, Boolean> WATCHED =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        App.get().touchActivity();
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            // 动态新增的输入框（自定义字段等）在按下时补挂
            attachTextWatchers(getWindow().getDecorView());
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        App.get().touchActivity();
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        App.get().touchActivity();
    }

    @Override
    protected void onResume() {
        super.onResume();
        attachTextWatchers(getWindow().getDecorView());
        // 壁纸可能刚在设置里换过，顶/底栏模糊层切片跟着刷新
        Ui.refreshGlassBackdrops(getWindow().getDecorView());
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 切后台/锁定时清掉全部动画并复位：明文界面不留动画残影，
        // 回来时视图是干净落位状态（FLAG_SECURE 口径不变）
        Motion.cancelAll(getWindow().getDecorView());
    }

    // ---- 页面转场统一一处（星语 §5.5：进 240ms 淡入+上移、
    //      退 180ms 淡出，退出快于进入；锁库回解锁页只淡入不位移，
    //      防窥屏联想；减动效 OFF 转场全关（override 0,0，不只靠系统动画缩放兜底），
    //      低端机只淡入淡出）----

    /** 最近一次 startActivity 时刻：紧随其后的 finish 不覆盖转场
     *  （goToMain/锁库都是 start+finish 连招） */
    private long lastStartAtMs = 0;

    private void applyEnterTransition(Intent intent) {
        lastStartAtMs = System.currentTimeMillis();
        boolean toUnlock = intent != null && intent.getComponent() != null
                && intent.getComponent().getClassName()
                        .endsWith("UnlockActivity");
        if (Motion.mode(this) == Motion.OFF) {
            overridePendingTransition(0, 0);
            return;
        }
        int enter = resAnim(toUnlock || Motion.mode(this) != Motion.FULL
                ? "kemi_fade_in" : "kemi_enter");
        int exit = resAnim("kemi_fade_out");
        if (enter != 0 && exit != 0) overridePendingTransition(enter, exit);
    }

    private int resAnim(String name) {
        try {
            return getResources().getIdentifier(name, "anim", getPackageName());
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    public void startActivity(Intent intent) {
        super.startActivity(intent);
        applyEnterTransition(intent);
    }

    @Override
    public void startActivity(Intent intent, Bundle options) {
        super.startActivity(intent, options);
        applyEnterTransition(intent);
    }

    @Override
    public void startActivityForResult(Intent intent, int requestCode) {
        super.startActivityForResult(intent, requestCode);
        applyEnterTransition(intent);
    }

    @Override
    public void finish() {
        super.finish();
        if (System.currentTimeMillis() - lastStartAtMs < 300) return;
        if (Motion.mode(this) == Motion.OFF) {
            overridePendingTransition(0, 0);
            return;
        }
        int enter = resAnim("kemi_fade_in_back");
        int exit = resAnim(Motion.mode(this) == Motion.FULL
                ? "kemi_exit_back" : "kemi_fade_out");
        if (enter != 0 && exit != 0) overridePendingTransition(enter, exit);
    }

    /** 给视图树里全部 EditText 挂活动刷新（已挂的跳过） */
    static void attachTextWatchers(View root) {
        if (root == null) return;
        if (root instanceof EditText && WATCHED.put(root, Boolean.TRUE) == null) {
            ((EditText) root).addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    App.get().touchActivity();
                }
                @Override public void afterTextChanged(Editable s) { }
            });
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                attachTextWatchers(g.getChildAt(i));
            }
        }
    }
}
