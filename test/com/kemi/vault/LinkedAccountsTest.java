package com.kemi.vault;

import com.kemi.vault.data.Entry;
import com.kemi.vault.data.LinkedAccounts;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 关联账号弹窗多选（2.0.0）数据层验证：多选保存/读取往返、
 * 取消勾选移除、旧条目兼容（邮箱/手机/QQ/微信原存法）、
 * 空值不存脏数据、其他方式前缀、搜索覆盖。
 */
public class LinkedAccountsTest {

    static int passed = 0;
    static int failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  [通过] " + name); }
        else { failed++; System.out.println("  [失败] " + name); }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 清单 ==");
        List<String> ps = LinkedAccounts.providers();
        check("主流清单 12 项", ps.size() == 12);
        check("QQ/微信打头、手机/邮箱收尾",
                "QQ".equals(ps.get(0)) && "微信".equals(ps.get(1))
                        && "手机号".equals(ps.get(10))
                        && "邮箱".equals(ps.get(11)));
        check("含支付宝/微博/抖音/淘宝/京东/网易/Apple/Google",
                ps.containsAll(Arrays.asList("支付宝", "微博", "抖音",
                        "淘宝", "京东", "网易", "Apple", "Google")));

        System.out.println("== 多选保存/读取往返 ==");
        Entry e = new Entry();
        e.title = "某站";
        Map<String, String> sel = new LinkedHashMap<>();
        sel.put("微信", " wx_1 ");
        sel.put("QQ", "12345");
        sel.put("支付宝", "a@b.com");
        sel.put("邮箱", "me@example.com");
        sel.put("手机号", "13800000000");
        sel.put("Google", "g@example.com");
        LinkedAccounts.apply(e, sel);
        check("邮箱进专用字段", "me@example.com".equals(e.email));
        check("手机号进专用字段", "13800000000".equals(e.phone));
        check("QQ 进 custom 原键", "12345".equals(e.custom.get("QQ")));
        check("微信 trim 后进 custom", "wx_1".equals(e.custom.get("微信")));
        check("支付宝进 custom", "a@b.com".equals(e.custom.get("支付宝")));
        check("邮箱不重复进 custom", !e.custom.containsKey("邮箱"));
        LinkedHashMap<String, String> back = LinkedAccounts.read(e);
        check("往返 6 项不丢", back.size() == 6
                && "12345".equals(back.get("QQ"))
                && "g@example.com".equals(back.get("Google"))
                && "me@example.com".equals(back.get("邮箱")));
        check("往返顺序按清单（QQ 在微信前、邮箱最后）",
                "QQ".equals(back.keySet().iterator().next())
                        && "邮箱".equals(back.keySet().toArray()[5]));

        // 整库序列化往返（格式不变，custom 通道带过去）
        e.id = "id-1";
        byte[] bytes = Entry.serializeAll(Arrays.asList(e));
        Entry e2 = Entry.deserializeAll(bytes).get(0);
        check("序列化往返关联账号不丢",
                LinkedAccounts.read(e2).size() == 6
                        && "a@b.com".equals(e2.custom.get("支付宝")));

        System.out.println("== 取消勾选移除 ==");
        Map<String, String> cur = new LinkedHashMap<>(back);
        List<String> removed = LinkedAccounts.removedWithValue(cur,
                new LinkedHashSet<>(Arrays.asList("QQ", "邮箱")));
        check("取消有值方式算账（微信/支付宝/Google/手机号）",
                removed.size() == 4 && removed.contains("微信")
                        && removed.contains("支付宝"));
        check("全保留时无移除", LinkedAccounts.removedWithValue(cur,
                new LinkedHashSet<>(cur.keySet())).isEmpty());
        Map<String, String> emptyCur = new LinkedHashMap<>();
        emptyCur.put("抖音", "  ");
        check("取消空值方式不算丢", LinkedAccounts.removedWithValue(
                emptyCur, new LinkedHashSet<String>()).isEmpty());
        Map<String, String> keep = new LinkedHashMap<>();
        keep.put("QQ", "12345");
        keep.put("邮箱", "me@example.com");
        LinkedAccounts.apply(e, keep);
        check("取消勾选后对应键移除",
                !e.custom.containsKey("微信")
                        && !e.custom.containsKey("支付宝")
                        && !e.custom.containsKey("Google")
                        && e.phone.isEmpty()
                        && "12345".equals(e.custom.get("QQ"))
                        && "me@example.com".equals(e.email));

        System.out.println("== 旧条目兼容 ==");
        Entry old = new Entry();
        old.email = "old@example.com";
        old.phone = "13900000000";
        old.custom.put("QQ", "999");
        old.custom.put("微信", "old_wx");
        old.custom.put("API", "keep-me");
        old.custom.put("过期", "2027-01-31");
        LinkedHashMap<String, String> oldRead = LinkedAccounts.read(old);
        check("旧四件套直接映射（无需迁移）", oldRead.size() == 4
                && "999".equals(oldRead.get("QQ"))
                && "old_wx".equals(oldRead.get("微信"))
                && "13900000000".equals(oldRead.get("手机号"))
                && "old@example.com".equals(oldRead.get("邮箱")));
        LinkedAccounts.apply(old, oldRead);
        check("旧条目原样写回、普通自定义保留",
                "keep-me".equals(old.custom.get("API"))
                        && "2027-01-31".equals(old.custom.get("过期"))
                        && "999".equals(old.custom.get("QQ"))
                        && old.email.equals("old@example.com"));

        System.out.println("== 旧手工 custom 邮箱/手机号存量（B1） ==");
        // 旧版高级组手工加字段 / CSV 导入可造出 custom
        // 「邮箱」/「手机号」而专用字段为空：必须回显，
        // 编辑保存归一进专用字段，不许无声删掉。
        Entry manual = new Entry();
        manual.custom.put("邮箱", "manual@example.com");
        manual.custom.put("手机号", "13911112222");
        manual.custom.put("API", "keep-me");
        LinkedHashMap<String, String> manualRead =
                LinkedAccounts.read(manual);
        check("custom 邮箱/手机号回退回显", manualRead.size() == 2
                && "manual@example.com".equals(manualRead.get("邮箱"))
                && "13911112222".equals(manualRead.get("手机号")));
        LinkedAccounts.apply(manual, manualRead);
        check("保存归一进专用字段不丢",
                "manual@example.com".equals(manual.email)
                        && "13911112222".equals(manual.phone));
        check("custom 副本清掉不重复、普通自定义保留",
                !manual.custom.containsKey("邮箱")
                        && !manual.custom.containsKey("手机号")
                        && "keep-me".equals(manual.custom.get("API"))
                        && LinkedAccounts.read(manual).size() == 2);
        Entry both = new Entry();
        both.email = "dedicated@example.com";
        both.phone = "13833334444";
        both.custom.put("邮箱", "stale@example.com");
        both.custom.put("手机号", "13900001111");
        LinkedHashMap<String, String> bothRead = LinkedAccounts.read(both);
        check("专用与 custom 并存时专用优先不重复",
                bothRead.size() == 2
                        && "dedicated@example.com".equals(bothRead.get("邮箱"))
                        && "13833334444".equals(bothRead.get("手机号")));
        LinkedAccounts.apply(both, bothRead);
        check("专用优先写回清掉 custom 旧副本",
                "dedicated@example.com".equals(both.email)
                        && !both.custom.containsKey("邮箱")
                        && !both.custom.containsKey("手机号"));
        Entry blankDedicated = new Entry();
        blankDedicated.email = "  ";
        blankDedicated.custom.put("邮箱", " fallback@example.com ");
        check("专用字段空白也回退 custom 且 trim",
                "fallback@example.com".equals(
                        LinkedAccounts.read(blankDedicated).get("邮箱")));

        System.out.println("== 空值不存脏数据 ==");
        Entry e3 = new Entry();
        Map<String, String> withEmpty = new LinkedHashMap<>();
        withEmpty.put("QQ", "");
        withEmpty.put("抖音", "   ");
        withEmpty.put("邮箱", "");
        withEmpty.put("", "x");
        withEmpty.put(null, "y");
        LinkedAccounts.apply(e3, withEmpty);
        check("勾了没填不落键", e3.custom.isEmpty()
                && e3.email.isEmpty() && e3.phone.isEmpty());
        check("空条目读出空", LinkedAccounts.read(new Entry()).isEmpty());
        check("null 条目不崩", LinkedAccounts.read(null).isEmpty());

        System.out.println("== 其他方式 ==");
        check("其他名字加前缀",
                "关联·B站".equals(LinkedAccounts.keyForOther(" B站 ")));
        check("其他填主流名归主流",
                "QQ".equals(LinkedAccounts.keyForOther("QQ")));
        check("其他空名拒绝", LinkedAccounts.keyForOther("  ") == null
                && LinkedAccounts.keyForOther("关联·") == null);
        Entry e4 = new Entry();
        Map<String, String> other = new LinkedHashMap<>();
        other.put(LinkedAccounts.keyForOther("B站"), "bili_1");
        other.put("QQ", "1");
        LinkedAccounts.apply(e4, other);
        check("其他存带前缀键", "bili_1".equals(e4.custom.get("关联·B站")));
        LinkedHashMap<String, String> otherBack = LinkedAccounts.read(e4);
        check("其他回显键与显示名",
                "bili_1".equals(otherBack.get("关联·B站"))
                        && "B站".equals(LinkedAccounts.displayName("关联·B站")));
        check("isLinkedKey 认主流与带前缀、不认普通自定义",
                LinkedAccounts.isLinkedKey("淘宝")
                        && LinkedAccounts.isLinkedKey("关联·B站")
                        && !LinkedAccounts.isLinkedKey("API")
                        && !LinkedAccounts.isLinkedKey("过期"));

        System.out.println("== 搜索覆盖 ==");
        Entry e5 = new Entry();
        e5.title = "购物站";
        Map<String, String> s5 = new LinkedHashMap<>();
        s5.put("淘宝", "tb_user_7");
        s5.put(LinkedAccounts.keyForOther("B站"), "bili_9");
        LinkedAccounts.apply(e5, s5);
        check("搜方式名命中", e5.matchesQuery("淘宝"));
        check("搜关联账号值命中", e5.matchesQuery("tb_user_7"));
        check("搜其他方式值命中", e5.matchesQuery("bili_9"));
        check("搜索副标题说明命中方式",
                "淘宝：tb_user_7".equals(e5.subtitleFor("tb_user_7")));
        // 邮箱/手机号走专用字段、custom 无键名，方式名
        // 本身也要能搜（N2）；副标题说明命中方式。
        Entry e6 = new Entry();
        e6.title = "某站";
        Map<String, String> s6 = new LinkedHashMap<>();
        s6.put("邮箱", "me@example.com");
        s6.put("手机号", "13800000000");
        LinkedAccounts.apply(e6, s6);
        check("搜「邮箱」方式名命中", e6.matchesQuery("邮箱"));
        check("搜「手机号」方式名命中", e6.matchesQuery("手机号"));
        check("搜方式名副标题说明命中方式",
                "邮箱：me@example.com".equals(e6.subtitleFor("邮箱"))
                        && "手机号：13800000000".equals(
                                e6.subtitleFor("手机号")));
        Entry e7 = new Entry();
        e7.title = "存量站";
        e7.custom.put("邮箱", "legacy@example.com");
        check("custom 存量邮箱搜方式名与值都命中",
                e7.matchesQuery("邮箱")
                        && e7.matchesQuery("legacy@example.com"));

        System.out.println("===== LinkedAccountsTest: 通过 " + passed
                + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
