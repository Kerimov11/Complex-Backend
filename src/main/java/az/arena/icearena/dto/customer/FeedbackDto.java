package az.arena.icearena.dto.customer;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FeedbackDto {
    private Long id;
    private Long userId;
    private String username;
    private String fullName;
    private String email;
    private String category;
    private Integer rating;
    private String subject;
    private String message;
    private String adminReply;
    private String repliedBy;
    private LocalDateTime repliedAt;
    private LocalDateTime createdAt;
}
