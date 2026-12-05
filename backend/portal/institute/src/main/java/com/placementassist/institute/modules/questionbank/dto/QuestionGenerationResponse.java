package com.placementassist.institute.modules.questionbank.dto;

import java.util.List;

/**
 * Response returned by Gemini Web-Grounded Question Bank Generator.
 */
public record QuestionGenerationResponse(
        boolean aiPowered,
        boolean webGrounded,
        String modelUsed,
        String fallbackReason,
        List<String> sourceUrls,
        int savedCount,
        List<QuestionResponse> questions
) {}
