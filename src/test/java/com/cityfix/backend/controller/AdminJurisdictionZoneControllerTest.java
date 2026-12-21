package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneImportResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneResponse;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.service.JurisdictionResolutionService;
import com.cityfix.backend.service.JurisdictionZoneService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminJurisdictionZoneControllerTest {

    @Mock
    private JurisdictionZoneService jurisdictionZoneService;

    @Mock
    private JurisdictionResolutionService jurisdictionResolutionService;

    @InjectMocks
    private AdminJurisdictionZoneController controller;

    @Test
    @DisplayName("importZonesFromCsv_returns201Created")
    void importZonesFromCsv_returns201Created() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "zones.csv", "text/csv", "header\n".getBytes(StandardCharsets.UTF_8));
        JurisdictionZoneImportResponse mockResult = JurisdictionZoneImportResponse.builder()
                .totalRowsProcessed(2)
                .zonesCreated(1)
                .mappingsCreated(2)
                .build();

        when(jurisdictionZoneService.importFromCsv(file)).thenReturn(mockResult);

        ResponseEntity<BaseResponse<JurisdictionZoneImportResponse>> response = controller.importZonesFromCsv(file);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getData()).isEqualTo(mockResult);
    }

    @Test
    @DisplayName("getAllZones_withoutWardFilter_returns200OkAndDelegatesNullFilters")
    void getAllZones_withoutWardFilter_returns200OkAndDelegatesNullFilters() {
        PageRequest pageable = PageRequest.of(0, 20);
        Page<JurisdictionZoneResponse> page = new PageImpl<>(List.of(), pageable, 0);
        when(jurisdictionZoneService.getAllZones(null, null, null, pageable)).thenReturn(page);

        ResponseEntity<BaseResponse<Page<JurisdictionZoneResponse>>> response =
                controller.getAllZones(null, null, null, pageable);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        verify(jurisdictionZoneService).getAllZones(null, null, null, pageable);
    }

    @Test
    @DisplayName("getAllZones_withWardOrBoundaryFilter_delegatesFilterParams")
    void getAllZones_withWardOrBoundaryFilter_delegatesFilterParams() {
        PageRequest pageable = PageRequest.of(0, 20);
        Page<JurisdictionZoneResponse> page = new PageImpl<>(List.of(), pageable, 0);
        when(jurisdictionZoneService.getAllZones(12L, "TP. Hồ Chí Minh", "Phường Tăng Nhơn Phú", pageable))
                .thenReturn(page);

        ResponseEntity<BaseResponse<Page<JurisdictionZoneResponse>>> response =
                controller.getAllZones(12L, "TP. Hồ Chí Minh", "Phường Tăng Nhơn Phú", pageable);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(jurisdictionZoneService).getAllZones(12L, "TP. Hồ Chí Minh", "Phường Tăng Nhơn Phú", pageable);
    }

    @Test
    @DisplayName("deleteZone_returns200Ok")
    void deleteZone_returns200Ok() {
        UUID zoneId = UUID.randomUUID();
        ResponseEntity<BaseResponse<Void>> response = controller.deleteZone(zoneId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(jurisdictionZoneService).deleteZone(zoneId);
    }

    @Test
    @DisplayName("resolveJurisdiction_returns200Ok")
    void resolveJurisdiction_returns200Ok() {
        UUID categoryId = UUID.randomUUID();
        JurisdictionResolutionResponse mockRes = JurisdictionResolutionResponse.builder()
                .matched(false)
                .categoryId(categoryId)
                .resolvedManagementLevel(ManagementLevel.WARD)
                .build();
        when(jurisdictionResolutionService.resolveJurisdiction(10.85, 106.78, categoryId)).thenReturn(mockRes);

        ResponseEntity<BaseResponse<JurisdictionResolutionResponse>> response =
                controller.resolveJurisdiction(10.85, 106.78, categoryId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getData().getResolvedManagementLevel()).isEqualTo(ManagementLevel.WARD);
    }

    @Test
    @DisplayName("controller_enforcesAdminRole")
    void controller_enforcesAdminRole() {
        PreAuthorize annotation = AdminJurisdictionZoneController.class.getAnnotation(PreAuthorize.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
    }
}

