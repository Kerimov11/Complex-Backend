package az.arena.icearena.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.exception.BadRequestException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentStorageServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void acceptsRealJpegPngAndWebpSignatures() {
        DocumentStorageService storage = new DocumentStorageService(tempDir.toString());

        String jpeg = storage.storePhoto(dataUrl("image/jpeg", withPadding(0xFF, 0xD8, 0xFF, 0xE0)), "identity");
        String png = storage.storePhoto(dataUrl("image/png",
                withPadding(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)), "identity");
        byte[] webpBytes = withPadding('R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P');
        String webp = storage.storePhoto(dataUrl("image/webp", webpBytes), "identity");

        assertTrue(jpeg.startsWith("file:") && jpeg.endsWith(".jpg"));
        assertTrue(png.endsWith(".png"));
        assertTrue(webp.endsWith(".webp"));
        assertTrue(Files.exists(tempDir.resolve(jpeg.substring("file:".length()))));
    }

    @Test
    void rejectsNonImageContentEvenWhenTheHeaderClaimsImage() {
        DocumentStorageService storage = new DocumentStorageService(tempDir.toString());
        byte[] script = "<script>alert('x')</script>".repeat(10).getBytes(StandardCharsets.UTF_8);

        assertThrows(BadRequestException.class,
                () -> storage.storePhoto(dataUrl("image/jpeg", script), "identity"));
        // SVG də (skript daşıya bildiyi üçün) qəbul olunmur
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg'><script/></svg>".repeat(5)
                .getBytes(StandardCharsets.UTF_8);
        assertThrows(BadRequestException.class,
                () -> storage.storePhoto(dataUrl("image/svg+xml", svg), "identity"));
        // rədd edilən məzmun diskə heç yazılmamalıdır
        assertEquals(0, countFiles());
    }

    @Test
    void detectsExtensionBySignature() {
        assertEquals("jpg", DocumentStorageService.detectImageExtension(withPadding(0xFF, 0xD8, 0xFF)));
        assertNull(DocumentStorageService.detectImageExtension(new byte[]{1, 2, 3, 4}));
        assertNull(DocumentStorageService.detectImageExtension(new byte[0]));
    }

    private long countFiles() {
        try (var walk = Files.walk(tempDir)) {
            return walk.filter(Files::isRegularFile).count();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] withPadding(int... head) {
        byte[] bytes = new byte[120];
        for (int i = 0; i < head.length; i++) {
            bytes[i] = (byte) head[i];
        }
        return bytes;
    }

    private static String dataUrl(String mime, byte[] bytes) {
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }
}
