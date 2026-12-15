package com.kemi.vault.crypto;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 密码库文件格式。
 *
 * 外层是明文头，内层是整个库的密文。
 * 外层头里只有非敏感信息（版本号、盐、迭代次数），
 * 这样打开库的时候才能拿盐去派生密钥。
 *
 * 文件布局：
 *   magic      9 字节  "KEMIVAULT"
 *   version    4 字节  格式版本（当前 1）
 *   iterations 4 字节  PBKDF2 迭代次数
 *   saltLen    1 字节
 *   salt       saltLen 字节
 *   bodyLen    4 字节
 *   body       bodyLen 字节（AES-GCM 加密后的条目数据）
 *
 * 文件名建议使用 .kemivault 扩展名。
 *
 * 外层头版本恒为 1（布局未变）；内层条目格式在 data/VaultData，
 * 当前 v3，读端兼容 v1/v2。旧版本打开 v3 库能解密但会在内层
 * 版本处明确报错拒绝，不静默丢字段（降级口径见 README）。
 */
public final class VaultFile {

    public static final byte[] MAGIC = "KEMIVAULT".getBytes(StandardCharsets.US_ASCII);
    public static final int VERSION = 1;

    /** 明文的头部信息，解密后才用得到 body */
    public static final class Header {
        public final int version;
        public final int iterations;
        public final byte[] salt;
        public final byte[] body;

        Header(int version, int iterations, byte[] salt, byte[] body) {
            this.version = version;
            this.iterations = iterations;
            this.salt = salt;
            this.body = body;
        }
    }

    private VaultFile() {
    }

    /** 打包成完整的库文件字节流 */
    public static byte[] pack(int iterations, byte[] salt, byte[] body) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.write(MAGIC);
        out.writeInt(VERSION);
        out.writeInt(iterations);
        if (salt.length > 255) throw new IllegalArgumentException("盐过长");
        out.writeByte(salt.length);
        out.write(salt);
        out.writeInt(body.length);
        out.write(body);
        out.flush();
        return bos.toByteArray();
    }

    /** 解析库文件字节流，只拆出头部和密文体，不负责解密 */
    public static Header unpack(byte[] file) throws Exception {
        if (file == null || file.length < MAGIC.length + 13) {
            throw new IllegalArgumentException("文件太短，不像可密的库文件");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(file));

        byte[] magic = new byte[MAGIC.length];
        in.readFully(magic);
        if (!java.util.Arrays.equals(magic, MAGIC)) {
            throw new IllegalArgumentException("不是可密的库文件");
        }

        int version = in.readInt();
        if (version < 1 || version > VERSION) {
            throw new IllegalArgumentException("库文件版本不支持：" + version
                    + "（可能是新版本创建的库，请升级可密后再打开）");
        }

        int iterations = in.readInt();
        if (iterations < Crypto.MIN_ITERATIONS || iterations > Crypto.MAX_ITERATIONS) {
            throw new IllegalArgumentException("迭代次数异常，文件可能被篡改");
        }

        int saltLen = in.readUnsignedByte();
        if (saltLen < 16 || saltLen > 64) {
            throw new IllegalArgumentException("盐长度异常");
        }
        byte[] salt = new byte[saltLen];
        in.readFully(salt);

        int bodyLen = in.readInt();
        // bodyLen 必须与文件剩余字节严格一致：尾部多余/截断都算坏文件（P13/T10）
        if (bodyLen <= 0 || bodyLen != in.available()) {
            throw new IllegalArgumentException("密文长度异常，文件可能损坏或被改过");
        }
        byte[] body = new byte[bodyLen];
        in.readFully(body);

        return new Header(version, iterations, salt, body);
    }
}
