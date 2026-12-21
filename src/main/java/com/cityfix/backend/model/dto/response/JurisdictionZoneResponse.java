package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ZoneType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JurisdictionZoneResponse {
    private UUID zoneId;
    private String code;
    private String name;
    private ZoneType zoneType;
    private String wkt;
    private Integer bufferMeters;
    private String description;
    private boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<ZoneCategoryJurisdictionResponse> jurisdictions;
}

