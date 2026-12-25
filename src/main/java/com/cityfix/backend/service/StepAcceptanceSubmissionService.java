package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.ReviewStepAcceptanceRequest;
import com.cityfix.backend.model.dto.response.PdfDownloadPayload;
import com.cityfix.backend.model.dto.response.StepAcceptanceSubmissionResponse;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

public interface StepAcceptanceSubmissionService {

    StepAcceptanceSubmissionResponse submitStepAcceptance(UUID stepId, MultipartFile file, String note);

    List<StepAcceptanceSubmissionResponse> getSubmissionsByStepId(UUID stepId);

    PdfDownloadPayload downloadSubmissionPdf(UUID submissionId);

    StepAcceptanceSubmissionResponse reviewSubmission(UUID submissionId, ReviewStepAcceptanceRequest request);

    void deleteSubmission(UUID submissionId);
}

