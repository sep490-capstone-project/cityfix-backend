package com.cityfix.backend.model.dto.response;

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
public class StaffQueuedTicketResponse {
    private int queuePosition;
    private boolean canStart;
    private boolean isLifeThreatening;
    private LocalDateTime queuedAt;
    private List<UUID> readyStepIds;
    private TicketResponse ticket;
}
