package com.placementassist.institute.modules.integration.dto;

import com.placementassist.institute.common.enums.ResumeStatus;

public record IntegrationResumeDto(
        Long id,
        Long studentId,
        String rollNo,
        String title,
        String targetRole,
        String resumeUrl,
        Integer atsScore,
        ResumeStatus status,
        Integer version,
        Boolean isPrimary
) {}
