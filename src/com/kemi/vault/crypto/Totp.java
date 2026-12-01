package com.kemi.vault.crypto;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * TOTP 动态验证码（RFC 6238）。
 *
 * 阿里云、GitHub、Google 这些站给的"两步验证密钥"就是这个，
 * 扫进库里之后直接出码，不用另装验证器 APP。
 */
public final class Totp {

    private Totp() {
    }

    /** Base32 解码。密钥就是 Base32 字符串，JDK 没有内置解码器，自己写。 */
    public static byte[] base32Decode(String s) {
        if (s == null) return new byte[0];
        // 去掉空格、连字符，转大写，去掉末尾的 =
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '-' || c == '=') continue;
            sb.append(Character.toUpperCase(c));
        }
        String in = sb.toString();
        final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

        int buffer = 0;
        int bitsLeft = 0;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < in.length(); i++) {
            int val = ALPHABET.indexOf(in.charAt(i));
            if (val < 0) {
                throw new IllegalArgumentException("Base32 里有非法字符：" + in.charAt(i));
            }
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                bitsLeft -= 8;
                out.write((buffer >> bitsLeft) & 0xFF);
            }
        }
        return out.toByteArray();
    }

    /**
     * 计算某个时刻的动态码。
     *
     * @param secretBase32 Base32 编码的密钥
     * @param timeMillis   时间戳（毫秒）
     * @param digits       位数，一般 6
     * @param period       时间片长度（秒），一般 30
     */
    public static String generate(String secretBase32, long timeMillis,
                                  int digits, int period) throws Exception {
        if (digits < 6) digits = 6;
        if (digits > 10) digits = 10;
        if (period <= 0) period = 30;

        byte[] key = base32Decode(secretBase32);
        if (key.length == 0) throw new IllegalArgumentException("密钥为空");

        long counter = timeMillis / 1000L / period;

        byte[] data = new byte[8];
        long c = counter;
        for (int i = 7; i >= 0; i--) {
            data[i] = (byte) (c & 0xFF);
            c >>= 8;
        }

        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(key, "HmacSHA1"));
        byte[] hash = mac.doFinal(data);

        // 动态截断（RFC 4226 第 5.3 节）
        int offset = hash[hash.length - 1] & 0x0F;
        int binary =
                ((hash[offset] & 0x7F) << 24) |
                ((hash[offset + 1] & 0xFF) << 16) |
                ((hash[offset + 2] & 0xFF) << 8) |
                (hash[offset + 3] & 0xFF);

        int otp = binary % (int) Math.pow(10, digits);
        String s = Integer.toString(otp);
        while (s.length() < digits) s = "0" + s;
        return s;
    }

    /** 用默认参数（6 位 / 30 秒）按当前时间算出动态码 */
    public static String now(String secretBase32) throws Exception {
        return generate(secretBase32, System.currentTimeMillis(), 6, 30);
    }

    /** 当前这个码还剩多少秒过期 */
    public static int secondsRemaining(int period) {
        if (period <= 0) period = 30;
        long s = System.currentTimeMillis() / 1000L;
        return (int) (period - (s % period));
    }

    /** 按 30 秒周期算剩余秒数 */
    public static int secondsRemaining() {
        return secondsRemaining(30);
    }

    /** 把 6 位码格式化成 "123 456" 方便看 */
    public static String format(String code) {
        if (code == null) return "";
        if (code.length() == 6) return code.substring(0, 3) + " " + code.substring(3);
        if (code.length() == 8) return code.substring(0, 4) + " " + code.substring(4);
        return code;
    }

    /** 校验用户输入的 Base32 密钥是否可用 */
    public static boolean isValidSecret(String secretBase32) {
        try {
            byte[] k = base32Decode(secretBase32);
            return k.length >= 10;
        } catch (Exception e) {
            return false;
        }
    }
}
