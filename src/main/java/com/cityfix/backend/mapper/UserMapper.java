package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.UserRegisterRequest;
import com.cityfix.backend.model.dto.response.UserRegisterResponse;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

import java.util.Locale;
import java.util.UUID;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface UserMapper {

    @Mapping(target = "userId", ignore = true)
    @Mapping(target = "email", source = "email", qualifiedByName = "normalizeEmail")
    @Mapping(target = "role", ignore = true)
    @Mapping(target = "passwordHash", ignore = true)
    @Mapping(target = "status", ignore = true)
    User toUser(UserRegisterRequest request);

    @Named("normalizeEmail")
    default String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    @Mapping(source = "status", target = "status")
    @Mapping(source = "userId", target = "id")
    @Mapping(source = "role.roleName", target = "role")
    @Mapping(target = "nextStep", ignore = true)
    UserRegisterResponse toCustomerRegisterResponse(User user);

    @Mapping(source = "role.roleName", target = "roleName")
    @Mapping(target = "departmentId", expression = "java(resolvePrimaryDepartmentId(user))")
    @Mapping(target = "isAvailable", expression = "java(user.getIsAvailable())")
    @Mapping(target = "completedTasksCount", expression = "java(user.getCompletedTasksCount())")
    @Mapping(target = "lastLoginLatitude", expression = "java(user.getLastLoginLocation() != null ? user.getLastLoginLocation().getY() : null)")
    @Mapping(target = "lastLoginLongitude", expression = "java(user.getLastLoginLocation() != null ? user.getLastLoginLocation().getX() : null)")
    com.cityfix.backend.model.dto.response.UserProfileResponse toUserProfileResponse(User user);

    default UUID resolvePrimaryDepartmentId(User user) {
        if (user == null || user.getUserDepartments() == null) {
            return null;
        }
        try {
            for (UserDepartment ud : user.getUserDepartments()) {
                if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted()) {
                    return ud.getDepartment().getDepartmentId();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Mapping(target = "phoneNumber", ignore = true)
    @Mapping(target = "email", ignore = true)
    @org.mapstruct.BeanMapping(nullValuePropertyMappingStrategy = org.mapstruct.NullValuePropertyMappingStrategy.IGNORE)
    void updateUserFromRequest(com.cityfix.backend.model.dto.request.UpdateProfileRequest request, @org.mapstruct.MappingTarget User user);
}
