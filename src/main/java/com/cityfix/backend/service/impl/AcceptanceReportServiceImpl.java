package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.dto.request.RespondAcceptanceConfirmationRequest;
import com.cityfix.backend.model.dto.response.AcceptanceConfirmationResponse;
import com.cityfix.backend.model.dto.response.AcceptanceReportResponse;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import com.cityfix.backend.model.entity.AcceptanceConfirmation;
import com.cityfix.backend.model.entity.AcceptanceReport;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketHistory;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AcceptanceConfirmationStatus;
import com.cityfix.backend.model.enums.AcceptanceReportStatus;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.AcceptanceConfirmationRepository;
import com.cityfix.backend.repository.AcceptanceReportRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.AcceptanceReportService;
import com.cityfix.backend.service.CloudinaryDocumentStorageService;
import com.cityfix.backend.service.NotificationService;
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
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AcceptanceReportServiceImpl implements AcceptanceReportService {

    private final AcceptanceReportRepository acceptanceReportRepository;
    private final AcceptanceConfirmationRepository acceptanceConfirmationRepository;
    private final TicketRepository ticketRepository;
    private final TicketStepRepository ticketStepRepository;
    private final UserRepository userRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final CloudinaryDocumentStorageService documentStorageService;
    private final NotificationService notificationService;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public AcceptanceReportResponse createAcceptanceReport(UUID ticketId, MultipartFile file, String note) {
        User currentUser = getCurrentUser();
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);
        String normalizedNote = normalizeText(note, 2000);

        // Pre-validate trạng thái Ticket & 100% TicketStep COMPLETED trước khi upload I/O mạng lên Cloudinary
        validateTicketReadyForAcceptance(ticket);
        List<TicketStep> preCheckedSteps = fetchActiveNonCancelledSteps(ticketId);
        validateAllStepsCompleted(preCheckedSteps);

        // Upload PDF lên Cloudinary TRƯỚC khi acquire FOR UPDATE row lock trên DB
        CloudinaryDocumentStorageService.UploadedPdfDocument uploaded =
                documentStorageService.uploadPdf(file, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_REPORTS);
        registerRollbackCloudinaryCleanup(uploaded.publicId());

        try {
            // Acquire row-level pessimistic lock trên Ticket cha để tuần tự hóa tạo phiên bản mới
            ticketRepository.lockTicketRowById(ticketId)
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

            Ticket lockedTicket = ticketRepository.findById(ticketId)
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
            if (entityManager != null && entityManager.contains(lockedTicket)) {
                entityManager.refresh(lockedTicket);
            }

            // Re-validate dưới khóa bi quan để chặn race condition khi có step bị reopen trong lúc upload
            validateTicketReadyForAcceptance(lockedTicket);
            List<TicketStep> activeSteps = fetchActiveNonCancelledSteps(ticketId);
            validateAllStepsCompleted(activeSteps);

            LocalDateTime now = LocalDateTime.now();

            // Tự động khóa tất cả các phiên bản cũ chưa bị khóa
            List<AcceptanceReport> unlockedReports =
                    acceptanceReportRepository.findByTicket_TicketIdAndIsDeletedFalseAndIsLockedFalse(ticketId);
            if (unlockedReports != null && !unlockedReports.isEmpty()) {
                for (AcceptanceReport oldReport : unlockedReports) {
                    oldReport.setLocked(true);
                    oldReport.setLockedAt(now);
                    if (oldReport.getStatus() == AcceptanceReportStatus.PENDING
                            || oldReport.getStatus() == AcceptanceReportStatus.DISPUTED) {
                        oldReport.setStatus(AcceptanceReportStatus.SUPERSEDED);
                    }
                }
                acceptanceReportRepository.saveAll(unlockedReports);
                if (entityManager != null) {
                    entityManager.flush();
                }
            }

            // Quét MAX(version) trên TẤT CẢ bản ghi (kể cả is_deleted = true) để không bao giờ đụng UNIQUE(ticket_id, version)
            int nextVersion = acceptanceReportRepository.findMaxVersionIncludingDeleted(ticketId) + 1;

            AcceptanceReport newReport = AcceptanceReport.builder()
                    .ticket(lockedTicket)
                    .version(nextVersion)
                    .createdBy(currentUser)
                    .fileUrl(uploaded.fileUrl())
                    .cloudinaryPublicId(uploaded.publicId())
                    .fileName(uploaded.fileName())
                    .fileSize(uploaded.fileSize())
                    .note(normalizedNote)
                    .status(AcceptanceReportStatus.PENDING)
                    .isLocked(false)
                    .build();

            AcceptanceReport savedReport = acceptanceReportRepository.save(newReport);
            AcceptanceReport targetReport = savedReport != null ? savedReport : newReport;

            // Gom nhóm distinct Staff đã thực hiện các ticket_step active (1 Staff làm nhiều step chỉ có 1 phiếu xác nhận)
            Map<UUID, User> distinctStaffMap = new LinkedHashMap<>();
            for (TicketStep step : activeSteps) {
                if (step.getAssignee() != null && step.getAssignee().getUserId() != null) {
                    distinctStaffMap.putIfAbsent(step.getAssignee().getUserId(), step.getAssignee());
                }
            }
            if (distinctStaffMap.isEmpty()) {
                throw new AppException(ErrorCode.ACCEPTANCE_STEPS_INCOMPLETE, "Không tìm thấy nhân viên thực hiện nào để gửi xác nhận nghiệm thu");
            }

            List<AcceptanceConfirmation> confirmationsToSave = new ArrayList<>(distinctStaffMap.size());
            for (User staff : distinctStaffMap.values()) {
                confirmationsToSave.add(AcceptanceConfirmation.builder()
                        .report(targetReport)
                        .staff(staff)
                        .status(AcceptanceConfirmationStatus.PENDING)
                        .build());
            }
            List<AcceptanceConfirmation> savedConfirmations = acceptanceConfirmationRepository.saveAll(confirmationsToSave);
            List<AcceptanceConfirmation> targetConfirmations =
                    (savedConfirmations != null && !savedConfirmations.isEmpty()) ? savedConfirmations : confirmationsToSave;

            if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        lockedTicket, currentUser, ActionType.ACCEPTANCE_REPORT_CREATED,
                        lockedTicket.getStatus(), lockedTicket.getStatus(),
                        "Quản lý tạo biên bản nghiệm thu tổng phiên bản v" + nextVersion + " (" + uploaded.fileName() + ")."
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }

            if (notificationService != null) {
                notificationService.notifyAcceptanceReportCreated(
                        lockedTicket, nextVersion, currentUser, distinctStaffMap.values()
                );
            }

            return toReportResponse(targetReport, targetConfirmations);
        } catch (RuntimeException ex) {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                documentStorageService.deleteRawFileQuietly(uploaded.publicId());
            }
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AcceptanceReportResponse> getAcceptanceReportsByTicketId(UUID ticketId) {
        User currentUser = getCurrentUser();
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        validateTicketReadAccess(currentUser, ticket);

        List<AcceptanceReport> reports =
                acceptanceReportRepository.findByTicket_TicketIdAndIsDeletedFalseOrderByVersionDesc(ticketId);
        if (reports.isEmpty()) {
            return Collections.emptyList();
        }

        List<UUID> reportIds = reports.stream()
                .map(AcceptanceReport::getReportId)
                .filter(Objects::nonNull)
                .toList();

        Map<UUID, List<AcceptanceConfirmation>> confirmationsByReportId =
                acceptanceConfirmationRepository.findByReport_ReportIdInOrderByCreatedAtAsc(reportIds)
                        .stream()
                        .collect(Collectors.groupingBy(c -> c.getReport().getReportId()));

        return reports.stream()
                .map(r -> toReportResponse(r, confirmationsByReportId.getOrDefault(r.getReportId(), Collections.emptyList())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PdfDownloadPayload downloadReportPdf(UUID reportId) {
        User currentUser = getCurrentUser();
        AcceptanceReport report = acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCEPTANCE_REPORT_NOT_FOUND));

        validateTicketReadAccess(currentUser, report.getTicket());

        byte[] bytes = documentStorageService.downloadPdf(report.getCloudinaryPublicId());
        return new PdfDownloadPayload(bytes, report.getFileName(), bytes.length);
    }

    @Override
    @Transactional
    public void deleteAcceptanceReport(UUID reportId) {
        User currentUser = getCurrentUser();
        AcceptanceReport initialReport = acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCEPTANCE_REPORT_NOT_FOUND));

        Ticket initialTicket = initialReport.getTicket();
        if (initialTicket != null && initialTicket.getTicketId() != null) {
            ticketRepository.lockTicketRowById(initialTicket.getTicketId())
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        }

        AcceptanceReport report = acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCEPTANCE_REPORT_NOT_FOUND));
        if (entityManager != null && entityManager.contains(report)) {
            entityManager.refresh(report);
        }

        if (!isRole(currentUser, "ADMIN")) {
            managerDepartmentAccessValidator.validateTicketAccess(currentUser, report.getTicket());
        }

        if (report.getStatus() == AcceptanceReportStatus.COMPLETED) {
            throw new AppException(ErrorCode.ACCEPTANCE_REPORT_DELETE_FORBIDDEN);
        }

        LocalDateTime now = LocalDateTime.now();
        report.setDeleted(true);
        report.setDeletedAt(now);
        report.setLocked(true);
        if (report.getLockedAt() == null) {
            report.setLockedAt(now);
        }
        acceptanceReportRepository.save(report);

        registerAfterCommitCloudinaryDelete(report.getCloudinaryPublicId());
    }

    @Override
    @Transactional
    public AcceptanceReportResponse respondToConfirmation(UUID reportId, RespondAcceptanceConfirmationRequest request) {
        if (request == null || request.getStatus() == null
                || (request.getStatus() != AcceptanceConfirmationStatus.CONFIRMED
                && request.getStatus() != AcceptanceConfirmationStatus.DISPUTED)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Trạng thái xác nhận phải là CONFIRMED hoặc DISPUTED");
        }

        String disputeReason = normalizeText(request.getDisputeReason(), 2000);
        if (request.getStatus() == AcceptanceConfirmationStatus.DISPUTED && disputeReason == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập lý do tranh chấp (disputeReason) khi chọn DISPUTED");
        }

        User currentUser = getCurrentUser();
        AcceptanceReport initialReport = acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCEPTANCE_REPORT_NOT_FOUND));

        Ticket initialTicket = initialReport.getTicket();
        if (initialTicket == null || initialTicket.getTicketId() == null) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }
        UUID ticketId = initialTicket.getTicketId();

        // Khóa bi quan trên Ticket cha để chống race condition khi các Staff cuối cùng cùng xác nhận đồng thời
        ticketRepository.lockTicketRowById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        AcceptanceReport report = acceptanceReportRepository.findByReportIdAndIsDeletedFalse(reportId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCEPTANCE_REPORT_NOT_FOUND));
        if (entityManager != null && entityManager.contains(report)) {
            entityManager.refresh(report);
        }

        if (report.isLocked()
                || report.getStatus() == AcceptanceReportStatus.COMPLETED
                || report.getStatus() == AcceptanceReportStatus.SUPERSEDED
                || report.getStatus() == AcceptanceReportStatus.DISPUTED) {
            throw new AppException(ErrorCode.ACCEPTANCE_REPORT_LOCKED);
        }

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));
        if (entityManager != null && entityManager.contains(ticket)) {
            entityManager.refresh(ticket);
        }

        AcceptanceConfirmation confirmation = acceptanceConfirmationRepository
                .findByReport_ReportIdAndStaff_UserId(reportId, currentUser.getUserId())
                .orElseThrow(() -> new AppException(ErrorCode.ACCEPTANCE_CONFIRMATION_NOT_FOUND));

        if (confirmation.getStatus() != AcceptanceConfirmationStatus.PENDING) {
            throw new AppException(ErrorCode.ACCEPTANCE_CONFIRMATION_ALREADY_RESPONDED);
        }

        LocalDateTime now = LocalDateTime.now();
        confirmation.setStatus(request.getStatus());
        confirmation.setRespondedAt(now);
        confirmation.setDisputeReason(request.getStatus() == AcceptanceConfirmationStatus.DISPUTED ? disputeReason : null);
        acceptanceConfirmationRepository.save(confirmation);
        if (entityManager != null) {
            entityManager.flush();
        }

        if (request.getStatus() == AcceptanceConfirmationStatus.DISPUTED) {
            report.setStatus(AcceptanceReportStatus.DISPUTED);
            acceptanceReportRepository.save(report);

            if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        ticket, currentUser, ActionType.ACCEPTANCE_DISPUTED,
                        ticket.getStatus(), ticket.getStatus(),
                        "Nhân viên tranh chấp biên bản nghiệm thu tổng v" + report.getVersion() + ". Lý do: " + disputeReason
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }

            if (notificationService != null && report.getCreatedBy() != null) {
                notificationService.notifyAcceptanceReportDisputed(
                        ticket, report.getVersion(), currentUser, report.getCreatedBy(), disputeReason
                );
            }
        } else {
            long unconfirmedCount = acceptanceConfirmationRepository
                    .countByReport_ReportIdAndStatusNot(reportId, AcceptanceConfirmationStatus.CONFIRMED);

            if (unconfirmedCount == 0) {
                // 100% Staff đã CONFIRMED -> khóa biên bản và chốt Ticket COMPLETED
                report.setStatus(AcceptanceReportStatus.COMPLETED);
                report.setLocked(true);
                report.setLockedAt(now);
                report.setCompletedAt(now);
                acceptanceReportRepository.save(report);

                TicketStatus prevTicketStatus = ticket.getStatus();
                ticket.setStatus(TicketStatus.COMPLETED);
                ticketRepository.save(ticket);

                if (ticketHistoryMapper != null && ticketHistoryRepository != null) {
                    TicketHistory history = ticketHistoryMapper.toTicketHistory(
                            ticket, currentUser, ActionType.ACCEPTANCE_CONFIRMED,
                            prevTicketStatus, TicketStatus.COMPLETED,
                            "100% nhân sự đã xác nhận đồng thuận biên bản nghiệm thu tổng v" + report.getVersion()
                                    + ". Sự cố chính thức chuyển sang Hoàn thành (COMPLETED)."
                    );
                    if (history != null) {
                        ticketHistoryRepository.save(history);
                    }
                }

                List<AcceptanceConfirmation> allConfs =
                        acceptanceConfirmationRepository.findByReport_ReportIdOrderByCreatedAtAsc(reportId);
                if (notificationService != null) {
                    Map<UUID, User> participants = new LinkedHashMap<>();
                    if (report.getCreatedBy() != null && report.getCreatedBy().getUserId() != null) {
                        participants.put(report.getCreatedBy().getUserId(), report.getCreatedBy());
                    }
                    for (AcceptanceConfirmation c : allConfs) {
                        if (c.getStaff() != null && c.getStaff().getUserId() != null) {
                            participants.putIfAbsent(c.getStaff().getUserId(), c.getStaff());
                        }
                    }
                    if (ticket.getUser() != null && ticket.getUser().getUserId() != null) {
                        participants.putIfAbsent(ticket.getUser().getUserId(), ticket.getUser());
                    }
                    notificationService.notifyAcceptanceReportCompleted(
                            ticket, report.getVersion(), currentUser, participants.values()
                    );
                    notificationService.notifySosTicketStatusChanged(ticket, prevTicketStatus, TicketStatus.COMPLETED);
                }

                return toReportResponse(report, allConfs);
            }
        }

        List<AcceptanceConfirmation> confirmations =
                acceptanceConfirmationRepository.findByReport_ReportIdOrderByCreatedAtAsc(reportId);
        return toReportResponse(report, confirmations);
    }

    private void validateTicketReadyForAcceptance(Ticket ticket) {
        if (ticket.getStatus() == TicketStatus.COMPLETED) {
            throw new AppException(ErrorCode.ACCEPTANCE_TICKET_ALREADY_COMPLETED);
        }
        if (ticket.getStatus() == TicketStatus.CANCELLED || ticket.getStatus() == TicketStatus.REJECTED) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION, "Không thể lập biên bản nghiệm thu cho sự cố đã bị hủy hoặc từ chối");
        }
    }

    private List<TicketStep> fetchActiveNonCancelledSteps(UUID ticketId) {
        List<TicketStep> steps = ticketStepRepository.findByTicketTicketId(ticketId);
        if (steps == null || steps.isEmpty()) {
            return Collections.emptyList();
        }
        return steps.stream()
                .filter(Objects::nonNull)
                .filter(s -> !s.isDeleted() && s.getStatus() != AssignmentStatus.CANCELLED)
                .toList();
    }

    private void validateAllStepsCompleted(List<TicketStep> activeSteps) {
        if (activeSteps == null || activeSteps.isEmpty()) {
            throw new AppException(ErrorCode.ACCEPTANCE_STEPS_INCOMPLETE);
        }
        boolean allCompleted = activeSteps.stream()
                .allMatch(s -> s.getStatus() == AssignmentStatus.COMPLETED);
        if (!allCompleted) {
            throw new AppException(ErrorCode.ACCEPTANCE_STEPS_INCOMPLETE);
        }
    }

    private void validateTicketReadAccess(User currentUser, Ticket ticket) {
        if (isRole(currentUser, "ADMIN")) {
            return;
        }
        if (isRole(currentUser, "MANAGER")) {
            managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);
            return;
        }
        if (isRole(currentUser, "STAFF")) {
            if (ticket != null && ticket.getTicketId() != null) {
                boolean participated = ticketStepRepository.findByTicketTicketId(ticket.getTicketId()).stream()
                        .filter(Objects::nonNull)
                        .filter(s -> !s.isDeleted() && s.getAssignee() != null)
                        .anyMatch(s -> Objects.equals(s.getAssignee().getUserId(), currentUser.getUserId()));
                if (participated) {
                    return;
                }
            }
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền truy cập biên bản nghiệm thu của sự cố này");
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

    private String normalizeText(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > maxLen) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Nội dung không được vượt quá " + maxLen + " ký tự");
        }
        return trimmed;
    }

    private AcceptanceReportResponse toReportResponse(AcceptanceReport report, List<AcceptanceConfirmation> confirmations) {
        List<AcceptanceConfirmationResponse> confResponses = (confirmations == null ? Collections.<AcceptanceConfirmation>emptyList() : confirmations)
                .stream()
                .map(c -> AcceptanceConfirmationResponse.builder()
                        .confirmationId(c.getConfirmationId())
                        .reportId(report.getReportId())
                        .staffId(c.getStaff() != null ? c.getStaff().getUserId() : null)
                        .staffName(c.getStaff() != null ? c.getStaff().getFullName() : null)
                        .staffEmail(c.getStaff() != null ? c.getStaff().getEmail() : null)
                        .status(c.getStatus())
                        .disputeReason(c.getDisputeReason())
                        .respondedAt(c.getRespondedAt())
                        .createdAt(c.getCreatedAt())
                        .build())
                .toList();

        int confirmedCount = (int) confResponses.stream()
                .filter(c -> c.getStatus() == AcceptanceConfirmationStatus.CONFIRMED)
                .count();
        int disputedCount = (int) confResponses.stream()
                .filter(c -> c.getStatus() == AcceptanceConfirmationStatus.DISPUTED)
                .count();

        return AcceptanceReportResponse.builder()
                .reportId(report.getReportId())
                .ticketId(report.getTicket() != null ? report.getTicket().getTicketId() : null)
                .version(report.getVersion())
                .createdById(report.getCreatedBy() != null ? report.getCreatedBy().getUserId() : null)
                .createdByName(report.getCreatedBy() != null ? report.getCreatedBy().getFullName() : null)
                .downloadUrl(report.getReportId() != null ? "/api/v1/tickets/acceptance-reports/" + report.getReportId() + "/download" : null)
                .fileName(report.getFileName())
                .fileSize(report.getFileSize())
                .note(report.getNote())
                .status(report.getStatus())
                .isLocked(report.isLocked())
                .lockedAt(report.getLockedAt())
                .completedAt(report.getCompletedAt())
                .createdAt(report.getCreatedAt())
                .updatedAt(report.getUpdatedAt())
                .totalConfirmations(confResponses.size())
                .confirmedCount(confirmedCount)
                .disputedCount(disputedCount)
                .confirmations(confResponses)
                .build();
    }
}

