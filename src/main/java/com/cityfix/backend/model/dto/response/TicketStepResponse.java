package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.AssignmentStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TicketStepResponse {
    private UUID id;
    private UUID stepId;
    private String stepName;
    private UUID assigneeId;
    private String assigneeName;
    private UUID createdByManagerId;
    private String createdByManagerName;
    private boolean isAdditionalStep;
    @JsonProperty("isPDF")
    private Boolean isPDF;
    @JsonProperty("isImage")
    private Boolean isImage;
    private AssignmentStatus status;
    private Integer stepNumber;
    private java.util.List<UUID> dependsOnStepIds;
    private LocalDateTime startedAt;
    private LocalDateTime queuedAt;
    private Integer queuePosition;
    private LocalDateTime completedAt;
    private LocalDateTime deadline;
    private String notes;
    private java.util.List<ResolutionEvidenceResponse> evidences;
    private java.util.List<TicketStepSubStepResponse> subSteps;
    private Integer totalSubSteps;
    private Integer completedSubSteps;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
