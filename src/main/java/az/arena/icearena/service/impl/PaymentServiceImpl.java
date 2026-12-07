package az.arena.icearena.service.impl;

import az.arena.icearena.dto.BookingPaymentRequest;
import az.arena.icearena.dto.DiscountBreakdownDto;
import az.arena.icearena.dto.DiscountRequest;
import az.arena.icearena.entity.DiscountType;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SkateRentalRepository;
import az.arena.icearena.repository.TicketRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.DiscountService;
import az.arena.icearena.service.EmailService;
import az.arena.icearena.service.PaymentService;
import az.arena.icearena.service.PromoCodeService;
import az.arena.icearena.service.RealtimeEventService;
import az.arena.icearena.service.ReservationService;
import az.arena.icearena.service.CustomerVerificationService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentServiceImpl implements PaymentService {

    /**
     * Hələlik real ödəniş provayderi yoxdur: istifadəçi öz ödənişini /pay ilə təsdiqləyir. Provayder
     * (webhook ilə processPayment) qoşulduqda bunu false edin — /pay bağlanır.
     */
    @Value("${app.payments.demo-gateway-enabled:true}")
    private boolean demoGatewayEnabled;

    private final PaymentRepository paymentRepository;
    private final TicketRepository ticketRepository;
    private final SkateRentalRepository skateRentalRepository;
    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationService reservationService;
    private final DiscountService discountService;
    private final PromoCodeService promoCodeService;
    private final CustomerVerificationService customerVerificationService;
    private final EmailService emailService;
    private final RealtimeEventService realtimeEventService;

    @Override
    @Transactional
    public Payment createPaymentForTicket(Long ticketId, BigDecimal amount) {
        Payment payment = Payment.builder()
                .transactionId(UUID.randomUUID().toString())
                .amount(amount)
                .status(PaymentStatus.PENDING)
                .paymentDate(LocalDateTime.now())
                .ticket(ticketRepository.findById(ticketId)
                        .orElseThrow(() -> new ResourceNotFoundException("Ticket not found")))
                .user(ticketRepository.findById(ticketId)
                        .orElseThrow(() -> new ResourceNotFoundException("Ticket not found")).getUser())
                .build();
        return paymentRepository.save(payment);
    }

    @Override
    @Transactional
    public Payment createPaymentForSkateRental(Long skateRentalId, BigDecimal amount) {
        Payment payment = Payment.builder()
                .transactionId(UUID.randomUUID().toString())
                .amount(amount)
                .status(PaymentStatus.PENDING)
                .paymentDate(LocalDateTime.now())
                .skateRental(skateRentalRepository.findById(skateRentalId)
                        .orElseThrow(() -> new ResourceNotFoundException("SkateRental not found")))
                .user(skateRentalRepository.findById(skateRentalId)
                        .orElseThrow(() -> new ResourceNotFoundException("SkateRental not found")).getUser())
                .build();
        return paymentRepository.save(payment);
    }

    @Override
    @Transactional
    public Payment createBookingPayment(String username, BigDecimal amount, String reference) {
        return createBookingPayment(username, BookingPaymentRequest.builder()
                .amount(amount)
                .reference(reference)
                .build());
    }

    @Override
    @Transactional
    public Payment createBookingPayment(String username, BookingPaymentRequest request) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));

        customerVerificationService.requireTicketPurchaseEligibility(user);

        if (Boolean.TRUE.equals(request.getPush30())) {
            String normalizedPhone = request.getPush30Phone() == null
                    ? ""
                    : request.getPush30Phone().replaceAll("[^0-9]", "");
            if (normalizedPhone.length() < 9) {
                throw new BadRequestException("PUSH30 qeydiyyat telefon nömrəsini düzgün daxil edin.");
            }
            if (reservationRepository.existsByPush30PhoneAndStatusNot(
                    normalizedPhone, Reservation.Status.CANCELLED)) {
                throw new BadRequestException(
                        "Bu nömrə ilə PUSH30 endirimindən artıq istifadə olunub. PUSH30 endirimi yalnız 1 gedişlikdir.");
            }
        }

        if (Boolean.TRUE.equals(request.getQazi())) {
            String normalizedQazi = normalizeFullName(request.getQaziFullName());
            if (normalizedQazi.isEmpty()) {
                throw new BadRequestException("Qazi endirimi üçün ad və soyad tələb olunur.");
            }
            long usedVisits = reservationRepository.countDistinctQaziVisits(
                    normalizedQazi, Reservation.Status.CANCELLED);
            if (usedVisits >= 2) {
                throw new BadRequestException(
                        "Bu ad və soyadla Qazi endirimindən artıq 2 dəfə istifadə olunub.");
            }
            request.setQaziVisits((int) usedVisits);
        }

        List<Long> reservationIds = request.getReservationIds() == null
                ? List.of()
                : request.getReservationIds().stream().filter(id -> id != null).toList();

        BigDecimal amount = request.getAmount();
        String appliedPromoCode = null;
        BigDecimal appliedPromoDiscount = null;
        if (!reservationIds.isEmpty()) {
            PriceCheck check = verifyServerPrice(user, request, reservationIds);
            amount = check.amount();
            appliedPromoCode = check.promoCode();
            appliedPromoDiscount = check.promoDiscount();
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) < 0) {
            throw new BadRequestException("Ödəniş məbləği düzgün deyil.");
        }
        // 0 məbləğ yalnız server tərəfindən təsdiqlənmiş (rezervasiyalı) pulsuz sifarişlər üçün qəbul olunur.
        boolean freeOrder = amount.compareTo(BigDecimal.ZERO) == 0;
        if (freeOrder && reservationIds.isEmpty()) {
            throw new BadRequestException("Ödəniş məbləği 0-dan böyük olmalıdır.");
        }

        LocalDateTime now = LocalDateTime.now();
        Payment payment = Payment.builder()
                .transactionId(UUID.randomUUID().toString())
                .reference(request.getReference())
                .amount(amount)
                // Pulsuz sifarişdə ödəniş gözləməyə ehtiyac yoxdur: dərhal təsdiqlənir ki,
                // rezervasiyalar PENDING qalıb "Biletlərim"də görünməz olmasın.
                .status(freeOrder ? PaymentStatus.SUCCESS : PaymentStatus.PENDING)
                .paymentDate(now)
                .completionDate(freeOrder ? now : null)
                .reservationIds(reservationIds.isEmpty()
                        ? null
                        : reservationIds.stream().map(String::valueOf).collect(Collectors.joining(",")))
                .promoCode(appliedPromoCode)
                .promoDiscountAmount(appliedPromoDiscount)
                .user(user)
                .build();
        Payment saved = paymentRepository.save(payment);
        if (freeOrder) {
            syncReservations(saved, PaymentStatus.SUCCESS);
        }
        return saved;
    }

    @Override
    @Transactional
    public Payment processPayment(String transactionId, PaymentStatus status) {
        if (status == PaymentStatus.REFUNDED) {
            // Geri qaytarma rezervasiyaları, seans yerini və konki stokunu da düzgün qaytaran ayrıca əməliyyatdır.
            throw new BadRequestException(
                    "Geri qaytarma bu əməliyyatla edilmir: müştəri «Biletlərim» bölməsindən geri qaytarmalıdır.");
        }
        Payment payment = paymentRepository.findByTransactionId(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found with transactionId: " + transactionId));
        if (status == PaymentStatus.SUCCESS && payment.getStatus() != PaymentStatus.SUCCESS) {
            assertReservationsStillHeld(payment);
        }
        applyStatus(payment, status);
        Payment saved = paymentRepository.save(payment);
        syncReservations(payment, status);
        return saved;
    }

    @Override
    @Transactional
    public Payment processOwnPayment(String transactionId, String username, PaymentStatus status) {
        Payment payment = getOwnedPayment(transactionId, username);
        if (payment.getStatus() == status) {
            return payment;
        }
        if (payment.getStatus() != PaymentStatus.PENDING) {
            throw new BadRequestException("Bu ödəniş artıq emal olunub.");
        }
        if (status == PaymentStatus.SUCCESS) {
            if (!demoGatewayEnabled) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Onlayn ödəniş hazırda aktiv deyil.");
            }
            assertReservationsStillHeld(payment);
        }
        applyStatus(payment, status);
        Payment saved = paymentRepository.save(payment);
        syncReservations(payment, status);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public Payment getPaymentByTransactionId(String transactionId) {
        return paymentRepository.findByTransactionId(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found with transactionId: " + transactionId));
    }

    @Override
    @Transactional(readOnly = true)
    public Payment getPaymentForUser(String transactionId, String username) {
        return getOwnedPayment(transactionId, username);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Payment> getPayments(PaymentStatus status) {
        return status == null
                ? paymentRepository.findAll()
                : paymentRepository.findByStatus(status);
    }

    /**
     * Frontend-in göndərdiyi məbləği kor-koranə qəbul etmirik.
     * Rezervasiyalardan tarix, müddət və say götürülür, endirim mühərriki
     * yenidən işlədilir və nəticə client məbləği ilə müqayisə olunur.
     */
    /** Serverin təsdiqlədiyi məbləğ və (varsa) faktiki tətbiq olunmuş promo kod. */
    private record PriceCheck(BigDecimal amount, String promoCode, BigDecimal promoDiscount) {
    }

    private PriceCheck verifyServerPrice(User user,
                                         BookingPaymentRequest request,
                                         List<Long> reservationIds) {
        List<Reservation> reservations = new ArrayList<>();
        for (Long id : reservationIds) {
            Reservation reservation = reservationRepository.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Rezervasiya tapılmadı: " + id));
            if (reservation.getUser() == null
                    || !user.getId().equals(reservation.getUser().getId())) {
                throw new BadRequestException("Rezervasiya bu istifadəçiyə aid deyil: " + id);
            }
            reservations.add(reservation);
        }

        Reservation first = reservations.get(0);
        if (first.getSession() == null) {
            throw new BadRequestException("Rezervasiyanın sessiyası tapılmadı.");
        }

        LocalTime startTime = request.getStartTime() != null
                ? request.getStartTime()
                : (first.getEntryTime() != null ? first.getEntryTime() : first.getSession().getStartTime());
        int duration = request.getDurationMinutes() != null
                ? request.getDurationMinutes()
                : (first.getDurationMinutes() != null ? first.getDurationMinutes() : 60);

        DiscountRequest pricingRequest = DiscountRequest.builder()
                .sessionId(first.getSession().getId())
                .date(first.getSession().getSessionDate())
                .startTime(startTime)
                .durationMinutes(duration)
                .quantity(reservations.size())
                .student(request.getStudent())
                .studentCount(request.getStudentCount())
                .family(request.getFamily())
                .push30(request.getPush30())
                .qazi(request.getQazi())
                .qaziVisits(request.getQaziVisits())
                .shaheed(request.getShaheed())
                .shaheedCount(request.getShaheedCount())
                .shaheedVerified(request.getShaheedVerified())
                .promoCode(request.getPromoCode())
                .build();

        // Promo kodun limiti paralel sifarişlərlə aşılmasın deyə kodun sətri bu əməliyyat boyu kilidlənir.
        promoCodeService.lockForUpdate(request.getPromoCode());
        DiscountBreakdownDto discountResult = discountService.calculate(pricingRequest, user.getUsername());
        BigDecimal expected = discountResult.getFinalPrice();
        if (request.getAmount() == null || request.getAmount().compareTo(expected) != 0) {
            throw new BadRequestException(
                    "Ödəniş məbləği server hesablaması ilə uyğun deyil. Gözlənilən: "
                            + expected.toPlainString() + " AZN.");
        }
        String appliedType = discountResult.getAppliedDiscountType();
        if (appliedType != null && !appliedType.isBlank()) {
            boolean needsCashierReview = java.util.Set.of(
                    "STUDENT", "FAMILY", "PUSH30", "QAZI", "SHAHEED"
            ).contains(appliedType);
            for (Reservation r : reservations) {
                r.setDiscountType(appliedType);
                if (needsCashierReview) {
                    r.setReviewStatus("PENDING_REVIEW");
                }
            }
            reservationRepository.saveAll(reservations);
        }
        boolean promoApplied = DiscountType.PROMO.name().equals(appliedType);
        return new PriceCheck(
                expected,
                promoApplied ? discountResult.getPromoCode() : null,
                promoApplied ? discountResult.getPromoDiscountAmount() : null);
    }

    /**
     * Ödəniş uğurlu sayılmazdan əvvəl rezervasiyaların hələ də tutulduğunu yoxlayır: vaxtı bitib ləğv edilmiş
     * sifariş üçün pul "alınıb" amma bilet olmaması vəziyyətinin qarşısını alır.
     */
    private void assertReservationsStillHeld(Payment payment) {
        if (payment.getReservationIds() == null || payment.getReservationIds().isBlank()) {
            return;
        }
        for (String part : payment.getReservationIds().split(",")) {
            try {
                Long id = Long.parseLong(part.trim());
                boolean cancelled = reservationRepository.findById(id)
                        .map(r -> r.getStatus() == Reservation.Status.CANCELLED)
                        .orElse(true);
                if (cancelled) {
                    throw new BadRequestException(
                            "Sifarişin vaxtı bitib və rezervasiya ləğv edilib. Zəhmət olmasa yenidən sifariş verin.");
                }
            } catch (NumberFormatException ignored) {
                // Natamam reference-i atırıq.
            }
        }
    }

    @PostConstruct
    void warnIfDemoGatewayEnabled() {
        if (demoGatewayEnabled) {
            log.warn("DEMO ÖDƏNİŞ GATEWAY AKTİVDİR (app.payments.demo-gateway-enabled=true): istənilən giriş etmiş "
                    + "istifadəçi öz ödənişini ödəmədən 'uğurlu' edə bilər. Real ödəniş provayderi qoşulana "
                    + "qədər onlayn satışı real pulla açmayın; qoşulduqdan sonra bu dəyəri false edin.");
        }
    }

    private void syncReservations(Payment payment, PaymentStatus status) {
        if (payment.getReservationIds() == null || payment.getReservationIds().isBlank()) {
            return;
        }
        List<Long> ids = new ArrayList<>();
        for (String part : payment.getReservationIds().split(",")) {
            try {
                ids.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // Natamam reference-i atırıq.
            }
        }
        if (status == PaymentStatus.SUCCESS) {
            reservationService.confirmReservations(ids);
            User u = payment.getUser();
            if (u != null && u.getEmail() != null) {
                String fullName = ((u.getFirstName() == null ? "" : u.getFirstName()) + " "
                        + (u.getLastName() == null ? "" : u.getLastName())).trim();
                String code = payment.getReference() != null && !payment.getReference().isBlank()
                        ? payment.getReference()
                        : payment.getTransactionId();
                emailService.sendTicketPurchaseConfirmation(
                        u.getEmail(),
                        fullName.isEmpty() ? u.getUsername() : fullName,
                        code,
                        "Sərbəst giriş / Aktiv seans",
                        ids.size(),
                        (payment.getAmount() == null ? "0.00" : payment.getAmount().toPlainString()) + " AZN"
                );
                realtimeEventService.publish("TICKET_PURCHASED", code, u.getUsername());
            }
        } else if (status == PaymentStatus.FAILED) {
            reservationService.cancelReservations(ids);
        }
    }

    private Payment getOwnedPayment(String transactionId, String username) {
        Payment payment = paymentRepository.findByTransactionId(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found with transactionId: " + transactionId));

        if (payment.getUser() == null || !payment.getUser().getUsername().equals(username)) {
            throw new BadRequestException("Bu ödəniş sizə aid deyil.");
        }
        return payment;
    }

    private String normalizeFullName(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
    }

    private void applyStatus(Payment payment, PaymentStatus status) {
        if (status == null) {
            throw new BadRequestException("Ödəniş statusu tələb olunur.");
        }
        payment.setStatus(status);
        if (status == PaymentStatus.SUCCESS || status == PaymentStatus.FAILED) {
            payment.setCompletionDate(LocalDateTime.now());
        }
    }
}
