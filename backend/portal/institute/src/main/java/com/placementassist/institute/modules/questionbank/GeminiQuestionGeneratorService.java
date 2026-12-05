package com.placementassist.institute.modules.questionbank;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.placementassist.institute.common.enums.QuestionDifficulty;
import com.placementassist.institute.modules.companydrive.Drive;
import com.placementassist.institute.modules.companydrive.DriveRepository;
import com.placementassist.institute.modules.questionbank.dto.CreateQuestionRequest;
import com.placementassist.institute.modules.questionbank.dto.GenerateQuestionRequest;
import com.placementassist.institute.modules.questionbank.dto.QuestionGenerationResponse;
import com.placementassist.institute.modules.questionbank.dto.QuestionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Generates fact-checked, web-grounded interview questions and verified solutions
 * using Gemini API + Google Search grounding when available.
 */
@Service
public class GeminiQuestionGeneratorService {

    private static final Logger log = LoggerFactory.getLogger(GeminiQuestionGeneratorService.class);

    private final ObjectMapper objectMapper;
    private final QuestionService questionService;
    private final QuestionRepository questionRepository;
    private final DriveRepository driveRepository;

    @Value("${gemini.api-key:}")
    private String configuredGeminiApiKey;

    @Value("${gemini.model:gemini-3.5-flash-lite}")
    private String configuredGeminiModel;

    public GeminiQuestionGeneratorService(
            ObjectMapper objectMapper,
            QuestionService questionService,
            QuestionRepository questionRepository,
            DriveRepository driveRepository) {
        this.objectMapper = objectMapper;
        this.questionService = questionService;
        this.questionRepository = questionRepository;
        this.driveRepository = driveRepository;
    }

    @Transactional
    public QuestionGenerationResponse generateQuestions(
            GenerateQuestionRequest req,
            boolean canSaveToBank,
            String clientApiKeyOverride) {

        String company = req.getCompanyName() != null ? req.getCompanyName().trim() : "";
        Long driveId = req.getDriveId();
        if (driveId != null && company.isBlank()) {
            Drive d = driveRepository.findById(driveId).orElse(null);
            if (d != null && d.getCompany() != null) {
                company = d.getCompany().getName();
            }
        }
        if (company.isBlank()) company = "Google India";

        String role = (req.getRole() != null && !req.getRole().isBlank()) ? req.getRole().trim() : "SDE";
        String topic = (req.getTopic() != null && !req.getTopic().isBlank()) ? req.getTopic().trim() : "DSA, System Design & CS Fundamentals";
        int count = req.getCount() != null ? Math.max(1, Math.min(6, req.getCount())) : 3;
        int askedYear = req.getAskedYear() != null ? req.getAskedYear() : 2025;
        boolean wantWeb = !Boolean.FALSE.equals(req.getWebGrounded());
        boolean wantSave = canSaveToBank && !Boolean.FALSE.equals(req.getSaveToBank());

        String effectiveKey = resolveApiKey(clientApiKeyOverride);
        if (effectiveKey.isBlank()) {
            return new QuestionGenerationResponse(
                    false, false, "unconfigured",
                    "No Gemini API key configured. Set GEMINI_API_KEY in .env / Render env or save one in browser settings.",
                    List.of(), 0, List.of()
            );
        }

        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(company, role, topic, req.getDifficulty(), askedYear, count);

        GeminiRawResult raw = callGemini(effectiveKey, systemPrompt, userPrompt, wantWeb);
        if (raw.text() == null) {
            return new QuestionGenerationResponse(
                    false, false, raw.modelUsed(), raw.errorReason(),
                    List.of(), 0, List.of()
            );
        }

        try {
            List<CreateQuestionRequest> drafts = parseQuestions(raw.text(), company, driveId, role, req.getDifficulty(), askedYear);
            if (drafts.isEmpty()) {
                return new QuestionGenerationResponse(
                        true, raw.webGrounded(), raw.modelUsed(),
                        "Gemini response did not contain valid structured questions",
                        raw.sources(), 0, List.of()
                );
            }

            Set<String> existingFingerprints = new HashSet<>();
            for (Question existing : questionRepository.findAll()) {
                if (existing.getTitle() != null) existingFingerprints.add(normalize(existing.getTitle()));
                if (existing.getQuestion() != null) existingFingerprints.add(normalize(existing.getQuestion()));
            }

            List<QuestionResponse> out = new ArrayList<>();
            int saved = 0;
            for (CreateQuestionRequest draft : drafts) {
                if (wantSave) {
                    String fpTitle = normalize(draft.getTitle());
                    String fpQ = normalize(draft.getQuestion());
                    if (existingFingerprints.contains(fpTitle) || existingFingerprints.contains(fpQ)) {
                        continue;
                    }
                    QuestionResponse created = questionService.createQuestion(draft);
                    out.add(created);
                    existingFingerprints.add(fpTitle);
                    existingFingerprints.add(fpQ);
                    saved++;
                } else {
                    out.add(QuestionResponse.builder()
                            .id(null)
                            .driveId(draft.getDriveId())
                            .companyName(draft.getCompanyName())
                            .title(draft.getTitle())
                            .role(draft.getRole())
                            .roundType(draft.getRoundType())
                            .difficulty(draft.getDifficulty())
                            .question(draft.getQuestion())
                            .answer(draft.getAnswer())
                            .tags(draft.getTags())
                            .askedYear(draft.getAskedYear())
                            .build());
                }
            }

            return new QuestionGenerationResponse(
                    true, raw.webGrounded(), raw.modelUsed(), null, raw.sources(), saved, out
            );
        } catch (Exception ex) {
            log.warn("Failed to parse generated questions JSON: {}", ex.getMessage());
            return new QuestionGenerationResponse(
                    true, raw.webGrounded(), raw.modelUsed(),
                    "JSON parse error: " + ex.getMessage(),
                    raw.sources(), 0, List.of()
            );
        }
    }

    private String resolveApiKey(String override) {
        if (override != null && !override.isBlank()) return override.trim();
        return configuredGeminiApiKey != null ? configuredGeminiApiKey.trim() : "";
    }

    private String getPrimaryModel() {
        return (configuredGeminiModel != null && !configuredGeminiModel.isBlank())
                ? configuredGeminiModel.trim()
                : "gemini-3.5-flash-lite";
    }

    private String buildSystemPrompt() {
        return """
                You are a Senior Campus Placement Architect and Technical Interview Verifier.
                Search your grounded web knowledge carefully and generate ONLY REAL, FACT-CHECKED technical interview questions actually documented from official company engineering blogs, LeetCode/GFG/InterviewBit archives, or recent campus placement rounds.
                Every solution MUST be factually accurate, complete, and include exact time/space complexity (Big-O) or SQL/system design specifics.
                Output STRICTLY a single valid JSON object (no markdown fences) using this schema:
                {
                  "questions": [
                    {
                      "title": "<short descriptive problem headline, 4-8 words>",
                      "question": "<clear, complete problem statement as asked in the interview>",
                      "answer": "<concise authoritative solution, algorithm/architecture steps, edge cases, and Big-O complexity>",
                      "role": "<role string e.g. SDE, Cloud, Data, Network Engineer>",
                      "roundType": "<CODING | TECHNICAL | SYSTEM_DESIGN | APTITUDE | MANAGERIAL>",
                      "difficulty": "<EASY | MEDIUM | HARD>",
                      "tags": ["Tag1", "Tag2", "Tag3"],
                      "askedYear": <integer year between 2023 and 2026>
                    }
                  ]
                }
                """;
    }

    private String buildUserPrompt(String company, String role, String topic, QuestionDifficulty diff, int year, int count) {
        return "Generate " + count + " real, fact-checked campus/SWE interview questions asked at " + company
                + " for the role '" + role + "' focused on topics: " + topic
                + (diff != null ? " with difficulty " + diff.name() : " across balanced difficulty levels")
                + " around season " + year + ". Return strictly the JSON object.";
    }

    private record GeminiRawResult(String text, String modelUsed, boolean webGrounded, List<String> sources, String errorReason) {}

    private GeminiRawResult callGemini(String apiKey, String systemInstruction, String userPrompt, boolean enableWebSearch) {
        List<String> models = new ArrayList<>();
        String primary = getPrimaryModel();
        models.add(primary);
        if (!"gemini-3.5-flash-lite".equals(primary)) models.add("gemini-3.5-flash-lite");
        if (!"gemini-2.5-flash".equals(primary)) models.add("gemini-2.5-flash");

        String lastErr = null;
        for (String model : models) {
            boolean[] toolModes = enableWebSearch ? new boolean[]{true, false} : new boolean[]{false};
            for (boolean withTools : toolModes) {
                try {
                    URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model
                            + ":generateContent?key=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8));

                    Map<String, Object> genConfig = new LinkedHashMap<>();
                    genConfig.put("temperature", 0.2);
                    genConfig.put("maxOutputTokens", 2200);
                    if (model.contains("2.5")) {
                        genConfig.put("thinkingConfig", Map.of("thinkingBudget", 0));
                    }

                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))));
                    body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt)))));
                    body.put("generationConfig", genConfig);
                    if (withTools) {
                        body.put("tools", List.of(Map.of("google_search", Map.of())));
                    }

                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(25000);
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
                        JsonNode candidate = root.path("candidates").path(0);
                        JsonNode parts = candidate.path("content").path("parts");
                        StringBuilder sb = new StringBuilder();
                        if (parts.isArray()) {
                            for (JsonNode p : parts) {
                                if (p.path("thought").asBoolean(false)) continue;
                                JsonNode t = p.path("text");
                                if (!t.isMissingNode() && !t.asText().isEmpty()) sb.append(t.asText());
                            }
                        }
                        List<String> sources = extractSources(candidate.path("groundingMetadata"));
                        boolean grounded = withTools || !sources.isEmpty();
                        String assembled = sb.toString().trim();
                        if (!assembled.isBlank()) {
                            return new GeminiRawResult(assembled, model, grounded, sources, null);
                        }
                        lastErr = "Empty response from " + model;
                    } else {
                        String msg = extractError(respText);
                        lastErr = "HTTP " + status + (msg != null ? ": " + msg : "");
                        log.warn("Gemini question generator {} (tools={}) -> {}: {}", model, withTools, status, msg);
                        if (withTools && (status == 400 || status == 403 || status == 429)) {
                            continue; // retry same model without grounding tools if tier lacks Search Grounding quota
                        }
                        if (status == 401 || status == 403 || status == 429) {
                            return new GeminiRawResult(null, model, false, List.of(), lastErr);
                        }
                    }
                } catch (Exception ex) {
                    lastErr = ex.getMessage();
                    log.warn("Gemini question generator error on {} (tools={}): {}", model, withTools, ex.getMessage());
                }
            }
        }
        return new GeminiRawResult(null, primary, false, List.of(), lastErr);
    }

    private List<String> extractSources(JsonNode groundingMetadata) {
        List<String> out = new ArrayList<>();
        if (groundingMetadata == null || groundingMetadata.isMissingNode()) return out;
        JsonNode chunks = groundingMetadata.path("groundingChunks");
        if (chunks.isArray()) {
            Set<String> seen = new LinkedHashSet<>();
            for (JsonNode chunk : chunks) {
                JsonNode web = chunk.path("web");
                String uri = web.path("uri").asText("").trim();
                String title = web.path("title").asText("").trim();
                if (!uri.isBlank()) {
                    seen.add(title.isBlank() ? uri : (title + " (" + uri + ")"));
                }
                if (seen.size() >= 6) break;
            }
            out.addAll(seen);
        }
        return out;
    }

    private List<CreateQuestionRequest> parseQuestions(
            String rawText, String company, Long driveId, String defaultRole,
            QuestionDifficulty defaultDiff, int defaultYear) throws Exception {

        String json = extractJsonObject(rawText);
        if (json == null) return List.of();
        JsonNode root = objectMapper.readTree(json);
        JsonNode arr = root.has("questions") ? root.path("questions") : root;
        if (!arr.isArray()) return List.of();

        List<CreateQuestionRequest> out = new ArrayList<>();
        for (JsonNode item : arr) {
            String q = item.path("question").asText("").trim();
            String a = item.path("answer").asText("").trim();
            if (q.isBlank() || a.isBlank()) continue;

            String title = item.path("title").asText("").trim();
            if (title.isBlank()) title = q.length() > 75 ? q.substring(0, 72) + "..." : q;
            String role = item.path("role").asText(defaultRole).trim();
            String roundType = normalizeRoundType(item.path("roundType").asText("TECHNICAL"));
            QuestionDifficulty diff = parseDifficulty(item.path("difficulty").asText(""), defaultDiff);
            int year = item.path("askedYear").asInt(defaultYear);
            if (year < 2020 || year > 2027) year = defaultYear;

            List<String> tags = new ArrayList<>();
            JsonNode tagsNode = item.path("tags");
            if (tagsNode.isArray()) {
                for (JsonNode t : tagsNode) {
                    String s = t.asText("").trim();
                    if (!s.isBlank()) tags.add(s);
                }
            }
            if (tags.isEmpty()) tags.addAll(List.of(company, role));

            out.add(CreateQuestionRequest.builder()
                    .driveId(driveId)
                    .companyName(company)
                    .title(title)
                    .question(q)
                    .answer(a)
                    .role(role.isBlank() ? defaultRole : role)
                    .roundType(roundType)
                    .difficulty(diff)
                    .tags(tags)
                    .askedYear(year)
                    .build());
        }
        return out;
    }

    private String normalizeRoundType(String rt) {
        if (rt == null || rt.isBlank()) return "TECHNICAL";
        String up = rt.trim().toUpperCase(Locale.ROOT);
        if (Set.of("CODING", "TECHNICAL", "SYSTEM_DESIGN", "APTITUDE", "MANAGERIAL").contains(up)) {
            return up;
        }
        return "TECHNICAL";
    }

    private QuestionDifficulty parseDifficulty(String raw, QuestionDifficulty fallback) {
        if (raw != null && !raw.isBlank()) {
            try {
                return QuestionDifficulty.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (Exception ignored) {}
        }
        return fallback != null ? fallback : QuestionDifficulty.MEDIUM;
    }

    private String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private String extractJsonObject(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim();
        if (cleaned.startsWith("```")) {
            int nl = cleaned.indexOf('\n');
            if (nl > 0) cleaned = cleaned.substring(nl + 1);
            if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3);
            cleaned = cleaned.trim();
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start >= 0 && end > start) return cleaned.substring(start, end + 1);
        int arrStart = cleaned.indexOf('[');
        int arrEnd = cleaned.lastIndexOf(']');
        if (arrStart >= 0 && arrEnd > arrStart) return cleaned.substring(arrStart, arrEnd + 1);
        return null;
    }

    private String extractError(String json) {
        try {
            JsonNode err = objectMapper.readTree(json).path("error").path("message");
            return (err.isMissingNode() || err.asText().isBlank()) ? json : err.asText();
        } catch (Exception e) {
            return json != null && json.length() > 140 ? json.substring(0, 140) : json;
        }
    }
}
