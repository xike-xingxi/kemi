package com.kemi.vault.crypto;

/**
 * 生物识别托管密钥的处置判定（纯函数，可单测；Keystore 操作在
 * BiometricVault 里按这里的结论执行）。
 *
 * 背景（星语 B3）：老版本有一级建钥兜底会建「不绑任何认证」的
 * 密钥，托管主密码密文存着、密钥却谁都能用——指纹解锁只有壳、
 * 没有锁，应用内进程/root 可绕过指纹解出主密码。这种降级密钥
 * 以前只在重新开启指纹时才被发现作废，日常解锁路径直接拿来
 * 解密，存量用户不重开指纹就一直生效。
 *
 * 判定口径（保守版）：
 *   - 查实不绑认证（requiresAuth=false）：一律作废——删密钥、
 *     清托管密文，逼回主密码解锁，重新开启指纹时重建绑认证的。
 *   - 查实绑认证（true）：保留，正常指纹解锁不受影响。
 *   - 查不到（null，个别厂商 KeyInfo 实现不全）：分两种——
 *     本机记过建钥等级（keyLevel，现有代码建的四级全是绑认证
 *     的）说明这把钥匙出自绑认证的建钥路径，查不到只是查询
 *     能力缺失，保留，免得这类机器指纹被反复清掉用不了；
 *     没记过等级的来历不明（1.8.7 B-1 宽容迁移：1.7.4 建的
 *     钥匙本来就没有等级记录，旧口径把健康指纹误清、自动弹
 *     消失）：暂留（KEEP），由 BiometricVault 打「来历未证」
 *     标记，等一次成功解密证明后补记迁移等级。查实不绑认证
 *     （false）仍一律作废，fail-closed 只落在查实上。
 *   - 密钥没了但托管密文还在：密文永远解不开，清掉，免得
 *     解锁页每次自动弹一个注定失败的指纹框。
 */
public final class BiometricKeyPolicy {

    /** 保留现有密钥与托管密文 */
    public static final int KEEP = 0;
    /** 作废：删密钥 + 清托管密文（降级或来历不明） */
    public static final int PURGE_KEY_AND_BLOB = 1;
    /** 只清托管密文（密钥已不存在，密文无用） */
    public static final int PURGE_BLOB_ONLY = 2;
    /**
     * 异常阻断（星B3 fail-closed）：判定/查询过程出错时拒绝
     * 本次指纹、回退主密码，但钥匙和密文都不动——正常指纹
     * 遇暂时故障不误清，降级钥匙遇清理故障也不许再用一次。
     */
    public static final int BLOCKED = 3;

    /** 钥匙查询三态：查实存在 / 查实不存在 / 查询出错（星B3） */
    public static final int KEY_EXISTS = 0;
    public static final int KEY_ABSENT = 1;
    public static final int KEY_ERROR = 2;

    /** 清理执行结果三态 */
    public static final int OUTCOME_KEEP = 0;
    public static final int OUTCOME_PURGED = 1;
    public static final int OUTCOME_BLOCKED = 2;

    private BiometricKeyPolicy() {
    }

    /**
     * @param hasBlob          是否存了托管主密码密文
     * @param keyExists        Keystore 里生物识别密钥是否还在
     * @param requiresAuth     密钥是否绑用户认证；null = 查不到
     * @param hasRecordedLevel 本机是否记过建钥等级（现有建钥路径
     *                         四级全绑认证，记过即来历可信）
     */
    public static int decide(boolean hasBlob, boolean keyExists,
                             Boolean requiresAuth,
                             boolean hasRecordedLevel) {
        return decide(hasBlob, keyExists ? KEY_EXISTS : KEY_ABSENT,
                requiresAuth, hasRecordedLevel);
    }

    /**
     * 三态版判定（星B3）：查询出错（KEY_ERROR）一律 BLOCKED，
     * 不再和「钥匙不存在」混成 null 误清正常托管。
     */
    public static int decide(boolean hasBlob, int keyState,
                             Boolean requiresAuth,
                             boolean hasRecordedLevel) {
        if (keyState == KEY_ERROR) return BLOCKED;
        if (keyState == KEY_ABSENT) {
            return hasBlob ? PURGE_BLOB_ONLY : KEEP;
        }
        if (requiresAuth != null) {
            return requiresAuth ? KEEP : PURGE_KEY_AND_BLOB;
        }
        // B-1：requiresAuth==null（查不到）无论记没记过等级都暂留；
        // 没记过等级的属宽容分支，调用方打 blobUnproven 标记，
        // 成功解密后补记 KEY_LEVEL_MIGRATED（见 BiometricVault）。
        return KEEP;
    }

    /** 清理动作接缝（失败注入单测用，不引 Robolectric） */
    public interface PurgeOps {
        /** 清托管密文+等级记录并同步落盘，成功返回 true */
        boolean clearBlob();
        /** 删钥匙并复查别名已消失，成功返回 true */
        boolean deleteKey();
    }

    /**
     * 执行清理（星B3 九格处置的执行层）：
     *   KEEP/BLOCKED 不动任何东西；
     *   作废先清密文（切断可用性）验成功才删钥匙，
     *   清密文失败/抛异常 -> BLOCKED（钥匙不动、本次拒绝）；
     *   密文已清但删钥匙失败 -> PURGED（孤儿钥匙无密文可解，
     *   调用方记日志留痕，重开指纹时生成覆盖）。
     */
    public static int executePurge(int action, PurgeOps ops) {
        if (action == KEEP) return OUTCOME_KEEP;
        if (action == BLOCKED) return OUTCOME_BLOCKED;
        boolean cleared;
        try {
            cleared = ops.clearBlob();
        } catch (Exception e) {
            return OUTCOME_BLOCKED;
        }
        if (!cleared) return OUTCOME_BLOCKED;
        if (action == PURGE_KEY_AND_BLOB) {
            try {
                ops.deleteKey();
            } catch (Exception ignored) {
                // 密文已清，孤儿钥匙无密文可解，按已作废处理
            }
        }
        return OUTCOME_PURGED;
    }
}
