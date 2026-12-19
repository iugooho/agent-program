package com.travelagent.travelplanner.common.security;

import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;

/**
 * 解密型属性源包装器：对带 {@code ENC(...)} 外壳的配置值在读取时解密，其余值原样返回。
 *
 * <p>包装后保留原属性源的名字与顺序，占位符解析（{@code ${...}}）与
 * {@code @ConfigurationProperties} 绑定拿到的都是解密后的明文。</p>
 */
public class EncryptedPropertySource extends EnumerablePropertySource<Object> {

    /** 配置项加密使用的用途标签。 */
    public static final String LABEL = "config-v1";

    private final PropertySource<?> delegate;
    private final String masterKey;

    /**
     * 包装一个属性源。
     *
     * @param name 属性源名称（与原属性源保持一致）
     * @param delegate 被包装的属性源
     * @param masterKey 配置主密钥
     */
    public EncryptedPropertySource(String name, PropertySource<?> delegate, String masterKey) {
        super(name, delegate.getSource() != null ? delegate.getSource() : delegate);
        this.delegate = delegate;
        this.masterKey = masterKey;
    }

    @Override
    public Object getProperty(String name) {
        Object value = delegate.getProperty(name);
        if (value instanceof String text && ConfigCipher.isEncrypted(text.trim())) {
            return ConfigCipher.decryptValue(masterKey, LABEL, text.trim());
        }
        return value;
    }

    @Override
    public String[] getPropertyNames() {
        if (delegate instanceof EnumerablePropertySource<?> enumerable) {
            return enumerable.getPropertyNames();
        }
        return new String[0];
    }

    @Override
    public boolean containsProperty(String name) {
        return delegate.containsProperty(name);
    }
}
