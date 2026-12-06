package az.arena.icearena.service;

import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.ShiftSlot;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.ShiftSlotRepository;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * İş saatları cədvəlinə uyğun seansları və könüllü növbə slotlarını qabaqcadan yaradır.
 *
 * <p>Əvvəllər seanslar yalnız bazanın ilk doldurulmasında 14 gün üçün yaranırdı, ona görə
 * 14 gündən sonra satışa seans qalmırdı. İndi hər gün (və hər başlanğıcda) cədvəl
 * {@link #HORIZON_DAYS} gün irəliyə uzadılır.
 *
 * <p>Uzatma yalnız mövcud ən son tarixdən SONRA aparılır: admin keçmiş/aralıq günü silibsə
 * (və ya bağlayıbsa) o gün yenidən yaradılmır. Gün bağlamaq üçün silmək əvəzinə "blok" istifadə edin.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionScheduleService {

    public static final int HORIZON_DAYS = 14;
    public static final int DEFAULT_SESSION_CAPACITY = 500;

    private final SessionRepository sessionRepository;
    private final ShiftSlotRepository shiftSlotRepository;

    @Scheduled(cron = "0 10 0 * * *", zone = "Asia/Baku")
    public void scheduledExtend() {
        ensureUpcomingSessions();
        ensureUpcomingShiftSlots();
    }

    /** @return yaradılan seansların sayı */
    @Transactional
    public int ensureUpcomingSessions() {
        LocalDate today = LocalDate.now();
        LocalDate start = startDate(today, sessionRepository.findLatestSessionDate().orElse(null));
        int created = 0;
        for (LocalDate date = start; date.isBefore(today.plusDays(HORIZON_DAYS)); date = date.plusDays(1)) {
            for (TimeRange range : workingRanges(date.getDayOfWeek())) {
                sessionRepository.save(Session.builder()
                        .sessionDate(date)
                        .startTime(range.start())
                        .endTime(range.end())
                        .maxTicketLimit(DEFAULT_SESSION_CAPACITY)
                        .availableTickets(DEFAULT_SESSION_CAPACITY)
                        .build());
                created++;
            }
        }
        if (created > 0) {
            log.info("Seanslar uzadıldı: {} yeni seans (ən son tarix {}).", created,
                    today.plusDays(HORIZON_DAYS - 1L));
        }
        return created;
    }

    /** @return yaradılan növbə slotlarının sayı */
    @Transactional
    public int ensureUpcomingShiftSlots() {
        LocalDate today = LocalDate.now();
        LocalDate start = startDate(today, shiftSlotRepository.findLatestShiftDate().orElse(null));
        int created = 0;
        for (LocalDate date = start; date.isBefore(today.plusDays(HORIZON_DAYS)); date = date.plusDays(1)) {
            for (TimeRange range : defaultShiftRanges(date.getDayOfWeek())) {
                if (shiftSlotRepository.existsByShiftDateAndStartTimeAndEndTime(
                        date, range.start(), range.end())) {
                    continue;
                }
                LocalDateTime now = LocalDateTime.now();
                shiftSlotRepository.save(ShiftSlot.builder()
                        .shiftDate(date)
                        .startTime(range.start())
                        .endTime(range.end())
                        .active(true)
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
                created++;
            }
        }
        if (created > 0) {
            log.info("Könüllü növbə slotları uzadıldı: {} yeni slot.", created);
        }
        return created;
    }

    private LocalDate startDate(LocalDate today, LocalDate latestExisting) {
        if (latestExisting == null || latestExisting.isBefore(today)) {
            return today;
        }
        return latestExisting.plusDays(1);
    }

    static List<TimeRange> defaultShiftRanges(DayOfWeek day) {
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            return List.of(
                    new TimeRange(LocalTime.of(9, 50), LocalTime.of(13, 0)),
                    new TimeRange(LocalTime.of(13, 0), LocalTime.of(16, 15)),
                    new TimeRange(LocalTime.of(16, 0), LocalTime.of(19, 15)),
                    new TimeRange(LocalTime.of(19, 0), LocalTime.of(22, 0))
            );
        }
        return List.of(
                new TimeRange(LocalTime.of(9, 0), LocalTime.of(12, 25)),
                new TimeRange(LocalTime.of(12, 10), LocalTime.of(14, 30)),
                new TimeRange(LocalTime.of(18, 15), LocalTime.of(22, 0))
        );
    }

    /** Frontend-in iş saatları cədvəli ilə eyni aralıqlar. */
    static List<TimeRange> workingRanges(DayOfWeek day) {
        return switch (day) {
            case MONDAY, TUESDAY, WEDNESDAY -> List.of(
                    new TimeRange(LocalTime.of(10, 30), LocalTime.of(13, 45)),
                    new TimeRange(LocalTime.of(18, 45), LocalTime.of(21, 30))
            );
            case THURSDAY, FRIDAY -> List.of(
                    new TimeRange(LocalTime.of(10, 0), LocalTime.of(13, 45)),
                    new TimeRange(LocalTime.of(18, 45), LocalTime.of(21, 30))
            );
            case SATURDAY -> List.of(
                    new TimeRange(LocalTime.of(10, 45), LocalTime.of(22, 0))
            );
            case SUNDAY -> List.of(
                    new TimeRange(LocalTime.of(10, 0), LocalTime.of(22, 0))
            );
        };
    }

    record TimeRange(LocalTime start, LocalTime end) {
    }
}
