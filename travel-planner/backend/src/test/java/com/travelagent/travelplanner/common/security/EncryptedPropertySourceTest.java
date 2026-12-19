package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** ENC(...) 属性源包装与启动期环境后处理测试。 */
class EncryptedPropertySourceTest {

    private static final String MASTER = "0123456789abcdef0123456789abcdef";

    @Test
    void encryptedValueIsDecryptedOnRead() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("app.secret", ConfigCipher.encryptValue(MASTER, EncryptedPropertySource.LABEL, "top-secret"));
        values.put("app.plain", "plain-value");
        EncryptedPropertySource source =
                new EncryptedPropertySource("test", new MapPropertySource("raw", values), MASTER);

        assertEquals("top-secret", source.getProperty("app.secret"));
        assertEquals("plain-value", source.getProperty("app.plain"));
        assertTrue(source.containsProperty("app.secret"));
        assertEquals(2, source.getPropertyNames().length);
    }

    @Test
    void wrongMasterKeyFailsFast() {
        Map<String, Object> values = Map.of("app.secret",
                ConfigCipher.encryptValue(MASTER, EncryptedPropertySource.LABEL, "top-secret"));
        EncryptedPropertySource source = new EncryptedPropertySource(
                "test", new MapPropertySource("raw", values), "ffffffffffffffffffffffffffffffff");
        assertThrows(IllegalArgumentException.class, () -> source.getProperty("app.secret"));
    }

    @Test
    void initializerWrapsSourcesWhenMasterKeyPresent() {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("custom", Map.of(
                    EncryptedConfigInitializer.MASTER_KEY_PROPERTY, MASTER,
                    "app.secret", ConfigCipher.encryptValue(MASTER, EncryptedPropertySource.LABEL, "value"))));
            new EncryptedConfigInitializer().initialize(context);
            assertEquals("value", context.getEnvironment().getProperty("app.secret"));
        }
    }

    @Test
    void shippedLocalProfileDefaultsDecryptWithTheirShippedMasterKey() throws Exception {
        PropertySource<?> local = new YamlPropertySourceLoader()
                .load("local", new ClassPathResource("application-local.yml"))
                .get(0);
        String masterKeyRaw = String.valueOf(local.getProperty("app.config.master-key"));
        String masterKey = masterKeyRaw.substring(masterKeyRaw.indexOf(':') + 1, masterKeyRaw.length() - 1);
        Object token = local.getProperty("app.security.defaults.jwt-secret");
        assertTrue(token instanceof String encrypted && ConfigCipher.isEncrypted(encrypted),
                "application-local.yml 的 jwt-secret 必须是 ENC(...) 密文");
        String plain = ConfigCipher.decryptValue(masterKey, EncryptedPropertySource.LABEL, ((String) token).trim());
        assertTrue(plain.length() >= ConfigCipher.MIN_MASTER_KEY_LENGTH, "本地默认 JWT 密钥长度需满足最低要求");
    }

    @Test
    void initializerLeavesPlainValuesAloneWithoutMasterKey() {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("custom", Map.of("app.secret", "plain")));
            new EncryptedConfigInitializer().initialize(context);
            assertEquals("plain", context.getEnvironment().getProperty("app.secret"));
        }
    }
}
