package com.kemi.vault.data;

import android.app.Activity;
import android.content.Context;

/**
 * 统一的落盘入口。
 *
 * 以前 `toFileBytes + VaultStore.write + try/catch + Toast` 这段
 * 在 EditActivity / PendingActivity / SettingsActivity / MainActivity
 * 里复制了近十份，改一处漏两处。现在都走这里：
 *
 *   save()       同步版，给已经在后台线程的调用方（改密、导入）
 *   saveAsync()  后台线程跑、回主线程回调，UI 调用方一律用这个
 */
public final class VaultSaver {

    private VaultSaver() {
    }

    /** 完成回调，都在主线程触发 */
    public interface Done {
        void onSaved();

        void onError(String message);
    }

    /** 同步落盘。调用方自己保证不在主线程（PBKDF2 加密不慢，但写文件别堵 UI） */
    public static void save(Context ctx, Vault vault) throws Exception {
        VaultStore.write(ctx, vault.toFileBytes());
    }

    /** 异步落盘：后台线程加密+写文件，结果回主线程 */
    public static void saveAsync(final Activity act, final Vault vault, final Done done) {
        new Thread(() -> {
            Exception err = null;
            try {
                save(act, vault);
            } catch (Exception e) {
                err = e;
            }
            final Exception fErr = err;
            act.runOnUiThread(() -> {
                if (done == null) return;
                if (fErr == null) {
                    done.onSaved();
                } else {
                    done.onError(fErr.getMessage() == null ? "未知错误" : fErr.getMessage());
                }
            });
        }).start();
    }
}
