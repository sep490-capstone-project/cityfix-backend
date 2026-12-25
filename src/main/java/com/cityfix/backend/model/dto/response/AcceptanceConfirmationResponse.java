package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.AcceptanceConfirmationStatus;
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
public class AcceptanceConfirmationResponse {
    private UUID confirmationId;
    private UUID reportId;
    private UUID staffId;
    private String staffName;
    private String staffEmail;
    private AcceptanceConfirmationStatus status;
    private String disputeReason;
    private LocalDateTime respondedAt;
    private LocalDateTime createdAt;
}

