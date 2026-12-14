package com.kemi.vault;

import com.kemi.vault.autofill.AutofillMatcher;
import com.kemi.vault.util.DomainUtil;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Autofill 站点匹配验证（P0-1 的回归网）：
 * 注册域等值才命中，钓鱼域名、子串包含一律不许过。
 */
public class AutofillMatchTest {

    static int passed = 0;
    static int failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  [通过] " + name); }
        else { failed++; System.out.println("  [失败] " + name); }
    }

    static List<String> urls(String... u) {
        return Arrays.asList(u);
    }

    public static void main(String[] args) {
        System.out.println("== 1. 正常命中 ==");
        check("同域命中", DomainUtil.siteMatches(
                "bank.com", urls("https://bank.com/login")));
        check("子域页面命中主条目", DomainUtil.siteMatches(
                "login.bank.com", urls("https://bank.com")));
        check("条目带 www 页面不带也命中", DomainUtil.siteMatches(
                "bank.com", urls("https://www.bank.com/path?a=1")));
        check("多网址任一命中", DomainUtil.siteMatches(
                "mail.example.com", urls("https://a.com", "https://example.com")));
        check("com.cn 二级后缀同站", DomainUtil.siteMatches(
                "icbc.com.cn", urls("https://www.icbc.com.cn")));
        check("带端口同站", DomainUtil.siteMatches(
                "192.168.1.1:8080", urls("http://192.168.1.1:8080/admin")));

        System.out.println("== 2. 钓鱼/子串必须不命中 ==");
        check("evilbank.com 不命中 bank.com", !DomainUtil.siteMatches(
                "evilbank.com", urls("https://bank.com")));
        check("bank.com.evil.com 不命中 bank.com", !DomainUtil.siteMatches(
                "bank.com.evil.com", urls("https://bank.com")));
        check("fake-bank.com 不命中", !DomainUtil.siteMatches(
                "fake-bank.com", urls("https://bank.com")));
        check("标题式中文不参与匹配", !DomainUtil.siteMatches(
                "招商银行", urls("https://cmbchina.com")));
        check("应用包名不命中网址条目", !DomainUtil.siteMatches(
                "com.bank.app", urls("https://bank.com")));
        check("不同注册域不命中", !DomainUtil.siteMatches(
                "otherbank.com", urls("https://bank.com")));

        System.out.println("== 3. 空输入 ==");
        check("空 query 不命中", !DomainUtil.siteMatches("", urls("https://bank.com")));
        check("null query 不命中", !DomainUtil.siteMatches(null, urls("https://bank.com")));
        check("空网址列表不命中", !DomainUtil.siteMatches(
                "bank.com", Collections.<String>emptyList()));
        check("认不出域名的条目网址不命中", !DomainUtil.siteMatches(
                "bank.com", urls("随手写的备注")));

        // ---- 1.8.2 星N2/N4/T8 ----
        check("hints 认 newPassword", AutofillMatcher.classifyHints(
                new String[]{"newPassword"}) == AutofillMatcher.FIELD_NEW_PASSWORD);
        check("hints 认 emailAddress", AutofillMatcher.classifyHints(
                new String[]{"emailAddress"}) == AutofillMatcher.FIELD_EMAIL);
        check("hints 认不出返回 NONE", AutofillMatcher.classifyHints(
                new String[]{"postalCode"}) == AutofillMatcher.FIELD_NONE);
        int[] kinds = {AutofillMatcher.FIELD_CURRENT_PASSWORD,
                AutofillMatcher.FIELD_NEW_PASSWORD,
                AutofillMatcher.FIELD_NEW_PASSWORD};
        check("改密保存取新密码框", AutofillMatcher.chooseSavePasswordIndex(
                kinds, new String[]{"old", "new1", "new1"}) == 1);
        int[] kinds2 = {AutofillMatcher.FIELD_PASSWORD,
                AutofillMatcher.FIELD_PASSWORD,
                AutofillMatcher.FIELD_PASSWORD};
        check("无 hint 改密取同值新密码", AutofillMatcher.chooseSavePasswordIndex(
                kinds2, new String[]{"old", "new1", "new1"}) == 2);
        check("改密填充取当前密码框", AutofillMatcher.chooseFillPasswordIndex(
                kinds) == 0);
        check("普通填充取密码框", AutofillMatcher.chooseFillPasswordIndex(
                new int[]{AutofillMatcher.FIELD_NEW_PASSWORD,
                        AutofillMatcher.FIELD_PASSWORD}) == 1);

        System.out.println();
        System.out.println("AutofillMatchTest: 通过 " + passed + "，失败 " + failed);
        if (failed > 0) System.exit(1);
    }
}
