package com.kemi.vault.util;

/**
 * F14 轻量过期提醒（零格式变更）：自定义字段键名带
 * 「过期」（或到期/有效期/expir），值里能认出日期，
 * 详情页临期/过期标红。纯函数可单测，不引 java.time
 * （minSdk 24 无 java.time，API 26+ 才有）。
 */
public final class ExpiryUtil {

    public static final int UNKNOWN = 0;
    public static final int OK = 1;
    /** 30 天内到期（含今天） */
    public static final int EXPIRING = 2;
    public static final int EXPIRED = 3;

    public static final int EXPIRING_WINDOW_DAYS = 30;

    private ExpiryUtil() {
    }

    /** 键名是不是过期类字段 */
    public static boolean isExpiryKey(String key) {
        if (key == null) return false;
        String k = key.trim();
        if (k.contains("过期") || k.contains("到期")
                || k.contains("有效期")) {
            return true;
        }
        return k.toLowerCase(java.util.Locale.ROOT).contains("expir");
    }

    /**
     * 从值里认日期，返回距 1970-01-01 的天数；认不出
     * 返回 Long.MIN_VALUE。容错格式：2027-01-31、
     * 2027/1/31、2027.01.31、2027年1月31日、20270131，
     * 日期前后可带其它文字（如「2027-01-31 到期」）。
     * 月/日越界（含闰年 2 月）一律认不出，不猜。
     */
    public static long parseDateDays(String value) {
        if (value == null) return Long.MIN_VALUE;
        String v = value.trim();
        // 带分隔符的年月日（前后数字边界：防 12027-01-31
        // 截取成 2027 年、2027-01-311 截取成 31 日误认）
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<!\\d)(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})(?!\\d)\\s*日?")
                .matcher(v);
        if (m.find()) {
            return toDays(num(m.group(1)), num(m.group(2)), num(m.group(3)));
        }
        // 紧凑 8 位 yyyyMMdd（前后不能再连着数字，防把
        // 长串数字/卡号误认成日期）
        m = java.util.regex.Pattern
                .compile("(?<!\\d)(\\d{4})(\\d{2})(\\d{2})(?!\\d)")
                .matcher(v);
        if (m.find()) {
            return toDays(num(m.group(1)), num(m.group(2)), num(m.group(3)));
        }
        return Long.MIN_VALUE;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return -1;
        }
    }

    private static long toDays(int y, int mo, int d) {
        if (y < 1970 || y > 2100 || mo < 1 || mo > 12 || d < 1) {
            return Long.MIN_VALUE;
        }
        int dim = daysInMonth(y, mo);
        if (d > dim) return Long.MIN_VALUE;
        return daysFromCivil(y, mo, d);
    }

    static int daysInMonth(int y, int mo) {
        switch (mo) {
            case 2:
                return isLeap(y) ? 29 : 28;
            case 4: case 6: case 9: case 11:
                return 30;
            default:
                return 31;
        }
    }

    static boolean isLeap(int y) {
        return (y % 4 == 0 && y % 100 != 0) || y % 400 == 0;
    }

    /** Howard Hinnant days_from_civil：公历日期→epoch 天数 */
    static long daysFromCivil(int y, int m, int d) {
        y -= m <= 2 ? 1 : 0;
        long era = Math.floorDiv(y, 400);
        long yoe = y - era * 400;
        long mp = (m + 9) % 12;
        long doy = (153 * mp + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    /** 今天的 epoch 天数（本地时区） */
    public static long todayDays() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return daysFromCivil(c.get(java.util.Calendar.YEAR),
                c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    /**
     * 过期状态。daysLeftOut[0] 回填剩余天数（负数=已过期
     * 多少天），认不出时不回填。
     */
    public static int status(String key, String value,
                             long todayDays, long[] daysLeftOut) {
        if (!isExpiryKey(key)) return UNKNOWN;
        long date = parseDateDays(value);
        if (date == Long.MIN_VALUE) return UNKNOWN;
        long left = date - todayDays;
        if (daysLeftOut != null && daysLeftOut.length > 0) {
            daysLeftOut[0] = left;
        }
        if (left < 0) return EXPIRED;
        if (left <= EXPIRING_WINDOW_DAYS) return EXPIRING;
        return OK;
    }
}
