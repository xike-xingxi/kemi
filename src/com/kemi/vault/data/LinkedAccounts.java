package com.kemi.vault.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 关联账号（2.0.0）：一条记录能用哪些第三方方式登录，
 * 以及各自的账号（如「这个站能用 QQ / 微信 / 支付宝登录，
 * QQ 号是 xxx」）。编辑页按键弹窗多选，勾了才出现填写框。
 *
 * 存储口径（数据格式不变、旧条目天然兼容）：
 * - 邮箱 / 手机号走 Entry 原有专用字段 email / phone
 *   （Autofill、查重、粘贴识别都认它们，不挪窝）；
 * - QQ / 微信沿用 1.9.10 以前的存法：custom 里键名就是
 *   「QQ」/「微信」；其余主流方式同理，键名即方式名
 *   （支付宝 / 微博 / 抖音 / 淘宝 / 京东 / 网易 / Apple /
 *   Google），随库 / 二维码 / CSV 的 custom 通道往返，
 *   搜索 haystack 本就含 custom 键值，新字段自动可搜；
 * - 「其他」自填方式存 custom 键「关联·&lt;名字&gt;」，
 *   显示时去掉前缀；老版本打开只会把它当一条名字带
 *   前缀的自定义字段，不丢数据。
 *
 * 空值不存：勾选了但没填，保存时不落任何键（下次打开
 * 该方式呈未勾选——勾选态本身不单独持久化，与旧版
 * 邮箱/手机/QQ/微信勾选框口径一致）。
 *
 * 与高级组的「关联的 App（包名）」是两回事：这里记的是
 * 第三方登录账号，包名是 Autofill 认 App 用的，互不影响。
 */
public final class LinkedAccounts {

    /** 邮箱（专用字段 email） */
    public static final String EMAIL = "邮箱";
    /** 手机号（专用字段 phone） */
    public static final String PHONE = "手机号";
    /** 「其他」自填方式在 custom 里的键前缀 */
    public static final String OTHER_PREFIX = "关联·";

    /**
     * 主流登录方式清单（弹窗顺序即此顺序）：老大点名的
     * QQ / 微信打头，支付宝 / 微博 / 抖音 / 淘宝 / 京东 /
     * 网易 / Apple / Google 居中，手机号 / 邮箱收尾
     * （它们是专用字段，但对用户是同一种「登录方式」）。
     */
    private static final String[] PROVIDERS = {
            "QQ", "微信", "支付宝", "微博", "抖音", "淘宝",
            "京东", "网易", "Apple", "Google", PHONE, EMAIL
    };

    private LinkedAccounts() { }

    /** 主流方式清单（弹窗 / 填写框 / 详情的统一顺序） */
    public static List<String> providers() {
        List<String> out = new ArrayList<>();
        for (String p : PROVIDERS) out.add(p);
        return out;
    }

    public static boolean isProvider(String key) {
        if (key == null) return false;
        for (String p : PROVIDERS) if (p.equals(key)) return true;
        return false;
    }

    /** 是不是「其他」自填方式的键（关联·名字） */
    public static boolean isOtherKey(String key) {
        return key != null && key.startsWith(OTHER_PREFIX)
                && !key.substring(OTHER_PREFIX.length()).trim().isEmpty();
    }

    /**
     * 这个 custom 键归不归关联账号管（编辑页自定义字段区 /
     * 详情自定义卡要跳过它们，避免同一账号出现两处）。
     * 邮箱 / 手机号若被手工写进 custom 也算归这里管：
     * read() 在专用字段为空时回退读它（旧手工字段 /
     * CSV 导入存量不丢），保存时归一进专用字段并清掉
     * custom 副本，防双份打架。
     */
    public static boolean isLinkedKey(String key) {
        return isProvider(key) || isOtherKey(key);
    }

    /** 显示名：其他方式去掉前缀，主流方式原样 */
    public static String displayName(String key) {
        if (key == null) return "";
        if (isOtherKey(key)) {
            return key.substring(OTHER_PREFIX.length()).trim();
        }
        return key;
    }

    /**
     * 「其他」里手填的名字 -> 存储键。填的正好是主流方式
     * （如「QQ」）就归到那个方式，不另起一份；已带前缀
     * 的原样；空名返回 null（调用方拦下提示）。
     */
    public static String keyForOther(String name) {
        if (name == null) return null;
        String n = name.trim();
        if (n.isEmpty()) return null;
        if (isProvider(n)) return n;
        if (isOtherKey(n)) return OTHER_PREFIX + displayName(n);
        if (n.startsWith(OTHER_PREFIX)) return null; // 只剩前缀、没名字
        return OTHER_PREFIX + n;
    }

    /** 任意键归一：主流原样、其他补前缀、空返回 null */
    public static String normalizeKey(String key) {
        if (key == null) return null;
        String k = key.trim();
        if (k.isEmpty()) return null;
        if (isProvider(k)) return k;
        return keyForOther(k);
    }

    /**
     * 从条目读出已关联账号（键 -> 值），主流方式按清单
     * 顺序、其他方式按 custom 原序排在后面；只收非空值。
     * 旧条目映射：email/phone + custom 的 QQ/微信（及
     * 任何主流方式键）直接命中，无需迁移。邮箱 / 手机号
     * 专用字段为空时回退读 custom 同名键——旧版高级组
     * 手工加的「邮箱」/「手机号」字段、CSV 导入造出的
     * 同名 custom 都走这条路回显，编辑保存时 apply()
     * 把值归一进专用字段、清掉 custom 副本，不丢不重；
     * 专用字段已有值时以专用为准，custom 副本忽略。
     */
    public static LinkedHashMap<String, String> read(Entry e) {
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        if (e == null) return out;
        for (String p : PROVIDERS) {
            String v;
            if (EMAIL.equals(p)) v = e.email;
            else if (PHONE.equals(p)) v = e.phone;
            else v = e.custom == null ? null : e.custom.get(p);
            if ((EMAIL.equals(p) || PHONE.equals(p))
                    && (v == null || v.trim().isEmpty())
                    && e.custom != null) {
                v = e.custom.get(p);
            }
            if (v != null && !v.trim().isEmpty()) out.put(p, v.trim());
        }
        if (e.custom != null) {
            for (Map.Entry<String, String> en : e.custom.entrySet()) {
                if (!isOtherKey(en.getKey())) continue;
                String v = en.getValue();
                if (v != null && !v.trim().isEmpty()) {
                    out.put(OTHER_PREFIX + displayName(en.getKey()), v.trim());
                }
            }
        }
        return out;
    }

    /**
     * 清洗一份「键 -> 值」：键归一、值 trim、空值丢弃、
     * 同键后写覆盖先写；输出主流按清单序、其他保输入序。
     */
    public static LinkedHashMap<String, String> clean(
            Map<String, String> values) {
        LinkedHashMap<String, String> tmp = new LinkedHashMap<>();
        if (values != null) {
            for (Map.Entry<String, String> en : values.entrySet()) {
                String k = normalizeKey(en.getKey());
                String v = en.getValue() == null ? "" : en.getValue().trim();
                if (k != null && !v.isEmpty()) tmp.put(k, v);
            }
        }
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        for (String p : PROVIDERS) {
            if (tmp.containsKey(p)) out.put(p, tmp.remove(p));
        }
        out.putAll(tmp);
        return out;
    }

    /**
     * 把关联账号写回条目：email / phone 按选中值定（没选
     * 或空值存空，与旧勾选框「没勾存空」一致）；custom 里
     * 先清掉全部关联键再写回非空的其余方式，普通自定义
     * 字段原样保留。取消勾选 = 不在 values 里 = 对应键
     * 被移除。
     */
    public static void apply(Entry e, Map<String, String> values) {
        if (e == null) return;
        LinkedHashMap<String, String> clean = clean(values);
        e.email = clean.containsKey(EMAIL) ? clean.get(EMAIL) : "";
        e.phone = clean.containsKey(PHONE) ? clean.get(PHONE) : "";
        if (e.custom == null) e.custom = new LinkedHashMap<>();
        List<String> drop = new ArrayList<>();
        for (String k : e.custom.keySet()) {
            if (isLinkedKey(k)) drop.add(k);
        }
        for (String k : drop) e.custom.remove(k);
        for (Map.Entry<String, String> en : clean.entrySet()) {
            if (EMAIL.equals(en.getKey()) || PHONE.equals(en.getKey())) {
                continue;
            }
            e.custom.put(en.getKey(), en.getValue());
        }
    }

    /**
     * 弹窗确认前算账：当前已填、但新勾选里被取消的方式
     * （显示名清单）。非空时 UI 先弹确认防丢，空则直接落。
     * current 是当前填写框的键 -> 值（空值不算丢）。
     */
    public static List<String> removedWithValue(
            Map<String, String> current, Set<String> newSelection) {
        List<String> out = new ArrayList<>();
        if (current == null) return out;
        for (Map.Entry<String, String> en : current.entrySet()) {
            String k = normalizeKey(en.getKey());
            if (k == null) continue;
            String v = en.getValue() == null ? "" : en.getValue().trim();
            if (v.isEmpty()) continue;
            if (newSelection == null || !newSelection.contains(k)) {
                out.add(displayName(k));
            }
        }
        return out;
    }
}
