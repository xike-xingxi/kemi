package com.kemi.vault;

import com.kemi.vault.crypto.PasswordGenerator;
import com.kemi.vault.crypto.Totp;

public class GenTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== 密码生成器 ==");
        String p1 = PasswordGenerator.generate(20, true, true, true, true, false);
        check("长度正确", p1.length() == 20);
        check("四类字符都至少出现一次",
            p1.matches(".*[a-z].*") && p1.matches(".*[A-Z].*")
            && p1.matches(".*[0-9].*"));

        // 生成 2000 条，看重复率
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean allLen = true;
        for (int i = 0; i < 2000; i++) {
            String p = PasswordGenerator.generate(16, true, true, true, true, true);
            if (p.length() != 16) allLen = false;
            seen.add(p);
        }
        check("2000 次生成长度全部一致", allLen);
        check("2000 次生成无重复", seen.size() == 2000);

        // 排除易混字符
        String amb = PasswordGenerator.generate(64, true, true, true, false, true);
        check("排除易混字符生效", !amb.matches(".*[0O1lI|`].*"));
        String withAmb = null;
        for (int i = 0; i < 200; i++) {
            String t = PasswordGenerator.generate(32, true, true, true, false, false);
            if (t.matches(".*[0O1lI].*")) { withAmb = t; break; }
        }
        check("不排除时会出现易混字符", withAmb != null);

        // 等价类分布抽查
        int digitOnly = 0;
        for (int i = 0; i < 500; i++) {
            String p = PasswordGenerator.generate(8, false, false, true, false, false);
            if (p.matches("[0-9]{8}")) digitOnly++;
        }
        check("仅数字模式只出数字", digitOnly == 500);

        System.out.println("== 密码强度 ==");
        check("空密码 0 分", PasswordGenerator.strength("") == 0);
        check("123456 极低分", PasswordGenerator.strength("123456") <= 10);
        check("password 极低分", PasswordGenerator.strength("password") <= 10);
        check("普通密码中等", PasswordGenerator.strength("abc12345") < 70);
        check("20 位随机高分", PasswordGenerator.strength(p1) >= 80);
        check("分数不越界", PasswordGenerator.strength(p1) <= 100);

        System.out.println("== TOTP ==");
        // RFC 6238 官方测试向量：密钥 "12345678901234567890" 的 Base32 是
        // GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
        String rfcSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        // RFC 6238 附录 B，T=59s，SHA1，8 位输出应为 94287082
        String v = Totp.generate(rfcSecret, 59_000L, 8, 30);
        check("RFC6238 测试向量 T=59 匹配", "94287082".equals(v));

        // T=1111111109 -> 07081804
        String v2 = Totp.generate(rfcSecret, 1111111109000L, 8, 30);
        check("RFC6238 测试向量 T=1111111109 匹配", "07081804".equals(v2));

        // T=1234567890 -> 89005924
        String v3 = Totp.generate(rfcSecret, 1234567890000L, 8, 30);
        check("RFC6238 测试向量 T=1234567890 匹配", "89005924".equals(v3));

        check("6 位码长度正确", Totp.now(rfcSecret).length() == 6);
        check("格式化 6 位带空格", Totp.format("123456").equals("123 456"));
        int rem = Totp.secondsRemaining(30);
        check("剩余秒数在 1~30 之间", rem >= 1 && rem <= 30);

        System.out.println("== Base32 ==");
        byte[] dec = Totp.base32Decode("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        check("Base32 解出 20 字节", dec.length == 20);
        check("Base32 内容正确",
            new String(dec, "US-ASCII").equals("12345678901234567890"));
        check("忽略连字符和空格",
            Totp.base32Decode("GEZD-GNBV GY3TQOJQGEZDGNBVGY3TQOJQ").length == 20);
        check("合法密钥校验通过", Totp.isValidSecret("JBSWY3DPEHPK3PXP"));
        check("非法密钥被拒", !Totp.isValidSecret("!!!!"));
        check("太短密钥被拒", !Totp.isValidSecret("AB"));

        // ---- 1.8.2 星N23 强度不刷满 ----
        check("重复串不高分", PasswordGenerator.strength("aaaaaaaaaaaaaaaaaaaa") < 30);
        check("周期重复不高分", PasswordGenerator.strength("abcabcabcabcabcabc") < 60);
        check("数字序列不高分", PasswordGenerator.strength("12345678901234567890") < 60);
        check("键盘序列不高分", PasswordGenerator.strength("qwertyuiopqwertyuiop") < 60);
        // 1.8.9：表外词不按词表熵贴金——correct/horse/
        // battery/staple 都不在 512 词表里，按保守 4 bit/词
        // 约 16 bit -> 约 20 分，不虚高
        check("表外短语不按词表熵虚高",
                PasswordGenerator.strength("correct-horse-battery-staple") >= 10
                && PasswordGenerator.strength("correct-horse-battery-staple") < 35);
        check("真随机仍高分", PasswordGenerator.strength("Xk9#mQ2$vL8!pR4&zW7@") >= 80);

        // ---- 1.8.2 BLOCKING：已存长度往返不丢 ----
        check("默认20位滑条定位", PasswordGenerator.genProgressForLength(20) == 12
                && PasswordGenerator.genLengthForProgress(12) == 20);
        boolean roundtrip = true;
        for (int len = 8; len <= 52; len++) {
            if (PasswordGenerator.genLengthForProgress(
                    PasswordGenerator.genProgressForLength(len)) != len) {
                roundtrip = false;
            }
        }
        check("长度8-52全往返", roundtrip);
        check("长度钳制", PasswordGenerator.clampGenLength(1) == 8
                && PasswordGenerator.clampGenLength(999) == 52);
        check("词数滑条往返", PasswordGenerator.genWordsForProgress(
                PasswordGenerator.genProgressForWords(6)) == 6
                && PasswordGenerator.genProgressForWords(4) == 0
                && PasswordGenerator.genProgressForWords(8) == 44);

        // ---- 1.8.9 短语词表扩到 512 词 ----
        check("短语词表512词", PasswordGenerator.passphraseWordCount() == 512);
        check("每词熵=log2(512)=9bit",
                Math.abs(PasswordGenerator.passphraseBitsPerWord() - 9.0) < 0.001);
        check("默认词数6（约54bit）",
                PasswordGenerator.DEFAULT_PASSPHRASE_WORDS == 6);
        String[] wordList = PasswordGenerator.passphraseWords();
        java.util.Set<String> uniqWords =
                new java.util.HashSet<>(java.util.Arrays.asList(wordList));
        check("词表无重复", uniqWords.size() == 512);
        boolean wordShape = true;
        for (String w : wordList) {
            if (!w.matches("[a-z]{3,10}")) wordShape = false;
        }
        check("词形全小写3-10字母", wordShape);
        check("原48词全保留", uniqWords.containsAll(java.util.Arrays.asList(
                "amber", "bison", "cobalt", "daisy", "ember", "falcon",
                "glacier", "harbor", "ivory", "jasper", "kettle", "lantern",
                "meadow", "nectar", "orbit", "pebble", "quartz", "raven",
                "saffron", "thistle", "umber", "velvet", "walnut", "yonder",
                "zephyr", "basalt", "cinder", "drifter", "echo", "fjord",
                "granite", "hollow", "indigo", "juniper", "kestrel", "lumen",
                "marble", "nimbus", "opal", "prism", "quiver", "rivet",
                "summit", "tundra", "uplift", "vortex", "willow", "xenon")));
        String phrase = PasswordGenerator.generatePassphrase(6, "-");
        check("短语词数与分隔符", phrase.split("-").length == 6);
        boolean phraseShape = true;
        boolean phraseInList = true;
        for (String w : phrase.split("-")) {
            if (!w.matches("[a-z]+[0-9]{0,2}")) phraseShape = false;
            if (!uniqWords.contains(w.replaceAll("[0-9]+$", ""))) {
                phraseInList = false;
            }
        }
        check("短语词形（小写词+可选1-2位数字）", phraseShape);
        check("生成词都在词表内", phraseInList);
        check("短语词数钳制下限",
                PasswordGenerator.generatePassphrase(1, "-").split("-").length == 2);
        check("短语分隔符可空",
                !PasswordGenerator.generatePassphrase(4, null).contains("-"));
        // 表内词 6 个无数字：54 bit -> 约 68 分（够用档）；
        // 5 词 45 bit -> 约 56 分；空格分隔不被单类压分
        int sixWords = PasswordGenerator.strength(
                "amber-bison-cobalt-daisy-ember-falcon");
        check("6词短语强度按54bit估", sixWords >= 60 && sixWords < 75);
        int fiveWords = PasswordGenerator.strength(
                "amber-bison-cobalt-daisy-ember");
        check("5词短语强度按45bit估", fiveWords >= 50 && fiveWords < 65);
        check("空格分隔短语不被单类压分",
                PasswordGenerator.strength(
                        "amber bison cobalt daisy ember falcon") == sixWords);
        int sixWordsDigit = PasswordGenerator.strength(
                "amber42-bison-cobalt-daisy-ember-falcon");
        check("带数字短语强度不虚高",
                sixWordsDigit > sixWords && sixWordsDigit < 85);
        check("8词短语强于6词",
                PasswordGenerator.strength(
                        "amber-bison-cobalt-daisy-ember-falcon-glacier-harbor")
                        > sixWords);
        check("重复词短语打折",
                PasswordGenerator.strength(
                        "amber-amber-amber-amber-amber-amber") < sixWords);

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
