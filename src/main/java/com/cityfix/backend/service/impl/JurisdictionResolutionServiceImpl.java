package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.ZoneType;
import com.cityfix.backend.repository.ZoneCategoryJurisdictionRepository;
import com.cityfix.backend.service.JurisdictionResolutionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class JurisdictionResolutionServiceImpl implements JurisdictionResolutionService {

    private final ZoneCategoryJurisdictionRepository zoneCategoryJurisdictionRepository;

    @Override
    @Transactional(readOnly = true)
    public JurisdictionResolutionResponse resolveJurisdiction(double latitude, double longitude, UUID categoryId) {
        if (categoryId == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "categoryId không được để trống");
        }
        if (Double.isNaN(latitude) || latitude < -90.0 || latitude > 90.0) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Vĩ độ (latitude) phải nằm trong khoảng [-90, 90]");
        }
        if (Double.isNaN(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Kinh độ (longitude) phải nằm trong khoảng [-180, 180]");
        }

        Optional<ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection> matchOpt =
                zoneCategoryJurisdictionRepository.resolveJurisdictionByPoint(latitude, longitude, categoryId);

        if (matchOpt.isEmpty()) {
            return JurisdictionResolutionResponse.builder()
                    .matched(false)
                    .categoryId(categoryId)
                    .resolvedManagementLevel(ManagementLevel.WARD)
                    .build();
        }

        ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection match = matchOpt.get();
        return toResolutionResponse(match);
    }

    @Override
    @Transactional(readOnly = true)
    public List<JurisdictionResolutionResponse> resolveAllJurisdictions(double latitude, double longitude) {
        if (Double.isNaN(latitude) || latitude < -90.0 || latitude > 90.0) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Vĩ độ (latitude) phải nằm trong khoảng [-90, 90]");
        }
        if (Double.isNaN(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Kinh độ (longitude) phải nằm trong khoảng [-180, 180]");
        }

        List<ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection> matches =
                zoneCategoryJurisdictionRepository.resolveAllJurisdictionsByPoint(latitude, longitude);
        if (matches == null || matches.isEmpty()) {
            return Collections.emptyList();
        }

        // Giữ 1 vùng có priority cao nhất / gần nhất cho mỗi categoryId
        Map<UUID, JurisdictionResolutionResponse> bestByCategory = new LinkedHashMap<>();
        for (ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection match : matches) {
            if (match == null || match.getCategoryId() == null) {
                continue;
            }
            bestByCategory.putIfAbsent(match.getCategoryId(), toResolutionResponse(match));
        }
        return new ArrayList<>(bestByCategory.values());
    }

    private JurisdictionResolutionResponse toResolutionResponse(
            ZoneCategoryJurisdictionRepository.JurisdictionResolutionProjection match
    ) {
        return JurisdictionResolutionResponse.builder()
                .matched(true)
                .zoneId(match.getZoneId())
                .zoneCode(match.getZoneCode())
                .zoneName(match.getZoneName())
                .zoneType(match.getZoneType() != null ? ZoneType.valueOf(match.getZoneType()) : null)
                .bufferMeters(match.getBufferMeters())
                .categoryId(match.getCategoryId())
                .categoryName(match.getCategoryName())
                .resolvedManagementLevel(match.getManagementLevel() != null
                        ? ManagementLevel.valueOf(match.getManagementLevel())
                        : ManagementLevel.WARD)
                .priority(match.getPriority())
                .distanceMeters(match.getDistanceMeters())
                .build();
    }
}

