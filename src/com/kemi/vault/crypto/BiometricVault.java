package com.kemi.vault.crypto;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 指纹解锁用的「主密码托管」。
 *
 * 核心思路，说清楚免得以后自己搞错：
 *
 * 指纹本身**不携带任何秘密**——它只是个开关。所以不能「用指纹当密码」。
 * 这里做的不是把主密码明文存在手机里，而是：
 *
 *   1. 在 Android Keystore 里生成一个 AES 密钥（名叫 kemi_bio_key）
 *   2. 这个密钥设了 setUserAuthenticationRequired(true)，
 *      意思是**只有通过生物识别验证后才能用它**
 *   3. 用这个密钥把主密码加密，密文存 SharedPreferences
 *
 * 于是攻击者就算把手机 root 了、把 SharedPreferences 拷走，
 * 拿到的也只是一坨密文——因为**密钥本身在 TEE/StrongBox 硬件里，导不出来**，
 * 而用它必须先过指纹。
 *
 * 额外一层保险：如果用户在系统里新增或删除了指纹，
 * Android 会自动作废这个密钥（抛 KeyPermanentlyInvalidatedException），
 * 我们就把存的密文一并清掉，逼回主密码登录。这是防止「别人偷偷录了自己的指纹」。
 */
public final class BiometricVault {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "kemi_bio_key";
    private static final String PREFS = "kemi_bio";
    private static final String PREF_BLOB = "blob";

    /** 最后一次失败的原因，界面拿它显示 */
    private static String lastError = null;

    public static String getLastError() {
        return lastError;
    }

    /**
     * 认证时长参数。
     *
     * **必须是 0，不能是正数** —— 这是 UserNotAuthenticatedException 的根因。
     *
     * 这两种模式语义完全不同：
     *
     *   setUserAuthenticationValidityDurationSeconds(10)  「有效期模式」
     *     → 建钥后 10 秒内密钥保持解锁状态
     *     → init() 会**立刻**检查密钥是否已解锁，没解锁就抛
     *       UserNotAuthenticatedException
     *     → 想用必须先自己弹一个认证把密钥解锁，很别扭
     *
     *   setUserAuthenticationValidityDurationSeconds(0)   「每次认证模式」
     *     → 密钥永远不处于解锁状态
     *     → init() **可以正常执行**（只是配置，不用密钥数据）
     *     → 把 Cipher 交给 BiometricPrompt，认证通过后系统当场解锁它
     *     → 这才是 CryptoObject 流程要的模式
     *
     * 之前设成 10，所以 init() 那一步就炸了。
     */
    private static final int AUTH_VALID_SECONDS = 0;

    private BiometricVault() {}

    /**
     * 这台设备能不能用指纹/生物识别。
     *
     * 判定策略：**只要硬件在就返回 true**，不管有没有录入指纹。
     *
     * 为什么这么宽：canAuthenticate 返回不成功有很多种原因——
     * 没录指纹、指纹被标成 WEAK、厂商 BiometricManager 实现不全……
     * 早先卡得严，结果这台 realme 上开关整行都不显示，宝宝根本没法开。
     *
     * 现在放宽后，没录入指纹的用户点开关时会在系统指纹框那一步被明确告知，
     * 总比「功能直接消失」强。
     */
    public static boolean isSupported(Context ctx) {
        if (Build.VERSION.SDK_INT < 23) return false;
        try {
            // 1. 系统是否声明有这个硬件
            // 指纹优先；没有就看看有没有人脸（同样是生物识别）
            boolean hasHw = ctx.getPackageManager()
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT);
            if (!hasHw) {
                hasHw = ctx.getPackageManager()
                        .hasSystemFeature(android.content.pm.PackageManager.FEATURE_FACE);
            }

            // 2. 再从服务侧面确认一次
            boolean serviceOk = false;
            if (Build.VERSION.SDK_INT >= 29) {
                android.hardware.biometrics.BiometricManager bm =
                        ctx.getSystemService(android.hardware.biometrics.BiometricManager.class);
                if (bm != null) {
                    int strong = bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG);
                    int weak = bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK);
                    android.util.Log.d("KemiBio", "hasHw=" + hasHw
                            + " strong=" + strong + " weak=" + weak);
                    serviceOk = strong == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
                            || weak == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
                }
            } else {
                android.hardware.fingerprint.FingerprintManager fm =
                        (android.hardware.fingerprint.FingerprintManager)
                                ctx.getSystemService(Context.FINGERPRINT_SERVICE);
                serviceOk = fm != null && fm.isHardwareDetected();
            }

            // 硬件声明 或 服务可用，任一成立就放行
            return hasHw || serviceOk;
        } catch (Exception e) {
            android.util.Log.d("KemiBio", "isSupported 异常: " + e);
            return false;
        }
    }

    /**
     * 把底层判定涉及的所有真实值拼成一行字，给设置页显示用。
     * 开关到底该不该出现，靠这个看，不靠猜。
     */
    public static String diagnose(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("SDK=").append(Build.VERSION.SDK_INT);
            sb.append(" 指纹硬件=").append(ctx.getPackageManager()
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT));
            sb.append(" 人脸硬件=").append(ctx.getPackageManager()
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_FACE));

            if (Build.VERSION.SDK_INT >= 29) {
                android.hardware.biometrics.BiometricManager bm =
                        ctx.getSystemService(android.hardware.biometrics.BiometricManager.class);
                if (bm == null) {
                    sb.append(" bm=null");
                } else {
                    sb.append(" strong=").append(bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG));
                    sb.append(" weak=").append(bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK));
                    sb.append(" deviceCred=").append(bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL));
                }
            } else {
                sb.append(" (旧API)");
            }
            sb.append(" prompt可用=").append(Build.VERSION.SDK_INT >= 28);
            sb.append(" 已开启=").append(isEnabled(ctx));
            int lvl = prefs(ctx).getInt(PREF_KEY_LEVEL, 0);
            sb.append(" 建钥等级=").append(lvl == 0 ? "未知" : String.valueOf(lvl));
            SecretKey cur = getKey();
            if (cur != null) {
                Boolean need = keyRequiresAuth(cur);
                sb.append(" 密钥需认证=").append(need == null ? "查不到" : String.valueOf(need));
            }
        } catch (Exception e) {
            sb.append(" 异常:").append(e.getClass().getSimpleName());
        }
        return sb.toString();
    }

    /** 用户是不是开着这个功能（并且确实存了密文） */
    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).contains(PREF_BLOB);
    }

    /** 关掉：清密文 + 删密钥 */
    public static void disable(Context ctx) {
        prefs(ctx).edit().remove(PREF_BLOB).remove(PREF_KEY_LEVEL).apply();
        deleteKey();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * 把主密码加密存起来。
     * @return 成功与否
     */
    /**
     * 准备一个「等待认证」的加密器。
     *
     * 这是关键 —— UserNotAuthenticatedException 的根因就在这。
     *
     * 密钥设了 setUserAuthenticationRequired(true)，意味着
     * **加密和解密都必须在认证通过后才能做**。
     * 之前直接 c.init(ENCRYPT_MODE, key) 就去 doFinal，密钥这时候还没被解锁，
     * 系统直接抛 UserNotAuthenticatedException。
     *
     * 正确做法（Keystore 的标准姿势）：
     *   1. 先 init 出一个 Cipher（这一步不碰密钥数据，允许）
     *   2. 把这个 Cipher 交给 BiometricPrompt，用 Cipher 那个重载去认证
     *   3. 用户过了指纹/密码后，系统用被解锁的密钥把 Cipher 补完
     *   4. 这时候才能 doFinal
     */
    public static Cipher prepareCipher(Context ctx) throws Exception {
        // 先清掉可能残留的旧密钥（仅在没存密文时才会真删）
        dropLegacyKeyIfNeeded(ctx);

        SecretKey key = getOrCreateKey(ctx);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        // init 只是配置，不会真正用密钥做事，所以这里不会抛
        c.init(Cipher.ENCRYPT_MODE, key);
        return c;
    }

    /**
     * 认证通过后，用已解锁的 Cipher 加密主密码并存起来。
     * @param c 必须是 prepareCipher() 返回的那个，且已经过 BiometricPrompt 认证
     */
    public static boolean saveWithCipher(Context ctx, char[] masterPassword, Cipher c) {
        if (masterPassword == null || masterPassword.length == 0 || c == null) return false;
        try {
            byte[] plain = toBytes(masterPassword);
            byte[] ct;
            try {
                ct = c.doFinal(plain);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
            byte[] iv = c.getIV();
            if (iv == null || iv.length != 12) {
                lastError = "IV 长度异常";
                return false;
            }

            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);

            prefs(ctx).edit()
                    .putString(PREF_BLOB, Base64.encodeToString(blob, Base64.NO_WRAP))
                    .apply();
            lastError = null;
            return true;
        } catch (Exception e) {
            lastError = describe(e);
            android.util.Log.e("KemiBio", "saveWithCipher 失败: " + lastError, e);
            return false;
        }
    }

    /**
     * 星语 B3：清理历史降级/来历不明的托管密钥。
     *
     * 以前「不绑认证」的历史密钥只在重新开启指纹
     * （prepareCipher→getOrCreateKey）时才作废，日常解锁的
     * prepareDecryptCipher 直接拿来解密——存量用户不重开指纹，
     * 降级密钥+托管密文一直生效，绕过指纹就能解出主密码。
     * 现在日常路径先过 BiometricKeyPolicy 判定（口径见该类），
     * 该作废的删密钥+清密文，逼回主密码解锁、重开指纹时重建；
     * 查实绑认证的、或记过建钥等级的正常密钥原样保留，
     * 日常指纹解锁不受影响。
     *
     * 调用点：prepareDecryptCipher（用钥匙之前）、主密码/指纹
     * 解锁成功之后（UnlockActivity 兜底清残留）。
     *
     * @return true 表示刚清掉了一份降级/失效托管，界面应提示
     *         用户去设置里重新开启指纹
     */
    public static boolean purgeDegradedIfNeeded(Context ctx) {
        try {
            boolean hasBlob = prefs(ctx).contains(PREF_BLOB);
            SecretKey key = getKey();
            int action = BiometricKeyPolicy.decide(
                    hasBlob, key != null,
                    key == null ? null : keyRequiresAuth(key),
                    prefs(ctx).contains(PREF_KEY_LEVEL));
            if (action == BiometricKeyPolicy.KEEP) return false;
            if (action == BiometricKeyPolicy.PURGE_KEY_AND_BLOB) {
                android.util.Log.w("KemiBio",
                        "发现不绑认证或来历不明的历史密钥，作废清理");
                deleteKey();
            }
            prefs(ctx).edit().remove(PREF_BLOB)
                    .remove(PREF_KEY_LEVEL).apply();
            lastError = "指纹记录已失效，请在设置里重新开启指纹解锁";
            return true;
        } catch (Exception e) {
            // 清理失败不许拖垮解锁本身；下次解锁/用钥匙时再清
            android.util.Log.w("KemiBio", "清理降级密钥异常: "
                    + e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 准备一个「等待认证」的解密器，用法同 prepareCipher。
     * 用钥匙之前先清降级残留（B3）：降级密钥绝不许再解一次。
     */
    public static Cipher prepareDecryptCipher(Context ctx) throws Exception {
        purgeDegradedIfNeeded(ctx);
        String b64 = prefs(ctx).getString(PREF_BLOB, null);
        if (b64 == null) return null;
        byte[] blob = Base64.decode(b64, Base64.NO_WRAP);
        if (blob.length <= 12) return null;

        byte[] iv = Arrays.copyOfRange(blob, 0, 12);
        SecretKey key = getKey();
        if (key == null) return null;

        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return c;
    }

    /**
     * 认证通过后用已解锁的 Cipher 解密，取回主密码。
     */
    public static char[] loadWithCipher(Context ctx, Cipher c) {
        if (c == null) return null;
        try {
            byte[] blob = Base64.decode(
                    prefs(ctx).getString(PREF_BLOB, ""), Base64.NO_WRAP);
            if (blob.length <= 12) return null;
            byte[] ct = Arrays.copyOfRange(blob, 12, blob.length);

            byte[] plain = c.doFinal(ct);
            char[] pw = toChars(plain);
            Arrays.fill(plain, (byte) 0);
            return pw;
        } catch (Exception e) {
            // KeyPermanentlyInvalidatedException 通常被包在
            // GeneralSecurityException 里，不会直接冒出来，
            // 所以要顺着 cause 链找一遍。
            if (isKeyInvalidated(e)) {
                disable(ctx);
                return null;
            }
            lastError = describe(e);
            android.util.Log.e("KemiBio", "loadWithCipher 失败: " + lastError, e);
            return null;
        }
    }

    /**
     * 清掉老版本按「10 秒有效期」模式建的密钥。
     *
     * **只有没存密文的时候才能删**。
     * 一旦存了密文，密钥就是那串密文唯一的钥匙，删了等于把用户的主密码永久丢掉。
     * 所以判断条件必须是「没有 PREF_BLOB」。
     */
    private static void dropLegacyKeyIfNeeded(Context ctx) {
        try {
            if (prefs(ctx).contains(PREF_BLOB)) {
                // 有密文，说明这是正常在用的密钥，绝不能动
                return;
            }
            if (getKey() != null) {
                // 没密文但有密钥 —— 是旧的或上次没走完的残留，删掉重建
                deleteKey();
            }
        } catch (Exception ignored) {
        }
    }

    /** 顺着 cause 链找「密钥已因指纹变更作废」 */
    private static boolean isKeyInvalidated(Throwable e) {
        Throwable t = e;
        int guard = 0;
        while (t != null && guard++ < 12) {
            if (t instanceof KeyPermanentlyInvalidatedException) return true;
            t = t.getCause();
        }
        return false;
    }

    /** 把异常翻成一句能看懂的短话 */
    public static String describe(Throwable e) {
        if (e == null) return "未知错误";
        String cls = e.getClass().getSimpleName();
        String msg = e.getMessage();
        if (msg == null) msg = "";
        if (msg.length() > 120) msg = msg.substring(0, 120);
        return cls + (msg.isEmpty() ? "" : ": " + msg);
    }

    // ---------------- Keystore ----------------

    private static SecretKey getKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            java.security.Key k = ks.getKey(KEY_ALIAS, null);
            return (k instanceof SecretKey) ? (SecretKey) k : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** prefs 里记的建钥等级 key（1~4，diagnose 用） */
    private static final String PREF_KEY_LEVEL = "keyLevel";

    /**
     * 这把已存在的密钥到底要不要用户认证。
     * 老版本有一级兜底会建「不绑任何认证」的密钥且静默永久生效——
     * 用 KeyInfo 查出来，是这种降级密钥就不能留。
     * 查不了（个别厂商实现）返回 null，去留由
     * BiometricKeyPolicy 按建钥等级记录判定，不再无条件保留。
     */
    private static Boolean keyRequiresAuth(SecretKey key) {
        try {
            java.security.spec.KeySpec spec = KeyFactoryHolder.FACTORY
                    .getKeySpec(key, android.security.keystore.KeyInfo.class);
            return ((android.security.keystore.KeyInfo) spec)
                    .isUserAuthenticationRequired();
        } catch (Exception e) {
            return null;
        }
    }

    /** 小持有者，免得每次都写一长串 KeyFactory.getInstance */
    private static final class KeyFactoryHolder {
        static final java.security.KeyFactory FACTORY;
        static {
            java.security.KeyFactory f = null;
            try {
                f = java.security.KeyFactory.getInstance(
                        KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            } catch (Exception ignored) {
            }
            FACTORY = f;
        }
    }

    private static SecretKey getOrCreateKey(Context ctx) throws Exception {
        SecretKey existing = getKey();
        if (existing != null) {
            // 与日常解锁同一套判定（BiometricKeyPolicy）：查实
            // 不绑认证、或查不到且没记过建钥等级（来历不明），
            // 删钥+清密文后重建；继续留着等于指纹解锁只有壳、
            // 没有锁。查不到但记过等级的是现有绑认证路径建的，
            // 保留复用，不反复清。
            int action = BiometricKeyPolicy.decide(
                    prefs(ctx).contains(PREF_BLOB), true,
                    keyRequiresAuth(existing),
                    prefs(ctx).contains(PREF_KEY_LEVEL));
            if (action == BiometricKeyPolicy.PURGE_KEY_AND_BLOB) {
                android.util.Log.w("KemiBio", "发现不绑认证或来历不明的历史密钥，作废重建");
                deleteKey();
                prefs(ctx).edit().remove(PREF_BLOB).remove(PREF_KEY_LEVEL).apply();
            } else {
                return existing;
            }
        }

        // 逐级尝试建钥。厂商的 Keystore 实现差异很大，
        // 一条路走不通不代表这台机器不支持指纹，换个参数组合常常就成了。
        // 每一步都记下结果，全失败时能给出一句话原因。
        // 注意：**不再有「不绑认证」的兜底级**——建不出要认证的密钥，
        // 就明确告诉用户这台机用不了指纹，而不是静默降级。
        StringBuilder tried = new StringBuilder();

        // 1) 现代写法：限时长 + 强生物识别
        try {
            SecretKey k = generate(AUTH_VALID_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG, -1);
            prefs(ctx).edit().putInt(PREF_KEY_LEVEL, 1).apply();
            return k;
        } catch (Exception e) {
            tried.append("\n1:").append(describe(e));
        }

        // 2) 现代写法：允许设备密码兜底
        try {
            SecretKey k = generate(AUTH_VALID_SECONDS,
                    KeyProperties.AUTH_BIOMETRIC_STRONG
                            | KeyProperties.AUTH_DEVICE_CREDENTIAL, -1);
            prefs(ctx).edit().putInt(PREF_KEY_LEVEL, 2).apply();
            return k;
        } catch (Exception e) {
            tried.append("\n2:").append(describe(e));
        }

        // 3) 老写法：setUserAuthenticationValidityDurationSeconds
        try {
            SecretKey k = generateLegacy(AUTH_VALID_SECONDS, -1);
            prefs(ctx).edit().putInt(PREF_KEY_LEVEL, 3).apply();
            return k;
        } catch (Exception e) {
            tried.append("\n3:").append(describe(e));
        }

        // 4) 最宽：每次用都要重新验证（时长 0），老写法
        try {
            SecretKey k = generateLegacy(-1, -1);
            prefs(ctx).edit().putInt(PREF_KEY_LEVEL, 4).apply();
            return k;
        } catch (Exception e) {
            tried.append("\n4:").append(describe(e));
        }

        lastError = tried.toString().trim();
        throw new Exception("所有建钥方式都失败" + lastError);
    }

    /** 现代写法：setUserAuthenticationParameters */
    private static SecretKey generate(int seconds, int authTypes, int unused)
            throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                // 新增/删除指纹时作废密钥，防别人偷录指纹
                .setInvalidatedByBiometricEnrollment(true);

        if (Build.VERSION.SDK_INT >= 30) {
            // 0 表示「每次使用都要单独认证」，CryptoObject 流程要求这个
            b.setUserAuthenticationParameters(0, authTypes);
        } else {
            b.setUserAuthenticationValidityDurationSeconds(0);
        }
        kg.init(b.build());
        return kg.generateKey();
    }

    /** 老写法：setUserAuthenticationValidityDurationSeconds（seconds<0 表示每次都要） */
    private static SecretKey generateLegacy(int seconds, int unused) throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true);

        // 统一用 0：每次使用都要认证
        b.setUserAuthenticationValidityDurationSeconds(0);
        kg.init(b.build());
        return kg.generateKey();
    }

    private static void deleteKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) {
        }
    }

    // ---------------- char[] <-> byte[] ----------------
    // 用 UTF-16 手工转换，不经过 String，
    // 免得明文密码在堆里留下一份 GC 才能回收的副本

    private static byte[] toBytes(char[] pw) {
        byte[] out = new byte[pw.length * 2];
        for (int i = 0; i < pw.length; i++) {
            char c = pw[i];
            out[i * 2] = (byte) (c >> 8);
            out[i * 2 + 1] = (byte) c;
        }
        return out;
    }

    private static char[] toChars(byte[] b) {
        char[] out = new char[b.length / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (char) (((b[i * 2] & 0xFF) << 8) | (b[i * 2 + 1] & 0xFF));
        }
        return out;
    }
}
