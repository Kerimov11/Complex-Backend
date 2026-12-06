package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.dto.BookingPaymentRequest;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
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
import az.arena.icearena.service.ReservationService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/** Onlayn sifariş qaydaları: pulsuz sifariş, tərk edilmiş rezervasiyalar, satış pəncərəsi, bilet kodları. */
@SpringBootTest
@Transactional
class CheckoutRulesTest {

    @Autowired
    private ReservationService reservationService;
    @Autowired
    private PaymentService paymentService;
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
    void freeOrderIsConfirmedImmediately() {
        User user = adultCustomer("free-order");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        Skate skate = skate();
        Reservation reservation = book(user, session, skate, "SAV-FREE-0001", 60);
        assertEquals(Reservation.Status.PENDING, reservation.getStatus());

        Payment payment = paymentService.createBookingPayment(user.getUsername(),
                BookingPaymentRequest.builder()
                        .amount(BigDecimal.ZERO)
                        .reference("BZ-FREE-TEST")
                        .reservationIds(List.of(reservation.getId()))
                        .date(session.getSessionDate())
                        .startTime(LocalTime.of(12, 0))
                        .durationMinutes(60)
                        .shaheed(true)
                        .shaheedCount(1)
                        .shaheedVerified(true)
                        .build());

        assertEquals(PaymentStatus.SUCCESS, payment.getStatus());
        assertEquals(0, payment.getAmount().compareTo(BigDecimal.ZERO));
        assertNotNull(payment.getCompletionDate());
        assertEquals(Reservation.Status.CONFIRMED,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
    }

    @Test
    void clientCannotClaimAFreeOrderWhenTheServerPriceIsHigher() {
        User user = adultCustomer("free-fraud");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        Reservation reservation = book(user, session, skate(), "SAV-FRAUD-001", 60);

        assertThrows(BadRequestException.class, () -> paymentService.createBookingPayment(
                user.getUsername(),
                BookingPaymentRequest.builder()
                        .amount(BigDecimal.ZERO)
                        .reservationIds(List.of(reservation.getId()))
                        .date(session.getSessionDate())
                        .startTime(LocalTime.of(12, 0))
                        .durationMinutes(60)
                        .build()));
        assertEquals(Reservation.Status.PENDING,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
    }

    @Test
    void zeroAmountWithoutReservationsIsRejected() {
        User user = adultCustomer("free-empty");
        assertThrows(BadRequestException.class, () -> paymentService.createBookingPayment(
                user.getUsername(),
                BookingPaymentRequest.builder().amount(BigDecimal.ZERO).build()));
    }

    @Test
    void abandonedPendingReservationsAreReleasedAndTheirPaymentsFailed() {
        User user = adultCustomer("abandoned");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        Reservation reservation = book(user, session, skate(), "SAV-ABAND-001", 60);
        assertEquals(99, sessionRepository.findById(session.getId()).orElseThrow().getAvailableTickets());

        Payment payment = paymentRepository.save(Payment.builder()
                .transactionId("TX-ABANDONED-" + UUID.randomUUID())
                .amount(new BigDecimal("10.00"))
                .status(PaymentStatus.PENDING)
                .paymentDate(LocalDateTime.now().minusMinutes(30))
                .reservationIds(String.valueOf(reservation.getId()))
                .user(user)
                .build());
        reservation.setCreatedAt(LocalDateTime.now().minusMinutes(30));
        reservationRepository.saveAndFlush(reservation);

        reservationService.expireAbandonedReservations();

        assertEquals(Reservation.Status.CANCELLED,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
        assertEquals(100, sessionRepository.findById(session.getId()).orElseThrow().getAvailableTickets());
        assertEquals(PaymentStatus.FAILED,
                paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
    }

    @Test
    void recentPendingReservationsAreKept() {
        User user = adultCustomer("fresh-pending");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        Reservation reservation = book(user, session, skate(), "SAV-FRESH-001", 60);

        reservationService.expireAbandonedReservations();

        assertEquals(Reservation.Status.PENDING,
                reservationRepository.findById(reservation.getId()).orElseThrow().getStatus());
    }

    @Test
    void cannotPayForAReservationThatWasAlreadyReleased() {
        User user = adultCustomer("late-payer");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        Reservation reservation = book(user, session, skate(), "SAV-LATE-0001", 60);
        Payment payment = paymentRepository.save(Payment.builder()
                .transactionId("TX-LATE-" + UUID.randomUUID())
                .amount(new BigDecimal("10.00"))
                .status(PaymentStatus.PENDING)
                .paymentDate(LocalDateTime.now())
                .reservationIds(String.valueOf(reservation.getId()))
                .user(user)
                .build());
        reservationService.cancelReservation(reservation.getId());

        assertThrows(BadRequestException.class, () -> paymentService.processOwnPayment(
                payment.getTransactionId(), user.getUsername(), PaymentStatus.SUCCESS));
        assertEquals(PaymentStatus.PENDING,
                paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
    }

    @Test
    void salesWindowIsEnforcedOnTheServer() {
        User user = adultCustomer("sales-window");
        Skate skate = skate();

        Session past = session(LocalDate.now().minusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        assertThrows(BadRequestException.class, () -> book(user, past, skate, null, 60));

        // 40 dəqiqəlik seansa 60 dəqiqəlik bilet satılmır, 30 dəqiqəlik satılır
        Session shortSession = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(10, 40));
        assertThrows(BadRequestException.class,
                () -> reservationService.createReservation(user.getId(), shortSession.getId(), skate.getId(),
                        LocalTime.of(10, 0), 60, user.getUsername(), false, null, "Test Person", 30));
        Reservation ok = reservationService.createReservation(user.getId(), shortSession.getId(),
                skate.getId(), LocalTime.of(10, 0), 30, user.getUsername(), false, null, "Test Person", 30);
        assertNotNull(ok.getId());

        // seansdan kənar başlama vaxtı
        Session day = session(LocalDate.now().plusDays(1), LocalTime.of(12, 0), LocalTime.of(14, 0));
        assertThrows(BadRequestException.class,
                () -> reservationService.createReservation(user.getId(), day.getId(), skate.getId(),
                        LocalTime.of(9, 0), 30, user.getUsername(), false, null, "Test Person", 30));
    }

    @Test
    void voucherCodeBelongingToAnotherUserIsRejected() {
        User owner = adultCustomer("voucher-owner");
        User other = adultCustomer("voucher-other");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));
        Skate skate = skate();

        book(owner, session, skate, "SAV-SHARED-01", 60);
        // eyni sifarişin ikinci nəfəri üçün eyni sahib eyni kodu istifadə edə bilər
        book(owner, session, skate, "SAV-SHARED-01", 60);
        // başqa istifadəçi həmin kodla qoşula bilməz
        assertThrows(BadRequestException.class, () -> book(other, session, skate, "SAV-SHARED-01", 60));
        // format pozuntusu
        assertThrows(BadRequestException.class, () -> book(other, session, skate, "<script>x</script>", 60));
    }

    @Test
    void serverGeneratesAnUnguessableVoucherWhenNoneIsSent() {
        User user = adultCustomer("voucher-auto");
        Session session = session(LocalDate.now().plusDays(1), LocalTime.of(10, 0), LocalTime.of(23, 0));

        Reservation reservation = book(user, session, skate(), null, 60);

        assertNotNull(reservation.getVoucherCode());
        assertTrue(reservation.getVoucherCode().matches("SAV-[0-9A-Z]{3}-[0-9A-Z]{4}"));
    }

    private Reservation book(User user, Session session, Skate skate, String voucher, int duration) {
        return reservationService.createReservation(user.getId(), session.getId(), skate.getId(),
                LocalTime.of(12, 0).isBefore(session.getStartTime()) ? session.getStartTime() : LocalTime.of(12, 0),
                duration, user.getUsername(), false, voucher, "Test Person", 30);
    }

    private User adultCustomer(String name) {
        return userRepository.saveAndFlush(User.builder()
                .username(name + "-" + UUID.randomUUID().toString().substring(0, 6))
                .email(name + "-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com")
                .password("x")
                .firstName("Test")
                .lastName("Customer")
                .dateOfBirth(LocalDate.now().minusYears(30))
                .identityDocumentNumber("AA1234567")
                .identityConfirmedAt(LocalDateTime.now())
                .build());
    }

    private Session session(LocalDate date, LocalTime start, LocalTime end) {
        return sessionRepository.saveAndFlush(Session.builder()
                .sessionDate(date)
                .startTime(start)
                .endTime(end)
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
