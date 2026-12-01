package az.arena.icearena.service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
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
    private final Set<SseEmitter> emitters = new CopyOnWriteArraySet<>();

    public SseEmitter subscribe() {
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

    public void publish(String eventType, String targetCode, String targetUsername) {
        if (emitters.isEmpty()) {
            return;
        }
        Map<String, Object> payload = Map.of(
                "type", eventType == null ? "UPDATE" : eventType,
                "code", targetCode == null ? "" : targetCode,
                "username", targetUsername == null ? "" : targetUsername,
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
