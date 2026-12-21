package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.ZoneType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JurisdictionResolutionResponse {
    private boolean matched;
    private UUID zoneId;
    private String zoneCode;
    private String zoneName;
    private ZoneType zoneType;
    private Integer bufferMeters;
    private UUID categoryId;
    private String categoryName;
    private ManagementLevel resolvedManagementLevel;
    private Integer priority;
    private Double distanceMeters;
}

