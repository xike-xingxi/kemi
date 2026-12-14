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
}
