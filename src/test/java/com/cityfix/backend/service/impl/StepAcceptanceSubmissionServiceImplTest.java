package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.dto.request.ReviewStepAcceptanceRequest;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import com.cityfix.backend.model.dto.response.StepAcceptanceSubmissionResponse;
import com.cityfix.backend.model.entity.*;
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
import com.cityfix.backend.service.TicketWorkflowEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StepAcceptanceSubmissionServiceImplTest {

    @Mock
    private StepAcceptanceSubmissionRepository submissionRepository;
    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private TicketStepSubStepRepository ticketStepSubStepRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    @Mock
    private CloudinaryDocumentStorageService documentStorageService;
    @Mock
    private TicketWorkflowEngine ticketWorkflowEngine;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private StepAcceptanceSubmissionServiceImpl service;

    private User staff1;
    private User staff2;
    private User manager;
    private Ticket ticket;
    private TicketStep step;
    private MockMultipartFile pdfFile;

    @BeforeEach
    void setUp() {
        Role staffRole = Role.builder().roleId(UUID.randomUUID()).roleName("STAFF").build();
        Role managerRole = Role.builder().roleId(UUID.randomUUID()).roleName("MANAGER").build();

        staff1 = User.builder().userId(UUID.randomUUID()).email("staff1@cityfix.vn").fullName("Staff 1").role(staffRole).build();
        staff2 = User.builder().userId(UUID.randomUUID()).email("staff2@cityfix.vn").fullName("Staff 2").role(staffRole).build();
        manager = User.builder().userId(UUID.randomUUID()).email("manager@cityfix.vn").fullName("Manager 1").role(managerRole).build();

        ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .description("Sự cố cột đèn")
                .status(TicketStatus.IN_PROGRESS)
                .build();

        Step stepDef = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1: Khảo sát").build();
        step = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(stepDef)
                .assignee(staff1)
                .status(AssignmentStatus.IN_PROGRESS)
                .build();

        pdfFile = new MockMultipartFile(
                "file", "step1.pdf", "application/pdf", "%PDF-1.7\nbody".getBytes(StandardCharsets.US_ASCII)
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of())
        );
        when(userRepository.findByEmailAndIsDeletedFalse(user.getEmail())).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("submitStepAcceptance_subStepsIncomplete_throwsSubStepsIncomplete")
    void submitStepAcceptance_subStepsIncomplete_throwsSubStepsIncomplete() {
        authenticateAs(staff1);
        when(ticketStepRepository.findById(step.getId())).thenReturn(Optional.of(step));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.submitStepAcceptance(step.getId(), pdfFile, "Đã hoàn thành"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);

        verify(documentStorageService, never()).uploadPdf(any(), any());
    }

    @Test
    @DisplayName("submitStepAcceptance_nonAssigneeStaff_throwsForbidden")
    void submitStepAcceptance_nonAssigneeStaff_throwsForbidden() {
        authenticateAs(staff2);
        when(ticketStepRepository.findById(step.getId())).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> service.submitStepAcceptance(step.getId(), pdfFile, null))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(documentStorageService, never()).uploadPdf(any(), any());
    }

    @Test
    @DisplayName("submitStepAcceptance_stepNotInProgress_throwsInvalidStatusTransition")
    void submitStepAcceptance_stepNotInProgress_throwsInvalidStatusTransition() {
        authenticateAs(staff1);
        step.setStatus(AssignmentStatus.ASSIGNED);
        when(ticketStepRepository.findById(step.getId())).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> service.submitStepAcceptance(step.getId(), pdfFile, "Chưa bắt đầu"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        verify(documentStorageService, never()).uploadPdf(any(), any());
    }

    @Test
    @DisplayName("submitStepAcceptance_success_uploadsThenLocksTicketRevalidatesSavesAndNotifiesManager")
    void submitStepAcceptance_success_uploadsToStepFolderSavesAndNotifiesManager() {
        authenticateAs(staff1);
        when(ticketStepRepository.findById(step.getId())).thenReturn(Optional.of(step));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step.getId())).thenReturn(false);
        when(documentStorageService.uploadPdf(pdfFile, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS))
                .thenReturn(new CloudinaryDocumentStorageService.UploadedPdfDocument(
                        "https://res.cloudinary.com/demo/raw/authenticated/v1/cityfix/acceptance-steps/s1.pdf",
                        "cityfix/acceptance-steps/s1.pdf",
                        "step1.pdf",
                        13L
                ));
        when(submissionRepository.save(any(StepAcceptanceSubmission.class))).thenAnswer(inv -> {
            StepAcceptanceSubmission s = inv.getArgument(0);
            s.setSubmissionId(UUID.randomUUID());
            return s;
        });
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        StepAcceptanceSubmissionResponse response = service.submitStepAcceptance(step.getId(), pdfFile, "Hoàn thành bước 1");

        assertThat(response.getStatus()).isEqualTo(StepAcceptanceStatus.PENDING);
        assertThat(response.getFileName()).isEqualTo("step1.pdf");
        assertThat(response.getTicketStepId()).isEqualTo(step.getId());
        assertThat(response.getDownloadUrl())
                .isEqualTo("/api/v1/ticket-steps/acceptance-submissions/" + response.getSubmissionId() + "/download");
        org.mockito.InOrder order = inOrder(documentStorageService, ticketRepository, ticketStepRepository);
        order.verify(documentStorageService).uploadPdf(pdfFile, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS);
        order.verify(ticketRepository).lockTicketRowById(ticket.getTicketId());
        order.verify(ticketStepRepository).findById(step.getId());
        verify(notificationService).notifyStepAcceptanceSubmitted(step, staff1);
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
    }

    @Test
    @DisplayName("reviewSubmission_approved_locksTicketAndSubmissionInOrderMarksStepCompleted")
    void reviewSubmission_approved_locksTicketAndSubmissionInOrderMarksStepCompleted() {
        authenticateAs(manager);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.PENDING)
                .fileName("step1.pdf")
                .build();

        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step.getId())).thenReturn(false);
        when(submissionRepository.save(any(StepAcceptanceSubmission.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.APPROVED)
                .reviewNote("Đạt yêu cầu")
                .build();

        StepAcceptanceSubmissionResponse res = service.reviewSubmission(submission.getSubmissionId(), req);

        assertThat(res.getStatus()).isEqualTo(StepAcceptanceStatus.APPROVED);
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.COMPLETED);
        org.mockito.InOrder lockOrder = inOrder(ticketRepository, submissionRepository);
        lockOrder.verify(ticketRepository).lockTicketRowById(ticket.getTicketId());
        lockOrder.verify(submissionRepository).findBySubmissionIdForUpdate(submission.getSubmissionId());
        verify(managerDepartmentAccessValidator).validateStepAccess(manager, step, true);
        verify(ticketWorkflowEngine).handleStepCompletion(step.getId());
        verify(notificationService).notifyStepAcceptanceReviewed(step, manager, true, "Đạt yêu cầu");
    }

    @Test
    @DisplayName("reviewSubmission_rejectedWithoutNote_throwsValidationError")
    void reviewSubmission_rejectedWithoutNote_throwsValidationError() {
        authenticateAs(manager);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .status(StepAcceptanceStatus.PENDING)
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.REJECTED)
                .reviewNote("   ")
                .build();

        assertThatThrownBy(() -> service.reviewSubmission(submission.getSubmissionId(), req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("reviewSubmission_alreadyReviewed_throwsStepAcceptanceNotPending")
    void reviewSubmission_alreadyReviewed_throwsStepAcceptanceNotPending() {
        authenticateAs(manager);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .status(StepAcceptanceStatus.APPROVED)
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.REJECTED)
                .reviewNote("Đổi ý")
                .build();

        assertThatThrownBy(() -> service.reviewSubmission(submission.getSubmissionId(), req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_NOT_PENDING);
    }

    @Test
    @DisplayName("reviewSubmission_approvedWhenStepNotInProgress_throwsInvalidStatusTransition")
    void reviewSubmission_approvedWhenStepNotInProgress_throwsInvalidStatusTransition() {
        authenticateAs(manager);
        step.setStatus(AssignmentStatus.CANCELLED);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.PENDING)
                .fileName("step1.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.APPROVED)
                .build();

        assertThatThrownBy(() -> service.reviewSubmission(submission.getSubmissionId(), req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        verify(submissionRepository, never()).save(any());
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
    }

    @Test
    @DisplayName("reviewSubmission_approvedWhenStepIsResolved_marksStepCompletedAndTriggersWorkflow")
    void reviewSubmission_approvedWhenStepIsResolved_marksStepCompletedAndTriggersWorkflow() {
        authenticateAs(manager);
        step.setStatus(AssignmentStatus.RESOLVED);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.PENDING)
                .fileName("step1.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step.getId())).thenReturn(false);
        when(submissionRepository.save(any(StepAcceptanceSubmission.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.APPROVED)
                .reviewNote("Duyệt sau khi bước đã RESOLVED")
                .build();

        StepAcceptanceSubmissionResponse res = service.reviewSubmission(submission.getSubmissionId(), req);

        assertThat(res.getStatus()).isEqualTo(StepAcceptanceStatus.APPROVED);
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.COMPLETED);
        verify(ticketWorkflowEngine).handleStepCompletion(step.getId());
    }

    @Test
    @DisplayName("reviewSubmission_rejectedWhenStepResolved_revertsStepToInProgressAndCallsHandleStepReopen")
    void reviewSubmission_rejectedWhenStepResolved_revertsStepToInProgressAndCallsHandleStepReopen() {
        authenticateAs(manager);
        step.setStatus(AssignmentStatus.RESOLVED);
        step.setCompletedAt(java.time.LocalDateTime.now().minusMinutes(10));
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.PENDING)
                .fileName("step1.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(submissionRepository.save(any(StepAcceptanceSubmission.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.REJECTED)
                .reviewNote("Thiếu chữ ký xác nhận hiện trường")
                .build();

        StepAcceptanceSubmissionResponse res = service.reviewSubmission(submission.getSubmissionId(), req);

        assertThat(res.getStatus()).isEqualTo(StepAcceptanceStatus.REJECTED);
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(step.getCompletedAt()).isNull();
        verify(ticketWorkflowEngine).handleStepReopen(step.getId(), manager, "Thiếu chữ ký xác nhận hiện trường");
        verify(notificationService).notifyStepAcceptanceReviewed(step, manager, false, "Thiếu chữ ký xác nhận hiện trường");
    }

    @Test
    @DisplayName("downloadSubmissionPdf_unauthorizedStaff_throwsForbidden")
    void downloadSubmissionPdf_unauthorizedStaff_throwsForbidden() {
        authenticateAs(staff2);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .fileUrl("https://res.cloudinary.com/demo/raw/upload/v1/step1.pdf")
                .fileName("step1.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(step));

        assertThatThrownBy(() -> service.downloadSubmissionPdf(submission.getSubmissionId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("downloadSubmissionPdf_authorizedAssignee_returnsPayload")
    void downloadSubmissionPdf_authorizedAssignee_returnsPayload() {
        authenticateAs(staff1);
        byte[] content = "%PDF-1.7\nok".getBytes(StandardCharsets.US_ASCII);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .cloudinaryPublicId("cityfix/acceptance-steps/step1.pdf")
                .fileName("step1.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(documentStorageService.downloadPdf("cityfix/acceptance-steps/step1.pdf")).thenReturn(content);

        PdfDownloadPayload payload = service.downloadSubmissionPdf(submission.getSubmissionId());

        assertThat(payload.fileName()).isEqualTo("step1.pdf");
        assertThat(payload.content()).isEqualTo(content);
    }

    @Test
    @DisplayName("deleteSubmission_managerSoftDeletesAndDeletesCloudinaryFile")
    void deleteSubmission_managerSoftDeletesAndDeletesCloudinaryFile() {
        authenticateAs(manager);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .status(StepAcceptanceStatus.REJECTED)
                .cloudinaryPublicId("cityfix/acceptance-steps/old.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        service.deleteSubmission(submission.getSubmissionId());

        assertThat(submission.isDeleted()).isTrue();
        assertThat(submission.getDeletedAt()).isNotNull();
        verify(submissionRepository).save(submission);
        verify(documentStorageService).deleteRawFileQuietly("cityfix/acceptance-steps/old.pdf");
    }

    @Test
    @DisplayName("deleteSubmission_ownerStaffPending_softDeletesAndDeletesCloudinaryAfterCommit")
    void deleteSubmission_ownerStaffPending_softDeletesAndDeletesCloudinaryAfterCommit() {
        authenticateAs(staff1);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.PENDING)
                .cloudinaryPublicId("cityfix/acceptance-steps/staff-pending.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.deleteSubmission(submission.getSubmissionId());

            assertThat(submission.isDeleted()).isTrue();
            assertThat(submission.getDeletedAt()).isNotNull();
            verify(submissionRepository).save(submission);
            verify(documentStorageService, never()).deleteRawFileQuietly(any());

            for (org.springframework.transaction.support.TransactionSynchronization sync
                    : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(documentStorageService).deleteRawFileQuietly("cityfix/acceptance-steps/staff-pending.pdf");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    @DisplayName("deleteSubmission_otherStaffPending_throwsForbidden")
    void deleteSubmission_otherStaffPending_throwsForbidden() {
        authenticateAs(staff2);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.PENDING)
                .cloudinaryPublicId("cityfix/acceptance-steps/staff1-pending.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        assertThatThrownBy(() -> service.deleteSubmission(submission.getSubmissionId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(submissionRepository, never()).save(any());
        verify(documentStorageService, never()).deleteRawFileQuietly(any());
    }

    @Test
    @DisplayName("deleteSubmission_ownerStaffRejectedOrApproved_blocked")
    void deleteSubmission_ownerStaffRejectedOrApproved_blocked() {
        authenticateAs(staff1);
        StepAcceptanceSubmission rejectedSubmission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.REJECTED)
                .cloudinaryPublicId("cityfix/acceptance-steps/rejected.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(rejectedSubmission.getSubmissionId()))
                .thenReturn(Optional.of(rejectedSubmission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(rejectedSubmission.getSubmissionId()))
                .thenReturn(Optional.of(rejectedSubmission));

        assertThatThrownBy(() -> service.deleteSubmission(rejectedSubmission.getSubmissionId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_NOT_PENDING);

        StepAcceptanceSubmission approvedSubmission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.APPROVED)
                .cloudinaryPublicId("cityfix/acceptance-steps/approved.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(approvedSubmission.getSubmissionId()))
                .thenReturn(Optional.of(approvedSubmission));
        when(submissionRepository.findBySubmissionIdForUpdate(approvedSubmission.getSubmissionId()))
                .thenReturn(Optional.of(approvedSubmission));

        assertThatThrownBy(() -> service.deleteSubmission(approvedSubmission.getSubmissionId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_DELETE_FORBIDDEN);

        verify(documentStorageService, never()).deleteRawFileQuietly(any());
    }

    @Test
    @DisplayName("deleteSubmission_managerOrAdminApprovedEvenWhenTicketNotCompleted_throwsDeleteForbidden")
    void deleteSubmission_managerOrAdminApprovedEvenWhenTicketNotCompleted_throwsDeleteForbidden() {
        // Ticket đang IN_PROGRESS (chưa COMPLETED) nhưng submission đã APPROVED -> vẫn phải chặn tuyệt đối
        ticket.setStatus(TicketStatus.IN_PROGRESS);
        StepAcceptanceSubmission submission = StepAcceptanceSubmission.builder()
                .submissionId(UUID.randomUUID())
                .ticketStep(step)
                .submittedBy(staff1)
                .status(StepAcceptanceStatus.APPROVED)
                .cloudinaryPublicId("cityfix/acceptance-steps/approved-locked.pdf")
                .build();
        when(submissionRepository.findBySubmissionIdAndIsDeletedFalse(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(submissionRepository.findBySubmissionIdForUpdate(submission.getSubmissionId()))
                .thenReturn(Optional.of(submission));

        // Manager bị chặn
        authenticateAs(manager);
        assertThatThrownBy(() -> service.deleteSubmission(submission.getSubmissionId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_DELETE_FORBIDDEN);

        // Admin cũng bị chặn
        Role adminRole = Role.builder().roleId(UUID.randomUUID()).roleName("ADMIN").build();
        User admin = User.builder().userId(UUID.randomUUID()).email("admin@cityfix.vn").fullName("Admin").role(adminRole).build();
        authenticateAs(admin);
        assertThatThrownBy(() -> service.deleteSubmission(submission.getSubmissionId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_DELETE_FORBIDDEN);

        verify(documentStorageService, never()).deleteRawFileQuietly(any());
    }
}

