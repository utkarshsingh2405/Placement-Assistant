package com.placementassist.placement.modules.application;

import com.placementassist.placement.integration.InstituteClient;
import com.placementassist.placement.integration.dto.ResumeDto;
import com.placementassist.placement.integration.dto.StudentDto;
import com.placementassist.placement.modules.drive.PlacementDrive;
import com.placementassist.placement.modules.drive.PlacementDriveRepository;
import com.placementassist.placement.modules.stage.PlacementStage;
import com.placementassist.placement.modules.stage.PlacementStageRepository;
import com.placementassist.shared.exception.ConflictException;
import com.placementassist.shared.exception.NotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class PlacementApplicationService {

    private final PlacementApplicationRepository applicationRepository;
    private final PlacementDriveRepository driveRepository;
    private final PlacementStageRepository stageRepository;
    private final InstituteClient instituteClient;

    public PlacementApplicationService(
            PlacementApplicationRepository applicationRepository,
            PlacementDriveRepository driveRepository,
            PlacementStageRepository stageRepository,
            InstituteClient instituteClient) {
        this.applicationRepository = applicationRepository;
        this.driveRepository = driveRepository;
        this.stageRepository = stageRepository;
        this.instituteClient = instituteClient;
    }

    @Transactional
    public PlacementApplicationEntity apply(Long driveId, String rollNo, String studentName, String email) {
        return apply(driveId, rollNo, studentName, email, null);
    }

    @Transactional
    public PlacementApplicationEntity apply(Long driveId, String rollNo, String studentName, String email, Long selectedResumeId) {
        String normalizedRoll = (rollNo != null ? rollNo : "").toUpperCase().trim();

        Optional<StudentDto> studentOpt = normalizedRoll.isBlank()
                ? Optional.empty()
                : instituteClient.getStudentByRollNo(normalizedRoll);
        if (studentOpt.isEmpty() && email != null && !email.isBlank()) {
            studentOpt = instituteClient.getStudentByEmail(email.trim());
            if (studentOpt.isPresent() && studentOpt.get().getRollNo() != null && !studentOpt.get().getRollNo().isBlank()) {
                normalizedRoll = studentOpt.get().getRollNo().toUpperCase().trim();
            }
        }

        if (normalizedRoll.isBlank()) {
            normalizedRoll = "21CS001";
        }

        final Long requestedDriveId = driveId;
        if (applicationRepository.existsByDriveIdAndRollNo(requestedDriveId, normalizedRoll)) {
            throw new ConflictException("You have already submitted an application for this drive.");
        }

        PlacementDrive drive = driveRepository.findById(requestedDriveId)
                .or(() -> driveRepository.findByInstituteDriveId(requestedDriveId))
                .orElseThrow(() -> new NotFoundException("Placement Drive", requestedDriveId));
        if (applicationRepository.existsByDriveIdAndRollNo(drive.getId(), normalizedRoll)) {
            throw new ConflictException("You have already submitted an application for this drive.");
        }

        Long studentId = null;
        Long resumeId = null;
        String resumeTitle = null;
        String resumeUrl = null;
        Integer atsScore = null;

        if (studentOpt.isPresent()) {
            StudentDto s = studentOpt.get();
            studentId = s.getId();
            if (studentName == null || studentName.isBlank()) {
                studentName = s.getName();
            }
            if (email == null || email.isBlank()) {
                email = s.getEmail();
            }

            Optional<ResumeDto> chosenResume = Optional.empty();
            if (selectedResumeId != null) {
                Optional<ResumeDto> byId = instituteClient.getResumeById(selectedResumeId);
                if (byId.isPresent() && (byId.get().getStudentId() == null || byId.get().getStudentId().equals(s.getId()))) {
                    chosenResume = byId;
                }
            }
            if (chosenResume.isEmpty()) {
                chosenResume = instituteClient.getApprovedResume(s.getId());
            }
            if (chosenResume.isPresent()) {
                ResumeDto r = chosenResume.get();
                resumeId = r.getId();
                resumeTitle = (r.getTitle() != null && !r.getTitle().isBlank()) ? r.getTitle() : ("Resume v" + (r.getVersion() != null ? r.getVersion() : 1));
                resumeUrl = r.getFileUrl();
                atsScore = r.getAtsScore();
            }
        }

        // Get initial stage for this drive
        PlacementStage initialStage = stageRepository.findByDriveIdAndStageOrder(driveId, 1)
                .orElse(null);

        PlacementApplicationEntity app = PlacementApplicationEntity.builder()
                .drive(drive)
                .studentId(studentId)
                .rollNo(normalizedRoll)
                .studentName(studentName != null ? studentName : normalizedRoll)
                .email(email != null ? email : normalizedRoll + "@college.edu")
                .status("APPLIED")
                .currentStage(initialStage)
                .resumeId(resumeId)
                .resumeTitle(resumeTitle)
                .resumeUrl(resumeUrl)
                .atsScore(atsScore)
                .build();

        return applicationRepository.save(app);
    }

    @Transactional(readOnly = true)
    public Page<PlacementApplicationEntity> getApplicationsForDrive(Long driveId, String status, Pageable pageable) {
        if (status != null && !status.isBlank()) {
            return applicationRepository.findByDriveIdAndStatus(driveId, status.toUpperCase().trim(), pageable);
        }
        return applicationRepository.findByDriveId(driveId, pageable);
    }

    @Transactional(readOnly = true)
    public List<PlacementApplicationEntity> getAllApplications() {
        return applicationRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<PlacementApplicationEntity> getMyApplications(String rollNo) {
        return getMyApplications(rollNo, null);
    }

    @Transactional(readOnly = true)
    public List<PlacementApplicationEntity> getMyApplications(String rollNo, String email) {
        String cleanRoll = rollNo != null && !rollNo.isBlank() ? rollNo.toUpperCase().trim() : null;
        String cleanEmail = email != null && !email.isBlank() ? email.toLowerCase().trim() : null;

        if (cleanRoll == null && cleanEmail != null) {
            cleanRoll = instituteClient.getStudentByEmail(cleanEmail)
                    .map(StudentDto::getRollNo)
                    .filter(r -> r != null && !r.isBlank())
                    .map(r -> r.toUpperCase().trim())
                    .orElse(null);
        }

        if (cleanRoll != null && cleanEmail != null) {
            return applicationRepository.findByRollNoOrEmail(cleanRoll, cleanEmail);
        } else if (cleanRoll != null) {
            return applicationRepository.findByRollNo(cleanRoll);
        } else if (cleanEmail != null) {
            return applicationRepository.findByEmail(cleanEmail);
        }
        return List.of();
    }

    @Transactional
    public PlacementApplicationEntity updateStatus(Long applicationId, String newStatus, Long nextStageId) {
        PlacementApplicationEntity app = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new NotFoundException("Application", applicationId));

        app.setStatus(newStatus.toUpperCase().trim());

        if (nextStageId != null) {
            PlacementStage nextStage = stageRepository.findById(nextStageId)
                    .orElseThrow(() -> new NotFoundException("Stage", nextStageId));
            app.setCurrentStage(nextStage);
        }

        return applicationRepository.save(app);
    }
}
