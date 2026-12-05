package com.placementassist.placement.modules.feedback;

import com.placementassist.shared.api.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class PlacementFeedbackController {

    private final PlacementFeedbackService feedbackService;

    public PlacementFeedbackController(PlacementFeedbackService feedbackService) {
        this.feedbackService = feedbackService;
    }

    @GetMapping("/drives/{driveId}/feedback")
    public ResponseEntity<ApiResponse<List<PlacementFeedbackResponse>>> getDriveFeedback(@PathVariable Long driveId) {
        return ResponseEntity.ok(ApiResponse.ok(feedbackService.getFeedbackForDrive(driveId)));
    }

    @PostMapping({"/feedback", "/drives/{driveId}/feedback"})
    public ResponseEntity<ApiResponse<PlacementFeedbackResponse>> submitFeedback(
            @PathVariable(required = false) Long driveId,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-RollNo", required = false) String rollNoHeader,
            Principal principal) {

        if (driveId != null && !body.containsKey("driveId")) {
            body.put("driveId", driveId);
        }
        String actorEmail = principal != null ? principal.getName() : null;
        PlacementFeedbackResponse saved = feedbackService.submitFeedback(body, rollNoHeader, actorEmail);
        return ResponseEntity.ok(ApiResponse.ok("Feedback submitted", saved));
    }

    @GetMapping({"/feedback", "/feedback/my", "/feedback/recent"})
    public ResponseEntity<ApiResponse<List<PlacementFeedbackResponse>>> getRecentFeedback() {
        return ResponseEntity.ok(ApiResponse.ok(feedbackService.getRecentFeedback()));
    }
}
