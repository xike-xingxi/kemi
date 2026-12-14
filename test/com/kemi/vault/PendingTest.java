package com.kemi.vault;

import com.kemi.vault.transfer.QrPayload;
import com.kemi.vault.data.Entry;

public class PendingTest {
    static int pass = 0, fail = 0;
    static void check(String n, boolean c) {
        if (c) { pass++; System.out.println("  [通过] " + n); }
        else { fail++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== 二维码载荷（已定不做 UI，但编码逻辑保留）==");

        Entry e = new Entry();
        e.title = "淘宝";
        e.username = "myuser";
        e.email = "me@example.com";
        e.password = "Pa$$w0rd!";
        e.urls.add("https://taobao.com");

        String payload = QrPayload.encode(e);
        check("编码带 KEMI1 前缀", payload.startsWith("KEMI1:"));
        check("载荷可识别", QrPayload.looks(payload));
        check("普通文本不误判", !QrPayload.looks("随便一段话"));

        Entry back = QrPayload.decode(payload);
        check("能解回来", back != null);
        if (back != null) {
            check("标题一致", "淘宝".equals(back.title));
            check("账号一致", "myuser".equals(back.username));
            check("邮箱一致", "me@example.com".equals(back.email));
            check("密码一致", "Pa$$w0rd!".equals(back.password));
            check("网址一致", back.urls.size() == 1 && "https://taobao.com".equals(back.urls.get(0)));
            check("类型是登录", back.type == Entry.TYPE_LOGIN);
        }

        // 特殊字符
        Entry sp = new Entry();
        sp.title = "含特殊字符";
        sp.password = "a\"b'c\\d<e>f&g\n換行";
        String p2 = QrPayload.encode(sp);
        Entry b2 = QrPayload.decode(p2);
        check("特殊字符能往返", b2 != null && sp.password.equals(b2.password));

        // 空内容
        check("空内容解码返回 null", QrPayload.decode("KEMI1:{}") == null);
        check("坏 JSON 返回 null", QrPayload.decode("KEMI1:{坏掉}") == null);
        check("无前缀返回 null", QrPayload.decode("hello") == null);

        System.out.println("== 二维码 v3 字段 ==");
        Entry v3 = new Entry();
        v3.title = "游戏账号";
        v3.username = "player1";
        v3.password = "pw-v3";
        v3.pinned = true;
        v3.type = 1000;
        v3.categoryId = "f_game";
        v3.addPackage("com.game.app");
        v3.createdAt = 1111L;
        v3.updatedAt = 2222L;
        com.kemi.vault.data.Category game =
                new com.kemi.vault.data.Category("f_game", "游戏", false, 1000);
        String p3 = QrPayload.encode(v3, game);
        QrPayload.Decoded d3 = QrPayload.decodeFull(p3);
        check("v3 解码有条目与分类", d3 != null && d3.entry != null && d3.category != null);
        if (d3 != null && d3.entry != null) {
            check("v3 置顶往返", d3.entry.pinned);
            check("v3 包名往返", d3.entry.matchesPackage("com.game.app"));
            check("v3 自定义type不钳制", d3.entry.type == 1000);
            check("v3 categoryId往返", "f_game".equals(d3.entry.categoryId));
            check("v3 id/时间往返", v3.id.equals(d3.entry.id)
                    && d3.entry.createdAt == 1111L && d3.entry.updatedAt == 2222L);
            check("v3 分类定义往返", d3.category != null
                    && "游戏".equals(d3.category.name) && d3.category.number == 1000);
        }
        Entry trashed = new Entry();
        trashed.title = "已删条目";
        trashed.username = "u";
        trashed.deletedAt = 3333L;
        trashed.updatedAt = 3333L;
        QrPayload.Decoded dt = QrPayload.decodeFull(QrPayload.encode(trashed));
        check("v3 软删与墓碑往返", dt != null && dt.entry != null
                && dt.entry.deletedAt == 3333L
                && dt.tombstone != null && dt.tombstone.deletedAt == 3333L
                && trashed.id.equals(dt.tombstone.id));
        // 建议10：纯备注/TOTP/手机/自定义字段条目也能传
        Entry noteOnly = new Entry();
        noteOnly.title = "";
        noteOnly.notes = "只有备注的笔记";
        Entry noteBack = QrPayload.decode(QrPayload.encode(noteOnly));
        check("QR纯备注条目可传", noteBack != null
                && "只有备注的笔记".equals(noteBack.notes));
        Entry totpOnly = new Entry();
        totpOnly.totpSecret = "JBSWY3DPEHPK3PXP";
        Entry totpBack = QrPayload.decode(QrPayload.encode(totpOnly));
        check("QR纯TOTP条目可传", totpBack != null
                && "JBSWY3DPEHPK3PXP".equals(totpBack.totpSecret));
        Entry phoneOnly = new Entry();
        phoneOnly.phone = "13800000000";
        Entry phoneBack = QrPayload.decode(QrPayload.encode(phoneOnly));
        check("QR纯手机条目可传", phoneBack != null
                && "13800000000".equals(phoneBack.phone));

        QrPayload.Decoded dz = QrPayload.decodeFull(QrPayload.encodeTombstone(
                new com.kemi.vault.data.Tombstone("dead-id", 4444L)));
        check("纯墓碑载荷", dz != null && dz.entry == null
                && dz.tombstone != null && "dead-id".equals(dz.tombstone.id));

        System.out.println("== 网址补全规则 ==");
        // 模拟 PendingActivity 里的 normalizeUrl 逻辑
        check("裸域名补 https", "https://taobao.com".equals(norm("taobao.com")));
        check("已有协议的保持", "https://x.com".equals(norm("https://x.com")));
        check("http 保持", "http://x.com".equals(norm("http://x.com")));
        check("包名含点号会补 https（已知取舍）",
            "https://com.tencent.mm".equals(norm("com.tencent.mm")));

        System.out.println();
        // ---- 1.8.2 星N21/N13 QrPayload ----
        check("N21 空墓碑编码返回 null", QrPayload.encodeTombstone(null) == null);
        check("N13 坏算法载荷整条拒", QrPayload.decodeFull(
                "KEMI1:{\"t\":\"x\",\"s\":\"JBSWY3DPEHPK3PXP\",\"a\":\"MD5\"}") == null);
        check("N13 坏密钥载荷整条拒", QrPayload.decodeFull(
                "KEMI1:{\"t\":\"x\",\"s\":\"!!!!\"}") == null);
        QrPayload.Decoded d256 = QrPayload.decodeFull(
                "KEMI1:{\"t\":\"x\",\"s\":\"JBSWY3DPEHPK3PXP\",\"a\":\"SHA-256\"}");
        check("N13 SHA-256 载荷归一", d256 != null && d256.entry != null
                && "SHA256".equals(d256.entry.totpAlgo));


        // T7：自定义字段往返（1.8.6）
        Entry ce = new Entry();
        ce.title = "带自定义";
        ce.username = "u1";
        ce.custom.put("过期", "2027-01-31");
        ce.custom.put("密保问题", "第一只宠物");
        Entry cBack = QrPayload.decode(QrPayload.encode(ce));
        check("T7 自定义字段往返", cBack != null
                && "2027-01-31".equals(cBack.custom.get("过期"))
                && "第一只宠物".equals(cBack.custom.get("密保问题")));
        Entry ce2 = new Entry();
        ce2.title = "空值自定义";
        ce2.custom.put("空字段", "");
        ce2.custom.put("有值", "v");
        Entry cBack2 = QrPayload.decode(QrPayload.encode(ce2));
        check("T7 自定义空值不带回", cBack2 != null
                && "v".equals(cBack2.custom.get("有值"))
                && !cBack2.custom.containsKey("空字段"));

        System.out.println("===== 通过 " + pass + " / 失败 " + fail + " =====");
        if (fail > 0) System.exit(1);
    }

    static String norm(String s) {
        String t = s.trim();
        if (t.isEmpty()) return t;
        if (t.startsWith("http://") || t.startsWith("https://")) return t;
        if (t.contains(".")) return "https://" + t;
        return t;
    }
}
