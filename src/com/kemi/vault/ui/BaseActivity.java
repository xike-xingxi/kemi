package com.kemi.vault.ui;

import android.app.Activity;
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
