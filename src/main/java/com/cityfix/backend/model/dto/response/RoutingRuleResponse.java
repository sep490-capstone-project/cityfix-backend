package com.cityfix.backend.model.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

public record RoutingRuleResponse(
    UUID ruleId,
    UUID departmentId,
    String departmentName,
    UUID categoryId,
    String categoryName,
    String province,
    String ward,
    UUID zoneId,
    String zoneName,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {
    public RoutingRuleResponse(
            UUID ruleId,
            UUID departmentId,
            String departmentName,
            UUID categoryId,
            String categoryName,
            String province,
            String ward,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this(ruleId, departmentId, departmentName, categoryId, categoryName, province, ward, null, null, createdAt, updatedAt);
    }
}
