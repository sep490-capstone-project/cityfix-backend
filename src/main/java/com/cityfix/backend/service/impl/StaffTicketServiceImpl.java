package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.EvidenceMapper;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.request.UpdateStaffTicketStatusRequest;
import com.cityfix.backend.model.dto.response.ImageUploadResponse;
import com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse;
import com.cityfix.backend.model.dto.response.StaffQueuedTicketResponse;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.EmailService;
import com.cityfix.backend.service.StaffTicketService;
import com.cityfix.backend.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import com.cityfix.backend.util.SecurityUtils;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class StaffTicketServiceImpl implements StaffTicketService {

    private final TicketRepository ticketRepository;
    private final TicketStepRepository ticketStepRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final ResolutionEvidenceRepository resolutionEvidenceRepository;
    private final UserRepository userRepository;
    private final UserDepartmentRepository userDepartmentRepository;

    private final TicketMapper ticketMapper;
    private final TicketStepMapper ticketStepMapper;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final EvidenceMapper evidenceMapper;

    private final TicketService ticketService;
    private final EmailService emailService;
    private final com.cityfix.backend.service.NotificationService notificationService;
    private final com.cityfix.backend.service.TicketWorkflowEngine ticketWorkflowEngine;
    private final com.cityfix.backend.service.StaffDeadlineViolationService staffDeadlineViolationService;
    private final com.cityfix.backend.service.StaffAvailabilitySyncService staffAvailabilitySyncService;
    private final com.cityfix.backend.service.StaffTicketQueueService staffTicketQueueService;
    private final TicketStepSubStepRepository ticketStepSubStepRepository;
    private final StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;

    private static final Map<TicketStatus, Set<TicketStatus>> ALLOWED_TRANSITIONS = Map.of(
            TicketStatus.ASSIGNED, Set.of(TicketStatus.IN_PROGRESS, TicketStatus.REJECTED),
            TicketStatus.IN_PROGRESS, Set.of(TicketStatus.RESOLVED, TicketStatus.COMPLETED, TicketStatus.CANCELLED),
            TicketStatus.RESOLVED, Set.of(TicketStatus.COMPLETED)
    );

    private void validateStatusTransition(TicketStatus currentStatus, TicketStatus targetStatus, boolean isAdmin) {
        if (currentStatus == targetStatus) return;
        if (isAdmin) return;
        
        Set<TicketStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(currentStatus, Collections.emptySet());
        if (!allowed.contains(targetStatus)) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }

    private User getCurrentUser() {
        Optional<User> principalOpt = SecurityUtils.getCurrentUserPrincipal();
        if (principalOpt.isPresent() && principalOpt.get().getUserId() != null) {
            return principalOpt.get();
        }
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmail(email)
                .or(SecurityUtils::getCurrentUserPrincipal)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private boolean isAdmin(User user) {
        return user != null && user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getRoleName());
    }

    private boolean isStaff(User user) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String roleName = user.getRole().getRoleName().trim();
        return "STAFF".equalsIgnoreCase(roleName) || "ROLE_STAFF".equalsIgnoreCase(roleName);
    }

    private Set<UUID> extractUserDepartmentIds(User user) {
        if (user == null) {
            return Collections.emptySet();
        }
        Set<UUID> deptIds = new LinkedHashSet<>();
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
        if (deptIds.isEmpty() && user.getUserDepartments() != null && org.hibernate.Hibernate.isInitialized(user.getUserDepartments())) {
            try {
                for (UserDepartment ud : user.getUserDepartments()) {
                    if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted() && ud.getDepartment().getDepartmentId() != null) {
                        deptIds.add(ud.getDepartment().getDepartmentId());
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return deptIds;
    }

    private boolean isStepAssignedToUserOrDepartment(TicketStep step, User user) {
        if (step == null || step.getAssignee() == null || user == null) {
            return false;
        }
        if (user.getUserId() != null && user.getUserId().equals(step.getAssignee().getUserId())) {
            return true;
        }
        Set<UUID> userDeptIds = extractUserDepartmentIds(user);
        Set<UUID> assigneeDeptIds = extractUserDepartmentIds(step.getAssignee());
        return !userDeptIds.isEmpty() && assigneeDeptIds.stream().anyMatch(userDeptIds::contains);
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

    private boolean isActiveStatus(AssignmentStatus status) {
        return status == AssignmentStatus.ASSIGNED 
                || status == AssignmentStatus.IN_PROGRESS;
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
    public TicketResponse updateTicketStatus(UUID ticketId, TicketStatus targetStatus, UpdateStaffTicketStatusRequest request) {
        User currentUser = getCurrentUser();
        boolean admin = isAdmin(currentUser);

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        TicketStatus prevStatus = ticket.getStatus();
        validateStatusTransition(prevStatus, targetStatus, admin);

        List<TicketStep> steps = ticket.getSteps() != null ? ticket.getSteps() : Collections.emptyList();
        UUID requestedStepId = (request != null) ? request.getStepId() : null;

        // 1. Phân biệt rõ giữa "Cập nhật trạng thái của Step" và "Cập nhật trạng thái của Ticket"
        if (requestedStepId != null) {
            TicketStep targetStep = steps.stream()
                    .filter(s -> s.getId() != null && s.getId().equals(requestedStepId))
                    .findFirst()
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

            if (!admin && !isStepAssignedToUserOrDepartment(targetStep, currentUser)) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }

            if (!admin && !(targetStatus == TicketStatus.IN_PROGRESS && targetStep.getStatus() == AssignmentStatus.ASSIGNED)) {
                validateStepNotOverdue(targetStep);
            }

            if (targetStatus == TicketStatus.RESOLVED || targetStatus == TicketStatus.COMPLETED) {
                validateStepPrerequisites(targetStep);

                if (ticketStepSubStepRepository != null
                        && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(targetStep.getId())) {
                    throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
                }

                if (Boolean.TRUE.equals(targetStep.getIsPDF())
                        && stepAcceptanceSubmissionRepository != null
                        && !stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                                targetStep.getId(),
                                List.of(
                                        com.cityfix.backend.model.enums.StepAcceptanceStatus.PENDING,
                                        com.cityfix.backend.model.enums.StepAcceptanceStatus.APPROVED
                                ))) {
                    throw new AppException(ErrorCode.STEP_ACCEPTANCE_PDF_REQUIRED);
                }

                if (Boolean.TRUE.equals(targetStep.getIsImage())
                        && resolutionEvidenceRepository != null
                        && !resolutionEvidenceRepository.existsByTicketStep_Id(targetStep.getId())) {
                    throw new AppException(ErrorCode.EVIDENCE_REQUIRED);
                }

                targetStep.setStatus(AssignmentStatus.RESOLVED);
                if (targetStep.getCompletedAt() == null) {
                    targetStep.setCompletedAt(LocalDateTime.now());
                }
                targetStep.setUpdatedAt(LocalDateTime.now());
                ticketStepRepository.save(targetStep);

                // Giao quyền quyết định trạng thái ticket cha cho ticketWorkflowEngine
                ticketWorkflowEngine.handleStepCompletion(targetStep.getId());

                // TUYỆT ĐỐI KHÔNG gọi lệnh gán đè ticket.setStatus(targetStatus) hay ticketRepository.save(ticket)
                // Reload lại ticket từ repository để lấy trạng thái mới nhất từ workflow engine
                ticket = ticketRepository.findById(ticketId)
                        .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

                String note = (request != null && request.getNote() != null) ? request.getNote() : "Hoàn tất xử lý bước: " + (targetStep.getStep() != null ? targetStep.getStep().getStepName() : targetStep.getId());
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.CLOSED, prevStatus, ticket.getStatus(), note
                );
                ticketHistoryRepository.save(history);

                return ticketMapper.toTicketResponse(ticket);
            } else if (targetStatus == TicketStatus.IN_PROGRESS) {
                validateStepPrerequisites(targetStep);

                LocalDateTime now = LocalDateTime.now();
                boolean wasAssigned = targetStep.getStatus() == AssignmentStatus.ASSIGNED;
                if (!admin && wasAssigned && staffTicketQueueService != null) {
                    UUID queueOwnerId = targetStep.getAssignee() != null && targetStep.getAssignee().getUserId() != null
                            ? targetStep.getAssignee().getUserId()
                            : currentUser.getUserId();
                    staffTicketQueueService.lockStaffQueue(queueOwnerId);
                    staffTicketQueueService.validateStepAtQueueHead(queueOwnerId, targetStep);
                }

                targetStep.setStatus(AssignmentStatus.IN_PROGRESS);
                if (wasAssigned || targetStep.getStartedAt() == null) {
                    targetStep.setStartedAt(now);
                }
                targetStep.setQueuedAt(null);
                targetStep.setUpdatedAt(now);
                if (wasAssigned && staffTicketQueueService != null) {
                    staffTicketQueueService.recalculateDeadlinesOnStepStart(ticket, List.of(targetStep), now);
                }
                ticketStepRepository.save(targetStep);

                if (staffAvailabilitySyncService != null && targetStep.getAssignee() != null) {
                    staffAvailabilitySyncService.markBusy(targetStep.getAssignee().getUserId());
                }

                if (ticket.getStatus() != TicketStatus.IN_PROGRESS) {
                    ticket.setStatus(TicketStatus.IN_PROGRESS);
                    ticket = ticketRepository.save(ticket);
                    if (notificationService != null) {
                        notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.IN_PROGRESS);
                    }
                } else if (wasAssigned && staffTicketQueueService != null) {
                    ticket = ticketRepository.save(ticket);
                }
                notificationService.notifyStepStarted(targetStep, currentUser);

                String note = (request != null && request.getNote() != null) ? request.getNote() : "Bắt đầu thực hiện bước";
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.WORK_STARTED, prevStatus, ticket.getStatus(), note
                );
                ticketHistoryRepository.save(history);

                return ticketMapper.toTicketResponse(ticket);
            } else if (targetStatus == TicketStatus.CANCELLED) {
                targetStep.setStatus(AssignmentStatus.CANCELLED);
                targetStep.setCompletedAt(LocalDateTime.now());
                targetStep.setUpdatedAt(LocalDateTime.now());
                ticketStepRepository.save(targetStep);

                if (staffAvailabilitySyncService != null && targetStep.getAssignee() != null) {
                    staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(targetStep.getAssignee().getUserId());
                }

                String note = (request != null && request.getNote() != null) ? request.getNote() : "Hủy bước";
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.CANCELLED, prevStatus, ticket.getStatus(), note
                );
                ticketHistoryRepository.save(history);

                return ticketMapper.toTicketResponse(ticket);
            }
        }

        // 2. Cập nhật trạng thái trực tiếp trên Ticket (requestedStepId == null)
        if (targetStatus == TicketStatus.COMPLETED || targetStatus == TicketStatus.RESOLVED) {
            // Không cho phép cập nhật trực tiếp Ticket sang COMPLETED / RESOLVED nếu tồn tại bất kỳ TicketStep nào chưa đạt AssignmentStatus.RESOLVED
            boolean allResolved = !steps.isEmpty() && steps.stream()
                    .filter(s -> !s.isDeleted())
                    .allMatch(s -> s.getStatus() == AssignmentStatus.RESOLVED || s.getStatus() == AssignmentStatus.COMPLETED);

            if (!allResolved) {
                boolean anyMissingAcceptancePdf = stepAcceptanceSubmissionRepository != null && steps.stream()
                        .filter(s -> s != null && !s.isDeleted() && s.getStatus() != AssignmentStatus.CANCELLED)
                        .filter(s -> Boolean.TRUE.equals(s.getIsPDF()))
                        .anyMatch(s -> s.getId() != null
                                && !stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                                        s.getId(),
                                        List.of(
                                                com.cityfix.backend.model.enums.StepAcceptanceStatus.PENDING,
                                                com.cityfix.backend.model.enums.StepAcceptanceStatus.APPROVED
                                        )));
                if (anyMissingAcceptancePdf) {
                    throw new AppException(ErrorCode.STEP_ACCEPTANCE_PDF_REQUIRED);
                }
                boolean anyMissingEvidence = resolutionEvidenceRepository != null && steps.stream()
                        .filter(s -> s != null && !s.isDeleted() && s.getStatus() != AssignmentStatus.CANCELLED)
                        .filter(s -> Boolean.TRUE.equals(s.getIsImage()))
                        .anyMatch(s -> s.getId() != null
                                && !resolutionEvidenceRepository.existsByTicketStep_Id(s.getId()));
                if (anyMissingEvidence) {
                    throw new AppException(ErrorCode.EVIDENCE_REQUIRED);
                }
                throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION);
            }

            boolean hasAccess = admin || steps.stream().anyMatch(s -> isStepAssignedToUserOrDepartment(s, currentUser));
            if (!hasAccess) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }

            if (ticketStepSubStepRepository != null) {
                List<UUID> activeStepIds = steps.stream()
                        .filter(Objects::nonNull)
                        .filter(s -> !s.isDeleted() && s.getStatus() != AssignmentStatus.CANCELLED)
                        .map(TicketStep::getId)
                        .filter(Objects::nonNull)
                        .toList();
                if (!activeStepIds.isEmpty()
                        && ticketStepSubStepRepository.existsByTicketStep_IdInAndIsCompletedFalse(activeStepIds)) {
                    throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
                }
            }

            ticket.setStatus(targetStatus);
            ticket = ticketRepository.save(ticket);

            String note = (request != null && request.getNote() != null) ? request.getNote() : "Hoàn thành xử lý sự cố";
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.CLOSED, prevStatus, targetStatus, note
            );
            ticketHistoryRepository.save(history);
            sendTicketStatusNotification(ticket, targetStatus);
            if (notificationService != null) {
                notificationService.notifySosTicketStatusChanged(ticket, prevStatus, targetStatus);
            }

            return ticketMapper.toTicketResponse(ticket);
        }

        if (targetStatus == TicketStatus.IN_PROGRESS) {
            List<TicketStep> targetSteps = steps.stream()
                    .filter(s -> isActiveStatus(s.getStatus()) && (admin || isStepAssignedToUserOrDepartment(s, currentUser)))
                    .toList();
            if (!admin && targetSteps.isEmpty()) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
            for (TicketStep step : targetSteps) {
                validateStepPrerequisites(step);
                if (!admin && step.getStatus() != AssignmentStatus.ASSIGNED) {
                    validateStepNotOverdue(step);
                }
            }

            List<TicketStep> newlyStartedAssignedSteps = targetSteps.stream()
                    .filter(s -> s.getStatus() == AssignmentStatus.ASSIGNED)
                    .toList();
            if (!admin && !newlyStartedAssignedSteps.isEmpty() && staffTicketQueueService != null) {
                Set<UUID> queueOwnerIds = newlyStartedAssignedSteps.stream()
                        .map(TicketStep::getAssignee)
                        .filter(Objects::nonNull)
                        .map(User::getUserId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                for (UUID ownerId : queueOwnerIds) {
                    staffTicketQueueService.lockStaffQueue(ownerId);
                    staffTicketQueueService.validateTicketAtQueueHead(ownerId, ticketId);
                }
            }

            LocalDateTime now = LocalDateTime.now();
            for (TicketStep step : targetSteps) {
                boolean wasAssigned = step.getStatus() == AssignmentStatus.ASSIGNED;
                step.setStatus(AssignmentStatus.IN_PROGRESS);
                if (wasAssigned || step.getStartedAt() == null) {
                    step.setStartedAt(now);
                }
                step.setQueuedAt(null);
                step.setUpdatedAt(now);
            }
            if (!newlyStartedAssignedSteps.isEmpty() && staffTicketQueueService != null) {
                staffTicketQueueService.recalculateDeadlinesOnStepStart(ticket, newlyStartedAssignedSteps, now);
            }
            for (TicketStep step : targetSteps) {
                ticketStepRepository.save(step);
                if (staffAvailabilitySyncService != null && step.getAssignee() != null) {
                    staffAvailabilitySyncService.markBusy(step.getAssignee().getUserId());
                }
                notificationService.notifyStepStarted(step, currentUser);
            }

            ticket.setStatus(TicketStatus.IN_PROGRESS);
            ticket = ticketRepository.save(ticket);

            String note = (request != null && request.getNote() != null) ? request.getNote() : "Bắt đầu xử lý sự cố";
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.WORK_STARTED, prevStatus, TicketStatus.IN_PROGRESS, note
            );
            ticketHistoryRepository.save(history);
            if (notificationService != null) {
                notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.IN_PROGRESS);
            }

            return ticketMapper.toTicketResponse(ticket);
        }

        if (targetStatus == TicketStatus.CANCELLED || targetStatus == TicketStatus.REJECTED) {
            if (!admin) {
                for (TicketStep s : steps) {
                    if (isActiveStatus(s.getStatus()) && isStepAssignedToUserOrDepartment(s, currentUser)) {
                        validateStepNotOverdue(s);
                    }
                }
            }
            ticket.setStatus(targetStatus);
            ticket = ticketRepository.save(ticket);

            for (TicketStep s : steps) {
                if (isActiveStatus(s.getStatus())) {
                    s.setStatus(AssignmentStatus.CANCELLED);
                    s.setCompletedAt(LocalDateTime.now());
                    s.setUpdatedAt(LocalDateTime.now());
                    ticketStepRepository.save(s);
                    if (staffAvailabilitySyncService != null && s.getAssignee() != null) {
                        staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(s.getAssignee().getUserId());
                    }
                }
            }

            String note = (request != null && request.getNote() != null) ? request.getNote() : "Hủy/từ chối sự cố";
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.CANCELLED, prevStatus, targetStatus, note
            );
            ticketHistoryRepository.save(history);
            sendTicketStatusNotification(ticket, targetStatus);

            return ticketMapper.toTicketResponse(ticket);
        }

        ticket.setStatus(targetStatus);
        ticket = ticketRepository.save(ticket);
        if (notificationService != null) {
            notificationService.notifySosTicketStatusChanged(ticket, prevStatus, targetStatus);
        }
        return ticketMapper.toTicketResponse(ticket);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StaffQueuedTicketResponse> getMyQueuedTickets() {
        User currentUser = getCurrentUser();
        if (!isStaff(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (staffTicketQueueService == null) {
            return Collections.emptyList();
        }
        List<com.cityfix.backend.service.StaffTicketQueueService.QueuedTicketEntry> entries =
                staffTicketQueueService.getOrderedQueueEntries(currentUser.getUserId());
        if (entries == null || entries.isEmpty()) {
            return Collections.emptyList();
        }

        List<StaffQueuedTicketResponse> responses = new ArrayList<>(entries.size());
        for (com.cityfix.backend.service.StaffTicketQueueService.QueuedTicketEntry entry : entries) {
            Ticket ticket = entry.getTicket();
            TicketResponse ticketRes = ticketMapper != null ? ticketMapper.toTicketResponse(ticket) : null;
            List<TicketStep> readySteps = entry.getReadySteps() != null ? entry.getReadySteps() : Collections.emptyList();
            if (ticketRes != null && ticketStepMapper != null) {
                List<TicketStepResponse> stepResponses = ticketStepMapper.toTicketStepResponseList(readySteps);
                if (stepResponses != null) {
                    for (TicketStepResponse sr : stepResponses) {
                        if (sr != null) {
                            sr.setQueuePosition(entry.getQueuePosition());
                        }
                    }
                }
                ticketRes.setSteps(stepResponses);
            }
            List<UUID> readyStepIds = readySteps.stream()
                    .filter(Objects::nonNull)
                    .map(TicketStep::getId)
                    .filter(Objects::nonNull)
                    .toList();

            responses.add(StaffQueuedTicketResponse.builder()
                    .queuePosition(entry.getQueuePosition())
                    .canStart(entry.isCanStart())
                    .isLifeThreatening(entry.isLifeThreatening())
                    .queuedAt(entry.getQueuedAt())
                    .readyStepIds(readyStepIds)
                    .ticket(ticketRes)
                    .build());
        }
        return responses;
    }

    @Override
    @Transactional
    public TicketResponse startQueuedTicket(UUID ticketId, UpdateStaffTicketStatusRequest request) {
        User currentUser = getCurrentUser();
        if (!isStaff(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        UUID staffId = currentUser.getUserId();

        if (staffTicketQueueService != null) {
            staffTicketQueueService.lockStaffQueue(staffId);
        }

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        if (ticket.getStatus() == TicketStatus.CANCELLED
                || ticket.getStatus() == TicketStatus.REJECTED
                || ticket.getStatus() == TicketStatus.COMPLETED) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION);
        }

        List<TicketStep> allSteps = ticket.getSteps() != null ? ticket.getSteps() : Collections.emptyList();
        if (allSteps.isEmpty() && ticketStepRepository != null) {
            List<TicketStep> fetched = ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId);
            if (fetched != null && !fetched.isEmpty()) {
                allSteps = fetched;
            }
        }

        List<TicketStep> myAssignedSteps = allSteps.stream()
                .filter(s -> s != null && !s.isDeleted())
                .filter(s -> s.getAssignee() != null && staffId != null && staffId.equals(s.getAssignee().getUserId()))
                .filter(s -> s.getStatus() == AssignmentStatus.ASSIGNED)
                .toList();

        if (myAssignedSteps.isEmpty()) {
            boolean hasAnyStepForMe = allSteps.stream()
                    .anyMatch(s -> s != null && !s.isDeleted()
                            && s.getAssignee() != null && staffId != null && staffId.equals(s.getAssignee().getUserId()));
            if (!hasAnyStepForMe) {
                throw new AppException(ErrorCode.FORBIDDEN, "Bạn không được phân công xử lý vé này.");
            }
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION, "Vé không có bước nào đang ở trạng thái ASSIGNED để bắt đầu.");
        }

        List<TicketStep> readySteps = myAssignedSteps.stream()
                .filter(s -> staffTicketQueueService != null
                        ? staffTicketQueueService.arePrerequisitesMet(s)
                        : isPrerequisitesResolved(s))
                .toList();

        if (readySteps.isEmpty()) {
            throw new AppException(ErrorCode.STEP_PREREQUISITES_NOT_MET);
        }

        // Bắt buộc chỉ được bắt đầu vé đang ở đầu hàng chờ (vị trí #1; ưu tiên SOS trước, sau đó FIFO)
        if (staffTicketQueueService != null) {
            staffTicketQueueService.validateTicketAtQueueHead(staffId, ticketId);
        }

        LocalDateTime now = LocalDateTime.now();
        for (TicketStep step : readySteps) {
            step.setStatus(AssignmentStatus.IN_PROGRESS);
            step.setStartedAt(now);
            step.setQueuedAt(null);
            step.setUpdatedAt(now);
        }

        if (staffTicketQueueService != null) {
            staffTicketQueueService.recalculateDeadlinesOnStepStart(ticket, readySteps, now);
        }

        for (TicketStep step : readySteps) {
            ticketStepRepository.save(step);
        }

        if (staffAvailabilitySyncService != null) {
            staffAvailabilitySyncService.markBusy(staffId);
        }

        TicketStatus prevStatus = ticket.getStatus();
        if (ticket.getStatus() == TicketStatus.ASSIGNED) {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
        }
        ticket = ticketRepository.save(ticket);

        String note = (request != null && request.getNote() != null && !request.getNote().isBlank())
                ? request.getNote().trim()
                : "Bắt đầu xử lý vé từ đầu hàng chờ";
        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, currentUser, ActionType.WORK_STARTED, prevStatus, ticket.getStatus(), note
        );
        if (history != null) {
            ticketHistoryRepository.save(history);
        }

        if (notificationService != null) {
            for (TicketStep step : readySteps) {
                notificationService.notifyStepStarted(step, currentUser);
            }
            if (prevStatus != ticket.getStatus()) {
                notificationService.notifySosTicketStatusChanged(ticket, prevStatus, ticket.getStatus());
            }
        }

        return ticketMapper.toTicketResponse(ticket);
    }

    private boolean isPrerequisitesResolved(TicketStep step) {
        if (step == null || step.getDependsOn() == null || step.getDependsOn().isEmpty()) {
            return true;
        }
        return step.getDependsOn().stream()
                .filter(dep -> dep != null && !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED
                        || dep.getStatus() == AssignmentStatus.COMPLETED);
    }

    private void sendTicketStatusNotification(Ticket ticket, TicketStatus targetStatus) {
        User ticketUser = ticket.getUser();
        if (ticketUser != null) {
            String title;
            String message;

            if (targetStatus == TicketStatus.COMPLETED) {
                title = "Sự cố đã hoàn thành";
                message = "Sự cố đã được xác nhận hoàn thành. Vui lòng kiểm tra và đánh giá kết quả.";
            } else if (targetStatus == TicketStatus.RESOLVED) {
                title = "Sự cố đã được giải quyết";
                message = "Sự cố đã được đơn vị xử lý hoàn tất và đang chờ quản lý xác nhận hoàn thành.";
            } else if (targetStatus == TicketStatus.IN_PROGRESS) {
                title = "Cập nhật sự cố: Đang xử lý";
                message = "Sự cố của bạn đang được cán bộ chuyên trách tiến hành xử lý.";
            } else if (targetStatus == TicketStatus.CANCELLED || targetStatus == TicketStatus.REJECTED) {
                title = "Sự cố đã bị hủy hoặc từ chối";
                message = "Sự cố của bạn đã bị hủy hoặc từ chối. Vui lòng xem chi tiết trên hệ thống.";
            } else {
                return;
            }

            notificationService.createAndSendNotification(ticket, List.of(ticketUser), title, message);

            if (ticketUser.getEmail() != null) {
                // Email sending is disabled; notification is saved to DB and sent via WebSocket
                log.debug("Ticket status email skipped (saved to DB only): {}", ticket.getTicketId());
            }
        }
    }

    @Override
    @Transactional
    public List<ResolutionEvidenceResponse> submitEvidence(UUID stepId, List<MultipartFile> files, String resolutionNote) {
        User currentUser = getCurrentUser();

        TicketStep targetStep = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        Ticket ticket = targetStep.getTicket();

        if (targetStep.getAssignee() == null || !targetStep.getAssignee().getUserId().equals(currentUser.getUserId())) {
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không được phân công xử lý bước này.");
        }

        validateStepPrerequisites(targetStep);
        validateStepNotOverdue(targetStep);

        List<ImageUploadResponse> uploadResponses = ticketService.uploadImage(files, "cityfix/evidences");

        TicketStep finalStep = targetStep;
        List<ResolutionEvidence> evidences = uploadResponses.stream()
                .map(res -> evidenceMapper.toResolutionEvidence(finalStep, currentUser, res.getSecureUrl(), resolutionNote))
                .collect(Collectors.toList());

        evidences = resolutionEvidenceRepository.saveAll(evidences);

        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, currentUser, ActionType.EVIDENCE_SUBMITTED, ticket.getStatus(), ticket.getStatus(), "Đã tải lên bằng chứng xử lý"
        );
        ticketHistoryRepository.save(history);

        return evidenceMapper.toResponseList(evidences);
    }
}
