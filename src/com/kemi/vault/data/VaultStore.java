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

    /** 库文件是否存在 */
    public static boolean exists(Context ctx) {
        return defaultFile(ctx).exists();
    }

    /** 读库文件字节，不存在返回 null */
    public static byte[] read(Context ctx) throws Exception {
        File f = defaultFile(ctx);
        if (!f.exists()) return null;
        return readFile(f);
    }

    /** 写库文件。先写临时文件再改名，防止写到一半断电把原库弄坏。 */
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
            File bak = new File(target.getParentFile(), DEFAULT_NAME + ".bak");
            target.renameTo(bak);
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
