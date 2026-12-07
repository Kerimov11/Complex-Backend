// File: src/main/java/az/arena/icearena/entity/Payment.java
package az.arena.icearena.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Entity
@Table(name = "payments", indexes = {
        @jakarta.persistence.Index(name = "idx_payment_status", columnList = "status"),
        @jakarta.persistence.Index(name = "idx_payment_date", columnList = "payment_date"),
        @jakarta.persistence.Index(name = "idx_payment_user", columnList = "user_id")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String transactionId;

    // Frontend sifaris / bilet referansi (mes. SAV-XXXX-XXXX)
    @Column(length = 100)
    private String reference;

    /** Frontend rezervasiyalarının ID-ləri (vergüllə ayrılmış). */
    @Column(length = 2000)
    private String reservationIds;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "VARCHAR(20)")
    private PaymentStatus status;

    @Column(nullable = false)
    private LocalDateTime paymentDate;

    @Column
    private LocalDateTime completionDate;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PaymentChannel channel = PaymentChannel.ONLINE;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PaymentMethod paymentMethod = PaymentMethod.ONLINE;

    @Column(length = 50)
    private String cashierUsername;

    @Column(length = 100)
    private String customerName;

    /** POS satışında satılan bilet sayı; onlayn ödənişlərdə null. */
    @Column
    private Integer quantity;

    /** Ödəniş geri qaytarıldıqda (status REFUNDED) doldurulur. */
    @Column
    private LocalDateTime refundedAt;

    /** Bu sifarişə faktiki tətbiq olunmuş promo kod (yalnız promo ən sərfəli endirim olduqda). */
    @Column(length = 40)
    private String promoCode;

    /** Promo kodla verilmiş endirim məbləği. */
    @Column(precision = 10, scale = 2)
    private BigDecimal promoDiscountAmount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private User user;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ticket_id")
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private Ticket ticket;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "skate_rental_id")
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private SkateRental skateRental;
}
