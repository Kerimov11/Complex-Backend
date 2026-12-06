package az.arena.icearena.service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Real-time yenilənmələr üçün Server-Sent Events (SSE) yayım xidməti.
 * Render proxy ilə tam uyğundur və 25 saniyədən bir heartbeat göndərərək
 * açıq bağlantıları aktiv saxlayır.
 */
@Service
@Slf4j
public class RealtimeEventService {

    private static final long SSE_TIMEOUT_MS = 30 * 60 * 1000L; // 30 dəqiqə
    private static final int MAX_EMITTERS = 1500; // açıq axın sayına yuxarı hədd (resurs tükənməsinin qarşısı)
    private final Set<SseEmitter> emitters = new CopyOnWriteArraySet<>();

    public SseEmitter subscribe() {
        if (emitters.size() >= MAX_EMITTERS) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Canlı yeniləmə hazırda məşğuldur. Bir az sonra yenidən cəhd edin.");
        }
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitters.add(emitter);

        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            emitter.complete();
        });
        emitter.onError(ex -> emitters.remove(emitter));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of("status", "CONNECTED", "timestamp", LocalDateTime.now().toString())));
        } catch (IOException ex) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    /**
     * Axın autentifikasiyasızdır (brauzerin EventSource-u Authorization başlığı göndərə bilmir), ona görə
     * hadisədə yalnız növ və vaxt var — bilet kodu və istifadəçi adı YAYIMLANMIR. Qəbul edən səhifələr
     * hadisə gələndə öz (autentifikasiyalı) məlumatını yenidən yükləyir.
     * {@code targetCode}/{@code targetUsername} parametrləri yalnız çağıran kodla uyğunluq üçün saxlanılıb.
     */
    public void publish(String eventType, String targetCode, String targetUsername) {
        if (emitters.isEmpty()) {
            return;
        }
        Map<String, Object> payload = Map.of(
                "type", eventType == null ? "UPDATE" : eventType,
                "timestamp", LocalDateTime.now().toString()
        );
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("arena-event")
                        .data(payload));
            } catch (Exception ex) {
                emitters.remove(emitter);
            }
        }
    }

    @Scheduled(fixedRate = 25_000)
    public void sendHeartbeat() {
        if (emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("ping")
                        .data("keepalive"));
            } catch (Exception ex) {
                emitters.remove(emitter);
            }
        }
    }
}
