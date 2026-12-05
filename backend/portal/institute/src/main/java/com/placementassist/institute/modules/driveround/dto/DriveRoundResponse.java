package com.placementassist.institute.modules.driveround.dto;

import com.placementassist.institute.common.enums.RoundType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DriveRoundResponse {

    private Long id;
    private Long driveId;
    private String driveTitle;
    private String companyName;
    private String driveStatus;
    private RoundType roundType;
    private Integer orderNo;
    private LocalDate roundDate;
    private String venue;
    private Integer durationMins;
    private Double cutoff;
    private String instructions;
    private LocalDateTime createdAt;
    private long totalEvaluated;
    private long passedCount;
    private long failedCount;
    private long pendingCount;
    private String status;

    public Integer getSequence() {
        return orderNo;
    }

    public String getRoundName() {
        if (roundType == null) return "Evaluation Round";
        return roundType.name().replace('_', ' ');
    }

    public String getPlatformVenue() {
        return venue;
    }

    public Double getCutoffScore() {
        return cutoff;
    }
}
