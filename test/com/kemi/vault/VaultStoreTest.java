package com.kemi.vault;

import com.kemi.vault.data.VaultStore;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

/** T5：VaultStore 原子写/.bak（纯 File 核心，JVM 临时目录测） */
public class VaultStoreTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("kemi-store-test").toFile();
        File target = new File(dir, "default.kemivault");
        VaultStore.writeTo(target, "v1".getBytes("UTF-8"), false);
        check("首次写入可读", "v1".equals(new String(VaultStore.readFile(target), "UTF-8")));
        VaultStore.writeTo(target, "v2".getBytes("UTF-8"), false);
        File bak = new File(dir, "default.kemivault.bak");
        check("第二次写入 .bak 是上一版", bak.exists()
                && "v1".equals(new String(VaultStore.readFile(bak), "UTF-8")));
        VaultStore.writeTo(target, "v3".getBytes("UTF-8"), true);
        check("keepBak 不覆盖备份", "v1".equals(new String(VaultStore.readFile(bak), "UTF-8")));
        check("正式库是新版", "v3".equals(new String(VaultStore.readFile(target), "UTF-8")));
        check("tmp 不残留", !new File(dir, "default.kemivault.tmp").exists());

        boolean threw = false;
        try {
            VaultStore.readAll(new ByteArrayInputStream(new byte[1024]), 100);
        } catch (Exception e) { threw = true; }
        check("readAll 超上限抛错", threw);
        check("readAll 正常", VaultStore.readAll(
                new ByteArrayInputStream("abc".getBytes("UTF-8")), 100).length == 3);

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
