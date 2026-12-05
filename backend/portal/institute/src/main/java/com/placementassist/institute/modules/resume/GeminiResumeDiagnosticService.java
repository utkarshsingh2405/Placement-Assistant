package com.placementassist.institute.modules.resume;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.placementassist.institute.modules.resume.dto.AtsBreakdownDto;
import com.placementassist.institute.modules.resume.dto.ResumeDiagnosisResponse.BulletRewrite;
import com.placementassist.institute.modules.resume.dto.ResumeDiagnosisResponse.GeminiDiagnosisResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Gemini-powered deep resume diagnostic analyzer.
 * Uses server-configured GEMINI_API_KEY (gemini.api-key) or an optional per-request
 * X-Gemini-Api-Key header, with deterministic ATS fallback when offline or unconfigured.
 */
@Service
public class GeminiResumeDiagnosticService {

    private static final Logger log = LoggerFactory.getLogger(GeminiResumeDiagnosticService.class);

    private final ObjectMapper objectMapper;

    @Value("${gemini.api-key:}")
    private String configuredGeminiApiKey;

    @Value("${gemini.model:gemini-3.5-flash-lite}")
    private String configuredGeminiModel;

    public GeminiResumeDiagnosticService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public GeminiDiagnosisResult diagnose(
            String resumeText,
            String targetRole,
            String jobDescription,
            AtsBreakdownDto atsBreakdown,
            String clientApiKeyOverride) {

        String cleanText = resumeText == null ? "" : resumeText.trim();
        if (cleanText.isBlank()) {
            return buildDeterministicFallback(
                    atsBreakdown,
                    targetRole,
                    "No selectable text was found in the uploaded file (it may be empty or a scanned image PDF)."
            );
        }

        String effectiveKey = resolveApiKey(clientApiKeyOverride);
        if (effectiveKey == null || effectiveKey.isBlank()) {
            return buildDeterministicFallback(
                    atsBreakdown,
                    targetRole,
                    "No Gemini API key configured. Set GEMINI_API_KEY in .env / Render env or save a key in AI Assistant settings."
            );
        }

        String clippedResume = cleanText.length() > 9000 ? cleanText.substring(0, 9000) : cleanText;
        String clippedJd = jobDescription != null && jobDescription.length() > 2500
                ? jobDescription.substring(0, 2500)
                : (jobDescription == null ? "" : jobDescription.trim());
        String resolvedRole = (targetRole == null || targetRole.isBlank()) ? "SDE_FULLTIME" : targetRole.trim();

        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(clippedResume, resolvedRole, clippedJd, atsBreakdown);

        GeminiCallOutcome outcome = callGeminiRaw(effectiveKey, systemPrompt, userPrompt);
        if (outcome.text() == null) {
            return buildDeterministicFallback(atsBreakdown, resolvedRole, outcome.errorReason());
        }

        try {
            GeminiDiagnosisResult parsed = parseGeminiJson(outcome.text(), outcome.modelUsed(), atsBreakdown);
            if (parsed != null) {
                return parsed;
            }
            return buildDeterministicFallback(
                    atsBreakdown,
                    resolvedRole,
                    "Gemini response could not be parsed cleanly as JSON"
            );
        } catch (Exception ex) {
            log.warn("Failed to parse Gemini resume diagnosis JSON: {}", ex.getMessage());
            return buildDeterministicFallback(atsBreakdown, resolvedRole, "JSON parse error: " + ex.getMessage());
        }
    }

    private String resolveApiKey(String overrideKey) {
        if (overrideKey != null && !overrideKey.isBlank()) {
            return overrideKey.trim();
        }
        return configuredGeminiApiKey != null ? configuredGeminiApiKey.trim() : "";
    }

    private String getPrimaryModel() {
        if (configuredGeminiModel != null && !configuredGeminiModel.isBlank()) {
            return configuredGeminiModel.trim();
        }
        return "gemini-3.5-flash-lite";
    }

    private String buildSystemPrompt() {
        return """
                You are a Senior Technical Recruiter and Campus Placement Resume Auditor.
                Analyze the candidate's actual resume text against the target campus placement role and/or job description.
                Respond ONLY with a single valid JSON object (no markdown fences, no commentary) using this exact schema:
                {
                  "aiFitScore": <integer 0-100>,
                  "overallVerdict": "<short 3-5 word verdict e.g. Strong Fit with Minor Gaps>",
                  "executiveSummary": "<2-3 concise sentences evaluating role alignment, impact, clarity, and campus placement readiness>",
                  "strengths": ["<specific strength referencing real resume content>", "... (3-4 items)"],
                  "criticalGaps": ["<specific missing skill, metric, or structural weakness>", "... (3-4 items)"],
                  "missingKeywordsRecommended": ["<exact keyword or skill>", "... (up to 6 items)"],
                  "bulletRewrites": [
                    {
                      "original": "<quote or paraphrase weak bullet from resume, or 'Generic project phrasing' if none>",
                      "improved": "<quantified STAR/XYZ bullet with strong action verb and impact metric>",
                      "reason": "<brief 1-line why this improves shortlisting>"
                    }
                  ]
                }
                Include 2 to 3 concrete bulletRewrites grounded in the resume text. Do not invent fake companies or degrees.
                """;
    }

    private String buildUserPrompt(String resumeText, String targetRole, String jobDescription, AtsBreakdownDto b) {
        StringBuilder sb = new StringBuilder();
        sb.append("TARGET ROLE CODE: ").append(targetRole).append("\n");
        if (!jobDescription.isBlank()) {
            sb.append("JOB DESCRIPTION / REQUIREMENTS:\n").append(jobDescription).append("\n\n");
        }
        if (b != null) {
            sb.append("DETERMINISTIC ATS SCORE SUMMARY:\n")
              .append("- Total ATS Score: ").append(b.totalScore()).append("/100\n")
              .append("- Keywords: ").append(b.keywordScore()).append("/40 (matched: ").append(b.matchedKeywords()).append(", missing: ").append(b.missingKeywords()).append(")\n")
              .append("- Sections: ").append(b.sectionsScore()).append("/30 (present: ").append(b.presentSections()).append(", missing: ").append(b.missingSections()).append(")\n")
              .append("- Formatting: ").append(b.formattingScore()).append("/20, Action Verbs: ").append(b.actionVerbsScore()).append("/10, Word Count: ").append(b.wordCount()).append("\n\n");
        }
        sb.append("CANDIDATE RESUME EXTRACTED TEXT:\n").append(resumeText);
        return sb.toString();
    }

    private record GeminiCallOutcome(String text, String modelUsed, String errorReason) {}

    private GeminiCallOutcome callGeminiRaw(String apiKey, String systemInstruction, String userPrompt) {
        List<String> modelsToTry = new ArrayList<>();
        String primary = getPrimaryModel();
        modelsToTry.add(primary);
        if (!"gemini-3.5-flash-lite".equals(primary)) modelsToTry.add("gemini-3.5-flash-lite");
        if (!"gemini-2.5-flash".equals(primary)) modelsToTry.add("gemini-2.5-flash");

        String lastErr = null;
        for (String model : modelsToTry) {
            try {
                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model
                        + ":generateContent?key=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8));

                Map<String, Object> genConfig = new LinkedHashMap<>();
                genConfig.put("temperature", 0.25);
                genConfig.put("maxOutputTokens", 1200);
                // Gemini 3.5 rejects thinkingConfig; apply budget=0 only to 2.5 series models
                if (model.contains("2.5")) {
                    genConfig.put("thinkingConfig", Map.of("thinkingBudget", 0));
                }

                Map<String, Object> body = Map.of(
                        "systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
                        "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt)))),
                        "generationConfig", genConfig
                );

                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(20000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(objectMapper.writeValueAsBytes(body));
                }

                int status = conn.getResponseCode();
                InputStream is = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
                String respText = is != null ? new String(is.readAllBytes(), StandardCharsets.UTF_8) : "";
                conn.disconnect();

                if (status >= 200 && status < 300) {
                    JsonNode root = objectMapper.readTree(respText);
                    JsonNode partsNode = root.path("candidates").path(0).path("content").path("parts");
                    StringBuilder fullText = new StringBuilder();
                    if (partsNode.isArray()) {
                        for (JsonNode part : partsNode) {
                            if (part.path("thought").asBoolean(false)) continue;
                            JsonNode t = part.path("text");
                            if (!t.isMissingNode() && !t.asText().isEmpty()) {
                                fullText.append(t.asText());
                            }
                        }
                    }
                    String assembled = fullText.toString().trim();
                    if (!assembled.isBlank()) {
                        return new GeminiCallOutcome(assembled, model, null);
                    }
                    lastErr = "Empty response from " + model;
                } else {
                    String apiMsg = extractGeminiError(respText);
                    lastErr = "HTTP " + status + (apiMsg != null ? ": " + apiMsg : "");
                    log.warn("Gemini diagnosis model {} returned {}: {}", model, status, apiMsg);
                    if (status == 400 || status == 401 || status == 403 || status == 429) {
                        break;
                    }
                }
            } catch (Exception ex) {
                lastErr = ex.getMessage();
                log.warn("Gemini diagnosis API error on {}: {}", model, ex.getMessage());
            }
        }
        return new GeminiCallOutcome(null, primary, lastErr);
    }

    private GeminiDiagnosisResult parseGeminiJson(String rawText, String modelUsed, AtsBreakdownDto atsBreakdown) throws Exception {
        String json = extractJsonObject(rawText);
        if (json == null) return null;

        JsonNode node = objectMapper.readTree(json);
        int defaultScore = atsBreakdown != null ? atsBreakdown.totalScore() : 65;
        int aiScore = clampScore(node.path("aiFitScore").asInt(defaultScore));

        String verdict = safeText(node.path("overallVerdict"),
                aiScore >= 80 ? "Strong Role Fit" : (aiScore >= 60 ? "Moderate Role Fit" : "Needs Targeted Revision"));
        String summary = safeText(node.path("executiveSummary"),
                "Gemini evaluated your resume structure, role keywords, and impact phrasing.");

        List<String> strengths = readStringArray(node.path("strengths"));
        List<String> gaps = readStringArray(node.path("criticalGaps"));
        List<String> keywords = readStringArray(node.path("missingKeywordsRecommended"));

        List<BulletRewrite> rewrites = new ArrayList<>();
        JsonNode rwNode = node.path("bulletRewrites");
        if (rwNode.isArray()) {
            for (JsonNode item : rwNode) {
                String orig = safeText(item.path("original"), "");
                String imp = safeText(item.path("improved"), "");
                String rsn = safeText(item.path("reason"), "Quantifies engineering impact with clear action verbs.");
                if (!imp.isBlank()) {
                    rewrites.add(new BulletRewrite(orig.isBlank() ? "Existing project bullet" : orig, imp, rsn));
                }
            }
        }

        return new GeminiDiagnosisResult(
                true,
                modelUsed,
                null,
                aiScore,
                verdict,
                summary,
                strengths,
                gaps,
                keywords,
                rewrites
        );
    }

    private GeminiDiagnosisResult buildDeterministicFallback(AtsBreakdownDto b, String targetRole, String reason) {
        int total = b != null ? b.totalScore() : 0;
        String verdict = total >= 80 ? "Strong ATS Alignment (Offline Audit)"
                : (total >= 60 ? "Moderate Fit — Refine Gaps" : "Needs Core Revision");

        List<String> strengths = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        List<String> missingKw = b != null && b.missingKeywords() != null ? b.missingKeywords() : List.of();

        if (b != null) {
            if (b.keywordScore() >= 26 && b.matchedKeywords() != null && !b.matchedKeywords().isEmpty()) {
                strengths.add("Strong target keyword coverage including " + String.join(", ", b.matchedKeywords().stream().limit(5).toList()) + ".");
            }
            if (b.presentSections() != null && !b.presentSections().isEmpty()) {
                strengths.add("Detected " + b.presentSections().size() + "/5 core resume sections (" + String.join(", ", b.presentSections()) + ").");
            }
            if (b.actionVerbsScore() >= 7) {
                strengths.add("Effective use of engineering action verbs and measurable achievement indicators.");
            }
            if (b.suggestions() != null) {
                gaps.addAll(b.suggestions());
            }
        }
        if (strengths.isEmpty()) {
            strengths.add("Resume document text is readable and ready for structured review.");
        }
        if (gaps.isEmpty()) {
            gaps.add("Add quantified performance, scale, or latency metrics (e.g., %, ms, requests/sec) to key project bullets.");
        }

        List<BulletRewrite> sampleRewrites = List.of(
                new BulletRewrite(
                        "Worked on backend APIs and database queries for a web application.",
                        "Engineered RESTful Spring Boot microservices backed by indexed SQL queries, cutting p95 API latency by 35%.",
                        "Connects a concrete technology stack to a measurable latency outcome for " + targetRole + "."
                )
        );

        String summary = "Automated ATS audit scored " + total + "/100 for " + targetRole + ". "
                + (reason != null && !reason.isBlank() ? "Live Gemini critique unavailable (" + reason + ")." : "");

        return new GeminiDiagnosisResult(
                false,
                "deterministic-ats-fallback",
                reason,
                total,
                verdict,
                summary.trim(),
                strengths,
                gaps,
                missingKw.stream().limit(6).toList(),
                sampleRewrites
        );
    }

    private String extractJsonObject(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim();
        if (cleaned.startsWith("```")) {
            int firstNewline = cleaned.indexOf('\n');
            if (firstNewline > 0) cleaned = cleaned.substring(firstNewline + 1);
            if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3);
            cleaned = cleaned.trim();
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return cleaned.substring(start, end + 1);
        }
        return null;
    }

    private List<String> readStringArray(JsonNode node) {
        List<String> list = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String val = item.asText("").trim();
                if (!val.isBlank()) list.add(val);
            }
        }
        return list;
    }

    private String safeText(JsonNode node, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) return fallback;
        String v = node.asText("").trim();
        return v.isBlank() ? fallback : v;
    }

    private int clampScore(int val) {
        return Math.max(0, Math.min(100, val));
    }

    private String extractGeminiError(String json) {
        try {
            JsonNode err = objectMapper.readTree(json).path("error").path("message");
            if (err.isMissingNode() || err.asText().isBlank()) {
                return json != null && json.length() > 140 ? json.substring(0, 140) : json;
            }
            return err.asText();
        } catch (Exception e) {
            return json != null && json.length() > 140 ? json.substring(0, 140) : json;
        }
    }
}
