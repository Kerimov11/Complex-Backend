// File: src/main/java/az/arena/icearena/dto/RegisterRequest.java
package az.arena.icearena.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegisterRequest {

    @NotBlank(message = "İstifadəçi adı tələb olunur")
    @Size(min = 3, max = 50, message = "İstifadəçi adı 3 ilə 50 simvol arasında olmalıdır")
    private String username;

    @NotBlank(message = "E-poçt ünvanı tələb olunur")
    @Email(message = "E-poçt ünvanı düzgün formatda deyil")
    @Size(max = 100, message = "E-poçt ünvanı maksimum 100 simvol ola bilər")
    private String email;

    @NotBlank(message = "Şifrə tələb olunur")
    @Size(min = 6, message = "Şifrə ən azı 6 simvoldan ibarət olmalıdır")
    private String password;

    @NotBlank(message = "Ad tələb olunur")
    @Size(max = 50, message = "Ad maksimum 50 simvol ola bilər")
    private String firstName;

    @NotBlank(message = "Soyad tələb olunur")
    @Size(max = 50, message = "Soyad maksimum 50 simvol ola bilər")
    private String lastName;

    @NotBlank(message = "Telefon nömrəsi tələb olunur")
    @Size(max = 20, message = "Telefon nömrəsi maksimum 20 simvol ola bilər")
    private String phoneNumber;

    @NotNull(message = "Doğum tarixi tələb olunur")
    private LocalDate dateOfBirth;

}
