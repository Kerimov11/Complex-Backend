// File: src/main/java/az/arena/icearena/config/SecurityConfig.java
package az.arena.icearena.config;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final RateLimitFilter rateLimitFilter;
    private final AuthenticationProvider authenticationProvider;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/auth/**",
                                "/api/events/stream",
                                "/api/sessions/public/**",
                                "/api/skates/**",
                                "/api/live/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/v3/api-docs/**",
                                "/v3/api-docs.yaml",
                                "/swagger-resources/**",
                                "/webjars/**"
                        ).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/discounts/active").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/discounts/apply").permitAll()
                        .requestMatchers("/api/verification/**")
                        .hasAnyRole("ADMIN", "COORDINATOR", "CASHIER", "VOLUNTEER")
                        .requestMatchers("/api/volunteer/**")
                        .hasAnyRole("ADMIN", "COORDINATOR", "VOLUNTEER")
                        .requestMatchers("/api/coordinator/**")
                        .hasAnyRole("ADMIN", "COORDINATOR")
                        .requestMatchers("/api/shifts/overview")
                        .hasAnyRole("ADMIN", "COORDINATOR", "CASHIER")
                        .requestMatchers("/api/admin/pos/**")
                        .hasAnyRole("ADMIN", "CASHIER")
                        .requestMatchers("/api/admin/identity-verifications/**")
                        .hasAnyRole("ADMIN", "COORDINATOR", "CASHIER")
                        .requestMatchers("/api/admin/**")
                        .hasRole("ADMIN")
                        .anyRequest().authenticated()
                )
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                // Giriş tələb olunan ünvana token olmadan/bitmiş token ilə müraciət 403 yox, 401 qaytarır —
                // frontend bu siqnaldan avtomatik çıxış (re-login) üçün istifadə edir.
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, ex) -> writeJson(response,
                                HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized",
                                "Sessiya bitib və ya giriş tələb olunur. Zəhmət olmasa yenidən daxil olun."))
                        .accessDeniedHandler((request, response, ex) -> writeJson(response,
                                HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                                "Bu əməliyyat üçün icazəniz yoxdur."))
                )
                .authenticationProvider(authenticationProvider)
                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private static void writeJson(HttpServletResponse response, int status, String error, String message)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"status\":" + status
                + ",\"error\":\"" + error + "\""
                + ",\"message\":\"" + message + "\"}");
    }
}
