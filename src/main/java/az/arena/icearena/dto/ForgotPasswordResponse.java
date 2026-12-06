package az.arena.icearena.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Şifrə bərpası sorğusunun cavabı. Hesabın mövcud olub-olmadığını və ya bərpa kodunu
 * aşkar etməməlidir — kod yalnız e-poçtla göndərilir.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ForgotPasswordResponse {
    private String message;
    private String method;
}
