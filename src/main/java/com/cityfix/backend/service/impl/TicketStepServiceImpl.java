package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketStepSubStepResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketHistory;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.TicketStepSubStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.ResolutionEvidenceRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.TicketStepSubStepRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.TicketService;
import com.cityfix.backend.service.TicketStepService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
    private final TicketStepSubStepRepository ticketStepSubStepRepository;
    private final UserDepartmentRepository userDepartmentRepository;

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
        validateStepNotOverdue(step);

        if (status == AssignmentStatus.RESOLVED) {
            if (ticketStepSubStepRepository != null
                    && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)) {
                throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
            }
            if (!resolutionEvidenceRepository.existsByTicketStep_Id(stepId)) {
                throw new AppException(ErrorCode.EVIDENCE_REQUIRED);
            }
        }

        step.setStatus(status);
        LocalDateTime now = LocalDateTime.now();
        step.setUpdatedAt(now);

        if (status == AssignmentStatus.IN_PROGRESS) {
            if (step.getStartedAt() == null) {
                step.setStartedAt(now);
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
        if (currentUser.getRole() == null || !"MANAGER".equalsIgnoreCase(currentUser.getRole().getRoleName())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        TicketStep step = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        managerDepartmentAccessValidator.validateStepAccess(currentUser, step, false);

        UUID assigneeId = step.getAssignee() != null ? step.getAssignee().getUserId() : null;
        AssignmentStatus deletedStatus = step.getStatus();
        ticketStepRepository.delete(step);

        if (staffAvailabilitySyncService != null && assigneeId != null) {
            staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(assigneeId);
            if (deletedStatus == AssignmentStatus.RESOLVED || deletedStatus == AssignmentStatus.COMPLETED) {
                staffAvailabilitySyncService.syncCompletedTasksCount(assigneeId);
            }
        }

        Ticket ticket = step.getTicket();
        if (ticket != null) {
            ticket.setDeadline(ticketService.calculateTicketDeadline(ticket));
            ticketRepository.save(ticket);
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
}
