package com.travelagent.travelplanner.common.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 配置与负载加解密工具。
 *
 * <p>算法：AES-256-GCM。密钥不直接使用主密钥，而是用 PBKDF2-HMAC-SHA256 从
 * {@code 主密钥 + label} 派生，不同用途（配置文件、数据库字段、传输载荷）使用不同 label，
 * 避免同一把密钥到处复用。</p>
 *
 * <p>密文格式：{@code ENC(base64(iv || ciphertext || tag))}，IV 每次随机 12 字节，
 * tag 128 位。{@link #decryptValue} 对不带 {@code ENC(...)} 外壳的明文原样返回，
 * 方便历史明文配置平滑过渡。</p>
 */
public final class ConfigCipher {

    /** 加密配置项的外壳前缀。 */
    public static final String ENC_PREFIX = "ENC(";

    /** 加密配置项的外壳后缀。 */
    public static final String ENC_SUFFIX = ")";

    /** 配置主密钥的最小长度（按字符计）。 */
    public static final int MIN_MASTER_KEY_LENGTH = 32;

    private static final int PBKDF2_ITERATIONS = 65_536;
    private static final int KEY_BITS = 256;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final String PBKDF2 = "PBKDF2WithHmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();

    private ConfigCipher() {
    }

    /**
     * 判断一个配置值是否带 {@code ENC(...)} 外壳。
     *
     * @param value 配置值
     * @return true 表示需要解密
     */
    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(ENC_PREFIX) && value.endsWith(ENC_SUFFIX)
                && value.length() > ENC_PREFIX.length() + ENC_SUFFIX.length();
    }

    /**
     * 去掉 {@code ENC(...)} 外壳，取出 Base64 密文。
     *
     * @param token 带外壳的密文
     * @return Base64 密文
     */
    public static String unwrap(String token) {
        if (!isEncrypted(token)) {
            throw new IllegalArgumentException("不是合法的 ENC(...) 密文");
        }
        return token.substring(ENC_PREFIX.length(), token.length() - ENC_SUFFIX.length());
    }

    /**
     * 给 Base64 密文套上 {@code ENC(...)} 外壳。
     *
     * @param base64 密文
     * @return 带外壳的配置密文
     */
    public static String wrap(String base64) {
        return ENC_PREFIX + base64 + ENC_SUFFIX;
    }

    /**
     * 从主密钥和用途 label 派生 256 位对称密钥。
     *
     * @param masterKey 主密钥
     * @param label 用途标签，例如 config-v1
     * @return 32 字节密钥
     */
    public static byte[] deriveKey(String masterKey, String label) {
        if (masterKey == null || masterKey.length() < MIN_MASTER_KEY_LENGTH) {
            throw new IllegalStateException(
                    "app.config.master-key 未配置或长度不足 " + MIN_MASTER_KEY_LENGTH + " 个字符");
        }
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("label 不能为空");
        }
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    masterKey.toCharArray(),
                    ("travel-planner:" + label).getBytes(StandardCharsets.UTF_8),
                    PBKDF2_ITERATIONS,
                    KEY_BITS);
            SecretKeyFactory factory = SecretKeyFactory.getInstance(PBKDF2);
            return factory.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("派生加密密钥失败", exception);
        }
    }

    /**
     * 用指定密钥加密一段字节，返回 {@code iv || ciphertext || tag}。
     *
     * @param key 对称密钥
     * @param plain 明文
     * @param aad 附加认证数据
     * @return 密文字节
     */
    public static byte[] encryptBytes(byte[] key, byte[] plain, String aad) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] encrypted = cipher.doFinal(plain);
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return payload;
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("加密失败", exception);
        }
    }

    /**
     * 解密 {@link #encryptBytes} 产出的字节。
     *
     * @param key 对称密钥
     * @param payload {@code iv || ciphertext || tag}
     * @param aad 附加认证数据
     * @return 明文字节
     */
    public static byte[] decryptBytes(byte[] key, byte[] payload, String aad) {
        if (payload == null || payload.length <= IV_BYTES) {
            throw new IllegalArgumentException("密文长度不合法");
        }
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, payload, 0, IV_BYTES));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            return cipher.doFinal(payload, IV_BYTES, payload.length - IV_BYTES);
        } catch (GeneralSecurityException exception) {
            throw new IllegalArgumentException("密文校验失败（密钥不匹配或被篡改）", exception);
        }
    }

    /**
     * 加密配置值并套上 {@code ENC(...)} 外壳。
     *
     * @param masterKey 主密钥
     * @param label 用途标签
     * @param plain 明文配置值
     * @return 带外壳的密文
     */
    public static String encryptValue(String masterKey, String label, String plain) {
        byte[] key = deriveKey(masterKey, label);
        byte[] payload = encryptBytes(key, plain.getBytes(StandardCharsets.UTF_8), label);
        return wrap(Base64.getEncoder().encodeToString(payload));
    }

    /**
     * 解密一个配置值；不带外壳的值原样返回。
     *
     * @param masterKey 主密钥
     * @param label 用途标签
     * @param value 配置值
     * @return 明文
     */
    public static String decryptValue(String masterKey, String label, String value) {
        if (!isEncrypted(value)) {
            return value;
        }
        byte[] key = deriveKey(masterKey, label);
        byte[] payload;
        try {
            payload = Base64.getDecoder().decode(unwrap(value).trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("配置项密文不是合法 Base64，请检查 " + label + " 密文", exception);
        }
        byte[] plain = decryptBytes(key, payload, label);
        return new String(plain, StandardCharsets.UTF_8);
    }
}
