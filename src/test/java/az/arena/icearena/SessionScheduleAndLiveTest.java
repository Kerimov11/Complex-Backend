package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.controller.LiveController;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.entity.User;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.SessionScheduleService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class SessionScheduleAndLiveTest {

    @Autowired
    private SessionScheduleService scheduleService;
    @Autowired
    private SessionRepository sessionRepository;
    @Autowired
    private LiveController liveController;
    @Autowired
    private ReservationRepository reservationRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private SkateRepository skateRepository;

    @Test
    void scheduleIsExtendedForwardWhenSessionsAreMissing() {
        sessionRepository.deleteAll();
        sessionRepository.flush();

        int created = scheduleService.ensureUpcomingSessions();

        assertTrue(created > 0);
        LocalDate today = LocalDate.now();
        assertTrue(sessionRepository.findBySessionDate(today).size() > 0);
        assertEquals(today.plusDays(SessionScheduleService.HORIZON_DAYS - 1L),
                sessionRepository.findLatestSessionDate().orElseThrow());
        // təkrar çağırış artıq heç nə yaratmır
        assertEquals(0, scheduleService.ensureUpcomingSessions());
    }

    @Test
    void daysDeletedInsideTheExistingRangeAreNotRecreated() {
        sessionRepository.deleteAll();
        sessionRepository.flush();
        scheduleService.ensureUpcomingSessions();
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        sessionRepository.deleteAll(sessionRepository.findBySessionDate(tomorrow));
        sessionRepository.flush();

        scheduleService.ensureUpcomingSessions();

        assertTrue(sessionRepository.findBySessionDate(tomorrow).isEmpty());
    }

    @Test
    void onIceCountsOnlyCheckedInGuestsWhoseRideIsStillRunning() {
        long before = onIce();
        User user = userRepository.saveAndFlush(User.builder()
                .username("live-" + UUID.randomUUID().toString().substring(0, 6))
                .email("live-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com")
                .password("x").firstName("Live").lastName("Test").build());
        Session session = sessionRepository.saveAndFlush(Session.builder()
                .sessionDate(LocalDate.now()).startTime(LocalTime.of(0, 0)).endTime(LocalTime.of(23, 59))
                .maxTicketLimit(10).availableTickets(10).blocked(false).build());
        Skate skate = skateRepository.saveAndFlush(Skate.builder()
                .size(890).totalQuantity(5).availableQuantity(5).damagedQuantity(0).build());

        reservation(user, session, skate, Reservation.Status.CONFIRMED, LocalDateTime.now().minusMinutes(10));
        // sürüşü artıq bitib
        reservation(user, session, skate, Reservation.Status.CONFIRMED, LocalDateTime.now().minusMinutes(90));
        // turniketdən keçməyib (yalnız ödənilib)
        reservation(user, session, skate, Reservation.Status.CONFIRMED, null);
        // ödənilməyib
        reservation(user, session, skate, Reservation.Status.PENDING, null);

        assertEquals(before + 1, onIce());
        assertFalse(onIce() > before + 1);
    }

    private long onIce() {
        Map<String, Object> body = liveController.getLiveStats().getBody();
        return ((Number) body.get("onIce")).longValue();
    }

    private void reservation(User user, Session session, Skate skate, Reservation.Status status,
                             LocalDateTime checkedInAt) {
        reservationRepository.saveAndFlush(Reservation.builder()
                .user(user).session(session).skate(skate)
                .status(status)
                .createdAt(LocalDateTime.now().minusHours(2))
                .entryTime(LocalTime.of(10, 0))
                .durationMinutes(60)
                .reservationExtensionCount(0)
                .skateStockDeducted(false)
                .checkedInAt(checkedInAt)
                .voucherCode("LIVE-" + UUID.randomUUID().toString().substring(0, 8))
                .build());
    }
}
