// File: src/main/java/az/arena/icearena/service/impl/AuthServiceImpl.java
package az.arena.icearena.service.impl;

import az.arena.icearena.config.JwtService;
import az.arena.icearena.dto.AuthenticationRequest;
import az.arena.icearena.dto.AuthenticationResponse;
import az.arena.icearena.dto.ForgotPasswordRequest;
import az.arena.icearena.dto.ForgotPasswordResponse;
import az.arena.icearena.dto.RegisterRequest;
import az.arena.icearena.dto.ResetPasswordRequest;
import az.arena.icearena.dto.customer.CustomerVerificationDto;
import az.arena.icearena.entity.Role;
import az.arena.icearena.entity.RoleName;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.repository.RoleRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.AuthService;
import az.arena.icearena.service.CustomerVerificationService;
import az.arena.icearena.service.EmailService;
import az.arena.icearena.service.EmailValidationService;
import az.arena.icearena.service.LoginAttemptService;
import org.springframework.security.core.AuthenticationException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthServiceImpl implements AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int RESET_CODE_TTL_MINUTES = 10;
    private static final int RESET_MAX_ATTEMPTS = 5;
    private static final int RESET_RESEND_COOLDOWN_SECONDS = 60;

    /** Lokal inkişaf: SMTP olmadıqda bərpa kodunu log-a yazır. Production-da false qalmalıdır. */
    @Value("${app.auth.log-reset-code:false}")
    private boolean logResetCode;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final CustomerVerificationService customerVerificationService;
    private final EmailValidationService emailValidationService;
    private final EmailService emailService;
    private final LoginAttemptService loginAttemptService;

    @Override
    @Transactional
    public AuthenticationResponse register(RegisterRequest request) {
        emailValidationService.validate(request.getEmail());
        String normalizedEmail = request.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new BadRequestException("Bu istifadəçi adı artıq mövcuddur.");
        }
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)
                || isCanonicalGmailUsed(normalizedEmail)) {
            throw new BadRequestException("Bu e-poçt ünvanı ilə artıq hesab mövcuddur.");
        }
        if (request.getPhoneNumber() == null || request.getPhoneNumber().isBlank()) {
            throw new BadRequestException("Telefon nömrəsi tələb olunur.");
        }
        String normalizedPhoneDigits = normalizePhoneDigits(request.getPhoneNumber());
        if (normalizedPhoneDigits.length() < 9) {
            throw new BadRequestException("Telefon nömrəsini düzgün daxil edin.");
        }
        boolean phoneUsed = userRepository.existsByPhoneNumber(request.getPhoneNumber().trim())
                || userRepository.existsByPhoneTail(
                normalizedPhoneDigits.substring(normalizedPhoneDigits.length() - 9), -1L);
        if (phoneUsed) {
            throw new BadRequestException("Bu telefon nömrəsi ilə artıq hesab mövcuddur.");
        }
        String storedPhone = normalizedPhoneDigits.length() == 12 && normalizedPhoneDigits.startsWith("994")
                ? "+" + normalizedPhoneDigits
                : request.getPhoneNumber().trim();

        Role userRole = roleRepository.findByName(RoleName.ROLE_USER)
                .orElseThrow(() -> new BadRequestException("Default role not found"));

        Set<Role> roles = new HashSet<>();
        roles.add(userRole);

        java.time.LocalDate dob = request.getDateOfBirth();
        if (dob != null) {
            if (dob.isAfter(java.time.LocalDate.now())) {
                throw new BadRequestException("Doğum tarixi gələcəkdə ola bilməz.");
            }
            int years = java.time.Period.between(dob, java.time.LocalDate.now()).getYears();
            if (years > 120) {
                throw new BadRequestException("Doğum tarixi düzgün deyil.");
            }
        }

        User user = User.builder()
                .username(request.getUsername().trim())
                .email(normalizedEmail)
                .password(passwordEncoder.encode(request.getPassword()))
                .firstName(request.getFirstName().trim())
                .lastName(request.getLastName().trim())
                .phoneNumber(storedPhone)
                .dateOfBirth(dob)
                .ageVerifiedAt(dob != null ? java.time.LocalDateTime.now() : null)
                .roles(roles)
                .build();

        userRepository.saveAndFlush(user);

        org.springframework.security.core.userdetails.User userDetails =
                new org.springframework.security.core.userdetails.User(
                        user.getUsername(),
                        user.getPassword(),
                        user.getRoles().stream()
                                .map(role -> role.getName().name())
                                .map(org.springframework.security.core.authority.SimpleGrantedAuthority::new)
                                .toList()
                );

        String jwtToken = jwtService.generateToken(userDetails);
        return response(user, jwtToken, "User registered successfully");
    }

    @Override
    public AuthenticationResponse authenticate(AuthenticationRequest request) {
        loginAttemptService.assertNotLocked(request.getUsername());
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(
                            request.getUsername(),
                            request.getPassword()
                    )
            );
        } catch (AuthenticationException ex) {
            loginAttemptService.recordFailure(request.getUsername());
            throw ex;
        }
        loginAttemptService.recordSuccess(request.getUsername());
        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new BadRequestException("User not found"));

        org.springframework.security.core.userdetails.User userDetails =
                new org.springframework.security.core.userdetails.User(
                        user.getUsername(),
                        user.getPassword(),
                        user.getRoles().stream()
                                .map(role -> role.getName().name())
                                .map(org.springframework.security.core.authority.SimpleGrantedAuthority::new)
                                .toList()
                );

        String jwtToken = jwtService.generateToken(userDetails);
        return response(user, jwtToken, "Authentication successful");
    }

    /**
     * Bərpa kodu yalnız e-poçtla göndərilir və cavabda qaytarılmır. Hesabın mövcud olub-olmadığı
     * da aşkar edilmir: tapılmadıqda belə eyni ümumi cavab verilir.
     */
    @Override
    @Transactional
    public ForgotPasswordResponse requestPasswordReset(ForgotPasswordRequest request) {
        requireEmailMethod(request.getMethod());
        String identifier = request.getIdentifier() == null ? "" : request.getIdentifier().trim();
        if (identifier.isEmpty()) {
            throw new BadRequestException("Zəhmət olmasa e-poçt ünvanınızı daxil edin.");
        }

        ForgotPasswordResponse generic = ForgotPasswordResponse.builder()
                .message("Bu e-poçt ünvanı ilə hesab mövcuddursa, təsdiq kodu ünvana göndərildi. "
                        + "Kod " + RESET_CODE_TTL_MINUTES + " dəqiqə etibarlıdır.")
                .method("EMAIL")
                .build();

        User user = userRepository.findFirstByEmailIgnoreCase(identifier).orElse(null);
        if (user == null) {
            return generic;
        }

        LocalDateTime now = LocalDateTime.now();
        // Eyni hesaba qısa müddətdə təkrar kod göndərilməsinin (e-poçt spamının) qarşısını alır.
        if (user.getPasswordResetExpiresAt() != null
                && user.getPasswordResetExpiresAt().isAfter(
                now.plusMinutes(RESET_CODE_TTL_MINUTES).minusSeconds(RESET_RESEND_COOLDOWN_SECONDS))) {
            return generic;
        }

        String code = String.format("%06d", 100000 + RANDOM.nextInt(900000));
        user.setPasswordResetCode(passwordEncoder.encode(code));
        user.setPasswordResetExpiresAt(now.plusMinutes(RESET_CODE_TTL_MINUTES));
        user.setPasswordResetAttempts(0);
        userRepository.saveAndFlush(user);

        log.info("Şifrə bərpa kodu yaradıldı: user={}", user.getUsername());
        if (logResetCode && !emailService.isSmtpConfigured()) {
            // Yalnız lokal inkişaf üçün (app.auth.log-reset-code=true). Production-da heç vaxt aktiv olmamalıdır.
            log.warn("[DEV] Şifrə bərpa kodu: user={}, code={}", user.getUsername(), code);
        }

        String fullName = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        emailService.sendPasswordResetCode(
                user.getEmail(),
                fullName.isEmpty() ? user.getUsername() : fullName,
                code
        );
        return generic;
    }

    @Override
    @Transactional(noRollbackFor = BadRequestException.class)
    public AuthenticationResponse resetPassword(ResetPasswordRequest request) {
        requireEmailMethod(request.getMethod());
        String identifier = request.getIdentifier() == null ? "" : request.getIdentifier().trim();
        String code = request.getCode() == null ? "" : request.getCode().trim();
        String newPassword = request.getNewPassword() == null ? "" : request.getNewPassword();

        if (newPassword.length() < 6) {
            throw new BadRequestException("Yeni şifrə ən azı 6 simvoldan ibarət olmalıdır.");
        }

        // Bütün uğursuzluq hallarında eyni mesaj: hesabın mövcudluğu və kodun nə vaxt bitdiyi bilinməsin.
        User user = userRepository.findFirstByEmailIgnoreCase(identifier)
                .orElseThrow(AuthServiceImpl::invalidResetCode);
        if (user.getPasswordResetCode() == null
                || user.getPasswordResetExpiresAt() == null
                || user.getPasswordResetExpiresAt().isBefore(LocalDateTime.now())) {
            throw invalidResetCode();
        }

        int attempts = user.getPasswordResetAttempts() == null ? 0 : user.getPasswordResetAttempts();
        if (attempts >= RESET_MAX_ATTEMPTS) {
            clearResetCode(user);
            userRepository.saveAndFlush(user);
            throw invalidResetCode();
        }
        if (!passwordEncoder.matches(code, user.getPasswordResetCode())) {
            attempts++;
            if (attempts >= RESET_MAX_ATTEMPTS) {
                clearResetCode(user);
            } else {
                user.setPasswordResetAttempts(attempts);
            }
            userRepository.saveAndFlush(user);
            throw invalidResetCode();
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        clearResetCode(user);
        userRepository.saveAndFlush(user);

        org.springframework.security.core.userdetails.User userDetails =
                new org.springframework.security.core.userdetails.User(
                        user.getUsername(),
                        user.getPassword(),
                        user.getRoles().stream()
                                .map(role -> role.getName().name())
                                .map(org.springframework.security.core.authority.SimpleGrantedAuthority::new)
                                .toList()
                );

        String jwtToken = jwtService.generateToken(userDetails);
        return response(user, jwtToken, "Şifrəniz uğurla yeniləndi.");
    }

    /** SMS göndərişi hələ qurulmayıb; bərpa kodu yalnız e-poçtla göndərilə bilər. */
    private void requireEmailMethod(String method) {
        if (method != null && "PHONE".equalsIgnoreCase(method.trim())) {
            throw new BadRequestException(
                    "SMS ilə bərpa hazırda mövcud deyil. Zəhmət olmasa e-poçt ilə bərpa edin.");
        }
    }

    private static BadRequestException invalidResetCode() {
        return new BadRequestException(
                "Təsdiq kodu yanlışdır və ya vaxtı bitib. Zəhmət olmasa yenidən kod göndərin.");
    }

    private void clearResetCode(User user) {
        user.setPasswordResetCode(null);
        user.setPasswordResetExpiresAt(null);
        user.setPasswordResetAttempts(null);
    }

    private AuthenticationResponse response(User user, String jwtToken, String message) {
        CustomerVerificationDto verification =
                customerVerificationService.getForUser(user.getUsername());

        return AuthenticationResponse.builder()
                .userId(user.getId())
                .token(jwtToken)
                .username(user.getUsername())
                .roles(roleNames(user))
                .message(message)
                .dateOfBirth(verification.getDateOfBirth())
                .age(verification.getAge())
                .ageVerified(verification.getAgeVerified())
                .isAdult(verification.getIsAdult())
                .identityConfirmed(verification.getIdentityConfirmed())
                .identityDocumentLast4(verification.getIdentityDocumentLast4())
                .build();
    }

    private Set<String> roleNames(User user) {
        return user.getRoles().stream()
                .map(role -> role.getName().name())
                .collect(java.util.stream.Collectors.toSet());
    }

    private boolean isCanonicalGmailUsed(String normalizedEmail) {
        String target = canonicalizeGmail(normalizedEmail);
        if (target == null) {
            return false;
        }
        return userRepository.findGmailUsers().stream()
                .map(User::getEmail)
                .map(this::canonicalizeGmail)
                .anyMatch(target::equals);
    }

    private String canonicalizeGmail(String email) {
        if (email == null) {
            return null;
        }
        String lower = email.trim().toLowerCase(java.util.Locale.ROOT);
        int at = lower.indexOf('@');
        if (at <= 0) {
            return null;
        }
        String local = lower.substring(0, at);
        String domain = lower.substring(at + 1);
        if (!"gmail.com".equals(domain) && !"googlemail.com".equals(domain)) {
            return null;
        }
        int plus = local.indexOf('+');
        if (plus >= 0) {
            local = local.substring(0, plus);
        }
        local = local.replace(".", "");
        return local + "@gmail.com";
    }

    private String normalizePhoneDigits(String raw) {
        if (raw == null) {
            return "";
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() == 10 && digits.startsWith("0")) {
            return "994" + digits.substring(1);
        }
        if (digits.length() == 9) {
            return "994" + digits;
        }
        return digits;
    }
}
