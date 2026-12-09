package com.kemi.vault.crypto;

/**
 * 密码生成器。
 *
 * 宝宝的核心痛点是"密码太多记不住"，真正解法不是记，是让每个站一条
 * 独立随机、永不重复的密码，由程序生成、程序记住。
 */
public final class PasswordGenerator {

    public static final String LOWER = "abcdefghijklmnopqrstuvwxyz";
    public static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    public static final String DIGITS = "0123456789";
    /** 排除掉容易看错的字符（0O1lI），手抄时不容易出错 */
    public static final String SYMBOLS = "!@#$%^&*()-_=+[]{};:,.<>?";

    // 用于拒绝采样的偏移表，避免取模偏差
    private static final class RejectionSampler {
        private final java.security.SecureRandom rng = new java.security.SecureRandom();

        /** 从 [0, n) 均匀取一个整数，无取模偏差 */
        int nextInt(int n) {
            if (n <= 0) throw new IllegalArgumentException("n 必须为正");
            int bits, val;
            do {
                bits = rng.nextInt() >>> 1;
                val = bits % n;
            } while (bits - val + (n - 1) < 0);
            return val;
        }

        int nextIntInclusive(int boundInclusive) {
            return nextInt(boundInclusive + 1);
        }
    }

    private PasswordGenerator() {
    }

    /**
     * 生成密码。
     *
     * @param length     长度
     * @param useLower   含小写
     * @param useUpper   含大写
     * @param useDigits  含数字
     * @param useSymbols 含符号
     * @param avoidAmbiguous 排除容易看错的字符 0O1lI|`
     */
    public static String generate(int length, boolean useLower, boolean useUpper,
                                  boolean useDigits, boolean useSymbols,
                                  boolean avoidAmbiguous) {
        if (length < 4) length = 4;
        if (length > 256) length = 256;

        StringBuilder pool = new StringBuilder();
        if (useLower) pool.append(LOWER);
        if (useUpper) pool.append(UPPER);
        if (useDigits) pool.append(DIGITS);
        if (useSymbols) pool.append(SYMBOLS);
        if (pool.length() == 0) pool.append(LOWER).append(DIGITS);

        String charset = pool.toString();
        if (avoidAmbiguous) {
            String bad = "0O1lI|`";
            StringBuilder cleaned = new StringBuilder();
            for (int i = 0; i < charset.length(); i++) {
                char c = charset.charAt(i);
                if (bad.indexOf(c) < 0) cleaned.append(c);
            }
            if (cleaned.length() > 0) charset = cleaned.toString();
        }

        RejectionSampler rs = new RejectionSampler();
        char[] out = new char[length];

        // 先保证每一类被选中的字符至少出现一次，避免"勾了符号却一个符号都没有"
        int idx = 0;
        String[] required = new String[]{
            useLower ? filter(LOWER, avoidAmbiguous) : null,
            useUpper ? filter(UPPER, avoidAmbiguous) : null,
            useDigits ? filter(DIGITS, avoidAmbiguous) : null,
            useSymbols ? filter(SYMBOLS, avoidAmbiguous) : null,
        };
        for (String req : required) {
            if (req != null && req.length() > 0 && idx < length) {
                out[idx++] = req.charAt(rs.nextInt(req.length()));
            }
        }
        // 剩下的位置从全字符池里取
        while (idx < length) {
            out[idx++] = charset.charAt(rs.nextInt(charset.length()));
        }
        // 打乱顺序，不然"每类字符至少一个"会体现成开头的固定模式
        shuffle(out, rs);
        return new String(out);
    }

    private static String filter(String src, boolean avoidAmbiguous) {
        if (!avoidAmbiguous) return src;
        String bad = "0O1lI|`";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            if (bad.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString();
    }

    /** Fisher-Yates 洗牌 */
    private static void shuffle(char[] arr, RejectionSampler rs) {
        for (int i = arr.length - 1; i > 0; i--) {
            int j = rs.nextIntInclusive(i);
            char t = arr[i];
            arr[i] = arr[j];
            arr[j] = t;
        }
    }

    /** 生成密码短语：几个随机单词拼起来，好记但依然随机 */
    public static String generatePassphrase(int words, String separator) {
        String[] list = {
            "amber", "bison", "cobalt", "daisy", "ember", "falcon", "glacier", "harbor",
            "ivory", "jasper", "kettle", "lantern", "meadow", "nectar", "orbit", "pebble",
            "quartz", "raven", "saffron", "thistle", "umber", "velvet", "walnut", "yonder",
            "zephyr", "basalt", "cinder", "drifter", "echo", "fjord", "granite", "hollow",
            "indigo", "juniper", "kestrel", "lumen", "marble", "nimbus", "opal", "prism",
            "quiver", "rivet", "summit", "tundra", "uplift", "vortex", "willow", "xenon",
        };
        if (words < 2) words = 2;
        if (words > 32) words = 32;
        RejectionSampler rs = new RejectionSampler();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words; i++) {
            if (i > 0) sb.append(separator == null ? "" : separator);
            sb.append(list[rs.nextInt(list.length)]);
            // 每个词后面偶尔带个数字，增加熵
            if (rs.nextInt(3) == 0) sb.append(rs.nextInt(100));
        }
        return sb.toString();
    }

    /**
     * 粗估密码强度，返回 0~100。
     * 不是严格的熵计算，是给人看的参考值。
     */
    public static int strength(String password) {
        if (password == null || password.isEmpty()) return 0;
        int len = password.length();
        boolean hasLower = false, hasUpper = false, hasDigit = false, hasSymbol = false;
        for (int i = 0; i < len; i++) {
            char c = password.charAt(i);
            if (Character.isLowerCase(c)) hasLower = true;
            else if (Character.isUpperCase(c)) hasUpper = true;
            else if (Character.isDigit(c)) hasDigit = true;
            else hasSymbol = true;
        }
        int classes = 0;
        if (hasLower) classes++;
        if (hasUpper) classes++;
        if (hasDigit) classes++;
        if (hasSymbol) classes++;

        // 有效字符空间
        int space = 0;
        if (hasLower) space += 26;
        if (hasUpper) space += 26;
        if (hasDigit) space += 10;
        if (hasSymbol) space += 32;
        if (space == 0) return 0;

        double bits = len * (Math.log(space) / Math.log(2));
        // 位数映射到 0~100，80 位就算很强
        int score = (int) Math.min(100, Math.round(bits / 80.0 * 100));

        // 明显弱点直接压低
        if (len < 8) score = Math.min(score, 25);
        if (len < 12) score = Math.min(score, 60);
        if (classes == 1) score = Math.min(score, 30);
        if (isCommonWeak(password)) score = Math.min(score, 10);
        return Math.max(0, Math.min(100, score));
    }

    /** 极度常用的弱密码，命中就判死 */
    private static boolean isCommonWeak(String p) {
        String low = p.toLowerCase(java.util.Locale.ROOT);
        String[] bad = {
            "123456", "password", "12345678", "qwerty", "abc123", "111111",
            "123456789", "1234567890", "admin", "letmein", "welcome", "monkey",
            "888888", "666666", "000000", "1qaz2wsx", "qwe123", "aaa111",
        };
        for (String b : bad) {
            if (low.equals(b) || low.startsWith(b)) return true;
        }
        return false;
    }
}
