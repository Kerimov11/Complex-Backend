package az.arena.icearena.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Admin tərəfindən yaradılan promo kod. İstifadə sayı ayrıca saxlanılmır: ödənişlərdən
 * (PENDING və SUCCESS) hesablanır, beləliklə uğursuz/geri qaytarılmış sifarişlər limiti avtomatik azad edir.
 */
@Entity
@Table(name = "promo_codes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PromoCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Həmişə böyük hərflə saxlanılır. */
    @Column(nullable = false, unique = true, length = 40)
    private String code;

    @Column(length = 200)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PromoType type;

    /** PERCENT üçün 1-100, FIXED_AMOUNT üçün AZN məbləği. ("value" bəzi SQL dillərində rezerv sözdür.) */
    @Column(name = "discount_value", nullable = false, precision = 10, scale = 2)
    private BigDecimal discountValue;

    /** Ümumi maksimum istifadə (sifariş) sayı; null = limitsiz. */
    private Integer maxUses;

    /** Bir istifadəçinin maksimum istifadə sayı; null = limitsiz. */
    private Integer maxUsesPerUser;

    private LocalDate validFrom;

    private LocalDate validUntil;

    @Builder.Default
    @Column(nullable = false)
    private Boolean active = true;

    private LocalDateTime createdAt;

    @Column(length = 50)
    private String createdBy;
}
