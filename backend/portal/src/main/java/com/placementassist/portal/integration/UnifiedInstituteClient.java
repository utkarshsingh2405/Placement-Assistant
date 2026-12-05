package com.placementassist.portal.integration;

import com.placementassist.institute.modules.integration.IntegrationController;
import com.placementassist.institute.modules.integration.dto.*;
import com.placementassist.institute.modules.student.dto.StudentResponse;
import com.placementassist.placement.integration.InstituteClient;
import com.placementassist.placement.integration.StubInstituteClient;
import com.placementassist.placement.integration.dto.*;
import com.placementassist.shared.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * In-JVM InstituteClient implementation for the unified single-JVM deployment.
 * Eliminates HTTP loopback calls and SQLite write-lock self-deadlocks across pillars.
 */
@Component
@Primary
@ConditionalOnProperty(name = "pillar.institute.in-jvm", havingValue = "true", matchIfMissing = true)
public class UnifiedInstituteClient implements InstituteClient {

    private static final Logger log = LoggerFactory.getLogger(UnifiedInstituteClient.class);

    private final IntegrationController integrationController;
    private final StubInstituteClient stubFallback;

    public UnifiedInstituteClient(IntegrationController integrationController, StubInstituteClient stubFallback) {
        this.integrationController = integrationController;
        this.stubFallback = stubFallback;
    }

    @Override
    public Optional<StudentDto> getStudentByRollNo(String rollNo) {
        try {
            var resp = integrationController.getStudentByRollNo(rollNo);
            IntegrationStudentDto dto = resp.getBody() != null ? resp.getBody().getData() : null;
            return Optional.ofNullable(dto).map(this::toStudentDto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for rollNo {}: {}", rollNo, ex.getMessage());
            return stubFallback.getStudentByRollNo(rollNo);
        }
    }

    @Override
    public Optional<StudentDto> getStudentById(Long id) {
        try {
            var resp = integrationController.getStudentById(id);
            IntegrationStudentDto dto = resp.getBody() != null ? resp.getBody().getData() : null;
            return Optional.ofNullable(dto).map(this::toStudentDto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for student id {}: {}", id, ex.getMessage());
            return stubFallback.getStudentById(id);
        }
    }

    @Override
    public Optional<StudentDto> getStudentByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        try {
            var resp = integrationController.getStudentByEmail(email.trim());
            IntegrationStudentDto dto = resp.getBody() != null ? resp.getBody().getData() : null;
            return Optional.ofNullable(dto).map(this::toStudentDto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for email {}: {}", email, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<StudentDto> getEligibleStudentsForDrive(Long driveId) {
        try {
            var resp = integrationController.getEligibleStudentsForDrive(driveId);
            List<StudentResponse> list = resp.getBody() != null ? resp.getBody().getData() : null;
            if (list == null) {
                return Collections.emptyList();
            }
            return list.stream().map(this::toStudentDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for drive {} eligible students: {}", driveId, ex.getMessage());
            return stubFallback.getEligibleStudentsForDrive(driveId);
        }
    }

    @Override
    public List<DriveMasterDto> getAllDrives() {
        try {
            var resp = integrationController.getAllDrives();
            List<IntegrationDriveDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toDriveDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for drives: {}", ex.getMessage());
            return stubFallback.getAllDrives();
        }
    }

    @Override
    public List<DriveMasterDto> getUpcomingDrives() {
        try {
            var resp = integrationController.getUpcomingDrives();
            List<IntegrationDriveDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toDriveDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for upcoming drives: {}", ex.getMessage());
            return stubFallback.getUpcomingDrives();
        }
    }

    @Override
    public Optional<DriveMasterDto> getDriveById(Long id) {
        try {
            var resp = integrationController.getDriveById(id);
            IntegrationDriveDto dto = resp.getBody() != null ? resp.getBody().getData() : null;
            return Optional.ofNullable(dto).map(this::toDriveDto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for drive id {}: {}", id, ex.getMessage());
            return stubFallback.getDriveById(id);
        }
    }

    @Override
    public List<DriveRoundDto> getDriveRounds(Long driveId) {
        try {
            var resp = integrationController.getDriveRounds(driveId);
            List<IntegrationDriveRoundDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toRoundDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for drive rounds {}: {}", driveId, ex.getMessage());
            return stubFallback.getDriveRounds(driveId);
        }
    }

    @Override
    public Optional<ResumeDto> getApprovedResume(Long studentId) {
        try {
            var resp = integrationController.getStudentApprovedResume(studentId);
            IntegrationResumeDto dto = resp.getBody() != null ? resp.getBody().getData() : null;
            return Optional.ofNullable(dto).map(this::toResumeDto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for student resume {}: {}", studentId, ex.getMessage());
            return stubFallback.getApprovedResume(studentId);
        }
    }

    @Override
    public List<ResumeDto> getStudentResumes(Long studentId) {
        try {
            var resp = integrationController.getStudentResumes(studentId);
            List<IntegrationResumeDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toResumeDto).toList();
        } catch (NotFoundException ex) {
            return Collections.emptyList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for student resumes {}: {}", studentId, ex.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public Optional<ResumeDto> getResumeById(Long resumeId) {
        try {
            var resp = integrationController.getResumeById(resumeId);
            IntegrationResumeDto dto = resp.getBody() != null ? resp.getBody().getData() : null;
            return Optional.ofNullable(dto).map(this::toResumeDto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for resume {}: {}", resumeId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<OpportunityDto> getInternships() {
        try {
            var resp = integrationController.getInternships();
            List<IntegrationOpportunityDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toOpportunityDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for internships: {}", ex.getMessage());
            return stubFallback.getInternships();
        }
    }

    @Override
    public List<OpportunityDto> getHackathons() {
        try {
            var resp = integrationController.getHackathons();
            List<IntegrationOpportunityDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toOpportunityDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for hackathons: {}", ex.getMessage());
            return stubFallback.getHackathons();
        }
    }

    @Override
    public List<OpportunityDto> getOffCampusJobs() {
        try {
            var resp = integrationController.getOffCampusJobs();
            List<IntegrationOpportunityDto> list = resp.getBody() != null ? resp.getBody().getData() : null;
            return list == null ? Collections.emptyList() : list.stream().map(this::toOpportunityDto).toList();
        } catch (Exception ex) {
            log.warn("In-JVM institute lookup error for offcampus jobs: {}", ex.getMessage());
            return stubFallback.getOffCampusJobs();
        }
    }

    private StudentDto toStudentDto(IntegrationStudentDto s) {
        return StudentDto.builder()
                .id(s.id())
                .name(s.name())
                .rollNo(s.rollNo())
                .branch(s.branch())
                .year(s.year())
                .cgpa(s.cgpa())
                .backlogs(s.backlogs())
                .placementEligible(s.placementEligible())
                .email(s.email())
                .phone(s.phone())
                .build();
    }

    private StudentDto toStudentDto(StudentResponse s) {
        return StudentDto.builder()
                .id(s.getId())
                .name(s.getName())
                .rollNo(s.getRollNo())
                .branch(s.getBranch())
                .year(s.getYear())
                .cgpa(s.getCgpa())
                .backlogs(s.getBacklogs())
                .placementEligible(s.getPlacementEligible())
                .email(s.getEmail())
                .phone(s.getPhone())
                .build();
    }

    private DriveMasterDto toDriveDto(IntegrationDriveDto d) {
        return DriveMasterDto.builder()
                .id(d.id())
                .title(d.title())
                .companyName(d.companyName())
                .companyWebsite(d.companyWebsite())
                .roles(d.roles())
                .rolesList(d.rolesList())
                .packageMin(d.packageMin())
                .packageMax(d.packageMax())
                .eligibilityCgpa(d.eligibilityCgpa())
                .eligibleBranches(d.eligibleBranches())
                .eligibleBranchesList(d.eligibleBranchesList())
                .maxBacklogs(d.maxBacklogs())
                .status(d.status() != null ? d.status().name() : null)
                .lastDateToApply(d.lastDateToApply())
                .driveDate(d.driveDate())
                .location(d.location())
                .build();
    }

    private DriveRoundDto toRoundDto(IntegrationDriveRoundDto r) {
        return DriveRoundDto.builder()
                .id(r.id())
                .driveId(r.driveId())
                .orderNo(r.orderNo())
                .name(r.name())
                .roundType(r.roundType())
                .description(r.description())
                .build();
    }

    private ResumeDto toResumeDto(IntegrationResumeDto r) {
        return ResumeDto.builder()
                .id(r.id())
                .studentId(r.studentId())
                .rollNo(r.rollNo())
                .title(r.title())
                .targetRole(r.targetRole())
                .fileUrl(r.resumeUrl())
                .atsScore(r.atsScore())
                .status(r.status() != null ? r.status().name() : null)
                .version(r.version())
                .isPrimary(r.isPrimary())
                .build();
    }

    private OpportunityDto toOpportunityDto(IntegrationOpportunityDto o) {
        return OpportunityDto.builder()
                .id(o.id())
                .title(o.title())
                .organization(o.organization())
                .type(o.type())
                .location(o.location())
                .applyUrl(o.applyUrl())
                .deadline(o.deadline())
                .stipendOrPackage(o.stipendOrPackage())
                .eligibility(o.eligibility())
                .build();
    }
}
