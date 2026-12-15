package com.kemi.vault;

import com.kemi.vault.util.PasteParser;
import java.util.List;

/** T4：粘贴解析补测（此前 829 行零测试） */
public class PasteParserTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) {
        PasteParser.Result r = PasteParser.parse("淘宝账号 xingxi 密码 abc123");
        check("中文一句认账号", r != null && "xingxi".equals(r.username));
        check("中文一句认密码", r != null && "abc123".equals(r.password));

        r = PasteParser.parse("网址：https://github.com\n账号：me\n密码：secret1");
        check("键值认网址", r != null && r.url.contains("github.com"));
        check("键值认账号", r != null && "me".equals(r.username));
        check("键值认密码", r != null && "secret1".equals(r.password));

        r = PasteParser.parse("邮箱：a@b.com\n密码：pw123456");
        check("认邮箱", r != null && "a@b.com".equals(r.email));

        r = PasteParser.parse("");
        check("空输入不崩", r == null || r.isEmpty());

        List<String[]> rows = PasteParser.parseCsv(
            "name,url,username,password,note\nGitHub,https://github.com,me,pw1,备注\n淘宝,https://taobao.com,u2,pw2,\n");
        check("Chrome CSV 两条", rows.size() == 2);
        check("CSV 标题", rows.size() > 0 && "GitHub".equals(rows.get(0)[0]));
        check("CSV 密码", rows.size() > 0 && "pw1".equals(rows.get(0)[3]));

        rows = PasteParser.parseCsv(
            "name,login_uri,login_username,login_password,login_totp\nGitHub,https://github.com,me,pw1,JBSWY3DPEHPK3PXP\n");
        check("Bitwarden 表头", rows.size() == 1 && "me".equals(rows.get(0)[2]));
        check("Bitwarden TOTP 列不丢", rows.size() == 1 && rows.get(0).length > 5
                && "JBSWY3DPEHPK3PXP".equals(rows.get(0)[5]));

        rows = PasteParser.parseCsv("name,url,username,password\nX,https://x.com,u,\" pw with space \"\n");
        check("密码首尾空格保留", rows.size() == 1 && " pw with space ".equals(rows.get(0)[3]));

        rows = PasteParser.parseCsv("名称,网址,用户名,密码,备注\n银行,https://bank.com,u,pw,注\n");
        check("中文表头", rows.size() == 1 && "银行".equals(rows.get(0)[0]));

        rows = PasteParser.parseCsv("只有一行没有逗号");
        check("非 CSV 不崩", rows != null);

        // ---- 1.8.8 C线 CSV 边缘 ----
        String single = "name,url,username,password,totp\n"
                + "银行,https://bank.example,me,pw1,JBSWY3DPEHPK3PXP\n";
        check("单行CSV认表头", PasteParser.hasCsvHeader(single));
        rows = PasteParser.parseCsv(single);
        check("单行CSV一条且字段对位", rows.size() == 1
                && "银行".equals(rows.get(0)[0])
                && "me".equals(rows.get(0)[2])
                && "JBSWY3DPEHPK3PXP".equals(rows.get(0)[5]));
        check("无表头不误认", !PasteParser.hasCsvHeader("a,b,c\n1,2,3\n"));
        rows = PasteParser.parseCsv("\ufeffname,url,username,password\n"
                + "BomTitle,https://b.example,u,pw\n");
        check("BOM表头标题不丢", rows.size() == 1
                && "BomTitle".equals(rows.get(0)[0]));
        rows = PasteParser.parseCsv("name,totp\n,JBSWY3DPEHPK3PXP\n");
        check("仅TOTP行保留", rows.size() == 1
                && "JBSWY3DPEHPK3PXP".equals(rows.get(0)[5]));
        com.kemi.vault.data.Entry totpOnly =
                PasteParser.csvRowToEntry(rows.get(0), null);
        check("仅TOTP行组装成条目", totpOnly != null
                && "JBSWY3DPEHPK3PXP".equals(totpOnly.totpSecret));
        String[] badRow = {"银行", "", "me", "pw", "", "!!bad!!"};
        check("非法TOTP可识别", PasteParser.csvRowTotpInvalid(badRow));
        check("合法TOTP不误报", !PasteParser.csvRowTotpInvalid(
                new String[]{"银行", "", "me", "pw", "", "JBSWY3DPEHPK3PXP"}));
        check("空TOTP不算无效", !PasteParser.csvRowTotpInvalid(
                new String[]{"银行", "", "me", "pw", "", ""}));
        com.kemi.vault.data.Entry badTotpEntry =
                PasteParser.csvRowToEntry(badRow, null);
        check("非法TOTP条目照常导入不带密钥", badTotpEntry != null
                && (badTotpEntry.totpSecret == null
                    || badTotpEntry.totpSecret.isEmpty()));
        check("仅非法TOTP行不建空条目", PasteParser.csvRowToEntry(
                new String[]{"", "", "", "", "", "!!bad!!"}, null) == null);

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
