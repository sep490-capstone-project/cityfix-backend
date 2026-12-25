package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.RespondAcceptanceConfirmationRequest;
import com.cityfix.backend.model.dto.request.ReviewStepAcceptanceRequest;
import com.cityfix.backend.model.dto.response.AcceptanceReportResponse;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import com.cityfix.backend.model.dto.response.StepAcceptanceSubmissionResponse;
import com.cityfix.backend.model.enums.AcceptanceConfirmationStatus;
import com.cityfix.backend.model.enums.AcceptanceReportStatus;
import com.cityfix.backend.model.enums.StepAcceptanceStatus;
import com.cityfix.backend.service.AcceptanceReportService;
import com.cityfix.backend.service.StepAcceptanceSubmissionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AcceptanceControllerTest {

    @Mock
    private StepAcceptanceSubmissionService stepAcceptanceSubmissionService;
    @Mock
    private AcceptanceReportService acceptanceReportService;

    @InjectMocks
    private AcceptanceController controller;

    @Test
    @DisplayName("submitStepAcceptance_returns201Created")
    void submitStepAcceptance_returns201Created() {
        UUID stepId = UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("file", "step.pdf", "application/pdf", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));
        StepAcceptanceSubmissionResponse dto = StepAcceptanceSubmissionResponse.builder()
                .submissionId(UUID.randomUUID())
                .ticketStepId(stepId)
                .status(StepAcceptanceStatus.PENDING)
                .build();
        when(stepAcceptanceSubmissionService.submitStepAcceptance(stepId, file, "note")).thenReturn(dto);

        ResponseEntity<BaseResponse<StepAcceptanceSubmissionResponse>> res = controller.submitStepAcceptance(stepId, file, "note");

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getTicketStepId()).isEqualTo(stepId);
    }

    @Test
    @DisplayName("downloadStepAcceptancePdf_returnsApplicationPdfAndAttachmentHeader")
    void downloadStepAcceptancePdf_returnsApplicationPdfAndAttachmentHeader() {
        UUID submissionId = UUID.randomUUID();
        byte[] content = "%PDF-1.7\nstep".getBytes(StandardCharsets.US_ASCII);
        when(stepAcceptanceSubmissionService.downloadSubmissionPdf(submissionId))
                .thenReturn(new PdfDownloadPayload(content, "bien-ban-buoc.pdf", content.length));

        ResponseEntity<byte[]> res = controller.downloadStepAcceptancePdf(submissionId);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(res.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment");
        assertThat(res.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("bien-ban-buoc.pdf");
        assertThat(res.getBody()).isEqualTo(content);
    }

    @Test
    @DisplayName("reviewAndDeleteStepAcceptance_delegatesToService")
    void reviewAndDeleteStepAcceptance_delegatesToService() {
        UUID submissionId = UUID.randomUUID();
        ReviewStepAcceptanceRequest req = ReviewStepAcceptanceRequest.builder()
                .status(StepAcceptanceStatus.APPROVED)
                .reviewNote("OK")
                .build();
        StepAcceptanceSubmissionResponse dto = StepAcceptanceSubmissionResponse.builder()
                .submissionId(submissionId)
                .status(StepAcceptanceStatus.APPROVED)
                .build();
        when(stepAcceptanceSubmissionService.reviewSubmission(submissionId, req)).thenReturn(dto);

        ResponseEntity<BaseResponse<StepAcceptanceSubmissionResponse>> reviewRes = controller.reviewStepAcceptance(submissionId, req);
        assertThat(reviewRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reviewRes.getBody().getData().getStatus()).isEqualTo(StepAcceptanceStatus.APPROVED);

        ResponseEntity<BaseResponse<Void>> delRes = controller.deleteStepAcceptance(submissionId);
        assertThat(delRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(stepAcceptanceSubmissionService).deleteSubmission(submissionId);
    }

    @Test
    @DisplayName("deleteStepAcceptance_preAuthorizeAllowsAdminManagerAndStaff")
    void deleteStepAcceptance_preAuthorizeAllowsAdminManagerAndStaff() throws NoSuchMethodException {
        org.springframework.security.access.prepost.PreAuthorize preAuthorize = AcceptanceController.class
                .getMethod("deleteStepAcceptance", UUID.class)
                .getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class);

        assertThat(preAuthorize).isNotNull();
        assertThat(preAuthorize.value()).isEqualTo("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')");
    }

    @Test
    @DisplayName("createDownloadRespondAndDeleteAcceptanceReport_worksEndToEnd")
    void createDownloadRespondAndDeleteAcceptanceReport_worksEndToEnd() {
        UUID ticketId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("file", "tong.pdf", "application/pdf", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));
        AcceptanceReportResponse reportDto = AcceptanceReportResponse.builder()
                .reportId(reportId)
                .ticketId(ticketId)
                .version(1)
                .status(AcceptanceReportStatus.PENDING)
                .build();

        when(acceptanceReportService.createAcceptanceReport(ticketId, file, "v1")).thenReturn(reportDto);
        ResponseEntity<BaseResponse<AcceptanceReportResponse>> createRes = controller.createAcceptanceReport(ticketId, file, "v1");
        assertThat(createRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createRes.getBody().getData().getVersion()).isEqualTo(1);

        when(acceptanceReportService.getAcceptanceReportsByTicketId(ticketId)).thenReturn(List.of(reportDto));
        ResponseEntity<BaseResponse<List<AcceptanceReportResponse>>> listRes = controller.getAcceptanceReports(ticketId);
        assertThat(listRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listRes.getBody().getData()).hasSize(1);

        byte[] content = "%PDF-1.7\nreport".getBytes(StandardCharsets.US_ASCII);
        when(acceptanceReportService.downloadReportPdf(reportId))
                .thenReturn(new PdfDownloadPayload(content, "tong.pdf", content.length));
        ResponseEntity<byte[]> dlRes = controller.downloadAcceptanceReportPdf(reportId);
        assertThat(dlRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(dlRes.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(dlRes.getBody()).isEqualTo(content);

        RespondAcceptanceConfirmationRequest confReq = RespondAcceptanceConfirmationRequest.builder()
                .status(AcceptanceConfirmationStatus.CONFIRMED)
                .build();
        when(acceptanceReportService.respondToConfirmation(reportId, confReq)).thenReturn(reportDto);
        ResponseEntity<BaseResponse<AcceptanceReportResponse>> confRes = controller.respondToAcceptanceConfirmation(reportId, confReq);
        assertThat(confRes.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<BaseResponse<Void>> delRes = controller.deleteAcceptanceReport(reportId);
        assertThat(delRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(acceptanceReportService).deleteAcceptanceReport(reportId);
    }
}

