package az.arena.icearena.controller.admin;

import az.arena.icearena.dto.CreatePromoCodeRequest;
import az.arena.icearena.dto.PromoCodeDto;
import az.arena.icearena.service.PromoCodeService;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Promo kodların idarəsi. {@code /api/admin/**} yalnız ADMIN rolu üçün açıqdır (SecurityConfig). */
@RestController
@RequestMapping("/api/admin/promo-codes")
@RequiredArgsConstructor
public class AdminPromoCodeController {

    private final PromoCodeService promoCodeService;

    @GetMapping
    public ResponseEntity<List<PromoCodeDto>> list() {
        return ResponseEntity.ok(promoCodeService.list());
    }

    @PostMapping
    public ResponseEntity<PromoCodeDto> create(@Valid @RequestBody CreatePromoCodeRequest request,
                                               Principal principal) {
        return ResponseEntity.ok(promoCodeService.create(request, principal.getName()));
    }

    /** Gövdə: {"active": true|false}. */
    @PatchMapping("/{id}/active")
    public ResponseEntity<PromoCodeDto> setActive(@PathVariable Long id,
                                                  @RequestBody Map<String, Boolean> body,
                                                  Principal principal) {
        boolean active = Boolean.TRUE.equals(body.get("active"));
        return ResponseEntity.ok(promoCodeService.setActive(id, active, principal.getName()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, Principal principal) {
        promoCodeService.delete(id, principal.getName());
        return ResponseEntity.noContent().build();
    }
}
