package az.arena.icearena.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

class JwtServiceTest {

    @Test
    void startupFailsWhenSecretIsMissing() {
        assertThrows(IllegalStateException.class, () -> init(service(null)));
        assertThrows(IllegalStateException.class, () -> init(service("   ")));
    }

    @Test
    void startupFailsWhenSecretIsTooShort() {
        assertThrows(IllegalStateException.class, () -> init(service("too-short-secret")));
    }

    @Test
    void issuesAndValidatesTokensWithAConfiguredSecret() {
        JwtService jwtService = service("jwt-secret-for-unit-test-0123456789abcdef");
        init(jwtService);
        UserDetails user = User.withUsername("alice").password("x").authorities("ROLE_USER").build();

        String token = jwtService.generateToken(user);

        assertEquals("alice", jwtService.extractUsername(token));
        assertTrue(jwtService.isTokenValid(token, user));
    }

    @Test
    void tokenStopsWorkingAfterThePasswordChanges() {
        JwtService jwtService = service("jwt-secret-for-unit-test-0123456789abcdef");
        init(jwtService);
        UserDetails before = User.withUsername("alice").password("old-hash").authorities("ROLE_USER").build();
        UserDetails after = User.withUsername("alice").password("new-hash").authorities("ROLE_USER").build();

        String token = jwtService.generateToken(before);

        assertTrue(jwtService.isTokenValid(token, before));
        org.junit.jupiter.api.Assertions.assertFalse(jwtService.isTokenValid(token, after));
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        JwtService issuer = service("issuer-secret-for-unit-test-0123456789abcdef");
        init(issuer);
        JwtService verifier = service("different-secret-for-unit-test-0123456789abcdef");
        init(verifier);
        UserDetails user = User.withUsername("alice").password("x").authorities("ROLE_USER").build();

        String forged = issuer.generateToken(user);

        assertThrows(io.jsonwebtoken.JwtException.class, () -> verifier.extractUsername(forged));
    }

    private JwtService service(String secret) {
        JwtService service = new JwtService();
        ReflectionTestUtils.setField(service, "secretKey", secret);
        ReflectionTestUtils.setField(service, "jwtExpiration", 60_000L);
        return service;
    }

    private void init(JwtService service) {
        ReflectionTestUtils.invokeMethod(service, "initSigningKey");
    }
}
