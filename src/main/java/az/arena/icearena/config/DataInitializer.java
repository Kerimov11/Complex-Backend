// File: src/main/java/az/arena/icearena/config/DataInitializer.java
package az.arena.icearena.config;

import az.arena.icearena.entity.DiscountRule;
import az.arena.icearena.entity.DiscountType;
import az.arena.icearena.entity.Role;
import az.arena.icearena.entity.RoleName;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.ShiftSlot;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.entity.User;
import az.arena.icearena.repository.DiscountRuleRepository;
import az.arena.icearena.repository.RoleRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.ShiftSlotRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.repository.UserRepository;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import az.arena.icearena.service.SessionScheduleService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Tətbiq ilk dəfə işə düşəndə zəruri məlumatları yaradır:
 *  - rollar (ROLE_USER, ROLE_ADMIN)  -> "Default role not found" xətasının həlli
 *  - demo istifadəçi (userId = 1)
 *  - demo seanslar (sessionId = 1) və konkilər (skateId = 1)
 *
 * H2 in-memory + ddl-auto=create-drop olduğu üçün hər startda bazа sıfırdan qurulur,
 * ona görə bu initializer hər dəfə işləyir. Mövcud məlumat varsa təkrar yazmır.
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class DataInitializer {

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final ShiftSlotRepository shiftSlotRepository;
    private final SkateRepository skateRepository;
    private final DiscountRuleRepository discountRuleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final SessionScheduleService sessionScheduleService;

    /**
     * Məlum parolları olan demo/admin/əməkdaş hesablarını yaradır. YALNIZ lokal inkişaf və testlər üçün
     * (dev profili və ya SEED_DEMO_USERS=true). Production-da false qalmalıdır.
     */
    @Value("${app.seed.demo-users:false}")
    private boolean seedDemoUsers;

    /** İlk admin hesabı: bazada admin yoxdursa və ADMIN_PASSWORD verilibsə yaradılır. */
    @Value("${app.bootstrap.admin.username:admin}")
    private String bootstrapAdminUsername;

    @Value("${app.bootstrap.admin.email:}")
    private String bootstrapAdminEmail;

    @Value("${app.bootstrap.admin.password:}")
    private String bootstrapAdminPassword;

    /** Əvvəlki versiyalarda seed edilən hesablar və onların məlum parolları. */
    private static final java.util.Map<String, String> KNOWN_DEFAULT_PASSWORDS = java.util.Map.of(
            "admin", "admin123",
            "demo", "demo123",
            "cashier", "cashier123",
            "volunteer", "volunteer123",
            "coordinator", "coordinator123"
    );

    @Bean
    public CommandLineRunner seedDatabase() {
        return args -> {
            migratePaymentStatusColumn();
            seedRoles();
            if (seedDemoUsers) {
                log.warn("DEMO İSTİFADƏÇİLƏR AKTİVDİR (app.seed.demo-users=true): məlum parollu hesablar yaradılır. "
                        + "Bu rejim production üçün DEYİL.");
                seedDemoUser();
                seedAdminUser();
                seedStaffUsers();
            } else {
                seedBootstrapAdmin();
            }
            warnAboutKnownDefaultPasswords();
            // Seanslar və növbə slotları hər başlanğıcda (və hər gecə) irəliyə uzadılır.
            sessionScheduleService.ensureUpcomingSessions();
            sessionScheduleService.ensureUpcomingShiftSlots();
            seedSkates();
            seedDiscountRules();
            log.info("Data initializer completed: roles={}, users={}, sessions={}, shiftSlots={}, skates={}, discounts={}",
                    roleRepository.count(), userRepository.count(),
                    sessionRepository.count(), shiftSlotRepository.count(),
                    skateRepository.count(), discountRuleRepository.count());
        };
    }

    private void migratePaymentStatusColumn() {
        try {
            jdbcTemplate.execute("ALTER TABLE payments DROP CONSTRAINT IF EXISTS payments_status_check");
        } catch (Exception ignored) {
        }
        try {
            jdbcTemplate.execute("ALTER TABLE payments ALTER COLUMN status TYPE VARCHAR(20)");
        } catch (Exception ignored) {
            try {
                jdbcTemplate.execute("ALTER TABLE payments ALTER COLUMN status VARCHAR(20)");
            } catch (Exception ignored2) {
            }
        }
        widenColumn("users", "identity_document_number", 255);
        widenColumn("users", "fin_code", 255);
        // Bərpa kodu artıq BCrypt hash kimi saxlanılır (60 simvol).
        widenColumn("users", "password_reset_code", 100);
        initVersionColumn("skates");
        initVersionColumn("sessions");
    }

    private void initVersionColumn(String table) {
        try {
            jdbcTemplate.execute("UPDATE " + table + " SET version = 0 WHERE version IS NULL");
        } catch (Exception ignored) {
        }
    }

    private void widenColumn(String table, String column, int length) {
        try {
            jdbcTemplate.execute("ALTER TABLE " + table + " ALTER COLUMN " + column + " TYPE VARCHAR(" + length + ")");
        } catch (Exception ignored) {
            try {
                jdbcTemplate.execute("ALTER TABLE " + table + " ALTER COLUMN " + column + " VARCHAR(" + length + ")");
            } catch (Exception ignored2) {
            }
        }
    }

    private void seedRoles() {
        for (RoleName roleName : RoleName.values()) {
            if (roleRepository.findByName(roleName).isEmpty()) {
                roleRepository.save(Role.builder().name(roleName).build());
            }
        }
    }

    /**
     * Production üçün ilk admin: yalnız bazada heç bir ADMIN yoxdursa və ADMIN_PASSWORD
     * (app.bootstrap.admin.password) verilibsə yaradılır. Parol heç vaxt kodda və ya repoda saxlanmır.
     * Hesab artıq mövcuddursa toxunulmur (parol sıfırlanmır).
     */
    private void seedBootstrapAdmin() {
        boolean adminExists = userRepository.findAll().stream()
                .anyMatch(u -> u.getRoles().stream().anyMatch(r -> r.getName() == RoleName.ROLE_ADMIN));
        if (adminExists) {
            return;
        }
        String password = bootstrapAdminPassword == null ? "" : bootstrapAdminPassword;
        if (password.isBlank()) {
            log.warn("Bazada admin hesabı yoxdur. İlk admini yaratmaq üçün ADMIN_PASSWORD "
                    + "(və istəyə görə ADMIN_USERNAME, ADMIN_EMAIL) mühit dəyişənini təyin edib yenidən başladın.");
            return;
        }
        if (password.length() < 10) {
            log.error("ADMIN_PASSWORD ən azı 10 simvol olmalıdır — admin hesabı yaradılmadı.");
            return;
        }
        String username = bootstrapAdminUsername == null || bootstrapAdminUsername.isBlank()
                ? "admin" : bootstrapAdminUsername.trim();
        if (userRepository.existsByUsername(username)) {
            log.error("'{}' istifadəçi adı artıq mövcuddur, lakin admin deyil — ilk admin yaradılmadı. "
                    + "ADMIN_USERNAME ilə başqa ad seçin.", username);
            return;
        }
        String email = bootstrapAdminEmail == null || bootstrapAdminEmail.isBlank()
                ? username + "@icearena.az" : bootstrapAdminEmail.trim().toLowerCase(java.util.Locale.ROOT);

        Set<Role> roles = new HashSet<>();
        roles.add(roleRepository.findByName(RoleName.ROLE_USER)
                .orElseThrow(() -> new IllegalStateException("ROLE_USER seed olunmadı")));
        roles.add(roleRepository.findByName(RoleName.ROLE_ADMIN)
                .orElseThrow(() -> new IllegalStateException("ROLE_ADMIN seed olunmadı")));

        userRepository.save(User.builder()
                .username(username)
                .email(email)
                .password(passwordEncoder.encode(password))
                .firstName("Arena")
                .lastName("Admin")
                .roles(roles)
                .build());
        log.info("İlk admin hesabı yaradıldı: {}", username);
    }

    /**
     * Köhnə versiyalar məlum parollarla (admin123 və s.) hesab yaradırdı. Bazada hələ də belə hesab
     * varsa, açıq şəkildə xəbərdarlıq edir — parolu dərhal dəyişin və ya hesabı silin.
     */
    private void warnAboutKnownDefaultPasswords() {
        KNOWN_DEFAULT_PASSWORDS.forEach((username, knownPassword) ->
                userRepository.findByUsername(username)
                        .filter(user -> user.getPassword() != null
                                && passwordEncoder.matches(knownPassword, user.getPassword()))
                        .ifPresent(user -> {
                            if (seedDemoUsers) {
                                log.warn("Demo hesabı məlum parolla aktivdir: {}", username);
                            } else {
                                log.error("TƏHLÜKƏSİZLİK: '{}' hesabı hələ də məlum default parolla işləyir. "
                                        + "Parolu DƏRHAL dəyişin və ya hesabı silin.", username);
                            }
                        }));
    }

    private void seedDemoUser() {
        User existing = userRepository.findByUsername("demo").orElse(null);
        if (existing != null) {
            if (existing.getDateOfBirth() == null) {
                existing.setDateOfBirth(LocalDate.of(2006, 7, 25));
                existing.setAgeVerifiedAt(java.time.LocalDateTime.now());
                userRepository.save(existing);
            }
            return;
        }

        Role userRole = roleRepository.findByName(RoleName.ROLE_USER)
                .orElseThrow(() -> new IllegalStateException("ROLE_USER seed olunmadı"));

        Set<Role> roles = new HashSet<>();
        roles.add(userRole);

        User demo = User.builder()
                .username("demo")
                .email("demo@icearena.az")
                .password(passwordEncoder.encode("demo123"))
                .firstName("Demo")
                .lastName("User")
                .phoneNumber("+994501112233")
                .dateOfBirth(LocalDate.of(2006, 7, 25))
                .ageVerifiedAt(java.time.LocalDateTime.now())
                .roles(roles)
                .build();

        userRepository.save(demo);
    }

    private void seedAdminUser() {
        if (userRepository.existsByUsername("admin")) {
            return;
        }

        Role userRole = roleRepository.findByName(RoleName.ROLE_USER)
                .orElseThrow(() -> new IllegalStateException("ROLE_USER seed olunmadı"));
        Role adminRole = roleRepository.findByName(RoleName.ROLE_ADMIN)
                .orElseThrow(() -> new IllegalStateException("ROLE_ADMIN seed olunmadı"));

        Set<Role> roles = new HashSet<>();
        roles.add(userRole);
        roles.add(adminRole);

        User admin = User.builder()
                .username("admin")
                .email("admin@icearena.az")
                .password(passwordEncoder.encode("admin123"))
                .firstName("Arena")
                .lastName("Admin")
                .phoneNumber("+994501112244")
                .roles(roles)
                .build();

        userRepository.save(admin);
    }

    /**
     * Demo kassir və könüllü hesabları. Admin panelində bu rollar
     * UserManagement bölməsindən də təyin/ləğv edilə bilər.
     */
    private void seedStaffUsers() {
        seedStaffUser("cashier", "cashier@icearena.az", "cashier123",
                "Arena", "Kassir", "+994501112255",
                RoleName.ROLE_CASHIER);
        seedStaffUser("volunteer", "volunteer@icearena.az", "volunteer123",
                "Arena", "Könüllü", "+994501112266",
                RoleName.ROLE_VOLUNTEER);
        seedStaffUser("coordinator", "coordinator@icearena.az", "coordinator123",
                "Arena", "Koordinator", "+994501112277",
                RoleName.ROLE_COORDINATOR);
    }

    private void seedStaffUser(String username,
                               String email,
                               String password,
                               String firstName,
                               String lastName,
                               String phone,
                               RoleName staffRole) {
        if (userRepository.existsByUsername(username)) {
            return;
        }

        Role userRole = roleRepository.findByName(RoleName.ROLE_USER)
                .orElseThrow(() -> new IllegalStateException("ROLE_USER seed olunmadı"));
        Role role = roleRepository.findByName(staffRole)
                .orElseThrow(() -> new IllegalStateException(staffRole + " seed olunmadı"));

        Set<Role> roles = new HashSet<>();
        roles.add(userRole);
        roles.add(role);

        userRepository.save(User.builder()
                .username(username)
                .email(email)
                .password(passwordEncoder.encode(password))
                .firstName(firstName)
                .lastName(lastName)
                .phoneNumber(phone)
                .roles(roles)
                .build());
    }

    private static final int DEFAULT_SKATE_STOCK = 50;

    /** Tənzimlənən (ölçüsü dəyişdirilə bilən) konkilər: açar ölçü -> aralıq etiketi. */
    private static final java.util.Map<Integer, String> ADJUSTABLE_SKATES = new java.util.LinkedHashMap<>();
    static {
        ADJUSTABLE_SKATES.put(26, "26-32");
        ADJUSTABLE_SKATES.put(32, "32-36");
    }

    /**
     * Konki anbarı: 26-32 və 32-36 tənzimlənən konkilər (hər biri tək stok kimi),
     * 36-47 tək ölçülər. Bu struktur bir dəfə tətbiq olunur — hər ölçüdə stok 50 ədəd
     * edilir (hazırda istifadədə olan konkilər nəzərə alınır). Sonrakı startlarda admin
     * tərəfindən edilən stok dəyişiklikləri toxunulmaz qalır.
     */
    private void seedSkates() {
        boolean alreadyMigrated = skateRepository.findBySize(26)
                .map(s -> "26-32".equals(s.getLabel()))
                .orElse(false);
        if (alreadyMigrated) {
            return;
        }

        java.util.Map<Integer, String> desired = new java.util.LinkedHashMap<>(ADJUSTABLE_SKATES);
        for (int size = 36; size <= 47; size++) {
            desired.putIfAbsent(size, null);
        }

        desired.forEach((size, label) -> {
            Skate skate = skateRepository.findBySize(size).orElse(null);
            if (skate == null) {
                skateRepository.save(Skate.builder()
                        .size(size)
                        .label(label)
                        .totalQuantity(DEFAULT_SKATE_STOCK)
                        .availableQuantity(DEFAULT_SKATE_STOCK)
                        .damagedQuantity(0)
                        .build());
                return;
            }
            int total = skate.getTotalQuantity() == null ? 0 : skate.getTotalQuantity();
            int available = skate.getAvailableQuantity() == null ? 0 : skate.getAvailableQuantity();
            int inUse = Math.max(0, total - available);
            skate.setLabel(label);
            skate.setTotalQuantity(DEFAULT_SKATE_STOCK);
            skate.setAvailableQuantity(Math.max(0, DEFAULT_SKATE_STOCK - inUse));
            skate.setDamagedQuantity(0);
            skateRepository.save(skate);
        });
        log.info("Skate inventory migrated: 26-32, 32-36, 36-47 — {} pcs each", DEFAULT_SKATE_STOCK);
    }

    private void seedDiscountRules() {
        if (discountRuleRepository.count() > 0) {
            return;
        }

        List<DiscountRule> rules = List.of(
                rule(DiscountType.GROUP, "Qrup endirimi",
                        "10 nəfər və daha çox 1 saatlıq biletə avtomatik 20% endirim.",
                        new BigDecimal("20.00"), 10, null, 60),
                rule(DiscountType.FIVE_PLUS_ONE, "5+1 kampaniyası",
                        "Hər 6 nəfərdən 1-i pulsuzdur; 12 nəfər = 2 pulsuz.",
                        null, 6, 1, null),
                rule(DiscountType.STUDENT, "Tələbə endirimi",
                        "Həftəiçi 1 saatlıq biletə 20% endirim.",
                        new BigDecimal("20.00"), 1, null, 60),
                rule(DiscountType.FAMILY, "Ailə endirimi",
                        "2 nəfərdən başlayaraq 1 nəfər pulsuz.",
                        null, 2, 1, null),
                rule(DiscountType.PUSH30, "PUSH30",
                        "Premium paket sahibləri üçün 1 saatlıq 1 pulsuz giriş.",
                        null, 1, 1, 60),
                rule(DiscountType.QAZI, "Qazi güzəşti",
                        "İlk giriş pulsuz, 2-ci giriş 50% endirim.",
                        new BigDecimal("50.00"), 1, 1, 60),
                rule(DiscountType.SHAHEED, "Şəhid ailəsi",
                        "Təsdiqlənmiş şəhid ailəsi üçün pulsuz giriş.",
                        null, 1, 50, null),
                rule(DiscountType.SUNDAY_MORNING, "Bazar səhəri endirimi",
                        "Bazar günü 10:00–12:00 arası 1 saatlıq biletə 20% endirim.",
                        new BigDecimal("20.00"), 1, null, 60)
        );
        discountRuleRepository.saveAll(rules);
    }

    private DiscountRule rule(DiscountType type,
                              String title,
                              String description,
                              BigDecimal percent,
                              Integer minParticipants,
                              Integer freeTickets,
                              Integer durationMinutes) {
        return DiscountRule.builder()
                .type(type)
                .title(title)
                .description(description)
                .percent(percent)
                .minParticipants(minParticipants)
                .freeTickets(freeTickets)
                .durationMinutes(durationMinutes)
                .active(true)
                .build();
    }
}
