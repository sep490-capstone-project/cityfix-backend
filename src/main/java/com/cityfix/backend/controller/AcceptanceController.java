package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.RespondAcceptanceConfirmationRequest;
import com.cityfix.backend.model.dto.request.ReviewStepAcceptanceRequest;
import com.cityfix.backend.model.dto.response.AcceptanceReportResponse;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import com.cityfix.backend.model.dto.response.StepAcceptanceSubmissionResponse;
import com.cityfix.backend.service.AcceptanceReportService;
import com.cityfix.backend.service.StepAcceptanceSubmissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Acceptance Workflow API", description = "Nghiệm thu 2 tầng (từng bước xử lý & biên bản nghiệm thu tổng đồng thuận)")
public class AcceptanceController {

    private final StepAcceptanceSubmissionService stepAcceptanceSubmissionService;
    private final AcceptanceReportService acceptanceReportService;

    // ─── Tầng 1: Nghiệm thu từng TicketStep ──────────────────────────────────

    @PostMapping(value = "/ticket-steps/{stepId}/acceptance-submissions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('STAFF')")
    @Operation(summary = "Staff nộp tệp PDF nghiệm thu cho bước xử lý", description = "Yêu cầu hoàn thành 100% checklist (sub-steps) trước khi nộp.")
    public ResponseEntity<BaseResponse<StepAcceptanceSubmissionResponse>> submitStepAcceptance(
            @PathVariable UUID stepId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "note", required = false) String note) {
        StepAcceptanceSubmissionResponse response = stepAcceptanceSubmissionService.submitStepAcceptance(stepId, file, note);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(BaseResponse.success("Nộp tài liệu nghiệm thu bước xử lý thành công.", response));
    }

    @GetMapping("/ticket-steps/{stepId}/acceptance-submissions")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Lấy danh sách tài liệu nghiệm thu của bước xử lý")
    public ResponseEntity<BaseResponse<List<StepAcceptanceSubmissionResponse>>> getStepAcceptanceSubmissions(
            @PathVariable UUID stepId) {
        List<StepAcceptanceSubmissionResponse> response = stepAcceptanceSubmissionService.getSubmissionsByStepId(stepId);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách tài liệu nghiệm thu thành công.", response));
    }

    @GetMapping("/ticket-steps/acceptance-submissions/{submissionId}/download")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Tải xuống tệp PDF nghiệm thu bước xử lý")
    public ResponseEntity<byte[]> downloadStepAcceptancePdf(@PathVariable UUID submissionId) {
        PdfDownloadPayload payload = stepAcceptanceSubmissionService.downloadSubmissionPdf(submissionId);
        return buildPdfDownloadResponse(payload);
    }

    @PatchMapping("/ticket-steps/acceptance-submissions/{submissionId}/review")
    @PreAuthorize("hasRole('MANAGER')")
    @Operation(summary = "Manager phê duyệt (APPROVED) hoặc từ chối (REJECTED) tài liệu nghiệm thu bước")
    public ResponseEntity<BaseResponse<StepAcceptanceSubmissionResponse>> reviewStepAcceptance(
            @PathVariable UUID submissionId,
            @Valid @RequestBody ReviewStepAcceptanceRequest request) {
        StepAcceptanceSubmissionResponse response = stepAcceptanceSubmissionService.reviewSubmission(submissionId, request);
        return ResponseEntity.ok(BaseResponse.success("Xử lý duyệt tài liệu nghiệm thu bước thành công.", response));
    }

    @DeleteMapping("/ticket-steps/acceptance-submissions/{submissionId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Xóa tài liệu nghiệm thu bước và đồng bộ xóa file trên Cloudinary", description = "Staff chỉ được tự xóa bản nộp của chính mình khi đang PENDING; Manager/Admin được xóa bản PENDING hoặc REJECTED; chặn xóa tuyệt đối mọi bản đã APPROVED.")
    public ResponseEntity<BaseResponse<Void>> deleteStepAcceptance(@PathVariable UUID submissionId) {
        stepAcceptanceSubmissionService.deleteSubmission(submissionId);
        return ResponseEntity.ok(BaseResponse.success("Xóa tài liệu nghiệm thu bước thành công.", null));
    }

    // ─── Tầng 2: Nghiệm thu tổng toàn bộ Ticket ──────────────────────────────

    @PostMapping(value = "/tickets/{ticketId}/acceptance-reports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('MANAGER')")
    @Operation(summary = "Manager tải PDF lập biên bản nghiệm thu tổng (tự khóa bản cũ & tạo phiên bản mới)")
    public ResponseEntity<BaseResponse<AcceptanceReportResponse>> createAcceptanceReport(
            @PathVariable UUID ticketId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "note", required = false) String note) {
        AcceptanceReportResponse response = acceptanceReportService.createAcceptanceReport(ticketId, file, note);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(BaseResponse.success("Tạo biên bản nghiệm thu tổng thành công.", response));
    }

    @GetMapping("/tickets/{ticketId}/acceptance-reports")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Lấy lịch sử các phiên bản biên bản nghiệm thu tổng của sự cố")
    public ResponseEntity<BaseResponse<List<AcceptanceReportResponse>>> getAcceptanceReports(
            @PathVariable UUID ticketId) {
        List<AcceptanceReportResponse> response = acceptanceReportService.getAcceptanceReportsByTicketId(ticketId);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách biên bản nghiệm thu tổng thành công.", response));
    }

    @GetMapping("/tickets/acceptance-reports/{reportId}/download")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Tải xuống tệp PDF biên bản nghiệm thu tổng")
    public ResponseEntity<byte[]> downloadAcceptanceReportPdf(@PathVariable UUID reportId) {
        PdfDownloadPayload payload = acceptanceReportService.downloadReportPdf(reportId);
        return buildPdfDownloadResponse(payload);
    }

    @DeleteMapping("/tickets/acceptance-reports/{reportId}")
    @PreAuthorize("hasAnyRole('MANAGER', 'ADMIN')")
    @Operation(summary = "Xóa phiên bản biên bản nghiệm thu tổng (chặn xóa bản COMPLETED) và đồng bộ xóa file trên Cloudinary")
    public ResponseEntity<BaseResponse<Void>> deleteAcceptanceReport(@PathVariable UUID reportId) {
        acceptanceReportService.deleteAcceptanceReport(reportId);
        return ResponseEntity.ok(BaseResponse.success("Xóa biên bản nghiệm thu tổng thành công.", null));
    }

    @PatchMapping("/tickets/acceptance-reports/{reportId}/confirmations")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(summary = "Staff xác nhận đồng thuận (CONFIRMED) hoặc tranh chấp (DISPUTED) biên bản nghiệm thu tổng")
    public ResponseEntity<BaseResponse<AcceptanceReportResponse>> respondToAcceptanceConfirmation(
            @PathVariable UUID reportId,
            @Valid @RequestBody RespondAcceptanceConfirmationRequest request) {
        AcceptanceReportResponse response = acceptanceReportService.respondToConfirmation(reportId, request);
        return ResponseEntity.ok(BaseResponse.success("Gửi phản hồi xác nhận nghiệm thu thành công.", response));
    }

    private ResponseEntity<byte[]> buildPdfDownloadResponse(PdfDownloadPayload payload) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentLength(payload.fileSize());
        headers.setContentDisposition(
                ContentDisposition.attachment()
                        .filename(payload.fileName(), StandardCharsets.UTF_8)
                        .build()
        );
        return new ResponseEntity<>(payload.content(), headers, HttpStatus.OK);
    }
}

