package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.ZoneType;
import com.cityfix.backend.repository.ZoneCategoryJurisdictionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JurisdictionResolutionServiceImplTest {

    @Mock
    private ZoneCategoryJurisdictionRepository zoneCategoryJurisdictionRepository;

    @InjectMocks
    private JurisdictionResolutionServiceImpl service;

    @Test
    @DisplayName("resolveJurisdiction_whenMatched_returnsHighestPriorityZone")
    void resolveJurisdiction_whenMatched_returnsHighestPriorityZone() {
        UUID categoryId = UUID.randomUUID();
        UUID zoneId = UUID.randomUUID();

        ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection proj =
                mock(ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection.class);
        when(proj.getZoneId()).thenReturn(zoneId);
        when(proj.getZoneCode()).thenReturn("KCNC_AREA");
        when(proj.getZoneName()).thenReturn("Khu Công nghệ cao");
        when(proj.getZoneType()).thenReturn("AREA");
        when(proj.getBufferMeters()).thenReturn(0);
        when(proj.getCategoryId()).thenReturn(categoryId);
        when(proj.getCategoryName()).thenReturn("Đèn đường");
        when(proj.getManagementLevel()).thenReturn("THIRD_PARTY");
        when(proj.getPriority()).thenReturn(30);
        when(proj.getDistanceMeters()).thenReturn(0.0);

        when(zoneCategoryJurisdictionRepository.resolveJurisdictionByPoint(10.855, 106.785, categoryId))
                .thenReturn(Optional.of(proj));

        JurisdictionResolutionResponse response = service.resolveJurisdiction(10.855, 106.785, categoryId);

        assertThat(response.isMatched()).isTrue();
        assertThat(response.getZoneId()).isEqualTo(zoneId);
        assertThat(response.getZoneCode()).isEqualTo("KCNC_AREA");
        assertThat(response.getZoneType()).isEqualTo(ZoneType.AREA);
        assertThat(response.getResolvedManagementLevel()).isEqualTo(ManagementLevel.THIRD_PARTY);
        assertThat(response.getPriority()).isEqualTo(30);
    }

    @Test
    @DisplayName("resolveJurisdiction_whenOutsideAllZones_fallsBackToWard")
    void resolveJurisdiction_whenOutsideAllZones_fallsBackToWard() {
        UUID categoryId = UUID.randomUUID();
        when(zoneCategoryJurisdictionRepository.resolveJurisdictionByPoint(10.900, 106.900, categoryId))
                .thenReturn(Optional.empty());

        JurisdictionResolutionResponse response = service.resolveJurisdiction(10.900, 106.900, categoryId);

        assertThat(response.isMatched()).isFalse();
        assertThat(response.getZoneId()).isNull();
        assertThat(response.getCategoryId()).isEqualTo(categoryId);
        assertThat(response.getResolvedManagementLevel()).isEqualTo(ManagementLevel.WARD);
    }

    @Test
    @DisplayName("resolveJurisdiction_invalidCoordinates_throwsInvalidRequest")
    void resolveJurisdiction_invalidCoordinates_throwsInvalidRequest() {
        UUID categoryId = UUID.randomUUID();

        assertThatThrownBy(() -> service.resolveJurisdiction(95.0, 106.78, categoryId))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));

        assertThatThrownBy(() -> service.resolveJurisdiction(10.85, 200.0, categoryId))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));

        verifyNoInteractions(zoneCategoryJurisdictionRepository);
    }
}

