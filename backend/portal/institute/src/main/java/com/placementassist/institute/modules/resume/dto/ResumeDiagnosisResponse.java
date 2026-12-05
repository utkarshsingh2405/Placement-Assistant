package com.placementassist.institute.modules.resume.dto;

import java.util.List;

/**
 * Unified response payload returned by Resume & ATS Gemini AI diagnostics
 * and standalone/profile upload+diagnose operations.
 */
public record ResumeDiagnosisResponse(
        ResumeResponse savedResume,
        boolean savedToProfile,
        String fileName,
        String extractedText,
        AtsBreakdownDto atsBreakdown,
        GeminiDiagnosisResult aiDiagnosis
) {

    public record BulletRewrite(
            String original,
            String improved,
            String reason
    ) {}

    public record GeminiDiagnosisResult(
            boolean aiPowered,
            String modelUsed,
            String fallbackReason,
            int aiFitScore,
            String overallVerdict,
            String executiveSummary,
            List<String> strengths,
            List<String> criticalGaps,
            List<String> missingKeywordsRecommended,
            List<BulletRewrite> bulletRewrites
    ) {}
}
