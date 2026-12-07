package az.arena.icearena.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BookingPaymentRequest {

    @NotNull(message = "Məbləğ tələb olunur")
    // 0 yalnız endirim nəticəsində tam pulsuz olan sifarişlər üçündür; server qiyməti yenidən hesablayır
    // və rezervasiya olmadan 0 məbləğli ödəniş qəbul etmir.
    @DecimalMin(value = "0.00", message = "Məbləğ mənfi ola bilməz")
    private BigDecimal amount;

    @Size(max = 100, message = "Referans maksimum 100 simvol ola bilər")
    private String reference;

    /** Frontend-in yaratdığı rezervasiyalar. Ödəniş uğursuz olarsa backend onları ləğv edir. */
    @Size(max = 1000, message = "Ən çoxu 1000 rezervasiya ola bilər")
    private List<Long> reservationIds;

    /** Qiymətin serverdə yenidən yoxlanması üçün əlavə məlumat. */
    private LocalDate date;
    private LocalTime startTime;
    private Integer durationMinutes;

    private Boolean student;
    private Integer studentCount;
    private Boolean family;
    private Boolean push30;
    private String push30Phone;
    private Boolean qazi;
    private Integer qaziVisits;
    private String qaziFullName;
    private Boolean shaheed;
    private Integer shaheedCount;
    private Boolean shaheedVerified;

    /** Promo kod (server qiyməti yenidən hesablayır; yalnız ən sərfəli endirim olduqda tətbiq olunur). */
    @Size(max = 40, message = "Promo kod maksimum 40 simvol ola bilər")
    private String promoCode;
}
