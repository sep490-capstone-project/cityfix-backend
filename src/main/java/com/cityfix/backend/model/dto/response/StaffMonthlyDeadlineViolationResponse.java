package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.AssignmentStatus;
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
public class StaffMonthlyDeadlineViolationResponse {

    private UUID staffId;
    private String staffName;
    private String staffEmail;
    private int month;
    private int year;
    private long totalViolations;
    private List<ViolationDetailResponse> violations;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ViolationDetailResponse {
        private UUID id;
        private UUID ticketId;
        private UUID ticketStepId;
        private String stepName;
        private AssignmentStatus stepStatus;
        private LocalDateTime deadline;
        private LocalDateTime missedAt;
        private LocalDateTime completedAt;
    }
}
