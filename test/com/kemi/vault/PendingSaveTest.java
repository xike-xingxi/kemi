package com.kemi.vault;

import com.kemi.vault.autofill.PendingSave;
import com.kemi.vault.crypto.Crypto;

import java.util.ArrayList;
import java.util.List;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * PendingSave 暂存验证（P0-2 的回归网）：
 * 序列化往返 + 「序列化字节经 AES-GCM 加密后才能读回」这条落盘链路。
 * Keystore 取钥是 Android 侧的事，这里用本地密钥替身验证纯 Java 层。
 */
public class PendingSaveTest {

    static int passed = 0;
    static int failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  [通过] " + name); }
        else { failed++; System.out.println("  [失败] " + name); }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. 序列化往返 ==");
        List<PendingSave.Item> items = new ArrayList<>();
        items.add(new PendingSave.Item(
                "bank.com", "bank.com", "zhangsan", "p@ss中文密码", "a@b.com", "13800000000", 123456789L));
        items.add(new PendingSave.Item(
                "com.example.app", "", "user2", "", "", "", 0L));

        byte[] bytes = PendingSave.itemsToBytes(items);
        List<PendingSave.Item> back = PendingSave.itemsFromBytes(bytes);
        check("条数一致", back.size() == 2);
        PendingSave.Item a = back.get(0);
        check("字段全对", "bank.com".equals(a.title) && "bank.com".equals(a.url)
                && "zhangsan".equals(a.username) && "p@ss中文密码".equals(a.password)
                && "a@b.com".equals(a.email) && "13800000000".equals(a.phone)
                && a.capturedAt == 123456789L);
        check("空字段往返", back.get(1).password.isEmpty() && back.get(1).url.isEmpty());

        List<PendingSave.Item> empty = PendingSave.itemsFromBytes(
                PendingSave.itemsToBytes(new ArrayList<PendingSave.Item>()));
        check("空列表往返", empty.isEmpty());

        System.out.println("== 1b. v3 包名与旧格式兼容 ==");
        PendingSave.Item nativeItem = new PendingSave.Item(
                "com.game.app", "", "player1", "pw", "", "", 999L);
        nativeItem.packageName = "com.game.app";
        List<PendingSave.Item> backNative = PendingSave.itemsFromBytes(
                PendingSave.itemsToBytes(java.util.Arrays.asList(nativeItem)));
        check("packageName往返", backNative.size() == 1
                && "com.game.app".equals(backNative.get(0).packageName));
        com.kemi.vault.data.Entry built = backNative.get(0).toEntry("游戏");
        check("toEntry写入包名且不把包名当网址", built.matchesPackage("com.game.app")
                && built.urls.isEmpty());
        PendingSave.Item webItem = new PendingSave.Item(
                "example.com", "example.com", "u", "pw", "", "", 999L);
        com.kemi.vault.data.Entry webBuilt = webItem.toEntry("站点");
        check("toEntry域名补https无包名", webBuilt.urls.size() == 1
                && "https://example.com".equals(webBuilt.urls.get(0))
                && webBuilt.packageNames.isEmpty());

        // 旧格式字节：count + 6 writeUTF + capturedAt
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream dout = new java.io.DataOutputStream(bos);
        dout.writeInt(1);
        dout.writeUTF("old"); dout.writeUTF("old.com"); dout.writeUTF("u");
        dout.writeUTF("pw"); dout.writeUTF(""); dout.writeUTF("");
        dout.writeLong(123L);
        dout.flush();
        List<PendingSave.Item> oldBack = PendingSave.itemsFromBytes(bos.toByteArray());
        check("旧暂存格式可读包名为空", oldBack.size() == 1
                && "old".equals(oldBack.get(0).title)
                && oldBack.get(0).packageName.isEmpty());

        System.out.println("== 2. 加密落盘链路 ==");
        SecretKey key = new SecretKeySpec(Crypto.randomBytes(32), "AES");
        byte[] blob = Crypto.encrypt(key, bytes);
        check("密文里找不到明文密码", !new String(blob, "ISO-8859-1").contains("p@ss"));
        byte[] plain = Crypto.decrypt(key, blob);
        List<PendingSave.Item> restored = PendingSave.itemsFromBytes(plain);
        check("解密后条目一致", restored.size() == 2
                && "p@ss中文密码".equals(restored.get(0).password));

        SecretKey other = new SecretKeySpec(Crypto.randomBytes(32), "AES");
        boolean threw = false;
        try {
            Crypto.decrypt(other, blob);
        } catch (Exception e) {
            threw = true;
        }
        check("错钥匙解不开（GCM 认证）", threw);

        System.out.println();
        System.out.println("PendingSaveTest: 通过 " + passed + "，失败 " + failed);
        if (failed > 0) System.exit(1);
    }
}
