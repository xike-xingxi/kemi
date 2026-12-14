package com.kemi.vault.util;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.kemi.vault.Prefs;

/**
 * 统一的「复制敏感内容 + 定时清理」。
 *
 * 以前三个页面各写一份：MainActivity 的注释写着「还是我们放的才清」
 * 代码却无条件清（会误清用户后来复制的东西），DetailActivity 无条件清，
 * EditActivity 两处干脆不清。现在统一成：
 *
 *   放入时记下文本；到期时读回剪贴板，**内容还和放入时一致才清**，
 *   不一致说明用户已经复制了新东西，绝不动。
 */
public final class ClipboardUtil {

    private ClipboardUtil() {
    }

    /** 复制文本，并按用户设置安排定时清理 */
    public static void copy(Context ctx, String label, String text) {
        if (ctx == null || text == null) return;
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        // S7：label 统一「可密」不泄露字段类型；API 33+ 标敏感，系统预览不弹明文
        ClipData clip = ClipData.newPlainText("可密", text);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        cm.setPrimaryClip(clip);
        scheduleClear(ctx, text);
    }

    private static void scheduleClear(Context ctx, final String copied) {
        if (!Prefs.isClipboardClearEnabled(ctx)) return;
        int sec = Prefs.getClipboardClearSeconds(ctx);
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                ClipboardManager cm = (ClipboardManager)
                        app.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null || !cm.hasPrimaryClip()) return;
                ClipData clip = cm.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) return;
                CharSequence cur = clip.getItemAt(0).coerceToText(app);
                // 还是我们放的那份才清；用户新复制的内容不许碰
                if (cur != null && copied.contentEquals(cur)) {
                    cm.setPrimaryClip(ClipData.newPlainText("", ""));
                }
            } catch (Exception ignored) {
                // 剪贴板读不到就算了，别因为清理失败崩掉页面
            }
        }, sec * 1000L);
    }
}
