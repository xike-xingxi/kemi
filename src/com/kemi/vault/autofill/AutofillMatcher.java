package com.kemi.vault.autofill;

import com.kemi.vault.data.Entry;
import com.kemi.vault.util.DomainUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Autofill 候选匹配核心（纯函数，可单测；服务层只做结构解析与 Dataset 组装）。
 *
 * 规则（v3 包名关联）：
 *   - 有 webDomain（浏览器页面）：只走域名注册域等值
 *     （DomainUtil.siteMatches 原规则不变），包名不参与——
 *     浏览器包名命中会把条目填到任意站点，明确禁止。
 *   - 无 webDomain（原生 App）：按条目 packageNames 精确全等匹配，
 *     大小写敏感，不做子串/前缀放宽；包名不拿去和网址比
 *     （防 com.example.com 类包名误命中 example.com 条目）。
 *   - 回收站条目、银行卡/笔记不进候选；自定义分类可填。
 *   - 置顶候选排前，其余按最近修改倒序；上限 8。
 */
public final class AutofillMatcher {

    public static final int MAX_CANDIDATES = 8;

    private AutofillMatcher() {
    }

    /**
     * 找候选条目。
     *
     * @param entries     未删条目列表（传入含回收站也会被过滤）
     * @param webDomain   页面域名（浏览器），无则传 null/空
     * @param packageName 原生 App 包名，无则传 null/空
     */
    public static List<Entry> findCandidates(List<Entry> entries,
                                             String webDomain,
                                             String packageName) {
        List<Entry> matched = new ArrayList<>();
        if (entries == null) return matched;
        boolean hasDomain = webDomain != null && !webDomain.trim().isEmpty();
        boolean hasPackage = packageName != null && !packageName.trim().isEmpty();
        if (!hasDomain && !hasPackage) return matched;

        for (Entry e : entries) {
            if (e == null || e.isDeleted()) continue;
            if (e.type == Entry.TYPE_CARD || e.type == Entry.TYPE_NOTE) continue;
            boolean hit = hasDomain
                    ? DomainUtil.siteMatches(webDomain.trim(), e.urls)
                    : e.matchesPackage(packageName.trim());
            if (hit) matched.add(e);
        }
        Collections.sort(matched, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                if (a.pinned != b.pinned) return a.pinned ? -1 : 1;
                int c = Long.compare(b.updatedAt, a.updatedAt);
                if (c != 0) return c;
                String x = a.title == null ? "" : a.title;
                String y = b.title == null ? "" : b.title;
                return x.compareToIgnoreCase(y);
            }
        });
        if (matched.size() > MAX_CANDIDATES) {
            return new ArrayList<>(matched.subList(0, MAX_CANDIDATES));
        }
        return matched;
    }

    /** 旧签名兼容：query 只当域名用（包名请走三参版，避免混用误填） */
    public static List<Entry> findCandidates(List<Entry> entries, String domainQuery) {
        return findCandidates(entries, domainQuery, null);
    }

    /**
     * 待确认查重的「同一站点」判定：域名注册域等值，或包名精确全等，
     * 或标题全等（忽略大小写）。域名路规则不变，包名路不放宽。
     */
    public static boolean isSameSite(Entry e, String url, String packageName, String title) {
        if (e == null || e.isDeleted()) return false;
        if (url != null && !url.trim().isEmpty()
                && DomainUtil.siteMatches(url.trim(), e.urls)) {
            return true;
        }
        if (packageName != null && !packageName.trim().isEmpty()
                && e.matchesPackage(packageName.trim())) {
            return true;
        }
        return title != null && !title.trim().isEmpty()
                && e.title != null && title.trim().equalsIgnoreCase(e.title.trim());
    }

    // ---- 字段判定纯函数（星N2/N4，服务层只做结构解析）----

    public static final int FIELD_NONE = 0;
    public static final int FIELD_USERNAME = 1;
    public static final int FIELD_PASSWORD = 2;
    public static final int FIELD_NEW_PASSWORD = 3;
    public static final int FIELD_CURRENT_PASSWORD = 4;
    public static final int FIELD_EMAIL = 5;
    public static final int FIELD_PHONE = 6;

    /**
     * 按 autofillHints 判定字段（星N2）：系统给的 hints 是
     * App 自己声明的语义，比 hint/id 猜测可靠，优先于启发式。
     * 认不出返回 FIELD_NONE，调用方再走启发式。
     */
    public static int classifyHints(String[] hints) {
        if (hints == null) return FIELD_NONE;
        for (String h : hints) {
            if (h == null) continue;
            String x = h.trim().toLowerCase(java.util.Locale.ROOT);
            switch (x) {
                case "newpassword": return FIELD_NEW_PASSWORD;
                case "currentpassword": return FIELD_CURRENT_PASSWORD;
                case "password": return FIELD_PASSWORD;
                case "username": return FIELD_USERNAME;
                case "emailaddress": case "email": return FIELD_EMAIL;
                case "phone": case "phonenumber": return FIELD_PHONE;
                default: break;
            }
        }
        return FIELD_NONE;
    }

    /**
     * 改密表单保存时抓哪个密码框（星N4）：旧/新/确认三框时
     * 旧版抓第一个（旧密码），存进库的是已失效的旧密码。
     * 规则：newPassword hint 优先；多个框值里出现两次的
     * （新+确认相同）优先；否则取最后一个非空。
     *
     * @param kinds  每框 FIELD_*（密码类）
     * @param values 每框当前值
     * @return 选中下标，无可用返回 -1
     */
    public static int chooseSavePasswordIndex(int[] kinds, String[] values) {
        if (kinds == null || values == null) return -1;
        int n = Math.min(kinds.length, values.length);
        for (int i = 0; i < n; i++) {
            if (kinds[i] == FIELD_NEW_PASSWORD
                    && values[i] != null && !values[i].isEmpty()) return i;
        }
        // 新+确认同值出现两次，且不是第一个（旧密码）独占
        for (int i = n - 1; i >= 0; i--) {
            if (values[i] == null || values[i].isEmpty()) continue;
            int same = 0;
            for (int j = 0; j < n; j++) {
                if (values[i].equals(values[j])) same++;
            }
            if (same >= 2) return i;
        }
        for (int i = n - 1; i >= 0; i--) {
            if (kinds[i] != FIELD_CURRENT_PASSWORD
                    && values[i] != null && !values[i].isEmpty()) return i;
        }
        for (int i = n - 1; i >= 0; i--) {
            if (values[i] != null && !values[i].isEmpty()) return i;
        }
        return -1;
    }

    /**
     * 填充时填哪个密码框（星N4 对侧）：改密表单填当前密码框，
     * 不往新密码框里糊旧密码。current hint 优先，其次普通
     * password，最后才 new。
     */
    public static int chooseFillPasswordIndex(int[] kinds) {
        if (kinds == null || kinds.length == 0) return -1;
        for (int i = 0; i < kinds.length; i++) {
            if (kinds[i] == FIELD_CURRENT_PASSWORD) return i;
        }
        for (int i = 0; i < kinds.length; i++) {
            if (kinds[i] == FIELD_PASSWORD) return i;
        }
        return 0;
    }
}
