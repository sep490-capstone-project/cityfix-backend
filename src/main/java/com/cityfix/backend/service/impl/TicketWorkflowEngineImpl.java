package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.dto.WorkflowDispatchPlan;
import com.cityfix.backend.model.dto.WorkflowDispatchPlan.PlannedWorkflowStep;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.dto.response.LocationBoundary;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.ResolutionEvidenceRepository;
import com.cityfix.backend.repository.RoutingRuleRepository;
import com.cityfix.backend.repository.SubStepRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.TicketStepSubStepRepository;
import com.cityfix.backend.repository.WorkflowRepository;
import com.cityfix.backend.repository.WorkflowStepRepository;
import com.cityfix.backend.repository.WorkflowSubCategoryRepository;
import com.cityfix.backend.service.JurisdictionResolutionService;
import com.cityfix.backend.service.LocationService;
import com.cityfix.backend.service.SmartDispatchService;
import com.cityfix.backend.service.TicketWorkflowEngine;
import com.cityfix.backend.util.StepDagValidator;
import com.cityfix.backend.util.WorkflowSignatureUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.locationtech.jts.geom.Point;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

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
    private final WorkflowRepository workflowRepository;
    private final WorkflowSubCategoryRepository workflowSubCategoryRepository;
    private final WorkflowStepRepository workflowStepRepository;
    private final SubStepRepository subStepRepository;
    private final TicketStepSubStepRepository ticketStepSubStepRepository;
    private final com.cityfix.backend.repository.StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;
    private final RoutingRuleRepository routingRuleRepository;
    private final LocationService locationService;
    private final JurisdictionResolutionService jurisdictionResolutionService;
    private final SmartDispatchService smartDispatchService;
    private final com.cityfix.backend.service.StaffTicketQueueService staffTicketQueueService;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public void handleStepCompletion(UUID stepId) {
        TicketStep completedStep = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        if (ticketStepSubStepRepository != null
                && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)) {
            throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
        }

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
        if (entityManager != null) {
            entityManager.flush();
        }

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

        // 1. Kích hoạt/đưa vào hàng chờ các bước con phụ thuộc nếu TẤT CẢ các bước tiên quyết đã RESOLVED/COMPLETED
        List<TicketStep> activatedSteps = new ArrayList<>();
        Set<UUID> staffIdsWithInProgressInTx = new HashSet<>();
        Map<UUID, LocalDateTime> lastQueuedAtInTx = new HashMap<>();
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
                UUID candidateAssigneeId = candidateStep.getAssignee() != null ? candidateStep.getAssignee().getUserId() : null;
                boolean staffAlreadyInProgress = candidateAssigneeId != null && (
                        staffIdsWithInProgressInTx.contains(candidateAssigneeId)
                                || (staffTicketQueueService != null && staffTicketQueueService.hasInProgressStep(candidateAssigneeId))
                );

                User actor = completedStep.getAssignee() != null ? completedStep.getAssignee() : ticket.getUser();
                String completedStepName = completedStep.getStep() != null ? completedStep.getStep().getStepName() : String.valueOf(completedStep.getId());
                String candidateStepName = candidateStep.getStep() != null ? candidateStep.getStep().getStepName() : String.valueOf(candidateStep.getId());

                if (!staffAlreadyInProgress) {
                    candidateStep.setStatus(AssignmentStatus.IN_PROGRESS);
                    candidateStep.setStartedAt(now);
                    candidateStep.setQueuedAt(null);
                    if (candidateStep.getStep() != null && candidateStep.getStep().getDuration() != null && candidateStep.getStep().getDuration() > 0) {
                        candidateStep.setDeadline(now.plusHours(candidateStep.getStep().getDuration()));
                    }
                    candidateStep.setUpdatedAt(now);
                    ticketStepRepository.save(candidateStep);
                    activatedSteps.add(candidateStep);
                    if (candidateAssigneeId != null) {
                        staffIdsWithInProgressInTx.add(candidateAssigneeId);
                    }

                    if (staffAvailabilitySyncService != null && candidateAssigneeId != null) {
                        staffAvailabilitySyncService.markBusy(candidateAssigneeId);
                    }

                    TicketHistory history = ticketHistoryMapper.toTicketHistory(
                            ticket, actor, ActionType.WORK_STARTED, TicketStatus.IN_PROGRESS, TicketStatus.IN_PROGRESS,
                            "Bước '" + completedStepName
                                    + "' hoàn thành. Tự động kích hoạt bước '"
                                    + candidateStepName
                                    + "' sang Đang xử lý."
                    );
                    ticketHistoryRepository.save(history);

                    if (notificationService != null) {
                        notificationService.notifyStepStarted(candidateStep, candidateStep.getAssignee());
                        notificationService.notifyStepUnlockedForStaff(candidateStep, completedStep);
                    }
                    log.info("Ticket {} - Step {} completed. Activated downstream step {}.", ticketId, completedStep.getId(), candidateStep.getId());
                } else {
                    candidateStep.setStatus(AssignmentStatus.ASSIGNED);
                    candidateStep.setStartedAt(null);
                    LocalDateTime queuedAt = lastQueuedAtInTx.containsKey(candidateAssigneeId)
                            ? lastQueuedAtInTx.get(candidateAssigneeId).plusNanos(1_000_000L)
                            : (staffTicketQueueService != null
                                ? staffTicketQueueService.nextQueueTimestamp(candidateAssigneeId, now)
                                : now);
                    candidateStep.setQueuedAt(queuedAt);
                    lastQueuedAtInTx.put(candidateAssigneeId, queuedAt);
                    candidateStep.setUpdatedAt(now);
                    ticketStepRepository.save(candidateStep);

                    if (staffAvailabilitySyncService != null) {
                        staffAvailabilitySyncService.markBusy(candidateAssigneeId);
                    }

                    TicketHistory history = ticketHistoryMapper.toTicketHistory(
                            ticket, actor, ActionType.ASSIGNED, TicketStatus.IN_PROGRESS, TicketStatus.IN_PROGRESS,
                            "Bước '" + completedStepName
                                    + "' hoàn thành. Bước '"
                                    + candidateStepName
                                    + "' đã được mở khóa và đưa vào hàng chờ (ASSIGNED) do nhân viên đang có vé Đang xử lý."
                    );
                    ticketHistoryRepository.save(history);

                    if (notificationService != null) {
                        notificationService.notifyStepAssigned(candidateStep, actor);
                    }
                    log.info("Ticket {} - Step {} completed. Queued unlocked downstream step {} for busy staff {}.",
                            ticketId, completedStep.getId(), candidateStep.getId(), candidateAssigneeId);
                }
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
            if (ticket.getStatus() != TicketStatus.RESOLVED && ticket.getStatus() != TicketStatus.COMPLETED) {
                ticket.setStatus(TicketStatus.RESOLVED);
                ticketRepository.save(ticket);

                User actor = completedStep.getAssignee() != null ? completedStep.getAssignee() : ticket.getUser();
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, actor, ActionType.CLOSED, prevStatus, TicketStatus.RESOLVED,
                        "Tất cả các bước xử lý của vé đã được quản lý phê duyệt hoàn thành. Sự cố chuyển sang trạng thái Đã giải quyết, chờ lập biên bản nghiệm thu tổng."
                );
                ticketHistoryRepository.save(history);
            }

            notificationService.notifyStepCompleted(completedStep, completedStep.getAssignee(), true);
            if (prevStatus != TicketStatus.RESOLVED && prevStatus != TicketStatus.COMPLETED) {
                notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.RESOLVED);
            }
            log.info("Ticket {} - All steps COMPLETED. Ticket kept at RESOLVED awaiting Layer 2 acceptance.", ticketId);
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

        if (ticketStepSubStepRepository != null && !stepIdsToClearEvidence.isEmpty()) {
            List<TicketStepSubStep> completedSubSteps =
                    ticketStepSubStepRepository.findByTicketStep_IdInAndIsCompletedTrue(stepIdsToClearEvidence);
            if (completedSubSteps != null && !completedSubSteps.isEmpty()) {
                LocalDateTime resetTime = LocalDateTime.now();
                for (TicketStepSubStep subStep : completedSubSteps) {
                    if (subStep != null) {
                        subStep.setCompleted(false);
                        subStep.setCompletedAt(null);
                        subStep.setCompletedBy(null);
                        subStep.setUpdatedAt(resetTime);
                    }
                }
                ticketStepSubStepRepository.saveAll(completedSubSteps);
            }
        }

        // Tự động chuyển các PDF nghiệm thu đang PENDING của các bước phụ thuộc phía sau bị cascade reset sang REJECTED
        if (stepAcceptanceSubmissionRepository != null && !stepsToRevert.isEmpty()) {
            Set<UUID> revertedStepIds = stepsToRevert.stream()
                    .map(TicketStep::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (!revertedStepIds.isEmpty()) {
                List<StepAcceptanceSubmission> stalePendingSubmissions =
                        stepAcceptanceSubmissionRepository.findByTicketStep_IdInAndStatusAndIsDeletedFalse(
                                revertedStepIds, com.cityfix.backend.model.enums.StepAcceptanceStatus.PENDING
                        );
                if (stalePendingSubmissions != null && !stalePendingSubmissions.isEmpty()) {
                    LocalDateTime rejectTime = LocalDateTime.now();
                    String reopenedName = (reopenedStep.getStep() != null && reopenedStep.getStep().getStepName() != null)
                            ? reopenedStep.getStep().getStepName()
                            : String.valueOf(reopenedStep.getId());
                    String autoRejectNote = "Tự động từ chối do bước tiên quyết '" + reopenedName + "' bị yêu cầu làm lại.";
                    for (StepAcceptanceSubmission stale : stalePendingSubmissions) {
                        stale.setStatus(com.cityfix.backend.model.enums.StepAcceptanceStatus.REJECTED);
                        stale.setReviewedBy(actor);
                        stale.setReviewedAt(rejectTime);
                        stale.setReviewNote(autoRejectNote);
                    }
                    stepAcceptanceSubmissionRepository.saveAll(stalePendingSubmissions);
                }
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
            dependentStep.setQueuedAt(null);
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

    @Override
    @Transactional(readOnly = true)
    public WorkflowDispatchPlan prepareWorkflowDispatchPlan(
            List<SubCategory> subCategories,
            Point ticketLocation,
            String rawAddress
    ) {
        return prepareWorkflowDispatchPlan(subCategories, ticketLocation, rawAddress, false);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowDispatchPlan prepareWorkflowDispatchPlan(
            List<SubCategory> subCategories,
            Point ticketLocation,
            String rawAddress,
            boolean isLifeThreatening
    ) {
        if (subCategories == null || subCategories.isEmpty()) {
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do sự cố chưa có danh mục chi tiết");
        }
        if (workflowRepository == null || workflowStepRepository == null || smartDispatchService == null) {
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do hệ thống quy trình chưa sẵn sàng");
        }

        List<UUID> subCategoryIds = subCategories.stream()
                .filter(Objects::nonNull)
                .map(SubCategory::getSubCategoryId)
                .filter(Objects::nonNull)
                .toList();
        if (subCategoryIds.isEmpty()) {
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do danh sách sự cố phụ không hợp lệ");
        }

        final String signature;
        try {
            signature = WorkflowSignatureUtils.buildSignature(subCategoryIds);
        } catch (AppException ex) {
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do tổ hợp sự cố phụ vượt giới hạn quy trình mẫu");
        }

        Optional<Workflow> workflowOpt = workflowRepository
                .findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(signature);
        if (workflowOpt.isEmpty()) {
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do chưa có quy trình mẫu đang hoạt động cho tổ hợp sự cố này");
        }

        Workflow workflow = workflowOpt.get();
        UUID workflowId = workflow.getWorkflowId();

        if (workflowSubCategoryRepository != null) {
            List<WorkflowSubCategory> subCatMappings = workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(workflowId);
            if (!hasAllActiveSubCategoriesAndCategories(subCatMappings)) {
                return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do quy trình mẫu có danh mục sự cố đã ngừng hoạt động");
            }
        }

        List<WorkflowStep> rawWorkflowSteps = workflowStepRepository.findWithStepDetailsByWorkflowId(workflowId);
        if (rawWorkflowSteps == null || rawWorkflowSteps.isEmpty()) {
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do quy trình mẫu chưa cấu hình bước xử lý");
        }

        Map<UUID, WorkflowStep> workflowStepByMasterId = new LinkedHashMap<>();
        for (WorkflowStep ws : rawWorkflowSteps) {
            if (ws == null || ws.getStep() == null || ws.getStep().getStepId() == null || ws.getStep().isDeleted()) {
                return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do quy trình mẫu chứa bước xử lý không hợp lệ hoặc đã bị xóa");
            }
            UUID masterStepId = ws.getStep().getStepId();
            if (workflowStepByMasterId.put(masterStepId, ws) != null) {
                return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do quy trình mẫu chứa bước xử lý trùng lặp");
            }
        }

        Map<UUID, Set<UUID>> dependsOnMasterIdsByStep = new HashMap<>();
        for (Map.Entry<UUID, WorkflowStep> entry : workflowStepByMasterId.entrySet()) {
            UUID masterStepId = entry.getKey();
            WorkflowStep ws = entry.getValue();
            Set<UUID> depMasterIds = new LinkedHashSet<>();
            if (ws.getDependsOn() != null) {
                for (WorkflowStep depWs : ws.getDependsOn()) {
                    if (depWs != null && depWs.getStep() != null && depWs.getStep().getStepId() != null) {
                        depMasterIds.add(depWs.getStep().getStepId());
                    }
                }
            }
            dependsOnMasterIdsByStep.put(masterStepId, depMasterIds);
        }

        try {
            StepDagValidator.validateDag(workflowStepByMasterId.keySet(), dependsOnMasterIdsByStep);
        } catch (AppException ex) {
            log.warn("Workflow {} failed runtime DAG validation: {}", workflowId, ex.getMessage());
            return WorkflowDispatchPlan.manualReview("Chuyển sang duyệt thủ công do đồ thị phụ thuộc của quy trình mẫu không hợp lệ");
        }

        List<WorkflowStep> orderedSteps = topologicalSortWorkflowSteps(workflowStepByMasterId, dependsOnMasterIdsByStep);
        Map<UUID, Set<UUID>> transitiveAncestors = computeTransitiveAncestors(orderedSteps, dependsOnMasterIdsByStep);

        boolean hasValidLocation = isValidPoint(ticketLocation);
        double latitude = hasValidLocation ? ticketLocation.getY() : 0.0;
        double longitude = hasValidLocation ? ticketLocation.getX() : 0.0;

        String province = null;
        String ward = null;
        boolean wardResolvedFromGps = false;
        if (hasValidLocation && locationService != null) {
            LocationBoundary boundary = locationService.getBoundaryFromCoordinates(latitude, longitude);
            if (boundary != null) {
                province = boundary.getProvince();
                ward = boundary.getWard();
                wardResolvedFromGps = ward != null && !ward.isBlank();
            }
        }
        if (province == null || province.isBlank()) {
            province = extractLocationFromAddress(rawAddress, "PROVINCE");
        }
        if (ward == null || ward.isBlank()) {
            ward = extractLocationFromAddress(rawAddress, "WARD");
        }

        Map<UUID, JurisdictionResolutionResponse> gisCache = new HashMap<>();
        Map<UUID, List<RoutingRule>> routingRulesCache = new HashMap<>();
        Map<UUID, UUID> assignedNonThirdPartyStaffByStep = new LinkedHashMap<>();
        List<PlannedWorkflowStep> plannedSteps = new ArrayList<>(orderedSteps.size());

        for (WorkflowStep ws : orderedSteps) {
            Step masterStep = ws.getStep();
            UUID masterStepId = masterStep.getStepId();
            SubCategory stepSubCategory = masterStep.getSubCategory();
            Category stepCategory = stepSubCategory != null ? stepSubCategory.getCategory() : null;
            UUID categoryId = stepCategory != null ? stepCategory.getCategoryId() : null;

            if (categoryId == null) {
                return WorkflowDispatchPlan.manualReview(
                        "Chuyển sang duyệt thủ công do bước '" + masterStep.getStepName() + "' thiếu thông tin danh mục xử lý"
                );
            }

            ManagementLevel effectiveLevel = resolveEffectiveManagementLevel(
                    ws, stepSubCategory, categoryId, hasValidLocation, latitude, longitude, gisCache
            );

            UUID resolvedZoneId = null;
            JurisdictionResolutionResponse gisRes = gisCache.get(categoryId);
            if (gisRes != null && gisRes.isMatched()) {
                resolvedZoneId = gisRes.getZoneId();
            }

            Optional<Department> departmentOpt = findMatchingDepartmentByLevel(
                    categoryId, resolvedZoneId, province, ward, wardResolvedFromGps, rawAddress, effectiveLevel, routingRulesCache
            );
            if (departmentOpt.isEmpty()) {
                return WorkflowDispatchPlan.manualReview(
                        "Chuyển sang duyệt thủ công do chưa có quy tắc định tuyến phù hợp cho bước '"
                                + masterStep.getStepName() + "' (cấp " + effectiveLevel + ")"
                );
            }
            Department department = departmentOpt.get();
            ManagementLevel departmentLevel = department.getManagementLevel() != null
                    ? department.getManagementLevel()
                    : ManagementLevel.WARD;

            Optional<User> assigneeOpt;
            if (departmentLevel == ManagementLevel.THIRD_PARTY) {
                assigneeOpt = isLifeThreatening
                        ? smartDispatchService.selectBestStaff(department, masterStep, ticketLocation, Collections.emptySet(), true)
                        : smartDispatchService.selectBestStaff(department, masterStep, ticketLocation, Collections.emptySet());
            } else {
                Set<UUID> allAssignedStaffIds = new LinkedHashSet<>(assignedNonThirdPartyStaffByStep.values());
                Set<UUID> parallelConflictStaffIds = new LinkedHashSet<>();
                for (Map.Entry<UUID, UUID> assignedEntry : assignedNonThirdPartyStaffByStep.entrySet()) {
                    UUID prevMasterStepId = assignedEntry.getKey();
                    UUID prevStaffId = assignedEntry.getValue();
                    if (!areStrictlySequential(prevMasterStepId, masterStepId, transitiveAncestors)) {
                        parallelConflictStaffIds.add(prevStaffId);
                    }
                }

                // Attempt 1: ưu tiên chọn Đội chưa nhận bước nào khác trong cùng Ticket
                assigneeOpt = isLifeThreatening
                        ? smartDispatchService.selectBestStaff(department, masterStep, ticketLocation, allAssignedStaffIds, true)
                        : smartDispatchService.selectBestStaff(department, masterStep, ticketLocation, allAssignedStaffIds);

                // Attempt 2: nếu hết đội khác nhưng có ít nhất 1 bước tuần tự trước đó, cho phép tái dùng đội (vẫn cấm trùng trên nhánh song song)
                if (assigneeOpt.isEmpty() && allAssignedStaffIds.size() > parallelConflictStaffIds.size()) {
                    assigneeOpt = isLifeThreatening
                            ? smartDispatchService.selectBestStaff(department, masterStep, ticketLocation, parallelConflictStaffIds, true)
                            : smartDispatchService.selectBestStaff(department, masterStep, ticketLocation, parallelConflictStaffIds);
                }
            }

            if (assigneeOpt.isEmpty()) {
                return WorkflowDispatchPlan.manualReview(
                        "Chuyển sang duyệt thủ công do không tìm được đội thi công phù hợp/đang rảnh cho bước '"
                                + masterStep.getStepName() + "' thuộc đơn vị " + department.getName()
                );
            }

            User selectedStaff = assigneeOpt.get();
            if (departmentLevel != ManagementLevel.THIRD_PARTY && selectedStaff.getUserId() != null) {
                assignedNonThirdPartyStaffByStep.put(masterStepId, selectedStaff.getUserId());
            }

            plannedSteps.add(PlannedWorkflowStep.builder()
                    .workflowStep(ws)
                    .effectiveManagementLevel(effectiveLevel)
                    .department(department)
                    .assignee(selectedStaff)
                    .dependsOnMasterStepIds(dependsOnMasterIdsByStep.getOrDefault(masterStepId, Collections.emptySet()))
                    .build());
        }

        return WorkflowDispatchPlan.matched(workflow, plannedSteps);
    }

    @Override
    @Transactional
    public List<TicketStep> instantiateWorkflowSteps(Ticket ticket, WorkflowDispatchPlan plan) {
        if (ticket == null || plan == null || !plan.isMatched()
                || plan.getPlannedSteps() == null || plan.getPlannedSteps().isEmpty()) {
            return Collections.emptyList();
        }

        LocalDateTime baseTime = ticket.getCreatedAt() != null ? ticket.getCreatedAt() : LocalDateTime.now();
        List<PlannedWorkflowStep> plannedSteps = plan.getPlannedSteps();
        Map<UUID, LocalDateTime> computedDeadlineByMasterStepId = new HashMap<>();
        List<TicketStep> stepsToCreate = new ArrayList<>(plannedSteps.size());

        // Pha 1: Tạo TicketStep theo thứ tự Topo và tính deadline critical path theo DAG
        for (PlannedWorkflowStep planned : plannedSteps) {
            WorkflowStep ws = planned.getWorkflowStep();
            Step masterStep = ws.getStep();
            UUID masterStepId = masterStep.getStepId();

            LocalDateTime projectedStart = baseTime;
            Set<UUID> prereqIds = planned.getDependsOnMasterStepIds();
            if (prereqIds != null && !prereqIds.isEmpty()) {
                LocalDateTime latestPrereqDeadline = prereqIds.stream()
                        .map(computedDeadlineByMasterStepId::get)
                        .filter(Objects::nonNull)
                        .max(LocalDateTime::compareTo)
                        .orElse(null);
                if (latestPrereqDeadline != null) {
                    projectedStart = latestPrereqDeadline;
                }
            }

            LocalDateTime stepDeadline = null;
            if (masterStep.getDuration() != null && masterStep.getDuration() > 0) {
                stepDeadline = projectedStart.plusHours(masterStep.getDuration());
            }
            computedDeadlineByMasterStepId.put(masterStepId, stepDeadline != null ? stepDeadline : projectedStart);

            TicketStep ticketStep = TicketStep.builder()
                    .ticket(ticket)
                    .step(masterStep)
                    .assignee(planned.getAssignee())
                    .status(AssignmentStatus.ASSIGNED)
                    .stepNumber(ws.getOrderIndex())
                    .isPDF(Boolean.TRUE.equals(masterStep.getIsPDF()))
                    .isImage(Boolean.TRUE.equals(masterStep.getIsImage()))
                    .startedAt(null)
                    .deadline(stepDeadline)
                    .dependsOn(new HashSet<>())
                    .subSteps(new ArrayList<>())
                    .build();
            stepsToCreate.add(ticketStep);
        }

        List<TicketStep> persistedSteps = ticketStepRepository.saveAll(stepsToCreate);
        if (persistedSteps == null || persistedSteps.isEmpty()) {
            persistedSteps = stepsToCreate;
        }
        if (entityManager != null) {
            entityManager.flush();
        }

        Map<UUID, TicketStep> persistedByMasterStepId = new HashMap<>();
        for (TicketStep ts : persistedSteps) {
            if (ts != null && ts.getStep() != null && ts.getStep().getStepId() != null) {
                persistedByMasterStepId.put(ts.getStep().getStepId(), ts);
            }
        }

        // Pha 2: Nối đồ thị phụ thuộc TicketStep.dependsOn từ WorkflowStep.dependsOn
        boolean hasDependencies = false;
        for (PlannedWorkflowStep planned : plannedSteps) {
            UUID masterStepId = planned.getMasterStepId();
            TicketStep current = persistedByMasterStepId.get(masterStepId);
            if (current == null) {
                continue;
            }
            Set<UUID> prereqMasterIds = planned.getDependsOnMasterStepIds();
            if (prereqMasterIds != null && !prereqMasterIds.isEmpty()) {
                if (current.getDependsOn() == null) {
                    current.setDependsOn(new HashSet<>());
                } else {
                    current.getDependsOn().clear();
                }
                for (UUID depMasterId : prereqMasterIds) {
                    TicketStep depTicketStep = persistedByMasterStepId.get(depMasterId);
                    if (depTicketStep != null) {
                        current.getDependsOn().add(depTicketStep);
                        hasDependencies = true;
                    }
                }
            }
        }
        if (hasDependencies) {
            List<TicketStep> savedWithDeps = ticketStepRepository.saveAll(persistedSteps);
            if (savedWithDeps != null && !savedWithDeps.isEmpty()) {
                persistedSteps = savedWithDeps;
            }
        }

        // Pha 2.5: Tự động chuyển bước mốc (anchor step) sang IN_PROGRESS nếu Staff có 0 việc IN_PROGRESS;
        // nếu Staff đã có >= 1 bước IN_PROGRESS thì giữ ASSIGNED và đưa vào hàng chờ Priority FIFO
        if (staffTicketQueueService != null) {
            persistedSteps.stream()
                    .filter(s -> s != null && (s.getDependsOn() == null || s.getDependsOn().isEmpty()))
                    .map(TicketStep::getAssignee)
                    .filter(Objects::nonNull)
                    .map(User::getUserId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .sorted()
                    .forEach(staffTicketQueueService::lockStaffQueue);
        }

        LocalDateTime dispatchNow = LocalDateTime.now();
        Set<UUID> staffIdsWithInProgressInTx = new HashSet<>();
        Map<UUID, LocalDateTime> lastQueuedAtInTx = new HashMap<>();
        List<TicketStep> startedAnchorSteps = new ArrayList<>();
        boolean statusOrQueueChanged = false;

        for (TicketStep ts : persistedSteps) {
            if (ts == null) {
                continue;
            }
            boolean isAnchor = ts.getDependsOn() == null || ts.getDependsOn().isEmpty();
            if (isAnchor) {
                UUID assigneeId = ts.getAssignee() != null ? ts.getAssignee().getUserId() : null;
                boolean staffAlreadyInProgress = assigneeId != null && (
                        staffIdsWithInProgressInTx.contains(assigneeId)
                                || (staffTicketQueueService != null && staffTicketQueueService.hasInProgressStep(assigneeId))
                );
                if (!staffAlreadyInProgress) {
                    ts.setStatus(AssignmentStatus.IN_PROGRESS);
                    ts.setStartedAt(dispatchNow);
                    ts.setQueuedAt(null);
                    ts.setUpdatedAt(dispatchNow);
                    startedAnchorSteps.add(ts);
                    if (assigneeId != null) {
                        staffIdsWithInProgressInTx.add(assigneeId);
                    }
                    statusOrQueueChanged = true;
                } else {
                    ts.setStatus(AssignmentStatus.ASSIGNED);
                    ts.setStartedAt(null);
                    LocalDateTime queuedAt = lastQueuedAtInTx.containsKey(assigneeId)
                            ? lastQueuedAtInTx.get(assigneeId).plusNanos(1_000_000L)
                            : (staffTicketQueueService != null
                                ? staffTicketQueueService.nextQueueTimestamp(assigneeId, dispatchNow)
                                : dispatchNow);
                    ts.setQueuedAt(queuedAt);
                    lastQueuedAtInTx.put(assigneeId, queuedAt);
                    ts.setUpdatedAt(dispatchNow);
                    statusOrQueueChanged = true;
                }
            } else {
                ts.setQueuedAt(null);
            }
        }

        if (statusOrQueueChanged) {
            List<TicketStep> savedAfterActivation = ticketStepRepository.saveAll(persistedSteps);
            if (savedAfterActivation != null && !savedAfterActivation.isEmpty()) {
                persistedSteps = savedAfterActivation;
            }
        }

        if (!startedAnchorSteps.isEmpty()) {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
            if (ticketRepository != null) {
                ticketRepository.save(ticket);
            }
            if (notificationService != null) {
                for (TicketStep started : startedAnchorSteps) {
                    notificationService.notifyStepStarted(started, started.getAssignee());
                }
            }
        } else {
            ticket.setStatus(TicketStatus.ASSIGNED);
        }

        if (ticket.getSteps() == null) {
            ticket.setSteps(new ArrayList<>(persistedSteps));
        } else {
            ticket.getSteps().addAll(persistedSteps);
        }

        // Pha 3: Sao chép toàn bộ SubStep mẫu sang TicketStepSubStep
        cloneSubStepsForTicketSteps(persistedSteps);

        // Pha 4: Đồng bộ trạng thái bận (is_available = false) cho các Đội được gán
        if (staffAvailabilitySyncService != null) {
            persistedSteps.stream()
                    .filter(Objects::nonNull)
                    .map(TicketStep::getAssignee)
                    .filter(Objects::nonNull)
                    .map(User::getUserId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .forEach(staffAvailabilitySyncService::markBusy);
        }

        return persistedSteps;
    }

    @Override
    @Transactional
    public void cloneSubStepsForTicketSteps(Collection<TicketStep> ticketSteps) {
        if (ticketSteps == null || ticketSteps.isEmpty()
                || subStepRepository == null || ticketStepSubStepRepository == null) {
            return;
        }

        List<TicketStep> validTicketSteps = ticketSteps.stream()
                .filter(Objects::nonNull)
                .filter(ts -> !ts.isDeleted() && ts.getStep() != null && ts.getStep().getStepId() != null)
                .toList();
        if (validTicketSteps.isEmpty()) {
            return;
        }

        List<UUID> persistedStepIds = validTicketSteps.stream()
                .map(TicketStep::getId)
                .filter(Objects::nonNull)
                .toList();
        Set<UUID> alreadyHasSubSteps = Collections.emptySet();
        if (!persistedStepIds.isEmpty()) {
            List<UUID> existingIds = ticketStepSubStepRepository.findTicketStepIdsWithExistingSubSteps(persistedStepIds);
            if (existingIds != null && !existingIds.isEmpty()) {
                alreadyHasSubSteps = new HashSet<>(existingIds);
            }
        }

        Set<UUID> existingStepIds = alreadyHasSubSteps;
        List<TicketStep> stepsNeedingClone = validTicketSteps.stream()
                .filter(ts -> ts.getId() == null || !existingStepIds.contains(ts.getId()))
                .toList();
        if (stepsNeedingClone.isEmpty()) {
            return;
        }

        Set<UUID> masterStepIds = stepsNeedingClone.stream()
                .map(ts -> ts.getStep().getStepId())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        List<SubStep> templateSubSteps = subStepRepository
                .findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(masterStepIds);
        if (templateSubSteps == null || templateSubSteps.isEmpty()) {
            return;
        }

        Map<UUID, List<SubStep>> templatesByMasterStepId = new HashMap<>();
        for (SubStep template : templateSubSteps) {
            if (template != null && !template.isDeleted()
                    && template.getStep() != null && template.getStep().getStepId() != null) {
                templatesByMasterStepId
                        .computeIfAbsent(template.getStep().getStepId(), k -> new ArrayList<>())
                        .add(template);
            }
        }

        List<TicketStepSubStep> clonesToSave = new ArrayList<>();
        for (TicketStep ts : stepsNeedingClone) {
            List<SubStep> templates = templatesByMasterStepId.get(ts.getStep().getStepId());
            if (templates == null || templates.isEmpty()) {
                continue;
            }
            if (ts.getSubSteps() == null) {
                ts.setSubSteps(new ArrayList<>());
            }
            for (SubStep template : templates) {
                TicketStepSubStep clone = TicketStepSubStep.builder()
                        .ticketStep(ts)
                        .sourceSubStep(template)
                        .title(template.getTitle())
                        .description(template.getDescription())
                        .orderIndex(template.getOrderIndex())
                        .isCompleted(false)
                        .build();
                clonesToSave.add(clone);
                ts.getSubSteps().add(clone);
            }
        }

        if (!clonesToSave.isEmpty()) {
            ticketStepSubStepRepository.saveAll(clonesToSave);
        }
    }

    private boolean hasAllActiveSubCategoriesAndCategories(List<WorkflowSubCategory> subCatMappings) {
        if (subCatMappings == null || subCatMappings.isEmpty()) {
            return false;
        }
        for (WorkflowSubCategory wsc : subCatMappings) {
            SubCategory sc = wsc != null ? wsc.getSubCategory() : null;
            if (sc == null || sc.isDeleted() || !sc.isActive()) {
                return false;
            }
            Category cat = sc.getCategory();
            if (cat != null && (cat.isDeleted() || !cat.isActive())) {
                return false;
            }
        }
        return true;
    }

    private List<WorkflowStep> topologicalSortWorkflowSteps(
            Map<UUID, WorkflowStep> workflowStepByMasterId,
            Map<UUID, Set<UUID>> dependsOnMasterIdsByStep
    ) {
        Comparator<WorkflowStep> stepComparator = Comparator
                .comparing(WorkflowStep::getOrderIndex, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(WorkflowStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(ws -> ws.getStep().getStepId());

        Map<UUID, Integer> inDegree = new HashMap<>();
        Map<UUID, List<UUID>> dependentsByPrereq = new HashMap<>();
        for (UUID stepId : workflowStepByMasterId.keySet()) {
            Set<UUID> deps = dependsOnMasterIdsByStep.getOrDefault(stepId, Collections.emptySet());
            inDegree.put(stepId, deps.size());
            for (UUID depId : deps) {
                dependentsByPrereq.computeIfAbsent(depId, k -> new ArrayList<>()).add(stepId);
            }
        }

        PriorityQueue<WorkflowStep> readyQueue = new PriorityQueue<>(stepComparator);
        for (Map.Entry<UUID, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                readyQueue.add(workflowStepByMasterId.get(entry.getKey()));
            }
        }

        List<WorkflowStep> ordered = new ArrayList<>(workflowStepByMasterId.size());
        while (!readyQueue.isEmpty()) {
            WorkflowStep current = readyQueue.poll();
            ordered.add(current);
            UUID currentId = current.getStep().getStepId();
            for (UUID dependentId : dependentsByPrereq.getOrDefault(currentId, Collections.emptyList())) {
                int remaining = inDegree.merge(dependentId, -1, Integer::sum);
                if (remaining == 0) {
                    readyQueue.add(workflowStepByMasterId.get(dependentId));
                }
            }
        }
        return ordered;
    }

    private Map<UUID, Set<UUID>> computeTransitiveAncestors(
            List<WorkflowStep> topoOrderedSteps,
            Map<UUID, Set<UUID>> dependsOnMasterIdsByStep
    ) {
        Map<UUID, Set<UUID>> ancestors = new HashMap<>();
        for (WorkflowStep ws : topoOrderedSteps) {
            UUID stepId = ws.getStep().getStepId();
            Set<UUID> stepAncestors = new HashSet<>();
            for (UUID depId : dependsOnMasterIdsByStep.getOrDefault(stepId, Collections.emptySet())) {
                stepAncestors.add(depId);
                stepAncestors.addAll(ancestors.getOrDefault(depId, Collections.emptySet()));
            }
            ancestors.put(stepId, stepAncestors);
        }
        return ancestors;
    }

    private boolean areStrictlySequential(
            UUID stepIdA,
            UUID stepIdB,
            Map<UUID, Set<UUID>> transitiveAncestors
    ) {
        if (stepIdA == null || stepIdB == null || stepIdA.equals(stepIdB)) {
            return false;
        }
        return transitiveAncestors.getOrDefault(stepIdA, Collections.emptySet()).contains(stepIdB)
                || transitiveAncestors.getOrDefault(stepIdB, Collections.emptySet()).contains(stepIdA);
    }

    private ManagementLevel resolveEffectiveManagementLevel(
            WorkflowStep workflowStep,
            SubCategory stepSubCategory,
            UUID categoryId,
            boolean hasValidLocation,
            double latitude,
            double longitude,
            Map<UUID, JurisdictionResolutionResponse> gisCache
    ) {
        ManagementLevel baseLevel = workflowStep.getManagementLevel();
        if (baseLevel == null) {
            baseLevel = (stepSubCategory != null && stepSubCategory.getDefaultLevel() != null)
                    ? stepSubCategory.getDefaultLevel()
                    : ManagementLevel.WARD;
        }
        if (baseLevel == ManagementLevel.THIRD_PARTY) {
            return ManagementLevel.THIRD_PARTY;
        }
        if (jurisdictionResolutionService != null && hasValidLocation && categoryId != null) {
            JurisdictionResolutionResponse gisRes = gisCache.computeIfAbsent(
                    categoryId,
                    cid -> jurisdictionResolutionService.resolveJurisdiction(latitude, longitude, cid)
            );
            if (gisRes != null && gisRes.isMatched() && gisRes.getResolvedManagementLevel() != null) {
                return gisRes.getResolvedManagementLevel();
            }
        }
        return baseLevel;
    }

    private Optional<Department> findMatchingDepartmentByLevel(
            UUID categoryId,
            UUID resolvedZoneId,
            String province,
            String ward,
            boolean wardResolvedFromGps,
            String rawAddress,
            ManagementLevel targetLevel,
            Map<UUID, List<RoutingRule>> routingRulesCache
    ) {
        if (categoryId == null || routingRuleRepository == null || targetLevel == null) {
            return Optional.empty();
        }
        List<RoutingRule> categoryRules = routingRulesCache.computeIfAbsent(
                categoryId,
                cid -> {
                    List<RoutingRule> fetched = routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(cid);
                    return fetched != null ? fetched : Collections.emptyList();
                }
        );

        List<RoutingRule> allLevelRules = categoryRules.stream()
                .filter(r -> r != null && !r.isDeleted() && r.getDepartment() != null && !r.getDepartment().isDeleted())
                .filter(r -> resolveDepartmentLevel(r.getDepartment()) == targetLevel)
                .toList();
        if (allLevelRules.isEmpty()) {
            return Optional.empty();
        }

        // Ưu tiên 1 (Specific Zone): nếu bước có resolvedZoneId từ PostGIS, tìm rule riêng gắn zone_id đó trước
        if (resolvedZoneId != null) {
            Optional<Department> zoneSpecificMatch = allLevelRules.stream()
                    .filter(r -> r.getZone() != null && resolvedZoneId.equals(r.getZone().getZoneId()))
                    .map(RoutingRule::getDepartment)
                    .findFirst();
            if (zoneSpecificMatch.isPresent()) {
                return zoneSpecificMatch;
            }
        }

        // Ưu tiên 2 (Administrative Fallback): chỉ tìm trong tập rule chung có zone IS NULL
        List<RoutingRule> levelRules = allLevelRules.stream()
                .filter(r -> r.getZone() == null)
                .toList();
        if (levelRules.isEmpty()) {
            return Optional.empty();
        }

        String normProvince = normalizeLocationName(province, "PROVINCE");
        String normWard = normalizeLocationName(ward, "WARD");
        List<String> addressSegments = extractAddressSegments(rawAddress);

        if (targetLevel == ManagementLevel.WARD) {
            // 1. Exact province + ward match
            if (province != null && ward != null) {
                Optional<Department> exact = levelRules.stream()
                        .filter(r -> province.equals(r.getProvince()) && ward.equals(r.getWard()))
                        .map(RoutingRule::getDepartment)
                        .findFirst();
                if (exact.isPresent()) {
                    return exact;
                }
            }
            // 2. Normalized province + ward match
            if (normProvince != null && !normProvince.isEmpty() && normWard != null && !normWard.isEmpty()) {
                Optional<Department> normalized = levelRules.stream()
                        .filter(r -> r.getProvince() != null && !r.getProvince().isBlank()
                                && r.getWard() != null && !r.getWard().isBlank())
                        .filter(r -> normProvince.equalsIgnoreCase(normalizeLocationName(r.getProvince(), "PROVINCE"))
                                && normWard.equalsIgnoreCase(normalizeLocationName(r.getWard(), "WARD")))
                        .map(RoutingRule::getDepartment)
                        .findFirst();
                if (normalized.isPresent()) {
                    return normalized;
                }
            }
            // Nếu GPS đã xác định ward rõ ràng mà không khớp rule -> không đoán mò bằng chuỗi địa chỉ
            if (wardResolvedFromGps) {
                return Optional.empty();
            }
            // 3. Fallback so khớp chính xác theo từng phân đoạn địa chỉ (tránh "Phường 10" khớp nhầm "Phường 1")
            if (!addressSegments.isEmpty()) {
                return levelRules.stream()
                        .filter(r -> r.getProvince() != null && !r.getProvince().isBlank()
                                && r.getWard() != null && !r.getWard().isBlank())
                        .filter(r -> {
                            String rp = normalizeLocationName(r.getProvince(), "PROVINCE");
                            String rw = normalizeLocationName(r.getWard(), "WARD");
                            boolean provMatch = (normProvince != null && normProvince.equalsIgnoreCase(rp))
                                    || matchesAddressSegment(addressSegments, rp, "PROVINCE");
                            boolean wardMatch = matchesAddressSegment(addressSegments, rw, "WARD");
                            return provMatch && wardMatch;
                        })
                        .map(RoutingRule::getDepartment)
                        .findFirst();
            }
            return Optional.empty();
        }

        // CITY & THIRD_PARTY: ưu tiên rule cấp tỉnh/thành phố (ward == null/blank) khớp province -> wildcard (province == null/blank, ward == null/blank)
        List<RoutingRule> nonWardRules = levelRules.stream()
                .filter(r -> r.getWard() == null || r.getWard().isBlank())
                .toList();

        if (province != null) {
            Optional<Department> exactProv = nonWardRules.stream()
                    .filter(r -> province.equals(r.getProvince()))
                    .map(RoutingRule::getDepartment)
                    .findFirst();
            if (exactProv.isPresent()) {
                return exactProv;
            }
        }
        if (normProvince != null && !normProvince.isEmpty()) {
            Optional<Department> normProv = nonWardRules.stream()
                    .filter(r -> r.getProvince() != null && !r.getProvince().isBlank())
                    .filter(r -> normProvince.equalsIgnoreCase(normalizeLocationName(r.getProvince(), "PROVINCE")))
                    .map(RoutingRule::getDepartment)
                    .findFirst();
            if (normProv.isPresent()) {
                return normProv;
            }
        }
        if (!addressSegments.isEmpty()) {
            Optional<Department> addrProv = nonWardRules.stream()
                    .filter(r -> r.getProvince() != null && !r.getProvince().isBlank())
                    .filter(r -> {
                        String rp = normalizeLocationName(r.getProvince(), "PROVINCE");
                        return matchesAddressSegment(addressSegments, rp, "PROVINCE");
                    })
                    .map(RoutingRule::getDepartment)
                    .findFirst();
            if (addrProv.isPresent()) {
                return addrProv;
            }
        }

        return nonWardRules.stream()
                .filter(r -> r.getProvince() == null || r.getProvince().isBlank())
                .map(RoutingRule::getDepartment)
                .findFirst();
    }

    private List<String> extractAddressSegments(String rawAddress) {
        if (rawAddress == null || rawAddress.isBlank()) {
            return Collections.emptyList();
        }
        String[] parts = rawAddress.split(",");
        List<String> segments = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part != null ? part.trim().replaceAll("\\s+", " ") : "";
            if (!trimmed.isEmpty()) {
                segments.add(trimmed);
            }
        }
        return segments;
    }

    private boolean matchesAddressSegment(List<String> segments, String normalizedTarget, String type) {
        if (segments == null || segments.isEmpty() || normalizedTarget == null || normalizedTarget.isBlank()) {
            return false;
        }
        for (String segment : segments) {
            String normalizedSegment = normalizeLocationName(segment, type);
            if (normalizedSegment != null && normalizedTarget.equalsIgnoreCase(normalizedSegment)) {
                return true;
            }
        }
        return false;
    }

    private ManagementLevel resolveDepartmentLevel(Department department) {
        return department != null && department.getManagementLevel() != null
                ? department.getManagementLevel()
                : ManagementLevel.WARD;
    }

    private boolean isValidPoint(Point point) {
        if (point == null || point.isEmpty()) {
            return false;
        }
        double lat = point.getY();
        double lng = point.getX();
        return Double.isFinite(lat) && Double.isFinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    private String extractLocationFromAddress(String address, String type) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String[] parts = address.split(",");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
        }
        int length = parts.length;
        if (length == 0) {
            return null;
        }
        if ("PROVINCE".equalsIgnoreCase(type)) {
            String province = parts[length - 1];
            return province.isEmpty() ? null : province;
        }
        if ("WARD".equalsIgnoreCase(type)) {
            for (int i = length - 2; i >= 0; i--) {
                if (parts[i].matches("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*).*")) {
                    return parts[i];
                }
            }
            if (length >= 3) {
                return parts[length - 3].isEmpty() ? null : parts[length - 3];
            }
            if (length == 2) {
                return parts[0].isEmpty() ? null : parts[0];
            }
        }
        return null;
    }

    private String normalizeLocationName(String rawName, String type) {
        if (rawName == null) {
            return null;
        }
        String cleaned = rawName.trim().replaceAll("\\s+", " ");
        if (cleaned.isEmpty()) {
            return null;
        }
        if ("PROVINCE".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(thành\\s+phố|tp\\.|tp|tỉnh)\\s*", "").trim();
            if ("HCM".equalsIgnoreCase(cleaned) || "TPHCM".equalsIgnoreCase(cleaned)) {
                cleaned = "Hồ Chí Minh";
            }
        } else if ("WARD".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*)", "").trim();
        }
        return cleaned.replaceAll("\\s+", " ").trim();
    }
}
