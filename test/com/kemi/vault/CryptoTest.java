package com.kemi.vault;

import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.VaultFile;
import com.kemi.vault.data.Entry;

import javax.crypto.SecretKey;
import java.util.ArrayList;
import java.util.List;

/** 纯 JVM 上跑的验证程序，不需要 Android 环境 */
public class CryptoTest {

    static int passed = 0;
    static int failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  [通过] " + name); }
        else { failed++; System.out.println("  [失败] " + name); }
    }

    public static void main(String[] args) throws Exception {
        // 测试用低迭代次数，否则每次跑都要等好几秒
        final int ITER = 100_000;
        final char[] PWD = "测试主密码-abc123".toCharArray();

        System.out.println("== 1. 密钥派生 ==");
        byte[] salt = Crypto.randomBytes(Crypto.SALT_LEN);
        long t0 = System.currentTimeMillis();
        SecretKey k1 = Crypto.deriveKey(PWD, salt, ITER);
        long cost = System.currentTimeMillis() - t0;
        SecretKey k2 = Crypto.deriveKey(PWD, salt, ITER);
        check("同密码同盐派生结果一致", java.util.Arrays.equals(k1.getEncoded(), k2.getEncoded()));
        check("不同盐派生不同密钥",
            !java.util.Arrays.equals(k1.getEncoded(),
                Crypto.deriveKey(PWD, Crypto.randomBytes(Crypto.SALT_LEN), ITER).getEncoded()));
        check("错误密码派生不同密钥",
            !java.util.Arrays.equals(k1.getEncoded(),
                Crypto.deriveKey("错密码".toCharArray(), salt, ITER).getEncoded()));
        System.out.println("  派生耗时 " + cost + "ms（正式 310000 次约 " + (cost * 310 / 100) + "ms）");

        // 已知向量（跨实现一致性）：固定盐 0x00..0x1F + 上面的中文测试密码 + 100000 次。
        // 期望值由桌面 SunJCE 实跑得到，并与 Python hashlib.pbkdf2_hmac(UTF-8 编码)
        // 独立实现核对一致——证明本实现把密码字符按 UTF-8 编码。
        // 哪天换了派生编码（比如真机 Conscrypt 行为不同），这条会立刻红，
        // 提醒「整库打不开」级别的兼容事故。**改 deriveKey 前先想清楚这条。**
        byte[] fixedSalt = new byte[32];
        for (int i = 0; i < fixedSalt.length; i++) fixedSalt[i] = (byte) i;
        String vecHex = Crypto.hex(Crypto.deriveKey(PWD, fixedSalt, ITER).getEncoded());
        check("PBKDF2 已知向量（UTF-8 编码，跨实现核对过）",
            "fbad27e44087682307d9316cae830361d2e7ee3d0988e09922b8f2d144d45953".equals(vecHex));

        System.out.println("== 2. 加解密往返 ==");
        String plain = "阿里云控制台 账号 admin 密码 k#9Vx!mQ2$Lp7Rt";
        byte[] blob = Crypto.encrypt(k1, plain.getBytes("UTF-8"));
        byte[] back = Crypto.decrypt(k1, blob);
        check("解密结果与原文一致", plain.equals(new String(back, "UTF-8")));
        check("密文不等于明文", !plain.equals(new String(blob, "ISO-8859-1")));
        check("每次加密密文不同（nonce 随机）",
            !java.util.Arrays.equals(blob, Crypto.encrypt(k1, plain.getBytes("UTF-8"))));

        System.out.println("== 3. 篡改检测 ==");
        byte[] tampered = blob.clone();
        tampered[tampered.length - 1] ^= 0x01;
        boolean caught = false;
        try { Crypto.decrypt(k1, tampered); } catch (Exception e) { caught = true; }
        check("密文被改一位就解不开", caught);

        byte[] tampered2 = blob.clone();
        tampered2[0] ^= 0x01;
        caught = false;
        try { Crypto.decrypt(k1, tampered2); } catch (Exception e) { caught = true; }
        check("nonce 被改就解不开", caught);

        SecretKey wrongKey = Crypto.deriveKey("错密码".toCharArray(), salt, ITER);
        caught = false;
        try { Crypto.decrypt(wrongKey, blob); } catch (Exception e) { caught = true; }
        check("错误密钥解不开", caught);

        System.out.println("== 4. 库文件打包 ==");
        byte[] packed = VaultFile.pack(ITER, salt, blob);
        check("打包后带正确魔数", packed.length > 9
            && new String(packed, 0, 9, "US-ASCII").equals("KEMIVAULT"));
        VaultFile.Header h = VaultFile.unpack(packed);
        check("拆包版本号正确", h.version == 1);
        check("拆包迭代次数正确", h.iterations == ITER);
        check("拆包盐一致", java.util.Arrays.equals(h.salt, salt));
        check("拆包密文一致", java.util.Arrays.equals(h.body, blob));
        check("拆包后能解密", plain.equals(new String(
            Crypto.decrypt(Crypto.deriveKey(PWD, h.salt, h.iterations), h.body), "UTF-8")));

        byte[] badMagic = packed.clone();
        badMagic[0] = 'X';
        caught = false;
        try { VaultFile.unpack(badMagic); } catch (Exception e) { caught = true; }
        check("非本格式文件被拒绝", caught);

        System.out.println("== 5. 条目序列化 ==");
        List<Entry> list = new ArrayList<>();
        Entry e = new Entry();
        e.title = "阿里云";
        e.urls.add("https://aliyun.com");
        e.urls.add("https://signin.aliyun.com");
        e.username = "admin";
        e.email = "me@example.com";
        e.password = "初始密码";
        e.totpSecret = "JBSWY3DPEHPK3PXP";
        e.notes = "密保问题：小学名称";
        e.custom.put("PIN码", "8848");
        e.custom.put("安全信箱", "bak@example.com");
        e.changePassword("第二个密码");
        list.add(e);

        Entry note = new Entry();
        note.type = Entry.TYPE_NOTE;
        note.title = "路由器后台";
        note.notes = "多行备注\n第二行";
        list.add(note);

        byte[] ser = Entry.serializeAll(list);
        List<Entry> back2 = Entry.deserializeAll(ser);
        check("条目数量一致", back2.size() == 2);
        Entry r = back2.get(0);
        check("标题往返", "阿里云".equals(r.title));
        check("多网址往返", r.urls.size() == 2 && "https://signin.aliyun.com".equals(r.urls.get(1)));
        check("邮箱往返", "me@example.com".equals(r.email));
        check("TOTP 密钥往返", "JBSWY3DPEHPK3PXP".equals(r.totpSecret));
        check("自定义字段往返", r.custom.size() == 2 && "8848".equals(r.custom.get("PIN码")));
        check("改密码保留了历史", r.history.size() == 1 && "初始密码".equals(r.history.get(0).password));
        check("当前密码是新值", "第二个密码".equals(r.password));
        check("多行备注往返", back2.get(1).notes.contains("\n"));
        check("类型往返", back2.get(1).type == Entry.TYPE_NOTE);
        check("id 参与往返且稳定", e.id.equals(r.id));

        System.out.println("== 6. 常数时间比较 ==");
        byte[] a1 = {1, 2, 3}, a2 = {1, 2, 3}, a3 = {1, 2, 4};
        check("相同内容返回 true", Crypto.constantTimeEquals(a1, a2));
        check("不同内容返回 false", !Crypto.constantTimeEquals(a1, a3));
        check("null 返回 false", !Crypto.constantTimeEquals(null, a1));

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
