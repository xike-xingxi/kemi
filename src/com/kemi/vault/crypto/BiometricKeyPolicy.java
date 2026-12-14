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
 *     没记过等级的来历不明（可能是降级兜底年代留下的），
 *     按不可信处理，作废重建。fail-closed 只落在来历不明上。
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
        if (!keyExists) {
            return hasBlob ? PURGE_BLOB_ONLY : KEEP;
        }
        if (requiresAuth != null) {
            return requiresAuth ? KEEP : PURGE_KEY_AND_BLOB;
        }
        return hasRecordedLevel ? KEEP : PURGE_KEY_AND_BLOB;
    }
}
