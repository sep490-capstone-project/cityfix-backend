package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.UpdateProfileRequest;
import com.cityfix.backend.model.dto.request.UserRegisterRequest;
import com.cityfix.backend.model.dto.response.UserProfileResponse;
import com.cityfix.backend.model.dto.response.UserRegisterResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class UserMapperTest {

    private final UserMapper userMapper = Mappers.getMapper(UserMapper.class);

    @Test
    @DisplayName("toUser_normalizesEmailOnly_andPreservesCaseForOtherStringFields")
    void toUser_normalizesEmailOnly_andPreservesCaseForOtherStringFields() {
        UserRegisterRequest request = UserRegisterRequest.builder()
                .email("  Test.User@Gmail.com  ")
                .password("Password@123")
                .fullName("Nguyễn Văn A")
                .phoneNumber("0901234567")
                .address("100 Thích Quảng Đức")
                .province("TP. Hồ Chí Minh")
                .ward("P. Đức Nhuận")
                .build();

        User user = userMapper.toUser(request);

        assertThat(user).isNotNull();
        assertThat(user.getEmail()).isEqualTo("test.user@gmail.com");
        assertThat(user.getFullName()).isEqualTo("Nguyễn Văn A");
        assertThat(user.getPhoneNumber()).isEqualTo("0901234567");
        assertThat(user.getAddress()).isEqualTo("100 Thích Quảng Đức");
        assertThat(user.getProvince()).isEqualTo("TP. Hồ Chí Minh");
        assertThat(user.getWard()).isEqualTo("P. Đức Nhuận");
    }

    @Test
    @DisplayName("toUserProfileResponse_preservesCaseForAllStringFields")
    void toUserProfileResponse_preservesCaseForAllStringFields() {
        UUID userId = UUID.randomUUID();
        UUID departmentId = UUID.randomUUID();

        Department department = Department.builder()
                .departmentId(departmentId)
                .name("Phòng Hạ Tầng Kỹ Thuật")
                .build();

        UserDepartment userDepartment = UserDepartment.builder()
                .id(UUID.randomUUID())
                .department(department)
                .build();

        User user = User.builder()
                .userId(userId)
                .email("test.user@gmail.com")
                .role(Role.builder().roleId(UUID.randomUUID()).roleName("MANAGER").build())
                .status(UserStatus.ACTIVE)
                .fullName("Nguyễn Văn A")
                .phoneNumber("0901234567")
                .address("100 Thích Quảng Đức")
                .province("TP. Hồ Chí Minh")
                .ward("P. Đức Nhuận")
                .userDepartments(List.of(userDepartment))
                .build();

        UserProfileResponse response = userMapper.toUserProfileResponse(user);

        assertThat(response).isNotNull();
        assertThat(response.getUserId()).isEqualTo(userId);
        assertThat(response.getDepartmentId()).isEqualTo(departmentId);
        assertThat(response.getEmail()).isEqualTo("test.user@gmail.com");
        assertThat(response.getRoleName()).isEqualTo("MANAGER");
        assertThat(response.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(response.getFullName()).isEqualTo("Nguyễn Văn A");
        assertThat(response.getPhoneNumber()).isEqualTo("0901234567");
        assertThat(response.getAddress()).isEqualTo("100 Thích Quảng Đức");
        assertThat(response.getProvince()).isEqualTo("TP. Hồ Chí Minh");
        assertThat(response.getWard()).isEqualTo("P. Đức Nhuận");
    }

    @Test
    @DisplayName("updateUserFromRequest_preservesCaseAndIgnoresEmailAndPhoneNumber")
    void updateUserFromRequest_preservesCaseAndIgnoresEmailAndPhoneNumber() {
        User existingUser = User.builder()
                .userId(UUID.randomUUID())
                .email("old.email@gmail.com")
                .phoneNumber("0909999999")
                .fullName("Tên Cũ")
                .address("Địa Chỉ Cũ")
                .province("Tỉnh Cũ")
                .ward("Phường Cũ")
                .build();

        UpdateProfileRequest request = UpdateProfileRequest.builder()
                .email("  New.Email@Gmail.com  ")
                .fullName("Nguyễn Văn A")
                .address("100 Thích Quảng Đức")
                .province("TP. Hồ Chí Minh")
                .ward("P. Đức Nhuận")
                .build();

        userMapper.updateUserFromRequest(request, existingUser);

        assertThat(existingUser.getEmail()).isEqualTo("old.email@gmail.com");
        assertThat(existingUser.getPhoneNumber()).isEqualTo("0909999999");
        assertThat(existingUser.getFullName()).isEqualTo("Nguyễn Văn A");
        assertThat(existingUser.getAddress()).isEqualTo("100 Thích Quảng Đức");
        assertThat(existingUser.getProvince()).isEqualTo("TP. Hồ Chí Minh");
        assertThat(existingUser.getWard()).isEqualTo("P. Đức Nhuận");
    }

    @Test
    @DisplayName("toCustomerRegisterResponse_preservesCaseForRoleAndFullName")
    void toCustomerRegisterResponse_preservesCaseForRoleAndFullName() {
        UUID userId = UUID.randomUUID();
        LocalDateTime createdAt = LocalDateTime.now();

        User user = User.builder()
                .userId(userId)
                .email("test.user@gmail.com")
                .fullName("Nguyễn Văn A")
                .role(Role.builder().roleId(UUID.randomUUID()).roleName("MANAGER").build())
                .status(UserStatus.ACTIVE)
                .build();
        user.setCreatedAt(createdAt);

        UserRegisterResponse response = userMapper.toCustomerRegisterResponse(user);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(userId);
        assertThat(response.getEmail()).isEqualTo("test.user@gmail.com");
        assertThat(response.getFullName()).isEqualTo("Nguyễn Văn A");
        assertThat(response.getRole()).isEqualTo("MANAGER");
        assertThat(response.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(response.getCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("normalizeEmail_handlesNullAndMixedCaseWithWhitespace")
    void normalizeEmail_handlesNullAndMixedCaseWithWhitespace() {
        assertThat(userMapper.normalizeEmail(null)).isNull();
        assertThat(userMapper.normalizeEmail("  Test.User@Gmail.com  ")).isEqualTo("test.user@gmail.com");
    }
}

