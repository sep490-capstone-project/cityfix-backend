package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdateWorkflowStatusRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.WorkflowResponse;
import com.cityfix.backend.model.dto.response.WorkflowStepSuggestionResponse;
import com.cityfix.backend.service.WorkflowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminWorkflowControllerTest {

    @Mock
    private WorkflowService workflowService;

    @InjectMocks
    private AdminWorkflowController controller;

    private UUID workflowId;
    private UUID subCatId;
    private WorkflowRequest request;
    private WorkflowResponse response;

    @BeforeEach
    void setUp() {
        workflowId = UUID.randomUUID();
        subCatId = UUID.randomUUID();
        request = WorkflowRequest.builder()
                .name("Quy trình cây ngã")
                .subCategoryIds(List.of(subCatId))
                .steps(List.of())
                .build();
        response = WorkflowResponse.builder()
                .workflowId(workflowId)
                .name("Quy trình cây ngã")
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("createWorkflow_returns200OK")
    void createWorkflow_returns200OK() {
        when(workflowService.createWorkflow(request)).thenReturn(response);

        ResponseEntity<BaseResponse<WorkflowResponse>> res = controller.createWorkflow(request);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getWorkflowId()).isEqualTo(workflowId);
    }

    @Test
    @DisplayName("updateWorkflowStatus_returns200OK")
    void updateWorkflowStatus_returns200OK() {
        UpdateWorkflowStatusRequest statusReq = UpdateWorkflowStatusRequest.builder().isActive(false).build();
        when(workflowService.updateWorkflowStatus(workflowId, statusReq)).thenReturn(response);

        ResponseEntity<BaseResponse<WorkflowResponse>> res = controller.updateWorkflowStatus(workflowId, statusReq);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(workflowService).updateWorkflowStatus(workflowId, statusReq);
    }

    @Test
    @DisplayName("matchActiveWorkflow_returns200OK")
    void matchActiveWorkflow_returns200OK() {
        List<UUID> ids = List.of(subCatId);
        when(workflowService.findActiveWorkflowBySubCategoryIds(ids)).thenReturn(response);

        ResponseEntity<BaseResponse<WorkflowResponse>> res = controller.matchActiveWorkflow(ids);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getWorkflowId()).isEqualTo(workflowId);
    }

    @Test
    @DisplayName("suggestSteps_returns200OK")
    void suggestSteps_returns200OK() {
        List<UUID> ids = List.of(subCatId);
        WorkflowStepSuggestionResponse suggestion = WorkflowStepSuggestionResponse.builder()
                .subCategorySignature(subCatId.toString())
                .suggestedSteps(List.of())
                .build();
        when(workflowService.suggestStepsForSubCategories(ids)).thenReturn(suggestion);

        ResponseEntity<BaseResponse<WorkflowStepSuggestionResponse>> res = controller.suggestSteps(ids);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getSubCategorySignature()).isEqualTo(subCatId.toString());
    }
}
