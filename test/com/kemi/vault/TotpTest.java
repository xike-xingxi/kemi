package com.kemi.vault;

import com.kemi.vault.crypto.Totp;

/**
 * TOTP 验证：RFC 6238 附录 B 的官方测试向量（SHA1/SHA256/SHA512），
 * 外加位数溢出回归和 otpauth 解析。纯 JVM 可跑。
 */
public class TotpTest {

    static int passed = 0;
    static int failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  [通过] " + name); }
        else { failed++; System.out.println("  [失败] " + name); }
    }

    // RFC 6238 附录 B 的种子（ASCII 串的 Base32）
    static final String SEED_SHA1 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    static final String SEED_SHA256 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA";
    static final String SEED_SHA512 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA";

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. RFC 6238 官方向量（8 位） ==");
        // T = 59 秒
        check("SHA1   T=59", "94287082".equals(
                Totp.generate(SEED_SHA1, 59_000L, 8, 30, "SHA1")));
        check("SHA256 T=59", "46119246".equals(
                Totp.generate(SEED_SHA256, 59_000L, 8, 30, "SHA256")));
        check("SHA512 T=59", "90693936".equals(
                Totp.generate(SEED_SHA512, 59_000L, 8, 30, "SHA512")));
        // T = 1111111109 秒
        check("SHA1   T=1111111109", "07081804".equals(
                Totp.generate(SEED_SHA1, 1_111_111_109_000L, 8, 30, "SHA1")));
        check("SHA256 T=1111111109", "68084774".equals(
                Totp.generate(SEED_SHA256, 1_111_111_109_000L, 8, 30, "SHA256")));
        check("SHA512 T=1111111109", "25091201".equals(
                Totp.generate(SEED_SHA512, 1_111_111_109_000L, 8, 30, "SHA512")));
        // T = 1234567890 秒
        check("SHA1   T=1234567890", "89005924".equals(
                Totp.generate(SEED_SHA1, 1_234_567_890_000L, 8, 30, "SHA1")));
        check("SHA256 T=1234567890", "91819424".equals(
                Totp.generate(SEED_SHA256, 1_234_567_890_000L, 8, 30, "SHA256")));
        check("SHA512 T=1234567890", "93441116".equals(
                Totp.generate(SEED_SHA512, 1_234_567_890_000L, 8, 30, "SHA512")));

        System.out.println("== 2. 默认参数与老签名兼容 ==");
        check("老签名（SHA1/6 位）T=59", "287082".equals(
                Totp.generate(SEED_SHA1, 59_000L, 6, 30)));
        check("新签名默认算法 = SHA1", Totp.generate(SEED_SHA1, 59_000L, 6, 30, null)
                .equals(Totp.generate(SEED_SHA1, 59_000L, 6, 30)));

        System.out.println("== 3. 位数溢出回归（digits=10 以前会算错） ==");
        String d10 = Totp.generate(SEED_SHA1, 59_000L, 10, 30, "SHA1");
        check("digits=10 被收回 8 位且结果正确", "94287082".equals(d10));

        System.out.println("== 4. otpauth 解析 ==");
        Totp.OtpAuth p = Totp.parseOtpAuth(
                "otpauth://totp/GitHub:me@example.com?secret=JBSWY3DPEHPK3PXP"
                        + "&issuer=GitHub&algorithm=SHA256&digits=8&period=60");
        check("完整链接解析成功", p != null);
        check("secret 正确", p != null && "JBSWY3DPEHPK3PXP".equals(p.secret));
        check("algorithm=SHA256", p != null && "SHA256".equals(p.algo));
        check("digits=8", p != null && p.digits == 8);
        check("period=60", p != null && p.period == 60);

        Totp.OtpAuth min = Totp.parseOtpAuth("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP");
        check("最简链接走默认参数", min != null && "SHA1".equals(min.algo)
                && min.digits == 6 && min.period == 30);

        check("普通 Base32 不是 otpauth", Totp.parseOtpAuth("JBSWY3DPEHPK3PXP") == null);
        check("坏 secret 的链接被拒", Totp.parseOtpAuth("otpauth://totp/x?secret=A") == null);
        check("空输入被拒", Totp.parseOtpAuth("") == null && Totp.parseOtpAuth(null) == null);

        // ---- 1.8.2 星N13/N14 ----
        check("SHA-256 归一", "SHA256".equals(Totp.normalizeAlgo("SHA-256")));
        check("未知算法归一为 null", Totp.normalizeAlgo("MD5") == null);
        Totp.OtpAuth p256 = Totp.parseOtpAuth(
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&algorithm=SHA-256");
        check("otpauth SHA-256 不降级", p256 != null && "SHA256".equals(p256.algo));
        check("otpauth 未知算法整条拒", Totp.parseOtpAuth(
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&algorithm=MD5") == null);
        boolean padThrew = false;
        try { Totp.base32Decode("JB=SWY3D"); } catch (Exception e) { padThrew = true; }
        check("Base32 中间填充被拒", padThrew);
        boolean lenThrew = false;
        try { Totp.base32Decode("A"); } catch (Exception e) { lenThrew = true; }
        check("Base32 非法长度被拒", lenThrew);
        check("Base32 分组空格仍容忍",
                Totp.base32Decode("JBSW Y3DP").length == 5);

        System.out.println();
        System.out.println("TotpTest: 通过 " + passed + "，失败 " + failed);
        if (failed > 0) System.exit(1);
    }
}
