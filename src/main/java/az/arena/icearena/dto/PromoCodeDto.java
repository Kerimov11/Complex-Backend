package az.arena.icearena.dto;

import az.arena.icearena.entity.PromoType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Admin siyahısı üçün promo kod + istifadə statistikası. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PromoCodeDto {
    private Long id;
    private String code;
    private String description;
    private PromoType type;
    private BigDecimal discountValue;
    private Integer maxUses;
    private Integer maxUsesPerUser;
    private LocalDate validFrom;
    private LocalDate validUntil;
    private Boolean active;
    private LocalDateTime createdAt;
    private String createdBy;

    /** Sifariş sayı (PENDING + SUCCESS). */
    private Long usedCount;
    /** Uğurlu ödənişlərdə verilmiş ümumi endirim (AZN). */
    private BigDecimal totalDiscountGiven;
    /** ACTIVE, DISABLED, SCHEDULED, EXPIRED və ya EXHAUSTED. */
    private String status;
}
