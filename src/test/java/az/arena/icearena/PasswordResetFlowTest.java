package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.dto.AuthenticationResponse;
import az.arena.icearena.dto.ForgotPasswordRequest;
import az.arena.icearena.dto.ForgotPasswordResponse;
import az.arena.icearena.dto.ResetPasswordRequest;
import az.arena.icearena.entity.Role;
import az.arena.icearena.entity.RoleName;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.repository.RoleRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.AuthService;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class PasswordResetFlowTest {

    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void requestNeverRevealsCodeOrWhetherTheAccountExists() {
        User user = createUser("reset-leak");

        ForgotPasswordResponse known = authService.requestPasswordReset(
                new ForgotPasswordRequest("EMAIL", user.getEmail()));
        ForgotPasswordResponse unknown = authService.requestPasswordReset(
                new ForgotPasswordRequest("EMAIL", "nobody-here@example.com"));

        assertEquals(known.getMessage(), unknown.getMessage());
        assertFalse(known.getMessage().matches(".*\\d{6}.*"));

        User reloaded = userRepository.findById(user.getId()).orElseThrow();
        // Kod bazada açıq mətn yox, BCrypt hash kimi saxlanılır.
        assertNotNull(reloaded.getPasswordResetCode());
        assertTrue(reloaded.getPasswordResetCode().startsWith("$2"));
        assertEquals(0, reloaded.getPasswordResetAttempts());
    }

    @Test
    void secondRequestInsideCooldownDoesNotIssueANewCode() {
        User user = createUser("reset-cooldown");
        authService.requestPasswordReset(new ForgotPasswordRequest("EMAIL", user.getEmail()));
        String firstHash = userRepository.findById(user.getId()).orElseThrow().getPasswordResetCode();

        authService.requestPasswordReset(new ForgotPasswordRequest("EMAIL", user.getEmail()));

        assertEquals(firstHash,
                userRepository.findById(user.getId()).orElseThrow().getPasswordResetCode());
    }

    @Test
    void phoneMethodIsRejectedBecauseSmsIsNotAvailable() {
        assertThrows(BadRequestException.class, () -> authService.requestPasswordReset(
                new ForgotPasswordRequest("PHONE", "+994501234567")));
        assertThrows(BadRequestException.class, () -> authService.resetPassword(
                new ResetPasswordRequest("PHONE", "+994501234567", "123456", "new-secret-1")));
    }

    @Test
    void correctCodeResetsThePasswordAndClearsTheCode() {
        User user = createUser("reset-ok");
        issueCode(user, "123456");

        AuthenticationResponse response = authService.resetPassword(
                new ResetPasswordRequest("EMAIL", user.getEmail(), "123456", "brand-new-pass"));

        assertNotNull(response.getToken());
        User reloaded = userRepository.findById(user.getId()).orElseThrow();
        assertTrue(passwordEncoder.matches("brand-new-pass", reloaded.getPassword()));
        assertNull(reloaded.getPasswordResetCode());
        assertNull(reloaded.getPasswordResetExpiresAt());
        assertNull(reloaded.getPasswordResetAttempts());
    }

    @Test
    void codeIsRevokedAfterFiveWrongAttempts() {
        User user = createUser("reset-lock");
        issueCode(user, "123456");

        for (int i = 0; i < 5; i++) {
            assertThrows(BadRequestException.class, () -> authService.resetPassword(
                    new ResetPasswordRequest("EMAIL", user.getEmail(), "000000", "attacker-pass")));
        }

        // Düzgün kod belə artıq qəbul olunmur.
        assertThrows(BadRequestException.class, () -> authService.resetPassword(
                new ResetPasswordRequest("EMAIL", user.getEmail(), "123456", "attacker-pass")));
        User reloaded = userRepository.findById(user.getId()).orElseThrow();
        assertTrue(passwordEncoder.matches("original-pass", reloaded.getPassword()));
        assertNull(reloaded.getPasswordResetCode());
    }

    @Test
    void expiredCodeAndUnknownEmailGiveTheSameError() {
        User user = createUser("reset-expired");
        issueCode(user, "123456");
        user.setPasswordResetExpiresAt(LocalDateTime.now().minusMinutes(1));
        userRepository.saveAndFlush(user);

        BadRequestException expired = assertThrows(BadRequestException.class,
                () -> authService.resetPassword(
                        new ResetPasswordRequest("EMAIL", user.getEmail(), "123456", "some-new-pass")));
        BadRequestException unknown = assertThrows(BadRequestException.class,
                () -> authService.resetPassword(
                        new ResetPasswordRequest("EMAIL", "nobody-here@example.com", "123456", "some-new-pass")));

        assertEquals(expired.getMessage(), unknown.getMessage());
    }

    private void issueCode(User user, String code) {
        user.setPasswordResetCode(passwordEncoder.encode(code));
        user.setPasswordResetExpiresAt(LocalDateTime.now().plusMinutes(10));
        user.setPasswordResetAttempts(0);
        userRepository.saveAndFlush(user);
    }

    private User createUser(String name) {
        Role role = roleRepository.findByName(RoleName.ROLE_USER).orElseThrow();
        Set<Role> roles = new HashSet<>();
        roles.add(role);
        return userRepository.saveAndFlush(User.builder()
                .username(name)
                .email(name + "@example.com")
                .password(passwordEncoder.encode("original-pass"))
                .firstName("Test")
                .lastName("User")
                .roles(roles)
                .build());
    }
}
