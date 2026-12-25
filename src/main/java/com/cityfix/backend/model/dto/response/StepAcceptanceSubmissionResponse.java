package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.StepAcceptanceStatus;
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
public class StepAcceptanceSubmissionResponse {
    private UUID submissionId;
    private UUID ticketStepId;
    private UUID submittedById;
    private String submittedByName;
    private String downloadUrl;
    private String fileName;
    private Long fileSize;
    private String note;
    private StepAcceptanceStatus status;
    private UUID reviewedById;
    private String reviewedByName;
    private LocalDateTime reviewedAt;
    private String reviewNote;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

