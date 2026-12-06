package az.arena.icearena.controller;

import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.Ticket;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.TicketRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ana səhifədəki "canlı" göstərici üçün public endpoint.
 *
 * <p>"Buzdakı müştəri sayı" turniketdən keçmiş və sürüş müddəti hələ bitməmiş şəxslərdən hesablanır
 * (online rezervasiyalar + kassa biletləri). Əvvəllər aktiv seansdakı bütün PENDING/CONFIRMED
 * rezervasiyalar sayılırdı: ödənilməmiş və hələ gəlməmiş müştərilər də "buzda" görünürdü.
 */
@RestController
@RequestMapping("/api/live")
@RequiredArgsConstructor
public class LiveController {

    private static final int MAX_RIDE_MINUTES = 60;
    private static final int DEFAULT_RIDE_MINUTES = 60;

    private final SessionRepository sessionRepository;
    private final ReservationRepository reservationRepository;
    private final TicketRepository ticketRepository;

    @GetMapping
    public ResponseEntity<Map<String, Object>> getLiveStats() {
        LocalDateTime now = LocalDateTime.now();
        List<Session> currentSessions = sessionRepository.findBySessionDate(now.toLocalDate()).stream()
                .filter(s -> !now.toLocalTime().isBefore(s.getStartTime())
                        && now.toLocalTime().isBefore(s.getEndTime()))
                .toList();

        LocalDateTime since = now.minusMinutes(MAX_RIDE_MINUTES);
        long onlineOnIce = reservationRepository.findByCheckedInAtAfter(since).stream()
                .filter(r -> r.getStatus() == Reservation.Status.CONFIRMED)
                .filter(r -> r.getSkateReturnedAt() == null)
                .filter(r -> r.getCheckedInAt()
                        .plusMinutes(r.getDurationMinutes() == null ? DEFAULT_RIDE_MINUTES : r.getDurationMinutes())
                        .isAfter(now))
                .count();
        long posOnIce = ticketRepository.findByCheckedInAtAfter(since).stream()
                .filter(t -> t.getCheckedInAt()
                        .plusMinutes(durationOf(t))
                        .isAfter(now))
                .count();

        return ResponseEntity.ok(Map.of(
                "iceActive", !currentSessions.isEmpty(),
                "onIce", onlineOnIce + posOnIce,
                "updatedAt", now.toString(),
                "source", "turnstile"
        ));
    }

    private int durationOf(Ticket ticket) {
        return ticket.getDurationMinutes() == null ? DEFAULT_RIDE_MINUTES : ticket.getDurationMinutes();
    }
}
