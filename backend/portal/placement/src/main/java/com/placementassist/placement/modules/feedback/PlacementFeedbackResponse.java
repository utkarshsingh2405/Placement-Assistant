package com.placementassist.placement.modules.feedback;

import java.time.LocalDateTime;

/**
 * Enriched Interview Experience DTO combining placement feedback with drive company and student details.
 */
public record PlacementFeedbackResponse(
        Long id,
        Long driveId,
        String companyName,
        String driveTitle,
        String roleTitle,
        Long studentId,
        String rollNo,
        String studentName,
        String branch,
        Integer rating,
        String difficulty,
        Integer roundsCount,
        String roundSummary,
        String experienceReview,
        String advice,
        String tips,
        LocalDateTime createdAt
) {}
