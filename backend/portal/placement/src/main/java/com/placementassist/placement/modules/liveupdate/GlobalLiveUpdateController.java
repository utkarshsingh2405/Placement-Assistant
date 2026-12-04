package com.placementassist.placement.modules.liveupdate;

import com.placementassist.shared.api.ApiResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/live-updates")
public class GlobalLiveUpdateController {

    private final LiveUpdateService liveUpdateService;
    private final SseBroadcaster sseBroadcaster;

    public GlobalLiveUpdateController(LiveUpdateService liveUpdateService, SseBroadcaster sseBroadcaster) {
        this.liveUpdateService = liveUpdateService;
        this.sseBroadcaster = sseBroadcaster;
    }

    @GetMapping("/recent")
    public ResponseEntity<ApiResponse<List<LiveUpdate>>> getRecentUpdates() {
        return ResponseEntity.ok(ApiResponse.ok(liveUpdateService.getAllRecentUpdates()));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeGlobalStream() {
        return sseBroadcaster.subscribe(0L);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('TPO', 'DIRECTOR', 'COMPANY', 'ADMIN')")
    public ResponseEntity<ApiResponse<LiveUpdate>> postGlobalUpdate(@RequestBody Map<String, Object> body) {
        Long driveId = body.get("driveId") != null ? Long.valueOf(body.get("driveId").toString()) : 1L;
        String category = body.get("category") != null ? body.get("category").toString() : "ANNOUNCEMENT";
        String priority = body.get("priority") != null ? body.get("priority").toString() : "INFO";
        String message = body.get("message") != null ? body.get("message").toString() : "";
        String title = body.get("title") != null ? body.get("title").toString()
                : (body.get("companyName") != null ? body.get("companyName").toString() : category);

        LiveUpdate update = LiveUpdate.builder()
                .driveId(driveId)
                .title(title)
                .message(message)
                .category(category)
                .priority(priority)
                .build();
        LiveUpdate created = liveUpdateService.postUpdate(driveId, update);
        return ResponseEntity.ok(ApiResponse.ok("Live update published", created));
    }
}
