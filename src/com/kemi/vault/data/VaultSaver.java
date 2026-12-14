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
 *
 * B-3 补修：保存请求受理时先在 Vault 锁内拍条目深拷贝快照
 * （Vault.snapshotForSave），排队/加密/写盘用的都是快照——
 * 之后 UI 删改、导入 merge 不会让序列化 CME 或写出半新半旧，
 * 排队期间锁库也不会让这次改动静默没落盘（快照已拍，照常写）。
 * 快照与入队在同一把 LOCK 内完成，快照顺序就是落盘顺序，
 * 同步版也走同一队列等待完成，不会插队把旧快照盖到新快照上。
 */
public final class VaultSaver {

    private VaultSaver() {
    }

    /** 完成回调，都在主线程触发 */
    public interface Done {
        void onSaved();

        void onError(String message);
    }

    /** S1：所有落盘串行排队，杜绝两次保存同时写同一个 .tmp */
    private static final java.util.concurrent.ExecutorService QUEUE =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "kemi-vault-saver");
                t.setDaemon(true);
                return t;
            });
    private static final Object LOCK = new Object();

    /** 写一份已拍好的快照（只在队列线程或持 LOCK 时调用） */
    private static void writeSnapshot(Context ctx, Vault.SaveSnapshot snap) throws Exception {
        synchronized (LOCK) {
            VaultStore.write(ctx, snap.toFileBytes());
        }
    }

    /** 同步落盘。调用方自己保证不在主线程；与异步版共用同一队列保序 */
    public static void save(final Context ctx, Vault vault) throws Exception {
        if ("kemi-vault-saver".equals(Thread.currentThread().getName())) {
            // 队列线程自己调同步版：直接写，免得等自己死锁
            writeSnapshot(ctx, vault.snapshotForSave());
            return;
        }
        final Vault.SaveSnapshot snap;
        final java.util.concurrent.Future<?> done;
        synchronized (LOCK) {
            snap = vault.snapshotForSave();
            done = QUEUE.submit(() -> {
                writeSnapshot(ctx, snap);
                return null;
            });
        }
        try {
            done.get();
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }

    /** 异步落盘：受理时拍快照，后台线程加密+写文件，结果回主线程 */
    public static void saveAsync(final Activity act, final Vault vault, final Done done) {
        final Vault.SaveSnapshot snap;
        try {
            synchronized (LOCK) {
                snap = vault.snapshotForSave();
                QUEUE.execute(() -> {
                    Exception err = null;
                    try {
                        writeSnapshot(act, snap);
                    } catch (Exception e) {
                        err = e;
                    }
                    final Exception fErr = err;
                    act.runOnUiThread(() -> {
                        if (done == null) return;
                        if (fErr == null) {
                            done.onSaved();
                        } else {
                            done.onError("没存上，改动还在内存里，重启前再保存一次。原因："
                                    + (fErr.getMessage() == null ? "未知错误" : fErr.getMessage()));
                        }
                    });
                });
            }
        } catch (Exception e) {
            // 受理时库已锁定等：快照没拍成，这次改动明确没落盘，说清不静默
            act.runOnUiThread(() -> {
                if (done != null) {
                    done.onError("没存上：保险库已锁定，这次改动没有落盘，解锁后请再保存一次。");
                }
            });
        }
    }
}
