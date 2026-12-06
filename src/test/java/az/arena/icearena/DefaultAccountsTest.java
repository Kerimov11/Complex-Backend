package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.entity.RoleName;
import az.arena.icearena.entity.User;
import az.arena.icearena.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Demo rejimi söndürülü (production kimi) başlayanda məlum parollu hesablar yaranmamalı,
 * ilk admin isə yalnız konfiqurasiyadan gələn parolla yaranmalıdır.
 * Ayrıca yaddaş bazası istifadə olunur ki, digər testlərin məlumatına toxunulmasın.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bootstrap-admin-test;DB_CLOSE_DELAY=-1",
        "app.seed.demo-users=false",
        "app.bootstrap.admin.username=ops-admin",
        "app.bootstrap.admin.password=Str0ng-Bootstrap-Pass"
})
class DefaultAccountsTest {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void knownDefaultAccountsAreNotCreated() {
        for (String username : new String[]{"admin", "demo", "cashier", "volunteer", "coordinator"}) {
            assertTrue(userRepository.findByUsername(username).isEmpty(),
                    "Default hesab yaranmamalıdır: " + username);
        }
    }

    @Test
    void bootstrapAdminUsesTheConfiguredPassword() {
        User admin = userRepository.findByUsername("ops-admin").orElseThrow();

        assertTrue(admin.getRoles().stream().anyMatch(r -> r.getName() == RoleName.ROLE_ADMIN));
        assertTrue(passwordEncoder.matches("Str0ng-Bootstrap-Pass", admin.getPassword()));
        assertFalse(passwordEncoder.matches("admin123", admin.getPassword()));
    }
}
