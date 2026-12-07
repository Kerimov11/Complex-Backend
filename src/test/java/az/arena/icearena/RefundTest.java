package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.dto.CreatePromoCodeRequest;
import az.arena.icearena.dto.RefundResultDto;
import az.arena.icearena.dto.TicketDto;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.PromoType;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.PaymentService;
import az.arena.icearena.service.PromoCodeService;
import az.arena.icearena.service.RefundPolicy;
import az.arena.icearena.service.RefundService;
import az.arena.icearena.service.ReservationService;
import az.arena.icearena.service.TicketService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

/** Onlayn bileti geri qaytarma: istənilən vaxt, yalnız buza girişdən 10 dəqiqə keçməyibsə. */
@SpringBootTest
@Transactional
class RefundTest {

    private static final BigDecimal PRICE = new BigDecimal("20.00");

    @Autowired
    private RefundService refundService;
    @Autowired
    private ReservationService reservationService;
    @Autowired
    private PaymentService paymentService;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private PromoCodeService promoCodeService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private SessionRepository sessionRepository;
    @Autowired
    private SkateRepository skateRepository;
    @Autowired
    private ReservationRepository reservationRepository;
    @Autowired
    private PaymentRepository paymentRepository;

    @Test
    void refundCancelsTheTicketFreesTheSessionSeatAndMarksThePaymentRefunded() {
        User user = customer("refund-basic");
        Session session = session();
        Reservation reservation = paidTicket(user, session, skate(), "SAV-REFUND-001").reservation();
        assertEquals(99, sessionRepository.findById(session.getId()).orElseThrow().getAvailableTickets());

        RefundResultDto result = refundService.refund("SAV-REFUND-001", user.getUsername());

        assertEquals(0, result.getRefundedAmount().compareTo(PRICE));
        assertEquals(1, result.getCancelledParticipants());
        assertEquals(Reservation.Status.CANCELLED,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
        assertEquals(100, sessionRepository.findById(session.getId()).orElseThrow().getAvailableTickets());
        Payment payment = paymentRepository.findByReservationId(String.valueOf(reservation.getId())).get(0);
        assertEquals(PaymentStatus.REFUNDED, payment.getStatus());
        assertNotNull(payment.getRefundedAt());
    }

    @Test
    void refundReleasesTheSkateWhenTheCustomerAlreadyActivatedTheTimer() {
        User user = customer("refund-timer");
        Session session = session();
        Skate skate = skate();
        Reservation reservation = paidTicket(user, session, skate, "SAV-REFUND-002").reservation();
        skate.setAvailableQuantity(9);
        skateRepository.saveAndFlush(skate);
        reservation.setSkateStockDeducted(true);
        reservation.setTimerExpiresAt(LocalDateTime.now().plusMinutes(8));
        reservationRepository.saveAndFlush(reservation);

        refundService.refund("SAV-REFUND-002", user.getUsername());

        assertEquals(10, skateRepository.findById(skate.getId()).orElseThrow().getAvailableQuantity());
        Reservation after = reservationRepository.findById(reservation.getId()).orElseThrow();
        assertFalse(after.getSkateStockDeducted());
        assertEquals(null, after.getTimerExpiresAt());
    }

    @Test
    void refundIsStillAllowedWithinTenMinutesAfterEntryAndTakesTheSkatesBack() {
        User user = customer("refund-entered");
        Session session = session();
        Skate skate = skate();
        Reservation reservation = paidTicket(user, session, skate, "SAV-REFUND-003").reservation();
        LocalDateTime enteredAt = LocalDateTime.now().minusMinutes(RefundPolicy.WINDOW_AFTER_ENTRY_MINUTES - 5);
        skate.setAvailableQuantity(9);
        skateRepository.saveAndFlush(skate);
        reservation.setCheckedInAt(enteredAt);
        reservation.setSkateStockDeducted(true);
        reservation.setSkateHandedOutAt(enteredAt);
        reservationRepository.saveAndFlush(reservation);

        refundService.refund("SAV-REFUND-003", user.getUsername());

        assertEquals(10, skateRepository.findById(skate.getId()).orElseThrow().getAvailableQuantity());
        Reservation after = reservationRepository.findById(reservation.getId()).orElseThrow();
        assertEquals(Reservation.Status.CANCELLED, after.getStatus());
        assertNotNull(after.getSkateReturnedAt());
        assertEquals("REFUND", after.getSkateReturnedBy());
    }

    @Test
    void refundIsRejectedOnceTenMinutesHavePassedSinceEntry() {
        User user = customer("refund-late");
        Session session = session();
        Reservation reservation = paidTicket(user, session, skate(), "SAV-REFUND-004").reservation();
        reservation.setCheckedInAt(LocalDateTime.now().minusMinutes(RefundPolicy.WINDOW_AFTER_ENTRY_MINUTES + 1));
        reservationRepository.saveAndFlush(reservation);

        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> refundService.refund("SAV-REFUND-004", user.getUsername()));

        assertTrue(ex.getMessage().contains("10 dəqiqə"));
        assertEquals(Reservation.Status.CONFIRMED,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
        assertEquals(99, sessionRepository.findById(session.getId()).orElseThrow().getAvailableTickets());
    }

    @Test
    void onlyTheOwnerCanRefundATicket() {
        User owner = customer("refund-owner");
        User stranger = customer("refund-stranger");
        paidTicket(owner, session(), skate(), "SAV-REFUND-005");

        assertThrows(AccessDeniedException.class,
                () -> refundService.refund("SAV-REFUND-005", stranger.getUsername()));
    }

    @Test
    void aTicketCannotBeRefundedTwice() {
        User user = customer("refund-twice");
        paidTicket(user, session(), skate(), "SAV-REFUND-006");

        refundService.refund("SAV-REFUND-006", user.getUsername());

        assertThrows(BadRequestException.class,
                () -> refundService.refund("SAV-REFUND-006", user.getUsername()));
    }

    @Test
    void anUnpaidTicketCannotBeRefunded() {
        User user = customer("refund-unpaid");
        Session session = session();
        Reservation reservation = reservationService.createReservation(user.getId(), session.getId(),
                skate().getId(), LocalTime.of(12, 0), 60, user.getUsername(), false, "SAV-REFUND-007",
                "Test Person", 30);
        paymentRepository.saveAndFlush(Payment.builder()
                .transactionId("TX-UNPAID-" + UUID.randomUUID())
                .amount(PRICE)
                .status(PaymentStatus.PENDING)
                .paymentDate(LocalDateTime.now())
                .reservationIds(String.valueOf(reservation.getId()))
                .user(user)
                .build());

        assertThrows(BadRequestException.class,
                () -> refundService.refund("SAV-REFUND-007", user.getUsername()));
    }

    @Test
    void ticketListShowsWhetherTheTicketCanStillBeRefundedAndUntilWhen() {
        User user = customer("refund-list");
        Reservation reservation = paidTicket(user, session(), skate(), "SAV-REFUND-008").reservation();

        TicketDto before = ticket(user, "SAV-REFUND-008");
        assertTrue(before.getCanRefund());
        assertEquals(null, before.getRefundDeadline());
        assertEquals(0, before.getPaidAmount().compareTo(PRICE));

        LocalDateTime enteredAt = LocalDateTime.now().minusMinutes(4);
        reservation.setCheckedInAt(enteredAt);
        reservationRepository.saveAndFlush(reservation);
        TicketDto inside = ticket(user, "SAV-REFUND-008");
        assertTrue(inside.getCanRefund());
        long driftSeconds = Math.abs(Duration.between(
                enteredAt.plusMinutes(RefundPolicy.WINDOW_AFTER_ENTRY_MINUTES), inside.getRefundDeadline())
                .getSeconds());
        assertTrue(driftSeconds < 1, "refundDeadline girişdən 10 dəqiqə sonra olmalıdır");

        reservation.setCheckedInAt(LocalDateTime.now().minusMinutes(RefundPolicy.WINDOW_AFTER_ENTRY_MINUTES + 2));
        reservationRepository.saveAndFlush(reservation);
        assertFalse(ticket(user, "SAV-REFUND-008").getCanRefund());

        reservation.setCheckedInAt(null);
        reservationRepository.saveAndFlush(reservation);
        refundService.refund("SAV-REFUND-008", user.getUsername());
        TicketDto refunded = ticket(user, "SAV-REFUND-008");
        assertFalse(refunded.getCanRefund());
        assertTrue(refunded.getRefunded());
        assertEquals("CANCELLED", refunded.getStatus());
        assertEquals("Geri qaytarılıb", refunded.getStatusLabel());
        assertNotNull(refunded.getRefundedAt());
    }

    @Test
    void adminCannotMarkAPaymentRefundedWithoutReleasingTheTicket() {
        User user = customer("refund-admin");
        PaidTicket paid = paidTicket(user, session(), skate(), "SAV-REFUND-009");

        assertThrows(BadRequestException.class,
                () -> paymentService.processPayment(paid.payment().getTransactionId(), PaymentStatus.REFUNDED));
    }

    @Test
    void refundingFreesThePromoCodeUseForSomeoneElse() {
        User first = customer("refund-promo-a");
        User second = customer("refund-promo-b");
        Session session = session();
        String code = promoCodeService.create(CreatePromoCodeRequest.builder()
                .type(PromoType.PERCENT).discountValue(BigDecimal.TEN).maxUses(1).build(), "admin").getCode();
        PaidTicket paid = paidTicket(first, session, skate(), "SAV-REFUND-010");
        paid.payment().setPromoCode(code);
        paid.payment().setPromoDiscountAmount(new BigDecimal("2.00"));
        paymentRepository.saveAndFlush(paid.payment());

        assertThrows(BadRequestException.class, () -> promoCodeService.requireUsable(code, second.getUsername()));

        refundService.refund("SAV-REFUND-010", first.getUsername());

        assertNotNull(promoCodeService.requireUsable(code, second.getUsername()));
    }

    // ───────────────────────── köməkçi metodlar ─────────────────────────

    private record PaidTicket(Reservation reservation, Payment payment) {
    }

    /** Ödənişi SUCCESS, rezervasiyası CONFIRMED olan onlayn bilet. */
    private PaidTicket paidTicket(User user, Session session, Skate skate, String voucher) {
        Reservation reservation = reservationService.createReservation(user.getId(), session.getId(),
                skate.getId(), LocalTime.of(12, 0), 60, user.getUsername(), false, voucher, "Test Person", 30);
        reservationService.confirmReservations(List.of(reservation.getId()));
        Payment payment = paymentRepository.saveAndFlush(Payment.builder()
                .transactionId("TX-PAID-" + UUID.randomUUID())
                .reference(voucher)
                .amount(PRICE)
                .status(PaymentStatus.SUCCESS)
                .paymentDate(LocalDateTime.now())
                .completionDate(LocalDateTime.now())
                .reservationIds(String.valueOf(reservation.getId()))
                .user(user)
                .build());
        return new PaidTicket(reservationRepository.findById(reservation.getId()).orElseThrow(), payment);
    }

    private TicketDto ticket(User user, String code) {
        return ticketService.getUserTickets(user.getUsername()).stream()
                .filter(t -> code.equals(t.getTicketCode()))
                .findFirst()
                .orElseThrow();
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

    private Skate skate() {
        return skateRepository.saveAndFlush(Skate.builder()
                .size(900 + (int) (Math.random() * 90))
                .totalQuantity(10)
                .availableQuantity(10)
                .damagedQuantity(0)
                .build());
    }
}
