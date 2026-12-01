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

    public interface Callback {
        /** 验证通过，cipher 已可用 */
        void onSuccess(javax.crypto.Cipher cipher);
        /** 用户取消或识别失败太多次 */
        void onFailed(String reason);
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
            cb.onFailed("系统版本不支持指纹");
            return;
        }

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
                            if (unlocked == null) {
                                cb.onFailed("认证过了但拿不到密钥");
                            } else {
                                cb.onSuccess(unlocked);
                            }
                        }

                        @Override
                        public void onAuthenticationError(int code, CharSequence msg) {
                            cb.onFailed(msg == null ? "验证未通过" : msg.toString());
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // 单次识别失败，系统会让用户重试，这里不打断
                        }
                    });
        } catch (Exception e) {
            cb.onFailed(BiometricVault.describe(e));
        }
    }
}
