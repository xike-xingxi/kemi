package com.kemi.vault;

import com.kemi.vault.autofill.AutofillMatcher;
import com.kemi.vault.data.Entry;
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


        // ---- 1.8.6 T8：findCandidates 上限/排除 ----
        java.util.List<Entry> many = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Entry e = new Entry();
            e.title = "站" + i;
            e.urls.add("https://bank.com");
            e.updatedAt = i;
            many.add(e);
        }
        check("候选上限 8 截断", AutofillMatcher.findCandidates(
                many, "bank.com", null).size() == 8);
        check("截断保留最近修改", AutofillMatcher.findCandidates(
                many, "bank.com", null).get(0).updatedAt == 11);
        Entry del = new Entry();
        del.title = "已删"; del.urls.add("https://bank.com");
        del.deletedAt = 1;
        Entry note = new Entry();
        note.title = "笔记"; note.type = Entry.TYPE_NOTE;
        note.urls.add("https://bank.com");
        Entry card = new Entry();
        card.title = "卡"; card.type = Entry.TYPE_CARD;
        card.urls.add("https://bank.com");
        check("deleted/note/card 排除", AutofillMatcher.findCandidates(
                Arrays.asList(del, note, card), "bank.com", null).isEmpty());

        // ---- T8：isSameSite 三路 ----
        Entry site = new Entry();
        site.title = "招商银行";
        site.urls.add("https://cmbchina.com");
        site.packageNames.add("com.cmbchina.app");
        check("isSameSite 域名路", AutofillMatcher.isSameSite(
                site, "https://login.cmbchina.com", null, null));
        check("isSameSite 包名路", AutofillMatcher.isSameSite(
                site, null, "com.cmbchina.app", null));
        check("isSameSite 标题路忽略大小写", AutofillMatcher.isSameSite(
                site, null, null, " 招商银行 "));
        check("isSameSite 包名不放宽", !AutofillMatcher.isSameSite(
                site, null, "com.cmbchina.app2", null));
        check("isSameSite 已删不算", !AutofillMatcher.isSameSite(
                del, "https://bank.com", null, "已删"));

        // ---- 1.9.10 关联 App 多选：多包名任一命中 ----
        Entry multi = new Entry();
        multi.title = "多入口账号";
        multi.packageNames.add("com.example.qq");
        multi.packageNames.add("com.example.wechat");
        check("多包名第一个命中", AutofillMatcher.findCandidates(
                Arrays.asList(multi), null, "com.example.qq").size() == 1);
        check("多包名第二个命中", AutofillMatcher.findCandidates(
                Arrays.asList(multi), null, "com.example.wechat").size() == 1);
        check("多包名未关联不命中", AutofillMatcher.findCandidates(
                Arrays.asList(multi), null, "com.example.other").isEmpty());

        // ---- T8：classifyHints/choose* 空数组 ----
        check("classifyHints 空数组 NONE", AutofillMatcher.classifyHints(
                new String[0]) == AutofillMatcher.FIELD_NONE);
        check("classifyHints null NONE", AutofillMatcher.classifyHints(
                null) == AutofillMatcher.FIELD_NONE);
        check("chooseSave 空数组 -1", AutofillMatcher
                .chooseSavePasswordIndex(new int[0], new String[0]) == -1);
        check("chooseFill 空数组 -1", AutofillMatcher
                .chooseFillPasswordIndex(new int[0]) == -1);
        check("chooseSave null -1", AutofillMatcher
                .chooseSavePasswordIndex(null, null) == -1);

        // ---- T8：classifyField 逐分支（原 walk 逻辑）----
        int pw = AutofillMatcher.classifyField(
                0x81, "", "", "", null); // TEXT|PASSWORD variation
        check("classifyField 密码框", AutofillMatcher.hasFlag(
                pw, AutofillMatcher.FLAG_PASSWORD)
                && AutofillMatcher.kindOf(pw)
                        == AutofillMatcher.FIELD_PASSWORD);
        int user = AutofillMatcher.classifyField(
                0x01, "用户名", "", "", null);
        check("classifyField 用户名框", AutofillMatcher.hasFlag(
                user, AutofillMatcher.FLAG_USERNAME)
                && !AutofillMatcher.hasFlag(
                        user, AutofillMatcher.FLAG_PASSWORD));
        int mail = AutofillMatcher.classifyField(
                0x21, "", "email", "", null); // TEXT|EMAIL variation
        check("classifyField 邮箱框兼账号", AutofillMatcher.hasFlag(
                mail, AutofillMatcher.FLAG_EMAIL)
                && AutofillMatcher.hasFlag(
                        mail, AutofillMatcher.FLAG_USERNAME));
        int phone = AutofillMatcher.classifyField(
                0x03, "手机号", "", "", null); // TYPE_CLASS_PHONE
        check("classifyField 电话框", AutofillMatcher.hasFlag(
                phone, AutofillMatcher.FLAG_PHONE));
        int url = AutofillMatcher.classifyField(
                0x01, "网址 username", "", "", null);
        check("classifyField 网址框不算账号", AutofillMatcher.hasFlag(
                url, AutofillMatcher.FLAG_URL)
                && !AutofillMatcher.hasFlag(
                        url, AutofillMatcher.FLAG_USERNAME));
        int hinted = AutofillMatcher.classifyField(
                0x01, "username", "", "",
                new String[]{"newPassword"});
        check("classifyField hints 覆盖启发式",
                AutofillMatcher.kindOf(hinted)
                        == AutofillMatcher.FIELD_NEW_PASSWORD
                && AutofillMatcher.hasFlag(
                        hinted, AutofillMatcher.FLAG_PASSWORD)
                && !AutofillMatcher.hasFlag(
                        hinted, AutofillMatcher.FLAG_USERNAME));
        // ---- B-2：variation 真值（1.8.6 复核打回）----
        int webPw = AutofillMatcher.classifyField(
                0xe1, "", "", "", null); // TEXT|WEB_PASSWORD
        check("classifyField WEB_PASSWORD 是密码框",
                AutofillMatcher.hasFlag(webPw,
                        AutofillMatcher.FLAG_PASSWORD)
                && AutofillMatcher.kindOf(webPw)
                        == AutofillMatcher.FIELD_PASSWORD);
        int uri = AutofillMatcher.classifyField(
                0x11, "", "", "", null); // TEXT|URI
        check("classifyField URI 非密码是网址框",
                !AutofillMatcher.hasFlag(uri,
                        AutofillMatcher.FLAG_PASSWORD)
                && AutofillMatcher.hasFlag(uri,
                        AutofillMatcher.FLAG_URL)
                && !AutofillMatcher.hasFlag(uri,
                        AutofillMatcher.FLAG_USERNAME));
        int webMail = AutofillMatcher.classifyField(
                0xd1, "", "", "", null); // TEXT|WEB_EMAIL_ADDRESS
        check("classifyField WEB_EMAIL 是邮箱框",
                AutofillMatcher.hasFlag(webMail,
                        AutofillMatcher.FLAG_EMAIL)
                && AutofillMatcher.hasFlag(webMail,
                        AutofillMatcher.FLAG_USERNAME)
                && !AutofillMatcher.hasFlag(webMail,
                        AutofillMatcher.FLAG_PASSWORD));
        int visiblePw = AutofillMatcher.classifyField(
                0x91, "", "", "", null); // TEXT|VISIBLE_PASSWORD
        check("classifyField VISIBLE_PASSWORD 仍是密码框",
                AutofillMatcher.hasFlag(visiblePw,
                        AutofillMatcher.FLAG_PASSWORD));
        int numPw = AutofillMatcher.classifyField(
                0x12, "", "", "", null); // NUMBER|NUMBER_PASSWORD
        check("classifyField 数字密码仍是密码框且非网址",
                AutofillMatcher.hasFlag(numPw,
                        AutofillMatcher.FLAG_PASSWORD)
                && !AutofillMatcher.hasFlag(numPw,
                        AutofillMatcher.FLAG_URL));
        check("isInputField EditText", AutofillMatcher.isInputField(
                "android.widget.EditText", 0));
        check("isInputField 非输入", !AutofillMatcher.isInputField(
                "android.widget.TextView", 0));

        System.out.println();
        System.out.println("AutofillMatchTest: 通过 " + passed + "，失败 " + failed);
        if (failed > 0) System.exit(1);
    }
}
