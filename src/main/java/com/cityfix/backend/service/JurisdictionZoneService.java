package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.response.JurisdictionZoneImportResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

public interface JurisdictionZoneService {

    JurisdictionZoneImportResponse importFromCsv(MultipartFile file);

    Page<JurisdictionZoneResponse> getAllZones(Pageable pageable);

    Page<JurisdictionZoneResponse> getAllZones(Long boundaryId, String province, String ward, Pageable pageable);

    void deleteZone(UUID zoneId);
}

