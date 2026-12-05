package com.placementassist.portal.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.placementassist.institute.common.enums.ResumeStatus;
import com.placementassist.institute.modules.companydrive.DriveRepository;
import com.placementassist.institute.modules.hackathon.Hackathon;
import com.placementassist.institute.modules.hackathon.HackathonRepository;
import com.placementassist.institute.modules.internship.Internship;
import com.placementassist.institute.modules.internship.InternshipRepository;
import com.placementassist.institute.modules.offcampusjob.OffCampusJob;
import com.placementassist.institute.modules.offcampusjob.OffCampusJobRepository;
import com.placementassist.institute.modules.questionbank.Question;
import com.placementassist.institute.modules.questionbank.QuestionRepository;
import com.placementassist.institute.modules.resume.Resume;
import com.placementassist.institute.modules.resume.ResumeRepository;
import com.placementassist.institute.modules.student.Student;
import com.placementassist.institute.modules.student.StudentRepository;
import com.placementassist.placement.modules.application.PlacementApplicationEntity;
import com.placementassist.placement.modules.application.PlacementApplicationRepository;
import com.placementassist.placement.modules.drive.PlacementDrive;
import com.placementassist.placement.modules.drive.PlacementDriveRepository;
import com.placementassist.placement.modules.liveupdate.LiveUpdate;
import com.placementassist.placement.modules.liveupdate.LiveUpdateRepository;
import com.placementassist.portal.auth.PortalUser;
import com.placementassist.portal.auth.PortalUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Role-strict site-wide search & Gemini chatbot service.
 * Enforces role boundaries strictly from authenticated Spring Security authorities.
 */
@Service
public class AiAssistantService {

    private static final Logger log = LoggerFactory.getLogger(AiAssistantService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "can", "do", "for", "from",
            "give", "help", "how", "i", "in", "is", "it", "list", "me", "my", "of", "on",
            "or", "please", "find", "show", "tell", "that", "the", "this", "to", "what",
            "where", "which", "who", "with", "you", "your", "all", "any", "get", "see"
    );

    @Value("${gemini.api-key:}")
    private String configuredGeminiKey;

    @Value("${gemini.model:gemini-3.5-flash-lite}")
    private String geminiModel;

    private final PlacementDriveRepository placementDriveRepository;
    private final DriveRepository driveRepository;
    private final QuestionRepository questionRepository;
    private final ResumeRepository resumeRepository;
    private final StudentRepository studentRepository;
    private final PlacementApplicationRepository applicationRepository;
    private final InternshipRepository internshipRepository;
    private final HackathonRepository hackathonRepository;
    private final OffCampusJobRepository offCampusJobRepository;
    private final LiveUpdateRepository liveUpdateRepository;
    private final PortalUserRepository portalUserRepository;

    public AiAssistantService(
            PlacementDriveRepository placementDriveRepository,
            DriveRepository driveRepository,
            QuestionRepository questionRepository,
            ResumeRepository resumeRepository,
            StudentRepository studentRepository,
            PlacementApplicationRepository applicationRepository,
            InternshipRepository internshipRepository,
            HackathonRepository hackathonRepository,
            OffCampusJobRepository offCampusJobRepository,
            LiveUpdateRepository liveUpdateRepository,
            PortalUserRepository portalUserRepository) {
        this.placementDriveRepository = placementDriveRepository;
        this.driveRepository = driveRepository;
        this.questionRepository = questionRepository;
        this.resumeRepository = resumeRepository;
        this.studentRepository = studentRepository;
        this.applicationRepository = applicationRepository;
        this.internshipRepository = internshipRepository;
        this.hackathonRepository = hackathonRepository;
        this.offCampusJobRepository = offCampusJobRepository;
        this.liveUpdateRepository = liveUpdateRepository;
        this.portalUserRepository = portalUserRepository;
    }

    public record SearchMatch(String title, String subtitle, String type, String url) {}

    public record ChatTurn(String role, String text) {}

    public record ChatResult(
            String reply,
            String role,
            boolean aiPowered,
            boolean serverKeyConfigured,
            String activeModel,
            String fallbackReason,
            List<SearchMatch> matches) {}

    private record ScoredMatch(SearchMatch match, int score) {}

    public boolean isServerKeyConfigured() {
        return configuredGeminiKey != null && !configuredGeminiKey.isBlank();
    }

    public String getGeminiModel() {
        return (geminiModel == null || geminiModel.isBlank()) ? "gemini-3.5-flash-lite" : geminiModel.trim();
    }

    public String extractRole(Authentication auth) {
        if (auth == null || auth.getAuthorities() == null) return "STUDENT";
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String a = ga.getAuthority();
            if (a != null && a.startsWith("ROLE_")) {
                return a.substring(5).toUpperCase(Locale.ROOT);
            }
        }
        return "STUDENT";
    }

    public Map<String, Object> verifyKey(String clientApiKey) {
        String key = (clientApiKey != null && !clientApiKey.isBlank()) ? clientApiKey.trim() : (isServerKeyConfigured() ? configuredGeminiKey.trim() : "");
        if (key.isEmpty()) {
            return Map.of("valid", false, "message", "No Gemini API key provided.");
        }
        GeminiCallOutcome outcome = callGeminiRaw(key, "You are a health check.", List.of(new ChatTurn("user", "Reply with OK.")), "concise");
        if (outcome.text != null) {
            return Map.of("valid", true, "model", outcome.modelUsed, "message", "Key verified (" + outcome.modelUsed + ").");
        }
        return Map.of("valid", false, "message", outcome.errorReason != null ? outcome.errorReason : "Gemini key verification failed.");
    }

    @Transactional(readOnly = true)
    public ChatResult chat(String userQuery, List<ChatTurn> history, String responseStyle, String clientApiKey, Authentication auth) {
        String role = extractRole(auth);
        String email = auth != null ? auth.getName() : "";
        String query = userQuery == null ? "" : userQuery.trim();
        List<String> keywords = extractKeywords(query);

        List<ScoredMatch> scored = new ArrayList<>();

        // 1. Role-allowed navigation pages
        for (SearchMatch page : getAllowedPagesForRole(role)) {
            int s = scoreFields(keywords, page.title(), page.subtitle(), page.type());
            if (keywords.isEmpty() || s > 0) {
                scored.add(new ScoredMatch(page, s > 0 ? s + 2 : 1));
            }
        }

        // 2. Placement Drives (all authenticated roles)
        for (PlacementDrive d : placementDriveRepository.findAll()) {
            String co = d.getCompany() != null ? d.getCompany().getName() : "";
            int s = scoreFields(keywords, co + " " + safe(d.getTitle()), safe(d.getJobRoles()) + " " + safe(d.getStatus()) + " drive placement", "drive");
            if (s > 0) {
                scored.add(new ScoredMatch(new SearchMatch(
                        (co.isEmpty() ? d.getTitle() : co + " — " + d.getTitle()),
                        "Drive • " + safe(d.getPackageDetails()) + " • " + safe(d.getStatus()),
                        "Placement Drive",
                        "/placement/pages/1-drives/drive-detail.html?id=" + d.getId()
                ), s + 6));
            }
        }

        // 3. Company Question Bank (all authenticated roles)
        for (Question q : questionRepository.findAll()) {
            String co = q.getCompanyName() != null ? q.getCompanyName()
                    : (q.getDrive() != null && q.getDrive().getCompany() != null ? q.getDrive().getCompany().getName() : "");
            String yr = q.getAskedYear() != null ? q.getAskedYear().toString() : "";
            int s = scoreFields(keywords,
                    safe(q.getTitle()) + " " + co + " " + yr,
                    safe(q.getQuestion()) + " " + safe(q.getTags()) + " " + safe(q.getRole()) + " question interview",
                    "question");
            if (s > 0) {
                String label = safe(q.getTitle());
                if (label.isEmpty()) label = truncate(safe(q.getQuestion()), 68);
                scored.add(new ScoredMatch(new SearchMatch(
                        label,
                        (co.isEmpty() ? "Archive" : co) + " • Season " + (yr.isEmpty() ? "N/A" : yr) + " • " + q.getDifficulty(),
                        "Question Bank",
                        "/institute/pages/3-question-bank/question-list.html?search=" + urlEnc(co.isEmpty() ? label : co)
                ), s + 6));
            }
        }

        // 4. Internships, Hackathons & Off-Campus Jobs
        for (Internship i : internshipRepository.findAll()) {
            int s = scoreFields(keywords, safe(i.getCompany()) + " " + safe(i.getRole()), safe(i.getLocation()) + " " + safe(i.getSkillsRequired()) + " internship", "internship");
            if (s > 0) {
                scored.add(new ScoredMatch(new SearchMatch(
                        i.getCompany() + " — " + i.getRole(),
                        "Internship • " + safe(i.getLocation()),
                        "Internship",
                        "/institute/pages/8-internships/internship-list.html"
                ), s + 4));
            }
        }
        for (Hackathon h : hackathonRepository.findAll()) {
            int s = scoreFields(keywords, safe(h.getName()) + " " + safe(h.getOrganizer()), safe(h.getLocation()) + " hackathon contest", "hackathon");
            if (s > 0) {
                scored.add(new ScoredMatch(new SearchMatch(
                        h.getName(),
                        "Hackathon by " + safe(h.getOrganizer()) + " • " + safe(h.getPrize()),
                        "Hackathon",
                        "/institute/pages/7-hackathons/hackathon-list.html"
                ), s + 4));
            }
        }
        for (OffCampusJob j : offCampusJobRepository.findAll()) {
            int s = scoreFields(keywords, safe(j.getCompany()) + " " + safe(j.getRole()), safe(j.getSkillsRequired()) + " " + safe(j.getLocation()) + " job offcampus", "job");
            if (s > 0) {
                scored.add(new ScoredMatch(new SearchMatch(
                        j.getCompany() + " — " + j.getRole(),
                        "Off-Campus Opening • " + safe(j.getLocation()),
                        "Off-Campus Job",
                        "/institute/pages/9-offcampus-jobs/job-list.html"
                ), s + 4));
            }
        }

        // 5. Live Broadcast Notices
        for (LiveUpdate u : liveUpdateRepository.findTop20ByOrderByCreatedAtDesc()) {
            int s = scoreFields(keywords, safe(u.getTitle()), safe(u.getMessage()) + " " + safe(u.getCategory()) + " notice announcement update", "notice");
            if (s > 0) {
                scored.add(new ScoredMatch(new SearchMatch(
                        u.getTitle(),
                        safe(u.getCategory()) + " Notice",
                        "Live Notice",
                        "/placement/pages/5-live-updates/live-feed.html"
                ), s + 3));
            }
        }

        // 6. Role-Strict Personal vs Staff/Admin Records
        boolean isAdminTpo = "ADMIN".equals(role) || "DIRECTOR".equals(role) || "TPO".equals(role);
        boolean isStaffOrAbove = isAdminTpo || "STAFF".equals(role) || "FACULTY".equals(role);

        StringBuilder callerSummary = new StringBuilder();
        callerSummary.append("Authenticated user email: ").append(email).append(", Role: ").append(role).append(".\n");

        if ("STUDENT".equals(role)) {
            Optional<Student> stuOpt = studentRepository.findByEmail(email);
            if (stuOpt.isPresent()) {
                Student stu = stuOpt.get();
                List<Resume> myResumes = resumeRepository.findByStudentIdOrderByIsPrimaryDescVersionDesc(stu.getId());
                List<PlacementApplicationEntity> myApps = applicationRepository.findByRollNoOrEmail(stu.getRollNo(), email.toLowerCase(Locale.ROOT));

                callerSummary.append(String.format("Student Profile: %s (Roll %s, Branch %s, Year %s, CGPA %.2f, Eligible: %s). Saved Resumes: %d. Applications submitted: %d.\n",
                        stu.getName(), stu.getRollNo(), safe(stu.getBranch()), stu.getYear(), stu.getCgpa() != null ? stu.getCgpa() : 0.0,
                        Boolean.TRUE.equals(stu.getPlacementEligible()), myResumes.size(), myApps.size()));

                for (Resume r : myResumes) {
                    String rTitle = r.getTitle() != null ? r.getTitle() : "Resume v" + r.getVersion();
                    callerSummary.append(String.format("  - Resume #%d: '%s' (Role %s, ATS %d/100, Status %s, Primary=%s)\n",
                            r.getId(), rTitle, safe(r.getTargetRole()), r.getAtsScore() != null ? r.getAtsScore() : 0, r.getStatus(), Boolean.TRUE.equals(r.getIsPrimary())));
                    int s = scoreFields(keywords, rTitle + " " + safe(r.getTargetRole()), safe(r.getSkillsText()) + " resume ats cv", "resume");
                    if (s > 0 || qContains(query, "resume", "ats", "cv", "profile")) {
                        scored.add(new ScoredMatch(new SearchMatch(
                                rTitle,
                                "My Resume • ATS " + (r.getAtsScore() != null ? r.getAtsScore() : 0) + "/100 • " + r.getStatus(),
                                "My Resume",
                                "/institute/pages/6-resume-ats/ats-report.html?id=" + r.getId()
                        ), s + 8));
                    }
                }
                for (PlacementApplicationEntity app : myApps) {
                    String dt = app.getDrive() != null ? app.getDrive().getTitle() : "Drive";
                    int s = scoreFields(keywords, dt + " " + safe(app.getResumeTitle()), safe(app.getStatus()) + " application applied status", "application");
                    if (s > 0 || qContains(query, "application", "applied", "admit", "status")) {
                        scored.add(new ScoredMatch(new SearchMatch(
                                dt + " Application (" + app.getStatus() + ")",
                                "Resume: " + (app.getResumeTitle() != null ? app.getResumeTitle() : "Default"),
                                "My Application",
                                "/placement/pages/2-applications/my-applications.html"
                        ), s + 8));
                    }
                }
            }
        }

        if (isStaffOrAbove) {
            callerSummary.append(String.format("Staff Scope Totals: %d students, %d master drives, %d placement drives, %d questions, %d pending resumes.\n",
                    studentRepository.count(), driveRepository.count(), placementDriveRepository.count(), questionRepository.count(),
                    resumeRepository.countByStatus(ResumeStatus.PENDING)));
            for (Student stu : studentRepository.findAll()) {
                int s = scoreFields(keywords, stu.getName() + " " + stu.getRollNo(), safe(stu.getBranch()) + " " + safe(stu.getEmail()) + " student", "student");
                if (s > 0) {
                    scored.add(new ScoredMatch(new SearchMatch(
                            stu.getName() + " (" + stu.getRollNo() + ")",
                            safe(stu.getBranch()) + " • CGPA " + stu.getCgpa(),
                            "Student Record",
                            "/institute/pages/1-students/student-profile.html?id=" + stu.getId()
                    ), s + 5));
                }
            }
        }

        if (isAdminTpo) {
            for (PortalUser u : portalUserRepository.findAll()) {
                int s = scoreFields(keywords, safe(u.getName()) + " " + safe(u.getEmail()), safe(u.getRole() != null ? u.getRole().name() : "") + " user admin account id", "user");
                if (s > 0) {
                    scored.add(new ScoredMatch(new SearchMatch(
                            u.getName() + " (" + (u.getRole() != null ? u.getRole().name() : "") + ")",
                            u.getEmail(),
                            "Portal User",
                            "/admin/users.html"
                    ), s + 5));
                }
            }
        }

        // Sort strictly by relevance descending, deduplicate cleanly
        scored.sort((a, b) -> Integer.compare(b.score(), a.score()));
        List<SearchMatch> distinct = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ScoredMatch sm : scored) {
            String key = sm.match().title() + "::" + sm.match().url();
            if (seen.add(key)) {
                distinct.add(sm.match());
                if (distinct.size() >= 10) break;
            }
        }

        // Key priority: explicit client key overrides when server key is not set (or lets owner test custom key cleanly)
        String effectiveKey = (clientApiKey != null && !clientApiKey.isBlank())
                ? clientApiKey.trim()
                : (isServerKeyConfigured() ? configuredGeminiKey.trim() : "");

        String reply;
        boolean aiPowered = false;
        String activeModel = getGeminiModel();
        String fallbackReason = null;

        if (!effectiveKey.isEmpty() && !query.isEmpty()) {
            String systemPrompt = buildSystemPrompt(role, callerSummary.toString(), distinct, responseStyle);
            List<ChatTurn> turns = new ArrayList<>();
            if (history != null) {
                int start = Math.max(0, history.size() - 6);
                for (int i = start; i < history.size(); i++) {
                    ChatTurn t = history.get(i);
                    if (t != null && t.text() != null && !t.text().isBlank()) {
                        String r = "model".equalsIgnoreCase(t.role()) || "bot".equalsIgnoreCase(t.role()) ? "model" : "user";
                        turns.add(new ChatTurn(r, truncate(t.text().trim(), 600)));
                    }
                }
            }
            turns.add(new ChatTurn("user", query));

            GeminiCallOutcome outcome = callGeminiRaw(effectiveKey, systemPrompt, turns, responseStyle);
            if (outcome.text != null && !outcome.text.isBlank()) {
                reply = outcome.text;
                aiPowered = true;
                activeModel = outcome.modelUsed;
            } else {
                fallbackReason = outcome.errorReason;
                reply = buildFallbackReply(role, query, distinct, fallbackReason);
            }
        } else {
            reply = buildFallbackReply(role, query, distinct, null);
        }

        return new ChatResult(reply, role, aiPowered, isServerKeyConfigured(), activeModel, fallbackReason, distinct);
    }

    private String buildSystemPrompt(String role, String callerSummary, List<SearchMatch> allowedMatches, String responseStyle) {
        StringBuilder ctx = new StringBuilder();
        ctx.append("You are the embedded Placement Assistant AI inside the university Placement Portal.\n");
        ctx.append("STRICT ROLE & PRIVACY GUARDRAILS:\n");
        ctx.append("- Verified user role: ").append(role).append(".\n");
        ctx.append("- Answer strictly within the permissions of ").append(role).append(".\n");
        if ("STUDENT".equals(role)) {
            ctx.append("- NEVER claim access to admin tools, other students' personal data/resumes, or staff-only moderation pages.\n");
        }
        ctx.append("\nUSER CONTEXT:\n").append(callerSummary).append("\n");
        if (!allowedMatches.isEmpty()) {
            ctx.append("MATCHING VERIFIED ITEMS FOUND ON PORTAL (ONLY these links exist for this query):\n");
            for (int i = 0; i < Math.min(allowedMatches.size(), 8); i++) {
                SearchMatch m = allowedMatches.get(i);
                ctx.append("- [").append(m.type()).append("] ").append(m.title()).append(" (").append(m.subtitle()).append(")\n");
            }
        } else {
            ctx.append("No direct keyword matches were found in DB tables; give general guidance strictly for this user's role or suggest where to look on the portal.\n");
        }
        if ("detailed".equalsIgnoreCase(responseStyle)) {
            ctx.append("\nRESPONSE STYLE: Thorough and structured using short bullet points. Always refer to portal items by name without inventing markdown URLs; clickable cards appear below.");
        } else {
            ctx.append("\nRESPONSE STYLE: Crisp, direct, and helpful (2-5 lines or short bullets). Do not hallucinate URLs or output markdown links like [text](/#).");
        }
        return ctx.toString();
    }

    private record GeminiCallOutcome(String text, String modelUsed, String errorReason) {}

    private GeminiCallOutcome callGeminiRaw(String apiKey, String systemInstruction, List<ChatTurn> turns, String responseStyle) {
        List<String> modelsToTry = new ArrayList<>();
        String primary = getGeminiModel();
        modelsToTry.add(primary);
        if (!"gemini-3.5-flash-lite".equals(primary)) modelsToTry.add("gemini-3.5-flash-lite");
        if (!"gemini-2.5-flash".equals(primary)) modelsToTry.add("gemini-2.5-flash");

        String lastErr = null;
        for (String model : modelsToTry) {
            try {
                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + urlEnc(apiKey));

                List<Map<String, Object>> contents = new ArrayList<>();
                for (ChatTurn t : turns) {
                    contents.add(Map.of(
                            "role", t.role(),
                            "parts", List.of(Map.of("text", t.text()))
                    ));
                }

                Map<String, Object> genConfig = new LinkedHashMap<>();
                genConfig.put("temperature", 0.35);
                genConfig.put("maxOutputTokens", "detailed".equalsIgnoreCase(responseStyle) ? 1100 : 650);
                if (model.contains("2.5")) {
                    genConfig.put("thinkingConfig", Map.of("thinkingBudget", 0));
                }

                Map<String, Object> body = Map.of(
                        "systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
                        "contents", contents,
                        "generationConfig", genConfig
                );

                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(12000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(MAPPER.writeValueAsBytes(body));
                }

                int status = conn.getResponseCode();
                InputStream is = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
                String respText = is != null ? new String(is.readAllBytes(), StandardCharsets.UTF_8) : "";
                conn.disconnect();

                if (status >= 200 && status < 300) {
                    JsonNode root = MAPPER.readTree(respText);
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
                    log.warn("Gemini model {} returned {}: {}", model, status, apiMsg);
                    if (status == 400 || status == 401 || status == 403 || status == 429) {
                        break; // Auth/quota issue won't fix by retrying secondary model
                    }
                }
            } catch (Exception ex) {
                lastErr = ex.getMessage();
                log.warn("Gemini API call error on {}: {}", model, ex.getMessage());
            }
        }
        return new GeminiCallOutcome(null, primary, lastErr);
    }

    private String extractGeminiError(String json) {
        try {
            JsonNode err = MAPPER.readTree(json).path("error").path("message");
            return err.isMissingNode() ? truncate(json, 140) : err.asText();
        } catch (Exception e) {
            return truncate(json, 140);
        }
    }

    private String buildFallbackReply(String role, String query, List<SearchMatch> matches, String fallbackReason) {
        if (query.isEmpty()) {
            return "Hello! Logged in as " + role + ". Ask me to find drives, company yearwise questions, resumes, or pages allowed for your role.";
        }
        String note = (fallbackReason != null && !fallbackReason.isBlank())
                ? "Gemini fallback (" + truncate(fallbackReason, 90) + ") — showing local " + role + "-filtered results:\n"
                : "";
        if (matches.isEmpty()) {
            return note + "No matching " + role + "-accessible records found for \"" + query + "\". Try a company name (Google, Amazon), \"resume\", \"question bank\", or \"drives\".";
        }
        return note + "Found " + matches.size() + " role-permitted result(s) for " + role + ":";
    }

    private List<String> extractKeywords(String query) {
        if (query == null || query.isBlank()) return List.of();
        String[] raw = query.toLowerCase(Locale.ROOT).split("[^a-z0-9+#.-]+");
        List<String> out = new ArrayList<>();
        for (String w : raw) {
            if (w.length() >= 2 && !STOP_WORDS.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    private int scoreFields(List<String> keywords, String primary, String secondary, String categoryTag) {
        if (keywords.isEmpty()) return 0;
        String p = primary.toLowerCase(Locale.ROOT);
        String s = secondary.toLowerCase(Locale.ROOT);
        String c = categoryTag.toLowerCase(Locale.ROOT);
        int score = 0;
        for (String kw : keywords) {
            if (p.contains(kw)) score += 6;
            else if (s.contains(kw)) score += 3;
            else if (c.contains(kw)) score += 2;
        }
        return score;
    }

    private boolean qContains(String query, String... terms) {
        String ql = query.toLowerCase(Locale.ROOT);
        for (String t : terms) {
            if (ql.contains(t)) return true;
        }
        return false;
    }

    private List<SearchMatch> getAllowedPagesForRole(String role) {
        List<SearchMatch> pages = new ArrayList<>();
        pages.add(new SearchMatch("Choose Domain Gateway", "Switch between Academic & Placement hubs", "Page", "/choose-domain.html"));
        pages.add(new SearchMatch("Institute Dashboard", "Academic overview, upcoming drives & stats", "Page", "/institute/dashboard.html"));
        pages.add(new SearchMatch("Placement Dashboard", "Live recruitment season overview", "Page", "/placement/dashboard.html"));
        pages.add(new SearchMatch("Placement Drives", "Browse drives, CTCs, eligibility & apply", "Page", "/placement/pages/1-drives/drive-list.html"));
        pages.add(new SearchMatch("Question Bank (Company & Yearwise)", "Verified company questions grouped by year", "Page", "/institute/pages/3-question-bank/question-list.html"));
        pages.add(new SearchMatch("Practice Flashcard Mode", "Timed technical practice drill", "Page", "/institute/pages/3-question-bank/practice-mode.html"));
        pages.add(new SearchMatch("Resume & ATS Diagnostic Studio", "Real ATS scorer, keyword alignment & uploads", "Page", "/institute/pages/6-resume-ats/ats-report.html"));
        pages.add(new SearchMatch("National Hackathons", "Upcoming coding competitions", "Page", "/institute/pages/7-hackathons/hackathon-list.html"));
        pages.add(new SearchMatch("Internship Opportunities", "Verified internship listings", "Page", "/institute/pages/8-internships/internship-list.html"));
        pages.add(new SearchMatch("Off-Campus Job Openings", "External hiring listings", "Page", "/institute/pages/9-offcampus-jobs/job-list.html"));
        pages.add(new SearchMatch("Pre-Placement Talks", "Company briefings & Q&A", "Page", "/placement/pages/4-talks/talk-list.html"));
        pages.add(new SearchMatch("Live Notice Board", "Real-time announcements & shortlists", "Page", "/placement/pages/5-live-updates/live-feed.html"));
        pages.add(new SearchMatch("Results & Offers", "Selection results & offer seals", "Page", "/placement/pages/7-results/drive-results.html"));
        pages.add(new SearchMatch("Hall of Fame (Placed Students)", "Campus placement showcase", "Page", "/placement/pages/8-placed/placed-students.html"));
        pages.add(new SearchMatch("Notifications Stream", "Alerts and interview updates", "Page", "/placement/pages/11-notifications/notifications.html"));

        if ("STUDENT".equals(role)) {
            pages.add(new SearchMatch("My Student Profile & Multiple Resumes", "Manage ID card, transcripts & multiple resumes", "Page", "/institute/pages/1-students/student-profile.html"));
            pages.add(new SearchMatch("My Applications & Admit Pass", "Track applied drives & chosen resumes", "Page", "/placement/pages/2-applications/my-applications.html"));
            pages.add(new SearchMatch("Scan Attendance QR", "Mark placement stage check-in", "Page", "/placement/pages/6-attendance/scan.html"));
        }

        if ("ADMIN".equals(role) || "DIRECTOR".equals(role) || "TPO".equals(role) || "STAFF".equals(role) || "FACULTY".equals(role)) {
            pages.add(new SearchMatch("Student Directory", "Search & inspect student dossiers", "Page", "/institute/pages/1-students/student-list.html"));
            pages.add(new SearchMatch("Resumes Review Directory", "Approve or reject candidate resumes", "Page", "/institute/pages/6-resume-ats/resume-review.html"));
            pages.add(new SearchMatch("Class Attendance Sessions", "Track & mark classroom attendance", "Page", "/institute/pages/4-attendance/class/class-sessions.html"));
            pages.add(new SearchMatch("CRT Attendance Sessions", "Manage CRT training attendance", "Page", "/institute/pages/4-attendance/crt/crt-sessions.html"));
            pages.add(new SearchMatch("Drive Rounds Board", "Manage round evaluation outcomes", "Page", "/institute/pages/5-drive-rounds/rounds-board.html"));
        }

        if ("ADMIN".equals(role) || "DIRECTOR".equals(role) || "TPO".equals(role) || "COMPANY".equals(role)) {
            pages.add(new SearchMatch("Applicant Kanban Board", "Review & shortlist drive candidates", "Page", "/placement/pages/2-applications/application-board.html"));
            pages.add(new SearchMatch("Stage Management", "Configure recruitment evaluation stages", "Page", "/placement/pages/3-stages/stage-management.html"));
            pages.add(new SearchMatch("Mark Stage Attendance", "Generate QR & verify attendance", "Page", "/placement/pages/6-attendance/mark-attendance.html"));
        }

        if ("ADMIN".equals(role) || "DIRECTOR".equals(role) || "TPO".equals(role)) {
            pages.add(new SearchMatch("User Administration & ID Directory", "Create IDs, reset passwords & audit logs", "Admin Page", "/admin/users.html"));
            pages.add(new SearchMatch("Add Question to Bank", "Author or edit company questions", "Admin Page", "/institute/pages/3-question-bank/question-form.html"));
        }

        return pages;
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    private String urlEnc(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
