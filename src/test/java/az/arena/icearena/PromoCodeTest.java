package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.dto.BookingPaymentRequest;
import az.arena.icearena.dto.CreatePromoCodeRequest;
import az.arena.icearena.dto.DiscountBreakdownDto;
import az.arena.icearena.dto.DiscountRequest;
import az.arena.icearena.dto.PromoCodeDto;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.PromoCode;
import az.arena.icearena.entity.PromoType;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.TooManyRequestsException;
import az.arena.icearena.repository.PromoCodeRepository;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.DiscountService;
import az.arena.icearena.service.PaymentService;
import az.arena.icearena.service.PromoCodeService;
import az.arena.icearena.service.ReservationService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/** Admin tərəfindən yaradılan promo kodlar: qiymətə təsiri, limitlər, ödənişdə qeyd və admin qaydaları. */
@SpringBootTest
@Transactional
class PromoCodeTest {

    @Autowired
    private PromoCodeService promoCodeService;
    @Autowired
    private PromoCodeRepository promoCodeRepository;
    @Autowired
    private DiscountService discountService;
    @Autowired
    private PaymentService paymentService;
    @Autowired
    private ReservationService reservationService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private SessionRepository sessionRepository;
    @Autowired
    private SkateRepository skateRepository;
    @Autowired
    private ReservationRepository reservationRepository;

    @Test
    void percentPromoReducesThePriceAndIsRecordedOnThePayment() {
        User user = customer("promo-pct");
        Session session = session();
        Reservation reservation = book(user, session, "SAV-PROMO-0001");
        String code = promo(PromoType.PERCENT, "25", null, null).getCode();

        DiscountBreakdownDto quote = quote(session, 1, code, user.getUsername());

        assertEquals("PROMO", quote.getAppliedDiscountType());
        assertTrue(quote.getPromoApplied());
        assertEquals(code, quote.getPromoCode());
        assertEquals(quote.getOriginalPrice().multiply(new BigDecimal("0.75")).setScale(2, RoundingMode.HALF_UP),
                quote.getFinalPrice());

        Payment payment = pay(user, session, List.of(reservation), code, quote.getFinalPrice());

        assertEquals(PaymentStatus.PENDING, payment.getStatus());
        assertEquals(code, payment.getPromoCode());
        assertEquals(0, payment.getPromoDiscountAmount().compareTo(quote.getDiscountAmount()));
        assertEquals(0, payment.getAmount().compareTo(quote.getFinalPrice()));
    }

    @Test
    void codeIsCaseInsensitiveAndIgnoresSurroundingSpaces() {
        User user = customer("promo-case");
        Session session = session();
        String code = promo(PromoType.PERCENT, "10", null, null).getCode();

        DiscountBreakdownDto quote = quote(session, 1, "  " + code.toLowerCase() + " ", user.getUsername());

        assertTrue(quote.getPromoApplied());
        assertEquals(code, quote.getPromoCode());
    }

    @Test
    void fixedAmountPromoNeverGoesBelowZero() {
        User user = customer("promo-fixed");
        Session session = session();
        String code = promo(PromoType.FIXED_AMOUNT, "1000", null, null).getCode();

        DiscountBreakdownDto quote = quote(session, 1, code, user.getUsername());

        assertEquals(0, quote.getFinalPrice().compareTo(BigDecimal.ZERO));
        assertEquals(0, quote.getDiscountAmount().compareTo(quote.getOriginalPrice()));
    }

    @Test
    void hundredPercentPromoMakesTheOrderFreeAndConfirmsItImmediately() {
        User user = customer("promo-free");
        Session session = session();
        Reservation reservation = book(user, session, "SAV-PROMO-FREE");
        String code = promo(PromoType.PERCENT, "100", null, null).getCode();

        DiscountBreakdownDto quote = quote(session, 1, code, user.getUsername());
        assertEquals(0, quote.getFinalPrice().compareTo(BigDecimal.ZERO));

        Payment payment = pay(user, session, List.of(reservation), code, quote.getFinalPrice());

        assertEquals(PaymentStatus.SUCCESS, payment.getStatus());
        assertEquals(code, payment.getPromoCode());
        assertEquals(Reservation.Status.CONFIRMED,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
    }

    @Test
    void aBetterAutomaticDiscountWinsAndThePromoIsNotConsumed() {
        User user = customer("promo-loses");
        Session session = session();
        Reservation reservation = book(user, session, "SAV-PROMO-LOSE");
        String code = promo(PromoType.PERCENT, "5", null, null).getCode();

        // 6 nəfər: "5+1" (1 nəfər pulsuz) 5%-dən daha sərfəlidir
        DiscountBreakdownDto quote = quote(session, 6, code, user.getUsername());

        assertEquals("FIVE_PLUS_ONE", quote.getAppliedDiscountType());
        assertFalse(quote.getPromoApplied());
        assertTrue(quote.getNotes().stream().anyMatch(note -> note.contains("tətbiq olunmadı")));

        // Pulsuz (şəhid) endirim 50% promonu üstələyir: ödənişdə promo qeyd olunmur və limit sərf edilmir
        Payment payment = paymentService.createBookingPayment(user.getUsername(),
                BookingPaymentRequest.builder()
                        .amount(BigDecimal.ZERO)
                        .reference("BZ-PROMO-LOSE")
                        .reservationIds(List.of(reservation.getId()))
                        .date(session.getSessionDate())
                        .startTime(LocalTime.of(12, 0))
                        .durationMinutes(60)
                        .shaheed(true)
                        .shaheedCount(1)
                        .shaheedVerified(true)
                        .promoCode(code)
                        .build());
        assertEquals(PaymentStatus.SUCCESS, payment.getStatus());
        assertNull(payment.getPromoCode());
        assertNull(payment.getPromoDiscountAmount());
    }

    @Test
    void promoRequiresALoggedInUser() {
        Session session = session();
        String code = promo(PromoType.PERCENT, "10", null, null).getCode();

        assertThrows(BadRequestException.class, () -> quote(session, 1, code, null));
    }

    @Test
    void unknownDisabledExpiredAndFutureCodesAreRejected() {
        User user = customer("promo-invalid");
        Session session = session();
        assertThrows(BadRequestException.class, () -> quote(session, 1, "NOSUCHCODE", user.getUsername()));

        PromoCodeDto disabled = promo(PromoType.PERCENT, "10", null, null);
        promoCodeService.setActive(disabled.getId(), false, "admin");
        assertThrows(BadRequestException.class,
                () -> quote(session, 1, disabled.getCode(), user.getUsername()));

        PromoCode expired = promoCodeRepository.findById(promo(PromoType.PERCENT, "10", null, null).getId())
                .orElseThrow();
        expired.setValidUntil(LocalDate.now().minusDays(1));
        promoCodeRepository.saveAndFlush(expired);
        assertThrows(BadRequestException.class,
                () -> quote(session, 1, expired.getCode(), user.getUsername()));

        PromoCode future = promoCodeRepository.findById(promo(PromoType.PERCENT, "10", null, null).getId())
                .orElseThrow();
        future.setValidFrom(LocalDate.now().plusDays(3));
        promoCodeRepository.saveAndFlush(future);
        assertThrows(BadRequestException.class,
                () -> quote(session, 1, future.getCode(), user.getUsername()));
    }

    @Test
    void totalUsageLimitIsSharedAcrossUsersAndFreedWhenThePaymentFails() {
        User first = customer("promo-limit-a");
        User second = customer("promo-limit-b");
        Session session = session();
        Reservation reservation = book(first, session, "SAV-LIMIT-0001");
        String code = promo(PromoType.PERCENT, "20", 1, null).getCode();

        Payment payment = pay(first, session, List.of(reservation), code,
                quote(session, 1, code, first.getUsername()).getFinalPrice());

        // ödəniş hələ PENDING olsa da yer tutulub
        assertThrows(BadRequestException.class, () -> quote(session, 1, code, second.getUsername()));

        paymentService.processOwnPayment(payment.getTransactionId(), first.getUsername(), PaymentStatus.FAILED);

        assertTrue(quote(session, 1, code, second.getUsername()).getPromoApplied());
    }

    @Test
    void perUserLimitIsEnforcedPerAccount() {
        User first = customer("promo-user-a");
        User second = customer("promo-user-b");
        Session session = session();
        Reservation reservation = book(first, session, "SAV-PERUSER-01");
        String code = promo(PromoType.PERCENT, "20", null, 1).getCode();

        pay(first, session, List.of(reservation), code,
                quote(session, 1, code, first.getUsername()).getFinalPrice());

        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> quote(session, 1, code, first.getUsername()));
        assertTrue(ex.getMessage().contains("artıq istifadə etmisiniz"));
        assertTrue(quote(session, 1, code, second.getUsername()).getPromoApplied());
    }

    @Test
    void clientCannotClaimAPromoPriceForADifferentCodeOrNoCode() {
        User user = customer("promo-fraud");
        Session session = session();
        Reservation reservation = book(user, session, "SAV-FRAUD-PROMO");
        String code = promo(PromoType.PERCENT, "50", null, null).getCode();
        BigDecimal discounted = quote(session, 1, code, user.getUsername()).getFinalPrice();

        // promo kodu göndərmədən endirimli məbləğ iddia etmək
        assertThrows(BadRequestException.class,
                () -> pay(user, session, List.of(reservation), null, discounted));
    }

    @Test
    void repeatedWrongCodesAreThrottled() {
        User user = customer("promo-throttle");
        Session session = session();

        for (int i = 0; i < 10; i++) {
            assertThrows(BadRequestException.class,
                    () -> quote(session, 1, "WRONG" + UUID.randomUUID().toString().substring(0, 5),
                            user.getUsername()));
        }
        assertThrows(TooManyRequestsException.class,
                () -> quote(session, 1, "WRONGAGAIN", user.getUsername()));
    }

    @Test
    void adminCreatesCodesWithValidationAndStatistics() {
        PromoCodeDto generated = promoCodeService.create(CreatePromoCodeRequest.builder()
                .type(PromoType.PERCENT).discountValue(new BigDecimal("15")).build(), "admin");
        assertTrue(generated.getCode().matches("ICE-[A-Z0-9]{6}"));
        assertEquals("ACTIVE", generated.getStatus());
        assertEquals(0L, generated.getUsedCount());

        CreatePromoCodeRequest named = CreatePromoCodeRequest.builder()
                .code("yaz-2026").type(PromoType.FIXED_AMOUNT).discountValue(new BigDecimal("5")).build();
        PromoCodeDto created = promoCodeService.create(named, "admin");
        assertEquals("YAZ-2026", created.getCode());
        assertThrows(BadRequestException.class, () -> promoCodeService.create(named, "admin"));

        assertThrows(BadRequestException.class, () -> promoCodeService.create(
                CreatePromoCodeRequest.builder().code("bad code!").type(PromoType.PERCENT)
                        .discountValue(new BigDecimal("10")).build(), "admin"));
        assertThrows(BadRequestException.class, () -> promoCodeService.create(
                CreatePromoCodeRequest.builder().type(PromoType.PERCENT)
                        .discountValue(new BigDecimal("150")).build(), "admin"));
        assertThrows(BadRequestException.class, () -> promoCodeService.create(
                CreatePromoCodeRequest.builder().type(PromoType.FIXED_AMOUNT)
                        .discountValue(BigDecimal.ZERO).build(), "admin"));
        assertThrows(BadRequestException.class, () -> promoCodeService.create(
                CreatePromoCodeRequest.builder().type(PromoType.PERCENT).discountValue(BigDecimal.TEN)
                        .validFrom(LocalDate.now().plusDays(5)).validUntil(LocalDate.now().plusDays(1))
                        .build(), "admin"));
        assertThrows(BadRequestException.class, () -> promoCodeService.create(
                CreatePromoCodeRequest.builder().type(PromoType.PERCENT).discountValue(BigDecimal.TEN)
                        .validUntil(LocalDate.now().minusDays(1)).build(), "admin"));

        assertTrue(promoCodeService.list().stream().anyMatch(p -> p.getCode().equals("YAZ-2026")));
    }

    @Test
    void usedCodesCannotBeDeletedButUnusedOnesCan() {
        User user = customer("promo-delete");
        Session session = session();
        Reservation reservation = book(user, session, "SAV-DELETE-001");
        PromoCodeDto used = promo(PromoType.PERCENT, "10", null, null);
        PromoCodeDto unused = promo(PromoType.PERCENT, "10", null, null);

        pay(user, session, List.of(reservation), used.getCode(),
                quote(session, 1, used.getCode(), user.getUsername()).getFinalPrice());

        assertThrows(BadRequestException.class, () -> promoCodeService.delete(used.getId(), "admin"));
        promoCodeService.delete(unused.getId(), "admin");
        assertNull(promoCodeRepository.findById(unused.getId()).orElse(null));

        PromoCodeDto stats = promoCodeService.list().stream()
                .filter(p -> p.getCode().equals(used.getCode())).findFirst().orElseThrow();
        assertEquals(1L, stats.getUsedCount());
        assertNotNull(stats.getTotalDiscountGiven());
    }

    // ───────────────────────── köməkçi metodlar ─────────────────────────

    private PromoCodeDto promo(PromoType type, String value, Integer maxUses, Integer perUser) {
        return promoCodeService.create(CreatePromoCodeRequest.builder()
                .type(type)
                .discountValue(new BigDecimal(value))
                .maxUses(maxUses)
                .maxUsesPerUser(perUser)
                .build(), "admin");
    }

    private DiscountBreakdownDto quote(Session session, int quantity, String promoCode, String username) {
        return discountService.calculate(DiscountRequest.builder()
                .sessionId(session.getId())
                .date(session.getSessionDate())
                .startTime(LocalTime.of(12, 0))
                .durationMinutes(60)
                .quantity(quantity)
                .promoCode(promoCode)
                .build(), username);
    }

    private Payment pay(User user, Session session, List<Reservation> reservations, String promoCode,
                        BigDecimal amount) {
        return paymentService.createBookingPayment(user.getUsername(), BookingPaymentRequest.builder()
                .amount(amount)
                .reference("BZ-" + UUID.randomUUID().toString().substring(0, 8))
                .reservationIds(reservations.stream().map(Reservation::getId).toList())
                .date(session.getSessionDate())
                .startTime(LocalTime.of(12, 0))
                .durationMinutes(60)
                .promoCode(promoCode)
                .build());
    }

    private Reservation book(User user, Session session, String voucher) {
        Skate skate = skateRepository.saveAndFlush(Skate.builder()
                .size(900 + (int) (Math.random() * 90))
                .totalQuantity(10)
                .availableQuantity(10)
                .damagedQuantity(0)
                .build());
        return reservationService.createReservation(user.getId(), session.getId(), skate.getId(),
                LocalTime.of(12, 0), 60, user.getUsername(), false, voucher, "Test Person", 30);
    }

    private User customer(String name) {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return userRepository.saveAndFlush(User.builder()
                .username(name + "-" + suffix)
                .email(name + "-" + suffix + "@example.com")
                .password("x")
                .firstName("Test")
                .lastName("Customer")
                .dateOfBirth(LocalDate.now().minusYears(30))
                .identityDocumentNumber("AA1234567")
                .identityConfirmedAt(LocalDateTime.now())
                .build());
    }

    private Session session() {
        return sessionRepository.saveAndFlush(Session.builder()
                .sessionDate(LocalDate.now().plusDays(1))
                .startTime(LocalTime.of(10, 0))
                .endTime(LocalTime.of(23, 0))
                .maxTicketLimit(100)
                .availableTickets(100)
                .blocked(false)
                .build());
    }
}
