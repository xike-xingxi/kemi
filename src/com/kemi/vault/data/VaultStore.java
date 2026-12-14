package com.kemi.vault.data;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 库文件的本地读写。
 *
 * 存在应用私有目录里（getFilesDir），别的 APP 读不到，
 * 手机不 root 的话也拿不出来。这是第一层保护。
 */
public final class VaultStore {

    private static final String DIR = "vaults";
    private static final String DEFAULT_NAME = "default.kemivault";

    private VaultStore() {
    }

    /** 库文件所在目录，不存在就建 */
    public static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 默认库文件路径 */
    public static File defaultFile(Context ctx) {
        return new File(dir(ctx), DEFAULT_NAME);
    }

    /**
     * 库文件是否存在。
     * 只剩 .bak 也算「有库」——否则写库中途崩溃留下 .bak 时，
     * 解锁页会误判成第一次使用，把老用户带去建新库。
     */
    public static boolean exists(Context ctx) {
        return defaultFile(ctx).exists() || backupFile(ctx).exists();
    }

    /** 读库文件字节。正式库缺失时自动回退 .bak；都没有返回 null */
    public static byte[] read(Context ctx) throws Exception {
        File f = defaultFile(ctx);
        if (f.exists()) return readFile(f);
        File bak = backupFile(ctx);
        if (bak.exists()) return readFile(bak);
        return null;
    }

    /** 只读备份文件字节，没有返回 null（解锁页主库解析失败时兜底用） */
    public static byte[] readBackup(Context ctx) throws Exception {
        File bak = backupFile(ctx);
        if (!bak.exists()) return null;
        return readFile(bak);
    }

    /**
     * 写库文件。
     *
     * 顺序刻意这样排，消除「两步改名之间崩溃、正式库消失」的窗口：
     *   1. 新内容写 .tmp 并 fsync
     *   2. 把当前正式库**复制**（不是改名）成 .bak 并 fsync
     *   3. .tmp 单次 rename 覆盖正式库（同目录 rename 是原子的）
     * 任何一步崩溃，正式库要么是旧的完整版、要么是新的完整版，
     * .bak 也始终在。
     */
    public static void write(Context ctx, byte[] data) throws Exception {
        writeTo(defaultFile(ctx), data, false);
    }

    /** keepBak=true 时不覆盖 .bak（S4：从备份恢复时保住那份好备份） */
    public static void write(Context ctx, byte[] data, boolean keepBak) throws Exception {
        writeTo(defaultFile(ctx), data, keepBak);
    }

    /**
     * 落盘一份 v3 库字节并处理迁移 .bak 刷新（B-3/B-3R 收口，
     * VaultSaver 与解锁恢复写回共用，判定只看磁盘迁移标志）：
     *   - 磁盘迁移待刷新时，写主库后把 .bak 刷新为新 v3 库，
     *     两步都成才清标志；刷新失败不毁主库也不让本次保存
     *     报失败，但不清磁盘标志，下次保存重试刷新（重试期间
     *     分类门控已关，SP 不会借 reconcile 灌回）。
     *   - 日常 v3 保存（标志未开）只写主库，.bak=上一版不变，
     *     绝不每次保存都刷新。
     * 主库写失败直接抛错、双标志都不动，可重试。
     */
    public static void writeVaultFile(Context ctx, byte[] data,
                                      boolean keepBak, Vault vault) throws Exception {
        writeVaultFileTo(defaultFile(ctx), data, keepBak, vault);
    }

    /** 纯 File 版核心（JVM 可测，B-3R 回归走真代码路径） */
    public static synchronized void writeVaultFileTo(File target, byte[] data,
                                                     boolean keepBak,
                                                     Vault vault) throws Exception {
        boolean diskMigration = vault != null && vault.isDiskMigrationPending();
        writeTo(target, data, keepBak);
        if (!diskMigration) {
            if (vault != null) vault.markMainPersistedAsV3();
            return;
        }
        try {
            refreshBackupFromCurrent(target);
            vault.markPersistedAsV3();
        } catch (Exception ignored) {
            // 主库已是完整 v3；.bak 刷新失败保留磁盘标志，
            // 下次保存重试刷新，不静默放弃（B-3R 小建议）
            vault.markMainPersistedAsV3();
        }
    }

    /** 纯 File 版核心（T5 可在 JVM 临时目录测）；synchronized 兜底防并发写同一 .tmp（S1） */
    public static synchronized void writeTo(File target, byte[] data, boolean keepBak) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data);
            fos.flush();
            fos.getFD().sync();
        } finally {
            fos.close();
        }
        if (target.exists() && !keepBak) {
            // .bak 先写临时文件再 rename：中途崩溃/写失败不毁旧 .bak，
            // 正式库此时也还没动（rename 在最后）
            File bak = new File(target.getParentFile(), target.getName() + ".bak");
            copyAtomically(target, bak);
        }
        if (!tmp.renameTo(target)) {
            throw new Exception("库文件写入失败");
        }
    }

    /** 读任意文件 */
    public static byte[] readFile(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            return readAll(in);
        } finally {
            in.close();
        }
    }

    /** 导入文件上限 64MB（S11/P13）：超了多半是选错文件，别 OOM 崩 */
    public static final int MAX_IMPORT_BYTES = 64 * 1024 * 1024;

    public static byte[] readAll(InputStream in) throws Exception {
        return readAll(in, MAX_IMPORT_BYTES);
    }

    public static byte[] readAll(InputStream in, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new IllegalArgumentException("文件太大，不像可密的库文件");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    /**
     * 把 .bak 刷新为当前正式库的副本（原子替换）。
     * 用途：S3 改密后旧密码完整库不留在设备上；B-3 迁移首次
     * v3 落盘后把 .bak 同步成 v3，免得降级旧版打开 v2 .bak
     * 静默回滚覆盖新库。刷新失败只抛错给调用方决定，
     * 正式库与旧 .bak 都不受影响（先写 .bak.tmp 再 rename）。
     */
    public static synchronized void refreshBackupFromCurrent(Context ctx) throws Exception {
        refreshBackupFromCurrent(defaultFile(ctx));
    }

    /** 纯 File 版（JVM 可测）：.bak = target 当前内容，原子替换 */
    public static synchronized void refreshBackupFromCurrent(File target) throws Exception {
        if (target == null || !target.exists()) return;
        File bak = new File(target.getParentFile(), target.getName() + ".bak");
        copyAtomically(target, bak);
    }

    /** src 复制到 dst：写 dst.tmp + fsync + rename，失败不毁 dst */
    private static void copyAtomically(File src, File dst) throws Exception {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        FileInputStream in = new FileInputStream(src);
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
        if (!tmp.renameTo(dst)) {
            // rename 失败保留旧 dst，临时文件清掉别残留
            tmp.delete();
            throw new Exception("备份文件写入失败");
        }
    }

    /** 上次写入时留的备份，用户误删或者库坏了可以回退 */
    public static File backupFile(Context ctx) {
        return new File(dir(ctx), DEFAULT_NAME + ".bak");
    }
}
