package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.CreateTicketStepRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketStepSubStepResponse;
import com.cityfix.backend.model.enums.AssignmentStatus;

import java.util.List;
import java.util.UUID;

public interface TicketStepService {
    TicketStepResponse createAdditionalTicketStep(UUID ticketId, CreateTicketStepRequest request);

    TicketStepResponse updateAdditionalTicketStep(UUID ticketStepId, UpdateTicketStepRequest request);

    TicketStepResponse updateTicketStepStatus(UUID stepId, AssignmentStatus status);

    List<TicketStepResponse> getTicketStepsByTicketId(UUID ticketId);

    void deleteTicketStep(UUID stepId);

    void cascadeCancelTicketSteps(UUID ticketId);

    List<com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse> uploadEvidences(UUID stepId, List<org.springframework.web.multipart.MultipartFile> files, String resolutionNote);

    List<com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse> submitEvidence(UUID stepId, List<org.springframework.web.multipart.MultipartFile> files, String resolutionNote);

    List<TicketStepSubStepResponse> getSubStepsByTicketStepId(UUID stepId);

    TicketStepSubStepResponse updateSubStepCompletion(UUID stepId, UUID subStepId, UpdateTicketStepSubStepRequest request);
}
