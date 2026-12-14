package com.kemi.vault;

import com.kemi.vault.util.DomainUtil;
import java.util.*;

public class DomainTest {
    static int pass = 0, fail = 0;

    static void eq(String what, String got, String want) {
        if (want.equals(got)) { pass++; }
        else { fail++; System.out.println("  [X] " + what + " -> '" + got + "' 期望 '" + want + "'"); }
    }

    static void ok(String what, boolean cond) {
        if (cond) pass++; else { fail++; System.out.println("  [X] " + what); }
    }

    public static void main(String[] a) {
        // 各种写法都要归到同一个主域名
        eq("完整URL", DomainUtil.rootDomain("https://www.taobao.com/item?id=1"), "taobao.com");
        eq("裸域名", DomainUtil.rootDomain("taobao.com"), "taobao.com");
        eq("带www", DomainUtil.rootDomain("www.taobao.com"), "taobao.com");
        eq("手机站", DomainUtil.rootDomain("m.taobao.com"), "taobao.com");
        eq("带端口", DomainUtil.rootDomain("http://localhost:8080/x"), "localhost:8080");
        eq("子域名", DomainUtil.rootDomain("https://mail.google.com/mail/u/0"), "google.com");
        eq("大写", DomainUtil.rootDomain("HTTPS://WWW.TAOBAO.COM"), "taobao.com");
        eq("com.cn", DomainUtil.rootDomain("www.icbc.com.cn/login"), "icbc.com.cn");
        eq("IP", DomainUtil.rootDomain("http://192.168.1.1:80/admin"), "192.168.1.1");
        eq("带userinfo", DomainUtil.rootDomain("http://u@qq.com/x"), "qq.com");
        eq("随手写中文", DomainUtil.rootDomain("淘宝"), "");
        eq("空", DomainUtil.rootDomain(""), "");
        eq("null", DomainUtil.rootDomain(null), "");
        eq("只有协议", DomainUtil.rootDomain("https://"), "");

        // 同站判定必须真的对上
        ok("淘宝两种写法同站",
            DomainUtil.rootDomain("taobao.com").equals(
            DomainUtil.rootDomain("https://www.taobao.com/x")));
        ok("不同站不同组",
            !DomainUtil.rootDomain("taobao.com").equals(
             DomainUtil.rootDomain("jd.com")));

        // 多网址取 keys
        List<String> urls = Arrays.asList("https://a.taobao.com", "b.jd.com", "taobao.com", "");
        List<String> keys = DomainUtil.domainKeys(urls);
        ok("多网址去重归组", keys.size() == 2);
        ok("含taobao", keys.contains("taobao.com"));
        ok("含jd", keys.contains("jd.com"));

        // 建议
        ok("输入tao建议淘宝", !DomainUtil.suggest("tao", 4).isEmpty());
        String first = DomainUtil.suggest("tao", 4).get(0)[0];
        eq("建议首项", first, "taobao.com");
        ok("空输入不弹", DomainUtil.suggest("", 4).isEmpty());
        ok("写完整了不弹", DomainUtil.suggest("github.com", 4).isEmpty());
        ok("按中文名也能搜", !DomainUtil.suggest("淘宝", 4).isEmpty());

        // ---- 历史记录建议（宝宝自己的站） ----
        List<String[]> known = new ArrayList<>();
        known.add(new String[]{"补天", "buttiannet"});
        known.add(new String[]{"淘宝", "taobao.com"});
        known.add(new String[]{"GitHub", "github.com"});

        // 输 buttiannet 的开头，必须能给出补天这条
        List<String[]> r1 = DomainUtil.suggestFromKnown("butt", known, null, 4);
        ok("自建站能被提示", !r1.isEmpty());
        if (!r1.isEmpty()) eq("提示的是补天", r1.get(0)[0], "补天");

        // 输中文名也能搜到
        List<String[]> r2 = DomainUtil.suggestFromKnown("补天", known, null, 4);
        ok("按自己的命名搜得到", !r2.isEmpty());

        // 已经写完整了就不再提示
        List<String[]> r3 = DomainUtil.suggestFromKnown("buttiannet", known, null, 4);
        ok("写完整不重复提示", r3.isEmpty());

        // 排除自己那条
        List<String[]> excl = new ArrayList<>();
        excl.add(new String[]{"补天", "buttiannet"});
        List<String[]> r4 = DomainUtil.suggestFromKnown("butt", known, excl, 4);
        ok("排除自己那条", r4.isEmpty());

        // 空输入不弹
        ok("空输入不弹历史", DomainUtil.suggestFromKnown("", known, null, 4).isEmpty());

        // ---- 1.8.2 星N9/N12 ----
        ok("userinfo 不污染归组", "example.com:8443".equals(
                DomainUtil.rootDomain("https://user:secret@www.example.com:8443/x")));
        ok("共享托管取租户域", "alice.github.io".equals(
                DomainUtil.rootDomain("https://alice.github.io/blog")));
        ok("azurewebsites 取租户域", "bob.azurewebsites.net".equals(
                DomainUtil.rootDomain("https://bob.azurewebsites.net/")));
        ok("me.uk 二级后缀", "example.me.uk".equals(
                DomainUtil.rootDomain("https://www.example.me.uk/")));
        ok("尾点归一", "example.com".equals(
                DomainUtil.rootDomain("example.com.")));
        ok("坏端口拒绝", DomainUtil.rootDomain("https://example.com:abc/").isEmpty());
        ok("掩码 userinfo", DomainUtil.maskUserinfo(
                "https://user:secret@example.com/").contains("***@example.com")
                && !DomainUtil.maskUserinfo(
                "https://user:secret@example.com/").contains("secret"));
        ok("http 白名单", DomainUtil.isHttpUrl("https://example.com")
                && DomainUtil.isHttpUrl("example.com")
                && !DomainUtil.isHttpUrl("intent://x")
                && !DomainUtil.isHttpUrl("javascript:alert(1)"));
        ok("双边端口不同不互填", !DomainUtil.siteMatches("example.com:8443",
                Arrays.asList("https://example.com:9443/")));
        ok("单边端口仍命中", DomainUtil.siteMatches("example.com:8443",
                Arrays.asList("https://example.com/")));

        System.out.println("===== 通过 " + pass + " / 失败 " + fail + " =====");
        if (fail > 0) System.exit(1);
    }
}
