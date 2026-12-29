package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.request.CreateTicketStepRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketStepSubStepResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketHistory;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.TicketStepSubStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.StepAcceptanceStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.AcceptanceReportRepository;
import com.cityfix.backend.repository.ResolutionEvidenceRepository;
import com.cityfix.backend.repository.StepAcceptanceSubmissionRepository;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.TicketStepSubStepRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.TicketService;
import com.cityfix.backend.service.TicketStepService;
import com.cityfix.backend.util.StepDagValidator;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.cityfix.backend.util.SecurityUtils;

import com.cityfix.backend.mapper.EvidenceMapper;
import com.cityfix.backend.model.dto.response.ImageUploadResponse;
import com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse;
import com.cityfix.backend.model.entity.ResolutionEvidence;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketStepServiceImpl implements TicketStepService {

    private final TicketStepRepository ticketStepRepository;
    private final TicketRepository ticketRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final UserRepository userRepository;
    private final ResolutionEvidenceRepository resolutionEvidenceRepository;
    private final TicketStepMapper ticketStepMapper;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final EvidenceMapper evidenceMapper;
    private final TicketService ticketService;
    private final com.cityfix.backend.service.TicketWorkflowEngine ticketWorkflowEngine;
    private final com.cityfix.backend.service.NotificationService notificationService;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final com.cityfix.backend.service.StaffDeadlineViolationService staffDeadlineViolationService;
    private final com.cityfix.backend.service.StaffAvailabilitySyncService staffAvailabilitySyncService;
    private final com.cityfix.backend.service.StaffTicketQueueService staffTicketQueueService;
    private final TicketStepSubStepRepository ticketStepSubStepRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final StepRepository stepRepository;
    private final AcceptanceReportRepository acceptanceReportRepository;
    private final StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private User getCurrentUser() {
        java.util.Optional<User> principalOpt = SecurityUtils.getCurrentUserPrincipal();
        if (principalOpt.isPresent() && principalOpt.get().getUserId() != null) {
            return principalOpt.get();
        }
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmail(email)
                .or(SecurityUtils::getCurrentUserPrincipal)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private void validateStepPermission(TicketStep step, User currentUser) {
        if (currentUser == null || currentUser.getRole() == null) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        String roleName = currentUser.getRole().getRoleName();
        String normalizedRole = roleName != null ? roleName.trim().toUpperCase() : "";
        if (!"STAFF".equals(normalizedRole) && !"ROLE_STAFF".equals(normalizedRole)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (step.getAssignee() == null
                || currentUser.getUserId() == null
                || !currentUser.getUserId().equals(step.getAssignee().getUserId())) {
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không được phân công xử lý bước này.");
        }
    }

    private void validateStepPrerequisites(TicketStep targetStep) {
        if (targetStep == null || targetStep.getDependsOn() == null || targetStep.getDependsOn().isEmpty()) {
            return;
        }
        boolean prerequisitesResolved = targetStep.getDependsOn().stream()
                .filter(dep -> dep != null && !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED 
                              || dep.getStatus() == AssignmentStatus.COMPLETED);
        if (!prerequisitesResolved) {
            throw new AppException(ErrorCode.STEP_PREREQUISITES_NOT_MET);
        }
    }

    private void validateStepNotOverdue(TicketStep step) {
        if (step == null || step.getDeadline() == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        if (now.isAfter(step.getDeadline())) {
            if (staffDeadlineViolationService != null) {
                staffDeadlineViolationService.recordViolationIfOverdueInNewTx(step, now);
            }
            throw new AppException(ErrorCode.STEP_DEADLINE_EXCEEDED);
        }
    }

    @Override
    @Transactional
    public TicketStepResponse createAdditionalTicketStep(UUID ticketId, CreateTicketStepRequest request) {
        User currentUser = getCurrentUser();
        if (!isRole(currentUser, "MANAGER")) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (request == null || request.getStepId() == null || request.getAssigneeId() == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "stepId và assigneeId không được để trống");
        }

        Ticket initialTicket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        managerDepartmentAccessValidator.validateTicketAccess(currentUser, initialTicket);

        // Khóa bi quan dòng Ticket cha để tuần tự hóa thay đổi DAG và trạng thái Ticket
        ticketRepository.lockTicketRowById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        if (entityManager != null && entityManager.contains(ticket)) {
            entityManager.refresh(ticket);
        }

        validateTicketMutableForAdditionalSteps(ticket, true);

        Step masterStep = stepRepository.findById(request.getStepId())
                .filter(s -> !s.isDeleted())
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        User assignee = validateAndResolveAssignableStaff(currentUser, request.getAssigneeId());

        LocalDateTime now = LocalDateTime.now();

        List<TicketStep> allActiveSteps = fetchActiveNonCancelledSteps(ticketId);
        java.util.Map<UUID, TicketStep> stepByIdMap = allActiveSteps.stream()
                .collect(java.util.stream.Collectors.toMap(TicketStep::getId, s -> s, (a, b) -> a, java.util.LinkedHashMap::new));

        java.util.Set<UUID> dependsOnIds = sanitizeUuidList(request.getDependsOnStepIds());
        if (dependsOnIds.isEmpty()) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Bước bổ sung bắt buộc phải có ít nhất 1 bước tiền đề (dependsOnStepIds)"
            );
        }
        java.util.Set<UUID> dependentIds = sanitizeUuidList(request.getDependentStepIds());

        // Validate bước tiền đề: thuộc cùng ticket, chưa RESOLVED / COMPLETED / CANCELLED (trừ trường hợp mở lại ticket đang RESOLVED)
        java.util.Set<TicketStep> prerequisiteSteps = new java.util.LinkedHashSet<>();
        for (UUID depId : dependsOnIds) {
            TicketStep prereq = stepByIdMap.get(depId);
            if (prereq == null) {
                throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY, "Bước tiền đề không thuộc cùng sự cố hoặc đã bị xóa/hủy");
            }
            if (prereq.getStatus() == AssignmentStatus.CANCELLED) {
                throw new AppException(
                        ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                        "Không thể đặt phụ thuộc vào bước tiền đề đã bị hủy (CANCELLED)"
                );
            }
            if (ticket.getStatus() != TicketStatus.RESOLVED
                    && (prereq.getStatus() == AssignmentStatus.RESOLVED || prereq.getStatus() == AssignmentStatus.COMPLETED)) {
                throw new AppException(
                        ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                        "Không thể đặt phụ thuộc vào bước tiền đề đã đạt trạng thái RESOLVED, COMPLETED hoặc CANCELLED"
                );
            }
            prerequisiteSteps.add(prereq);
        }

        // Validate bước hậu đề: thuộc cùng ticket, bắt buộc đang ASSIGNED
        List<TicketStep> dependentSteps = new ArrayList<>();
        for (UUID childId : dependentIds) {
            if (dependsOnIds.contains(childId)) {
                throw new AppException(ErrorCode.STEP_CYCLE_DETECTED, "Một bước không thể vừa là tiền đề vừa là hậu đề của bước mới");
            }
            TicketStep child = stepByIdMap.get(childId);
            if (child == null) {
                throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY, "Bước hậu đề không thuộc cùng sự cố hoặc đã bị xóa/hủy");
            }
            if (child.getStatus() != AssignmentStatus.ASSIGNED) {
                throw new AppException(
                        ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                        "Chỉ có thể chèn làm tiền đề cho bước hậu đề đang ở trạng thái ASSIGNED"
                );
            }
            dependentSteps.add(child);
        }

        // Mô phỏng toàn bộ đồ thị DAG trước khi lưu
        UUID placeholderNewId = UUID.randomUUID();
        while (stepByIdMap.containsKey(placeholderNewId)) {
            placeholderNewId = UUID.randomUUID();
        }
        java.util.Set<UUID> simulatedIds = new java.util.LinkedHashSet<>(stepByIdMap.keySet());
        simulatedIds.add(placeholderNewId);

        java.util.Map<UUID, java.util.Set<UUID>> simulatedAdj = new java.util.HashMap<>();
        simulatedAdj.put(placeholderNewId, new java.util.HashSet<>(dependsOnIds));
        for (TicketStep existing : allActiveSteps) {
            java.util.Set<UUID> deps = extractActiveDependencyIds(existing, stepByIdMap.keySet());
            if (dependentIds.contains(existing.getId())) {
                deps.add(placeholderNewId);
            }
            simulatedAdj.put(existing.getId(), deps);
        }
        StepDagValidator.validateDag(simulatedIds, simulatedAdj);

        int nextStepNumber = allActiveSteps.stream()
                .map(TicketStep::getStepNumber)
                .filter(java.util.Objects::nonNull)
                .max(Integer::compareTo)
                .orElse(0) + 1;

        LocalDateTime effectiveDeadline = null;
        if (masterStep.getDuration() != null && masterStep.getDuration() > 0) {
            LocalDateTime baseStart = prerequisiteSteps.stream()
                    .map(TicketStep::getDeadline)
                    .filter(java.util.Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(now);
            effectiveDeadline = baseStart.plusHours(masterStep.getDuration());
        }

        TicketStep newStep = TicketStep.builder()
                .ticket(ticket)
                .step(masterStep)
                .assignee(assignee)
                .createdByManager(currentUser)
                .status(AssignmentStatus.ASSIGNED)
                .stepNumber(nextStepNumber)
                .isPDF(Boolean.TRUE.equals(masterStep.getIsPDF()))
                .isImage(Boolean.TRUE.equals(masterStep.getIsImage()))
                .deadline(effectiveDeadline)
                .notes(normalizeNote(request.getNotes()))
                .dependsOn(new java.util.HashSet<>(prerequisiteSteps))
                .subSteps(new ArrayList<>())
                .build();

        TicketStep savedStep = ticketStepRepository.save(newStep);
        TicketStep persistedStep = savedStep != null ? savedStep : newStep;
        if (entityManager != null) {
            entityManager.flush();
        }

        // Gắn bước mới làm tiền đề cho các bước hậu đề (nếu có)
        for (TicketStep child : dependentSteps) {
            if (child.getDependsOn() == null) {
                child.setDependsOn(new java.util.HashSet<>());
            }
            child.getDependsOn().add(persistedStep);
            child.setUpdatedAt(now);
            ticketStepRepository.save(child);
        }

        // Tự động sao chép checklist mẫu (sub-steps V49)
        if (ticketWorkflowEngine != null) {
            ticketWorkflowEngine.cloneSubStepsForTicketSteps(List.of(persistedStep));
        }

        // Nếu Ticket đang RESOLVED (chờ nghiệm thu tổng nhưng chưa mở biên bản), chuyển về lại IN_PROGRESS
        TicketStatus prevTicketStatus = ticket.getStatus();
        boolean reopenedFromResolved = (prevTicketStatus == TicketStatus.RESOLVED);
        if (reopenedFromResolved) {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
        }
        ticket.setDeadline(ticketService.calculateTicketDeadline(ticket));
        ticketRepository.save(ticket);

        if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
            String stepName = masterStep.getStepName() != null ? masterStep.getStepName() : String.valueOf(persistedStep.getId());
            String historyMsg = reopenedFromResolved
                    ? "Quản lý thêm bước xử lý bổ sung '" + stepName + "', chuyển sự cố từ Đã giải quyết (RESOLVED) về Đang xử lý (IN_PROGRESS)."
                    : "Quản lý thêm bước xử lý bổ sung '" + stepName + "' và phân công cho " + assignee.getFullName() + ".";
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.ASSIGNED, prevTicketStatus, ticket.getStatus(), historyMsg
            );
            if (history != null) {
                ticketHistoryRepository.save(history);
            }
        }

        if (staffAvailabilitySyncService != null && assignee.getUserId() != null) {
            staffAvailabilitySyncService.markBusy(assignee.getUserId());
        }

        if (notificationService != null) {
            notificationService.notifyStepAssigned(persistedStep, currentUser);
            if (reopenedFromResolved) {
                notificationService.notifySosTicketStatusChanged(ticket, prevTicketStatus, TicketStatus.IN_PROGRESS);
            }
        }

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(persistedStep);
        if (response != null) {
            enrichStepResponsesWithSubSteps(List.of(response));
        }
        return response;
    }

    @Override
    @Transactional
    public TicketStepResponse updateAdditionalTicketStep(UUID ticketStepId, UpdateTicketStepRequest request) {
        User currentUser = getCurrentUser();
        if (!isRole(currentUser, "MANAGER")) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (request == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Dữ liệu cập nhật không được để trống");
        }
        if (sanitizeUuidList(request.getDependsOnStepIds()).isEmpty()) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Bước bổ sung bắt buộc phải có ít nhất 1 bước tiền đề (dependsOnStepIds)"
            );
        }

        TicketStep initialStep = ticketStepRepository.findById(ticketStepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        if (initialStep.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        Ticket initialTicket = initialStep.getTicket();
        if (initialTicket == null || initialTicket.getTicketId() == null) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }
        UUID ticketId = initialTicket.getTicketId();

        // Khóa Ticket cha trước, sau đó reload bản ghi mới nhất từ DB rồi mới kiểm tra quyền & trạng thái
        ticketRepository.lockTicketRowById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        if (entityManager != null && entityManager.contains(ticket)) {
            entityManager.refresh(ticket);
        }
        TicketStep targetStep = ticketStepRepository.findById(ticketStepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        if (entityManager != null && entityManager.contains(targetStep)) {
            entityManager.refresh(targetStep);
        }
        if (targetStep.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        validateAdditionalStepOwnerAndMutable(targetStep, currentUser);
        managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);
        validateTicketMutableForAdditionalSteps(ticket, false);

        LocalDateTime now = LocalDateTime.now();
        boolean shouldRecloneSubSteps = false;

        // 1. Đổi loại bước (stepId) — chỉ cho phép khi bước đang ASSIGNED
        if (request.getStepId() != null
                && (targetStep.getStep() == null || !java.util.Objects.equals(request.getStepId(), targetStep.getStep().getStepId()))) {
            if (targetStep.getStatus() != AssignmentStatus.ASSIGNED) {
                throw new AppException(
                        ErrorCode.TICKET_STEP_STATUS_LOCKED,
                        "Chỉ được phép đổi loại bước xử lý (stepId) khi bước đang ở trạng thái ASSIGNED"
                );
            }
            Step newMasterStep = stepRepository.findById(request.getStepId())
                    .filter(s -> !s.isDeleted())
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
            targetStep.setStep(newMasterStep);
            targetStep.setIsPDF(Boolean.TRUE.equals(newMasterStep.getIsPDF()));
            targetStep.setIsImage(Boolean.TRUE.equals(newMasterStep.getIsImage()));
            if (ticketStepSubStepRepository != null) {
                ticketStepSubStepRepository.deleteByTicketStep_Id(ticketStepId);
                if (targetStep.getSubSteps() != null && Hibernate.isInitialized(targetStep.getSubSteps())) {
                    targetStep.getSubSteps().clear();
                }
                if (entityManager != null) {
                    entityManager.flush();
                }
            }
            shouldRecloneSubSteps = true;
        }

        // 2. Đổi nhân sự xử lý (assigneeId)
        User oldAssignee = targetStep.getAssignee();
        User newAssignee = null;
        boolean assigneeChanged = false;
        if (request.getAssigneeId() != null
                && (oldAssignee == null || !java.util.Objects.equals(request.getAssigneeId(), oldAssignee.getUserId()))) {
            newAssignee = validateAndResolveAssignableStaff(currentUser, request.getAssigneeId());
            targetStep.setAssignee(newAssignee);
            assigneeChanged = true;
        }

        // 3. Cập nhật DAG dependencies (dependsOnStepIds & dependentStepIds)
        List<TicketStep> detachedChildrenToCheck = new ArrayList<>();
        if (request.getDependsOnStepIds() != null || request.getDependentStepIds() != null) {
            List<TicketStep> allActiveSteps = fetchActiveNonCancelledSteps(ticketId);
            java.util.Map<UUID, TicketStep> stepByIdMap = allActiveSteps.stream()
                    .collect(java.util.stream.Collectors.toMap(TicketStep::getId, s -> s, (a, b) -> a, java.util.LinkedHashMap::new));

            java.util.Set<UUID> currentDependsOnIds = extractActiveDependencyIds(targetStep, stepByIdMap.keySet());
            java.util.Set<UUID> newDependsOnIds = (request.getDependsOnStepIds() != null)
                    ? sanitizeUuidList(request.getDependsOnStepIds())
                    : currentDependsOnIds;

            if (request.getDependsOnStepIds() != null) {
                for (UUID depId : newDependsOnIds) {
                    if (ticketStepId.equals(depId)) {
                        throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY);
                    }
                    TicketStep prereq = stepByIdMap.get(depId);
                    if (prereq == null) {
                        throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY);
                    }
                    if (prereq.getStatus() == AssignmentStatus.RESOLVED
                            || prereq.getStatus() == AssignmentStatus.COMPLETED
                            || prereq.getStatus() == AssignmentStatus.CANCELLED) {
                        throw new AppException(
                                ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                                "Không thể đặt phụ thuộc vào bước tiền đề đã đạt trạng thái RESOLVED, COMPLETED hoặc CANCELLED"
                        );
                    }
                    if (targetStep.getStatus() == AssignmentStatus.IN_PROGRESS && !currentDependsOnIds.contains(depId)) {
                        throw new AppException(
                                ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                                "Không thể thêm bước tiền đề mới chưa hoàn thành khi bước hiện tại đang ở trạng thái IN_PROGRESS"
                        );
                    }
                }
            }

            java.util.Set<UUID> currentDependentIds = allActiveSteps.stream()
                    .filter(s -> !s.getId().equals(ticketStepId))
                    .filter(s -> s.getDependsOn() != null && s.getDependsOn().stream()
                            .anyMatch(d -> d != null && ticketStepId.equals(d.getId())))
                    .map(TicketStep::getId)
                    .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));

            java.util.Set<UUID> newDependentIds = (request.getDependentStepIds() != null)
                    ? sanitizeUuidList(request.getDependentStepIds())
                    : currentDependentIds;

            if (request.getDependentStepIds() != null) {
                for (UUID childId : newDependentIds) {
                    if (ticketStepId.equals(childId)) {
                        throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY);
                    }
                    TicketStep child = stepByIdMap.get(childId);
                    if (child == null) {
                        throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY);
                    }
                    if (!currentDependentIds.contains(childId) && child.getStatus() != AssignmentStatus.ASSIGNED) {
                        throw new AppException(
                                ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                                "Chỉ có thể chèn làm tiền đề cho bước hậu đề đang ở trạng thái ASSIGNED"
                        );
                    }
                }
            }

            // Mô phỏng đồ thị DAG và kiểm tra chu trình + Anchor Step
            java.util.Map<UUID, java.util.Set<UUID>> simulatedAdj = new java.util.HashMap<>();
            for (TicketStep s : allActiveSteps) {
                if (s.getId().equals(ticketStepId)) {
                    simulatedAdj.put(s.getId(), new java.util.HashSet<>(newDependsOnIds));
                } else {
                    java.util.Set<UUID> deps = extractActiveDependencyIds(s, stepByIdMap.keySet());
                    if (request.getDependentStepIds() != null) {
                        if (newDependentIds.contains(s.getId())) {
                            deps.add(ticketStepId);
                        } else {
                            deps.remove(ticketStepId);
                        }
                    }
                    simulatedAdj.put(s.getId(), deps);
                }
            }
            StepDagValidator.validateDag(stepByIdMap.keySet(), simulatedAdj);

            if (request.getDependsOnStepIds() != null) {
                java.util.Set<TicketStep> updatedPrereqs = newDependsOnIds.stream()
                        .map(stepByIdMap::get)
                        .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
                targetStep.setDependsOn(updatedPrereqs);
            }

            if (request.getDependentStepIds() != null) {
                for (UUID childId : newDependentIds) {
                    if (!currentDependentIds.contains(childId)) {
                        TicketStep child = stepByIdMap.get(childId);
                        if (child.getDependsOn() == null) {
                            child.setDependsOn(new java.util.HashSet<>());
                        }
                        child.getDependsOn().add(targetStep);
                        child.setUpdatedAt(now);
                        ticketStepRepository.save(child);
                    }
                }
                for (UUID oldChildId : currentDependentIds) {
                    if (!newDependentIds.contains(oldChildId)) {
                        TicketStep oldChild = stepByIdMap.get(oldChildId);
                        if (oldChild != null && oldChild.getDependsOn() != null) {
                            oldChild.getDependsOn().removeIf(d -> d != null && ticketStepId.equals(d.getId()));
                            oldChild.setUpdatedAt(now);
                            ticketStepRepository.save(oldChild);
                            detachedChildrenToCheck.add(oldChild);
                        }
                    }
                }
            }
        }

        // 4. Tự động tính lại deadline theo SLA (duration) trên bảng step & cập nhật notes
        LocalDateTime oldDeadline = targetStep.getDeadline();
        boolean deadlineChanged = false;
        if (targetStep.getStatus() == AssignmentStatus.ASSIGNED
                && targetStep.getStep() != null
                && targetStep.getStep().getDuration() != null
                && targetStep.getStep().getDuration() > 0) {
            LocalDateTime baseStart = (targetStep.getDependsOn() == null)
                    ? now
                    : targetStep.getDependsOn().stream()
                            .filter(d -> d != null && !d.isDeleted() && d.getStatus() != AssignmentStatus.CANCELLED)
                            .map(TicketStep::getDeadline)
                            .filter(java.util.Objects::nonNull)
                            .max(LocalDateTime::compareTo)
                            .orElse(now);
            LocalDateTime recalculatedDeadline = baseStart.plusHours(targetStep.getStep().getDuration());
            if (!java.util.Objects.equals(recalculatedDeadline, oldDeadline)) {
                targetStep.setDeadline(recalculatedDeadline);
                deadlineChanged = true;
            }
        }
        if (request.getNotes() != null) {
            targetStep.setNotes(normalizeNote(request.getNotes()));
        }

        targetStep.setUpdatedAt(now);
        TicketStep saved = ticketStepRepository.save(targetStep);
        TicketStep persistedStep = saved != null ? saved : targetStep;

        if (shouldRecloneSubSteps && ticketWorkflowEngine != null) {
            ticketWorkflowEngine.cloneSubStepsForTicketSteps(List.of(persistedStep));
        }

        // Nếu gỡ cạnh Step -> oldChild khi ticket đang IN_PROGRESS và oldChild hết tiền đề chưa xong -> tự kích hoạt oldChild
        if (ticket.getStatus() == TicketStatus.IN_PROGRESS && !detachedChildrenToCheck.isEmpty()) {
            activateUnblockedAssignedSteps(ticket, detachedChildrenToCheck, currentUser, now);
        }

        ticket.setDeadline(ticketService.calculateTicketDeadline(ticket));
        ticketRepository.save(ticket);

        if (assigneeChanged) {
            if (staffAvailabilitySyncService != null) {
                if (oldAssignee != null && oldAssignee.getUserId() != null) {
                    staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(oldAssignee.getUserId());
                }
                if (newAssignee != null && newAssignee.getUserId() != null) {
                    staffAvailabilitySyncService.markBusy(newAssignee.getUserId());
                }
            }
            if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                String stepName = resolveStepName(persistedStep);
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.ASSIGNED, ticket.getStatus(), ticket.getStatus(),
                        "Quản lý chuyển người phụ trách bước bổ sung '" + stepName + "' sang " + newAssignee.getFullName() + "."
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }
            if (notificationService != null) {
                if (oldAssignee != null) {
                    String stepName = resolveStepName(persistedStep);
                    notificationService.createAndSendNotification(
                            ticket,
                            List.of(oldAssignee),
                            "Thu hồi phân công bước xử lý bổ sung",
                            "Quản lý đã chuyển bước xử lý '" + stepName + "' sang nhân sự khác."
                    );
                }
                notificationService.notifyStepAssigned(persistedStep, currentUser);
            }
        }

        if (deadlineChanged && notificationService != null && persistedStep.getAssignee() != null) {
            boolean wasOverdue = oldDeadline != null && now.isAfter(oldDeadline);
            notificationService.notifyStepDeadlineUpdatedForStaff(
                    persistedStep, oldDeadline, persistedStep.getDeadline(), wasOverdue, currentUser
            );
        }

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(persistedStep);
        if (response != null) {
            enrichStepResponsesWithSubSteps(List.of(response));
        }
        return response;
    }

    @Override
    @Transactional
    public TicketStepResponse updateTicketStepStatus(UUID stepId, AssignmentStatus status) {
        TicketStep step = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        User currentUser = getCurrentUser();
        validateStepPermission(step, currentUser);

        if (status == null || (status != AssignmentStatus.IN_PROGRESS && status != AssignmentStatus.RESOLVED)) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Nhân viên chỉ được cập nhật trạng thái bước sang IN_PROGRESS hoặc RESOLVED."
            );
        }

        AssignmentStatus prevStatus = step.getStatus();

        if (status == AssignmentStatus.IN_PROGRESS && prevStatus != AssignmentStatus.ASSIGNED) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Chỉ có thể chuyển bước sang IN_PROGRESS từ trạng thái ASSIGNED."
            );
        }

        if (status == AssignmentStatus.RESOLVED && prevStatus != AssignmentStatus.IN_PROGRESS) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Bước xử lý phải ở trạng thái IN_PROGRESS trước khi chuyển sang RESOLVED."
            );
        }

        validateStepPrerequisites(step);

        if (status == AssignmentStatus.IN_PROGRESS) {
            if (staffTicketQueueService != null && currentUser.getUserId() != null) {
                staffTicketQueueService.lockStaffQueue(currentUser.getUserId());
                staffTicketQueueService.validateStepAtQueueHead(currentUser.getUserId(), step);
            }
        } else {
            validateStepNotOverdue(step);
        }

        if (status == AssignmentStatus.RESOLVED) {
            if (ticketStepSubStepRepository != null
                    && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)) {
                throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
            }
            if (Boolean.TRUE.equals(step.getIsPDF())
                    && stepAcceptanceSubmissionRepository != null
                    && !stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                            stepId, java.util.List.of(StepAcceptanceStatus.PENDING, StepAcceptanceStatus.APPROVED))) {
                throw new AppException(ErrorCode.STEP_ACCEPTANCE_PDF_REQUIRED);
            }
            if (Boolean.TRUE.equals(step.getIsImage())
                    && resolutionEvidenceRepository != null
                    && !resolutionEvidenceRepository.existsByTicketStep_Id(stepId)) {
                throw new AppException(ErrorCode.EVIDENCE_REQUIRED);
            }
        }

        step.setStatus(status);
        LocalDateTime now = LocalDateTime.now();
        step.setUpdatedAt(now);

        if (status == AssignmentStatus.IN_PROGRESS) {
            step.setStartedAt(now);
            step.setQueuedAt(null);
            if (staffTicketQueueService != null) {
                staffTicketQueueService.recalculateDeadlinesOnStepStart(step.getTicket(), List.of(step), now);
            }
        } else if (status == AssignmentStatus.COMPLETED
                || status == AssignmentStatus.RESOLVED
                || status == AssignmentStatus.CANCELLED) {
            if (step.getCompletedAt() == null) {
                step.setCompletedAt(now);
            }
        }

        step = ticketStepRepository.save(step);

        Ticket ticket = step.getTicket();
        if (ticket != null) {
            TicketStatus prevTicketStatus = ticket.getStatus();
            boolean ticketMovedToInProgress = false;
            if (status == AssignmentStatus.IN_PROGRESS && prevTicketStatus == TicketStatus.ASSIGNED) {
                ticket.setStatus(TicketStatus.IN_PROGRESS);
                ticketMovedToInProgress = true;
                if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                    TicketHistory history = ticketHistoryMapper.toTicketHistory(
                            ticket, currentUser, ActionType.WORK_STARTED, prevTicketStatus, TicketStatus.IN_PROGRESS,
                            "Bước xử lý bắt đầu thực hiện, chuyển trạng thái sự cố sang Đang xử lý."
                    );
                    if (history != null) {
                        ticketHistoryRepository.save(history);
                    }
                }
            }
            ticket.setDeadline(ticketService.calculateTicketDeadline(ticket));
            ticketRepository.save(ticket);
            if (ticketMovedToInProgress && notificationService != null) {
                notificationService.notifySosTicketStatusChanged(ticket, prevTicketStatus, TicketStatus.IN_PROGRESS);
            }
        }

        if (status == AssignmentStatus.IN_PROGRESS && prevStatus != AssignmentStatus.IN_PROGRESS) {
            if (staffAvailabilitySyncService != null && step.getAssignee() != null) {
                staffAvailabilitySyncService.markBusy(step.getAssignee().getUserId());
            }
            TicketStep stepWithDetails = ticketStepRepository.findByIdWithAssigneeAndDepartment(stepId)
                    .orElse(step);
            User staffToNotify = (stepWithDetails.getAssignee() != null)
                    ? stepWithDetails.getAssignee()
                    : currentUser;
            notificationService.notifyStepStarted(stepWithDetails, staffToNotify);
        } else if (status == AssignmentStatus.COMPLETED || status == AssignmentStatus.RESOLVED) {
            ticketWorkflowEngine.handleStepCompletion(step.getId());
            step = ticketStepRepository.findById(stepId).orElse(step);
        }

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(step);
        if (response != null) {
            enrichStepResponsesWithSubSteps(List.of(response));
        }
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TicketStepResponse> getTicketStepsByTicketId(UUID ticketId) {
        if (!ticketRepository.existsById(ticketId)) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }
        List<TicketStep> steps = ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId);
        if (steps == null || steps.isEmpty()) {
            steps = ticketStepRepository.findByTicketTicketId(ticketId);
        }
        List<TicketStep> sortedSteps = (steps != null ? steps : java.util.Collections.<TicketStep>emptyList())
                .stream()
                .filter(java.util.Objects::nonNull)
                .sorted(java.util.Comparator.comparing(TicketStep::getStepNumber, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                        .thenComparing(TicketStep::getCreatedAt, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                        .thenComparing(TicketStep::getId, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
        List<TicketStepResponse> responses = ticketStepMapper.toTicketStepResponseList(sortedSteps);
        enrichStepResponsesWithSubSteps(responses);
        return responses;
    }

    @Override
    @Transactional
    public void deleteTicketStep(UUID stepId) {
        User currentUser = getCurrentUser();
        if (!isRole(currentUser, "MANAGER")) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        TicketStep initialStep = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        if (initialStep.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        Ticket initialTicket = initialStep.getTicket();
        Ticket ticket = initialTicket;
        TicketStep step = initialStep;
        if (initialTicket != null && initialTicket.getTicketId() != null) {
            UUID ticketId = initialTicket.getTicketId();
            ticketRepository.lockTicketRowById(ticketId)
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
            ticket = ticketRepository.findById(ticketId)
                    .orElse(initialTicket);
            if (entityManager != null && entityManager.contains(ticket)) {
                entityManager.refresh(ticket);
            }
            step = ticketStepRepository.findById(stepId)
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
            if (entityManager != null && entityManager.contains(step)) {
                entityManager.refresh(step);
            }
            if (step.isDeleted()) {
                throw new AppException(ErrorCode.STEP_NOT_FOUND);
            }
        }

        validateAdditionalStepOwnerAndMutable(step, currentUser);
        managerDepartmentAccessValidator.validateStepAccess(currentUser, step, false);
        if (ticket != null) {
            validateTicketMutableForAdditionalSteps(ticket, false);
        }

        LocalDateTime now = LocalDateTime.now();
        List<TicketStep> bridgedChildren = new ArrayList<>();
        List<TicketStep> remainingActiveSteps = new ArrayList<>();

        if (ticket != null && ticket.getTicketId() != null) {
            List<TicketStep> allActiveSteps = fetchActiveNonCancelledSteps(ticket.getTicketId());
            java.util.Set<UUID> activeIdSet = allActiveSteps.stream()
                    .map(TicketStep::getId)
                    .collect(java.util.stream.Collectors.toSet());

            java.util.Set<TicketStep> activeParents = (step.getDependsOn() == null)
                    ? java.util.Collections.emptySet()
                    : step.getDependsOn().stream()
                            .filter(p -> p != null && p.getId() != null && activeIdSet.contains(p.getId()) && !stepId.equals(p.getId()))
                            .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));

            for (TicketStep candidate : allActiveSteps) {
                if (stepId.equals(candidate.getId())) {
                    continue;
                }
                remainingActiveSteps.add(candidate);
                boolean dependsOnDeleted = candidate.getDependsOn() != null && candidate.getDependsOn().stream()
                        .anyMatch(d -> d != null && stepId.equals(d.getId()));
                if (dependsOnDeleted) {
                    bridgedChildren.add(candidate);
                }
            }

            // Mô phỏng đồ thị sau khi nối bắc cầu A -> B để đảm bảo DAG hợp lệ
            if (!remainingActiveSteps.isEmpty()) {
                java.util.Set<UUID> remainingIds = remainingActiveSteps.stream()
                        .map(TicketStep::getId)
                        .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
                java.util.Set<UUID> parentIds = activeParents.stream()
                        .map(TicketStep::getId)
                        .collect(java.util.stream.Collectors.toSet());

                java.util.Map<UUID, java.util.Set<UUID>> simulatedAdj = new java.util.HashMap<>();
                for (TicketStep rem : remainingActiveSteps) {
                    java.util.Set<UUID> deps = extractActiveDependencyIds(rem, remainingIds);
                    boolean wasChild = bridgedChildren.stream().anyMatch(c -> c.getId().equals(rem.getId()));
                    if (wasChild) {
                        for (UUID pid : parentIds) {
                            if (!pid.equals(rem.getId())) {
                                deps.add(pid);
                            }
                        }
                    }
                    simulatedAdj.put(rem.getId(), deps);
                }
                StepDagValidator.validateDag(remainingIds, simulatedAdj);
            }

            // Nối bắc cầu A -> B và gỡ cạnh tới bước bị xóa trong bảng ticket_step_dependency
            for (TicketStep child : bridgedChildren) {
                child.getDependsOn().removeIf(d -> d != null && stepId.equals(d.getId()));
                for (TicketStep parent : activeParents) {
                    if (!parent.getId().equals(child.getId())) {
                        child.getDependsOn().add(parent);
                    }
                }
                child.setUpdatedAt(now);
                ticketStepRepository.save(child);
            }

            if (step.getDependsOn() != null && !step.getDependsOn().isEmpty()) {
                step.getDependsOn().clear();
                ticketStepRepository.save(step);
            }
            if (entityManager != null) {
                entityManager.flush();
            }
        }

        User removedAssignee = step.getAssignee();
        UUID assigneeId = removedAssignee != null ? removedAssignee.getUserId() : null;
        String deletedStepName = resolveStepName(step);

        ticketStepRepository.delete(step);

        if (staffAvailabilitySyncService != null && assigneeId != null) {
            staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(assigneeId);
        }

        if (ticket != null) {
            // Tự kích hoạt các bước hậu đề được gỡ chặn nếu Ticket đang IN_PROGRESS
            if (ticket.getStatus() == TicketStatus.IN_PROGRESS && !bridgedChildren.isEmpty()) {
                activateUnblockedAssignedSteps(ticket, bridgedChildren, currentUser, now);
            }

            // Nếu xóa bước bổ sung cuối cùng đang dở mà tất cả các bước còn lại đã RESOLVED/COMPLETED -> đưa Ticket về lại RESOLVED
            TicketStatus prevTicketStatus = ticket.getStatus();
            boolean allRemainingDone = !remainingActiveSteps.isEmpty() && remainingActiveSteps.stream()
                    .allMatch(s -> s.getStatus() == AssignmentStatus.RESOLVED || s.getStatus() == AssignmentStatus.COMPLETED);
            boolean transitionedBackToResolved = false;
            if (allRemainingDone && prevTicketStatus == TicketStatus.IN_PROGRESS) {
                ticket.setStatus(TicketStatus.RESOLVED);
                transitionedBackToResolved = true;
            }

            ticket.setDeadline(ticketService.calculateTicketDeadline(ticket));
            ticketRepository.save(ticket);

            if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                String msg = transitionedBackToResolved
                        ? "Quản lý xóa bước bổ sung '" + deletedStepName + "'. Các bước còn lại đã hoàn tất, sự cố chuyển về Đã giải quyết (RESOLVED)."
                        : "Quản lý xóa bước xử lý bổ sung '" + deletedStepName + "'.";
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.ASSIGNED, prevTicketStatus, ticket.getStatus(), msg
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }

            if (notificationService != null) {
                if (removedAssignee != null) {
                    notificationService.createAndSendNotification(
                            ticket,
                            List.of(removedAssignee),
                            "Hủy bước xử lý bổ sung",
                            "Quản lý đã xóa bước xử lý bổ sung '" + deletedStepName + "' khỏi sự cố."
                    );
                }
                if (transitionedBackToResolved) {
                    notificationService.notifySosTicketStatusChanged(ticket, prevTicketStatus, TicketStatus.RESOLVED);
                }
            }
        }
    }

    @Override
    @Transactional
    public void cascadeCancelTicketSteps(UUID ticketId) {
        List<TicketStep> steps = ticketStepRepository.findByTicketTicketId(ticketId);
        LocalDateTime now = LocalDateTime.now();
        List<TicketStep> stepsToCancel = new ArrayList<>();
        for (TicketStep step : steps) {
            if (step.getStatus() != AssignmentStatus.CANCELLED) {
                step.setStatus(AssignmentStatus.CANCELLED);
                if (step.getCompletedAt() == null) {
                    step.setCompletedAt(now);
                }
                step.setUpdatedAt(now);
                stepsToCancel.add(step);
            }
        }
        if (!stepsToCancel.isEmpty()) {
            ticketStepRepository.saveAll(stepsToCancel);
        }
    }

    @Override
    @Transactional
    public List<ResolutionEvidenceResponse> uploadEvidences(UUID stepId, List<MultipartFile> files, String resolutionNote) {
        TicketStep step = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        User currentUser = getCurrentUser();
        if (step.getAssignee() == null || !step.getAssignee().getUserId().equals(currentUser.getUserId())) {
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không được phân công xử lý bước này.");
        }

        validateStepPrerequisites(step);
        validateStepNotOverdue(step);

        List<ImageUploadResponse> uploadResponses = ticketService.uploadImage(files, "cityfix/evidences");

        List<ResolutionEvidence> evidences = uploadResponses.stream()
                .map(res -> evidenceMapper.toResolutionEvidence(step, currentUser, res.getSecureUrl(), resolutionNote))
                .toList();

        evidences = resolutionEvidenceRepository.saveAll(evidences);

        Ticket ticket = step.getTicket();
        if (ticket != null && ticketHistoryMapper != null && ticketHistoryRepository != null) {
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.EVIDENCE_SUBMITTED, ticket.getStatus(), ticket.getStatus(), "Đã tải lên bằng chứng xử lý"
            );
            if (history != null) {
                ticketHistoryRepository.save(history);
            }
        }

        return evidenceMapper.toResponseList(evidences);
    }

    @Override
    @Transactional
    public List<ResolutionEvidenceResponse> submitEvidence(UUID stepId, List<MultipartFile> files, String resolutionNote) {
        return uploadEvidences(stepId, files, resolutionNote);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TicketStepSubStepResponse> getSubStepsByTicketStepId(UUID stepId) {
        TicketStep step = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        User currentUser = getCurrentUser();
        validateSubStepViewPermission(step, currentUser);

        if (ticketStepSubStepRepository == null) {
            return java.util.Collections.emptyList();
        }
        List<TicketStepSubStep> subSteps = ticketStepSubStepRepository
                .findByTicketStepIdOrderByOrderIndexAscCreatedAtAsc(stepId);
        if (subSteps == null || subSteps.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return subSteps.stream()
                .map(this::toSubStepResponse)
                .toList();
    }

    @Override
    @Transactional
    public TicketStepSubStepResponse updateSubStepCompletion(
            UUID stepId,
            UUID subStepId,
            UpdateTicketStepSubStepRequest request
    ) {
        if (request == null || request.getIsCompleted() == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Trạng thái hoàn thành (isCompleted) không được để trống");
        }
        if (ticketStepSubStepRepository == null) {
            throw new AppException(ErrorCode.TICKET_STEP_SUB_STEP_NOT_FOUND);
        }

        TicketStepSubStep subStep = ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_STEP_SUB_STEP_NOT_FOUND));

        TicketStep parentStep = subStep.getTicketStep();
        if (parentStep == null || parentStep.isDeleted() || !stepId.equals(parentStep.getId())) {
            throw new AppException(ErrorCode.TICKET_STEP_SUB_STEP_NOT_FOUND);
        }

        User currentUser = getCurrentUser();
        validateStepPermission(parentStep, currentUser);

        if (parentStep.getStatus() != AssignmentStatus.IN_PROGRESS) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Chỉ có thể cập nhật checklist khi bước xử lý đang ở trạng thái IN_PROGRESS."
            );
        }

        validateStepPrerequisites(parentStep);
        validateStepNotOverdue(parentStep);

        LocalDateTime now = LocalDateTime.now();
        if (Boolean.TRUE.equals(request.getIsCompleted())) {
            if (!subStep.isCompleted()) {
                subStep.setCompleted(true);
                subStep.setCompletedAt(now);
                subStep.setCompletedBy(currentUser);
            }
        } else {
            subStep.setCompleted(false);
            subStep.setCompletedAt(null);
            subStep.setCompletedBy(null);
        }
        subStep.setUpdatedAt(now);

        TicketStepSubStep saved = ticketStepSubStepRepository.save(subStep);
        return toSubStepResponse(saved != null ? saved : subStep);
    }

    private void validateSubStepViewPermission(TicketStep step, User currentUser) {
        if (currentUser == null || currentUser.getRole() == null || currentUser.getRole().getRoleName() == null) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        String role = currentUser.getRole().getRoleName().trim().toUpperCase();
        if ("ADMIN".equals(role) || "ROLE_ADMIN".equals(role)) {
            return;
        }
        if ("MANAGER".equals(role) || "ROLE_MANAGER".equals(role)) {
            managerDepartmentAccessValidator.validateStepAccess(currentUser, step, false);
            return;
        }
        if ("STAFF".equals(role) || "ROLE_STAFF".equals(role)) {
            if (step.getAssignee() != null && currentUser.getUserId() != null
                    && currentUser.getUserId().equals(step.getAssignee().getUserId())) {
                return;
            }
            java.util.Set<UUID> callerDeptIds = resolveUserDepartmentIds(currentUser);
            java.util.Set<UUID> assigneeDeptIds = resolveUserDepartmentIds(step.getAssignee());
            if (!callerDeptIds.isEmpty() && assigneeDeptIds.stream().anyMatch(callerDeptIds::contains)) {
                return;
            }
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền xem checklist của bước xử lý này.");
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    private java.util.Set<UUID> resolveUserDepartmentIds(User user) {
        if (user == null) {
            return java.util.Collections.emptySet();
        }
        java.util.Set<UUID> deptIds = new java.util.LinkedHashSet<>();
        if (user.getUserId() != null && userDepartmentRepository != null) {
            List<Department> fromRepo = userDepartmentRepository.findDepartmentsByUserId(user.getUserId());
            if (fromRepo != null) {
                for (Department d : fromRepo) {
                    if (d != null && !d.isDeleted() && d.getDepartmentId() != null) {
                        deptIds.add(d.getDepartmentId());
                    }
                }
            }
        }
        if (deptIds.isEmpty() && user.getUserDepartments() != null) {
            try {
                for (UserDepartment ud : user.getUserDepartments()) {
                    if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted()
                            && ud.getDepartment().getDepartmentId() != null) {
                        deptIds.add(ud.getDepartment().getDepartmentId());
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return deptIds;
    }

    private void enrichStepResponsesWithSubSteps(List<TicketStepResponse> responses) {
        if (responses == null || responses.isEmpty() || ticketStepSubStepRepository == null) {
            return;
        }
        List<UUID> stepIds = responses.stream()
                .filter(java.util.Objects::nonNull)
                .map(TicketStepResponse::getId)
                .filter(java.util.Objects::nonNull)
                .toList();
        if (stepIds.isEmpty()) {
            return;
        }
        List<TicketStepSubStep> allSubSteps = ticketStepSubStepRepository
                .findByTicketStepIdInOrderByOrderIndexAscCreatedAtAsc(stepIds);
        if (allSubSteps == null || allSubSteps.isEmpty()) {
            return;
        }
        java.util.Map<UUID, List<TicketStepSubStepResponse>> grouped = new java.util.HashMap<>();
        for (TicketStepSubStep ss : allSubSteps) {
            if (ss != null && ss.getTicketStep() != null && ss.getTicketStep().getId() != null) {
                grouped.computeIfAbsent(ss.getTicketStep().getId(), k -> new ArrayList<>())
                        .add(toSubStepResponse(ss));
            }
        }
        for (TicketStepResponse res : responses) {
            if (res == null || res.getId() == null) {
                continue;
            }
            List<TicketStepSubStepResponse> items = grouped.getOrDefault(res.getId(), java.util.Collections.emptyList());
            res.setSubSteps(items);
            res.setTotalSubSteps(items.size());
            res.setCompletedSubSteps((int) items.stream().filter(TicketStepSubStepResponse::isCompleted).count());
        }
    }

    private TicketStepSubStepResponse toSubStepResponse(TicketStepSubStep subStep) {
        if (ticketStepMapper != null) {
            TicketStepSubStepResponse mapped = ticketStepMapper.toTicketStepSubStepResponse(subStep);
            if (mapped != null) {
                return mapped;
            }
        }
        if (subStep == null) {
            return null;
        }
        return TicketStepSubStepResponse.builder()
                .id(subStep.getId())
                .ticketStepId(subStep.getTicketStep() != null ? subStep.getTicketStep().getId() : null)
                .sourceSubStepId(subStep.getSourceSubStep() != null ? subStep.getSourceSubStep().getSubStepId() : null)
                .title(subStep.getTitle())
                .description(subStep.getDescription())
                .orderIndex(subStep.getOrderIndex())
                .isCompleted(subStep.isCompleted())
                .completedAt(subStep.getCompletedAt())
                .completedById(subStep.getCompletedBy() != null ? subStep.getCompletedBy().getUserId() : null)
                .completedByName(subStep.getCompletedBy() != null ? subStep.getCompletedBy().getFullName() : null)
                .build();
    }

    private boolean isRole(User user, String expectedRole) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String normalized = user.getRole().getRoleName().trim();
        return expectedRole.equalsIgnoreCase(normalized) || ("ROLE_" + expectedRole).equalsIgnoreCase(normalized);
    }

    private void validateAdditionalStepOwnerAndMutable(TicketStep step, User manager) {
        if (step.getCreatedByManager() == null) {
            throw new AppException(ErrorCode.TICKET_STEP_IMMUTABLE_ADMIN_FLOW);
        }
        if (manager == null || manager.getUserId() == null
                || !java.util.Objects.equals(step.getCreatedByManager().getUserId(), manager.getUserId())) {
            throw new AppException(ErrorCode.TICKET_STEP_NOT_OWNER);
        }
        if (step.getStatus() == AssignmentStatus.RESOLVED
                || step.getStatus() == AssignmentStatus.COMPLETED
                || step.getStatus() == AssignmentStatus.CANCELLED) {
            throw new AppException(ErrorCode.TICKET_STEP_STATUS_LOCKED);
        }
        if (stepAcceptanceSubmissionRepository != null
                && stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusAndIsDeletedFalse(
                        step.getId(), StepAcceptanceStatus.APPROVED)) {
            throw new AppException(ErrorCode.TICKET_STEP_STATUS_LOCKED, "Bước xử lý đã có tài liệu nghiệm thu được phê duyệt (APPROVED)");
        }
    }

    private void validateTicketMutableForAdditionalSteps(Ticket ticket, boolean allowResolvedWithoutOpenReport) {
        TicketStatus status = ticket.getStatus();
        if (status == TicketStatus.INITIATED
                || status == TicketStatus.COMPLETED
                || status == TicketStatus.REJECTED
                || status == TicketStatus.CANCELLED) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Không thể thêm, sửa hoặc xóa bước xử lý khi sự cố đang ở trạng thái " + status
            );
        }
        if (status == TicketStatus.RESOLVED) {
            if (acceptanceReportRepository != null
                    && !acceptanceReportRepository.findByTicket_TicketIdAndIsDeletedFalseAndIsLockedFalse(ticket.getTicketId()).isEmpty()) {
                throw new AppException(ErrorCode.TICKET_STEP_ACCEPTANCE_OPEN);
            }
            if (!allowResolvedWithoutOpenReport) {
                throw new AppException(
                        ErrorCode.INVALID_STATUS_TRANSITION,
                        "Không thể chỉnh sửa hoặc xóa bước xử lý khi sự cố đang ở trạng thái RESOLVED"
                );
            }
        }
    }

    private User validateAndResolveAssignableStaff(User manager, UUID assigneeId) {
        User staff = userRepository.findById(assigneeId)
                .orElseThrow(() -> new AppException(ErrorCode.STAFF_NOT_FOUND));
        if (staff.isDeleted()
                || (staff.getStatus() != null && staff.getStatus() != com.cityfix.backend.model.enums.UserStatus.ACTIVE)) {
            throw new AppException(ErrorCode.STAFF_NOT_FOUND);
        }
        if (!isRole(staff, "STAFF")) {
            throw new AppException(ErrorCode.USER_NOT_STAFF);
        }
        java.util.Set<UUID> managerDeptIds = managerDepartmentAccessValidator.requireManagedDepartmentIds(manager);
        java.util.Set<UUID> staffDeptIds = resolveUserDepartmentIds(staff);
        boolean inManagedDept = staffDeptIds.stream().anyMatch(managerDeptIds::contains);
        if (!inManagedDept) {
            throw new AppException(ErrorCode.FORBIDDEN, "Nhân viên được chọn không thuộc phòng ban bạn quản lý");
        }
        return staff;
    }

    private List<TicketStep> fetchActiveNonCancelledSteps(UUID ticketId) {
        List<TicketStep> steps = ticketStepRepository.findByTicketTicketId(ticketId);
        if (steps == null || steps.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return steps.stream()
                .filter(java.util.Objects::nonNull)
                .filter(s -> !s.isDeleted() && s.getStatus() != AssignmentStatus.CANCELLED)
                .toList();
    }

    private java.util.Set<UUID> sanitizeUuidList(List<UUID> raw) {
        if (raw == null || raw.isEmpty()) {
            return java.util.Collections.emptySet();
        }
        return raw.stream()
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    private java.util.Set<UUID> extractActiveDependencyIds(TicketStep step, java.util.Set<UUID> validActiveIds) {
        java.util.Set<UUID> deps = new java.util.HashSet<>();
        if (step != null && step.getDependsOn() != null) {
            for (TicketStep d : step.getDependsOn()) {
                if (d != null && d.getId() != null && validActiveIds.contains(d.getId())) {
                    deps.add(d.getId());
                }
            }
        }
        return deps;
    }

    private void activateUnblockedAssignedSteps(Ticket ticket, List<TicketStep> candidates, User actor, LocalDateTime now) {
        for (TicketStep candidate : candidates) {
            if (candidate == null || candidate.isDeleted() || candidate.getStatus() != AssignmentStatus.ASSIGNED) {
                continue;
            }
            boolean allPrereqsDone = (candidate.getDependsOn() == null) || candidate.getDependsOn().stream()
                    .filter(dep -> dep != null && !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                    .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED || dep.getStatus() == AssignmentStatus.COMPLETED);
            if (allPrereqsDone) {
                candidate.setStatus(AssignmentStatus.IN_PROGRESS);
                candidate.setStartedAt(now);
                if (candidate.getStep() != null && candidate.getStep().getDuration() != null && candidate.getStep().getDuration() > 0) {
                    candidate.setDeadline(now.plusHours(candidate.getStep().getDuration()));
                }
                candidate.setUpdatedAt(now);
                ticketStepRepository.save(candidate);

                if (staffAvailabilitySyncService != null && candidate.getAssignee() != null) {
                    staffAvailabilitySyncService.markBusy(candidate.getAssignee().getUserId());
                }
                if (notificationService != null) {
                    notificationService.notifyStepStarted(candidate, candidate.getAssignee() != null ? candidate.getAssignee() : actor);
                    notificationService.notifyStepUnlockedForStaff(candidate, null);
                }
            }
        }
    }

    private String resolveStepName(TicketStep step) {
        return (step != null && step.getStep() != null && step.getStep().getStepName() != null)
                ? step.getStep().getStepName()
                : String.valueOf(step != null ? step.getId() : "");
    }

    private String normalizeNote(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 2000) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Ghi chú không được vượt quá 2000 ký tự");
        }
        return trimmed;
    }
}
