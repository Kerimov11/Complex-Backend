package az.arena.icearena.service;

import az.arena.icearena.exception.TooManyRequestsException;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * İstifadəçi adı üzrə uğursuz giriş cəhdlərini limitləyir (brute-force müdafiəsi).
 *
 * <p>IP-əsaslı rate-limit başlıq saxtalaşdırması ilə aşıla bildiyi üçün bu, ayrıca qat kimi işləyir:
 * {@value #MAX_FAILURES} uğursuz cəhddən sonra həmin istifadəçi adına giriş {@value #WINDOW_MINUTES}
 * dəqiqə bloklanır. Uğurlu giriş sayğacı sıfırlayır. Yaddaşdadır (bir instansiya üçün kifayətdir).
 */
@Service
public class LoginAttemptService {

    static final int MAX_FAILURES = 8;
    static final int WINDOW_MINUTES = 15;
    private static final long WINDOW_MS = WINDOW_MINUTES * 60_000L;

    private final ConcurrentHashMap<String, Deque<Long>> failures = new ConcurrentHashMap<>();

    /** Hesab bloklanıbsa {@link TooManyRequestsException} atır. */
    public void assertNotLocked(String username) {
        Deque<Long> deque = failures.get(key(username));
        if (deque == null) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (deque) {
            purge(deque, now);
            if (deque.size() >= MAX_FAILURES) {
                throw new TooManyRequestsException("Çox sayda uğursuz giriş cəhdi. Təhlükəsizlik üçün giriş "
                        + WINDOW_MINUTES + " dəqiqəlik bloklandı. Şifrənizi unutmusunuzsa «Şifrəni unutdum» "
                        + "bölməsindən istifadə edin.");
            }
        }
    }

    public void recordFailure(String username) {
        Deque<Long> deque = failures.computeIfAbsent(key(username), k -> new ConcurrentLinkedDeque<>());
        long now = System.currentTimeMillis();
        synchronized (deque) {
            purge(deque, now);
            deque.addLast(now);
        }
    }

    public void recordSuccess(String username) {
        failures.remove(key(username));
    }

    @Scheduled(fixedRate = 600_000)
    public void cleanup() {
        long now = System.currentTimeMillis();
        failures.entrySet().removeIf(entry -> {
            Deque<Long> deque = entry.getValue();
            synchronized (deque) {
                purge(deque, now);
                return deque.isEmpty();
            }
        });
    }

    private void purge(Deque<Long> deque, long now) {
        while (!deque.isEmpty() && now - deque.peekFirst() > WINDOW_MS) {
            deque.pollFirst();
        }
    }

    private String key(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }
}
