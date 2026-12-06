// File: src/main/java/az/arena/icearena/dto/TicketPurchaseRequest.java
package az.arena.icearena.dto;

import az.arena.icearena.entity.TicketType;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TicketPurchaseRequest {

    @NotNull(message = "Session ID is required")
    private Long sessionId;

    @NotNull(message = "Ticket type is required")
    private TicketType ticketType;

    @NotNull(message = "Bilet sayı tələb olunur")
    @jakarta.validation.constraints.Min(value = 1, message = "Bilet sayı ən azı 1 olmalıdır")
    @jakarta.validation.constraints.Max(value = 50, message = "Bir sifarişdə ən çoxu 50 bilet ola bilər")
    private Integer quantity;
}
