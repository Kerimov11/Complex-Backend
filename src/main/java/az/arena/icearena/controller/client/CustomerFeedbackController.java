package az.arena.icearena.controller.client;

import az.arena.icearena.dto.customer.CreateFeedbackRequest;
import az.arena.icearena.dto.customer.FeedbackDto;
import az.arena.icearena.service.FeedbackService;
import java.security.Principal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customer/feedbacks")
@RequiredArgsConstructor
public class CustomerFeedbackController {

    private final FeedbackService feedbackService;

    @GetMapping
    public ResponseEntity<List<FeedbackDto>> getMyFeedbacks(Principal principal) {
        return ResponseEntity.ok(feedbackService.getMyFeedbacks(principal.getName()));
    }

    @PostMapping
    public ResponseEntity<FeedbackDto> createFeedback(
            @RequestBody CreateFeedbackRequest request,
            Principal principal) {
        return ResponseEntity.ok(feedbackService.createFeedback(principal.getName(), request));
    }
}
