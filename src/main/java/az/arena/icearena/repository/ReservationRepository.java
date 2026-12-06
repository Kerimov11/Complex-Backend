package az.arena.icearena.repository;

import az.arena.icearena.entity.Reservation;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {
    List<Reservation> findByUserId(Long userId);

    long countByUserId(Long userId);

    List<Reservation> findByVoucherCodeIgnoreCase(String voucherCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where upper(r.voucherCode) = upper(:voucherCode) order by r.id")
    List<Reservation> findByVoucherCodeIgnoreCaseForUpdate(
            @Param("voucherCode") String voucherCode);

    List<Reservation> findByCheckedInAtIsNotNull();

    long countByCheckedInAtIsNotNull();

    List<Reservation> findByStatusOrReviewStatus(Reservation.Status status, String reviewStatus);

    List<Reservation> findByStatusAndSkateHandedOutAtIsNull(Reservation.Status status);

    long countByCheckedInAtBetween(LocalDateTime start, LocalDateTime end);

    List<Reservation> findByCheckedInAtAfter(LocalDateTime since);

    long countByUserIdAndStatus(Long userId, Reservation.Status status);

    List<Reservation> findByStatusAndCreatedAtBefore(Reservation.Status status, LocalDateTime cutoff);

    boolean existsBySessionId(Long sessionId);

    List<Reservation> findByCreatedAtBetween(LocalDateTime start, LocalDateTime end);

    boolean existsBySkateId(Long skateId);

    boolean existsByPush30PhoneAndStatusNot(String push30Phone, Reservation.Status status);

    @Query("select count(distinct r.voucherCode) from Reservation r where upper(r.qaziFullName) = upper(:qaziFullName) and r.status <> :excludedStatus")
    long countDistinctQaziVisits(@Param("qaziFullName") String qaziFullName,
                                 @Param("excludedStatus") Reservation.Status excludedStatus);

    long countBySessionIdAndStatusIn(Long sessionId, Collection<Reservation.Status> statuses);

    long countBySessionIdAndSkateIdAndStatusIn(Long sessionId, Long skateId,
                                               Collection<Reservation.Status> statuses);

    Optional<Reservation> findFirstByVoucherCodeIgnoreCase(String voucherCode);

    List<Reservation> findByStatusInAndSessionSessionDateGreaterThanEqualOrderBySessionSessionDateAscSessionStartTimeAscIdAsc(
            Collection<Reservation.Status> statuses, LocalDate date);

    List<Reservation> findByReviewStatusOrderByCreatedAtDesc(String reviewStatus);

    List<Reservation> findByReviewStatusIsNotNullOrderByCreatedAtDesc();

    List<Reservation> findBySkateStockDeductedTrueAndSkateHandedOutAtIsNullAndTimerExpiresAtBefore(
            LocalDateTime now);

    List<Reservation> findBySkateStockDeductedTrueAndSkateHandedOutAtIsNullAndTimerExpiresAtAfterOrderByTimerExpiresAtAsc(
            LocalDateTime now);
}
