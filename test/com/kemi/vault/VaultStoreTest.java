package com.kemi.vault;

import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.VaultFile;
import com.kemi.vault.data.Category;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;
import com.kemi.vault.data.VaultStore;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** T5：VaultStore 原子写/.bak（纯 File 核心，JVM 临时目录测） */
public class VaultStoreTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }


    static void writeStr(DataOutputStream out, String str) throws Exception {
        byte[] b = str.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    /** 手工造 fmt=2 库文件字节（一条自定义分类 type=1000 条目） */
    static byte[] v2VaultBytes(String pwd, String title) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(2);
        out.writeInt(1);
        writeStr(out, "id-" + title); writeStr(out, title); out.writeInt(1000);
        out.writeInt(0);
        writeStr(out, "u"); writeStr(out, ""); writeStr(out, "");
        writeStr(out, "pw"); writeStr(out, ""); writeStr(out, "SHA1");
        out.writeInt(6); out.writeInt(30);
        writeStr(out, ""); out.writeInt(0); out.writeInt(0);
        out.writeLong(1000); out.writeLong(2000);
        out.flush();
        byte[] salt = Crypto.randomBytes(Crypto.SALT_LEN);
        javax.crypto.SecretKey k = Crypto.deriveKey(
                pwd.toCharArray(), salt, Crypto.MIN_ITERATIONS);
        return VaultFile.pack(Crypto.MIN_ITERATIONS, salt,
                Crypto.encrypt(k, bos.toByteArray()));
    }

    static boolean bakIsV3(File target, String pwd) throws Exception {
        File bak = new File(target.getParentFile(), target.getName() + ".bak");
        return bak.exists() && Vault.open(VaultStore.readFile(bak),
                pwd.toCharArray()).loadedFormatVersion() == 3;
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

        // B-3：迁移首次 v3 落盘后刷新 .bak，.bak 不再是 v2 旧库
        // （旧版打开 v3 主库报错回退 .bak 时，.bak 也是 v3，
        // 明确报错而不是静默回滚覆盖新数据）
        File mig = new File(dir, "mig.kemivault");
        VaultStore.writeTo(mig, "v2旧库字节".getBytes("UTF-8"), false);
        Vault v3 = Vault.create("b3测试主密码".toCharArray());
        byte[] v3Bytes = v3.toFileBytes();
        VaultStore.writeTo(mig, v3Bytes, false);
        File migBak = new File(dir, "mig.kemivault.bak");
        check("B-3 刷新前.bak仍是v2", "v2旧库字节".equals(
                new String(VaultStore.readFile(migBak), "UTF-8")));
        VaultStore.refreshBackupFromCurrent(mig);
        check("B-3 刷新后.bak为v3库字节",
                Arrays.equals(VaultStore.readFile(migBak), v3Bytes));
        check("B-3 .bak按v3打开", Vault.open(VaultStore.readFile(migBak),
                "b3测试主密码".toCharArray()).loadedFormatVersion() == 3);
        check("B-3 刷新不残留tmp",
                !new File(dir, "mig.kemivault.bak.tmp").exists());

        // 刷新失败不毁主库与旧 .bak（bak.tmp 被占成目录模拟写失败）
        File bakTmp = new File(dir, "mig.kemivault.bak.tmp");
        bakTmp.mkdirs();
        boolean refreshThrew = false;
        try {
            VaultStore.refreshBackupFromCurrent(mig);
        } catch (Exception e) { refreshThrew = true; }
        check("B-3 刷新失败抛错", refreshThrew);
        check("B-3 刷新失败主库完好",
                Arrays.equals(VaultStore.readFile(mig), v3Bytes));
        check("B-3 刷新失败旧.bak完好",
                Arrays.equals(VaultStore.readFile(migBak), v3Bytes));
        bakTmp.delete();

        // ---- B-3R：v2 库首次动作覆盖导入，首次落盘 .bak 须刷新为 v3 ----
        // 路1：覆盖导入旧版（v2）备份
        File f1 = new File(dir, "b3r-old.kemivault");
        VaultStore.writeTo(f1, v2VaultBytes("老密码", "DiskOld1"), false);
        VaultStore.writeTo(f1, v2VaultBytes("老密码", "DiskCur1"), false);
        Vault cur1 = Vault.open(VaultStore.readFile(f1), "老密码".toCharArray());
        cur1.syncCategoriesFromStoreIfMigrating(Arrays.asList(
                new Category("f_api", "API", false, 1000)));
        Vault oldBk = Vault.open(v2VaultBytes("老密码", "OldBackup"),
                "老密码".toCharArray());
        cur1.replaceWithVault(oldBk);
        check("B-3R 覆盖旧备份后磁盘标志仍在", cur1.isDiskMigrationPending()
                && !cur1.isCategoryImportPending());
        VaultStore.writeVaultFileTo(f1, cur1.toFileBytes(), false, cur1);
        check("B-3R 覆盖旧备份首次落盘.bak为v3", bakIsV3(f1, "老密码")
                && Arrays.equals(VaultStore.readFile(
                        new File(dir, "b3r-old.kemivault.bak")),
                        VaultStore.readFile(f1)));
        check("B-3R 覆盖旧备份落盘后标志清且分类保留",
                !cur1.isDiskMigrationPending()
                        && cur1.categoryById("f_api") != null
                        && cur1.findById("id-OldBackup") != null);

        // 路2：覆盖导入 v3 备份
        File f2 = new File(dir, "b3r-v3.kemivault");
        VaultStore.writeTo(f2, v2VaultBytes("老密码", "DiskOld2"), false);
        VaultStore.writeTo(f2, v2VaultBytes("老密码", "DiskCur2"), false);
        Vault cur2 = Vault.open(VaultStore.readFile(f2), "老密码".toCharArray());
        Vault src2 = Vault.create("新密码".toCharArray());
        Entry se = new Entry();
        se.title = "SrcEntry"; se.username = "u"; se.password = "pw";
        src2.save(se);
        cur2.replaceWithVault(src2);
        check("B-3R 覆盖v3备份后磁盘标志仍在", cur2.isDiskMigrationPending()
                && !cur2.isCategoryImportPending());
        VaultStore.writeVaultFileTo(f2, cur2.toFileBytes(), false, cur2);
        check("B-3R 覆盖v3备份首次落盘.bak为v3", bakIsV3(f2, "老密码")
                && !cur2.isDiskMigrationPending()
                && cur2.entries().size() == 1);

        // 对照：合并导入旧备份，首次落盘 .bak 照常刷新
        File f3 = new File(dir, "b3r-merge.kemivault");
        VaultStore.writeTo(f3, v2VaultBytes("老密码", "DiskOld3"), false);
        VaultStore.writeTo(f3, v2VaultBytes("老密码", "DiskCur3"), false);
        Vault cur3 = Vault.open(VaultStore.readFile(f3), "老密码".toCharArray());
        cur3.mergeVault(Vault.open(v2VaultBytes("老密码", "MergeIn"),
                "老密码".toCharArray()));
        VaultStore.writeVaultFileTo(f3, cur3.toFileBytes(), false, cur3);
        check("B-3R 合并导入首次落盘.bak为v3", bakIsV3(f3, "老密码")
                && !cur3.isDiskMigrationPending());

        // 对照：普通 v2 解锁直接保存，.bak 刷新不回退
        File f4 = new File(dir, "b3r-plain.kemivault");
        VaultStore.writeTo(f4, v2VaultBytes("老密码", "DiskOld4"), false);
        VaultStore.writeTo(f4, v2VaultBytes("老密码", "DiskCur4"), false);
        Vault cur4 = Vault.open(VaultStore.readFile(f4), "老密码".toCharArray());
        VaultStore.writeVaultFileTo(f4, cur4.toFileBytes(), false, cur4);
        check("B-3R 普通v2保存.bak刷新为v3", bakIsV3(f4, "老密码")
                && !cur4.isDiskMigrationPending()
                && !cur4.isCategoryImportPending());

        // v3 库覆盖导入不误刷新：日常 .bak=上一版语义不变
        File f5 = new File(dir, "b3r-daily.kemivault");
        Vault daily = Vault.create("日常密码".toCharArray());
        Entry d1 = new Entry();
        d1.title = "Daily1"; d1.username = "u"; d1.password = "pw";
        daily.save(d1);
        VaultStore.writeVaultFileTo(f5, daily.toFileBytes(), false, daily);
        byte[] prevMain = VaultStore.readFile(f5);
        Entry d2 = new Entry();
        d2.title = "Daily2"; d2.username = "u"; d2.password = "pw";
        daily.save(d2);
        VaultStore.writeVaultFileTo(f5, daily.toFileBytes(), false, daily);
        prevMain = VaultStore.readFile(f5);
        Vault cur5 = Vault.open(prevMain, "日常密码".toCharArray());
        cur5.replaceWithVault(src2);
        VaultStore.writeVaultFileTo(f5, cur5.toFileBytes(), false, cur5);
        check("B-3R v3覆盖导入.bak为上一版不误刷新",
                Arrays.equals(VaultStore.readFile(
                        new File(dir, "b3r-daily.kemivault.bak")), prevMain)
                        && !Arrays.equals(VaultStore.readFile(
                                new File(dir, "b3r-daily.kemivault.bak")),
                                VaultStore.readFile(f5)));

        // .bak 刷新失败：不清磁盘标志，下次保存重试刷新；
        // 重试前分类门控已关，SP 灌不回来
        File f6 = new File(dir, "b3r-retry.kemivault");
        VaultStore.writeTo(f6, v2VaultBytes("老密码", "DiskOld6"), false);
        VaultStore.writeTo(f6, v2VaultBytes("老密码", "DiskCur6"), false);
        Vault cur6 = Vault.open(VaultStore.readFile(f6), "老密码".toCharArray());
        File bak6Tmp = new File(dir, "b3r-retry.kemivault.bak.tmp");
        bak6Tmp.mkdirs();
        // keepBak 写回路（解锁恢复同款）：轮换不走，刷新必失败
        VaultStore.writeVaultFileTo(f6, cur6.toFileBytes(), true, cur6);
        check("B-3R 刷新失败主库已v3.bak仍v2标志留",
                Vault.open(VaultStore.readFile(f6), "老密码".toCharArray())
                        .loadedFormatVersion() == 3
                        && !bakIsV3(f6, "老密码")
                        && cur6.isDiskMigrationPending()
                        && !cur6.isCategoryImportPending());
        check("B-3R 刷新失败重试前SP灌不回",
                !cur6.syncCategoriesFromStoreIfMigrating(Arrays.asList(
                        new Category("f_api", "SP旧名", false, 1000))));
        bak6Tmp.delete();
        VaultStore.writeVaultFileTo(f6, cur6.toFileBytes(), false, cur6);
        check("B-3R 下次保存重试刷新.bak为v3标志清", bakIsV3(f6, "老密码")
                && Arrays.equals(VaultStore.readFile(
                        new File(dir, "b3r-retry.kemivault.bak")),
                        VaultStore.readFile(f6))
                && !cur6.isDiskMigrationPending());

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
