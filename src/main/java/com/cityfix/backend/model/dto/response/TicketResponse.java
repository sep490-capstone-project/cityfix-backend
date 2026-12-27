package com.cityfix.backend.model.dto.response;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class TicketResponse {
    private UUID id;
    private String description;
    private java.util.List<TicketCategoryResponse> categories;
    private java.util.List<SubCategoryResponse> subCategories;
    private com.cityfix.backend.model.enums.Priority priority;
    private String priorityReasoning;
    private com.cityfix.backend.model.enums.LocationMethod locationMethod;
    private String address;
    private com.cityfix.backend.model.enums.TicketStatus status;
    private Double latitude;
    private Double longitude;
    private String reviewNote;
    private Boolean isAnonymous;
    private Boolean isLifeThreatening;
    private UUID createdBy;
    private String creatorFullName;
    private String creatorPhoneNumber;
    private java.util.List<String> imageUrls;
    private LocalDateTime createdAt;
    private java.util.List<TicketStepResponse> steps;
    private LocalDateTime deadline;
    private com.cityfix.backend.model.enums.ManagementLevel managementLevel;
    private UUID jurisdictionZoneId;
    private UUID departmentId;
    private String departmentName;
    private UUID assigneeId;
    private String assigneeName;
    private Long upvoteCount;
}
