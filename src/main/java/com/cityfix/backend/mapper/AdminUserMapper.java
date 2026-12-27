package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.response.AdminUserResponse;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.ManagementLevel;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Mapper(componentModel = "spring")
public interface AdminUserMapper {

    @Mapping(target = "roleName", expression = "java(user.getRole() != null ? user.getRole().getRoleName() : null)")
    @Mapping(target = "roleId", expression = "java(user.getRole() != null ? user.getRole().getRoleId() : null)")
    @Mapping(target = "managementLevel", source = "user.managementLevel")
    @Mapping(target = "departmentId", expression = "java(extractPrimaryDepartmentId(departments))")
    @Mapping(target = "departments", expression = "java(toDepartmentSummaries(departments))")
    @Mapping(target = "specialties", expression = "java(specialties != null ? specialties : java.util.Collections.emptyList())")
    AdminUserResponse toAdminUserResponse(
            User user,
            List<Department> departments,
            List<SpecialtyResponse> specialties
    );

    default SpecialtyResponse toSpecialtyResponse(Specialty specialty) {
        if (specialty == null) {
            return null;
        }
        return SpecialtyResponse.builder()
                .specialtyId(specialty.getSpecialtyId())
                .name(specialty.getName())
                .description(specialty.getDescription())
                .isActive(specialty.isActive())
                .build();
    }

    default List<SpecialtyResponse> toSpecialtyResponses(List<Specialty> specialties) {
        if (specialties == null || specialties.isEmpty()) {
            return Collections.emptyList();
        }
        return specialties.stream()
                .filter(sp -> sp != null && sp.isActive() && !sp.isDeleted())
                .map(this::toSpecialtyResponse)
                .collect(Collectors.toList());
    }

    default UUID extractPrimaryDepartmentId(List<Department> departments) {
        if (departments == null || departments.isEmpty() || departments.get(0) == null) {
            return null;
        }
        return departments.get(0).getDepartmentId();
    }

    default List<AdminUserResponse.DepartmentSummaryResponse> toDepartmentSummaries(List<Department> departments) {
        if (departments == null || departments.isEmpty()) {
            return Collections.emptyList();
        }
        return departments.stream()
                .filter(d -> d != null && !d.isDeleted())
                .map(d -> AdminUserResponse.DepartmentSummaryResponse.builder()
                        .departmentId(d.getDepartmentId())
                        .departmentName(d.getName())
                        .managementLevel(d.getManagementLevel() != null ? d.getManagementLevel() : ManagementLevel.WARD)
                        .build())
                .collect(Collectors.toList());
    }
}

