package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.SmartDispatchStrategy;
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
public class SmartDispatchRecommendationResponse {

    private UUID departmentId;
    private String departmentName;
    private ManagementLevel managementLevel;

    private UUID stepId;
    private String stepName;
    private UUID requiredSpecialtyId;
    private String requiredSpecialtyName;

    private String workloadMonth;
    private Boolean isLifeThreatening;
    private SmartDispatchStrategy dispatchStrategy;
    private boolean matched;

    private SmartDispatchCandidateResponse selectedCandidate;
    private List<SmartDispatchCandidateResponse> candidates;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SmartDispatchCandidateResponse {
        private int rank;
        private UUID userId;
        private String fullName;
        private String email;
        private Boolean isAvailable;
        private Integer activeStepsCount;
        private Integer monthlyCompletedStepsCount;
        private Integer completedTasksCount;
        private Double lastLoginLatitude;
        private Double lastLoginLongitude;
        private Double distanceMeters;
        private Integer inProgressTicketsCount;
        private Integer queuedTicketsCount;
        private Integer activeSosTicketsCount;
        private Long estimatedInProgressRemainingMinutes;
        private Long estimatedQueuedMinutes;
        private Long estimatedTotalWaitMinutes;
        private Double referenceTicketDistanceMeters;
        private UUID referenceTicketId;
        private Boolean willQueueOnAssign;
    }
}
