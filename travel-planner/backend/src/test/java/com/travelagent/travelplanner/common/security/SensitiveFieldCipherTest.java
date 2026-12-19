package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 数据库敏感字段加密器测试。 */
class SensitiveFieldCipherTest {

    private static final String MASTER = "0123456789abcdef0123456789abcdef";

    @Test
    void encryptThenDecryptRoundTrips() {
        SensitiveFieldCipher cipher = new SensitiveFieldCipher(MASTER, true);
        assertTrue(cipher.isActive());
        String encrypted = cipher.encrypt("alice@example.com");
        assertTrue(encrypted.startsWith(SensitiveFieldCipher.PREFIX));
        assertNotEquals("alice@example.com", encrypted);
        assertEquals("alice@example.com", cipher.decrypt(encrypted));
    }

    @Test
    void encryptIsNotDeterministic() {
        SensitiveFieldCipher cipher = new SensitiveFieldCipher(MASTER, true);
        assertNotEquals(cipher.encrypt("13800000000"), cipher.encrypt("13800000000"));
    }

    @Test
    void hashIsDeterministicAndNormalized() {
        SensitiveFieldCipher cipher = new SensitiveFieldCipher(MASTER, true);
        String hash = cipher.hash("Alice@Example.com ");
        assertTrue(hash.matches("[0-9a-f]{64}"));
        assertEquals(hash, cipher.hash("alice@example.com"));
        assertNotEquals(hash, cipher.hash("bob@example.com"));
        assertNull(cipher.hash("  "));
    }

    @Test
    void legacyPlainValuePassesThroughAndEncryptSkipsAlreadyEncrypted() {
        SensitiveFieldCipher cipher = new SensitiveFieldCipher(MASTER, true);
        assertEquals("legacy@example.com", cipher.decrypt("legacy@example.com"));
        String encrypted = cipher.encrypt("x@example.com");
        assertEquals(encrypted, cipher.encrypt(encrypted));
    }

    @Test
    void blankValuesAreLeftAlone() {
        SensitiveFieldCipher cipher = new SensitiveFieldCipher(MASTER, true);
        assertNull(cipher.encrypt(null));
        assertEquals("", cipher.encrypt(""));
    }

    @Test
    void disabledCipherIsPassThrough() {
        SensitiveFieldCipher cipher = SensitiveFieldCipher.disabled();
        assertFalse(cipher.isActive());
        assertEquals("alice@example.com", cipher.encrypt("alice@example.com"));
        assertEquals("alice@example.com", cipher.decrypt("alice@example.com"));
        assertNull(cipher.hash("alice@example.com"));
    }

    @Test
    void decryptWithWrongMasterKeyReturnsStoredValue() {
        SensitiveFieldCipher writer = new SensitiveFieldCipher(MASTER, true);
        SensitiveFieldCipher reader = new SensitiveFieldCipher("ffffffffffffffffffffffffffffffff", true);
        String encrypted = writer.encrypt("alice@example.com");
        assertEquals(encrypted, reader.decrypt(encrypted));
    }
}
