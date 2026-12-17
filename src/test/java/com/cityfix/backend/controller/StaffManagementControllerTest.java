package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdateStaffAvailabilityRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffLocationRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffSpecialtiesRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.StaffDispatchProfileResponse;
import com.cityfix.backend.service.StaffManagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffManagementControllerTest {

    @Mock
    private StaffManagementService staffManagementService;

    @InjectMocks
    private StaffManagementController controller;

    private UUID staffId;
    private StaffDispatchProfileResponse profileResponse;

    @BeforeEach
    void setUp() {
        staffId = UUID.randomUUID();
        profileResponse = StaffDispatchProfileResponse.builder()
                .userId(staffId)
                .fullName("Đội 1")
                .isAvailable(true)
                .completedTasksCount(2)
                .lastLoginLatitude(10.7769)
                .lastLoginLongitude(106.7009)
                .specialties(List.of())
                .build();
    }

    @Test
    @DisplayName("updateStaffSpecialties_returns200OK")
    void updateStaffSpecialties_returns200OK() {
        UpdateStaffSpecialtiesRequest req = UpdateStaffSpecialtiesRequest.builder()
                .specialtyIds(List.of(UUID.randomUUID()))
                .build();
        when(staffManagementService.updateStaffSpecialties(staffId, req)).thenReturn(profileResponse);

        ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> res = controller.updateStaffSpecialties(staffId, req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().isSuccess()).isTrue();
    }

    @Test
    @DisplayName("updateStaffAvailability_returns200OK_andRestrictedToAdminAndManagerOnly")
    void updateStaffAvailability_returns200OK_andRestrictedToAdminAndManagerOnly() throws Exception {
        UpdateStaffAvailabilityRequest req = UpdateStaffAvailabilityRequest.builder().isAvailable(false).build();
        when(staffManagementService.updateStaffAvailability(staffId, req)).thenReturn(profileResponse);

        ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> res = controller.updateStaffAvailability(staffId, req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);

        Method method = StaffManagementController.class.getMethod(
                "updateStaffAvailability", UUID.class, UpdateStaffAvailabilityRequest.class);
        PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
        assertThat(preAuthorize).isNotNull();
        assertThat(preAuthorize.value()).contains("ADMIN").contains("MANAGER").doesNotContain("STAFF");
    }

    @Test
    @DisplayName("updateMyLocation_returns200OK")
    void updateMyLocation_returns200OK() {
        UpdateStaffLocationRequest req = UpdateStaffLocationRequest.builder()
                .latitude(10.7769)
                .longitude(106.7009)
                .build();
        when(staffManagementService.updateMyLocation(req)).thenReturn(profileResponse);

        ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> res = controller.updateMyLocation(req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getLastLoginLatitude()).isEqualTo(10.7769);
    }
}
