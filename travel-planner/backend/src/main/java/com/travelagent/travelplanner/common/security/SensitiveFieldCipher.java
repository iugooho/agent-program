package com.travelagent.travelplanner.common.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 数据库敏感字段加解密（users.email、users.phone）。
 *
 * <p>开启条件：{@code app.security.field-encryption.enabled=true} 且配置了主密钥
 * （{@code app.config.master-key} 或环境变量 {@code APP_CONFIG_MASTER_KEY}）。关闭时
 * 所有方法原样返回，历史明文数据无需改动即可运行。</p>
 *
 * <p>密文格式 {@code enc:v1:base64(iv || ciphertext || tag)}，同一明文每次密文不同；
 * 邮箱等值查询用 {@link #hash(String)} 产生的 HMAC-SHA256 指纹（{@code users.email_hash}），
 * 不保存明文。读取时对不带前缀的历史明文原样返回。</p>
 */
@Component
public class SensitiveFieldCipher {

    /** 密文前缀。 */
    public static final String PREFIX = "enc:v1:";

    private static final String FIELD_LABEL = "field-v1";
    private static final String HASH_LABEL = "field-hash-v1";
    private static final Logger LOG = LoggerFactory.getLogger(SensitiveFieldCipher.class);

    private final byte[] fieldKey;
    private final byte[] hashKey;
    private final boolean active;

    /**
     * 按配置创建加解密器。
     *
     * @param masterKey 主密钥
     * @param enabled 是否启用字段加密
     */
    @Autowired
    public SensitiveFieldCipher(
            @Value("${app.config.master-key:}") String masterKey,
            @Value("${app.security.field-encryption.enabled:false}") boolean enabled) {
        if (!enabled) {
            this.fieldKey = null;
            this.hashKey = null;
            this.active = false;
            return;
        }
        this.fieldKey = ConfigCipher.deriveKey(masterKey, FIELD_LABEL);
        this.hashKey = ConfigCipher.deriveKey(masterKey, HASH_LABEL);
        this.active = true;
    }

    private SensitiveFieldCipher() {
        this.fieldKey = null;
        this.hashKey = null;
        this.active = false;
    }

    /**
     * 返回一个不加密的直通实例，供未启用加密的旧构造路径使用。
     *
     * @return 关闭状态的加解密器
     */
    public static SensitiveFieldCipher disabled() {
        return new SensitiveFieldCipher();
    }

    /**
     * 是否启用字段加密。
     *
     * @return true 表示启用
     */
    public boolean isActive() {
        return active;
    }

    /**
     * 加密一个敏感字段值；未启用或已是密文时原样返回。
     *
     * @param plain 明文，可为空
     * @return 密文或空
     */
    public String encrypt(String plain) {
        if (!active || plain == null || plain.isEmpty() || plain.startsWith(PREFIX)) {
            return plain;
        }
        byte[] payload = ConfigCipher.encryptBytes(fieldKey, plain.getBytes(StandardCharsets.UTF_8), FIELD_LABEL);
        return PREFIX + Base64.getEncoder().encodeToString(payload);
    }

    /**
     * 解密一个敏感字段值；非密文（历史明文）原样返回。
     *
     * @param stored 库中存储值
     * @return 明文
     */
    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) {
            return stored;
        }
        if (!active) {
            LOG.warn("检测到加密字段但字段加密未启用，原样返回密文");
            return stored;
        }
        try {
            byte[] payload = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            byte[] plain = ConfigCipher.decryptBytes(fieldKey, payload, FIELD_LABEL);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            LOG.warn("敏感字段解密失败，请检查 APP_CONFIG_MASTER_KEY 是否与写入时一致", exception);
            return stored;
        }
    }

    /**
     * 计算敏感字段的等值查找指纹（HMAC-SHA256 十六进制）。
     *
     * @param plain 明文，可为空
     * @return 64 位十六进制指纹，入参为空时返回 null
     */
    public String hash(String plain) {
        if (plain == null || plain.isBlank()) {
            return null;
        }
        if (!active) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hashKey, "HmacSHA256"));
            byte[] digest = mac.doFinal(plain.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("计算字段查找指纹失败", exception);
        }
    }
}
