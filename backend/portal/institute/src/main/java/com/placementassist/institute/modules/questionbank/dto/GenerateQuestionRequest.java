package com.placementassist.institute.modules.questionbank.dto;

import com.placementassist.institute.common.enums.QuestionDifficulty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GenerateQuestionRequest {

    private String companyName;
    private Long driveId;
    private String role;
    private String topic;
    private QuestionDifficulty difficulty;
    private Integer askedYear;
    private Integer count;
    @Builder.Default
    private Boolean webGrounded = Boolean.TRUE;
    @Builder.Default
    private Boolean saveToBank = Boolean.TRUE;
}
