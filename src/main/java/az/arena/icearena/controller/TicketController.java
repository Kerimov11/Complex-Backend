package az.arena.icearena.controller;

import az.arena.icearena.dto.RefundResultDto;
import az.arena.icearena.dto.TicketDto;
import az.arena.icearena.dto.TicketPurchaseRequest;
import az.arena.icearena.service.RefundService;
import az.arena.icearena.service.TicketService;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
public class TicketController {

    private static final Set<String> STAFF_AUTHORITIES = Set.of(
            "ROLE_ADMIN", "ROLE_CASHIER", "ROLE_COORDINATOR", "ROLE_VOLUNTEER");

    private final TicketService ticketService;
    private final RefundService refundService;

    @PostMapping("/purchase")
    public ResponseEntity<List<TicketDto>> purchaseTickets(
            @Valid @RequestBody TicketPurchaseRequest request,
            Principal principal) {
        return ResponseEntity.ok(ticketService.purchaseTickets(request, principal.getName()));
    }

    @GetMapping("/my-tickets")
    public ResponseEntity<List<TicketDto>> getMyTickets(Principal principal) {
        return ResponseEntity.ok(ticketService.getUserTickets(principal.getName()));
    }

    @GetMapping("/session/{sessionId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<TicketDto>> getTicketsBySession(@PathVariable Long sessionId) {
        return ResponseEntity.ok(ticketService.getTicketsBySession(sessionId));
    }

    /** Bileti yalnız sahibi və ya işçilər (admin/kassir/koordinator/könüllü) kodla görə bilər. */
    @GetMapping("/code/{ticketCode}")
    public ResponseEntity<TicketDto> getTicketByCode(@PathVariable String ticketCode,
                                                     Authentication authentication) {
        TicketDto ticket = ticketService.getTicketByCode(ticketCode);
        boolean staff = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(STAFF_AUTHORITIES::contains);
        if (!staff && !authentication.getName().equals(ticket.getUsername())) {
            throw new AccessDeniedException("Bu bilet sizə aid deyil.");
        }
        return ResponseEntity.ok(ticket);
    }

    @PostMapping("/validate/{ticketCode}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> validateTicket(@PathVariable String ticketCode) {
        ticketService.validateTicket(ticketCode);
        return ResponseEntity.ok("Ticket validated successfully");
    }

    @PostMapping("/{ticketCode}/return-skates")
    public ResponseEntity<TicketDto> returnSkates(@PathVariable String ticketCode, Principal principal) {
        String username = principal != null ? principal.getName() : null;
        return ResponseEntity.ok(ticketService.returnSkates(ticketCode, username));
    }

    /** Müştəri öz onlayn biletini geri qaytarır: buza girişdən 10 dəqiqə keçənədək mümkündür. */
    @PostMapping("/{ticketCode}/refund")
    public ResponseEntity<RefundResultDto> refundTicket(@PathVariable String ticketCode, Principal principal) {
        return ResponseEntity.ok(refundService.refund(ticketCode, principal.getName()));
    }
}
