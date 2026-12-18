package com.cityfix.backend.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StepResponse {
    private UUID stepId;
    private UUID subCategoryId;
    private String stepName;
    private String description;
    private Integer duration;
    private UUID requiredSpecialtyId;
    private String requiredSpecialtyName;
    private List<SubStepResponse> subSteps;
}
