package com.cityfix.backend.model.dto.response;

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
public class TicketStepSubStepResponse {
    private UUID id;
    private UUID ticketStepId;
    private UUID sourceSubStepId;
    private String title;
    private String description;
    private Integer orderIndex;
    private boolean isCompleted;
    private LocalDateTime completedAt;
    private UUID completedById;
    private String completedByName;
}
