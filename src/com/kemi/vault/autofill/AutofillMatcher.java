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

    // ---- walk 字段分类纯函数（T8 抽取，逐分支对照原 walk）----
    // inputType 位值与 android.text.InputType 对齐，纯 JVM
    // 可测不引 android：MASK_CLASS=0x0f、MASK_VARIATION=0xff0。
    public static final int FLAG_PASSWORD = 1;
    public static final int FLAG_EMAIL = 2;
    public static final int FLAG_PHONE = 4;
    public static final int FLAG_URL = 8;
    public static final int FLAG_USERNAME = 16;

    /** classifyField 返回值打包：kind<<8 | flags */
    public static int kindOf(int packed) { return packed >> 8; }
    public static int flagsOf(int packed) { return packed & 0xFF; }
    public static boolean hasFlag(int packed, int flag) {
        return (flagsOf(packed) & flag) != 0;
    }

    /** 是不是输入框（原 walk isInput 判定原样抽取） */
    public static boolean isInputField(String className, int inputType) {
        String cn = className == null ? "" : className;
        return cn.contains("EditText")
                || cn.contains("AutoCompleteTextView")
                || (inputType & 0x0000000f) != 0;
    }

    /**
     * 字段分类（原 KemiAutofillService.walk 内判定逐分支
     * 抽取，行为不变）：先按 inputType variation + hint/
     * idEntry/contentDescription 关键词启发式，再被
     * autofillHints 语义覆盖（hints 传 null 表示无 hints
     * 或 API&lt;26 不看 hints）。
     *
     * B-2 已修（1.8.6 独立复核打回，原留痕的错位确认为
     * 真 bug）：原 walk 集合 {0x80, 0x90, 0x10} 与
     * Android 实际值错位——TEXT 0x10 实为 URI（网址框被
     * 当密码框）、WEB_PASSWORD 0xe0 不在集合内（网页
     * 密码框认不出）。现 TEXT 密码集合改
     * {0x80 PASSWORD, 0x90 VISIBLE_PASSWORD,
     * 0xe0 WEB_PASSWORD}；NUMBER 0x10
     * （NUMBER_VARIATION_PASSWORD）保留。顺带 TEXT 0x10
     * (URI) 并入 isUrl、0xd0 (WEB_EMAIL_ADDRESS) 并入
     * isEmail，均按 TEXT 类门控，免 NUMBER 0x10 误判。
     */
    public static int classifyField(int inputType, String hint,
                                    String idEntry, String tag,
                                    String[] hints) {
        int variation = inputType & 0x00000ff0;
        int klass = inputType & 0x0000000f;

        boolean isPassword =
            (klass == 1 /* TYPE_CLASS_TEXT */
                && (variation == 0x00000080  // TEXT_VARIATION_PASSWORD
                    || variation == 0x00000090  // TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == 0x000000e0))  // TEXT_VARIATION_WEB_PASSWORD
            || (klass == 2 /* TYPE_CLASS_NUMBER */
                && variation == 0x00000010);  // NUMBER_VARIATION_PASSWORD

        String combined = ((hint == null ? "" : hint) + " "
                + (idEntry == null ? "" : idEntry) + " "
                + (tag == null ? "" : tag))
                .toLowerCase(java.util.Locale.ROOT);

        boolean isEmail = combined.contains("email")
                || combined.contains("mail")
                || combined.contains("邮箱")
                || combined.contains("邮件")
                || variation == 0x00000020   // TEXT_VARIATION_EMAIL_ADDRESS
                || (klass == 1
                    && variation == 0x000000d0);  // TEXT_VARIATION_WEB_EMAIL_ADDRESS

        boolean isPhone = combined.contains("phone")
                || combined.contains("mobile")
                || combined.contains("tel")
                || combined.contains("手机")
                || combined.contains("电话")
                || klass == 3; // TYPE_CLASS_PHONE

        boolean isUrl = combined.contains("url")
                || combined.contains("网址")
                || combined.contains("website")
                || combined.contains("domain")
                || combined.contains("链接")
                || (klass == 1
                    && variation == 0x00000010);  // TEXT_VARIATION_URI

        boolean isUsername = !isPassword && !isUrl && (
                combined.contains("user")
                || combined.contains("account")
                || combined.contains("login")
                || combined.contains("name")
                || combined.contains("账号")
                || combined.contains("帐号")
                || combined.contains("用户名")
                || combined.contains("用户"));

        if (isEmail) isUsername = true;

        int kind = FIELD_NONE;
        if (hints != null) {
            kind = classifyHints(hints);
        }
        if (kind != FIELD_NONE) {
            isPassword = kind == FIELD_PASSWORD
                    || kind == FIELD_NEW_PASSWORD
                    || kind == FIELD_CURRENT_PASSWORD;
            isEmail = kind == FIELD_EMAIL;
            isPhone = kind == FIELD_PHONE;
            isUsername = kind == FIELD_USERNAME || isEmail;
            if (isPassword) isUrl = false;
        } else if (isPassword) {
            kind = FIELD_PASSWORD;
        }

        int flags = (isPassword ? FLAG_PASSWORD : 0)
                | (isEmail ? FLAG_EMAIL : 0)
                | (isPhone ? FLAG_PHONE : 0)
                | (isUrl ? FLAG_URL : 0)
                | (isUsername ? FLAG_USERNAME : 0);
        return (kind << 8) | flags;
    }
}
