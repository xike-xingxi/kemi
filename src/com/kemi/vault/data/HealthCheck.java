package com.kemi.vault.data;

import com.kemi.vault.crypto.PasswordGenerator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 全库密码体检（蒂可台账 F3，星语第二批实现）。
 *
 * 只读：只在解锁态内存条目上算，不写库、不刷 updatedAt、
 * 不触发保存、不改库格式。结果不落盘、不进日志；报告只给
 * 原因类别与条目标题，不展示明文密码/哈希，掩码固定 8 点
 * 不泄露真实长度。
 *
 * 判定口径（台账 §3.2，老大授权两边讨论先定、一次性验收）：
 *   弱：strength() &lt; 30，或硬规则命中（常见弱口令 / 与标题
 *       账号邮箱前缀相同或互含 / 键盘序列 ≥4 / 同字符占一半
 *       以上 / 纯数字 6–11 位）；30–59 单列「偏弱」只计数。
 *   重复：逐字相同（大小写敏感）≥2 条成组；归一化（小写+
 *       去尾部数字/符号）相同但原文不同单列「疑似变体」，
 *       不并入重复计数。空密码不参与，只比当前密码不比历史。
 *   久未更换：阈值 365 天（&gt;730 标重点）。当前密码设置
 *       时刻 ≈ history 非空 ? history[0].changedAt : createdAt
 *       （updatedAt 改备注也刷新，不能用）。年龄是估算：
 *       旧密码为空时首次设密不进 history、回落 createdAt
 *       可能高估，导入条目 createdAt 为导入时刻可能低估，
 *       文案标「已约 X 天未更换（估算）」不承诺方向；时间异常
 *       （≤0 或未来）归「时间未知」不进清单。
 *   健康分：100 起，弱每条 −8（上限 −40）、重复每组 −6
 *       （上限 −24）、久未更换每条 −3（上限 −18），下限 0；
 *       偏弱/疑似变体不扣分。公式公开在报告页脚注。
 */
public final class HealthCheck {

    public static final int WEAK_SCORE = 30;
    public static final int FAIR_SCORE = 60;
    public static final long STALE_DAYS = 365;
    public static final long STALE_SEVERE_DAYS = 730;
    private static final long DAY_MS = 86400000L;

    private HealthCheck() {}

    /** 一条弱密码命中（只带原因类别，不带密码） */
    public static final class WeakItem {
        public final Entry entry;
        public final int score;
        public final List<String> reasons;

        WeakItem(Entry entry, int score, List<String> reasons) {
            this.entry = entry;
            this.score = score;
            this.reasons = reasons;
        }
    }

    /** 一组重复/疑似变体（只列条目，不列共同密码） */
    public static final class DupGroup {
        public final List<Entry> entries;

        DupGroup(List<Entry> entries) {
            this.entries = entries;
        }
    }

    /** 一条久未更换命中 */
    public static final class StaleItem {
        public final Entry entry;
        public final long days;
        public final boolean severe;

        StaleItem(Entry entry, long days) {
            this.entry = entry;
            this.days = days;
            this.severe = days > STALE_SEVERE_DAYS;
        }
    }

    public static final class Report {
        /** 参与体检的条目数（未删且密码非空） */
        public int total;
        public int score = 100;
        public final List<WeakItem> weak = new ArrayList<>();
        /** 偏弱（30–59 分且无硬规则）只计数 */
        public int fairCount;
        public final List<DupGroup> duplicates = new ArrayList<>();
        public final List<DupGroup> variants = new ArrayList<>();
        public final List<StaleItem> stale = new ArrayList<>();
        /** 时间异常无法估算年龄的条目数 */
        public int unknownAgeCount;

        public boolean allHealthy() {
            return weak.isEmpty() && duplicates.isEmpty() && stale.isEmpty();
        }

        /** 设置页入口副标题 */
        public String summary() {
            if (total == 0) return "还没有可体检的密码";
            if (allHealthy()) return "全部健康 · " + total + " 条";
            return "弱 " + weak.size() + " · 重复 " + duplicates.size()
                    + " 组 · 久未更换 " + stale.size();
        }
    }

    public static Report check(List<Entry> entries, long nowMs) {
        Report r = new Report();
        if (entries == null) return r;
        List<Entry> live = new ArrayList<>();
        for (Entry e : entries) {
            if (e == null || e.isDeleted()) continue;
            if (e.password == null || e.password.isEmpty()) continue;
            live.add(e);
        }
        r.total = live.size();

        // ---- 弱 / 偏弱 ----
        for (Entry e : live) {
            int score = PasswordGenerator.strength(e.password);
            List<String> reasons = hardRuleReasons(e);
            if (score < WEAK_SCORE && reasons.isEmpty()) {
                reasons.add(scoreReason(e.password));
            }
            if (score < WEAK_SCORE || !reasons.isEmpty()) {
                r.weak.add(new WeakItem(e, score, reasons));
            } else if (score < FAIR_SCORE) {
                r.fairCount++;
            }
        }
        Collections.sort(r.weak, new Comparator<WeakItem>() {
            @Override public int compare(WeakItem a, WeakItem b) {
                return Integer.compare(a.score, b.score);
            }
        });

        // ---- 重复（逐字相同）与疑似变体（归一化相同）----
        Map<String, List<Entry>> exact = new LinkedHashMap<>();
        Map<String, List<Entry>> norm = new LinkedHashMap<>();
        for (Entry e : live) {
            addTo(exact, e.password, e);
            String n = normalize(e.password);
            if (!n.isEmpty()) addTo(norm, n, e);
        }
        for (List<Entry> g : exact.values()) {
            if (g.size() >= 2) r.duplicates.add(new DupGroup(g));
        }
        for (List<Entry> g : norm.values()) {
            if (g.size() < 2) continue;
            // 组内原文全相同 = 已计入重复，不再算疑似
            boolean allSame = true;
            for (int i = 1; i < g.size(); i++) {
                if (!g.get(i).password.equals(g.get(0).password)) {
                    allSame = false;
                    break;
                }
            }
            if (!allSame) r.variants.add(new DupGroup(g));
        }
        Comparator<DupGroup> bySize = new Comparator<DupGroup>() {
            @Override public int compare(DupGroup a, DupGroup b) {
                return Integer.compare(b.entries.size(), a.entries.size());
            }
        };
        Collections.sort(r.duplicates, bySize);
        Collections.sort(r.variants, bySize);

        // ---- 久未更换 ----
        for (Entry e : live) {
            long since = passwordSetAt(e);
            if (since <= 0 || since > nowMs) {
                r.unknownAgeCount++;
                continue;
            }
            long days = (nowMs - since) / DAY_MS;
            if (days > STALE_DAYS) r.stale.add(new StaleItem(e, days));
        }
        Collections.sort(r.stale, new Comparator<StaleItem>() {
            @Override public int compare(StaleItem a, StaleItem b) {
                return Long.compare(b.days, a.days);
            }
        });

        // ---- 健康分（扣分制，公式公开）----
        int deduct = Math.min(40, r.weak.size() * 8)
                + Math.min(24, r.duplicates.size() * 6)
                + Math.min(18, r.stale.size() * 3);
        r.score = Math.max(0, 100 - deduct);
        return r;
    }

    /** 当前密码设置时刻估算：历史头 changedAt，无历史用 createdAt */
    static long passwordSetAt(Entry e) {
        if (e.history != null && !e.history.isEmpty()
                && e.history.get(0) != null) {
            return e.history.get(0).changedAt;
        }
        return e.createdAt;
    }

    private static void addTo(Map<String, List<Entry>> map,
                              String key, Entry e) {
        List<Entry> g = map.get(key);
        if (g == null) {
            g = new ArrayList<>();
            map.put(key, g);
        }
        g.add(e);
    }

    /** 疑似变体归一化：转小写、去掉尾部数字/符号串 */
    static String normalize(String password) {
        String s = password.toLowerCase(Locale.ROOT);
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (Character.isLetter(c)) break;
            end--;
        }
        return s.substring(0, end);
    }

    /** 分数低的原因类别（无硬规则命中时用） */
    private static String scoreReason(String p) {
        if (p.length() < 8) return "太短";
        boolean lower = false, upper = false, digit = false, symbol = false;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (Character.isLowerCase(c)) lower = true;
            else if (Character.isUpperCase(c)) upper = true;
            else if (Character.isDigit(c)) digit = true;
            else symbol = true;
        }
        int classes = (lower ? 1 : 0) + (upper ? 1 : 0)
                + (digit ? 1 : 0) + (symbol ? 1 : 0);
        if (classes <= 1) return "字符类单一";
        return "强度不足";
    }

    /** 硬规则：命中任一直接判弱，返回原因类别列表 */
    static List<String> hardRuleReasons(Entry e) {
        List<String> out = new ArrayList<>();
        String p = e.password;
        if (PasswordGenerator.isCommonWeakPassword(p)) {
            out.add("常见弱口令");
        }
        if (sameAsIdentity(p, e.title) || sameAsIdentity(p, e.username)
                || sameAsIdentity(p, emailPrefix(e.email))) {
            out.add("与账号相同");
        }
        if (hasKeyboardRun(p)) out.add("键盘序列");
        if (sameCharDominates(p)) out.add("重复字符");
        if (isPureDigits(p)) out.add("纯数字");
        return out;
    }

    private static String emailPrefix(String email) {
        if (email == null) return "";
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : email;
    }

    /** 与身份字段相同或互含（大小写不敏感，短字段不算防误报） */
    private static boolean sameAsIdentity(String password, String field) {
        if (field == null) return false;
        String f = field.trim().toLowerCase(Locale.ROOT);
        if (f.length() < 3) return false;
        String p = password.toLowerCase(Locale.ROOT);
        return p.equals(f) || p.contains(f) || f.contains(p);
    }

    /** 键盘/字母/数字连续段 ≥4（含逆序） */
    private static boolean hasKeyboardRun(String p) {
        String low = p.toLowerCase(Locale.ROOT);
        String[] rows = {"0123456789", "abcdefghijklmnopqrstuvwxyz",
                "qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (int i = 0; i + 4 <= low.length(); i++) {
            String quad = low.substring(i, i + 4);
            String rev = new StringBuilder(quad).reverse().toString();
            for (String row : rows) {
                if (row.contains(quad) || row.contains(rev)) return true;
            }
        }
        return false;
    }

    /** 同一字符占一半以上 */
    private static boolean sameCharDominates(String p) {
        if (p.length() < 4) return false;
        Map<Character, Integer> counts = new LinkedHashMap<>();
        int max = 0;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            Integer n = counts.get(c);
            int v = n == null ? 1 : n + 1;
            counts.put(c, v);
            if (v > max) max = v;
        }
        return max * 2 > p.length();
    }

    /** 纯数字 6–11 位（生日/手机号形态） */
    private static boolean isPureDigits(String p) {
        if (p.length() < 6 || p.length() > 11) return false;
        for (int i = 0; i < p.length(); i++) {
            if (!Character.isDigit(p.charAt(i))) return false;
        }
        return true;
    }
}
