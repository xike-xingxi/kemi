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

    /** 算法名（Entry 里存的就是这几个字符串） */
    public static final String ALGO_SHA1 = "SHA1";
    public static final String ALGO_SHA256 = "SHA256";
    public static final String ALGO_SHA512 = "SHA512";

    /** 把算法名翻译成 JCE 的 Mac 名；不认识的一律按 SHA1 */
    public static String macName(String algo) {
        if (ALGO_SHA256.equals(algo)) return "HmacSHA256";
        if (ALGO_SHA512.equals(algo)) return "HmacSHA512";
        return "HmacSHA1";
    }

    /** 算法名是否合法 */
    public static boolean isKnownAlgo(String algo) {
        return ALGO_SHA1.equals(algo) || ALGO_SHA256.equals(algo) || ALGO_SHA512.equals(algo);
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
        return generate(secretBase32, timeMillis, digits, period, ALGO_SHA1);
    }

    /**
     * 带算法的版本。用 SHA256/SHA512 的站点（部分银行、Steam 类）靠这个。
     *
     * 位数上限收到 8：以前 clamp 到 10，但取模用的是 (int) Math.pow(10, digits)，
     * 10^10 超出 int 范围会溢出成错数，码必然算错。现在取模全程用 long，
     * 并把上限收回 RFC 常用的 8。
     */
    public static String generate(String secretBase32, long timeMillis,
                                  int digits, int period, String algo) throws Exception {
        if (digits < 6) digits = 6;
        if (digits > 8) digits = 8;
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

        String macAlgo = macName(algo);
        Mac mac = Mac.getInstance(macAlgo);
        mac.init(new SecretKeySpec(key, macAlgo));
        byte[] hash = mac.doFinal(data);

        // 动态截断（RFC 4226 第 5.3 节）
        int offset = hash[hash.length - 1] & 0x0F;
        long binary =
                ((long) (hash[offset] & 0x7F) << 24) |
                ((long) (hash[offset + 1] & 0xFF) << 16) |
                ((long) (hash[offset + 2] & 0xFF) << 8) |
                (hash[offset + 3] & 0xFF);

        long mod = 1;
        for (int i = 0; i < digits; i++) mod *= 10L;
        long otp = binary % mod;
        String s = Long.toString(otp);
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

    /** otpauth:// 链接拆出来的参数 */
    public static final class OtpAuth {
        public String secret = "";
        public String algo = ALGO_SHA1;
        public int digits = 6;
        public int period = 30;
        /** 标签（发行方:账号），给界面提示用 */
        public String label = "";
    }

    /**
     * 解析 otpauth://totp/... 链接。
     *
     * 用户从网站复制到的往往是整条链接：
     *   otpauth://totp/GitHub:me?secret=XXXX&issuer=GitHub&algorithm=SHA256&digits=8&period=30
     * 以前只能把 secret 手抠出来。现在整条粘进来就能拆。
     * 解析不了返回 null。
     */
    public static OtpAuth parseOtpAuth(String text) {
        if (text == null) return null;
        String s = text.trim();
        String low = s.toLowerCase(java.util.Locale.ROOT);
        if (!low.startsWith("otpauth://")) return null;
        // HOTP 是计数器型，不是按时间出码；收下来码永远不对，明确拒绝（F12）
        if (low.startsWith("otpauth://hotp/") || low.startsWith("otpauth://hotp?")) return null;

        try {
            OtpAuth out = new OtpAuth();

            // 标签：otpauth://totp/<label>?<params>
            int labelStart = s.indexOf("://") + 3;
            int slash = s.indexOf('/', labelStart);
            int q = s.indexOf('?');
            if (slash >= 0 && (q < 0 || slash < q)) {
                out.label = urlDecode(s.substring(slash + 1, q < 0 ? s.length() : q));
            }

            if (q >= 0) {
                String query = s.substring(q + 1);
                for (String pair : query.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq < 0) continue;
                    String k = pair.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT);
                    String v = urlDecode(pair.substring(eq + 1).trim());
                    switch (k) {
                        case "secret":
                            out.secret = v.replace(" ", "");
                            break;
                        case "algorithm": {
                            String a = v.toUpperCase(java.util.Locale.ROOT);
                            if (isKnownAlgo(a)) out.algo = a;
                            break;
                        }
                        case "digits": {
                            int d = Integer.parseInt(v);
                            if (d >= 6 && d <= 8) out.digits = d;
                            break;
                        }
                        case "period": {
                            int p = Integer.parseInt(v);
                            if (p > 0 && p <= 300) out.period = p;
                            break;
                        }
                        default:
                            break;
                    }
                }
            }
            if (out.secret.isEmpty() || !isValidSecret(out.secret)) return null;
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** 最小限度的 URL 解码（%XX + 加号转空格），够拆 otpauth 参数用 */
    private static String urlDecode(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '+') {
                sb.append(' ');
            } else if (c == '%' && i + 2 < s.length()) {
                try {
                    sb.append((char) Integer.parseInt(s.substring(i + 1, i + 3), 16));
                    i += 2;
                } catch (Exception e) {
                    sb.append(c);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 密钥是否偏短（能用但熵低，UI 提示用） */
    public static boolean isShortSecret(String secretBase32) {
        try { int n = base32Decode(secretBase32).length; return n >= 5 && n < 10; }
        catch (Exception e) { return false; }
    }

    /** 校验用户输入的 Base32 密钥是否可用 */
    public static boolean isValidSecret(String secretBase32) {
        try {
            byte[] k = base32Decode(secretBase32);
            return k.length >= 5; // F12：部分站点发短密钥，5 字节（40 bit）为下限，UI 对短密钥另行提示
        } catch (Exception e) {
            return false;
        }
    }
}
