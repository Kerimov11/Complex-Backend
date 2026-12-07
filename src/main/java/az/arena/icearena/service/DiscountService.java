package az.arena.icearena.service;

import az.arena.icearena.dto.DiscountBreakdownDto;
import az.arena.icearena.dto.DiscountRequest;
import az.arena.icearena.dto.DiscountRuleDto;
import java.util.List;

public interface DiscountService {
    /** Anonim hesablama: promo kod dəstəklənmir (promoCode göndərilsə daxil olmaq tələb olunur). */
    default DiscountBreakdownDto calculate(DiscountRequest request) {
        return calculate(request, null);
    }

    /**
     * @param username daxil olmuş istifadəçinin adı (promo kodun şəxsi limiti üçün); anonimdirsə null.
     */
    DiscountBreakdownDto calculate(DiscountRequest request, String username);

    List<DiscountRuleDto> getActiveRules();

    List<DiscountRuleDto> getAllRules();

    DiscountRuleDto createRule(DiscountRuleDto dto);

    DiscountRuleDto updateRule(Long id, DiscountRuleDto dto);

    void deleteRule(Long id);
}
