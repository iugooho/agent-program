package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 配置载荷加解密工具测试。 */
class ConfigCipherTest {

    private static final String MASTER = "0123456789abcdef0123456789abcdef";

    @Test
    void encryptThenDecryptRoundTrips() {
        String token = ConfigCipher.encryptValue(MASTER, "config-v1", "s3cret-value");
        assertTrue(token.startsWith("ENC("));
        assertTrue(ConfigCipher.isEncrypted(token));
        assertEquals("s3cret-value", ConfigCipher.decryptValue(MASTER, "config-v1", token));
    }

    @Test
    void samePlainEncryptsToDifferentCiphertexts() {
        String first = ConfigCipher.encryptValue(MASTER, "config-v1", "same");
        String second = ConfigCipher.encryptValue(MASTER, "config-v1", "same");
        assertNotEquals(first, second);
    }

    @Test
    void plainValuePassesThroughDecryptValue() {
        assertEquals("plain", ConfigCipher.decryptValue(MASTER, "config-v1", "plain"));
        assertFalse(ConfigCipher.isEncrypted("plain"));
    }

    @Test
    void wrongLabelFailsDecryption() {
        String token = ConfigCipher.encryptValue(MASTER, "config-v1", "value");
        assertThrows(IllegalArgumentException.class,
                () -> ConfigCipher.decryptValue(MASTER, "field-v1", token));
    }

    @Test
    void tamperedCiphertextFailsDecryption() {
        String token = ConfigCipher.encryptValue(MASTER, "config-v1", "value");
        String inner = ConfigCipher.unwrap(token);
        char[] chars = inner.toCharArray();
        chars[chars.length - 3] = chars[chars.length - 3] == 'A' ? 'B' : 'A';
        String tampered = ConfigCipher.wrap(new String(chars));
        assertThrows(IllegalArgumentException.class,
                () -> ConfigCipher.decryptValue(MASTER, "config-v1", tampered));
    }

    @Test
    void shortMasterKeyRejected() {
        assertThrows(IllegalStateException.class, () -> ConfigCipher.deriveKey("short-key", "config-v1"));
        assertDoesNotThrow(() -> ConfigCipher.deriveKey(MASTER, "config-v1"));
    }

    @Test
    void malformedTokenIsNotRecognized() {
        assertFalse(ConfigCipher.isEncrypted("ENC()"));
        assertFalse(ConfigCipher.isEncrypted("ENC(abc"));
        assertFalse(ConfigCipher.isEncrypted("abc)"));
    }
}
