package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.StaffMonthlyDeadlineViolationResponse;
import com.cityfix.backend.service.StaffDeadlineViolationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffDeadlineViolationControllerTest {

    @Mock
    private StaffDeadlineViolationService staffDeadlineViolationService;

    @InjectMocks
    private StaffDeadlineViolationController controller;

    @Test
    @DisplayName("getMyMonthlyViolations_returnsOkWithMonthlyData")
    void getMyMonthlyViolations_returnsOkWithMonthlyData() {
        StaffMonthlyDeadlineViolationResponse mockData = StaffMonthlyDeadlineViolationResponse.builder()
                .staffId(UUID.randomUUID())
                .month(5)
                .year(2026)
                .totalViolations(2L)
                .violations(Collections.emptyList())
                .build();

        when(staffDeadlineViolationService.getMyMonthlyViolations(5, 2026)).thenReturn(mockData);

        ResponseEntity<BaseResponse<StaffMonthlyDeadlineViolationResponse>> response =
                controller.getMyMonthlyViolations(5, 2026);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getData().getTotalViolations()).isEqualTo(2L);
        verify(staffDeadlineViolationService).getMyMonthlyViolations(5, 2026);
    }

    @Test
    @DisplayName("getStaffMonthlyViolations_returnsOkWithStaffData")
    void getStaffMonthlyViolations_returnsOkWithStaffData() {
        UUID staffId = UUID.randomUUID();
        StaffMonthlyDeadlineViolationResponse mockData = StaffMonthlyDeadlineViolationResponse.builder()
                .staffId(staffId)
                .month(5)
                .year(2026)
                .totalViolations(1L)
                .violations(Collections.emptyList())
                .build();

        when(staffDeadlineViolationService.getStaffMonthlyViolations(staffId, null, null)).thenReturn(mockData);

        ResponseEntity<BaseResponse<StaffMonthlyDeadlineViolationResponse>> response =
                controller.getStaffMonthlyViolations(staffId, null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getData().getStaffId()).isEqualTo(staffId);
        verify(staffDeadlineViolationService).getStaffMonthlyViolations(staffId, null, null);
    }

    @Test
    @DisplayName("getDepartmentOrAllStaffMonthlyViolations_returnsOkWithList")
    void getDepartmentOrAllStaffMonthlyViolations_returnsOkWithList() {
        UUID deptId = UUID.randomUUID();
        StaffMonthlyDeadlineViolationResponse mockItem = StaffMonthlyDeadlineViolationResponse.builder()
                .staffId(UUID.randomUUID())
                .month(5)
                .year(2026)
                .totalViolations(3L)
                .violations(Collections.emptyList())
                .build();

        when(staffDeadlineViolationService.getDepartmentOrAllStaffMonthlyViolations(deptId, 5, 2026))
                .thenReturn(List.of(mockItem));

        ResponseEntity<BaseResponse<List<StaffMonthlyDeadlineViolationResponse>>> response =
                controller.getDepartmentOrAllStaffMonthlyViolations(deptId, 5, 2026);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getData()).hasSize(1);
        verify(staffDeadlineViolationService).getDepartmentOrAllStaffMonthlyViolations(deptId, 5, 2026);
    }
}
