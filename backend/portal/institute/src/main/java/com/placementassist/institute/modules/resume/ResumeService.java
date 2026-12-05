package com.placementassist.institute.modules.resume;

import com.placementassist.institute.common.enums.ResumeStatus;
import com.placementassist.institute.config.FileStorageConfig;
import com.placementassist.institute.modules.resume.dto.AtsBreakdownDto;
import com.placementassist.institute.modules.resume.dto.RescoreResumeRequest;
import com.placementassist.institute.modules.resume.dto.ResumeDiagnosisResponse;
import com.placementassist.institute.modules.resume.dto.ResumeResponse;
import com.placementassist.institute.modules.resume.dto.ReviewResumeRequest;
import com.placementassist.institute.modules.student.Student;
import com.placementassist.institute.modules.student.StudentRepository;
import com.placementassist.shared.api.PageResponse;
import com.placementassist.shared.exception.ApiException;
import com.placementassist.shared.exception.NotFoundException;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Service managing student resume upload, Apache PDFBox text extraction,
 * automated 100-point ATS evaluation, staff reviews, and re-scoring.
 */
@Service
public class ResumeService {

    private final ResumeRepository resumeRepository;
    private final StudentRepository studentRepository;
    private final FileStorageConfig fileStorageConfig;
    private final AtsScorer atsScorer;
    private final ResumeMapper mapper;
    private final GeminiResumeDiagnosticService geminiDiagnosticService;

    public ResumeService(
            ResumeRepository resumeRepository,
            StudentRepository studentRepository,
            FileStorageConfig fileStorageConfig,
            AtsScorer atsScorer,
            ResumeMapper mapper,
            GeminiResumeDiagnosticService geminiDiagnosticService) {
        this.resumeRepository = resumeRepository;
        this.studentRepository = studentRepository;
        this.fileStorageConfig = fileStorageConfig;
        this.atsScorer = atsScorer;
        this.mapper = mapper;
        this.geminiDiagnosticService = geminiDiagnosticService;
    }

    @Transactional
    public ResumeResponse uploadResume(Long studentId, MultipartFile file, String targetJobDescription) {
        return uploadResume(studentId, file, null, null, null, targetJobDescription, null);
    }

    @Transactional
    public ResumeResponse uploadResume(Long studentId, MultipartFile file, String title, String targetRole, String skillsText, String targetJobDescription, Boolean isPrimary) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new NotFoundException("Student", studentId));

        if (file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "Uploaded resume file cannot be empty");
        }

        String subFolder = "student_" + student.getRollNo();
        String fileUrl = fileStorageConfig.storeFile(file, subFolder);

        byte[] fileBytes;
        try {
            fileBytes = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FILE_READ_ERROR", "Failed to read uploaded file: " + e.getMessage());
        }

        String extractedText = atsScorer.extractText(fileBytes, file.getOriginalFilename());
        String jdOrRole = (targetJobDescription != null && !targetJobDescription.isBlank()) ? targetJobDescription : targetRole;
        AtsBreakdownDto breakdown = atsScorer.scoreResume(extractedText, jdOrRole);
        String breakdownJson = atsScorer.toJson(breakdown);

        List<Resume> existing = resumeRepository.findByStudentIdOrderByVersionDesc(studentId);
        int nextVersion = existing.isEmpty() ? 1 : (existing.get(0).getVersion() + 1);
        boolean makePrimary = Boolean.TRUE.equals(isPrimary) || existing.isEmpty();
        if (makePrimary) {
            clearPrimaryFlag(existing);
        }

        String resolvedTitle = (title != null && !title.isBlank())
                ? title.trim()
                : stripExtension(file.getOriginalFilename(), "Resume v" + nextVersion);

        Resume resume = Resume.builder()
                .student(student)
                .fileUrl(fileUrl)
                .title(resolvedTitle)
                .targetRole(targetRole != null ? targetRole.trim() : "SDE_FULLTIME")
                .skillsText(skillsText != null ? skillsText.trim() : null)
                .extractedText(extractedText)
                .isPrimary(makePrimary)
                .version(nextVersion)
                .status(ResumeStatus.PENDING)
                .atsScore(breakdown.totalScore())
                .atsBreakdown(breakdownJson)
                .feedback(null)
                .reviewedBy(null)
                .build();

        Resume saved = resumeRepository.save(resume);
        return mapper.toResponse(saved, breakdown);
    }

    @Transactional
    public ResumeResponse createManualResume(Long studentId, String title, String targetRole, String skillsText, String resumeContent, String jobDescription, Boolean isPrimary) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new NotFoundException("Student", studentId));

        if (resumeContent == null || resumeContent.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_CONTENT", "Resume content text is required");
        }

        String fullText = buildCombinedText(student, title, skillsText, resumeContent);
        String jdOrRole = (jobDescription != null && !jobDescription.isBlank()) ? jobDescription : targetRole;
        AtsBreakdownDto breakdown = atsScorer.scoreResume(fullText, jdOrRole);
        String breakdownJson = atsScorer.toJson(breakdown);

        List<Resume> existing = resumeRepository.findByStudentIdOrderByVersionDesc(studentId);
        int nextVersion = existing.isEmpty() ? 1 : (existing.get(0).getVersion() + 1);
        boolean makePrimary = Boolean.TRUE.equals(isPrimary) || existing.isEmpty();
        if (makePrimary) {
            clearPrimaryFlag(existing);
        }

        String virtualFileUrl = "profile_" + student.getRollNo() + "_v" + nextVersion + ".txt";
        try {
            Path sub = fileStorageConfig.getUploadLocation().resolve("student_" + student.getRollNo());
            Files.createDirectories(sub);
            String fname = java.util.UUID.randomUUID() + "_resume_v" + nextVersion + ".txt";
            Files.writeString(sub.resolve(fname), fullText);
            virtualFileUrl = "student_" + student.getRollNo() + "/" + fname;
        } catch (IOException ignored) {}

        Resume resume = Resume.builder()
                .student(student)
                .fileUrl(virtualFileUrl)
                .title(title != null && !title.isBlank() ? title.trim() : ("Profile Resume v" + nextVersion))
                .targetRole(targetRole != null && !targetRole.isBlank() ? targetRole.trim() : "SDE_FULLTIME")
                .skillsText(skillsText != null ? skillsText.trim() : null)
                .extractedText(fullText)
                .isPrimary(makePrimary)
                .version(nextVersion)
                .status(ResumeStatus.PENDING)
                .atsScore(breakdown.totalScore())
                .atsBreakdown(breakdownJson)
                .build();

        Resume saved = resumeRepository.save(resume);
        return mapper.toResponse(saved, breakdown);
    }

    @Transactional
    public ResumeResponse updateResume(Long id, String actorEmail, boolean isStaff, String title, String targetRole, String skillsText, String resumeContent, Boolean isPrimary, String jobDescription) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));
        verifyOwnership(resume, actorEmail, isStaff);

        if (title != null && !title.isBlank()) resume.setTitle(title.trim());
        if (targetRole != null && !targetRole.isBlank()) resume.setTargetRole(targetRole.trim());
        if (skillsText != null) resume.setSkillsText(skillsText.trim());

        if (Boolean.TRUE.equals(isPrimary)) {
            List<Resume> allForStu = resumeRepository.findByStudentIdOrderByVersionDesc(resume.getStudent().getId());
            clearPrimaryFlag(allForStu);
            resume.setIsPrimary(true);
        } else if (Boolean.FALSE.equals(isPrimary)) {
            resume.setIsPrimary(false);
        }

        String textToScore = (resumeContent != null && !resumeContent.isBlank())
                ? resumeContent.trim()
                : resolveTextForResume(resume);
        if (skillsText != null && !skillsText.isBlank() && !textToScore.toLowerCase().contains(skillsText.toLowerCase())) {
            textToScore = textToScore + "\nSKILLS:\n" + skillsText.trim();
        }
        resume.setExtractedText(textToScore);

        String jdOrRole = (jobDescription != null && !jobDescription.isBlank()) ? jobDescription : resume.getTargetRole();
        AtsBreakdownDto breakdown = atsScorer.scoreResume(textToScore, jdOrRole);
        resume.setAtsScore(breakdown.totalScore());
        resume.setAtsBreakdown(atsScorer.toJson(breakdown));

        Resume saved = resumeRepository.save(resume);
        return mapper.toResponse(saved, breakdown);
    }

    @Transactional
    public ResumeResponse setPrimaryResume(Long id, String actorEmail, boolean isStaff) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));
        verifyOwnership(resume, actorEmail, isStaff);

        List<Resume> allForStu = resumeRepository.findByStudentIdOrderByVersionDesc(resume.getStudent().getId());
        clearPrimaryFlag(allForStu);
        resume.setIsPrimary(true);
        Resume saved = resumeRepository.save(resume);
        return mapper.toResponse(saved);
    }

    @Transactional
    public void deleteResume(Long id, String actorEmail, boolean isStaff) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));
        verifyOwnership(resume, actorEmail, isStaff);

        Long stuId = resume.getStudent().getId();
        boolean wasPrimary = Boolean.TRUE.equals(resume.getIsPrimary());
        try {
            if (resume.getFileUrl() != null && !resume.getFileUrl().startsWith("/")) {
                Files.deleteIfExists(fileStorageConfig.loadFileAsPath(resume.getFileUrl()));
            }
        } catch (IOException ignored) {}

        resumeRepository.delete(resume);
        if (wasPrimary) {
            resumeRepository.findTopByStudentIdOrderByVersionDesc(stuId).ifPresent(next -> {
                next.setIsPrimary(true);
                resumeRepository.save(next);
            });
        }
    }

    public AtsBreakdownDto analyzeRawText(String resumeText, String jobDescription) {
        return atsScorer.scoreResume(resumeText, jobDescription);
    }

    /**
     * Runs ATS + Gemini AI diagnosis on a saved resume or supplied resume text.
     */
    @Transactional(readOnly = true)
    public ResumeDiagnosisResponse diagnoseWithGemini(
            Long resumeId,
            String rawText,
            String targetRole,
            String jobDescription,
            String geminiApiKeyOverride) {

        ResumeResponse savedResume = null;
        String effectiveText = rawText != null ? rawText.trim() : "";
        String effectiveRole = (targetRole != null && !targetRole.isBlank()) ? targetRole.trim() : "SDE_FULLTIME";
        String fileName = "pasted-resume.txt";

        if (resumeId != null) {
            Resume resume = resumeRepository.findById(resumeId)
                    .orElseThrow(() -> new NotFoundException("Resume", resumeId));
            savedResume = mapper.toResponse(resume);
            if (effectiveText.isBlank()) {
                effectiveText = resolveTextForResume(resume);
            }
            if ((targetRole == null || targetRole.isBlank()) && resume.getTargetRole() != null) {
                effectiveRole = resume.getTargetRole();
            }
            if (resume.getTitle() != null && !resume.getTitle().isBlank()) {
                fileName = resume.getTitle();
            }
        }

        String jdOrRole = (jobDescription != null && !jobDescription.isBlank()) ? jobDescription.trim() : effectiveRole;
        AtsBreakdownDto breakdown = atsScorer.scoreResume(effectiveText, jdOrRole);
        ResumeDiagnosisResponse.GeminiDiagnosisResult aiResult = geminiDiagnosticService.diagnose(
                effectiveText, effectiveRole, jobDescription, breakdown, geminiApiKeyOverride);

        return new ResumeDiagnosisResponse(
                savedResume,
                savedResume != null,
                fileName,
                effectiveText,
                breakdown,
                aiResult
        );
    }

    /**
     * Parses an uploaded PDF/DOCX/TXT resume, computes 100-pt ATS breakdown, optionally saves
     * it to a student profile when studentId is resolved, and runs Gemini AI diagnosis.
     */
    @Transactional
    public ResumeDiagnosisResponse uploadAndDiagnose(
            Long studentIdOrNull,
            MultipartFile file,
            String title,
            String targetRole,
            String skillsText,
            String jobDescription,
            Boolean isPrimary,
            boolean useGemini,
            String geminiApiKeyOverride) {

        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "Uploaded resume file cannot be empty");
        }

        String resolvedRole = (targetRole != null && !targetRole.isBlank()) ? targetRole.trim() : "SDE_FULLTIME";
        String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "uploaded-resume.pdf";

        ResumeResponse savedResume = null;
        String extractedText;
        AtsBreakdownDto breakdown;

        if (studentIdOrNull != null) {
            savedResume = uploadResume(studentIdOrNull, file, title, resolvedRole, skillsText, jobDescription, isPrimary);
            extractedText = savedResume.extractedText() != null ? savedResume.extractedText() : "";
            breakdown = savedResume.atsBreakdown() != null
                    ? savedResume.atsBreakdown()
                    : atsScorer.scoreResume(extractedText, (jobDescription != null && !jobDescription.isBlank()) ? jobDescription : resolvedRole);
        } else {
            byte[] bytes;
            try {
                bytes = file.getBytes();
            } catch (IOException e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FILE_READ_ERROR", "Failed to read uploaded file: " + e.getMessage());
            }
            extractedText = atsScorer.extractText(bytes, fileName);
            String jdOrRole = (jobDescription != null && !jobDescription.isBlank()) ? jobDescription : resolvedRole;
            breakdown = atsScorer.scoreResume(extractedText, jdOrRole);
        }

        ResumeDiagnosisResponse.GeminiDiagnosisResult aiResult = useGemini
                ? geminiDiagnosticService.diagnose(extractedText, resolvedRole, jobDescription, breakdown, geminiApiKeyOverride)
                : geminiDiagnosticService.diagnose(extractedText, resolvedRole, jobDescription, breakdown, "");

        return new ResumeDiagnosisResponse(
                savedResume,
                savedResume != null,
                fileName,
                extractedText,
                breakdown,
                aiResult
        );
    }

    @Transactional(readOnly = true)
    public ResumeResponse getResumeById(Long id) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));
        return mapper.toResponse(resume);
    }

    @Transactional(readOnly = true)
    public PageResponse<ResumeResponse> listResumes(Long studentId, ResumeStatus status, Pageable pageable) {
        Page<Resume> page;
        if (studentId != null) {
            page = resumeRepository.findByStudentId(studentId, pageable);
        } else if (status != null) {
            page = resumeRepository.findByStatus(status, pageable);
        } else {
            page = resumeRepository.findAll(pageable);
        }

        List<ResumeResponse> content = page.getContent().stream()
                .map(mapper::toResponse)
                .toList();

        return PageResponse.<ResumeResponse>builder()
                .content(content)
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .build();
    }

    @Transactional(readOnly = true)
    public List<ResumeResponse> getStudentResumes(Long studentId) {
        if (!studentRepository.existsById(studentId)) {
            throw new NotFoundException("Student", studentId);
        }
        return resumeRepository.findByStudentIdOrderByIsPrimaryDescVersionDesc(studentId).stream()
                .map(mapper::toResponse)
                .toList();
    }

    @Transactional
    public ResumeResponse reviewResume(Long id, ReviewResumeRequest request, String reviewerName) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));

        resume.setStatus(request.status());
        resume.setFeedback(request.feedback());
        resume.setReviewedBy(reviewerName != null ? reviewerName : "TPO_STAFF");

        Resume updated = resumeRepository.save(resume);
        return mapper.toResponse(updated);
    }

    @Transactional
    public ResumeResponse rescoreResume(Long id, RescoreResumeRequest request) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));

        String extractedText = resolveTextForResume(resume);
        if (resume.getExtractedText() == null || resume.getExtractedText().isBlank()) {
            resume.setExtractedText(extractedText);
        }

        AtsBreakdownDto breakdown = atsScorer.scoreResume(extractedText, request.jobDescription());
        String breakdownJson = atsScorer.toJson(breakdown);

        resume.setAtsScore(breakdown.totalScore());
        resume.setAtsBreakdown(breakdownJson);

        Resume saved = resumeRepository.save(resume);
        return mapper.toResponse(saved, breakdown);
    }

    @Transactional(readOnly = true)
    public Resource loadResumeAsResource(Long id) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Resume", id));

        Path filePath = fileStorageConfig.loadFileAsPath(resume.getFileUrl());
        try {
            Resource resource = new UrlResource(filePath.toUri());
            if (resource.exists() && resource.isReadable()) {
                return resource;
            }
            String text = resolveTextForResume(resume);
            return new org.springframework.core.io.ByteArrayResource(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
                @Override
                public String getFilename() {
                    return (resume.getStudent().getRollNo() + "_resume_v" + resume.getVersion() + ".txt");
                }
            };
        } catch (MalformedURLException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FILE_URL_ERROR", "Error constructing file URL: " + e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public Optional<Resume> getLatestApprovedResume(Long studentId) {
        return resumeRepository.findTopByStudentIdAndIsPrimaryTrueOrderByVersionDesc(studentId)
                .or(() -> resumeRepository.findTopByStudentIdAndStatusOrderByVersionDesc(studentId, ResumeStatus.APPROVED))
                .or(() -> resumeRepository.findTopByStudentIdOrderByVersionDesc(studentId));
    }

    private void clearPrimaryFlag(List<Resume> resumes) {
        for (Resume r : resumes) {
            if (Boolean.TRUE.equals(r.getIsPrimary())) {
                r.setIsPrimary(false);
                resumeRepository.save(r);
            }
        }
    }

    private void verifyOwnership(Resume resume, String actorEmail, boolean isStaff) {
        if (isStaff) return;
        if (actorEmail == null || resume.getStudent() == null
                || !actorEmail.equalsIgnoreCase(resume.getStudent().getEmail())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You can only modify your own resumes.");
        }
    }

    private String resolveTextForResume(Resume resume) {
        if (resume.getFileUrl() != null && !resume.getFileUrl().startsWith("/")) {
            Path filePath = fileStorageConfig.loadFileAsPath(resume.getFileUrl());
            if (Files.exists(filePath) && Files.isRegularFile(filePath)) {
                try {
                    return atsScorer.extractText(Files.readAllBytes(filePath), resume.getFileUrl());
                } catch (Exception ignored) {}
            }
        }
        if (resume.getExtractedText() != null && !resume.getExtractedText().isBlank()) {
            return resume.getExtractedText();
        }
        Student s = resume.getStudent();
        return buildCombinedText(s, resume.getTitle(), resume.getSkillsText(), null);
    }

    private String buildCombinedText(Student s, String title, String skillsText, String bodyText) {
        StringBuilder sb = new StringBuilder();
        if (s != null) {
            sb.append(s.getName()).append("\n");
            sb.append("Email: ").append(s.getEmail() != null ? s.getEmail() : "")
              .append(" | Phone: ").append(s.getPhone() != null ? s.getPhone() : "").append("\n");
            if (s.getLinkedin() != null) sb.append("LinkedIn: ").append(s.getLinkedin()).append("\n");
            if (s.getGithub() != null) sb.append("GitHub: ").append(s.getGithub()).append("\n");
            sb.append("EDUCATION:\nB.Tech in ").append(s.getBranch()).append(" | CGPA: ").append(s.getCgpa()).append("\n");
        }
        if (title != null && !title.isBlank()) sb.append("TARGET PROFILE: ").append(title).append("\n");
        if (skillsText != null && !skillsText.isBlank()) sb.append("SKILLS:\n").append(skillsText).append("\n");
        if (bodyText != null && !bodyText.isBlank()) sb.append("\n").append(bodyText).append("\n");
        return sb.toString();
    }

    private String stripExtension(String filename, String fallback) {
        if (filename == null || filename.isBlank()) return fallback;
        int dot = filename.lastIndexOf('.');
        String base = dot > 0 ? filename.substring(0, dot) : filename;
        return base.replace('_', ' ').replace('-', ' ').trim();
    }
}
