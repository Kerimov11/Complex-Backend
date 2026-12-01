package az.arena.icearena.controller.admin;

import az.arena.icearena.dto.admin.ReplyFeedbackRequest;
import az.arena.icearena.dto.customer.FeedbackDto;
import az.arena.icearena.service.FeedbackService;
import java.security.Principal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/feedbacks")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminFeedbackController {

    private final FeedbackService feedbackService;

    @GetMapping
    public ResponseEntity<List<FeedbackDto>> list(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer rating,
            @RequestParam(required = false) Boolean unrepliedOnly,
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(feedbackService.listAll(category, rating, unrepliedOnly, search));
    }

    @PostMapping("/{id}/reply")
    public ResponseEntity<FeedbackDto> reply(
            @PathVariable Long id,
            @RequestBody ReplyFeedbackRequest request,
            Principal principal) {
        return ResponseEntity.ok(feedbackService.reply(
                id,
                request == null ? null : request.getReply(),
                principal.getName()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, Principal principal) {
        feedbackService.delete(id, principal.getName());
        return ResponseEntity.noContent().build();
    }
}
