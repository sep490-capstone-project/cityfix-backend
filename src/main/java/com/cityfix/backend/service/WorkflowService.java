package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.UpdateWorkflowStatusRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest;
import com.cityfix.backend.model.dto.response.WorkflowResponse;
import com.cityfix.backend.model.dto.response.WorkflowStepSuggestionResponse;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface WorkflowService {

    WorkflowResponse createWorkflow(WorkflowRequest request);

    WorkflowResponse updateWorkflow(UUID id, WorkflowRequest request);

    WorkflowResponse updateWorkflowStatus(UUID id, UpdateWorkflowStatusRequest request);

    void deleteWorkflow(UUID id);

    WorkflowResponse getWorkflowById(UUID id);

    List<WorkflowResponse> getAllWorkflows(boolean activeOnly, String search);

    WorkflowResponse findActiveWorkflowBySubCategoryIds(Collection<UUID> subCategoryIds);

    WorkflowStepSuggestionResponse suggestStepsForSubCategories(List<UUID> subCategoryIds);
}
