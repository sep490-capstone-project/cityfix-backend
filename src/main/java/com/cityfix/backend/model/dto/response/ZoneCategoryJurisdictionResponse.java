package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ManagementLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ZoneCategoryJurisdictionResponse {
    private UUID id;
    private UUID categoryId;
    private String categoryName;
    private ManagementLevel managementLevel;
    private Integer priority;
    private boolean isActive;
}

