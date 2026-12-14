package com.kemi.vault;

import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.Totp;
import com.kemi.vault.crypto.VaultFile;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;
import com.kemi.vault.util.DomainUtil;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 1.7.7 新增逻辑补测：F1/F4/F8/F12/S3/S10/S13/T9/T10 */
public class ExtraTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        check("PBKDF2 默认 60 万", Crypto.DEFAULT_ITERATIONS == 600_000);

        // TOTP F12
        check("HOTP 链接拒绝", Totp.parseOtpAuth(
            "otpauth://hotp/X?secret=JBSWY3DPEHPK3PXP&counter=1") == null);
        check("短密钥可用", Totp.isValidSecret("JBSWY3DP"));
        check("短密钥标记偏短", Totp.isShortSecret("JBSWY3DP"));
        Totp.OtpAuth oa = Totp.parseOtpAuth(
            "otpauth://totp/GitHub:me?secret=JBSWY3DPEHPK3PXP&issuer=GitHub");
        check("otpauth label 解析", oa != null && oa.label.contains("GitHub"));

        // 域名 S13
        check("共享托管不同用户不同站", !DomainUtil.siteMatches(
            "alice.github.io", Arrays.asList("https://bob.github.io")));
        check("共享托管同用户命中", DomainUtil.siteMatches(
            "alice.github.io", Arrays.asList("https://alice.github.io/page")));
        check("带端口条目命中无端口页面", DomainUtil.siteMatches(
            "example.com", Arrays.asList("https://example.com:8443/login")));
        check("IDN 归一", DomainUtil.rootDomain("https://例子.测试").startsWith("xn--"));

        // 搜索 F1 多词 AND + 备注不摘原文
        Entry e = new Entry();
        e.title = "淘宝"; e.username = "小号"; e.notes = "申请 API 用，别外传";
        check("多词 AND 命中", e.matchesQuery("淘宝 小号"));
        check("多词 AND 不命中", !e.matchesQuery("淘宝 大号"));
        check("备注命中不摘原文", "备注命中".equals(e.subtitleFor("API")));

        // 合并 F4/F8 + 排序 F1
        Vault v = Vault.create("主密码测试-2026".toCharArray());
        Entry a1 = new Entry(); a1.title = "A"; a1.password = "old"; a1.updatedAt = 1000;
        Entry b1 = new Entry(); b1.title = "B"; b1.updatedAt = 2000;
        v.replaceAll(Arrays.asList(a1, b1));
        check("replaceAll 保留 updatedAt", v.findById(a1.id).updatedAt == 1000);
        check("按最近修改排序", "B".equals(v.entriesSorted(Vault.SORT_UPDATED).get(0).title));
        Entry a2 = a1.copy(); a2.password = "new"; a2.updatedAt = 3000;
        Entry b2 = b1.copy(); b2.updatedAt = 500;
        Vault.MergeResult mr = v.merge(Arrays.asList(a2, b2));
        check("合并更新一条跳过一条", mr.updated == 1 && mr.skipped == 1);
        check("合并覆盖旧密码进历史", v.findById(a1.id).history.size() == 1
                && "old".equals(v.findById(a1.id).history.get(0).password));
        check("跳过标题可查", mr.skippedTitles.contains("B"));

        // 历史上限 T9
        Entry h = new Entry(); h.password = "p0";
        for (int i = 1; i <= 25; i++) h.changePassword("p" + i);
        check("历史上限 20", h.history.size() == 20);
        Entry hc = h.copy();
        hc.history.get(0).password = "mutated";
        check("copy 深拷贝历史", !"mutated".equals(h.history.get(0).password));

        // S3 已锁不复活
        Vault v2 = Vault.create("主密码测试-2026".toCharArray());
        Vault.MasterKeySnapshot snap = v2.snapshotMasterKey();
        v2.lock();
        v2.restoreMasterKey(snap);
        check("已锁 restore 不复活", !v2.isUnlocked());

        // VaultFile 坏输入 T10
        boolean threw = false;
        try { VaultFile.unpack(new byte[]{1, 2, 3}); } catch (Exception ex) { threw = true; }
        check("截断文件抛错", threw);
        Vault v3 = Vault.create("主密码测试-2026".toCharArray());
        byte[] good = v3.toFileBytes();
        byte[] tail = Arrays.copyOf(good, good.length + 3);
        threw = false;
        try { VaultFile.unpack(tail); } catch (Exception ex) { threw = true; }
        check("尾部多余字节抛错", threw);


        // F14 轻量过期识别（1.8.6）
        long today = com.kemi.vault.util.ExpiryUtil.parseDateDays("2026-12-14");
        check("过期日期解析 yyyy-MM-dd", today != Long.MIN_VALUE);
        check("过期日期解析斜杠", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2026/12/14") == today);
        check("过期日期解析中文", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2026年12月14日") == today);
        check("过期日期解析紧凑", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("20261214") == today);
        check("过期日期带后缀文字", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2026-12-20 到期") > today);
        check("坏日期认不出", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2026-13-40") == Long.MIN_VALUE);
        check("非闰年2月29认不出", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2026-02-29") == Long.MIN_VALUE);
        check("闰年2月29可认", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2028-02-29") != Long.MIN_VALUE);
        check("长数字串不误认日期", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("622202612140001") == Long.MIN_VALUE);
        check("五位年不截取误认", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("12027-01-31") == Long.MIN_VALUE);
        check("三位日不截取误认", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("2027-01-311") == Long.MIN_VALUE);
        check("日期前带文字仍可认", com.kemi.vault.util.ExpiryUtil
                .parseDateDays("到期 2027-01-31")
                == com.kemi.vault.util.ExpiryUtil
                        .parseDateDays("2027-01-31"));
        long[] left = new long[1];
        check("已过期判定", com.kemi.vault.util.ExpiryUtil.status(
                "密码过期日", "2026-12-01", today, left)
                == com.kemi.vault.util.ExpiryUtil.EXPIRED && left[0] == -13);
        check("临期判定", com.kemi.vault.util.ExpiryUtil.status(
                "过期", "2027-01-10", today, left)
                == com.kemi.vault.util.ExpiryUtil.EXPIRING);
        check("远期不报警", com.kemi.vault.util.ExpiryUtil.status(
                "过期", "2028-01-10", today, left)
                == com.kemi.vault.util.ExpiryUtil.OK);
        check("非过期键不判定", com.kemi.vault.util.ExpiryUtil.status(
                "备注", "2020-01-01", today, left)
                == com.kemi.vault.util.ExpiryUtil.UNKNOWN);

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
