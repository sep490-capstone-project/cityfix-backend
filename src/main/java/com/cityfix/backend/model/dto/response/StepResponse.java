package com.cityfix.backend.model.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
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
    @JsonProperty("isPDF")
    private Boolean isPDF;
    @JsonProperty("isImage")
    private Boolean isImage;
    private List<SubStepResponse> subSteps;
}
