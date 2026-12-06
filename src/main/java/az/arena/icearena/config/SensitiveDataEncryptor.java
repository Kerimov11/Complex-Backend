package az.arena.icearena.config;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * FİN kod və şəxsiyyət vəsiqəsi nömrəsi kimi həssas şəxsi məlumatları
 * verilənlər bazasında AES-256-GCM ilə şifrələnmiş şəkildə saxlayır.
 *
 * <p>Açarlar kodda saxlanmır:
 * <ul>
 *   <li>{@code app.security.encryption-key} (ENCRYPTION_KEY) — yazma və oxuma üçün cari açar;
 *       verilməyibsə {@code jwt.secret} istifadə olunur;</li>
 *   <li>{@code app.security.previous-encryption-keys} (ENCRYPTION_PREVIOUS_KEYS, vergüllə) —
 *       açarı dəyişdikdə köhnə yazıları oxumaq üçün. Yazı növbəti saxlanışda cari açarla yenidən şifrələnir.</li>
 * </ul>
 */
@Component
@Converter
public class SensitiveDataEncryptor implements AttributeConverter<String, String> {

    private static final Logger log = LoggerFactory.getLogger(SensitiveDataEncryptor.class);

    private static final String PREFIX = "ENC:";
    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int MIN_SECRET_CHARS = 16;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static volatile SecretKeySpec currentKey;
    private static volatile List<SecretKeySpec> previousKeys = List.of();

    @Autowired
    public void configure(@Value("${app.security.encryption-key:}") String encryptionKey,
                          @Value("${jwt.secret:}") String jwtSecret,
                          @Value("${app.security.previous-encryption-keys:}") String previousKeysCsv) {
        String raw = encryptionKey == null ? "" : encryptionKey.trim();
        if (raw.isEmpty()) {
            raw = jwtSecret == null ? "" : jwtSecret.trim();
            if (!raw.isEmpty()) {
                log.warn("ENCRYPTION_KEY təyin edilməyib — şifrələmə üçün JWT_SECRET istifadə olunur. "
                        + "Ayrıca ENCRYPTION_KEY verilməsi tövsiyə olunur.");
            }
        }
        if (raw.length() < MIN_SECRET_CHARS) {
            throw new IllegalStateException(
                    "Şifrələmə açarı təyin edilməyib və ya çox qısadır. ENCRYPTION_KEY (və ya JWT_SECRET) "
                            + "mühit dəyişənini verin (ən azı " + MIN_SECRET_CHARS + " simvol).");
        }
        currentKey = buildKey(raw);

        List<SecretKeySpec> previous = new ArrayList<>();
        if (previousKeysCsv != null) {
            for (String part : previousKeysCsv.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    previous.add(buildKey(trimmed));
                }
            }
        }
        previousKeys = List.copyOf(previous);
    }

    private static SecretKeySpec buildKey(String secret) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = digest.digest(secret.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (Exception ex) {
            throw new IllegalStateException("Şifrələmə açarı yaradıla bilmədi", ex);
        }
    }

    private static SecretKeySpec requireCurrentKey() {
        SecretKeySpec key = currentKey;
        if (key == null) {
            throw new IllegalStateException("Şifrələmə açarı konfiqurasiya olunmayıb.");
        }
        return key;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        if (attribute == null || attribute.isBlank()) {
            return attribute;
        }
        if (attribute.startsWith(PREFIX)) {
            return attribute;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            SECURE_RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, requireCurrentKey(), new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] cipherText = cipher.doFinal(attribute.getBytes(StandardCharsets.UTF_8));

            ByteBuffer buffer = ByteBuffer.allocate(iv.length + cipherText.length);
            buffer.put(iv);
            buffer.put(cipherText);
            return PREFIX + Base64.getEncoder().encodeToString(buffer.array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Həssas məlumat şifrələnə bilmədi", ex);
        }
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.isBlank()) {
            return dbData;
        }
        if (!dbData.startsWith(PREFIX)) {
            // Köhnə şifrəsiz yazı varsa oxuna bilsin
            return dbData;
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(dbData.substring(PREFIX.length()));
        } catch (IllegalArgumentException ex) {
            return dbData;
        }
        if (decoded.length <= IV_LENGTH_BYTES) {
            return dbData;
        }

        List<SecretKeySpec> candidates = new ArrayList<>();
        candidates.add(requireCurrentKey());
        candidates.addAll(previousKeys);
        for (SecretKeySpec key : candidates) {
            String plain = tryDecrypt(decoded, key);
            if (plain != null) {
                return plain;
            }
        }
        log.error("Həssas sahə heç bir konfiqurasiya olunmuş açarla deşifrə edilə bilmədi. "
                + "Açarı dəyişmisinizsə köhnə açarı ENCRYPTION_PREVIOUS_KEYS-ə əlavə edin.");
        return dbData;
    }

    private static String tryDecrypt(byte[] decoded, SecretKeySpec key) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(decoded);
            byte[] iv = new byte[IV_LENGTH_BYTES];
            buffer.get(iv);
            byte[] cipherText = new byte[buffer.remaining()];
            buffer.get(cipherText);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            return null;
        }
    }
}
