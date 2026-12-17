package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.CreateDepartmentRequest;
import com.cityfix.backend.model.dto.request.UpdateDepartmentRequest;
import com.cityfix.backend.model.dto.response.DepartmentResponse;
import com.cityfix.backend.model.dto.response.DepartmentUserResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.ManagementLevel;
import org.mapstruct.*;

import java.util.Collections;
import java.util.List;

@Mapper(componentModel = "spring", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
public interface DepartmentMapper {

    @Mapping(target = "departmentId", ignore = true)
    @Mapping(target = "userDepartments", ignore = true)
    @Mapping(target = "managementLevel", expression = "java(request.managementLevel() != null ? request.managementLevel() : com.cityfix.backend.model.enums.ManagementLevel.WARD)")
    Department toEntity(CreateDepartmentRequest request);

    @Mapping(target = "officerCount", expression = "java(countActiveOfficers(department))")
    @Mapping(target = "isActive", expression = "java(!department.isDeleted())")
    @Mapping(target = "managerId", ignore = true)
    @Mapping(target = "managerName", ignore = true)
    @Mapping(target = "managementLevel", expression = "java(department.getManagementLevel() != null ? department.getManagementLevel() : com.cityfix.backend.model.enums.ManagementLevel.WARD)")
    DepartmentResponse toResponse(Department department);

    default DepartmentResponse toResponseWithOfficerCount(Department department, int officerCount) {
        if (department == null) {
            return null;
        }
        return new DepartmentResponse(
                department.getDepartmentId(),
                department.getName(),
                department.getContactEmail(),
                department.getPhoneNumber(),
                officerCount,
                !department.isDeleted(),
                null,
                null,
                department.getManagementLevel() != null ? department.getManagementLevel() : ManagementLevel.WARD
        );
    }

    default int countActiveOfficers(Department department) {
        if (department == null || department.getUserDepartments() == null) {
            return 0;
        }
        try {
            return (int) department.getUserDepartments().stream()
                    .filter(ud -> ud != null && ud.getUser() != null && !ud.getUser().isDeleted())
                    .count();
        } catch (Exception ignored) {
            return 0;
        }
    }

    List<DepartmentResponse> toResponseList(List<Department> departments);

    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "deleted", ignore = true)
    @Mapping(target = "deletedAt", ignore = true)
    @Mapping(target = "departmentId", ignore = true)
    @Mapping(target = "userDepartments", ignore = true)
    void updateEntityFromRequest(UpdateDepartmentRequest request, @MappingTarget Department department);

    default DepartmentUserResponse toDepartmentUserResponse(UserDepartment userDepartment) {
        if (userDepartment == null || userDepartment.getUser() == null) {
            return null;
        }
        User u = userDepartment.getUser();
        return DepartmentUserResponse.builder()
                .userId(u.getUserId())
                .email(u.getEmail())
                .fullName(u.getFullName())
                .phoneNumber(u.getPhoneNumber())
                .roleName(u.getRole() != null ? u.getRole().getRoleName() : null)
                .status(u.getStatus())
                .joinedAt(userDepartment.getCreatedAt())
                .isAvailable(u.getIsAvailable())
                .completedTasksCount(u.getCompletedTasksCount())
                .specialties(Collections.emptyList())
                .build();
    }
}
