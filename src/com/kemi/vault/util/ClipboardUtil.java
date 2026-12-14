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

    /** 待清文本（星N8）：锁库时主动清，不只靠定时 Handler */
    private static volatile String pendingClear;

    // 星N8 进程被杀兜底：待清内容的加盐哈希+截止时刻存
    // SP（只存哈希不存明文），下次进解锁页前台时若已过期
    // 且剪贴板内容哈希仍相同才清。风险评估：SP 泄露时
    // 弱口令类复制内容可被离线猜（加盐防彩虹表、不防
    // 逐个猜），与剪贴板明文残留本身相比是净收益；
    // 锁库/清掉/过期核对后即删记录，窗口只到截止时刻。
    private static final String CLIP_PREFS = "kemi_clip";
    private static final String KEY_HASH = "pendingHash";
    private static final String KEY_SALT = "pendingSalt";
    private static final String KEY_DEADLINE = "pendingDeadline";
    /** 代次（REVIEW-182）：旧定时器不提前清新复制的内容 */
    private static volatile int generation = 0;

    /**
     * 锁库时调用：剪贴板里还是我们放的那份就立刻清。
     * 进程被杀时 Handler 不跑、这份引用也丢——那是系统层
     * 残留，README 已注明限制。用户关了自动清空则不记、
     * 不清，尊重设置。
     */
    public static void clearIfOurs(Context ctx) {
        generation++; // 作废所有已排的旧定时器
        String ours = pendingClear;
        pendingClear = null;
        if (ours == null) {
            // 进程重启后内存引用已丢、SP 里可能还留着未
            // 过期待清记录：不能直接删记录（删了就没人
            // 再核对，剪贴板明文残留过截止时刻）。改走
            // 过期核对：已过期且哈希仍同才清并删记录，
            // 未过期保留记录，等解锁页前台到期再核对。
            if (ctx != null) clearExpiredIfOurs(ctx);
            return;
        }
        if (ctx != null) clearPendingRecord(ctx); // 锁库清 SP 记录
        if (ctx == null) return;
        try {
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence cur = clip.getItemAt(0).coerceToText(ctx);
            if (cur != null && ours.contentEquals(cur)) {
                cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
        } catch (Exception ignored) {
        }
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
        if (!Prefs.isClipboardClearEnabled(ctx)) {
            clearPendingRecord(ctx); // 用户关了自动清，不留记录
            return;
        }
        pendingClear = copied;
        final int gen = ++generation;
        int sec = Prefs.getClipboardClearSeconds(ctx);
        savePendingRecord(ctx, copied,
                System.currentTimeMillis() + sec * 1000L);
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            // 期间又复制了新内容（代次变了），旧定时器不许清
            if (gen == generation) clearIfOurs(app);
        }, sec * 1000L);
    }

    private static void savePendingRecord(Context ctx, String text,
                                          long deadlineMs) {
        try {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            ctx.getApplicationContext()
                    .getSharedPreferences(CLIP_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_SALT, toHex(salt))
                    .putString(KEY_HASH, hashHex(salt, text))
                    .putLong(KEY_DEADLINE, deadlineMs)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private static void clearPendingRecord(Context ctx) {
        try {
            ctx.getApplicationContext()
                    .getSharedPreferences(CLIP_PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY_HASH).remove(KEY_SALT)
                    .remove(KEY_DEADLINE).apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * 解锁页进前台时调：待清记录已过期、且剪贴板内容仍是
     * 我们放的那份（哈希相同）才清；内容已换成用户新复制
     * 的绝不动。过期记录核对后即删，未过期留待下次。
     */
    public static void clearExpiredIfOurs(Context ctx) {
        if (ctx == null) return;
        try {
            android.content.SharedPreferences sp = ctx
                    .getApplicationContext()
                    .getSharedPreferences(CLIP_PREFS, Context.MODE_PRIVATE);
            String hash = sp.getString(KEY_HASH, null);
            String saltHex = sp.getString(KEY_SALT, null);
            long deadline = sp.getLong(KEY_DEADLINE, 0L);
            if (hash == null || saltHex == null || deadline <= 0) return;
            if (System.currentTimeMillis() < deadline) return;
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence cur = clip.getItemAt(0).coerceToText(ctx);
                    if (cur != null && hash.equals(
                            hashHex(fromHex(saltHex), cur.toString()))) {
                        cm.setPrimaryClip(ClipData.newPlainText("", ""));
                    }
                }
            }
            clearPendingRecord(ctx);
        } catch (Exception ignored) {
        }
    }

    private static String hashHex(byte[] salt, String text) {
        try {
            java.security.MessageDigest md =
                    java.security.MessageDigest.getInstance("SHA-256");
            md.update(salt);
            return toHex(md.digest(
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    private static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(
                    hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
