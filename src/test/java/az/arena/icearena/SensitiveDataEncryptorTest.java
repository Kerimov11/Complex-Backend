package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.config.SensitiveDataEncryptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SensitiveDataEncryptorTest {

    /** src/test/resources/application.properties-dəki açarla eyni olmalıdır. */
    private static final String TEST_CONTEXT_KEY = "test-only-encryption-key-0123456789abcdef";
    private static final String OLD_KEY = "old-key-0123456789abcdef-old";
    private static final String NEW_KEY = "new-key-0123456789abcdef-new";

    private final SensitiveDataEncryptor encryptor = new SensitiveDataEncryptor();

    /** Açarlar statikdir; digər Spring testləri üçün orijinal vəziyyəti bərpa edirik. */
    @AfterEach
    void restoreContextKey() {
        encryptor.configure(TEST_CONTEXT_KEY, "", "");
    }

    @Test
    void encryptsAndDecrypts() {
        encryptor.configure(NEW_KEY, "", "");

        String stored = encryptor.convertToDatabaseColumn("5ABC123");

        assertTrue(stored.startsWith("ENC:"));
        assertNotEquals("5ABC123", stored);
        assertEquals("5ABC123", encryptor.convertToEntityAttribute(stored));
    }

    @Test
    void dataEncryptedWithAnOldKeyStaysReadableAfterRotation() {
        encryptor.configure(OLD_KEY, "", "");
        String stored = encryptor.convertToDatabaseColumn("AA 1234567");

        encryptor.configure(NEW_KEY, "", OLD_KEY);
        assertEquals("AA 1234567", encryptor.convertToEntityAttribute(stored));

        // Köhnə açar siyahıda yoxdursa yazı oxunmur (şifrəli mətn olduğu kimi qayıdır).
        encryptor.configure(NEW_KEY, "", "");
        assertEquals(stored, encryptor.convertToEntityAttribute(stored));
    }

    @Test
    void fallsBackToJwtSecretWhenNoDedicatedKeyIsGiven() {
        encryptor.configure("", NEW_KEY, "");
        String stored = encryptor.convertToDatabaseColumn("5ABC123");

        encryptor.configure(NEW_KEY, "", "");
        assertEquals("5ABC123", encryptor.convertToEntityAttribute(stored));
    }

    @Test
    void refusesToRunWithoutAUsableKey() {
        assertThrows(IllegalStateException.class, () -> encryptor.configure("", "", ""));
        assertThrows(IllegalStateException.class, () -> encryptor.configure("short", "", ""));
    }
}
