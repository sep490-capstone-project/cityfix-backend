package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.dto.request.RespondAcceptanceConfirmationRequest;
import com.cityfix.backend.model.dto.response.AcceptanceReportResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.*;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.CloudinaryDocumentStorageService;
import com.cityfix.backend.service.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AcceptanceReportServiceImplTest {

    @Mock
    private AcceptanceReportRepository acceptanceReportRepository;
    @Mock
    private AcceptanceConfirmationRepository acceptanceConfirmationRepository;
    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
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
    private NotificationService notificationService;

    @InjectMocks
    private AcceptanceReportServiceImpl service;

    private User manager;
    private User staffA;
    private User staffB;
    private User outsiderStaff;
    private User citizen;
    private Ticket ticket;
    private TicketStep step1;
    private TicketStep step2;
    private TicketStep step3;
    private MockMultipartFile pdfFile;

    @BeforeEach
    void setUp() {
        Role managerRole = Role.builder().roleId(UUID.randomUUID()).roleName("MANAGER").build();
        Role staffRole = Role.builder().roleId(UUID.randomUUID()).roleName("STAFF").build();
        Role citizenRole = Role.builder().roleId(UUID.randomUUID()).roleName("CITIZEN").build();

        manager = User.builder().userId(UUID.randomUUID()).email("manager@cityfix.vn").fullName("Manager A").role(managerRole).build();
        staffA = User.builder().userId(UUID.randomUUID()).email("staffa@cityfix.vn").fullName("Staff A").role(staffRole).build();
        staffB = User.builder().userId(UUID.randomUUID()).email("staffb@cityfix.vn").fullName("Staff B").role(staffRole).build();
        outsiderStaff = User.builder().userId(UUID.randomUUID()).email("outsider@cityfix.vn").fullName("Outsider").role(staffRole).build();
        citizen = User.builder().userId(UUID.randomUUID()).email("citizen@cityfix.vn").fullName("Citizen").role(citizenRole).build();

        ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .description("Sự cố nắp cống")
                .user(citizen)
                .status(TicketStatus.RESOLVED)
                .build();

        step1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).assignee(staffA).status(AssignmentStatus.COMPLETED).build();
        step2 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).assignee(staffB).status(AssignmentStatus.COMPLETED).build();
        // Staff A làm cả bước 1 và bước 3 -> kiểm tra deduplicate
        step3 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).assignee(staffA).status(AssignmentStatus.COMPLETED).build();

        pdfFile = new MockMultipartFile(
                "file", "bien-ban-tong.pdf", "application/pdf", "%PDF-1.7\nreport".getBytes(StandardCharsets.US_ASCII)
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
    @DisplayName("createAcceptanceReport_incompleteStep_blocksBeforeCloudinaryUpload")
    void createAcceptanceReport_incompleteStep_blocksBeforeCloudinaryUpload() {
        authenticateAs(manager);
        step2.setStatus(AssignmentStatus.IN_PROGRESS);
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(step1, step2));

        assertThatThrownBy(() -> service.createAcceptanceReport(ticket.getTicketId(), pdfFile, "Note"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_STEPS_INCOMPLETE);

        verify(documentStorageService, never()).uploadPdf(any(), any());
        verify(ticketRepository, never()).lockTicketRowById(any());
    }

    @Test
    @DisplayName("createAcceptanceReport_uploadsBeforeAcquiringRowLockLocksOldVersionAndUsesMaxVersionIncludingDeleted")
    void createAcceptanceReport_uploadsBeforeAcquiringRowLockLocksOldVersionAndUsesMaxVersionIncludingDeleted() {
        authenticateAs(manager);
        AcceptanceReport oldDisputedReport = AcceptanceReport.builder()
                .reportId(UUID.randomUUID())
                .ticket(ticket)
                .version(1)
                .status(AcceptanceReportStatus.DISPUTED)
                .isLocked(false)
                .build();

        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(step1, step2, step3));
        when(documentStorageService.uploadPdf(pdfFile, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_REPORTS))
                .thenReturn(new CloudinaryDocumentStorageService.UploadedPdfDocument(
                        "https://res.cloudinary.com/demo/raw/upload/v2/cityfix/acceptance-reports/v3.pdf",
                        "cityfix/acceptance-reports/v3.pdf",
                        "bien-ban-tong.pdf",
                        15L
                ));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(acceptanceReportRepository.findByTicket_TicketIdAndIsDeletedFalseAndIsLockedFalse(ticket.getTicketId()))
                .thenReturn(List.of(oldDisputedReport));
        // Giả lập v2 đã bị soft-delete nên MAX(version) toàn bảng là 2 -> phiên bản mới phải là 3
        when(acceptanceReportRepository.findMaxVersionIncludingDeleted(ticket.getTicketId())).thenReturn(2);
        when(acceptanceReportRepository.save(any(AcceptanceReport.class))).thenAnswer(inv -> {
            AcceptanceReport r = inv.getArgument(0);
            r.setReportId(UUID.randomUUID());
            return r;
        });
        when(acceptanceConfirmationRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        AcceptanceReportResponse response = service.createAcceptanceReport(ticket.getTicketId(), pdfFile, "Cập nhật v3");

        // Xác minh thứ tự: upload Cloudinary xảy ra TRƯỚC lockTicketRowById
        InOrder order = inOrder(documentStorageService, ticketRepository);
        order.verify(documentStorageService).uploadPdf(pdfFile, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_REPORTS);
        order.verify(ticketRepository).lockTicketRowById(ticket.getTicketId());

        // Bản cũ bị khóa và chuyển SUPERSEDED
        assertThat(oldDisputedReport.isLocked()).isTrue();
        assertThat(oldDisputedReport.getStatus()).isEqualTo(AcceptanceReportStatus.SUPERSEDED);

        // Bản mới có version = 3, downloadUrl nội bộ, và deduplicate 3 steps -> chỉ có 2 distinct staff (staffA, staffB)
        assertThat(response.getVersion()).isEqualTo(3);
        assertThat(response.getStatus()).isEqualTo(AcceptanceReportStatus.PENDING);
        assertThat(response.getDownloadUrl())
                .isEqualTo("/api/v1/tickets/acceptance-reports/" + response.getReportId() + "/download");
        assertThat(response.getTotalConfirmations()).isEqualTo(2);
        assertThat(response.getConfirmations()).extracting("staffId")
                .containsExactlyInAnyOrder(staffA.getUserId(), staffB.getUserId());

        verify(notificationService).notifyAcceptanceReportCreated(eq(ticket), eq(3), eq(manager), anyCollection());
    }

    @Test
    @DisplayName("respondToConfirmation_disputed_marksReportDisputedAndNotifiesManagerImmediately")
    void respondToConfirmation_disputed_marksReportDisputedAndNotifiesManagerImmediately() {
        authenticateAs(staffA);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport report = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(1)
                .createdBy(manager)
                .status(AcceptanceReportStatus.PENDING)
                .isLocked(false)
                .build();
        AcceptanceConfirmation confA = AcceptanceConfirmation.builder()
                .confirmationId(UUID.randomUUID())
                .report(report)
                .staff(staffA)
                .status(AcceptanceConfirmationStatus.PENDING)
                .build();

        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(report));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(acceptanceConfirmationRepository.findByReport_ReportIdAndStaff_UserId(reportId, staffA.getUserId()))
                .thenReturn(Optional.of(confA));
        when(acceptanceConfirmationRepository.findByReport_ReportIdOrderByCreatedAtAsc(reportId))
                .thenReturn(List.of(confA));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        RespondAcceptanceConfirmationRequest req = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.DISPUTED)
                .disputeReason("Thiếu hạng mục nghiệm thu vật tư")
                .build();

        AcceptanceReportResponse response = service.respondToConfirmation(reportId, req);

        assertThat(response.getStatus()).isEqualTo(AcceptanceReportStatus.DISPUTED);
        assertThat(confA.getStatus()).isEqualTo(AcceptanceConfirmationStatus.DISPUTED);
        assertThat(confA.getDisputeReason()).isEqualTo("Thiếu hạng mục nghiệm thu vật tư");
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        verify(notificationService).notifyAcceptanceReportDisputed(
                ticket, 1, staffA, manager, "Thiếu hạng mục nghiệm thu vật tư"
        );
    }

    @Test
    @DisplayName("respondToConfirmation_onLockedOldVersion_throwsAcceptanceReportLocked")
    void respondToConfirmation_onLockedOldVersion_throwsAcceptanceReportLocked() {
        authenticateAs(staffA);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport lockedReport = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(1)
                .status(AcceptanceReportStatus.SUPERSEDED)
                .isLocked(true)
                .build();

        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(lockedReport));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));

        RespondAcceptanceConfirmationRequest req = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();

        assertThatThrownBy(() -> service.respondToConfirmation(reportId, req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_REPORT_LOCKED);
    }

    @Test
    @DisplayName("respondToConfirmation_onDisputedReport_throwsAcceptanceReportLocked")
    void respondToConfirmation_onDisputedReport_throwsAcceptanceReportLocked() {
        authenticateAs(staffB);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport disputedReport = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(1)
                .status(AcceptanceReportStatus.DISPUTED)
                .isLocked(false)
                .build();

        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(disputedReport));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));

        RespondAcceptanceConfirmationRequest req = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();

        assertThatThrownBy(() -> service.respondToConfirmation(reportId, req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_REPORT_LOCKED);
    }

    @Test
    @DisplayName("respondToConfirmation_whenStaffAlreadyResponded_throwsAlreadyResponded")
    void respondToConfirmation_whenStaffAlreadyResponded_throwsAlreadyResponded() {
        authenticateAs(staffA);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport report = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(1)
                .status(AcceptanceReportStatus.PENDING)
                .isLocked(false)
                .build();
        AcceptanceConfirmation alreadyConfirmed = AcceptanceConfirmation.builder()
                .confirmationId(UUID.randomUUID())
                .report(report)
                .staff(staffA)
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();

        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(report));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(acceptanceConfirmationRepository.findByReport_ReportIdAndStaff_UserId(reportId, staffA.getUserId()))
                .thenReturn(Optional.of(alreadyConfirmed));

        RespondAcceptanceConfirmationRequest req = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.DISPUTED)
                .disputeReason("Đổi ý sau khi đã xác nhận")
                .build();

        assertThatThrownBy(() -> service.respondToConfirmation(reportId, req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_CONFIRMATION_ALREADY_RESPONDED);
    }

    @Test
    @DisplayName("respondToConfirmation_lastStaffConfirmed_locksReportAndCompletesTicket")
    void respondToConfirmation_lastStaffConfirmed_locksReportAndCompletesTicket() {
        authenticateAs(staffB);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport report = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(2)
                .createdBy(manager)
                .status(AcceptanceReportStatus.PENDING)
                .isLocked(false)
                .build();
        AcceptanceConfirmation confA = AcceptanceConfirmation.builder()
                .confirmationId(UUID.randomUUID())
                .report(report)
                .staff(staffA)
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();
        AcceptanceConfirmation confB = AcceptanceConfirmation.builder()
                .confirmationId(UUID.randomUUID())
                .report(report)
                .staff(staffB)
                .status(AcceptanceConfirmationStatus.PENDING)
                .build();

        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(report));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(acceptanceConfirmationRepository.findByReport_ReportIdAndStaff_UserId(reportId, staffB.getUserId()))
                .thenReturn(Optional.of(confB));
        when(acceptanceConfirmationRepository.countByReport_ReportIdAndStatusNot(reportId, AcceptanceConfirmationStatus.CONFIRMED))
                .thenReturn(0L);
        when(acceptanceConfirmationRepository.findByReport_ReportIdOrderByCreatedAtAsc(reportId))
                .thenReturn(List.of(confA, confB));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        RespondAcceptanceConfirmationRequest req = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();

        AcceptanceReportResponse response = service.respondToConfirmation(reportId, req);

        assertThat(response.getStatus()).isEqualTo(AcceptanceReportStatus.COMPLETED);
        assertThat(response.isLocked()).isTrue();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.COMPLETED);
        verify(ticketRepository).save(ticket);
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
        verify(notificationService).notifyAcceptanceReportCompleted(eq(ticket), eq(2), eq(staffB), anyCollection());
        verify(notificationService).notifySosTicketStatusChanged(ticket, TicketStatus.RESOLVED, TicketStatus.COMPLETED);
    }

    @Test
    @DisplayName("respondToConfirmation_outsiderStaff_throwsConfirmationNotFound")
    void respondToConfirmation_outsiderStaff_throwsConfirmationNotFound() {
        authenticateAs(outsiderStaff);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport report = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(1)
                .status(AcceptanceReportStatus.PENDING)
                .isLocked(false)
                .build();

        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(report));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(acceptanceConfirmationRepository.findByReport_ReportIdAndStaff_UserId(reportId, outsiderStaff.getUserId()))
                .thenReturn(Optional.empty());

        RespondAcceptanceConfirmationRequest req = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();

        assertThatThrownBy(() -> service.respondToConfirmation(reportId, req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_CONFIRMATION_NOT_FOUND);
    }

    @Test
    @DisplayName("deleteAcceptanceReport_nonCompleted_softDeletesAndDeletesCloudinaryFile")
    void deleteAcceptanceReport_nonCompleted_softDeletesAndDeletesCloudinaryFile() {
        authenticateAs(manager);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport report = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(1)
                .status(AcceptanceReportStatus.SUPERSEDED)
                .cloudinaryPublicId("cityfix/acceptance-reports/v1.pdf")
                .build();
        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(report));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));

        service.deleteAcceptanceReport(reportId);

        assertThat(report.isDeleted()).isTrue();
        assertThat(report.isLocked()).isTrue();
        verify(ticketRepository).lockTicketRowById(ticket.getTicketId());
        verify(acceptanceReportRepository).save(report);
        verify(documentStorageService).deleteRawFileQuietly("cityfix/acceptance-reports/v1.pdf");
    }

    @Test
    @DisplayName("deleteAcceptanceReport_completedReport_throwsDeleteForbidden")
    void deleteAcceptanceReport_completedReport_throwsDeleteForbidden() {
        authenticateAs(manager);
        UUID reportId = UUID.randomUUID();
        AcceptanceReport completedReport = AcceptanceReport.builder()
                .reportId(reportId)
                .ticket(ticket)
                .version(2)
                .status(AcceptanceReportStatus.COMPLETED)
                .cloudinaryPublicId("cityfix/acceptance-reports/v2.pdf")
                .build();
        when(acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)).thenReturn(Optional.of(completedReport));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));

        assertThatThrownBy(() -> service.deleteAcceptanceReport(reportId))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_REPORT_DELETE_FORBIDDEN);

        verify(documentStorageService, never()).deleteRawFileQuietly(any());
    }
}

