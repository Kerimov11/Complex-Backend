// File: src/main/java/az/arena/icearena/dto/AuthenticationRequest.java
package az.arena.icearena.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuthenticationRequest {

    @NotBlank(message = "İstifadəçi adı tələb olunur")
    private String username;

    @NotBlank(message = "Şifrə tələb olunur")
    private String password;
}
