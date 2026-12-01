package az.arena.icearena.service;

import az.arena.icearena.dto.customer.CreateFeedbackRequest;
import az.arena.icearena.dto.customer.FeedbackDto;
import az.arena.icearena.entity.Feedback;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.repository.FeedbackRepository;
import az.arena.icearena.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FeedbackService {

    private final FeedbackRepository feedbackRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final RealtimeEventService realtimeEventService;

    @Transactional(readOnly = true)
    public List<FeedbackDto> getMyFeedbacks(String username) {
        User user = findUser(username);
        return feedbackRepository.findByUserIdOrderByCreatedAtDesc(user.getId())
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public FeedbackDto createFeedback(String username, CreateFeedbackRequest request) {
        User user = findUser(username);
        if (request == null) {
            throw new BadRequestException("Geri dönüş məlumatları boş ola bilməz.");
        }
        String message = request.getMessage() == null ? "" : request.getMessage().trim();
        if (message.length() < 5) {
            throw new BadRequestException("Zəhmət olmasa rəy və ya təklifinizi ən azı 5 simvol ilə qeyd edin.");
        }
        if (message.length() > 1990) {
            throw new BadRequestException("Mətn həddindən artıq uzundur (maksimum 2000 simvol).");
        }
        String category = (request.getCategory() == null || request.getCategory().isBlank())
                ? "Təklif"
                : request.getCategory().trim();
        int rating = request.getRating() == null ? 5 : Math.max(1, Math.min(5, request.getRating()));
        String subject = (request.getSubject() == null || request.getSubject().isBlank())
                ? category
                : request.getSubject().trim();
        if (subject.length() > 155) {
            subject = subject.substring(0, 155);
        }

        Feedback saved = feedbackRepository.save(Feedback.builder()
                .user(user)
                .category(category)
                .rating(rating)
                .subject(subject)
                .message(message)
                .createdAt(LocalDateTime.now())
                .build());

        realtimeEventService.publish("FEEDBACK_CREATED", String.valueOf(saved.getId()), username);
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public List<FeedbackDto> listAll(String category, Integer rating, Boolean unrepliedOnly, String search) {
        String cat = category == null ? "" : category.trim();
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        return feedbackRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(f -> cat.isEmpty() || "ALL".equalsIgnoreCase(cat) || cat.equalsIgnoreCase(f.getCategory()))
                .filter(f -> rating == null || rating <= 0 || rating.equals(f.getRating()))
                .filter(f -> !Boolean.TRUE.equals(unrepliedOnly) || (f.getAdminReply() == null || f.getAdminReply().isBlank()))
                .map(this::toDto)
                .filter(dto -> {
                    if (q.isEmpty()) {
                        return true;
                    }
                    return contains(dto.getUsername(), q)
                            || contains(dto.getFullName(), q)
                            || contains(dto.getSubject(), q)
                            || contains(dto.getMessage(), q)
                            || contains(dto.getCategory(), q);
                })
                .toList();
    }

    @Transactional
    public FeedbackDto reply(Long id, String replyText, String adminUsername) {
        Feedback feedback = feedbackRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Geri dönüş tapılmadı: " + id));
        String cleaned = replyText == null ? "" : replyText.trim();
        if (cleaned.isEmpty()) {
            throw new BadRequestException("Cavab mətni boş ola bilməz.");
        }
        if (cleaned.length() > 1990) {
            cleaned = cleaned.substring(0, 1990);
        }
        feedback.setAdminReply(cleaned);
        feedback.setRepliedBy(adminUsername);
        feedback.setRepliedAt(LocalDateTime.now());
        Feedback saved = feedbackRepository.save(feedback);

        String targetUser = saved.getUser() != null ? saved.getUser().getUsername() : "";
        auditLogService.record(
                adminUsername,
                "FEEDBACK_REPLIED",
                "FEEDBACK",
                String.valueOf(id),
                "Müştəri rəyinə cavab yazıldı (@" + targetUser + "): " + saved.getSubject()
        );
        realtimeEventService.publish("FEEDBACK_REPLIED", String.valueOf(id), targetUser);
        return toDto(saved);
    }

    @Transactional
    public void delete(Long id, String adminUsername) {
        Feedback feedback = feedbackRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Geri dönüş tapılmadı: " + id));
        feedbackRepository.delete(feedback);
        auditLogService.record(
                adminUsername,
                "FEEDBACK_DELETED",
                "FEEDBACK",
                String.valueOf(id),
                "Müştəri rəyi silindi: " + feedback.getSubject()
        );
    }

    private User findUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("İstifadəçi tapılmadı: " + username));
    }

    private boolean contains(String val, String q) {
        return val != null && val.toLowerCase(Locale.ROOT).contains(q);
    }

    private FeedbackDto toDto(Feedback f) {
        User u = f.getUser();
        String fullName = u == null
                ? "Müştəri"
                : ((u.getFirstName() == null ? "" : u.getFirstName()) + " "
                + (u.getLastName() == null ? "" : u.getLastName())).trim();
        if (fullName.isEmpty() && u != null) {
            fullName = u.getUsername();
        }
        return FeedbackDto.builder()
                .id(f.getId())
                .userId(u != null ? u.getId() : null)
                .username(u != null ? u.getUsername() : null)
                .fullName(fullName)
                .email(u != null ? u.getEmail() : null)
                .category(f.getCategory())
                .rating(f.getRating())
                .subject(f.getSubject())
                .message(f.getMessage())
                .adminReply(f.getAdminReply())
                .repliedBy(f.getRepliedBy())
                .repliedAt(f.getRepliedAt())
                .createdAt(f.getCreatedAt())
                .build();
    }
}
