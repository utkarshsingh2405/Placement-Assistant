package com.placementassist.placement.modules.feedback;

import com.placementassist.placement.integration.InstituteClient;
import com.placementassist.placement.integration.dto.StudentDto;
import com.placementassist.placement.modules.drive.PlacementDrive;
import com.placementassist.placement.modules.drive.PlacementDriveRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class PlacementFeedbackService {

    private final PlacementFeedbackRepository feedbackRepository;
    private final PlacementDriveRepository driveRepository;
    private final InstituteClient instituteClient;

    public PlacementFeedbackService(
            PlacementFeedbackRepository feedbackRepository,
            PlacementDriveRepository driveRepository,
            InstituteClient instituteClient) {
        this.feedbackRepository = feedbackRepository;
        this.driveRepository = driveRepository;
        this.instituteClient = instituteClient;
    }

    @Transactional(readOnly = true)
    public List<PlacementFeedbackResponse> getFeedbackForDrive(Long driveId) {
        return enrich(feedbackRepository.findByDriveIdOrderByCreatedAtDesc(driveId));
    }

    @Transactional(readOnly = true)
    public List<PlacementFeedbackResponse> getRecentFeedback() {
        return enrich(feedbackRepository.findAllByOrderByCreatedAtDesc());
    }

    @Transactional
    public PlacementFeedbackResponse submitFeedback(Map<String, Object> body, String fallbackRollNo, String actorEmail) {
        String companyName = str(body.get("companyName"));
        String roleTitle = str(body.get("roleTitle"));
        Long requestedDriveId = body.get("driveId") != null && !str(body.get("driveId")).isBlank()
                ? Long.valueOf(str(body.get("driveId")))
                : null;

        List<PlacementDrive> drives = driveRepository.findAll();
        PlacementDrive matchedDrive = null;
        if (requestedDriveId != null) {
            matchedDrive = drives.stream().filter(d -> d.getId().equals(requestedDriveId)).findFirst().orElse(null);
        }
        if (matchedDrive == null && !companyName.isBlank()) {
            String lc = companyName.toLowerCase(Locale.ROOT);
            matchedDrive = drives.stream()
                    .filter(d -> d.getCompany() != null && d.getCompany().getName() != null
                            && (d.getCompany().getName().toLowerCase(Locale.ROOT).contains(lc)
                            || lc.contains(d.getCompany().getName().toLowerCase(Locale.ROOT))))
                    .findFirst().orElse(null);
        }

        boolean customCompanyUsed = matchedDrive == null && !companyName.isBlank();
        Long resolvedDriveId = matchedDrive != null ? matchedDrive.getId()
                : (!drives.isEmpty() ? drives.get(0).getId() : 1L);

        String rollNo = str(body.get("rollNo"));
        if (rollNo.isBlank() && actorEmail != null && actorEmail.contains("@")) {
            // Try lookup by email prefix or fallback rollNo
            rollNo = fallbackRollNo != null && !fallbackRollNo.isBlank() ? fallbackRollNo : "21CS001";
        }
        if (rollNo.isBlank()) rollNo = "21CS001";
        rollNo = rollNo.toUpperCase(Locale.ROOT);

        Optional<StudentDto> studentOpt = instituteClient.getStudentByRollNo(rollNo);
        Long studentId = studentOpt.map(StudentDto::getId).orElse(null);

        String review = str(body.get("experienceReview"));
        if (review.isBlank()) review = str(body.get("roundSummary"));
        if (review.isBlank()) review = "Completed recruitment interview rounds.";

        // Embed explicit metadata header only if custom company or explicit role differs cleanly
        if (customCompanyUsed || !roleTitle.isBlank()) {
            String coTag = customCompanyUsed ? companyName
                    : (matchedDrive != null && matchedDrive.getCompany() != null ? matchedDrive.getCompany().getName() : "Campus Drive");
            String rTag = !roleTitle.isBlank() ? roleTitle
                    : (matchedDrive != null && matchedDrive.getJobRoles() != null ? matchedDrive.getJobRoles() : "Software Engineer");
            review = "[" + coTag + " | " + rTag + "] " + review;
        }

        String tips = str(body.get("tips"));
        if (tips.isBlank()) tips = str(body.get("advice"));

        int rating = 5;
        if (body.get("rating") != null) {
            try { rating = Math.max(1, Math.min(5, Integer.parseInt(str(body.get("rating"))))); } catch (Exception ignored) {}
        }

        String difficulty = str(body.get("difficulty")).toUpperCase(Locale.ROOT);
        if (!Set.of("EASY", "MEDIUM", "HARD", "VERY_HARD").contains(difficulty)) difficulty = "MEDIUM";

        int roundsCount = 3;
        if (body.get("roundsCount") != null && !str(body.get("roundsCount")).isBlank()) {
            try { roundsCount = Math.max(1, Math.min(10, Integer.parseInt(str(body.get("roundsCount"))))); } catch (Exception ignored) {}
        }

        PlacementFeedback saved = feedbackRepository.save(PlacementFeedback.builder()
                .driveId(resolvedDriveId)
                .studentId(studentId)
                .rollNo(rollNo)
                .rating(rating)
                .difficulty(difficulty)
                .roundsCount(roundsCount)
                .experienceReview(review)
                .tips(tips.isBlank() ? null : tips)
                .build());

        return enrich(List.of(saved)).get(0);
    }

    private List<PlacementFeedbackResponse> enrich(List<PlacementFeedback> rows) {
        if (rows.isEmpty()) return List.of();
        Map<Long, PlacementDrive> driveMap = new HashMap<>();
        for (PlacementDrive d : driveRepository.findAll()) {
            driveMap.put(d.getId(), d);
        }
        Map<String, StudentDto> studentCache = new HashMap<>();

        List<PlacementFeedbackResponse> out = new ArrayList<>(rows.size());
        for (PlacementFeedback f : rows) {
            PlacementDrive drv = driveMap.get(f.getDriveId());
            String companyName = (drv != null && drv.getCompany() != null && drv.getCompany().getName() != null)
                    ? drv.getCompany().getName()
                    : "Enterprise Partner";
            String driveTitle = drv != null ? drv.getTitle() : "Campus Recruitment Drive";
            String roleTitle = (drv != null && drv.getJobRoles() != null && !drv.getJobRoles().isBlank())
                    ? drv.getJobRoles()
                    : "Software Engineer";

            String rawReview = f.getExperienceReview() != null ? f.getExperienceReview().trim() : "";
            String cleanReview = rawReview;
            if (rawReview.startsWith("[") && rawReview.contains("] ")) {
                int endIdx = rawReview.indexOf("] ");
                String tag = rawReview.substring(1, endIdx);
                cleanReview = rawReview.substring(endIdx + 2).trim();
                String[] parts = tag.split("\\|", 2);
                if (parts.length >= 1 && !parts[0].trim().isBlank()) companyName = parts[0].trim();
                if (parts.length == 2 && !parts[1].trim().isBlank()) roleTitle = parts[1].trim();
            }

            String roll = f.getRollNo() != null ? f.getRollNo().trim() : "";
            StudentDto stu = null;
            if (!roll.isBlank()) {
                stu = studentCache.computeIfAbsent(roll.toUpperCase(Locale.ROOT),
                        r -> instituteClient.getStudentByRollNo(r).orElse(null));
            }
            if (stu == null && f.getStudentId() != null) {
                stu = instituteClient.getStudentById(f.getStudentId()).orElse(null);
            }

            String studentName = stu != null && stu.getName() != null ? stu.getName() : ("Candidate " + (roll.isBlank() ? "Anonymous" : roll));
            String branch = stu != null && stu.getBranch() != null ? stu.getBranch() : "B.Tech CSE";

            out.add(new PlacementFeedbackResponse(
                    f.getId(),
                    f.getDriveId(),
                    companyName,
                    driveTitle,
                    roleTitle,
                    stu != null ? stu.getId() : f.getStudentId(),
                    roll,
                    studentName,
                    branch,
                    f.getRating(),
                    f.getDifficulty(),
                    f.getRoundsCount(),
                    cleanReview,
                    cleanReview,
                    f.getTips(),
                    f.getTips(),
                    f.getCreatedAt()
            ));
        }
        return out;
    }

    private String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
