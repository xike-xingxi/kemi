package com.kemi.vault;

import com.kemi.vault.crypto.BiometricKeyPolicy;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;
import com.kemi.vault.util.LockPolicy;

import java.util.Arrays;

/**
 * 星语独立审查 BLOCKING/高优先级补修的纯逻辑回归：
 * B1 锁定时间判定、B3 降级密钥处置判定、N5 导入回滚守卫。
 * Keystore 与 Activity 生命周期本身跑不了 JVM，判定抽纯函数测，
 * 执行层（删钥匙/关框）靠代码路径 + 真机验收。
 */
public class XingyuFixTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        long t0 = 1_000_000L;

        // ---- B1 离开线 ----
        check("B1 宽限内未到期", !LockPolicy.isBackgroundDue(60, t0, t0 + 59_000));
        check("B1 恰到档位到期", LockPolicy.isBackgroundDue(60, t0, t0 + 60_000));
        check("B1 超档位到期", LockPolicy.isBackgroundDue(60, t0, t0 + 600_000));
        check("B1 每次离开档一退后台就到期",
                LockPolicy.isBackgroundDue(0, t0, t0));
        check("B1 仅重启/从不档不按离开锁",
                !LockPolicy.isBackgroundDue(-1, t0, t0 + 86_400_000));
        check("B1 没退过后台不到期",
                !LockPolicy.isBackgroundDue(60, 0, t0 + 600_000));

        // ---- B1 闲置线 ----
        check("B1 闲置未到期", !LockPolicy.isIdleDue(60, t0, t0 + 59_000));
        check("B1 闲置到期", LockPolicy.isIdleDue(60, t0, t0 + 60_000));
        check("B1 每次离开档不做前台闲置锁",
                !LockPolicy.isIdleDue(0, t0, t0 + 600_000));
        check("B1 仅重启/从不档不做闲置锁",
                !LockPolicy.isIdleDue(-1, t0, t0 + 600_000));

        // ---- B1 回填总闸：认证框切走超时回来不许填 ----
        check("B1 宽限内可填",
                LockPolicy.canFill(true, 60, t0, t0, t0 + 30_000));
        check("B1 切走超档位回来不可填",
                !LockPolicy.canFill(true, 60, t0, t0 + 600_000, t0 + 600_000));
        check("B1 分屏闲置超档位不可填",
                !LockPolicy.canFill(true, 60, 0, t0, t0 + 600_000));
        check("B1 库锁着不可填",
                !LockPolicy.canFill(false, 60, 0, t0, t0));
        check("B1 从不锁档可填",
                LockPolicy.canFill(true, -1, t0, t0, t0 + 86_400_000));

        // ---- B3 降级密钥处置 ----
        check("B3 绑认证保留",
                BiometricKeyPolicy.decide(true, true, Boolean.TRUE, false)
                        == BiometricKeyPolicy.KEEP);
        check("B3 不绑认证作废",
                BiometricKeyPolicy.decide(true, true, Boolean.FALSE, true)
                        == BiometricKeyPolicy.PURGE_KEY_AND_BLOB);
        check("B3 查不到且记过建钥等级保留",
                BiometricKeyPolicy.decide(true, true, null, true)
                        == BiometricKeyPolicy.KEEP);
        // 1.8.7 B-1 宽容迁移：查不到+没记过等级（1.7.4 旧钥匙）
        // 不再误清，暂留打来历未证标记，成功解密后补记
        check("B1 查不到且没记过等级宽容暂留",
                BiometricKeyPolicy.decide(true, true, null, false)
                        == BiometricKeyPolicy.KEEP);
        check("B1 查实不绑认证仍作废（不放宽）",
                BiometricKeyPolicy.decide(true, true, Boolean.FALSE, false)
                        == BiometricKeyPolicy.PURGE_KEY_AND_BLOB);
        check("B1 迁移补记后查不到保留",
                BiometricKeyPolicy.decide(true, true, null, true)
                        == BiometricKeyPolicy.KEEP);
        check("B3 密钥没了只清密文",
                BiometricKeyPolicy.decide(true, false, null, false)
                        == BiometricKeyPolicy.PURGE_BLOB_ONLY);
        check("B3 什么都没有不动",
                BiometricKeyPolicy.decide(false, false, null, false)
                        == BiometricKeyPolicy.KEEP);
        check("B3 没密文但降级密钥残留也作废",
                BiometricKeyPolicy.decide(false, true, Boolean.FALSE, false)
                        == BiometricKeyPolicy.PURGE_KEY_AND_BLOB);

        // ---- N5 导入回滚 ----
        Vault v = Vault.create("主密码测试-2026".toCharArray());
        Entry a1 = new Entry();
        a1.title = "A"; a1.username = "u1"; a1.password = "p1";
        a1.updatedAt = 1000;
        v.replaceAll(Arrays.asList(a1));

        // 合并导入后落盘失败：退回导入前
        Vault.StateSnapshot before = v.snapshotState();
        Entry b1 = new Entry();
        b1.title = "B"; b1.username = "u2"; b1.password = "p2";
        b1.updatedAt = 2000;
        v.merge(Arrays.asList(b1));
        Vault.StateSnapshot after = v.snapshotState();
        check("N5 导入后内存有两条", v.entries().size() == 2);
        check("N5 落盘失败回滚成功",
                v.restoreStateIfUnchanged(before, after));
        check("N5 回滚后只剩导入前一条",
                v.entries().size() == 1
                        && "A".equals(v.entries().get(0).title));

        // 覆盖导入后落盘失败：整库退回（含回收站/墓碑状态）
        Vault.StateSnapshot before2 = v.snapshotState();
        Entry c1 = new Entry();
        c1.title = "C"; c1.updatedAt = 3000;
        v.replaceAll(Arrays.asList(c1));
        Vault.StateSnapshot after2 = v.snapshotState();
        check("N5 覆盖后回滚成功",
                v.restoreStateIfUnchanged(before2, after2));
        check("N5 覆盖回滚恢复原条目",
                v.entries().size() == 1
                        && "A".equals(v.entries().get(0).title));

        // 导入后有人又编辑：拒绝回滚，不吞改动
        Vault.StateSnapshot before3 = v.snapshotState();
        Entry d1 = new Entry();
        d1.title = "D"; d1.updatedAt = 4000;
        v.merge(Arrays.asList(d1));
        Vault.StateSnapshot after3 = v.snapshotState();
        Entry edit = v.findById(a1.id).copy();
        edit.password = "changed";
        v.save(edit);
        check("N5 导入后有新编辑拒绝回滚",
                !v.restoreStateIfUnchanged(before3, after3));
        check("N5 拒绝回滚后改动还在",
                "changed".equals(v.findById(a1.id).password)
                        && v.entries().size() == 2);

        // 导入后已有别的保存落盘：拒绝回滚，防内存磁盘反向不一致
        Vault.StateSnapshot before4 = v.snapshotState();
        Entry e1 = new Entry();
        e1.title = "E"; e1.updatedAt = 5000;
        v.merge(Arrays.asList(e1));
        Vault.StateSnapshot after4 = v.snapshotState();
        v.markMainPersistedAsV3();
        check("N5 导入后已落盘拒绝回滚",
                !v.restoreStateIfUnchanged(before4, after4));

        // 锁库后不复活
        Vault.StateSnapshot before5 = v.snapshotState();
        Vault.StateSnapshot after5 = v.snapshotState();
        v.lock();
        check("N5 锁库后拒绝回滚",
                !v.restoreStateIfUnchanged(before5, after5));

        // ---- 1.8.2 星B3 三态矩阵 + 失败注入接缝 ----
        check("B3 查询出错阻断", BiometricKeyPolicy.decide(true,
                BiometricKeyPolicy.KEY_ERROR, null, true)
                == BiometricKeyPolicy.BLOCKED);
        check("B3 钥匙不存在清密文", BiometricKeyPolicy.decide(true,
                BiometricKeyPolicy.KEY_ABSENT, null, false)
                == BiometricKeyPolicy.PURGE_BLOB_ONLY);
        check("B3 无托管无钥匙保留", BiometricKeyPolicy.decide(false,
                BiometricKeyPolicy.KEY_ABSENT, null, false)
                == BiometricKeyPolicy.KEEP);
        check("B3 绑认证保留", BiometricKeyPolicy.decide(true,
                BiometricKeyPolicy.KEY_EXISTS, Boolean.TRUE, false)
                == BiometricKeyPolicy.KEEP);
        check("B3 不绑认证作废", BiometricKeyPolicy.decide(true,
                BiometricKeyPolicy.KEY_EXISTS, Boolean.FALSE, true)
                == BiometricKeyPolicy.PURGE_KEY_AND_BLOB);
        final boolean[] touched = {false};
        BiometricKeyPolicy.PurgeOps okOps = new BiometricKeyPolicy.PurgeOps() {
            public boolean clearBlob() { touched[0] = true; return true; }
            public boolean deleteKey() { return true; }
        };
        check("B3 KEEP 不动托管", BiometricKeyPolicy.executePurge(
                BiometricKeyPolicy.KEEP, okOps)
                == BiometricKeyPolicy.OUTCOME_KEEP && !touched[0]);
        check("B3 BLOCKED 不动托管", BiometricKeyPolicy.executePurge(
                BiometricKeyPolicy.BLOCKED, okOps)
                == BiometricKeyPolicy.OUTCOME_BLOCKED && !touched[0]);
        BiometricKeyPolicy.PurgeOps clearFail = new BiometricKeyPolicy.PurgeOps() {
            public boolean clearBlob() { return false; }
            public boolean deleteKey() { touched[0] = true; return true; }
        };
        check("B3 清密文失败阻断且不删钥匙",
                BiometricKeyPolicy.executePurge(
                        BiometricKeyPolicy.PURGE_KEY_AND_BLOB, clearFail)
                        == BiometricKeyPolicy.OUTCOME_BLOCKED && !touched[0]);
        BiometricKeyPolicy.PurgeOps clearThrow = new BiometricKeyPolicy.PurgeOps() {
            public boolean clearBlob() { throw new RuntimeException("x"); }
            public boolean deleteKey() { return true; }
        };
        check("B3 清密文抛异常阻断", BiometricKeyPolicy.executePurge(
                BiometricKeyPolicy.PURGE_BLOB_ONLY, clearThrow)
                == BiometricKeyPolicy.OUTCOME_BLOCKED);
        BiometricKeyPolicy.PurgeOps deleteFail = new BiometricKeyPolicy.PurgeOps() {
            public boolean clearBlob() { return true; }
            public boolean deleteKey() { return false; }
        };
        // 1.8.4 星B3 乙案（不误清）：BLOCKED 后不作废托管，
        // 清密文/删钥匙一步都不走（UnlockActivity 已删
        // BLOCKED 后 disable() 调用，只 Toast 提示）；暂时
        // 故障下次解锁重试判定，真降级仍走 PURGED 清理。
        final boolean[] yiTouched = {false, false};
        BiometricKeyPolicy.PurgeOps yiOps = new BiometricKeyPolicy.PurgeOps() {
            public boolean clearBlob() { yiTouched[0] = true; return true; }
            public boolean deleteKey() { yiTouched[1] = true; return true; }
        };
        check("B3乙案 BLOCKED 不清密文不删钥匙",
                BiometricKeyPolicy.executePurge(
                        BiometricKeyPolicy.BLOCKED, yiOps)
                        == BiometricKeyPolicy.OUTCOME_BLOCKED
                        && !yiTouched[0] && !yiTouched[1]);
        check("B3乙案 真降级仍作废清理",
                BiometricKeyPolicy.executePurge(
                        BiometricKeyPolicy.PURGE_KEY_AND_BLOB, yiOps)
                        == BiometricKeyPolicy.OUTCOME_PURGED
                        && yiTouched[0] && yiTouched[1]);
        check("B3 密文已清删钥匙失败按已作废",
                BiometricKeyPolicy.executePurge(
                        BiometricKeyPolicy.PURGE_KEY_AND_BLOB, deleteFail)
                        == BiometricKeyPolicy.OUTCOME_PURGED);

        // ---- 1.8.2 星T6 Prefs 纯函数（下沉 LockPolicy）----
        check("T6 连错4次不限流", LockPolicy.unlockWaitSeconds(4, 0) == 0);
        check("T6 连错5次等2秒", LockPolicy.unlockWaitSeconds(5, 0) == 2);
        check("T6 等待递减", LockPolicy.unlockWaitSeconds(7, 5) == 3);
        check("T6 等待上限60", LockPolicy.unlockWaitSeconds(20, 0) == 60);
        check("T6 老档位0=从不", LockPolicy.reauthModeFromLegacySeconds(0) == 5);
        check("T6 老档位30", LockPolicy.reauthModeFromLegacySeconds(30) == 1);
        check("T6 老档位120=5分钟", LockPolicy.reauthModeFromLegacySeconds(120) == 3);

        // ---- 1.8.8 BUG-4 备份主动提醒判定 ----
        long day = 86400000L;
        long now = t0 + 100L * day;
        check("备份提醒 31天未导出到期",
                LockPolicy.backupReminderDue(now - 31 * day, 3, 0, now));
        check("备份提醒 恰30天不到期",
                !LockPolicy.backupReminderDue(now - 30 * day, 3, 0, now));
        check("备份提醒 从没导出且有条目到期",
                LockPolicy.backupReminderDue(0, 1, 0, now));
        check("备份提醒 空库不提醒",
                !LockPolicy.backupReminderDue(0, 0, 0, now));
        check("备份提醒 7天内已提醒过节流",
                !LockPolicy.backupReminderDue(now - 60 * day, 3,
                        now - 6 * day, now));
        check("备份提醒 满7天可再提醒",
                LockPolicy.backupReminderDue(now - 60 * day, 3,
                        now - 7 * day, now));
        check("备份提醒 近期导出过不提醒",
                !LockPolicy.backupReminderDue(now - day, 3, 0, now));

        // ---- 1.8.9 SAF 文件选择器一次性宽限（纯判定）----
        // 一次性消费/清离开时刻在 App 层（Activity 生命周期
        // 跑不了 JVM），这里测时限判定边界；消费后作废靠
        // App.consumeSafGrace 先清授予再判定的代码路径。
        check("SAF宽限 授予即刻有效",
                LockPolicy.safGraceValid(t0, t0));
        check("SAF宽限 4分59秒内有效（每次离开档也放行）",
                LockPolicy.safGraceValid(t0, t0 + 299_000)
                        && LockPolicy.isBackgroundDue(0, t0, t0 + 299_000));
        check("SAF宽限 恰5分钟有效",
                LockPolicy.safGraceValid(t0, t0 + LockPolicy.SAF_GRACE_MS));
        check("SAF宽限 超5分钟失效照常锁",
                !LockPolicy.safGraceValid(t0,
                        t0 + LockPolicy.SAF_GRACE_MS + 1));
        check("SAF宽限 没授予无效",
                !LockPolicy.safGraceValid(0, t0));
        check("SAF宽限 时钟回拨无效",
                !LockPolicy.safGraceValid(t0, t0 - 1));

        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }
}
