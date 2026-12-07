package az.arena.icearena.repository;

import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentChannel;
import az.arena.icearena.entity.PaymentStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
    Optional<Payment> findByTransactionId(String transactionId);

    List<Payment> findByUserId(Long userId);

    List<Payment> findByStatus(PaymentStatus status);

    long countByStatus(PaymentStatus status);

    /** reservationIds sütunu "12,13,14" formatındadır; tam id uyğunluğu (12 üçün 112 uyğun gəlmir). */
    @org.springframework.data.jpa.repository.Query(
            "select p from Payment p where p.reservationIds is not null "
                    + "and concat(',', replace(p.reservationIds, ' ', ''), ',') like concat('%,', :reservationId, ',%')")
    List<Payment> findByReservationId(
            @org.springframework.data.repository.query.Param("reservationId") String reservationId);

    List<Payment> findByStatusAndPaymentDateBefore(PaymentStatus status, java.time.LocalDateTime cutoff);

    @org.springframework.data.jpa.repository.Query(
            "select coalesce(sum(p.amount), 0) from Payment p where p.status = :status")
    java.math.BigDecimal sumAmountByStatus(
            @org.springframework.data.repository.query.Param("status") PaymentStatus status);

    /** Promo kodun istifadəsi ödənişlərdən hesablanır: yalnız PENDING və SUCCESS sayılır. */
    long countByPromoCodeIgnoreCaseAndStatusIn(String promoCode,
                                               java.util.Collection<PaymentStatus> statuses);

    long countByPromoCodeIgnoreCaseAndUserIdAndStatusIn(String promoCode, Long userId,
                                                        java.util.Collection<PaymentStatus> statuses);

    long countByPromoCodeIgnoreCase(String promoCode);

    @org.springframework.data.jpa.repository.Query(
            "select coalesce(sum(p.promoDiscountAmount), 0) from Payment p "
                    + "where upper(p.promoCode) = upper(:code) and p.status = :status")
    java.math.BigDecimal sumPromoDiscount(
            @org.springframework.data.repository.query.Param("code") String code,
            @org.springframework.data.repository.query.Param("status") PaymentStatus status);

    List<Payment> findByPaymentDateBetween(LocalDateTime start, LocalDateTime end);

    List<Payment> findByChannelAndPaymentDateBetween(PaymentChannel channel,
                                                     LocalDateTime start,
                                                     LocalDateTime end);

    List<Payment> findByCashierUsernameAndPaymentDateBetween(String cashierUsername,
                                                             LocalDateTime start,
                                                             LocalDateTime end);
}
