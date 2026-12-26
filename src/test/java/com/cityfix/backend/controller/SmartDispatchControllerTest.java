package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.SmartDispatchStrategy;
import com.cityfix.backend.service.SmartDispatchService;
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
class SmartDispatchControllerTest {

    @Mock
    private SmartDispatchService smartDispatchService;

    @InjectMocks
    private SmartDispatchController controller;

    @Test
    @DisplayName("recommendStaff_validParams_returns200AndDelegatesToService")
    void recommendStaff_validParams_returns200AndDelegatesToService() {
        UUID deptId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID excludedId = UUID.randomUUID();

        SmartDispatchRecommendationResponse expected = SmartDispatchRecommendationResponse.builder()
                .departmentId(deptId)
                .departmentName("UBND Phường Bến Nghé")
                .managementLevel(ManagementLevel.WARD)
                .dispatchStrategy(SmartDispatchStrategy.SMART_SCORING_3_TIER)
                .matched(true)
                .candidates(List.of())
                .build();

        when(smartDispatchService.recommendStaff(deptId, stepId, 10.7769, 106.7009, List.of(excludedId), 3, false))
                .thenReturn(expected);

        ResponseEntity<BaseResponse<SmartDispatchRecommendationResponse>> response = controller.recommendStaff(
                deptId, stepId, 10.7769, 106.7009, List.of(excludedId), 3, false
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getData()).isEqualTo(expected);
        verify(smartDispatchService).recommendStaff(deptId, stepId, 10.7769, 106.7009, List.of(excludedId), 3, false);
    }
}
