package az.arena.icearena.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Brute-force və sui-istifadənin qarşısını almaq üçün IP əsaslı Rate Limiting filtri.
 * Login / Qeydiyyat / Şifrə sıfırlama və QR skan endpoint-lərini qoruyur.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L; // 1 dəqiqə
    private static final int AUTH_LIMIT_PER_MINUTE = 15;
    private static final int SCAN_LIMIT_PER_MINUTE = 120;

    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    /**
     * Proksinin (məs. Render) arxasında neçə etibarlı proksi olduğu. 0 = köhnə davranış (X-Forwarded-For-un ilk
     * qeydi; müştəri tərəfindən saxtalaşdırıla bilər). Render üçün 1 təyin edin (RATE_LIMIT_TRUSTED_PROXY_HOPS).
     */
    @Value("${app.ratelimit.trusted-proxy-hops:0}")
    private int trustedProxyHops;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path == null || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        int limit = resolveLimit(path);
        if (limit <= 0) {
            filterChain.doFilter(request, response);
            return;
        }

        String key = resolveBucketPrefix(path) + ":" + resolveBucketOwner(path, request);
        long now = System.currentTimeMillis();

        Deque<Long> timestamps = buckets.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());
        boolean allowed;
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() > WINDOW_MS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= limit) {
                allowed = false;
            } else {
                timestamps.addLast(now);
                allowed = true;
            }
        }

        if (!allowed) {
            response.setStatus(429);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                    "{\"status\":429,\"message\":\"Çox sayda sorğu göndərildi. Zəhmət olmasa 1 dəqiqə gözləyib yenidən cəhd edin.\"}"
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    private int resolveLimit(String path) {
        if (path.startsWith("/api/auth/")) {
            return AUTH_LIMIT_PER_MINUTE;
        }
        if (path.startsWith("/api/verification/scan") || path.startsWith("/api/verification/lookup")) {
            return SCAN_LIMIT_PER_MINUTE;
        }
        return -1;
    }

    private String resolveBucketPrefix(String path) {
        return path.startsWith("/api/auth/") ? "AUTH" : "SCAN";
    }

    /**
     * Giriş/qeydiyyat IP-yə görə limitlənir. QR skan isə işçi hesabına (token) görə limitlənir: bütün
     * kassa/turniket işçiləri eyni arena şəbəkəsindən (eyni IP) işləyir və IP üzrə limit növbə zamanı
     * onları bir-birinin üzərinə bloklayardı.
     */
    private String resolveBucketOwner(String path, HttpServletRequest request) {
        if (!path.startsWith("/api/auth/")) {
            String authorization = request.getHeader("Authorization");
            if (authorization != null && authorization.startsWith("Bearer ") && authorization.length() > 20) {
                return "tok-" + Integer.toHexString(authorization.hashCode());
            }
        }
        return extractClientIp(request);
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] parts = forwarded.split(",");
            // trustedProxyHops > 0: soldan yox, sağdan (etibarlı proksinin əlavə etdiyi) qeydi götür —
            // müştərinin özünün yazdığı saxta başlıq dəyərləri nəzərə alınmır.
            int index = trustedProxyHops > 0 ? Math.max(0, parts.length - trustedProxyHops) : 0;
            return parts[index].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    @Scheduled(fixedRate = 300_000)
    public void cleanupStaleBuckets() {
        long now = System.currentTimeMillis();
        buckets.entrySet().removeIf(entry -> {
            Deque<Long> q = entry.getValue();
            synchronized (q) {
                while (!q.isEmpty() && now - q.peekFirst() > WINDOW_MS) {
                    q.pollFirst();
                }
                return q.isEmpty();
            }
        });
    }
}
