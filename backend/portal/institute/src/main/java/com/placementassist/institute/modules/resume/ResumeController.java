package com.placementassist.institute.modules.resume;

import com.placementassist.institute.common.enums.ResumeStatus;
import com.placementassist.institute.modules.resume.dto.RescoreResumeRequest;
import com.placementassist.institute.modules.resume.dto.ResumeDiagnosisResponse;
import com.placementassist.institute.modules.resume.dto.ResumeResponse;
import com.placementassist.institute.modules.resume.dto.ReviewResumeRequest;
import com.placementassist.institute.modules.student.Student;
import com.placementassist.institute.modules.student.StudentRepository;
import com.placementassist.shared.api.ApiResponse;
import com.placementassist.shared.api.PageResponse;
import com.placementassist.shared.exception.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/resumes")
@Tag(name = "Resume & ATS", description = "Student resume upload (PDF only, max 5MB), automated 100-pt ATS scoring, TPO review, and re-scoring")
public class ResumeController {

    private final ResumeService resumeService;
    private final StudentRepository studentRepository;

    public ResumeController(ResumeService resumeService, StudentRepository studentRepository) {
        this.resumeService = resumeService;
        this.studentRepository = studentRepository;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload resume (PDF/DOCX/TXT), parse real text, and compute 100-pt ATS score")
    public ResponseEntity<ApiResponse<ResumeResponse>> uploadResume(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "studentId", required = false) Long studentId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "targetRole", required = false) String targetRole,
            @RequestParam(value = "skillsText", required = false) String skillsText,
            @RequestParam(value = "jobDescription", required = false) String jobDescription,
            @RequestParam(value = "isPrimary", required = false) Boolean isPrimary,
            Authentication authentication) {

        Long targetStudentId = resolveStudentId(studentId, authentication);
        ResumeResponse response = resumeService.uploadResume(
                targetStudentId, file, title, targetRole, skillsText, jobDescription, isPrimary);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Resume uploaded and analyzed successfully", response));
    }

    @PostMapping
    @Operation(summary = "Create a structured profile resume from text/skills and compute ATS score")
    public ResponseEntity<ApiResponse<ResumeResponse>> createManualResume(
            @RequestBody java.util.Map<String, Object> body,
            Authentication authentication) {
        Long studentId = body.get("studentId") != null ? Long.valueOf(body.get("studentId").toString()) : null;
        Long targetStudentId = resolveStudentId(studentId, authentication);
        String title = (String) body.get("title");
        String targetRole = (String) body.get("targetRole");
        String skillsText = (String) body.get("skillsText");
        String content = (String) body.get("content");
        String jd = (String) body.get("jobDescription");
        Boolean isPrimary = body.get("isPrimary") != null ? Boolean.valueOf(body.get("isPrimary").toString()) : null;

        ResumeResponse response = resumeService.createManualResume(
                targetStudentId, title, targetRole, skillsText, content, jd, isPrimary);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Profile resume saved and scored successfully", response));
    }

    @GetMapping("/my")
    @Operation(summary = "Get all resumes belonging to the currently logged-in student")
    public ResponseEntity<ApiResponse<List<ResumeResponse>>> getMyResumes(Authentication authentication) {
        Long targetStudentId = resolveStudentId(null, authentication);
        return ResponseEntity.ok(ApiResponse.ok(resumeService.getStudentResumes(targetStudentId)));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Edit resume metadata/content and re-score")
    public ResponseEntity<ApiResponse<ResumeResponse>> updateResume(
            @PathVariable Long id,
            @RequestBody java.util.Map<String, Object> body,
            Authentication authentication) {
        boolean isStaff = hasStaffAuthority(authentication);
        String actor = authentication != null ? authentication.getName() : null;
        String title = (String) body.get("title");
        String targetRole = (String) body.get("targetRole");
        String skillsText = (String) body.get("skillsText");
        String content = (String) body.get("content");
        String jd = (String) body.get("jobDescription");
        Boolean isPrimary = body.get("isPrimary") != null ? Boolean.valueOf(body.get("isPrimary").toString()) : null;
        return ResponseEntity.ok(ApiResponse.ok("Resume updated successfully",
                resumeService.updateResume(id, actor, isStaff, title, targetRole, skillsText, content, isPrimary, jd)));
    }

    @PutMapping("/{id}/primary")
    @Operation(summary = "Mark a resume as the default/primary resume")
    public ResponseEntity<ApiResponse<ResumeResponse>> setPrimaryResume(
            @PathVariable Long id,
            Authentication authentication) {
        boolean isStaff = hasStaffAuthority(authentication);
        String actor = authentication != null ? authentication.getName() : null;
        return ResponseEntity.ok(ApiResponse.ok("Primary resume updated", resumeService.setPrimaryResume(id, actor, isStaff)));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a resume from student profile")
    public ResponseEntity<ApiResponse<Void>> deleteResume(
            @PathVariable Long id,
            Authentication authentication) {
        boolean isStaff = hasStaffAuthority(authentication);
        String actor = authentication != null ? authentication.getName() : null;
        resumeService.deleteResume(id, actor, isStaff);
        return ResponseEntity.ok(ApiResponse.message("Resume deleted successfully"));
    }

    @PostMapping("/analyze")
    @Operation(summary = "Run real ATS breakdown analysis on arbitrary resume text against a target JD or role")
    public ResponseEntity<ApiResponse<com.placementassist.institute.modules.resume.dto.AtsBreakdownDto>> analyzeText(
            @RequestBody java.util.Map<String, String> body) {
        String text = body.getOrDefault("text", "");
        String jd = body.getOrDefault("jobDescription", body.getOrDefault("targetRole", ""));
        return ResponseEntity.ok(ApiResponse.ok(resumeService.analyzeRawText(text, jd)));
    }

    @PostMapping("/diagnose")
    @Operation(summary = "Run Gemini AI + 100-pt ATS deep resume diagnosis on saved resume or raw text")
    public ResponseEntity<ApiResponse<ResumeDiagnosisResponse>> diagnoseWithGemini(
            @RequestBody java.util.Map<String, Object> body,
            @RequestHeader(value = "X-Gemini-Api-Key", required = false) String geminiApiKey) {
        Long resumeId = (body.get("resumeId") != null && !body.get("resumeId").toString().isBlank())
                ? Long.valueOf(body.get("resumeId").toString())
                : null;
        String text = body.get("text") != null ? body.get("text").toString() : null;
        String targetRole = body.get("targetRole") != null ? body.get("targetRole").toString() : null;
        String jd = body.get("jobDescription") != null ? body.get("jobDescription").toString() : null;

        ResumeDiagnosisResponse diagnosis = resumeService.diagnoseWithGemini(resumeId, text, targetRole, jd, geminiApiKey);
        return ResponseEntity.ok(ApiResponse.ok("Resume diagnosis generated", diagnosis));
    }

    @PostMapping(value = "/upload-diagnose", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload resume file (.PDF/.DOCX/.TXT), extract text, save if student linked, and run ATS + Gemini diagnosis")
    public ResponseEntity<ApiResponse<ResumeDiagnosisResponse>> uploadAndDiagnose(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "studentId", required = false) Long studentId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "targetRole", required = false) String targetRole,
            @RequestParam(value = "skillsText", required = false) String skillsText,
            @RequestParam(value = "jobDescription", required = false) String jobDescription,
            @RequestParam(value = "isPrimary", required = false) Boolean isPrimary,
            @RequestParam(value = "useGemini", required = false, defaultValue = "true") boolean useGemini,
            @RequestHeader(value = "X-Gemini-Api-Key", required = false) String geminiApiKey,
            Authentication authentication) {

        Long optionalStudentId = resolveOptionalStudentId(studentId, authentication);
        ResumeDiagnosisResponse result = resumeService.uploadAndDiagnose(
                optionalStudentId, file, title, targetRole, skillsText, jobDescription, isPrimary, useGemini, geminiApiKey);
        return ResponseEntity.status(result.savedToProfile() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.ok("Resume uploaded and diagnosed", result));
    }

    private Long resolveOptionalStudentId(Long studentId, Authentication authentication) {
        if (studentId != null) return studentId;
        if (authentication != null) {
            var linked = studentRepository.findByEmail(authentication.getName());
            if (linked.isPresent()) {
                return linked.get().getId();
            }
            if (hasStaffAuthority(authentication)) {
                return null; // Staff diagnostic-only upload without attaching to a student record
            }
        }
        return resolveStudentId(studentId, authentication);
    }

    private Long resolveStudentId(Long studentId, Authentication authentication) {
        if (studentId != null) return studentId;
        if (authentication != null) {
            Student student = studentRepository.findByEmail(authentication.getName())
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "STUDENT_NOT_FOUND",
                            "Current user is not linked to a student profile. Provide studentId."));
            return student.getId();
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "MISSING_STUDENT_ID", "studentId is required");
    }

    private boolean hasStaffAuthority(Authentication auth) {
        if (auth == null) return false;
        return auth.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().contains("ADMIN")
                        || a.getAuthority().contains("TPO")
                        || a.getAuthority().contains("DIRECTOR")
                        || a.getAuthority().contains("STAFF")
                        || a.getAuthority().contains("FACULTY"));
    }

    @GetMapping
    @Operation(summary = "List resumes with optional student and status filters")
    public ResponseEntity<ApiResponse<PageResponse<ResumeResponse>>> listResumes(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) ResumeStatus status,
            @PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {

        PageResponse<ResumeResponse> response = resumeService.listResumes(studentId, status, pageable);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get resume details and full ATS breakdown by ID")
    public ResponseEntity<ApiResponse<ResumeResponse>> getResumeById(@PathVariable Long id) {
        ResumeResponse response = resumeService.getResumeById(id);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @GetMapping("/student/{studentId}")
    @Operation(summary = "Get all resume versions for a specific student")
    public ResponseEntity<ApiResponse<List<ResumeResponse>>> getStudentResumes(@PathVariable Long studentId) {
        List<ResumeResponse> list = resumeService.getStudentResumes(studentId);
        return ResponseEntity.ok(ApiResponse.ok(list));
    }

    @PutMapping("/{id}/review")
    @PreAuthorize("hasAnyRole('TPO', 'DIRECTOR', 'ADMIN')")
    @Operation(summary = "Review a resume (Approve/Reject with feedback) - TPO/Admin only")
    public ResponseEntity<ApiResponse<ResumeResponse>> reviewResume(
            @PathVariable Long id,
            @Valid @RequestBody ReviewResumeRequest request,
            Authentication authentication) {

        String reviewer = authentication != null ? authentication.getName() : "TPO_STAFF";
        ResumeResponse response = resumeService.reviewResume(id, request, reviewer);
        return ResponseEntity.ok(ApiResponse.ok("Resume review updated successfully", response));
    }

    @PostMapping("/{id}/rescore")
    @Operation(summary = "Re-score existing resume against a specific job description")
    public ResponseEntity<ApiResponse<ResumeResponse>> rescoreResume(
            @PathVariable Long id,
            @Valid @RequestBody RescoreResumeRequest request) {

        ResumeResponse response = resumeService.rescoreResume(id, request);
        return ResponseEntity.ok(ApiResponse.ok("Resume re-scored successfully", response));
    }

    @GetMapping("/{id}/download")
    @Operation(summary = "Download the resume document")
    public ResponseEntity<Resource> downloadResume(@PathVariable Long id) {
        Resource resource = resumeService.loadResumeAsResource(id);
        String fname = resource.getFilename() != null ? resource.getFilename().toLowerCase() : "resume.pdf";
        MediaType mt = MediaType.APPLICATION_PDF;
        if (fname.endsWith(".txt") || fname.endsWith(".md")) {
            mt = MediaType.TEXT_PLAIN;
        } else if (fname.endsWith(".docx")) {
            mt = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        }
        return ResponseEntity.ok()
                .contentType(mt)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + resource.getFilename() + "\"")
                .body(resource);
    }
}
