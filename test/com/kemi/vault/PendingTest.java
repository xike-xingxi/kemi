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

        System.out.println("== 网址补全规则 ==");
        // 模拟 PendingActivity 里的 normalizeUrl 逻辑
        check("裸域名补 https", "https://taobao.com".equals(norm("taobao.com")));
        check("已有协议的保持", "https://x.com".equals(norm("https://x.com")));
        check("http 保持", "http://x.com".equals(norm("http://x.com")));
        check("包名含点号会补 https（已知取舍）",
            "https://com.tencent.mm".equals(norm("com.tencent.mm")));

        System.out.println();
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
