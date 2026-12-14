package com.kemi.vault.crypto;

import android.app.Activity;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/**
 * 弹出系统指纹验证框。
 *
 * 关键点：**必须用带 Cipher 的那个 authenticate 重载**。
 *
 * 因为 Keystore 里那把密钥设了 setUserAuthenticationRequired(true)，
 * 系统要做的不是「验证一下用户」，而是「用验证结果去解锁密钥，再把 Cipher 补完」。
 * 只有传 Cipher 进去，认证成功后系统才会把解锁好的 Cipher 交回来。
 *
 * 之前用的是不带 Cipher 的重载 —— 认证能过，但密钥没被解锁，
 * 紧接着 doFinal 就抛 UserNotAuthenticatedException。
 */
public final class BiometricPromptHelper {

    /** 已有一个系统框在显示，本次调用被守卫挡下（非系统错误码） */
    public static final int ERR_ALREADY_SHOWING = -100;
    /** 本地失败（系统太旧/拿不到密钥/异常），非系统错误码 */
    public static final int ERR_LOCAL = -101;

    public interface Callback {
        /** 验证通过，cipher 已可用 */
        void onSuccess(javax.crypto.Cipher cipher);
        /** 用户取消或识别失败太多次 */
        void onFailed(String reason);
        /**
         * 带系统错误码的失败（BiometricPrompt.BIOMETRIC_ERROR_*）。
         * 默认转旧签名；需要区分取消/锁定/未录入的调用方
         * 覆写这个，文案走 describeError。
         */
        default void onFailed(int code, String reason) {
            onFailed(reason);
        }
    }

    /** 系统框是否正在显示（防重复弹框互相打架） */
    private static volatile boolean promptInFlight = false;

    public static boolean isPromptInFlight() {
        return promptInFlight;
    }

    /** 取消类错误（用户主动取消/点负按钮）：界面应静默 */
    public static boolean isCancelCode(int code) {
        return code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                || code == 13; // 负按钮（framework 无此常量，值同 androidx ERROR_NEGATIVE_BUTTON）
    }

    /** 错误码→准确文案；取消类返回空串（静默），其余给可行动提示 */
    public static String describeError(int code, String systemMsg) {
        switch (code) {
            case BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED:
            case BiometricPrompt.BIOMETRIC_ERROR_CANCELED:
            case 13: // 负按钮，同上
                return "";
            case BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT:
                return "试太多次被暂时锁定，等一会儿再试，或者输主密码解锁";
            case BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT:
                return "指纹已被系统锁定，先输主密码解锁，再到系统设置里重新录入指纹";
            case BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS:
                return "这台手机还没录入指纹/人脸，先在系统设置里录入，或者输主密码解锁";
            case BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL:
                return "这台手机没设锁屏密码，生物识别用不了，先输主密码解锁";
            case BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT:
                return "这台手机没有指纹/人脸硬件，输主密码解锁";
            case BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE:
                return "指纹/人脸暂时不可用，过会儿再试，或者输主密码解锁";
            case BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT:
                return "验证超时了，再试一次，或者输主密码解锁";
            case ERR_ALREADY_SHOWING:
                return "";
            default:
                return systemMsg != null && !systemMsg.isEmpty()
                        ? systemMsg : "验证未通过，再试一次，或者输主密码解锁";
        }
    }

    private BiometricPromptHelper() {}

    public static boolean isAvailable() {
        return Build.VERSION.SDK_INT >= 28;
    }

    /**
     * 弹出验证框，认证通过后回传可用的 Cipher。
     */
    public static void show(Activity activity, String title, String subtitle,
                            javax.crypto.Cipher cipher, final Callback cb) {
        if (activity == null || cb == null) return;
        if (!isAvailable()) {
            cb.onFailed(ERR_LOCAL, "系统版本不支持指纹");
            return;
        }
        if (promptInFlight) {
            cb.onFailed(ERR_ALREADY_SHOWING, "");
            return;
        }
        promptInFlight = true;

        try {
            BiometricPrompt.Builder b = new BiometricPrompt.Builder(activity)
                    .setTitle(title);

            if (subtitle != null && !subtitle.isEmpty()) {
                b.setSubtitle(subtitle);
            }

            // 认证方式要和建钥时一致，否则密钥解不开。
            // BiometricVault 优先用 AUTH_BIOMETRIC_STRONG，失败会退到设备密码。
            // 所以这里两个都允许 —— 用户按指纹或输 PIN 都能过。
            // 这里必须和建钥时允许的认证方式完全对齐，否则密钥解不开。
            // BiometricVault 建钥用的是 BIOMETRIC_STRONG | DEVICE_CREDENTIAL，
            // 所以这里也两个都允许 —— 用户按指纹或输 PIN 都能过。
            //
            // 注意：一旦 allowedAuthenticators 里含 DEVICE_CREDENTIAL，
            // 就**不能再设负按钮**，否则系统抛
            // IllegalArgumentException: Negative text must be set and non-empty
            // （上一版就是漏了这个对应关系）。
            if (Build.VERSION.SDK_INT >= 30) {
                b.setAllowedAuthenticators(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
                        | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            } else {
                // API 28-29 没有 setAllowedAuthenticators，用这个开关
                b.setDeviceCredentialAllowed(true);
            }

            BiometricPrompt prompt = b.build();

            // 关键：必须走 CryptoObject 这个重载，才拿得到被解锁的 Cipher
            prompt.authenticate(
                    new BiometricPrompt.CryptoObject(cipher),
                    new CancellationSignal(),
                    activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(
                                BiometricPrompt.AuthenticationResult result) {
                            // 从这个 result 里拿被解锁的 Cipher，这才是能用的那个
                            javax.crypto.Cipher unlocked = null;
                            try {
                                unlocked = result.getCryptoObject() == null
                                        ? null
                                        : result.getCryptoObject().getCipher();
                            } catch (Exception ignored) {
                            }
                            promptInFlight = false;
                            if (unlocked == null) {
                                cb.onFailed(ERR_LOCAL, "认证过了但拿不到密钥");
                            } else {
                                cb.onSuccess(unlocked);
                            }
                        }

                        @Override
                        public void onAuthenticationError(int code, CharSequence msg) {
                            promptInFlight = false;
                            cb.onFailed(code,
                                    msg == null ? "验证未通过" : msg.toString());
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // 单次识别失败，系统会让用户重试，这里不打断
                        }
                    });
        } catch (Exception e) {
            promptInFlight = false;
            cb.onFailed(ERR_LOCAL, BiometricVault.describe(e));
        }
    }
}
