package az.arena.icearena.service;

import az.arena.icearena.dto.admin.AuditLogDto;
import az.arena.icearena.entity.AuditLog;
import az.arena.icearena.repository.AuditLogRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    @Transactional
    public void record(String actorUsername,
                       String action,
                       String targetType,
                       String targetId,
                       String details) {
        try {
            String actor = actorUsername;
            if (actor == null || actor.isBlank()) {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                actor = (auth != null && auth.getName() != null && !auth.getName().isBlank())
                        ? auth.getName()
                        : "SYSTEM";
            }
            AuditLog entry = AuditLog.builder()
                    .actorUsername(actor)
                    .action(action == null ? "UNKNOWN" : action)
                    .targetType(targetType)
                    .targetId(targetId)
                    .details(details != null && details.length() > 990
                            ? details.substring(0, 990)
                            : details)
                    .createdAt(LocalDateTime.now())
                    .build();
            auditLogRepository.save(entry);
        } catch (Exception ex) {
            log.warn("Audit log yazıla bilmədi: {}", ex.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public List<AuditLogDto> list(String action, String search, LocalDate date) {
        List<AuditLog> base = date != null
                ? auditLogRepository.findByCreatedAtBetweenOrderByCreatedAtDesc(
                        date.atStartOfDay(), date.plusDays(1).atStartOfDay().minusNanos(1))
                : auditLogRepository.findTop500ByOrderByCreatedAtDesc();

        String normalizedAction = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        String query = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);

        return base.stream()
                .filter(item -> normalizedAction.isEmpty()
                        || "ALL".equals(normalizedAction)
                        || normalizedAction.equalsIgnoreCase(item.getAction()))
                .filter(item -> {
                    if (query.isEmpty()) {
                        return true;
                    }
                    return contains(item.getActorUsername(), query)
                            || contains(item.getAction(), query)
                            || contains(item.getTargetId(), query)
                            || contains(item.getDetails(), query);
                })
                .map(this::toDto)
                .toList();
    }

    private boolean contains(String val, String query) {
        return val != null && val.toLowerCase(Locale.ROOT).contains(query);
    }

    private AuditLogDto toDto(AuditLog logItem) {
        return AuditLogDto.builder()
                .id(logItem.getId())
                .actorUsername(logItem.getActorUsername())
                .action(logItem.getAction())
                .targetType(logItem.getTargetType())
                .targetId(logItem.getTargetId())
                .details(logItem.getDetails())
                .createdAt(logItem.getCreatedAt())
                .build();
    }
}
