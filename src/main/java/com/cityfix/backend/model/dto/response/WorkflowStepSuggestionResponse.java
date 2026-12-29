package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ManagementLevel;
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
public class WorkflowStepSuggestionResponse {

    private String subCategorySignature;
    private UUID existingActiveWorkflowId;
    private String existingActiveWorkflowName;
    private List<SuggestedStepItemResponse> suggestedSteps;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SuggestedStepItemResponse {
        private UUID stepId;
        private String stepName;
        private String description;
        private Integer duration;
        private UUID subCategoryId;
        private String subCategoryName;
        private ManagementLevel defaultLevel;
        private UUID requiredSpecialtyId;
        private String requiredSpecialtyName;
        @JsonProperty("isPDF")
        private Boolean isPDF;
        @JsonProperty("isImage")
        private Boolean isImage;
        private boolean potentialDuplicate;
        private List<SubStepResponse> subSteps;
    }
}
