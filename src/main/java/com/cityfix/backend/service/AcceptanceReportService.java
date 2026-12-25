package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.RespondAcceptanceConfirmationRequest;
import com.cityfix.backend.model.dto.response.AcceptanceReportResponse;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

public interface AcceptanceReportService {

    AcceptanceReportResponse createAcceptanceReport(UUID ticketId, MultipartFile file, String note);

    List<AcceptanceReportResponse> getAcceptanceReportsByTicketId(UUID ticketId);

    PdfDownloadPayload downloadReportPdf(UUID reportId);

    void deleteAcceptanceReport(UUID reportId);

    AcceptanceReportResponse respondToConfirmation(UUID reportId, RespondAcceptanceConfirmationRequest request);
}

