package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.ReorderSubStepsRequest;
import com.cityfix.backend.model.dto.request.SubStepRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.SubStepResponse;
import com.cityfix.backend.service.SubStepService;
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
class AdminSubStepControllerTest {

    @Mock
    private SubStepService subStepService;

    @InjectMocks
    private AdminSubStepController controller;

    private UUID stepId;
    private UUID subStepId;
    private SubStepRequest request;
    private SubStepResponse response;

    @BeforeEach
    void setUp() {
        stepId = UUID.randomUUID();
        subStepId = UUID.randomUUID();
        request = SubStepRequest.builder().stepId(stepId).title("Đặt rào chắn").orderIndex(1).build();
        response = SubStepResponse.builder().subStepId(subStepId).stepId(stepId).title("Đặt rào chắn").orderIndex(1).build();
    }

    @Test
    @DisplayName("createSubStep_returns200OK")
    void createSubStep_returns200OK() {
        when(subStepService.createSubStep(request)).thenReturn(response);

        ResponseEntity<BaseResponse<SubStepResponse>> res = controller.createSubStep(request);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getSubStepId()).isEqualTo(subStepId);
    }

    @Test
    @DisplayName("reorderSubSteps_returns200OK")
    void reorderSubSteps_returns200OK() {
        ReorderSubStepsRequest reorderReq = ReorderSubStepsRequest.builder().orderedSubStepIds(List.of(subStepId)).build();
        when(subStepService.reorderSubSteps(stepId, reorderReq)).thenReturn(List.of(response));

        ResponseEntity<BaseResponse<List<SubStepResponse>>> res = controller.reorderSubSteps(stepId, reorderReq);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData()).hasSize(1);
    }

    @Test
    @DisplayName("deleteSubStep_returns200OK")
    void deleteSubStep_returns200OK() {
        ResponseEntity<BaseResponse<Void>> res = controller.deleteSubStep(subStepId);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(subStepService).deleteSubStep(subStepId);
    }
}
