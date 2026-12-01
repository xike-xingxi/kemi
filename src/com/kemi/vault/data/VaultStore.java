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
        File target = defaultFile(ctx);
        File tmp = new File(target.getParentFile(), DEFAULT_NAME + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data);
            fos.flush();
            fos.getFD().sync();
        } finally {
            fos.close();
        }
        if (target.exists()) {
            File bak = backupFile(ctx);
            FileInputStream in = new FileInputStream(target);
            try {
                FileOutputStream bout = new FileOutputStream(bak);
                try {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bout.write(buf, 0, n);
                    }
                    bout.flush();
                    bout.getFD().sync();
                } finally {
                    bout.close();
                }
            } finally {
                in.close();
            }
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

    public static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    /** 上次写入时留的备份，用户误删或者库坏了可以回退 */
    public static File backupFile(Context ctx) {
        return new File(dir(ctx), DEFAULT_NAME + ".bak");
    }
}
