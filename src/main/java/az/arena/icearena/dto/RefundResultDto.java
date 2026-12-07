package az.arena.icearena.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefundResultDto {
    private String ticketCode;
    private BigDecimal refundedAmount;
    private Integer cancelledParticipants;
    private LocalDateTime refundedAt;
    private String message;
}
