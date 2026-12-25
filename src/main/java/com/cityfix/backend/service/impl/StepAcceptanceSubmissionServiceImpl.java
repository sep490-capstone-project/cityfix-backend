package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.dto.request.ReviewStepAcceptanceRequest;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import com.cityfix.backend.model.dto.response.StepAcceptanceSubmissionResponse;
import com.cityfix.backend.model.entity.StepAcceptanceSubmission;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketHistory;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.StepAcceptanceStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.StepAcceptanceSubmissionRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.TicketStepSubStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.CloudinaryDocumentStorageService;
import com.cityfix.backend.service.NotificationService;
import com.cityfix.backend.service.StepAcceptanceSubmissionService;
import com.cityfix.backend.service.TicketWorkflowEngine;
import com.cityfix.backend.util.SecurityUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Service
@RequiredArgsConstructor
public class StepAcceptanceSubmissionServiceImpl implements StepAcceptanceSubmissionService {

    private final StepAcceptanceSubmissionRepository submissionRepository;
    private final TicketRepository ticketRepository;
    private final TicketStepRepository ticketStepRepository;
    private final TicketStepSubStepRepository ticketStepSubStepRepository;
    private final UserRepository userRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final CloudinaryDocumentStorageService documentStorageService;
    private final TicketWorkflowEngine ticketWorkflowEngine;
    private final NotificationService notificationService;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public StepAcceptanceSubmissionResponse submitStepAcceptance(UUID stepId, MultipartFile file, String note) {
        User currentUser = getCurrentUser();
        TicketStep initialStep = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        // Pre-validate (fail-fast) trước khi upload I/O mạng lên Cloudinary
        validateStepReadyForSubmission(initialStep, currentUser);

        String normalizedNote = normalizeNote(note);

        CloudinaryDocumentStorageService.UploadedPdfDocument uploaded =
                documentStorageService.uploadPdf(file, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS);
        registerRollbackCloudinaryCleanup(uploaded.publicId());

        try {
            // Khóa bi quan dòng Ticket cha sau khi upload Cloudinary để chống TOCTOU
            if (initialStep.getTicket() != null && initialStep.getTicket().getTicketId() != null && ticketRepository != null) {
                ticketRepository.lockTicketRowById(initialStep.getTicket().getTicketId())
                        .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
            }

            // Reload & revalidate lại TicketStep mới nhất từ DB dưới khóa
            TicketStep step = ticketStepRepository.findById(stepId)
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
            if (entityManager != null && entityManager.contains(step)) {
                entityManager.refresh(step);
            }
            validateStepReadyForSubmission(step, currentUser);

            StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                    .ticketStep(step)
                    .submittedBy(currentUser)
                    .fileUrl(uploaded.fileUrl())
                    .cloudinaryPublicId(uploaded.publicId())
                    .fileName(uploaded.fileName())
                    .fileSize(uploaded.fileSize())
                    .note(normalizedNote)
                    .status(StepAcceptanceStatus.PENDING)
                    .build();

            StepAcceptanceSubmission saved = submissionRepository.save(submission);
            StepAcceptanceSubmission target = saved != null ? saved : submission;

            Ticket ticket = step.getTicket();
            if (ticket != null && ticketHistoryMapper != null && ticketHistoryRepository != null) {
                String stepName = resolveStepName(step);
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.ACCEPTANCE_STEP_SUBMITTED,
                        ticket.getStatus(), ticket.getStatus(),
                        "Nhân viên đã nộp tệp PDF nghiệm thu cho bước '" + stepName + "' (" + uploaded.fileName() + ")."
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }

            if (notificationService != null) {
                notificationService.notifyStepAcceptanceSubmitted(step, currentUser);
            }

            return toResponse(target);
        } catch (RuntimeException ex) {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                documentStorageService.deleteRawFileQuietly(uploaded.publicId());
            }
            throw ex;
        }
    }

    private void validateStepReadyForSubmission(TicketStep step, User currentUser) {
        if (step.isDeleted() || step.getStatus() == AssignmentStatus.CANCELLED) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        if (step.getStatus() != AssignmentStatus.IN_PROGRESS) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Bước xử lý phải ở trạng thái IN_PROGRESS trước khi nộp tài liệu nghiệm thu"
            );
        }

        if (step.getAssignee() == null || !Objects.equals(step.getAssignee().getUserId(), currentUser.getUserId())) {
            throw new AppException(ErrorCode.FORBIDDEN, "Chỉ nhân viên được phân công bước xử lý này mới được nộp tài liệu nghiệm thu");
        }

        if (ticketStepSubStepRepository != null
                && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step.getId())) {
            throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<StepAcceptanceSubmissionResponse> getSubmissionsByStepId(UUID stepId) {
        User currentUser = getCurrentUser();
        TicketStep step = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        validateReadAccess(currentUser, step);

        return submissionRepository.findByTicketStep_IdAndIsDeletedFalseOrderByCreatedAtDesc(stepId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PdfDownloadPayload downloadSubmissionPdf(UUID submissionId) {
        User currentUser = getCurrentUser();
        StepAcceptanceSubmission submission = submissionRepository.findBySubmissionIdAndIsDeletedFalse(submissionId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_FOUND));

        validateReadAccess(currentUser, submission.getTicketStep());

        byte[] bytes = documentStorageService.downloadPdf(submission.getCloudinaryPublicId());
        return new PdfDownloadPayload(bytes, submission.getFileName(), bytes.length);
    }

    @Override
    @Transactional
    public StepAcceptanceSubmissionResponse reviewSubmission(UUID submissionId, ReviewStepAcceptanceRequest request) {
        if (request == null || request.getStatus() == null
                || (request.getStatus() != StepAcceptanceStatus.APPROVED
                && request.getStatus() != StepAcceptanceStatus.REJECTED)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Trạng thái duyệt phải là APPROVED hoặc REJECTED");
        }

        User currentUser = getCurrentUser();
        StepAcceptanceSubmission initialSubmission = submissionRepository.findBySubmissionIdAndIsDeletedFalse(submissionId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_FOUND));

        TicketStep initialStep = initialSubmission.getTicketStep();
        if (initialStep == null || initialStep.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }
        // Khóa dòng Ticket cha trước (đồng nhất thứ tự khóa với TicketWorkflowEngineImpl để tránh deadlock)
        if (initialStep.getTicket() != null && initialStep.getTicket().getTicketId() != null && ticketRepository != null) {
            ticketRepository.lockTicketRowById(initialStep.getTicket().getTicketId())
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        }

        // Khóa bi quan dòng submission trước khi kiểm tra trạng thái PENDING
        StepAcceptanceSubmission submission = submissionRepository.findBySubmissionIdForUpdate(submissionId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_FOUND));

        if (submission.getStatus() != StepAcceptanceStatus.PENDING) {
            throw new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_PENDING);
        }

        TicketStep step = submission.getTicketStep();
        if (step == null || step.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }
        if (entityManager != null && entityManager.contains(step)) {
            entityManager.refresh(step);
        }

        managerDepartmentAccessValidator.validateStepAccess(currentUser, step, true);

        String reviewNote = normalizeNote(request.getReviewNote());
        if (request.getStatus() == StepAcceptanceStatus.REJECTED && reviewNote == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập lý do từ chối (reviewNote) khi REJECTED");
        }

        boolean approved = request.getStatus() == StepAcceptanceStatus.APPROVED;
        if (step.getStatus() != AssignmentStatus.IN_PROGRESS && step.getStatus() != AssignmentStatus.RESOLVED) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Chỉ có thể duyệt hoặc từ chối tài liệu khi bước đang ở trạng thái IN_PROGRESS hoặc RESOLVED"
            );
        }
        if (approved && ticketStepSubStepRepository != null
                && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step.getId())) {
            throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
        }

        LocalDateTime now = LocalDateTime.now();
        submission.setStatus(request.getStatus());
        submission.setReviewedBy(currentUser);
        submission.setReviewedAt(now);
        submission.setReviewNote(reviewNote);
        StepAcceptanceSubmission saved = submissionRepository.save(submission);
        StepAcceptanceSubmission target = saved != null ? saved : submission;

        if (approved) {
            step.setStatus(AssignmentStatus.COMPLETED);
            if (step.getStartedAt() == null) {
                step.setStartedAt(now);
            }
            if (step.getCompletedAt() == null) {
                step.setCompletedAt(now);
            }
            step.setUpdatedAt(now);
            ticketStepRepository.save(step);
            if (ticketWorkflowEngine != null) {
                ticketWorkflowEngine.handleStepCompletion(step.getId());
            }
        } else {
            // Nhánh REJECTED: kéo bước về IN_PROGRESS, xóa completedAt và gọi handleStepReopen để reset checklist + cascade bước sau
            step.setStatus(AssignmentStatus.IN_PROGRESS);
            step.setCompletedAt(null);
            step.setUpdatedAt(now);
            ticketStepRepository.save(step);
            if (ticketWorkflowEngine != null) {
                ticketWorkflowEngine.handleStepReopen(step.getId(), currentUser, reviewNote);
            }
        }

        Ticket ticket = step.getTicket();
        if (ticket != null && ticketHistoryMapper != null && ticketHistoryRepository != null) {
            String stepName = resolveStepName(step);
            String msg = approved
                    ? "Quản lý đã phê duyệt tài liệu nghiệm thu cho bước '" + stepName + "'."
                    : "Quản lý đã từ chối tài liệu nghiệm thu cho bước '" + stepName + "'. Lý do: " + reviewNote;
            TicketHistory history = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.ACCEPTANCE_STEP_REVIEWED,
                    ticket.getStatus(), ticket.getStatus(), msg
            );
            if (history != null) {
                ticketHistoryRepository.save(history);
            }
        }

        if (notificationService != null) {
            notificationService.notifyStepAcceptanceReviewed(step, currentUser, approved, reviewNote);
        }

        return toResponse(target);
    }

    @Override
    @Transactional
    public void deleteSubmission(UUID submissionId) {
        User currentUser = getCurrentUser();
        StepAcceptanceSubmission initialSubmission = submissionRepository.findBySubmissionIdAndIsDeletedFalse(submissionId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_FOUND));

        TicketStep initialStep = initialSubmission.getTicketStep();
        if (initialStep != null && initialStep.getTicket() != null
                && initialStep.getTicket().getTicketId() != null && ticketRepository != null) {
            ticketRepository.lockTicketRowById(initialStep.getTicket().getTicketId())
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        }

        StepAcceptanceSubmission submission = submissionRepository.findBySubmissionIdForUpdate(submissionId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_FOUND));
        if (submission.isDeleted()) {
            throw new AppException(ErrorCode.STEP_ACCEPTANCE_NOT_FOUND);
        }

        TicketStep step = submission.getTicketStep();
        if (isRole(currentUser, "STAFF")) {
            if (submission.getSubmittedBy() == null
                    || !Objects.equals(submission.getSubmittedBy().getUserId(), currentUser.getUserId())) {
                throw new AppException(ErrorCode.FORBIDDEN, "Chỉ nhân viên đã nộp tài liệu này mới có quyền xóa");
            }
            if (submission.getStatus() == StepAcceptanceStatus.APPROVED) {
                throw new AppException(ErrorCode.STEP_ACCEPTANCE_DELETE_FORBIDDEN);
            }
            if (submission.getStatus() != StepAcceptanceStatus.PENDING) {
                throw new AppException(
                        ErrorCode.STEP_ACCEPTANCE_NOT_PENDING,
                        "Nhân viên chỉ được xóa tài liệu nghiệm thu khi đang ở trạng thái PENDING"
                );
            }
        } else if (isRole(currentUser, "MANAGER")) {
            managerDepartmentAccessValidator.validateStepAccess(currentUser, step, false);
        } else if (!isRole(currentUser, "ADMIN")) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        if (submission.getStatus() == StepAcceptanceStatus.APPROVED) {
            throw new AppException(ErrorCode.STEP_ACCEPTANCE_DELETE_FORBIDDEN);
        }

        submission.setDeleted(true);
        submission.setDeletedAt(LocalDateTime.now());
        submissionRepository.save(submission);

        registerAfterCommitCloudinaryDelete(submission.getCloudinaryPublicId());
    }

    private void validateReadAccess(User currentUser, TicketStep step) {
        if (isRole(currentUser, "ADMIN")) {
            return;
        }
        if (isRole(currentUser, "MANAGER")) {
            managerDepartmentAccessValidator.validateStepAccess(currentUser, step, false);
            return;
        }
        if (isRole(currentUser, "STAFF")) {
            if (step != null && step.getAssignee() != null
                    && Objects.equals(step.getAssignee().getUserId(), currentUser.getUserId())) {
                return;
            }
            Ticket ticket = step != null ? step.getTicket() : null;
            if (ticket != null && ticket.getTicketId() != null) {
                boolean participated = ticketStepRepository.findByTicketTicketId(ticket.getTicketId()).stream()
                        .filter(Objects::nonNull)
                        .filter(s -> !s.isDeleted() && s.getAssignee() != null)
                        .anyMatch(s -> Objects.equals(s.getAssignee().getUserId(), currentUser.getUserId()));
                if (participated) {
                    return;
                }
            }
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền truy cập tài liệu nghiệm thu này");
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    private void registerRollbackCloudinaryCleanup(String publicId) {
        if (publicId == null || publicId.isBlank() || !TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        AtomicBoolean cleaned = new AtomicBoolean(false);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_COMMITTED && cleaned.compareAndSet(false, true)) {
                    documentStorageService.deleteRawFileQuietly(publicId);
                }
            }
        });
    }

    private void registerAfterCommitCloudinaryDelete(String publicId) {
        if (publicId == null || publicId.isBlank()) {
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    documentStorageService.deleteRawFileQuietly(publicId);
                }
            });
        } else {
            documentStorageService.deleteRawFileQuietly(publicId);
        }
    }

    private User getCurrentUser() {
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private boolean isRole(User user, String expectedRole) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String role = user.getRole().getRoleName().trim();
        return expectedRole.equalsIgnoreCase(role) || ("ROLE_" + expectedRole).equalsIgnoreCase(role);
    }

    private String resolveStepName(TicketStep step) {
        return (step.getStep() != null && step.getStep().getStepName() != null)
                ? step.getStep().getStepName()
                : String.valueOf(step.getId());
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

    private StepAcceptanceSubmissionResponse toResponse(StepAcceptanceSubmission s) {
        return StepAcceptanceSubmissionResponse.builder()
                .submissionId(s.getSubmissionId())
                .ticketStepId(s.getTicketStep() != null ? s.getTicketStep().getId() : null)
                .submittedById(s.getSubmittedBy() != null ? s.getSubmittedBy().getUserId() : null)
                .submittedByName(s.getSubmittedBy() != null ? s.getSubmittedBy().getFullName() : null)
                .downloadUrl(s.getSubmissionId() != null ? "/api/v1/ticket-steps/acceptance-submissions/" + s.getSubmissionId() + "/download" : null)
                .fileName(s.getFileName())
                .fileSize(s.getFileSize())
                .note(s.getNote())
                .status(s.getStatus())
                .reviewedById(s.getReviewedBy() != null ? s.getReviewedBy().getUserId() : null)
                .reviewedByName(s.getReviewedBy() != null ? s.getReviewedBy().getFullName() : null)
                .reviewedAt(s.getReviewedAt())
                .reviewNote(s.getReviewNote())
                .createdAt(s.getCreatedAt())
                .updatedAt(s.getUpdatedAt())
                .build();
    }
}

