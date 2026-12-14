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
 *
 * 星P2 队列合并：worker 忙时，同一 Vault 的待写异步保存只保留
 * 最新快照（旧快照被新快照完全覆盖，写它纯浪费），回调合并
 * 一起通知；同步 save 是 barrier，永不合并、按序等待。快照
 * 仍在受理时拍（保锁库不丢/回滚语义），深拷贝仍在调用线程
 * ——条目量级下实测可接受，>300 条立项虚拟化时一并评估
 * （星P1）。写盘不持 LOCK，受理不被加密/写盘堵住，合并才
 * 有机会发生；顺序由单 worker + 入队锁保证。
 */
public final class VaultSaver {

    private VaultSaver() {
    }

    /** 完成回调，都在主线程触发 */
    public interface Done {
        void onSaved();

        void onError(String message);
    }

    private static final Object LOCK = new Object();
    private static final java.util.ArrayDeque<Job> QUEUE =
            new java.util.ArrayDeque<>();
    private static boolean workerRunning = false;

    private static final class Callback {
        final Activity act;
        final Done done;
        Callback(Activity act, Done done) {
            this.act = act;
            this.done = done;
        }
    }

    private static final class Job {
        final Context ctx;
        final Vault vault;
        Vault.SaveSnapshot snap;
        final boolean barrier;
        final java.util.List<Callback> callbacks = new java.util.ArrayList<>();
        final java.util.concurrent.CountDownLatch latch;
        volatile Exception error;

        Job(Context ctx, Vault vault, Vault.SaveSnapshot snap, boolean barrier) {
            this.ctx = ctx;
            this.vault = vault;
            this.snap = snap;
            this.barrier = barrier;
            this.latch = barrier ? new java.util.concurrent.CountDownLatch(1) : null;
        }
    }

    /**
     * 写一份已拍好的快照（只在 worker 线程调用）。
     * B-3/B-3R：.bak 刷新判定只看磁盘迁移标志（覆盖导入后
     * 内存已是 v3、磁盘仍是旧格式时标志仍在，首次落盘照样
     * 刷新），收口在 VaultStore.writeVaultFile——迁移首次
     * v3 落盘把 .bak 刷新为 v3，刷新失败保留标志下次重试，
     * 日常 .bak=上一版不变。保存后刷 SP 分类缓存（B-1）。
     */
    private static void writeSnapshot(Context ctx, Vault vault,
                                      Vault.SaveSnapshot snap) throws Exception {
        VaultStore.writeVaultFile(ctx, snap.toFileBytes(), false, vault);
        if (vault != null) FieldStore.syncFromVault(ctx, vault);
    }

    /** 入队并确保 worker 在跑（调用方持 LOCK） */
    private static void enqueueLocked(Job job) {
        QUEUE.addLast(job);
        if (!workerRunning) {
            workerRunning = true;
            Thread t = new Thread(VaultSaver::workerLoop, "kemi-vault-saver");
            t.setDaemon(true);
            t.start();
        }
        LOCK.notifyAll();
    }

    private static void workerLoop() {
        for (;;) {
            Job job;
            synchronized (LOCK) {
                while (QUEUE.isEmpty()) {
                    try {
                        LOCK.wait(30_000);
                    } catch (InterruptedException ignored) {
                    }
                    if (QUEUE.isEmpty()) {
                        workerRunning = false;
                        return;
                    }
                }
                job = QUEUE.pollFirst();
            }
            Exception err = null;
            try {
                writeSnapshot(job.ctx, job.vault, job.snap);
            } catch (Exception e) {
                err = e;
            }
            job.error = err;
            if (job.latch != null) job.latch.countDown();
            final Exception fErr = err;
            for (Callback cb : job.callbacks) {
                if (cb.done == null) continue;
                cb.act.runOnUiThread(() -> {
                    if (fErr == null) {
                        cb.done.onSaved();
                    } else {
                        cb.done.onError("没存上，改动还在内存里，重启前再保存一次。原因："
                                + (fErr.getMessage() == null
                                ? "未知错误" : fErr.getMessage()));
                    }
                });
            }
        }
    }

    /** 同步落盘。调用方自己保证不在主线程；与异步版共用同一队列保序 */
    public static void save(final Context ctx, Vault vault) throws Exception {
        // B-1：分类门控开时 SP 灌入，门控关时以库内分类为准刷 SP 缓存
        FieldStore.reconcileCategories(ctx, vault);
        if ("kemi-vault-saver".equals(Thread.currentThread().getName())) {
            // worker 线程自己调同步版：直接写，免得等自己死锁
            writeSnapshot(ctx, vault, vault.snapshotForSave());
            return;
        }
        Job job;
        synchronized (LOCK) {
            job = new Job(ctx.getApplicationContext(), vault,
                    vault.snapshotForSave(), true);
            enqueueLocked(job);
        }
        job.latch.await();
        if (job.error != null) throw job.error;
    }

    /** 异步落盘：受理时拍快照，后台线程加密+写文件，结果回主线程 */
    public static void saveAsync(final Activity act, final Vault vault,
                                 final Done done) {
        // B-1：分类门控开时 SP 灌入，门控关时以库内分类为准刷 SP 缓存
        FieldStore.reconcileCategories(act, vault);
        try {
            synchronized (LOCK) {
                Vault.SaveSnapshot snap = vault.snapshotForSave();
                Job tail = QUEUE.peekLast();
                if (tail != null && !tail.barrier && tail.vault == vault) {
                    // 星P2 合并：待写旧快照被最新快照覆盖，
                    // 回调合并，落盘结果一起通知
                    tail.snap = snap;
                    tail.callbacks.add(new Callback(act, done));
                } else {
                    Job job = new Job(act.getApplicationContext(), vault,
                            snap, false);
                    job.callbacks.add(new Callback(act, done));
                    enqueueLocked(job);
                }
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
