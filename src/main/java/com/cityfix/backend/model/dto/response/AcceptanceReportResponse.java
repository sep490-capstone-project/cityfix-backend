package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.AcceptanceReportStatus;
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
public class AcceptanceReportResponse {
    private UUID reportId;
    private UUID ticketId;
    private Integer version;
    private UUID createdById;
    private String createdByName;
    private String downloadUrl;
    private String fileName;
    private Long fileSize;
    private String note;
    private AcceptanceReportStatus status;
    private boolean isLocked;
    private LocalDateTime lockedAt;
    private LocalDateTime completedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private int totalConfirmations;
    private int confirmedCount;
    private int disputedCount;
    private List<AcceptanceConfirmationResponse> confirmations;
}

