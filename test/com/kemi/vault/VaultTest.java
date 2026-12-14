package com.kemi.vault;

import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.VaultFile;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;
import java.util.ArrayList;
import java.util.List;

public class VaultTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        char[] PWD = "我的主密码-2026".toCharArray();

        System.out.println("== 建库 ==");
        Vault v = Vault.create(PWD);
        check("建库后已解锁", v.isUnlocked());
        check("新建库为空", v.entries().size() == 0);

        System.out.println("== 增删改 ==");
        Entry e = new Entry();
        e.title = "淘宝"; e.username = "myuser"; e.password = "pw1";
        e.urls.add("https://taobao.com");
        v.save(e);
        check("新增后有一条", v.entries().size() == 1);

        Entry e2 = e.copy();
        e2.password = "pw2";
        e2.updatedAt = System.currentTimeMillis() + 1000;
        v.save(e2);
        check("同 id 保存是更新不是新增", v.entries().size() == 1);
        check("密码已更新", "pw2".equals(v.findById(e.id).password));

        Entry g = new Entry();
        g.title = "GitHub"; g.username = "gh";
        v.save(g);
        check("第二条", v.entries().size() == 2);
        check("按标题排序", "GitHub".equals(v.entriesSorted().get(0).title));

        check("删除成功", v.delete(g.id));
        check("删除后剩一条", v.entries().size() == 1);
        check("删不存在的返回 false", !v.delete("no-such-id"));

        System.out.println("== 落盘与重新打开 ==");
        byte[] fileBytes = v.toFileBytes();
        check("库文件非空", fileBytes.length > 100);

        Vault reopened = Vault.open(fileBytes, "我的主密码-2026".toCharArray());
        check("用正确密码能打开", reopened.isUnlocked());
        check("条目数一致", reopened.entries().size() == 1);
        check("条目内容一致", "淘宝".equals(reopened.entries().get(0).title));

        boolean wrongRejected = false;
        try {
            Vault.open(fileBytes, "错的密码".toCharArray());
        } catch (Vault.WrongPasswordException ex) {
            wrongRejected = true;
        }
        check("错误密码被拒绝", wrongRejected);

        // 用另一个错误密码再试，确认不是偶然
        boolean wrong2 = false;
        try { Vault.open(fileBytes, "我的主密码-202".toCharArray()); }
        catch (Vault.WrongPasswordException ex) { wrong2 = true; }
        check("差一个字符也进不去", wrong2);

        System.out.println("== 锁定 ==");
        reopened.lock();
        check("锁定后状态为未解锁", !reopened.isUnlocked());
        boolean lockedRejects = false;
        try { reopened.entries(); } catch (IllegalStateException ex) { lockedRejects = true; }
        check("锁定后读条目被拒", lockedRejects);
        boolean saveRejects = false;
        try { reopened.save(new Entry()); } catch (IllegalStateException ex) { saveRejects = true; }
        check("锁定后写条目被拒", saveRejects);

        System.out.println("== 改主密码 ==");
        Vault v2 = Vault.create("旧密码".toCharArray());
        Entry x = new Entry(); x.title = "测试"; x.password = "secret";
        v2.save(x);
        v2.changeMasterPassword("新密码".toCharArray());
        byte[] b2 = v2.toFileBytes();
        check("用新密码能开", Vault.open(b2, "新密码".toCharArray()).entries().size() == 1);
        boolean oldFail = false;
        try { Vault.open(b2, "旧密码".toCharArray()); }
        catch (Vault.WrongPasswordException ex) { oldFail = true; }
        check("旧密码失效", oldFail);

        System.out.println("== 改密回滚（落盘失败时退回旧密钥） ==");
        Vault v3 = Vault.create("回滚旧密码".toCharArray());
        Entry y = new Entry(); y.title = "回滚测试"; y.password = "s3cret";
        v3.save(y);
        Vault.MasterKeySnapshot snap = v3.snapshotMasterKey();
        v3.changeMasterPassword("回滚新密码".toCharArray());
        v3.restoreMasterKey(snap);
        byte[] b3 = v3.toFileBytes();
        check("回滚后用旧密码能开", Vault.open(b3, "回滚旧密码".toCharArray()).entries().size() == 1);
        boolean newFail = false;
        try { Vault.open(b3, "回滚新密码".toCharArray()); }
        catch (Vault.WrongPasswordException ex) { newFail = true; }
        check("回滚后新密码打不开（内存已退回旧密钥）", newFail);

        System.out.println("== 改密迭代次数升级/不降级 ==");
        // 手工造一个指定迭代次数的库文件，模拟老库（低迭代）与高迭代库
        for (int[] tc : new int[][]{
                {Crypto.MIN_ITERATIONS, Crypto.DEFAULT_ITERATIONS},   // 低迭代改密升到默认
                {700_000, 700_000}}) {                               // 高于默认不降级
            int oldIter = tc[0], expectIter = tc[1];
            byte[] salt = Crypto.randomBytes(Crypto.SALT_LEN);
            javax.crypto.SecretKey k = Crypto.deriveKey("老库密码".toCharArray(), salt, oldIter);
            Entry e0 = new Entry(); e0.title = "迭代测试"; e0.password = "pw";
            List<Entry> one = new ArrayList<>(); one.add(e0);
            byte[] oldFile = VaultFile.pack(oldIter, salt,
                    Crypto.encrypt(k, Entry.serializeAll(one)));

            Vault ov = Vault.open(oldFile, "老库密码".toCharArray());
            ov.changeMasterPassword("老库新密码".toCharArray());
            byte[] newFile = ov.toFileBytes();
            check("改密后文件头迭代 " + oldIter + " -> " + expectIter,
                    VaultFile.unpack(newFile).iterations == expectIter);
            check("改密后新密码能开（迭代 " + expectIter + "）",
                    Vault.open(newFile, "老库新密码".toCharArray()).entries().size() == 1);
        }

        // 低迭代库改密后回滚：迭代次数必须随快照一起退回，
        // 否则文件头会写「旧密钥 + 新迭代数」，旧密码打不开
        {
            int lowIter = Crypto.MIN_ITERATIONS;
            byte[] salt = Crypto.randomBytes(Crypto.SALT_LEN);
            javax.crypto.SecretKey k = Crypto.deriveKey("回滚老密码".toCharArray(), salt, lowIter);
            Entry e0 = new Entry(); e0.title = "回滚迭代"; e0.password = "pw";
            List<Entry> one = new ArrayList<>(); one.add(e0);
            byte[] oldFile = VaultFile.pack(lowIter, salt,
                    Crypto.encrypt(k, Entry.serializeAll(one)));

            Vault rv = Vault.open(oldFile, "回滚老密码".toCharArray());
            Vault.MasterKeySnapshot rsnap = rv.snapshotMasterKey();
            rv.changeMasterPassword("回滚新密码2".toCharArray());
            rv.restoreMasterKey(rsnap);
            byte[] rolled = rv.toFileBytes();
            check("低迭代回滚后文件头迭代仍为 " + lowIter,
                    VaultFile.unpack(rolled).iterations == lowIter);
            check("低迭代回滚后旧密码能开",
                    Vault.open(rolled, "回滚老密码".toCharArray()).entries().size() == 1);
        }

        System.out.println("== 合并导入 ==");
        // 注意：Vault.save() 会把 updatedAt 设为当前时间，这是正常行为
        // （真实使用中任何保存都代表"刚刚改过"）。所以冲突测试要直接构造
        // 条目列表调 merge，绕过 save 的时间戳覆盖。
        long t0 = System.currentTimeMillis();

        Vault src = Vault.create("源库密码".toCharArray());
        Entry a1 = new Entry(); a1.title = "A1";
        Entry a2 = new Entry(); a2.title = "A2";
        src.save(a1); src.save(a2);

        Vault dst = Vault.create("目标密码".toCharArray());
        Entry dup = a1.copy();
        dup.title = "A1-旧版";
        dst.save(dup);

        // 制造场景：目标库里 a1 的时间戳比来源旧，来源应该赢
        dst.findById(a1.id).updatedAt = t0 - 5000;
        src.findById(a1.id).updatedAt = t0;

        List<Entry> incoming = new java.util.ArrayList<>();
        for (Entry se : src.entries()) incoming.add(se.copy());
        Vault.MergeResult mr = dst.merge(incoming);
        check("A1 走了更新分支", mr.updated == 1);
        check("合并后共 2 条", dst.entries().size() == 2);
        check("A1 被新版本覆盖", "A1".equals(dst.findById(a1.id).title));

        // 反向：目标比来源新，不该被覆盖
        Vault dst2 = Vault.create("另一密码".toCharArray());
        Entry newer = a2.copy();
        newer.title = "A2-更新";
        dst2.save(newer);
        dst2.findById(a2.id).updatedAt = t0;
        src.findById(a2.id).updatedAt = t0 - 5000;

        List<Entry> incoming2 = new java.util.ArrayList<>();
        for (Entry se : src.entries()) incoming2.add(se.copy());
        Vault.MergeResult mr2 = dst2.merge(incoming2);
        check("目标更新时跳过", mr2.skipped >= 1);
        check("目标版本保留", "A2-更新".equals(dst2.findById(a2.id).title));

        System.out.println("== 并发保存与删改（B-3）==");
        {
            Vault cv = Vault.create("并发密码".toCharArray());
            for (int i = 0; i < 50; i++) {
                Entry ce = new Entry(); ce.title = "条目" + i; ce.password = "pw" + i;
                cv.save(ce);
            }
            final java.util.concurrent.atomic.AtomicReference<Throwable> err =
                    new java.util.concurrent.atomic.AtomicReference<>();
            Thread mutator = new Thread(() -> {
                try {
                    for (int i = 0; i < 300; i++) {
                        Entry ce = new Entry(); ce.title = "临时" + i;
                        cv.save(ce);
                        cv.delete(ce.id);
                        if (i % 50 == 0) {
                            java.util.List<Entry> inc = new ArrayList<>();
                            Entry m = new Entry(); m.title = "合并" + i;
                            inc.add(m);
                            cv.merge(inc);
                        }
                    }
                } catch (Throwable t) { err.compareAndSet(null, t); }
            });
            Thread saver = new Thread(() -> {
                try {
                    for (int i = 0; i < 300; i++) {
                        // 序列化迭代快照，与删改并发不得 CME
                        byte[] b = cv.toFileBytes();
                        if (b.length == 0) throw new IllegalStateException("空库文件");
                        for (Entry ce : cv.entries()) { if (ce.title == null) throw new IllegalStateException(); }
                    }
                } catch (Throwable t) { err.compareAndSet(null, t); }
            });
            mutator.start(); saver.start();
            mutator.join(); saver.join();
            check("并发保存与删改/merge 不崩", err.get() == null);
            if (err.get() != null) err.get().printStackTrace();

            // entries() 快照迭代不受之后删改影响
            java.util.List<Entry> snapList = cv.entries();
            int snapSize = snapList.size();
            Entry extra = new Entry(); extra.title = "快照外新增";
            cv.save(extra);
            int iterated = 0;
            for (Entry ce : snapList) iterated++;
            check("entries 快照迭代不受删改影响", iterated == snapSize);

            // 并发结束后落盘内容与内存一致
            Vault reopened2 = Vault.open(cv.toFileBytes(), "并发密码".toCharArray());
            check("并发后落盘内容一致",
                    reopened2.entries().size() == cv.entries().size()
                            && reopened2.findById(extra.id) != null);
        }

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
