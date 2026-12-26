package com.cityfix.backend.service;

import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface StaffTicketQueueService {

    boolean hasInProgressStep(UUID staffId);

    LocalDateTime nextQueueTimestamp(UUID staffId, LocalDateTime now);

    boolean arePrerequisitesMet(TicketStep step);

    void lockStaffQueue(UUID staffId);

    List<QueuedTicketEntry> getOrderedQueueEntries(UUID staffId);

    Map<UUID, Integer> getQueuePositionByStepId(UUID staffId);

    void validateTicketAtQueueHead(UUID staffId, UUID ticketId);

    void validateStepAtQueueHead(UUID staffId, TicketStep targetStep);

    void recalculateDeadlinesOnStepStart(Ticket ticket, Collection<TicketStep> startedSteps, LocalDateTime now);

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    class QueuedTicketEntry {
        private int queuePosition;
        private boolean canStart;
        private boolean isLifeThreatening;
        private LocalDateTime queuedAt;
        private Ticket ticket;
        private List<TicketStep> readySteps;
    }
}
