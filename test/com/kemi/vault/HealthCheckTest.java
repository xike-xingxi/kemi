package com.kemi.vault;

import com.kemi.vault.data.Entry;
import com.kemi.vault.data.HealthCheck;

import java.util.ArrayList;
import java.util.List;

/** 全库体检判定单测（星语第二批，F3） */
public class HealthCheckTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    private static final long DAY = 86400000L;
    private static final long NOW = 1800000000000L;

    private static Entry entry(String title, String pw, long createdDaysAgo) {
        Entry e = new Entry();
        e.title = title;
        e.password = pw;
        e.createdAt = NOW - createdDaysAgo * DAY;
        e.updatedAt = e.createdAt;
        return e;
    }

    public static void main(String[] a) {
        System.out.println("== 全库体检 ==");

        // 空库/空密码/已删不参与
        HealthCheck.Report empty = HealthCheck.check(new ArrayList<Entry>(), NOW);
        check("空库满分", empty.score == 100 && empty.total == 0);
        List<Entry> skip = new ArrayList<>();
        skip.add(entry("笔记", "", 10));
        Entry del = entry("已删", "123456", 10);
        del.deletedAt = NOW;
        skip.add(del);
        HealthCheck.Report sr = HealthCheck.check(skip, NOW);
        check("空密码与已删不参与", sr.total == 0 && sr.weak.isEmpty());

        // 弱：常见弱口令 + 太短 + 纯数字 + 键盘序列 + 与账号相同
        List<Entry> weak = new ArrayList<>();
        weak.add(entry("甲站", "password", 10));
        weak.add(entry("乙站", "Ab1!", 10));
        weak.add(entry("丙站", "19900101", 10));
        Entry same = entry("丁站", "zhangsan2024!", 10);
        same.username = "zhangsan";
        weak.add(same);
        weak.add(entry("戊站", "xQwerty9!z", 10));
        weak.add(entry("己站", "aaaaaaaa9!", 10));
        HealthCheck.Report wr = HealthCheck.check(weak, NOW);
        check("弱密码全命中", wr.weak.size() == 6);
        check("弱原因类别齐", wr.weak.toString() != null
                && hasReason(wr, "常见弱口令") && hasReason(wr, "纯数字")
                && hasReason(wr, "与账号相同") && hasReason(wr, "键盘序列")
                && hasReason(wr, "重复字符"));

        // 强密码不误报
        List<Entry> strong = new ArrayList<>();
        strong.add(entry("强站", "Tr7!kQ9#mZ2$xW8p", 10));
        HealthCheck.Report str = HealthCheck.check(strong, NOW);
        check("强密码健康满分", str.allHealthy() && str.score == 100);

        // 重复逐字相同 vs 疑似变体
        List<Entry> dup = new ArrayList<>();
        dup.add(entry("A", "SamePass9!x", 10));
        dup.add(entry("B", "SamePass9!x", 10));
        dup.add(entry("C", "Variant123!", 10));
        dup.add(entry("D", "variant", 10));
        dup.add(entry("E", "Unique9!xQ", 10));
        HealthCheck.Report dr = HealthCheck.check(dup, NOW);
        check("重复一组两条", dr.duplicates.size() == 1
                && dr.duplicates.get(0).entries.size() == 2);
        check("疑似变体单列不并入重复", dr.variants.size() == 1
                && dr.variants.get(0).entries.size() == 2);

        // 久未更换：createdAt 口径 + history 头口径 + 异常时间
        List<Entry> stale = new ArrayList<>();
        stale.add(entry("老站", "Tr7!kQ9#mZ2$xW8p", 400));
        stale.add(entry("陈年站", "Tr7!kQ9#mZ2$xW8q", 800));
        Entry hist = entry("换过站", "Tr7!kQ9#mZ2$xW8r", 900);
        hist.history.add(new Entry.PasswordHistory("OldPass9!x", NOW - 10 * DAY));
        stale.add(hist);
        Entry future = entry("未来站", "Tr7!kQ9#mZ2$xW8s", -5);
        stale.add(future);
        HealthCheck.Report tr = HealthCheck.check(stale, NOW);
        check("久未更换两条", tr.stale.size() == 2);
        check("超730天标重点", tr.stale.get(0).severe
                && tr.stale.get(0).days == 800);
        check("有历史按换下时刻算不算久", !hasStale(tr, "换过站"));
        check("未来时间归时间未知", tr.unknownAgeCount == 1);

        // 健康分扣分公式：1 弱(-8) + 1 重复组(-6) + 1 久未更换(-3) = 83
        List<Entry> mix = new ArrayList<>();
        mix.add(entry("弱站", "123456", 10));
        mix.add(entry("重甲", "SamePass9!x", 10));
        mix.add(entry("重乙", "SamePass9!x", 10));
        mix.add(entry("老站", "Tr7!kQ9#mZ2$xW8p", 400));
        HealthCheck.Report mr = HealthCheck.check(mix, NOW);
        check("健康分扣分公式", mr.score == 83);
        check("副标题汇总", mr.summary().contains("弱 1")
                && mr.summary().contains("重复 1 组")
                && mr.summary().contains("久未更换 1"));

        // 扣分上限：10 条弱只扣 40
        List<Entry> many = new ArrayList<>();
        for (int i = 0; i < 10; i++) many.add(entry("弱" + i, "12345" + i, 10));
        HealthCheck.Report manyR = HealthCheck.check(many, NOW);
        check("弱扣分上限40", manyR.score == 60);

        // 1.8.4：空库不计分口径（环面画「—」不显 100，
        // 副标题明说没有可体检的密码）
        check("空库副标题不报满分",
                "还没有可体检的密码".equals(empty.summary())
                        && empty.total == 0);
        // 1.8.4：报告页 onResume 重算的数据面——改完密码
        // 后重跑 check，弱清单消失、分数回升（旧报告不残留）
        List<Entry> refresh = new ArrayList<>();
        Entry fixme = entry("改密站", "123456", 10);
        refresh.add(fixme);
        HealthCheck.Report before = HealthCheck.check(refresh, NOW);
        fixme.password = "Tr7!kQ9#mZ2$xW8p";
        HealthCheck.Report after = HealthCheck.check(refresh, NOW);
        check("改密后重算清单刷新", before.weak.size() == 1
                && after.weak.isEmpty() && after.score > before.score);
        // 年龄估算值本身（文案「已约 X 天」不承诺方向）
        check("久未天数估算值", tr.stale.get(1).days == 400);

        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }

    private static boolean hasReason(HealthCheck.Report r, String reason) {
        for (HealthCheck.WeakItem w : r.weak) {
            if (w.reasons.contains(reason)) return true;
        }
        return false;
    }

    private static boolean hasStale(HealthCheck.Report r, String title) {
        for (HealthCheck.StaleItem s : r.stale) {
            if (title.equals(s.entry.title)) return true;
        }
        return false;
    }
}
