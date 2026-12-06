package az.arena.icearena.config;

import jakarta.annotation.PostConstruct;
import java.util.Arrays;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Frontend ilə CORS. Spring Security-də .cors() ilə birlikdə istifadə olunur — preflight (OPTIONS)
 * sorğuları üçün vacibdir.
 *
 * <p>Autentifikasiya cookie ilə deyil, {@code Authorization: Bearer} başlığı ilə aparılır, ona görə
 * {@code allowCredentials} söndürülüb: başqa saytlar istifadəçinin cookie-ləri ilə sorğu göndərə bilməz.
 * İcazə verilən mənşələr {@code CORS_ALLOWED_ORIGINS} (vergüllə, nümunələr dəstəklənir) ilə daraldılmalıdır,
 * məs. {@code https://complex-frontend.onrender.com}.
 */
@Configuration
@Slf4j
public class WebConfig {

    @Value("${app.cors.allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*,https://*}")
    private String allowedOriginPatterns;

    @PostConstruct
    void warnIfWide() {
        if (allowedOriginPatterns.contains("https://*")) {
            log.warn("CORS bütün https mənşələrinə açıqdır (app.cors.allowed-origin-patterns). "
                    + "Production-da CORS_ALLOWED_ORIGINS ilə yalnız öz frontend ünvanınızı icazə verin.");
        }
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        List<String> patterns = Arrays.stream(allowedOriginPatterns.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
        config.setAllowedOriginPatterns(patterns);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Authorization"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
