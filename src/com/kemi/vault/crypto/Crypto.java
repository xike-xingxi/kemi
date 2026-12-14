package com.kemi.vault.crypto;

import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 可密的加密核心。
 *
 * 设计原则：
 * 1. 不自己造密码学，全部用 JDK / Android 自带的标准实现。
 * 2. 主密码 -> PBKDF2-HMAC-SHA256 -> 256 位密钥。
 * 3. 条目内容用 AES-256-GCM 加密，带认证标签，密文被改一个字节就解不开。
 * 4. 每次加密用全新的随机 nonce，绝不复用。
 */
public final class Crypto {

    /** 盐长度（字节） */
    public static final int SALT_LEN = 32;
    /** GCM nonce 长度（字节），96 位是 GCM 的标准推荐值 */
    public static final int NONCE_LEN = 12;
    /** GCM 认证标签位数 */
    public static final int TAG_BITS = 128;

    /**
     * PBKDF2 迭代次数。
     * 600000 是 OWASP 现行对 PBKDF2-HMAC-SHA256 的建议值（S10）。
     * 新库直接用；存量库改主密码时经 max(现存, DEFAULT) 自动升上来。
     * 解锁耗时约翻倍（1 秒量级），换导出文件外泄时的爆破成本翻倍。
     */
    public static final int DEFAULT_ITERATIONS = 600_000;

    /** 迭代次数的合法范围，防止读到被篡改成 1 的库文件 */
    public static final int MIN_ITERATIONS = 100_000;
    public static final int MAX_ITERATIONS = 4_000_000;

    private static final SecureRandom RNG = new SecureRandom();

    private Crypto() {
    }

    /** 生成密码学安全的随机字节 */
    public static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    /**
     * 用一个字节序列做常数时间比较，避免时序侧信道。
     * 主要用在比对校验值和主密码验证上。
     */
    public static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a == null || b == null) return false;
        if (a.length != b.length) return false;
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= a[i] ^ b[i];
        }
        return diff == 0;
    }

    /**
     * 主密码 + 盐 -> 256 位 AES 密钥。
     * 这个函数故意做得慢，慢就是它的安全性所在。
     */
    public static SecretKey deriveKey(char[] password, byte[] salt, int iterations) throws Exception {
        if (salt == null || salt.length < 16) {
            throw new IllegalArgumentException("盐太短");
        }
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("迭代次数超出安全范围");
        }
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] raw = f.generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(raw, "AES");
            } finally {
                wipe(raw);
            }
        } finally {
            spec.clearPassword();
        }
    }

    /**
     * AES-256-GCM 加密。
     * 返回的字节流格式：[12 字节 nonce][密文 + 16 字节认证标签]
     */
    public static byte[] encrypt(SecretKey key, byte[] plaintext) throws Exception {
        byte[] nonce = randomBytes(NONCE_LEN);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        byte[] ct = c.doFinal(plaintext);
        byte[] out = new byte[NONCE_LEN + ct.length];
        System.arraycopy(nonce, 0, out, 0, NONCE_LEN);
        System.arraycopy(ct, 0, out, NONCE_LEN, ct.length);
        return out;
    }

    /**
     * AES-256-GCM 解密。
     * 密码错、密文被改、文件损坏，都会在这里抛 AEADBadTagException。
     * 调用方据此判断"密码不对"，不能区分具体原因——这本身也是设计。
     */
    public static byte[] decrypt(SecretKey key, byte[] blob) throws Exception {
        if (blob == null || blob.length < NONCE_LEN + (TAG_BITS / 8)) {
            throw new IllegalArgumentException("数据长度不足");
        }
        byte[] nonce = new byte[NONCE_LEN];
        System.arraycopy(blob, 0, nonce, 0, NONCE_LEN);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        return c.doFinal(blob, NONCE_LEN, blob.length - NONCE_LEN);
    }

    /** 把缓冲区清零，尽量不让明文密码长期留在内存里 */
    public static void wipe(byte[] b) {
        if (b == null) return;
        for (int i = 0; i < b.length; i++) b[i] = 0;
    }

    /** 把字符数组清零 */
    public static void wipe(char[] c) {
        if (c == null) return;
        for (int i = 0; i < c.length; i++) c[i] = 0;
    }

    /** 字节转十六进制，用于调试和导出 */
    public static String hex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xF, 16));
            sb.append(Character.forDigit(x & 0xF, 16));
        }
        return sb.toString();
    }
}
