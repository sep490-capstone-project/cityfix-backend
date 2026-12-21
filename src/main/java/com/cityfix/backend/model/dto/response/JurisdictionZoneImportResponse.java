package com.cityfix.backend.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JurisdictionZoneImportResponse {
    private int totalRowsProcessed;
    private int zonesCreated;
    private int zonesUpdated;
    private int mappingsCreated;
    private int mappingsUpdated;
}

