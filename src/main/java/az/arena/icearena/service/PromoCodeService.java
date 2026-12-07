package az.arena.icearena.service;

import az.arena.icearena.dto.CreatePromoCodeRequest;
import az.arena.icearena.dto.PromoCodeDto;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.PromoCode;
import az.arena.icearena.entity.PromoType;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.exception.TooManyRequestsException;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.PromoCodeRepository;
import az.arena.icearena.repository.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin tərəfindən yaradılan promo kodlar.
 *
 * <p>İstifadə sayı ayrıca sayğacda saxlanmır, ödənişlərdən (PENDING və SUCCESS) hesablanır: tərk edilmiş
 * (FAILED) və ya geri qaytarılmış (REFUNDED) sifarişlər limiti avtomatik azad edir.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PromoCodeService {

    private static final List<PaymentStatus> COUNTED_STATUSES =
            List.of(PaymentStatus.PENDING, PaymentStatus.SUCCESS);
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{2,39}$");
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_FIXED_AMOUNT = new BigDecimal("10000");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /** Promo kodları təxmin etməyə qarşı: bir istifadəçi 10 dəqiqədə ən çox bu qədər səhv cəhd edə bilər. */
    private static final int MAX_FAILED_ATTEMPTS = 10;
    private static final long FAILURE_WINDOW_MS = 10 * 60_000L;

    private final PromoCodeRepository promoCodeRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;

    private final ConcurrentHashMap<String, Deque<Long>> failedAttempts = new ConcurrentHashMap<>();

    // ───────────────────────── Müştəri tərəfi ─────────────────────────

    /**
     * Kodu istifadəçi üçün yoxlayır: mövcudluq, aktivlik, tarix aralığı, ümumi və şəxsi limit.
     * Etibarsızdırsa Azərbaycan dilində izahlı {@link BadRequestException} atır.
     */
    @Transactional(readOnly = true)
    public PromoCode requireUsable(String rawCode, String username) {
        String code = normalize(rawCode);
        if (code.isEmpty()) {
            throw new BadRequestException("Promo kodu daxil edin.");
        }
        assertNotThrottled(username);
        try {
            return validate(code, username);
        } catch (BadRequestException ex) {
            recordFailure(username);
            throw ex;
        }
    }

    private PromoCode validate(String code, String username) {
        PromoCode promo = promoCodeRepository.findByCodeIgnoreCase(code)
                .filter(p -> Boolean.TRUE.equals(p.getActive()))
                .orElseThrow(() -> new BadRequestException("Promo kod tapılmadı və ya aktiv deyil."));
        LocalDate today = LocalDate.now();
        if (promo.getValidFrom() != null && today.isBefore(promo.getValidFrom())) {
            throw new BadRequestException("Bu promo kod hələ aktiv deyil ("
                    + promo.getValidFrom().format(DATE_FORMAT) + " tarixindən keçərlidir).");
        }
        if (promo.getValidUntil() != null && today.isAfter(promo.getValidUntil())) {
            throw new BadRequestException("Bu promo kodun müddəti bitib.");
        }
        if (promo.getMaxUses() != null
                && paymentRepository.countByPromoCodeIgnoreCaseAndStatusIn(promo.getCode(), COUNTED_STATUSES)
                >= promo.getMaxUses()) {
            throw new BadRequestException("Bu promo kodun istifadə limiti bitib.");
        }
        if (promo.getMaxUsesPerUser() != null && username != null) {
            Long userId = userRepository.findByUsername(username).map(User::getId).orElse(null);
            if (userId != null
                    && paymentRepository.countByPromoCodeIgnoreCaseAndUserIdAndStatusIn(
                    promo.getCode(), userId, COUNTED_STATUSES) >= promo.getMaxUsesPerUser()) {
                throw new BadRequestException("Bu promo kodu artıq istifadə etmisiniz.");
            }
        }
        return promo;
    }

    /** Verilmiş sifariş məbləği üçün promo endirimi (heç vaxt məbləğdən çox olmur). */
    public BigDecimal discountFor(PromoCode promo, BigDecimal orderTotal) {
        BigDecimal total = orderTotal == null ? BigDecimal.ZERO : orderTotal;
        BigDecimal amount = promo.getType() == PromoType.PERCENT
                ? total.multiply(promo.getDiscountValue()).divide(HUNDRED, 2, RoundingMode.HALF_UP)
                : promo.getDiscountValue();
        return amount.setScale(2, RoundingMode.HALF_UP).min(total).max(BigDecimal.ZERO);
    }

    /** İnsan oxuyan qısa təsvir: "15%" və ya "5.00 AZN". */
    public String describeValue(PromoCode promo) {
        return promo.getType() == PromoType.PERCENT
                ? promo.getDiscountValue().stripTrailingZeros().toPlainString() + "%"
                : promo.getDiscountValue().setScale(2, RoundingMode.HALF_UP).toPlainString() + " AZN";
    }

    /**
     * Ödəniş yaradılarkən çağırılır: eyni promo kodun limitinin paralel sifarişlərlə aşılmaması üçün
     * kodun sətrini cari əməliyyat bitənədək kilidləyir.
     */
    @Transactional
    public void lockForUpdate(String rawCode) {
        String code = normalize(rawCode);
        if (!code.isEmpty()) {
            promoCodeRepository.findByCodeForUpdate(code);
        }
    }

    // ───────────────────────── Admin tərəfi ─────────────────────────

    @Transactional(readOnly = true)
    public List<PromoCodeDto> list() {
        return promoCodeRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt", "id")).stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public PromoCodeDto create(CreatePromoCodeRequest request, String adminUsername) {
        String code = normalize(request.getCode());
        if (code.isEmpty()) {
            code = generateUniqueCode();
        } else {
            if (!CODE_PATTERN.matcher(code).matches()) {
                throw new BadRequestException(
                        "Promo kod 3-40 simvol olmalı və yalnız hərf, rəqəm, \"-\" və \"_\" ehtiva etməlidir.");
            }
            if (promoCodeRepository.existsByCodeIgnoreCase(code)) {
                throw new BadRequestException("Bu promo kod artıq mövcuddur.");
            }
        }

        BigDecimal value = request.getDiscountValue().setScale(2, RoundingMode.HALF_UP);
        if (request.getType() == PromoType.PERCENT) {
            if (value.compareTo(BigDecimal.ZERO) <= 0 || value.compareTo(HUNDRED) > 0) {
                throw new BadRequestException("Faiz 0-dan böyük və 100-dən çox olmayan olmalıdır.");
            }
        } else if (value.compareTo(BigDecimal.ZERO) <= 0 || value.compareTo(MAX_FIXED_AMOUNT) > 0) {
            throw new BadRequestException("Sabit endirim məbləği 0-dan böyük olmalıdır.");
        }
        if (request.getMaxUses() != null && (request.getMaxUses() < 1 || request.getMaxUses() > 1_000_000)) {
            throw new BadRequestException("Ümumi istifadə limiti 1-dən az ola bilməz.");
        }
        if (request.getMaxUsesPerUser() != null
                && (request.getMaxUsesPerUser() < 1 || request.getMaxUsesPerUser() > 1000)) {
            throw new BadRequestException("Bir istifadəçi üçün limit 1-dən az ola bilməz.");
        }
        LocalDate from = request.getValidFrom();
        LocalDate until = request.getValidUntil();
        if (from != null && until != null && from.isAfter(until)) {
            throw new BadRequestException("Başlama tarixi bitmə tarixindən sonra ola bilməz.");
        }
        if (until != null && until.isBefore(LocalDate.now())) {
            throw new BadRequestException("Bitmə tarixi keçmişdə ola bilməz.");
        }

        PromoCode saved = promoCodeRepository.save(PromoCode.builder()
                .code(code)
                .description(blankToNull(request.getDescription()))
                .type(request.getType())
                .discountValue(value)
                .maxUses(request.getMaxUses())
                .maxUsesPerUser(request.getMaxUsesPerUser())
                .validFrom(from)
                .validUntil(until)
                .active(true)
                .createdAt(LocalDateTime.now())
                .createdBy(adminUsername)
                .build());
        auditLogService.record(adminUsername, "PROMO_CREATED", "PROMO", saved.getCode(),
                "Promo kod yaradıldı: " + describeValue(saved)
                        + (saved.getMaxUses() == null ? "" : ", limit " + saved.getMaxUses()));
        return toDto(saved);
    }

    @Transactional
    public PromoCodeDto setActive(Long id, boolean active, String adminUsername) {
        PromoCode promo = promoCodeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Promo kod tapılmadı: " + id));
        promo.setActive(active);
        PromoCode saved = promoCodeRepository.save(promo);
        auditLogService.record(adminUsername, active ? "PROMO_ENABLED" : "PROMO_DISABLED", "PROMO",
                saved.getCode(), "Promo kod " + (active ? "aktivləşdirildi" : "deaktiv edildi"));
        return toDto(saved);
    }

    @Transactional
    public void delete(Long id, String adminUsername) {
        PromoCode promo = promoCodeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Promo kod tapılmadı: " + id));
        if (paymentRepository.countByPromoCodeIgnoreCase(promo.getCode()) > 0) {
            throw new BadRequestException(
                    "Bu promo kod artıq istifadə olunub, silmək olmaz. Əvəzinə deaktiv edin.");
        }
        promoCodeRepository.delete(promo);
        auditLogService.record(adminUsername, "PROMO_DELETED", "PROMO", promo.getCode(),
                "Promo kod silindi");
    }

    // ───────────────────────── Köməkçi metodlar ─────────────────────────

    private PromoCodeDto toDto(PromoCode promo) {
        long used = paymentRepository.countByPromoCodeIgnoreCaseAndStatusIn(promo.getCode(), COUNTED_STATUSES);
        BigDecimal given = paymentRepository.sumPromoDiscount(promo.getCode(), PaymentStatus.SUCCESS);
        return PromoCodeDto.builder()
                .id(promo.getId())
                .code(promo.getCode())
                .description(promo.getDescription())
                .type(promo.getType())
                .discountValue(promo.getDiscountValue())
                .maxUses(promo.getMaxUses())
                .maxUsesPerUser(promo.getMaxUsesPerUser())
                .validFrom(promo.getValidFrom())
                .validUntil(promo.getValidUntil())
                .active(promo.getActive())
                .createdAt(promo.getCreatedAt())
                .createdBy(promo.getCreatedBy())
                .usedCount(used)
                .totalDiscountGiven(given == null ? BigDecimal.ZERO : given)
                .status(statusOf(promo, used))
                .build();
    }

    private String statusOf(PromoCode promo, long used) {
        LocalDate today = LocalDate.now();
        if (!Boolean.TRUE.equals(promo.getActive())) {
            return "DISABLED";
        }
        if (promo.getValidFrom() != null && today.isBefore(promo.getValidFrom())) {
            return "SCHEDULED";
        }
        if (promo.getValidUntil() != null && today.isAfter(promo.getValidUntil())) {
            return "EXPIRED";
        }
        if (promo.getMaxUses() != null && used >= promo.getMaxUses()) {
            return "EXHAUSTED";
        }
        return "ACTIVE";
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder out = new StringBuilder("ICE-");
            for (int i = 0; i < 6; i++) {
                out.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            String candidate = out.toString();
            if (!promoCodeRepository.existsByCodeIgnoreCase(candidate)) {
                return candidate;
            }
        }
        throw new BadRequestException("Promo kod yaradıla bilmədi, yenidən cəhd edin.");
    }

    private String normalize(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void assertNotThrottled(String username) {
        if (username == null) {
            return;
        }
        Deque<Long> attempts = failedAttempts.get(username);
        if (attempts == null) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (attempts) {
            while (!attempts.isEmpty() && now - attempts.peekFirst() > FAILURE_WINDOW_MS) {
                attempts.pollFirst();
            }
            if (attempts.size() >= MAX_FAILED_ATTEMPTS) {
                throw new TooManyRequestsException(
                        "Çox sayda yanlış promo kod cəhdi. Bir neçə dəqiqə sonra yenidən cəhd edin.");
            }
        }
    }

    private void recordFailure(String username) {
        if (username == null) {
            return;
        }
        Deque<Long> attempts = failedAttempts.computeIfAbsent(username, k -> new ConcurrentLinkedDeque<>());
        synchronized (attempts) {
            attempts.addLast(System.currentTimeMillis());
        }
    }

    @Scheduled(fixedRate = 600_000)
    public void cleanupFailedAttempts() {
        long now = System.currentTimeMillis();
        failedAttempts.entrySet().removeIf(entry -> {
            Deque<Long> attempts = entry.getValue();
            synchronized (attempts) {
                while (!attempts.isEmpty() && now - attempts.peekFirst() > FAILURE_WINDOW_MS) {
                    attempts.pollFirst();
                }
                return attempts.isEmpty();
            }
        });
    }
}
