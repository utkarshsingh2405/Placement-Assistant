package com.placementassist.portal.assistant;

import com.placementassist.shared.api.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/assistant")
public class AiAssistantController {

    private final AiAssistantService assistantService;

    public AiAssistantController(AiAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    public record ChatRequest(
            String message,
            String responseStyle,
            List<AiAssistantService.ChatTurn> history) {}

    @GetMapping("/status")
    public ResponseEntity<ApiResponse<Map<String, Object>>> status(Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(Map.of(
                "role", assistantService.extractRole(auth),
                "serverKeyConfigured", assistantService.isServerKeyConfigured(),
                "model", assistantService.getGeminiModel()
        )));
    }

    @PostMapping("/verify-key")
    public ResponseEntity<ApiResponse<Map<String, Object>>> verifyKey(
            @RequestHeader(value = "X-Gemini-Api-Key", required = false) String clientApiKey) {
        return ResponseEntity.ok(ApiResponse.ok(assistantService.verifyKey(clientApiKey)));
    }

    @PostMapping("/chat")
    public ResponseEntity<ApiResponse<AiAssistantService.ChatResult>> chat(
            @RequestBody ChatRequest body,
            @RequestHeader(value = "X-Gemini-Api-Key", required = false) String clientApiKey,
            Authentication auth) {
        String message = body != null && body.message() != null ? body.message() : "";
        String style = body != null && body.responseStyle() != null ? body.responseStyle() : "concise";
        List<AiAssistantService.ChatTurn> history = body != null ? body.history() : List.of();
        AiAssistantService.ChatResult result = assistantService.chat(message, history, style, clientApiKey, auth);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }
}
