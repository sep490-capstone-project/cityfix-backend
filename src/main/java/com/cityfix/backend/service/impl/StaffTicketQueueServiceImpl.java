package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.StaffTicketQueueService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StaffTicketQueueServiceImpl implements StaffTicketQueueService {

    public static final List<TicketStatus> EXCLUDED_TICKET_STATUSES = List.of(
            TicketStatus.CANCELLED,
            TicketStatus.REJECTED,
            TicketStatus.COMPLETED
    );

    private final TicketStepRepository ticketStepRepository;
    private final UserRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    public boolean hasInProgressStep(UUID staffId) {
        if (staffId == null || ticketStepRepository == null) {
            return false;
        }
        return ticketStepRepository.existsInProgressStepByAssignee(staffId, EXCLUDED_TICKET_STATUSES);
    }

    @Override
    @Transactional(readOnly = true)
    public LocalDateTime nextQueueTimestamp(UUID staffId, LocalDateTime now) {
        LocalDateTime base = now != null ? now : LocalDateTime.now();
        if (staffId == null || ticketStepRepository == null) {
            return base;
        }
        LocalDateTime maxQueuedAt = ticketStepRepository.findMaxQueuedAtByAssignee(staffId);
        if (maxQueuedAt != null && !base.isAfter(maxQueuedAt)) {
            return maxQueuedAt.plusNanos(1_000_000L);
        }
        return base;
    }

    @Override
    public boolean arePrerequisitesMet(TicketStep step) {
        if (step == null || step.getDependsOn() == null || step.getDependsOn().isEmpty()) {
            return true;
        }
        return step.getDependsOn().stream()
                .filter(dep -> dep != null && !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED
                        || dep.getStatus() == AssignmentStatus.COMPLETED);
    }

    @Override
    @Transactional
    public void lockStaffQueue(UUID staffId) {
        if (staffId != null && userRepository != null) {
            userRepository.lockUserRowById(staffId);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<QueuedTicketEntry> getOrderedQueueEntries(UUID staffId) {
        if (staffId == null || ticketStepRepository == null) {
            return Collections.emptyList();
        }
        List<TicketStep> assignedSteps = ticketStepRepository.findAssignedStepsForQueueByAssignee(
                staffId, EXCLUDED_TICKET_STATUSES
        );
        if (assignedSteps == null || assignedSteps.isEmpty()) {
            return Collections.emptyList();
        }

        Map<UUID, TicketQueueAccumulator> byTicket = new LinkedHashMap<>();
        for (TicketStep ts : assignedSteps) {
            if (ts == null || ts.isDeleted() || ts.getStatus() != AssignmentStatus.ASSIGNED) {
                continue;
            }
            Ticket ticket = ts.getTicket();
            if (ticket == null || ticket.getTicketId() == null) {
                continue;
            }
            if (ticket.getStatus() != null && EXCLUDED_TICKET_STATUSES.contains(ticket.getStatus())) {
                continue;
            }
            if (!arePrerequisitesMet(ts)) {
                continue;
            }

            UUID ticketId = ticket.getTicketId();
            TicketQueueAccumulator acc = byTicket.computeIfAbsent(ticketId, id -> new TicketQueueAccumulator(ticket));
            acc.addStep(ts);
        }

        if (byTicket.isEmpty()) {
            return Collections.emptyList();
        }

        List<TicketQueueAccumulator> sorted = new ArrayList<>(byTicket.values());
        sorted.sort(Comparator
                .comparing((TicketQueueAccumulator a) -> a.isLifeThreatening, Comparator.reverseOrder())
                .thenComparing(a -> a.effectiveQueueTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(a -> a.earliestCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(a -> a.minStepId, Comparator.nullsLast(Comparator.naturalOrder()))
        );

        List<QueuedTicketEntry> entries = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            TicketQueueAccumulator acc = sorted.get(i);
            acc.readySteps.sort(Comparator
                    .comparing(TicketStep::getStepNumber, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(TicketStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(TicketStep::getId, Comparator.nullsLast(Comparator.naturalOrder()))
            );
            int position = i + 1;
            entries.add(QueuedTicketEntry.builder()
                    .queuePosition(position)
                    .canStart(position == 1)
                    .isLifeThreatening(acc.isLifeThreatening)
                    .queuedAt(acc.effectiveQueueTime)
                    .ticket(acc.ticket)
                    .readySteps(acc.readySteps)
                    .build());
        }
        return entries;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Integer> getQueuePositionByStepId(UUID staffId) {
        List<QueuedTicketEntry> entries = getOrderedQueueEntries(staffId);
        if (entries.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<UUID, Integer> positionByStepId = new HashMap<>();
        for (QueuedTicketEntry entry : entries) {
            if (entry.getReadySteps() == null) {
                continue;
            }
            for (TicketStep step : entry.getReadySteps()) {
                if (step != null && step.getId() != null) {
                    positionByStepId.put(step.getId(), entry.getQueuePosition());
                }
            }
        }
        return positionByStepId;
    }

    @Override
    @Transactional(readOnly = true)
    public void validateTicketAtQueueHead(UUID staffId, UUID ticketId) {
        if (staffId == null || ticketId == null) {
            return;
        }
        List<QueuedTicketEntry> entries = getOrderedQueueEntries(staffId);
        if (entries.isEmpty()) {
            return;
        }
        UUID headTicketId = entries.get(0).getTicket() != null
                ? entries.get(0).getTicket().getTicketId()
                : null;
        if (headTicketId != null && !headTicketId.equals(ticketId)) {
            throw new AppException(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public void validateStepAtQueueHead(UUID staffId, TicketStep targetStep) {
        if (staffId == null || targetStep == null || targetStep.getTicket() == null) {
            return;
        }
        validateTicketAtQueueHead(staffId, targetStep.getTicket().getTicketId());
    }

    @Override
    @Transactional
    public void recalculateDeadlinesOnStepStart(Ticket ticket, Collection<TicketStep> startedSteps, LocalDateTime now) {
        if (startedSteps == null || startedSteps.isEmpty()) {
            return;
        }
        LocalDateTime startTime = now != null ? now : LocalDateTime.now();

        Map<UUID, TicketStep> startedById = new LinkedHashMap<>();
        for (TicketStep step : startedSteps) {
            if (step == null) {
                continue;
            }
            Integer duration = (step.getStep() != null) ? step.getStep().getDuration() : null;
            if (duration != null && duration > 0) {
                step.setDeadline(startTime.plusHours(duration));
            }
            step.setUpdatedAt(startTime);
            if (step.getId() != null) {
                startedById.put(step.getId(), step);
            }
        }

        if (ticket == null) {
            return;
        }

        List<TicketStep> allSteps = null;
        if (ticket.getTicketId() != null && ticketStepRepository != null) {
            allSteps = ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticket.getTicketId());
        }
        if (allSteps == null || allSteps.isEmpty()) {
            allSteps = ticket.getSteps();
        }
        if (allSteps == null || allSteps.isEmpty()) {
            allSteps = new ArrayList<>(startedSteps);
        }

        Map<UUID, TicketStep> stepById = new LinkedHashMap<>();
        for (TicketStep s : allSteps) {
            if (s != null && !s.isDeleted() && s.getId() != null) {
                stepById.put(s.getId(), startedById.getOrDefault(s.getId(), s));
            }
        }
        for (Map.Entry<UUID, TicketStep> e : startedById.entrySet()) {
            stepById.putIfAbsent(e.getKey(), e.getValue());
        }

        // Build reverse dependency graph: prerequisiteId -> downstream steps
        Map<UUID, List<TicketStep>> dependentsMap = new HashMap<>();
        for (TicketStep s : stepById.values()) {
            if (s.getStatus() == AssignmentStatus.CANCELLED || s.getDependsOn() == null) {
                continue;
            }
            for (TicketStep prereq : s.getDependsOn()) {
                if (prereq != null && !prereq.isDeleted() && prereq.getId() != null) {
                    dependentsMap.computeIfAbsent(prereq.getId(), k -> new ArrayList<>()).add(s);
                }
            }
        }

        Queue<UUID> bfsQueue = new ArrayDeque<>(startedById.keySet());
        Set<UUID> modifiedStepIds = new HashSet<>();
        List<TicketStep> cascadedStepsToSave = new ArrayList<>();

        while (!bfsQueue.isEmpty()) {
            UUID prereqId = bfsQueue.poll();
            List<TicketStep> dependents = dependentsMap.getOrDefault(prereqId, Collections.emptyList());
            for (TicketStep dependent : dependents) {
                if (dependent == null || dependent.getId() == null || dependent.isDeleted()) {
                    continue;
                }
                if (dependent.getStatus() != AssignmentStatus.ASSIGNED) {
                    continue;
                }
                LocalDateTime latestPrereqDeadline = null;
                if (dependent.getDependsOn() != null) {
                    for (TicketStep prereq : dependent.getDependsOn()) {
                        if (prereq == null || prereq.isDeleted() || prereq.getStatus() == AssignmentStatus.CANCELLED) {
                            continue;
                        }
                        TicketStep latestPrereq = prereq.getId() != null
                                ? stepById.getOrDefault(prereq.getId(), prereq)
                                : prereq;
                        LocalDateTime dl = latestPrereq.getDeadline();
                        if (dl != null && (latestPrereqDeadline == null || dl.isAfter(latestPrereqDeadline))) {
                            latestPrereqDeadline = dl;
                        }
                    }
                }
                if (latestPrereqDeadline != null) {
                    int duration = (dependent.getStep() != null && dependent.getStep().getDuration() != null
                            && dependent.getStep().getDuration() > 0)
                            ? dependent.getStep().getDuration()
                            : 0;
                    LocalDateTime newDeadline = latestPrereqDeadline.plusHours(duration);
                    if (!newDeadline.equals(dependent.getDeadline())) {
                        dependent.setDeadline(newDeadline);
                        dependent.setUpdatedAt(startTime);
                        if (modifiedStepIds.add(dependent.getId())) {
                            cascadedStepsToSave.add(dependent);
                        }
                        bfsQueue.add(dependent.getId());
                    }
                }
            }
        }

        if (!cascadedStepsToSave.isEmpty() && ticketStepRepository != null) {
            ticketStepRepository.saveAll(cascadedStepsToSave);
        }

        LocalDateTime maxDeadline = stepById.values().stream()
                .filter(Objects::nonNull)
                .filter(s -> !s.isDeleted())
                .filter(s -> s.getStatus() != AssignmentStatus.CANCELLED)
                .map(TicketStep::getDeadline)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);
        if (maxDeadline != null) {
            ticket.setDeadline(maxDeadline);
        }
    }

    private static final class TicketQueueAccumulator {
        private final Ticket ticket;
        private final boolean isLifeThreatening;
        private final List<TicketStep> readySteps = new ArrayList<>();
        private LocalDateTime effectiveQueueTime;
        private LocalDateTime earliestCreatedAt;
        private String minStepId;

        private TicketQueueAccumulator(Ticket ticket) {
            this.ticket = ticket;
            this.isLifeThreatening = Boolean.TRUE.equals(ticket.getIsLifeThreatening());
        }

        private void addStep(TicketStep ts) {
            readySteps.add(ts);
            LocalDateTime stepQueueTime = ts.getQueuedAt() != null ? ts.getQueuedAt() : ts.getCreatedAt();
            if (stepQueueTime != null && (effectiveQueueTime == null || stepQueueTime.isBefore(effectiveQueueTime))) {
                effectiveQueueTime = stepQueueTime;
            }
            if (ts.getCreatedAt() != null && (earliestCreatedAt == null || ts.getCreatedAt().isBefore(earliestCreatedAt))) {
                earliestCreatedAt = ts.getCreatedAt();
            }
            String idStr = ts.getId() != null ? ts.getId().toString() : null;
            if (idStr != null && (minStepId == null || idStr.compareTo(minStepId) < 0)) {
                minStepId = idStr;
            }
        }
    }
}
