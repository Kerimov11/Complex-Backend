package az.arena.icearena.dto;

import az.arena.icearena.entity.PromoType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CreatePromoCodeRequest {

    /** Boş buraxılarsa server təsadüfi kod yaradır. */
    @Size(max = 40, message = "Promo kod maksimum 40 simvol ola bilər")
    private String code;

    @Size(max = 200, message = "Təsvir maksimum 200 simvol ola bilər")
    private String description;

    @NotNull(message = "Endirim növü tələb olunur")
    private PromoType type;

    @NotNull(message = "Endirim dəyəri tələb olunur")
    private BigDecimal discountValue;

    /** null = limitsiz. */
    private Integer maxUses;

    /** null = limitsiz. */
    private Integer maxUsesPerUser;

    private LocalDate validFrom;

    private LocalDate validUntil;
}
