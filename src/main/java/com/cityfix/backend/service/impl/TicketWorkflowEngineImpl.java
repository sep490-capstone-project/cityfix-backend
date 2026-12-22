package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.ResolutionEvidenceRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.service.EmailService;
import com.cityfix.backend.service.TicketWorkflowEngine;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketWorkflowEngineImpl implements TicketWorkflowEngine {

    private final TicketRepository ticketRepository;
    private final TicketStepRepository ticketStepRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final ResolutionEvidenceRepository resolutionEvidenceRepository;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final com.cityfix.backend.service.NotificationService notificationService;
    private final com.cityfix.backend.service.StaffDeadlineViolationService staffDeadlineViolationService;
    private final com.cityfix.backend.service.StaffAvailabilitySyncService staffAvailabilitySyncService;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public void handleStepCompletion(UUID stepId) {
        TicketStep completedStep = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        UUID ticketId = completedStep.getTicket().getTicketId();

        // Flush pending step changes before acquiring row lock and refreshing parent ticket
        if (entityManager != null) {
            entityManager.flush();
        }

        // Lock parent ticket row via Native SQL FOR UPDATE (avoids Hibernate 7 FollowOnLockingAction bug on @OneToOne mappedBy)
        ticketRepository.lockTicketRowById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        // Guard against stale L1 Cache if Ticket was already loaded in this Persistence Context before FOR UPDATE
        if (entityManager != null && entityManager.contains(ticket)) {
            entityManager.refresh(ticket);
        }

        completedStep.setTicket(ticket);
        LocalDateTime now = LocalDateTime.now();

        // Ensure completedStep is marked RESOLVED
        if (completedStep.getStatus() != AssignmentStatus.COMPLETED && completedStep.getStatus() != AssignmentStatus.RESOLVED) {
            completedStep.setStatus(AssignmentStatus.RESOLVED);
        }
        if (completedStep.getCompletedAt() == null) {
            completedStep.setCompletedAt(now);
        }
        completedStep.setUpdatedAt(now);
        ticketStepRepository.save(completedStep);

        if (staffDeadlineViolationService != null) {
            staffDeadlineViolationService.recordViolationOnStepCompletion(completedStep);
        }

        if (staffAvailabilitySyncService != null && completedStep.getAssignee() != null) {
            UUID assigneeId = completedStep.getAssignee().getUserId();
            staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(assigneeId);
            staffAvailabilitySyncService.syncCompletedTasksCount(assigneeId);
        }

        // Fetch all steps for this ticket with dependencies eager-loaded
        List<TicketStep> steps = ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId);
        if (steps == null || steps.isEmpty()) {
            steps = ticketStepRepository.findByTicket_TicketId(ticketId);
        }
        if (steps == null || steps.isEmpty()) {
            steps = ticketStepRepository.findByTicketTicketId(ticketId);
        }

        // 1. Kích hoạt song song các bước con phụ thuộc nếu TẤT CẢ các bước tiên quyết đã RESOLVED/COMPLETED
        List<TicketStep> activatedSteps = new ArrayList<>();
        for (TicketStep candidateStep : steps) {
            if (candidateStep.getId().equals(completedStep.getId())
                    || candidateStep.isDeleted()
                    || candidateStep.getStatus() == AssignmentStatus.COMPLETED
                    || candidateStep.getStatus() == AssignmentStatus.RESOLVED
                    || candidateStep.getStatus() == AssignmentStatus.CANCELLED
                    || candidateStep.getStatus() == AssignmentStatus.IN_PROGRESS) {
                continue;
            }

            boolean allPrerequisitesResolved = candidateStep.getDependsOn().stream()
                    .filter(dep -> !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                    .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED
                            || dep.getStatus() == AssignmentStatus.COMPLETED);

            if (allPrerequisitesResolved) {
                candidateStep.setStatus(AssignmentStatus.IN_PROGRESS);
                candidateStep.setStartedAt(now);
                if (candidateStep.getStep() != null && candidateStep.getStep().getDuration() != null && candidateStep.getStep().getDuration() > 0) {
                    candidateStep.setDeadline(now.plusHours(candidateStep.getStep().getDuration()));
                }
                candidateStep.setUpdatedAt(now);
                ticketStepRepository.save(candidateStep);
                activatedSteps.add(candidateStep);

                if (staffAvailabilitySyncService != null && candidateStep.getAssignee() != null) {
                    staffAvailabilitySyncService.markBusy(candidateStep.getAssignee().getUserId());
                }

                // Record history for each activated step
                User actor = completedStep.getAssignee() != null ? completedStep.getAssignee() : ticket.getUser();
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, actor, ActionType.WORK_STARTED, TicketStatus.IN_PROGRESS, TicketStatus.IN_PROGRESS,
                        "Bước '" + (completedStep.getStep() != null ? completedStep.getStep().getStepName() : completedStep.getId())
                                + "' hoàn thành. Tự động kích hoạt bước '"
                                + (candidateStep.getStep() != null ? candidateStep.getStep().getStepName() : candidateStep.getId())
                                + "' sang Đang xử lý."
                );
                ticketHistoryRepository.save(history);

                if (notificationService != null) {
                    notificationService.notifyStepStarted(candidateStep, candidateStep.getAssignee());
                    notificationService.notifyStepUnlockedForStaff(candidateStep, completedStep);
                }
                log.info("Ticket {} - Step {} completed. Activated downstream step {}.", ticketId, completedStep.getId(), candidateStep.getId());
            }
        }

        // 2. Đánh giá trạng thái tổng thể của Ticket
        List<TicketStep> activeNonCancelledSteps = steps.stream()
                .filter(s -> !s.isDeleted() && s.getStatus() != AssignmentStatus.CANCELLED)
                .toList();

        boolean allStepsCompleted = !activeNonCancelledSteps.isEmpty() && activeNonCancelledSteps.stream()
                .allMatch(s -> s.getStatus() == AssignmentStatus.COMPLETED);

        boolean allStepsResolved = !activeNonCancelledSteps.isEmpty() && activeNonCancelledSteps.stream()
                .allMatch(s -> s.getStatus() == AssignmentStatus.RESOLVED || s.getStatus() == AssignmentStatus.COMPLETED);

        if (allStepsCompleted) {
            TicketStatus prevStatus = ticket.getStatus();
            ticket.setStatus(TicketStatus.COMPLETED);
            ticketRepository.save(ticket);

            User actor = completedStep.getAssignee() != null ? completedStep.getAssignee() : ticket.getUser();
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, actor, ActionType.CLOSED, prevStatus, TicketStatus.COMPLETED,
                    "Tất cả các bước xử lý của vé đã được quản lý xác nhận hoàn thành. Sự cố chuyển sang trạng thái Hoàn thành."
            );
            ticketHistoryRepository.save(history);

            notificationService.notifyStepCompleted(completedStep, completedStep.getAssignee(), true);
            notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.COMPLETED);
            log.info("Ticket {} - All steps COMPLETED. Ticket marked as COMPLETED.", ticketId);
        } else if (allStepsResolved) {
            TicketStatus prevStatus = ticket.getStatus();
            if (ticket.getStatus() != TicketStatus.RESOLVED) {
                ticket.setStatus(TicketStatus.RESOLVED);
                ticketRepository.save(ticket);

                User actor = completedStep.getAssignee() != null ? completedStep.getAssignee() : ticket.getUser();
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, actor, ActionType.CLOSED, prevStatus, TicketStatus.RESOLVED,
                        "Tất cả các bước xử lý của vé đã hoàn tất. Sự cố chuyển sang trạng thái Đã giải quyết."
                );
                ticketHistoryRepository.save(history);
            }

            notificationService.notifyStepCompleted(completedStep, completedStep.getAssignee(), true);
            notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.RESOLVED);
            log.info("Ticket {} - All steps RESOLVED. Ticket marked as RESOLVED.", ticketId);
        } else {
            // Còn bước đang chờ hoặc đang làm dở -> duy trì trạng thái IN_PROGRESS
            TicketStatus prevStatus = ticket.getStatus();
            if (ticket.getStatus() != TicketStatus.IN_PROGRESS) {
                ticket.setStatus(TicketStatus.IN_PROGRESS);
            }

            // Cập nhật lại deadline tổng của Ticket từ max deadline của các bước hợp lệ
            LocalDateTime ticketDeadline = steps.stream()
                    .filter(Objects::nonNull)
                    .filter(s -> !s.isDeleted())
                    .filter(s -> s.getStatus() != AssignmentStatus.CANCELLED)
                    .map(TicketStep::getDeadline)
                    .filter(Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(null);
            if (ticketDeadline != null) {
                ticket.setDeadline(ticketDeadline);
            }
            ticketRepository.save(ticket);

            notificationService.notifyStepCompleted(completedStep, completedStep.getAssignee(), false);
            if (prevStatus != TicketStatus.IN_PROGRESS) {
                notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.IN_PROGRESS);
            }
        }
    }

    @Override
    @Transactional
    public void handleStepReopen(UUID stepId, User actor, String reason) {
        TicketStep reopenedStep = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        if (reopenedStep.getTicket() == null || reopenedStep.getTicket().getTicketId() == null) {
            return;
        }
        UUID ticketId = reopenedStep.getTicket().getTicketId();

        // Flush pending step changes before acquiring row lock and refreshing parent ticket
        if (entityManager != null) {
            entityManager.flush();
        }

        // Lock parent ticket row via Native SQL FOR UPDATE to serialize concurrent workflow updates
        ticketRepository.lockTicketRowById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        if (entityManager != null && entityManager.contains(ticket)) {
            entityManager.refresh(ticket);
        }

        List<TicketStep> steps = fetchAllStepsForTicket(ticketId);

        // Build reverse adjacency map: prerequisiteStepId -> active non-cancelled dependent steps
        Map<UUID, List<TicketStep>> reverseGraph = new HashMap<>();
        for (TicketStep s : steps) {
            if (s == null || s.isDeleted() || s.getStatus() == AssignmentStatus.CANCELLED) {
                continue;
            }
            if (s.getDependsOn() != null) {
                for (TicketStep prereq : s.getDependsOn()) {
                    if (prereq != null && prereq.getId() != null && !prereq.isDeleted()) {
                        reverseGraph.computeIfAbsent(prereq.getId(), k -> new ArrayList<>()).add(s);
                    }
                }
            }
        }

        // BFS to collect all direct and transitive downstream dependent steps
        Queue<UUID> queue = new ArrayDeque<>();
        Set<UUID> visited = new HashSet<>();
        queue.add(reopenedStep.getId());
        visited.add(reopenedStep.getId());

        List<TicketStep> stepsToRevert = new ArrayList<>();
        while (!queue.isEmpty()) {
            UUID currentId = queue.poll();
            List<TicketStep> dependents = reverseGraph.getOrDefault(currentId, Collections.emptyList());
            for (TicketStep dependent : dependents) {
                if (dependent.getId() == null || !visited.add(dependent.getId())) {
                    continue;
                }
                if (dependent.getStatus() != AssignmentStatus.ASSIGNED) {
                    stepsToRevert.add(dependent);
                }
                queue.add(dependent.getId());
            }
        }

        // Clear old ResolutionEvidence (both imageUrl and resolutionNote) for reopenedStep and all reverted dependent steps
        Set<UUID> stepIdsToClearEvidence = new LinkedHashSet<>();
        stepIdsToClearEvidence.add(reopenedStep.getId());
        for (TicketStep dep : stepsToRevert) {
            if (dep.getId() != null) {
                stepIdsToClearEvidence.add(dep.getId());
            }
        }

        if (resolutionEvidenceRepository != null && !stepIdsToClearEvidence.isEmpty()) {
            List<ResolutionEvidence> oldEvidences = resolutionEvidenceRepository.findByTicketStep_IdIn(stepIdsToClearEvidence);
            if (oldEvidences != null && !oldEvidences.isEmpty()) {
                resolutionEvidenceRepository.deleteAll(oldEvidences);
            }
        }

        clearLoadedEvidences(reopenedStep);
        for (TicketStep s : steps) {
            if (s != null && s.getId() != null && stepIdsToClearEvidence.contains(s.getId())) {
                clearLoadedEvidences(s);
            }
        }

        if (reopenedStep.getAssignee() != null && notificationService != null) {
            notificationService.notifyStepReopenedForStaff(reopenedStep, actor, reason);
        }

        if (staffAvailabilitySyncService != null && reopenedStep.getAssignee() != null) {
            UUID reopenedAssigneeId = reopenedStep.getAssignee().getUserId();
            staffAvailabilitySyncService.markBusy(reopenedAssigneeId);
            staffAvailabilitySyncService.syncCompletedTasksCount(reopenedAssigneeId);
        }

        if (stepsToRevert.isEmpty()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        User historyActor = actor != null
                ? actor
                : (reopenedStep.getAssignee() != null ? reopenedStep.getAssignee() : ticket.getUser());
        String reopenedStepName = (reopenedStep.getStep() != null && reopenedStep.getStep().getStepName() != null)
                ? reopenedStep.getStep().getStepName()
                : String.valueOf(reopenedStep.getId());
        String reasonSuffix = (reason != null && !reason.isBlank())
                ? " Lý do: " + reason.trim()
                : "";

        for (TicketStep dependentStep : stepsToRevert) {
            AssignmentStatus prevStatus = dependentStep.getStatus();
            dependentStep.setStatus(AssignmentStatus.ASSIGNED);
            dependentStep.setStartedAt(null);
            dependentStep.setCompletedAt(null);
            dependentStep.setUpdatedAt(now);
            // Giữ nguyên dependentStep.notes (hướng dẫn của Manager)
            ticketStepRepository.save(dependentStep);

            if (staffAvailabilitySyncService != null && dependentStep.getAssignee() != null) {
                UUID depAssigneeId = dependentStep.getAssignee().getUserId();
                staffAvailabilitySyncService.markBusy(depAssigneeId);
                if (prevStatus == AssignmentStatus.RESOLVED || prevStatus == AssignmentStatus.COMPLETED) {
                    staffAvailabilitySyncService.syncCompletedTasksCount(depAssigneeId);
                }
            }

            String dependentStepName = (dependentStep.getStep() != null && dependentStep.getStep().getStepName() != null)
                    ? dependentStep.getStep().getStepName()
                    : String.valueOf(dependentStep.getId());

            if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket,
                        historyActor,
                        ActionType.ASSIGNED,
                        TicketStatus.IN_PROGRESS,
                        TicketStatus.IN_PROGRESS,
                        "Do bước tiên quyết '" + reopenedStepName + "' được yêu cầu làm lại, bước '" + dependentStepName
                                + "' đã tự động chuyển từ " + prevStatus + " về Đã phân công (ASSIGNED) chờ xử lý lại."
                                + reasonSuffix
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }

            if (dependentStep.getAssignee() != null && notificationService != null) {
                String title = "Bước xử lý chuyển về trạng thái chờ (ASSIGNED)";
                String content = "Bước '" + dependentStepName
                        + "' đã tự động chuyển về trạng thái Đã phân công (ASSIGNED) do bước tiên quyết '"
                        + reopenedStepName
                        + "' được quản lý yêu cầu làm lại. Vui lòng chờ bước tiên quyết hoàn thành trước khi thực hiện lại."
                        + reasonSuffix;
                notificationService.createAndSendNotification(ticket, List.of(dependentStep.getAssignee()), title, content);
            }

            log.info("Ticket {} - Step {} reopened. Reverted dependent step {} from {} to ASSIGNED.",
                    ticketId, reopenedStep.getId(), dependentStep.getId(), prevStatus);
        }
    }

    private List<TicketStep> fetchAllStepsForTicket(UUID ticketId) {
        List<TicketStep> steps = ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId);
        if (steps == null || steps.isEmpty()) {
            steps = ticketStepRepository.findByTicket_TicketId(ticketId);
        }
        if (steps == null || steps.isEmpty()) {
            steps = ticketStepRepository.findByTicketTicketId(ticketId);
        }
        return steps != null ? steps : Collections.emptyList();
    }

    private void clearLoadedEvidences(TicketStep step) {
        if (step != null && step.getEvidences() != null && Hibernate.isInitialized(step.getEvidences())) {
            step.getEvidences().clear();
        }
    }
}
