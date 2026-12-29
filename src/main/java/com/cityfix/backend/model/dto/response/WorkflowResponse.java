package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ManagementLevel;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowResponse {

    private UUID workflowId;
    private String name;
    private String description;
    private String subCategorySignature;
    private boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<SubCategorySummaryResponse> subCategories;
    private List<WorkflowStepResponse> steps;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SubCategorySummaryResponse {
        private UUID subCategoryId;
        private String name;
        private UUID categoryId;
        private String categoryName;
        private ManagementLevel defaultLevel;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WorkflowStepResponse {
        private UUID id;
        private UUID stepId;
        private String stepName;
        private String description;
        private Integer duration;
        private UUID subCategoryId;
        private String subCategoryName;
        private UUID requiredSpecialtyId;
        private String requiredSpecialtyName;
        @JsonProperty("isPDF")
        private Boolean isPDF;
        @JsonProperty("isImage")
        private Boolean isImage;
        private Integer orderIndex;
        private ManagementLevel managementLevel;
        private List<UUID> dependsOnStepIds;
        private List<UUID> dependsOnWorkflowStepIds;
        private List<SubStepResponse> subSteps;
    }
}
