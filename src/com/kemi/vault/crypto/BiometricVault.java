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
    /**
     * 这台机「开过生物识别」的标记（1.9.0）：只在用户主动关闭
     * （disable）时清，clearBlob（被旧版本清理 purge）不清——
     * 这样被清和从没开过就能分出来，解锁页提示分流用。
     */
    public static final String PREF_HAD_BIO = "hadBio";

    /**
     * 来历未证标记（1.8.7 B-2）：查不到 KeyInfo（keyRequiresAuth
     * 返回 null）且没记过建钥等级的旧钥匙被宽容暂留时打上，
     * 等一次成功解密证明后补记等级并清掉。诊断弹层可见。
     */
    public static final String PREF_BLOB_UNPROVEN = "blobUnproven";

    /**
     * 迁移补记等级（1.8.7 B-3）：5 不是真实建钥参数（真实四级
     * 为 1~4），只是「旧钥匙经成功解密证明后补记」的标记值。
     */
    public static final int KEY_LEVEL_MIGRATED = 5;

    /** 建钥等级的人话（诊断串用，5 显示「迁移补记」不裸奔） */
    public static String describeKeyLevel(int lvl) {
        if (lvl == KEY_LEVEL_MIGRATED) return "迁移补记";
        if (lvl <= 0) return "未知";
        return String.valueOf(lvl);
    }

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
     * 诊断专用（1.8.7 B-8，入口＝设置页指纹行长按 3 秒）：
     * 把底层判定涉及的真实值拼成多行字。1.8.6 曾当死代码删掉，
     * 本批为钉死「keyRequiresAuth 返回 null 致误清」推断取回，
     * 并补来历未证标记与 lastError。只读不改状态。
     */
    public static String diagnose(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("SDK=").append(Build.VERSION.SDK_INT);
            sb.append("\n指纹硬件=").append(ctx.getPackageManager()
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT));
            sb.append("\n人脸硬件=").append(ctx.getPackageManager()
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_FACE));
            if (Build.VERSION.SDK_INT >= 29) {
                android.hardware.biometrics.BiometricManager bm =
                        ctx.getSystemService(android.hardware.biometrics.BiometricManager.class);
                if (bm == null) {
                    sb.append("\ncanAuthenticate: bm=null");
                } else {
                    sb.append("\ncanAuthenticate(strong)=").append(bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG));
                    sb.append("\ncanAuthenticate(weak)=").append(bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK));
                    sb.append("\ncanAuthenticate(deviceCred)=").append(bm.canAuthenticate(
                            android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL));
                }
            } else {
                sb.append("\ncanAuthenticate: (旧API)");
            }
            sb.append("\nprompt可用=").append(Build.VERSION.SDK_INT >= 28);
            sb.append("\n已开启=").append(isEnabled(ctx));
            int lvl = prefs(ctx).getInt(PREF_KEY_LEVEL, 0);
            sb.append("\n建钥等级=").append(describeKeyLevel(lvl));
            sb.append("\n来历未证=").append(
                    prefs(ctx).getBoolean(PREF_BLOB_UNPROVEN, false));
            KeyLookup look = lookupKey();
            sb.append("\n钥匙状态=").append(look.state == BiometricKeyPolicy.KEY_EXISTS
                    ? "在" : look.state == BiometricKeyPolicy.KEY_ABSENT
                    ? "不在" : "查询出错");
            if (look.key != null) {
                Boolean need = keyRequiresAuth(look.key);
                sb.append("\n密钥需认证=").append(need == null ? "查不到" : String.valueOf(need));
            }
            sb.append("\nlastError=").append(lastError == null ? "无" : lastError);
        } catch (Exception e) {
            sb.append("\n异常:").append(e.getClass().getSimpleName());
        }
        return sb.toString();
    }

    /** 用户是不是开着这个功能（并且确实存了密文） */
    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).contains(PREF_BLOB);
    }

    /** 这台机是否曾经开过生物识别（用户主动关会清掉） */
    public static boolean hadBio(Context ctx) {
        return prefs(ctx).getBoolean(PREF_HAD_BIO, false);
    }

    /**
     * 1.9.1 存量迁移：1.9.0 前已开指纹的用户 hadBio 从未
     * 写过，blob 还在就补写 true——此后 blob 被 purge 时
     * 解锁页引导行能分清「已重置」与「当前关闭」。已被
     * purge 的存量无从追溯，不在此列。幂等，只写一次。
     */
    public static void migrateHadBio(Context ctx) {
        if (isEnabled(ctx) && !hadBio(ctx)) {
            prefs(ctx).edit().putBoolean(PREF_HAD_BIO, true).commit();
        }
    }

    /**
     * 关掉：先清密文 commit 验返回值，再删钥匙复查别名（星B3）。
     * @return true 才算真关掉；false 时界面不许宣称已关闭，
     *         开关按 isEnabled 真实状态回弹。
     */
    public static boolean disable(Context ctx) {
        boolean cleared = clearBlob(ctx);
        if (cleared) {
            prefs(ctx).edit().remove(PREF_HAD_BIO).commit();
        }
        boolean gone = deleteKey();
        if (!cleared || !gone) {
            lastError = "指纹托管没关干净，请在设置里再关一次";
            android.util.Log.w("KemiBio",
                    "disable 未完全成功 cleared=" + cleared + " keyGone=" + gone);
            return false;
        }
        lastError = null;
        return true;
    }

    /** 清密文+等级记录，commit 同步落盘验返回值（星B3，不再 apply） */
    private static boolean clearBlob(Context ctx) {
        try {
            return prefs(ctx).edit()
                    .remove(PREF_BLOB).remove(PREF_KEY_LEVEL)
                    .remove(PREF_BLOB_UNPROVEN).commit();
        } catch (Exception e) {
            android.util.Log.w("KemiBio",
                    "清托管密文异常: " + e.getClass().getSimpleName());
            return false;
        }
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
        if (masterPassword == null || masterPassword.length == 0 || c == null) {
            lastError = "指纹记录没存上，再试一次";
            return false;
        }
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

            // 星B3：blob 与建钥等级同一次 edit commit 验返回值，
            // 不留「以为开好了、重启就没了」的假象；记不上就
            // 清掉内存态并报失败。
            SharedPreferences.Editor ed = prefs(ctx).edit()
                    .putString(PREF_BLOB, Base64.encodeToString(blob, Base64.NO_WRAP))
                    .putBoolean(PREF_HAD_BIO, true);
            int lvl = prefs(ctx).getInt(PREF_KEY_LEVEL, 0);
            if (lvl > 0) ed.putInt(PREF_KEY_LEVEL, lvl);
            if (!ed.commit()) {
                clearBlob(ctx);
                lastError = "指纹记录没存上，再试一次";
                return false;
            }
            lastError = null;
            return true;
        } catch (Exception e) {
            lastError = describe(e);
            android.util.Log.e("KemiBio", "saveWithCipher 失败: " + lastError, e);
            return false;
        }
    }

    /**
     * 星B3 fail-closed：日常路径先过三态判定再决定能不能用钥匙。
     *
     *   OUTCOME_KEEP    查实可信，照常指纹；
     *   OUTCOME_PURGED  降级/来历不明/钥匙没了，已作废清理，
     *                   本次无指纹可用，提示重开；
     *   OUTCOME_BLOCKED 判定/清理异常——拒绝本次指纹回退
     *                   主密码，钥匙密文都不动，下次重试自愈。
     *                   正常指纹不误清，降级钥匙也不再被用一次
     *                   （旧版清理异常被吞后照常解密，是残留本体）。
     */
    public static int checkDegraded(Context ctx) {
        try {
            boolean hasBlob = prefs(ctx).contains(PREF_BLOB);
            KeyLookup look = lookupKey();
            Boolean requiresAuth = look.key == null ? null
                    : keyRequiresAuth(look.key);
            boolean hasLevel = prefs(ctx).contains(PREF_KEY_LEVEL);
            int action = BiometricKeyPolicy.decide(
                    hasBlob, look.state, requiresAuth, hasLevel);
            // B-2：宽容分支（查不到认证属性+没记过等级）暂留的
            // 旧钥匙打来历未证标记，等成功解密补记后清掉
            if (action == BiometricKeyPolicy.KEEP && hasBlob
                    && look.key != null && requiresAuth == null && !hasLevel
                    && !prefs(ctx).getBoolean(PREF_BLOB_UNPROVEN, false)) {
                prefs(ctx).edit().putBoolean(PREF_BLOB_UNPROVEN, true).apply();
                android.util.Log.d("KemiBio",
                        "旧钥匙来历未证暂留（查不到KeyInfo且无建钥等级），等成功解密补记");
            }
            if (action == BiometricKeyPolicy.BLOCKED) {
                lastError = "指纹记录暂时查不了，先用主密码解锁";
                android.util.Log.w("KemiBio", "钥匙查询出错，本次拒绝指纹");
                return BiometricKeyPolicy.OUTCOME_BLOCKED;
            }
            if (action == BiometricKeyPolicy.KEEP) {
                lastError = null; // KEEP 清旧错误，免得界面读到陈旧原因
                return BiometricKeyPolicy.OUTCOME_KEEP;
            }
            android.util.Log.w("KemiBio",
                    "发现不绑认证/来历不明/失效的托管，作废清理 action=" + action);
            final boolean[] keyGone = {true};
            int outcome = BiometricKeyPolicy.executePurge(action,
                    new BiometricKeyPolicy.PurgeOps() {
                        @Override public boolean clearBlob() {
                            return BiometricVault.clearBlob(ctx);
                        }
                        @Override public boolean deleteKey() {
                            keyGone[0] = BiometricVault.deleteKey();
                            return keyGone[0];
                        }
                    });
            if (outcome == BiometricKeyPolicy.OUTCOME_PURGED) {
                if (!keyGone[0]) {
                    android.util.Log.w("KemiBio",
                            "密文已清但钥匙没删掉（孤儿钥匙无密文可解，重开时覆盖）");
                }
                lastError = "指纹记录已失效，请在设置里重新开启指纹解锁";
            } else {
                lastError = "指纹记录异常，先用主密码解锁，再到设置里关掉重开";
                android.util.Log.w("KemiBio", "清理未完成，本次拒绝指纹");
            }
            return outcome;
        } catch (Exception e) {
            // 判定过程任何异常都阻断本次指纹，不放行、不作废
            lastError = "指纹记录暂时查不了，先用主密码解锁";
            android.util.Log.w("KemiBio", "清理降级密钥异常: "
                    + e.getClass().getSimpleName());
            return BiometricKeyPolicy.OUTCOME_BLOCKED;
        }
    }

    /** 旧签名兼容：true 表示刚清掉一份降级/失效托管 */
    public static boolean purgeDegradedIfNeeded(Context ctx) {
        return checkDegraded(ctx) == BiometricKeyPolicy.OUTCOME_PURGED;
    }

    /**
     * 准备一个「等待认证」的解密器，用法同 prepareCipher。
     * 用钥匙之前先清降级残留（B3）：降级密钥绝不许再解一次。
     */
    public static Cipher prepareDecryptCipher(Context ctx) throws Exception {
        // 星B3：非 KEEP 一律不给 Cipher（PURGED 已清、BLOCKED
        // 异常阻断），界面走现有「请输入主密码」分支
        if (checkDegraded(ctx) != BiometricKeyPolicy.OUTCOME_KEEP) {
            return null;
        }
        String b64 = prefs(ctx).getString(PREF_BLOB, null);
        if (b64 == null) {
            lastError = "指纹记录不见了，请在设置里重新开启指纹解锁";
            return null;
        }
        byte[] blob = Base64.decode(b64, Base64.NO_WRAP);
        if (blob.length <= 12) {
            lastError = "指纹记录已损坏，请在设置里关掉指纹重新开启";
            return null;
        }

        byte[] iv = Arrays.copyOfRange(blob, 0, 12);
        KeyLookup look = lookupKey();
        if (look.key == null) {
            lastError = look.state == BiometricKeyPolicy.KEY_ERROR
                    ? "指纹记录暂时查不了，先用主密码解锁"
                    : "指纹记录已失效，请在设置里重新开启指纹解锁";
            return null;
        }
        SecretKey key = look.key;

        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return c;
    }

    /**
     * 认证通过后用已解锁的 Cipher 解密，取回主密码。
     */
    public static char[] loadWithCipher(Context ctx, Cipher c) {
        if (c == null) {
            lastError = "指纹记录失效了，请在设置里重新开启指纹解锁";
            return null;
        }
        // 星B3：doFinal 前再过一遍三态判定，堵 prepare 与
        // load 之间状态变化/清理失败放行
        if (checkDegraded(ctx) != BiometricKeyPolicy.OUTCOME_KEEP) {
            return null;
        }
        try {
            byte[] blob = Base64.decode(
                    prefs(ctx).getString(PREF_BLOB, ""), Base64.NO_WRAP);
            if (blob.length <= 12) {
                lastError = "指纹记录已损坏，请在设置里关掉指纹重新开启";
                return null;
            }
            byte[] ct = Arrays.copyOfRange(blob, 12, blob.length);

            byte[] plain = c.doFinal(ct);
            // B-5 可选硬化：补记前再查一次认证属性，查实不绑
            // 认证（false）立刻作废、回主密码（fail-closed 只
            // 落在查得到且确实不绑认证上；查不到不拦）
            if (!prefs(ctx).contains(PREF_KEY_LEVEL)) {
                KeyLookup look = lookupKey();
                Boolean need = look.key == null ? null
                        : keyRequiresAuth(look.key);
                if (need != null && !need) {
                    Arrays.fill(plain, (byte) 0);
                    disable(ctx);
                    lastError = "指纹记录已失效，请用主密码解锁后在设置里重新开启指纹解锁";
                    android.util.Log.w("KemiBio",
                            "补记前复查发现钥匙不绑认证，已作废回主密码");
                    return null;
                }
                // B-3：doFinal 成功之后才补记迁移等级并清未证
                // 标记；失败路径（catch）绝不补记
                prefs(ctx).edit()
                        .putInt(PREF_KEY_LEVEL, KEY_LEVEL_MIGRATED)
                        .remove(PREF_BLOB_UNPROVEN).apply();
                android.util.Log.d("KemiBio",
                        "旧钥匙解密成功，已补记建钥等级=迁移补记");
            }
            char[] pw = toChars(plain);
            Arrays.fill(plain, (byte) 0);
            lastError = null;
            return pw;
        } catch (Exception e) {
            // KeyPermanentlyInvalidatedException 通常被包在
            // GeneralSecurityException 里，不会直接冒出来，
            // 所以要顺着 cause 链找一遍。
            if (isKeyInvalidated(e)) {
                // disable 成功会清 lastError，这里在它之后
                // 显式写明失效原因，界面才有准确文案
                disable(ctx);
                lastError = "指纹记录已失效（系统指纹有变化），请在设置里重新开启指纹解锁";
                return null;
            }
            lastError = describe(e);
            android.util.Log.e("KemiBio", "loadWithCipher 失败: " + lastError, e);
            return null;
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

    /** 钥匙查询结果三态（星B3）：出错与不存在严格区分 */
    private static final class KeyLookup {
        final int state;
        final SecretKey key;
        KeyLookup(int state, SecretKey key) {
            this.state = state;
            this.key = key;
        }
    }

    private static KeyLookup lookupKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            if (!ks.containsAlias(KEY_ALIAS)) {
                return new KeyLookup(BiometricKeyPolicy.KEY_ABSENT, null);
            }
            java.security.Key k = ks.getKey(KEY_ALIAS, null);
            if (k instanceof SecretKey) {
                return new KeyLookup(BiometricKeyPolicy.KEY_EXISTS, (SecretKey) k);
            }
            android.util.Log.w("KemiBio", "别名在但取不到 SecretKey，按查询出错处理");
            return new KeyLookup(BiometricKeyPolicy.KEY_ERROR, null);
        } catch (Exception e) {
            android.util.Log.w("KemiBio",
                    "钥匙查询异常: " + e.getClass().getSimpleName());
            return new KeyLookup(BiometricKeyPolicy.KEY_ERROR, null);
        }
    }

    /** prefs 里记的建钥等级 key（1~4，三态判定来历用） */
    private static final String PREF_KEY_LEVEL = "keyLevel";

    /**
     * 这把已存在的密钥到底要不要用户认证。
     * 老版本有一级兜底会建「不绑任何认证」的密钥且静默永久生效——
     * 用 KeyInfo 查出来，是这种降级密钥就不能留。
     * 查不了（个别厂商实现）返回 null，去留由
     * BiometricKeyPolicy 按建钥等级记录判定，不再无条件保留。
     */
    private static Boolean keyRequiresAuth(SecretKey key) {
        if (KeyFactoryHolder.FACTORY == null) {
            // 工厂整体坏掉与单机 KeyInfo 不全分开记日志（星B3 第6格）
            android.util.Log.w("KemiBio", "KeyFactory 不可用，查不了密钥认证属性");
            return null;
        }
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
        KeyLookup look = lookupKey();
        if (look.state == BiometricKeyPolicy.KEY_ERROR) {
            // 星B3：状态不明不许复用旧钥匙加密新 blob，拒绝开启
            lastError = "指纹记录暂时查不了，先用主密码解锁";
            throw new Exception(lastError);
        }
        if (look.key != null) {
            // 与日常解锁同一套三态判定：查实不绑认证、或查不到
            // 且没记过建钥等级（来历不明），清密文+删钥后重建；
            // 查不到但记过等级的是现有绑认证路径建的，保留复用。
            Boolean requiresAuth = keyRequiresAuth(look.key);
            boolean hasLevel = prefs(ctx).contains(PREF_KEY_LEVEL);
            int action = BiometricKeyPolicy.decide(
                    prefs(ctx).contains(PREF_BLOB), look.state,
                    requiresAuth, hasLevel);
            if (action == BiometricKeyPolicy.KEEP) {
                // B-4：接受复用来历未证旧钥匙写新密文（别误清
                // 健康指纹），日志留痕，等下次解密补记等级
                if (requiresAuth == null && !hasLevel) {
                    android.util.Log.d("KemiBio",
                            "复用来历未证的旧钥匙，等下次解密补记等级");
                    prefs(ctx).edit()
                            .putBoolean(PREF_BLOB_UNPROVEN, true).apply();
                }
                lastError = null;
                return look.key;
            }
            if (action == BiometricKeyPolicy.BLOCKED) {
                lastError = "指纹记录暂时查不了，先用主密码解锁";
                throw new Exception(lastError);
            }
            android.util.Log.w("KemiBio", "发现不绑认证或来历不明的历史密钥，作废重建");
            int outcome = BiometricKeyPolicy.executePurge(action,
                    new BiometricKeyPolicy.PurgeOps() {
                        @Override public boolean clearBlob() {
                            return BiometricVault.clearBlob(ctx);
                        }
                        @Override public boolean deleteKey() {
                            return BiometricVault.deleteKey();
                        }
                    });
            if (outcome != BiometricKeyPolicy.OUTCOME_PURGED) {
                lastError = "旧指纹记录清不掉，先在设置里关掉指纹再重开";
                throw new Exception(lastError);
            }
            // 删钥失败时下面生成同别名覆盖，孤儿钥匙无密文可解
        }

        // 逐级尝试建钥。厂商的 Keystore 实现差异很大，
        // 一条路走不通不代表这台机器不支持指纹，换个参数组合常常就成了。
        // 每一步都记下结果，全失败时能给出一句话原因。
        // 注意：**不再有「不绑认证」的兜底级**——建不出要认证的密钥，
        // 就明确告诉用户这台机用不了指纹，而不是静默降级。
        // 星B3：每级建完立刻复查绑认证 + 等级 commit 验返回值，
        // 任一不过删新钥匙换下一级，防厂商静默降级/等级丢失误清。
        StringBuilder tried = new StringBuilder();
        int[] levels = {1, 2, 3, 4};
        for (int level : levels) {
            try {
                SecretKey k;
                if (level == 1) {
                    k = generate(AUTH_VALID_SECONDS,
                            KeyProperties.AUTH_BIOMETRIC_STRONG, -1);
                } else if (level == 2) {
                    k = generate(AUTH_VALID_SECONDS,
                            KeyProperties.AUTH_BIOMETRIC_STRONG
                                    | KeyProperties.AUTH_DEVICE_CREDENTIAL, -1);
                } else if (level == 3) {
                    k = generateLegacy(AUTH_VALID_SECONDS, -1);
                } else {
                    k = generateLegacy(-1, -1);
                }
                Boolean need = keyRequiresAuth(k);
                if (need != null && !need) {
                    deleteKey();
                    throw new Exception("建出的钥匙不绑认证，已作废");
                }
                if (!prefs(ctx).edit().putInt(PREF_KEY_LEVEL, level)
                        .remove(PREF_BLOB_UNPROVEN).commit()) {
                    deleteKey();
                    throw new Exception("建钥等级没记上，已作废新钥匙");
                }
                lastError = null;
                return k;
            } catch (Exception e) {
                tried.append("\n").append(level).append(":").append(describe(e));
            }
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

    /** 删钥匙并复查别名已消失（星B3），成功/本来就没有返回 true */
    private static boolean deleteKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
            return !ks.containsAlias(KEY_ALIAS);
        } catch (Exception e) {
            android.util.Log.w("KemiBio",
                    "删钥匙异常: " + e.getClass().getSimpleName());
            return false;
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
