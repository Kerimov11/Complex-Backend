package az.arena.icearena.service;

import az.arena.icearena.dto.SessionAvailabilityDto;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.repository.UserRepository;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class ReservationService {

    /** Ödənilməmiş (PENDING) rezervasiya seans yerini bu müddət saxlayır. */
    public static final int PENDING_HOLD_MINUTES = 15;
    /** Bir istifadəçinin eyni anda saxlaya biləcəyi maksimum PENDING rezervasiya sayı. */
    public static final int MAX_PENDING_PER_USER = 100;

    private static final Pattern VOUCHER_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{3,99}$");
    private static final String VOUCHER_ALPHABET = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom VOUCHER_RANDOM = new SecureRandom();

    private final PaymentRepository paymentRepository;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final SkateRepository skateRepository;
    private final SessionTimeService sessionTimeService;
    private final ReservationActivationService reservationActivationService;
    private final CustomerVerificationService customerVerificationService;

    /** Köhnə çağırışlar üçün uyğunluq. */
    @Transactional
    public Reservation createReservation(Long userId, Long sessionId, Long skateId) {
        return createReservation(userId, sessionId, skateId, null, 60, null, false);
    }

    @Transactional
    public Reservation createReservation(Long userId,
                                         Long sessionId,
                                         Long skateId,
                                         LocalTime entryTime,
                                         Integer durationMinutes,
                                         String username,
                                         boolean admin) {
        return createReservation(userId, sessionId, skateId, entryTime,
                durationMinutes, username, admin, null);
    }

    @Transactional
    public Reservation createReservation(Long userId,
                                         Long sessionId,
                                         Long skateId,
                                         LocalTime entryTime,
                                         Integer durationMinutes,
                                         String username,
                                         boolean admin,
                                         String voucherCode) {
        return createReservation(userId, sessionId, skateId, entryTime,
                durationMinutes, username, admin, voucherCode, null, null);
    }

    @Transactional
    public Reservation createReservation(Long userId,
                                         Long sessionId,
                                         Long skateId,
                                         LocalTime entryTime,
                                         Integer durationMinutes,
                                         String username,
                                         boolean admin,
                                         String voucherCode,
                                         String participantName,
                                         Integer participantAge) {
        if (participantAge != null && (participantAge < 4 || participantAge > 120)) {
            throw new BadRequestException("İştirakçının yaşı 4 ilə 120 arasında olmalıdır.");
        }
        User user = resolveUser(userId, username, admin);
        boolean customerFlow = username != null && !admin;
        if (customerFlow) {
            customerVerificationService.requireTicketPurchaseEligibility(user);
            if (reservationRepository.countByUserIdAndStatus(user.getId(), Reservation.Status.PENDING)
                    >= MAX_PENDING_PER_USER) {
                throw new BadRequestException(
                        "Çox sayda ödənilməmiş rezervasiyanız var. Zəhmət olmasa əvvəlcə onları tamamlayın "
                                + "və ya bir neçə dəqiqə gözləyin.");
            }
        }
        String voucher = resolveVoucherCode(voucherCode, user);
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Seans tapılmadı: " + sessionId));
        Skate skate = skateRepository.findById(skateId)
                .orElseThrow(() -> new ResourceNotFoundException("Konki tapılmadı: " + skateId));

        if (Boolean.TRUE.equals(session.getBlocked())) {
            throw new BadRequestException("Bu seans hazırda bloklanıb.");
        }
        if (session.getAvailableTickets() != null && session.getAvailableTickets() <= 0) {
            throw new BadRequestException("Bu seans üçün boş bilet yeri qalmayıb.");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalTime effectiveEntry = resolveEntryTime(session, entryTime, now);
        int duration = normalizeDuration(durationMinutes);
        if (customerFlow) {
            enforceSalesWindow(session, effectiveEntry, duration, now);
        }

        if (session.getAvailableTickets() != null) {
            session.setAvailableTickets(session.getAvailableTickets() - 1);
            sessionRepository.save(session);
        }

        Reservation reservation = Reservation.builder()
                .user(user)
                .session(session)
                .skate(skate)
                .status(Reservation.Status.PENDING)
                .createdAt(now)
                .entryTime(effectiveEntry)
                .durationMinutes(duration)
                .reservationExtensionCount(0)
                .skateStockDeducted(false)
                .voucherCode(voucher)
                .participantName(normalizeParticipantName(participantName))
                .participantAge(participantAge)
                .build();

        return reservationRepository.save(reservation);
    }

    @Transactional
    public Reservation extendReservation(Long reservationId) {
        return extendReservation(reservationId, null, true);
    }

    /**
     * Köhnə `/extend` endpointi artıq konki rezervasiyasını əl ilə
     * aktivləşdirir. Stok yalnız bu çağırışda çıxılır.
     */
    @Transactional
    public Reservation extendReservation(Long reservationId, String username, boolean admin) {
        List<Reservation> activated = reservationActivationService
                .activateReservation(reservationId, username, admin);
        return activated.isEmpty()
                ? getOwnedReservation(reservationId, username, admin)
                : activated.get(0);
    }

    @Transactional(readOnly = true)
    public Reservation getReservation(Long reservationId) {
        return reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Rezervasiya tapılmadı: " + reservationId));
    }

    @Transactional(readOnly = true)
    public Reservation getReservation(Long reservationId, String username, boolean admin) {
        return getOwnedReservation(reservationId, username, admin);
    }

    /** Frontend çoxnəfərli sifarişin bir hissəsi uğursuz olduqda çağırır. */
    @Transactional
    public Reservation cancelReservation(Long reservationId) {
        return cancelReservationInternal(reservationId);
    }

    @Transactional
    public Reservation cancelReservation(Long reservationId, String username, boolean admin) {
        Reservation reservation = getOwnedReservation(reservationId, username, admin);
        return cancelReservationInternal(reservation);
    }

    /**
     * Ödəniş uğursuz olduqda bütün rezervasiyaları ləğv edir və stoku qaytarır.
     * Artıq ləğv edilmiş rezervasiya təkrar stok artırmır (idempotent).
     */
    @Transactional
    public void cancelReservations(Collection<Long> reservationIds) {
        if (reservationIds == null) {
            return;
        }
        for (Long id : reservationIds) {
            if (id == null) {
                continue;
            }
            reservationRepository.findById(id).ifPresent(r -> {
                if (r.getCheckedInAt() == null && r.getSkateHandedOutAt() == null) {
                    cancelReservationInternal(r);
                }
            });
        }
    }

    /** Ödəniş uğurlu olduqda rezervasiyaları təsdiqlənmiş statusuna keçirir. */
    @Transactional
    public void confirmReservations(Collection<Long> reservationIds) {
        if (reservationIds == null) {
            return;
        }
        for (Long id : reservationIds) {
            if (id == null) {
                continue;
            }
            reservationRepository.findById(id).ifPresent(reservation -> {
                if (reservation.getStatus() == Reservation.Status.PENDING) {
                    reservation.setStatus(Reservation.Status.CONFIRMED);
                    reservationRepository.save(reservation);
                }
            });
        }
    }

    private Reservation cancelReservationInternal(Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Rezervasiya tapılmadı: " + reservationId));
        return cancelReservationInternal(reservation);
    }

    private Reservation cancelReservationInternal(Reservation reservation) {
        if (reservation.getCheckedInAt() != null || reservation.getSkateHandedOutAt() != null) {
            throw new BadRequestException(
                    "Konkisi təhvil verilmiş və ya turniketdə istifadə olunmuş rezervasiya ləğv edilə bilməz.");
        }
        if (reservation.getStatus() == Reservation.Status.CANCELLED) {
            return reservation;
        }
        if (reservation.getStatus() == Reservation.Status.PENDING
                || reservation.getStatus() == Reservation.Status.CONFIRMED) {
            if (Boolean.TRUE.equals(reservation.getSkateStockDeducted())
                    && reservation.getSkateHandedOutAt() == null
                    && reservation.getSkateReturnedAt() == null) {
                Skate ref = reservation.getSkate();
                if (ref != null && ref.getId() != null) {
                    Skate skate = skateRepository.findByIdForUpdate(ref.getId()).orElse(ref);
                    int total = skate.getTotalQuantity() == null
                            ? Integer.MAX_VALUE
                            : skate.getTotalQuantity();
                    int damaged = skate.getDamagedQuantity() == null
                            ? 0
                            : skate.getDamagedQuantity();
                    int maxAvailable = total == Integer.MAX_VALUE
                            ? Integer.MAX_VALUE
                            : Math.max(0, total - damaged);
                    int available = skate.getAvailableQuantity() == null
                            ? 0
                            : skate.getAvailableQuantity();
                    skate.setAvailableQuantity(Math.min(maxAvailable, available + 1));
                    skateRepository.save(skate);
                }
            }

            Session sessionRef = reservation.getSession();
            if (sessionRef != null && sessionRef.getId() != null) {
                Session session = sessionRepository.findByIdForUpdate(sessionRef.getId()).orElse(sessionRef);
                int max = session.getMaxTicketLimit() == null
                        ? Integer.MAX_VALUE
                        : session.getMaxTicketLimit();
                int available = session.getAvailableTickets() == null
                        ? 0
                        : session.getAvailableTickets();
                session.setAvailableTickets(Math.min(max, available + 1));
                sessionRepository.save(session);
            }
        }

        reservation.setStatus(Reservation.Status.CANCELLED);
        reservation.setTimerExpiresAt(null);
        reservation.setSkateStockDeducted(false);
        reservation.setSkateReservedAt(null);
        reservation.setSkateReservedBy(null);
        return reservationRepository.save(reservation);
    }

    private Reservation getOwnedReservation(Long reservationId, String username, boolean admin) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Rezervasiya tapılmadı: " + reservationId));
        if (username != null
                && !admin
                && (reservation.getUser() == null
                || !username.equals(reservation.getUser().getUsername()))) {
            throw new AccessDeniedException("Bu rezervasiya sizə aid deyil.");
        }
        return reservation;
    }

    private User resolveUser(Long userId, String username, boolean admin) {
        if (username == null) {
            return userRepository.findById(userId)
                    .orElseThrow(() -> new ResourceNotFoundException("İstifadəçi tapılmadı: " + userId));
        }

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("İstifadəçi tapılmadı: " + username));
        if (userId != null && !user.getId().equals(userId) && !admin) {
            throw new AccessDeniedException("Başqa istifadəçi adına rezervasiya yaratmaq olmaz.");
        }
        return user;
    }

    private LocalTime resolveEntryTime(Session session, LocalTime entryTime, LocalDateTime now) {
        if (entryTime != null) {
            return entryTime;
        }
        LocalDate today = now.toLocalDate();
        if (session.getSessionDate().equals(today)) {
            if (now.toLocalTime().isBefore(session.getStartTime())) {
                return session.getStartTime();
            }
            if (now.toLocalTime().isAfter(session.getEndTime())) {
                return session.getEndTime();
            }
            return now.toLocalTime();
        }
        return session.getStartTime();
    }

    private int normalizeDuration(Integer duration) {
        if (duration == null) {
            return 60;
        }
        if (duration != 30 && duration != 60) {
            throw new BadRequestException("Bilet müddəti yalnız 30 və ya 60 dəqiqə ola bilər.");
        }
        return duration;
    }

    private String normalizeVoucherCode(String voucherCode) {
        if (voucherCode == null) {
            return null;
        }
        String trimmed = voucherCode.trim();
        return trimmed.isEmpty() ? null : trimmed.substring(0, Math.min(100, trimmed.length()));
    }

    /**
     * Bilet kodunu müəyyən edir. Frontend kodu özü göndərir (bir sifarişin bütün nəfərləri eyni kodu paylaşır);
     * göndərilməyibsə server təsadüfi kod yaradır ki, hər rezervasiyanın təxmin edilməyən kodu olsun.
     * Kod başqa istifadəçinin sifarişinə aiddirsə rədd edilir (başqasının qrupuna qoşulmaq və ya
     * onun biletini poza bilməmək üçün).
     */
    private String resolveVoucherCode(String voucherCode, User owner) {
        String normalized = normalizeVoucherCode(voucherCode);
        if (normalized == null) {
            return generateVoucherCode();
        }
        if (!VOUCHER_PATTERN.matcher(normalized).matches()) {
            throw new BadRequestException("Bilet kodunun formatı düzgün deyil.");
        }
        boolean usedByAnotherUser = reservationRepository.findByVoucherCodeIgnoreCase(normalized).stream()
                .anyMatch(existing -> existing.getUser() == null
                        || owner == null
                        || !existing.getUser().getId().equals(owner.getId()));
        if (usedByAnotherUser) {
            throw new BadRequestException("Bu bilet kodu artıq istifadə olunub. Zəhmət olmasa yenidən cəhd edin.");
        }
        return normalized;
    }

    private String generateVoucherCode() {
        return "SAV-" + randomChars(3) + "-" + randomChars(4);
    }

    private String randomChars(int length) {
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            out.append(VOUCHER_ALPHABET.charAt(VOUCHER_RANDOM.nextInt(VOUCHER_ALPHABET.length())));
        }
        return out.toString();
    }

    /**
     * Satış qaydalarını serverdə tətbiq edir (əvvəllər yalnız frontend yoxlayırdı): keçmiş tarix,
     * seansdan kənar vaxt, bağlanışa 30 dəqiqədən az qalma və seçilmiş müddətin sığmaması.
     * Müştəri ödəniş formasını doldurana qədər vaxt keçibsə, qalan vaxt hazırkı andan hesablanır.
     */
    private void enforceSalesWindow(Session session, LocalTime entry, int duration, LocalDateTime now) {
        LocalTime gateStart = entry;
        if (session.getSessionDate() != null
                && session.getSessionDate().equals(now.toLocalDate())
                && now.toLocalTime().isAfter(gateStart)) {
            gateStart = now.toLocalTime();
        }
        SessionAvailabilityDto availability =
                sessionTimeService.evaluate(session, gateStart, duration, now);
        if (!Boolean.TRUE.equals(availability.getSalesOpen())
                || !Boolean.TRUE.equals(availability.getRequestedDurationAvailable())) {
            throw new BadRequestException(availability.getMessage());
        }
    }

    /**
     * Ödənişi tamamlanmayan (tərk edilmiş) sifarişlər seans yerini əbədi tutmasın deyə
     * {@value #PENDING_HOLD_MINUTES} dəqiqədən köhnə PENDING rezervasiyalar ləğv edilir, yeri qaytarılır
     * və onlara bağlı PENDING ödənişlər FAILED olur.
     */
    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireAbandonedReservations() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(PENDING_HOLD_MINUTES);
        List<Reservation> stale = reservationRepository
                .findByStatusAndCreatedAtBefore(Reservation.Status.PENDING, cutoff);
        for (Reservation reservation : stale) {
            cancelReservationInternal(reservation);
        }
        int failedPayments = 0;
        for (Payment payment : paymentRepository
                .findByStatusAndPaymentDateBefore(PaymentStatus.PENDING, cutoff)) {
            if (payment.getReservationIds() == null || payment.getReservationIds().isBlank()) {
                continue; // köhnə (reservasiyasız) ödənişlərə toxunmuruq
            }
            payment.setStatus(PaymentStatus.FAILED);
            payment.setCompletionDate(LocalDateTime.now());
            paymentRepository.save(payment);
            failedPayments++;
        }
        if (!stale.isEmpty() || failedPayments > 0) {
            log.info("Tərk edilmiş sifarişlər təmizləndi: {} rezervasiya ləğv, {} ödəniş FAILED.",
                    stale.size(), failedPayments);
        }
    }

    private String normalizeParticipantName(String participantName) {
        if (participantName == null) {
            return null;
        }
        String trimmed = participantName.trim();
        return trimmed.isEmpty() ? null : trimmed.substring(0, Math.min(100, trimmed.length()));
    }
}
