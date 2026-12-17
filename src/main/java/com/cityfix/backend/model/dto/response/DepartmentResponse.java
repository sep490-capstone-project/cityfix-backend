package com.cityfix.backend.model.dto.response;

import com.cityfix.backend.model.enums.ManagementLevel;

import java.util.UUID;

public record DepartmentResponse(
    UUID departmentId,
    String name,
    String contactEmail,
    String phoneNumber,
    int officerCount,
    Boolean isActive,
    UUID managerId,
    String managerName,
    ManagementLevel managementLevel
) {
    public DepartmentResponse(UUID departmentId, String name, String contactEmail, String phoneNumber, int officerCount, Boolean isActive) {
        this(departmentId, name, contactEmail, phoneNumber, officerCount, isActive, null, null, ManagementLevel.WARD);
    }

    public DepartmentResponse(UUID departmentId, String name, String contactEmail, String phoneNumber, int officerCount, Boolean isActive, UUID managerId, String managerName) {
        this(departmentId, name, contactEmail, phoneNumber, officerCount, isActive, managerId, managerName, ManagementLevel.WARD);
    }
}
