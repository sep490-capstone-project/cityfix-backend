package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.request.AdminUserRequest;
import com.cityfix.backend.model.dto.response.AdminUserResponse;
import com.cityfix.backend.model.dto.response.AdminUserResponse.DepartmentSummaryResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.StaffSpecialty;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.UserStatus;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.RoleRepository;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.repository.StaffSpecialtyRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.TokenService;
import com.cityfix.backend.service.impl.AdminUserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminUserServiceImplTest {

    @Mock
    private UserRepository userRepository;
    
    @Mock
    private RoleRepository roleRepository;
    
    @Mock
    private DepartmentRepository departmentRepository;

    @Mock
    private UserDepartmentRepository userDepartmentRepository;

    @Mock
    private SpecialtyRepository specialtyRepository;

    @Mock
    private StaffSpecialtyRepository staffSpecialtyRepository;
    
    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private TokenService tokenService;

    @InjectMocks
    private AdminUserServiceImpl adminUserService;

    private UUID userId;
    private UUID roleId;
    private AdminUserRequest userRequest;
    private User user;
    private Role role;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        roleId = UUID.randomUUID();

        role = new Role(roleId, "RESIDENT");

        userRequest = AdminUserRequest.builder()
                .roleId(roleId)
                .email("test@example.com")
                .phoneNumber("0901234567")
                .password("Password@123")
                .fullName("Test User")
                .province("Province")
                .ward("Ward")
                .address("Address")
                .status(UserStatus.ACTIVE)
                .build();

        user = User.builder()
                .userId(userId)
                .email("test@example.com")
                .phoneNumber("0901234567")
                .passwordHash("hashedpassword")
                .fullName("Test User")
                .province("Province")
                .ward("Ward")
                .address("Address")
                .role(role)
                .status(UserStatus.ACTIVE)
                .build();
    }

    @Test
    @DisplayName("getAllUsers_returnsList")
    void getAllUsers_returnsList() {
        when(userRepository.findAllByIsDeletedFalse()).thenReturn(List.of(user));
        when(userDepartmentRepository.findActiveMappingsWithDepartmentByUserIdIn(List.of(userId))).thenReturn(List.of());

        List<AdminUserResponse> result = adminUserService.getAllUsers();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getEmail()).isEqualTo("test@example.com");
    }

    @Test
    @DisplayName("getAllUsers_whenEmpty_returnsEmptyList")
    void getAllUsers_whenEmpty_returnsEmptyList() {
        when(userRepository.findAllByIsDeletedFalse()).thenReturn(List.of());

        List<AdminUserResponse> result = adminUserService.getAllUsers();

        assertThat(result).isNotNull().isEmpty();
    }

    @Test
    @DisplayName("getAllUsers_userWithoutDepartments_doesNotAccessLazyUserDepartments")
    void getAllUsers_userWithoutDepartments_doesNotAccessLazyUserDepartments() {
        User citizenSpy = spy(user);
        when(userRepository.findAllByIsDeletedFalse()).thenReturn(List.of(citizenSpy));
        when(userDepartmentRepository.findActiveMappingsWithDepartmentByUserIdIn(List.of(userId)))
                .thenReturn(List.of());

        List<AdminUserResponse> result = adminUserService.getAllUsers();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDepartmentId()).isNull();
        assertThat(result.get(0).getDepartments()).isEmpty();
        verify(citizenSpy, never()).getUserDepartments();
    }

    @Test
    @DisplayName("createUser_validRequest_returnsResponse")
    void createUser_validRequest_returnsResponse() {
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(userRequest.getPhoneNumber())).thenReturn(Optional.empty());
        when(passwordEncoder.encode(userRequest.getPassword())).thenReturn("hashedpassword");
        when(userRepository.save(any(User.class))).thenReturn(user);
        when(userDepartmentRepository.findDepartmentsByUserId(any())).thenReturn(List.of());

        AdminUserResponse result = adminUserService.createUser(userRequest);

        assertThat(result).isNotNull();
        assertThat(result.getEmail()).isEqualTo("test@example.com");
        verify(userRepository, times(1)).save(any(User.class));
    }

    @Test
    @DisplayName("createUser_staffWithDepartmentIds_syncsUserDepartments")
    void createUser_staffWithDepartmentIds_syncsUserDepartments() {
        Role staffRole = new Role(roleId, "STAFF");
        UUID deptId1 = UUID.randomUUID();
        UUID deptId2 = UUID.randomUUID();
        Department d1 = Department.builder().departmentId(deptId1).name("Phòng 1").build();
        Department d2 = Department.builder().departmentId(deptId2).name("Phòng 2").build();

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(roleId)
                .email("staff@example.com")
                .phoneNumber("0901234568")
                .password("Password@123")
                .fullName("Staff User")
                .departmentIds(List.of(deptId1, deptId2))
                .status(UserStatus.ACTIVE)
                .build();

        User staffUser = User.builder()
                .userId(userId)
                .email("staff@example.com")
                .role(staffRole)
                .status(UserStatus.ACTIVE)
                .build();

        when(roleRepository.findById(roleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse("staff@example.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0901234568")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("Password@123")).thenReturn("hashedpassword");
        when(userRepository.save(any(User.class))).thenReturn(staffUser);
        when(departmentRepository.findAllById(any())).thenReturn(List.of(d1, d2));
        when(userDepartmentRepository.findDepartmentsByUserId(userId)).thenReturn(List.of(d1, d2));

        AdminUserResponse res = adminUserService.createUser(req);

        assertThat(res).isNotNull();
        assertThat(res.getDepartments()).hasSize(2);
        verify(userDepartmentRepository, times(2)).save(any(UserDepartment.class));
    }

    @Test
    @DisplayName("createUser_adminRole_throwsException")
    void createUser_adminRole_throwsException() {
        Role adminRole = new Role(UUID.randomUUID(), "ADMIN");
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(adminRole));

        assertThatThrownBy(() -> adminUserService.createUser(userRequest))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("Cannot create user with ADMIN role");
    }

    @Test
    @DisplayName("createUser_duplicateEmail_throwsEmailAlreadyExists")
    void createUser_duplicateEmail_throwsEmailAlreadyExists() {
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> adminUserService.createUser(userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.EMAIL_ALREADY_EXISTS);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("createUser_duplicatePhone_throwsPhoneAlreadyExists")
    void createUser_duplicatePhone_throwsPhoneAlreadyExists() {
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(userRequest.getPhoneNumber())).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> adminUserService.createUser(userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.PHONE_ALREADY_EXISTS);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("createUser_roleNotFound_throwsRoleNotFound")
    void createUser_roleNotFound_throwsRoleNotFound() {
        when(roleRepository.findById(roleId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminUserService.createUser(userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.ROLE_NOT_FOUND);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("createUser_departmentNotFound_throwsDepartmentNotFound")
    void createUser_departmentNotFound_throwsDepartmentNotFound() {
        Role staffRole = new Role(roleId, "STAFF");
        UUID unknownDeptId = UUID.randomUUID();
        userRequest.setDepartmentIds(List.of(unknownDeptId));

        when(roleRepository.findById(roleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(userRequest.getPhoneNumber())).thenReturn(Optional.empty());
        when(departmentRepository.findAllById(any())).thenReturn(List.of());

        assertThatThrownBy(() -> adminUserService.createUser(userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.DEPARTMENT_NOT_FOUND);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateUser_validRequest_returnsResponse")
    void updateUser_validRequest_returnsResponse() {
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(userRequest.getPhoneNumber())).thenReturn(Optional.empty());
        when(passwordEncoder.encode(userRequest.getPassword())).thenReturn("newhashedpassword");
        when(userRepository.save(any(User.class))).thenReturn(user);

        AdminUserResponse result = adminUserService.updateUser(userId, userRequest);

        assertThat(result).isNotNull();
        assertThat(result.getEmail()).isEqualTo("test@example.com");
        verify(tokenService).revokeAllRefreshTokens(userId);
    }

    @Test
    @DisplayName("updateUser_staffDepartmentSync_updatesManagedCollectionWithoutCascadeConflict")
    void updateUser_staffDepartmentSync_success() {
        Role staffRole = new Role(roleId, "STAFF");
        user.setRole(staffRole);
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phòng Môi Trường").build();

        UUID oldDeptId = UUID.randomUUID();
        Department oldDept = Department.builder().departmentId(oldDeptId).name("Phòng Cũ").build();
        UserDepartment oldUd = UserDepartment.builder().user(user).department(oldDept).build();
        user.setUserDepartments(new ArrayList<>(List.of(oldUd)));

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(roleId)
                .email("test@example.com")
                .phoneNumber("0901234567")
                .password("NewPass@1234")
                .fullName("Test User")
                .departmentIds(List.of(deptId))
                .status(UserStatus.ACTIVE)
                .build();

        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse(req.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(req.getPhoneNumber())).thenReturn(Optional.empty());
        when(passwordEncoder.encode("NewPass@1234")).thenReturn("newhashedpassword");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(departmentRepository.findAllById(any())).thenReturn(List.of(dept));

        AdminUserResponse res = adminUserService.updateUser(userId, req);

        assertThat(res).isNotNull();
        assertThat(res.getDepartments()).hasSize(1);
        assertThat(res.getDepartments().get(0).getDepartmentId()).isEqualTo(deptId);
        assertThat(user.getUserDepartments()).hasSize(1);
        assertThat(user.getUserDepartments().get(0).getDepartment().getDepartmentId()).isEqualTo(deptId);
        verify(userDepartmentRepository, never()).delete(any());
        verify(userDepartmentRepository, never()).save(any());
        verify(tokenService).revokeAllRefreshTokens(userId);
    }

    @Test
    @DisplayName("updateUser_changeRoleToResident_clearsUserDepartmentsAndReturnsEmptyDepartments")
    void updateUser_changeRoleToResident_clearsUserDepartmentsAndReturnsEmptyDepartments() {
        UUID staffRoleId = UUID.randomUUID();
        Role staffRole = new Role(staffRoleId, "STAFF");
        user.setRole(staffRole);
        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Giao Thông").build();
        user.setUserDepartments(new ArrayList<>(List.of(
                UserDepartment.builder().user(user).department(dept).build()
        )));

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(roleId)
                .email("test@example.com")
                .phoneNumber("0901234567")
                .fullName("Test User")
                .province("Province")
                .ward("Ward")
                .address("Address")
                .status(UserStatus.ACTIVE)
                .build();

        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(req.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(req.getPhoneNumber())).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        AdminUserResponse res = adminUserService.updateUser(userId, req);

        assertThat(user.getUserDepartments()).isEmpty();
        assertThat(res.getDepartments()).isEmpty();
        assertThat(res.getDepartmentId()).isNull();
        verify(userDepartmentRepository, never()).deleteByUserUserId(any());
        verify(tokenService).revokeAllRefreshTokens(userId);
    }

    @Test
    @DisplayName("updateUser_emptyDepartmentIdsWithLegacyDepartmentId_clearsDepartments")
    void updateUser_emptyDepartmentIdsWithLegacyDepartmentId_clearsDepartments() {
        Role staffRole = new Role(roleId, "STAFF");
        user.setRole(staffRole);
        UUID oldDeptId = UUID.randomUUID();
        Department oldDept = Department.builder().departmentId(oldDeptId).name("Phòng Cũ").build();
        user.setUserDepartments(new ArrayList<>(List.of(
                UserDepartment.builder().user(user).department(oldDept).build()
        )));

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(roleId)
                .email("test@example.com")
                .phoneNumber("0901234567")
                .fullName("Test User")
                .province("Province")
                .ward("Ward")
                .address("Address")
                .departmentId(oldDeptId)
                .departmentIds(List.of())
                .status(UserStatus.ACTIVE)
                .build();

        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse(req.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(req.getPhoneNumber())).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        AdminUserResponse res = adminUserService.updateUser(userId, req);

        assertThat(user.getUserDepartments()).isEmpty();
        assertThat(res.getDepartments()).isEmpty();
        assertThat(res.getDepartmentId()).isNull();
        verify(tokenService, never()).revokeAllRefreshTokens(any());
    }

    @Test
    @DisplayName("updateUser_duplicatePhoneOfSoftDeletedUser_throwsPhoneAlreadyExists")
    void updateUser_duplicatePhoneOfSoftDeletedUser_throwsPhoneAlreadyExists() {
        User deletedUser = User.builder()
                .userId(UUID.randomUUID())
                .email("deleted@example.com")
                .phoneNumber("0909999999")
                .build();
        deletedUser.setDeleted(true);

        userRequest.setPhoneNumber("0909999999");

        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0909999999")).thenReturn(Optional.of(deletedUser));

        assertThatThrownBy(() -> adminUserService.updateUser(userId, userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.PHONE_ALREADY_EXISTS);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateUser_userWithNullRole_doesNotThrowNpeAndUpdatesSuccessfully")
    void updateUser_userWithNullRole_doesNotThrowNpeAndUpdatesSuccessfully() {
        user.setRole(null);
        userRequest.setPassword(null);

        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(userRequest.getPhoneNumber())).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        AdminUserResponse res = adminUserService.updateUser(userId, userRequest);

        assertThat(res.getRoleName()).isEqualTo("RESIDENT");
        verify(tokenService).revokeAllRefreshTokens(userId);
    }

    @Test
    @DisplayName("updateUser_adminRoleChange_throwsException")
    void updateUser_adminRoleChange_throwsException() {
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        
        Role adminRole = new Role(UUID.randomUUID(), "ADMIN");
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(adminRole));

        assertThatThrownBy(() -> adminUserService.updateUser(userId, userRequest))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("Cannot change role to ADMIN");
    }

    @Test
    @DisplayName("deleteUser_validId_setsDeletedTrue")
    void deleteUser_validId_setsDeletedTrue() {
        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Cũ").build();
        user.setUserDepartments(new ArrayList<>(List.of(
                UserDepartment.builder().user(user).department(dept).build()
        )));
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));

        adminUserService.deleteUser(userId);

        assertThat(user.isDeleted()).isTrue();
        assertThat(user.getUserDepartments()).isEmpty();
        verify(userRepository, times(1)).save(user);
        verify(userDepartmentRepository, never()).deleteByUserUserId(any());
        verify(tokenService, times(1)).revokeAllRefreshTokens(userId);
    }

    @Test
    @DisplayName("createUser_managerWithDepartmentIds_syncsUserDepartments")
    void createUser_managerWithDepartmentIds_syncsUserDepartments() {
        Role managerRole = new Role(roleId, "MANAGER");
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phòng Quản lý").build();

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(roleId)
                .email("manager@example.com")
                .phoneNumber("0901234569")
                .password("Password@123")
                .fullName("Manager User")
                .departmentIds(List.of(deptId))
                .status(UserStatus.ACTIVE)
                .build();

        User managerUser = User.builder()
                .userId(userId)
                .email("manager@example.com")
                .role(managerRole)
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.WARD)
                .status(UserStatus.ACTIVE)
                .build();
        req.setManagementLevel(com.cityfix.backend.model.enums.ManagementLevel.WARD);

        when(roleRepository.findById(roleId)).thenReturn(Optional.of(managerRole));
        when(userRepository.findByEmailAndIsDeletedFalse("manager@example.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0901234569")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("Password@123")).thenReturn("hashedpassword");
        when(userRepository.save(any(User.class))).thenReturn(managerUser);
        when(departmentRepository.findAllById(any())).thenReturn(List.of(dept));
        when(userDepartmentRepository.findDepartmentsByUserId(userId)).thenReturn(List.of(dept));

        AdminUserResponse res = adminUserService.createUser(req);

        assertThat(res).isNotNull();
        assertThat(res.getDepartments()).hasSize(1);
        assertThat(res.getManagementLevel()).isEqualTo(com.cityfix.backend.model.enums.ManagementLevel.WARD);
        verify(userDepartmentRepository, times(1)).save(any(UserDepartment.class));
    }

    @Test
    @DisplayName("createUser_managerWithoutManagementLevelOrThirdParty_throwsValidationError")
    void createUser_managerWithoutManagementLevelOrThirdParty_throwsValidationError() {
        Role managerRole = Role.builder().roleId(roleId).roleName("MANAGER").build();
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(managerRole));
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(anyString())).thenReturn(Optional.empty());

        AdminUserRequest missingLevel = AdminUserRequest.builder()
                .email("mgr-missing@cityfix.vn")
                .password("Password@123")
                .fullName("Mgr")
                .phoneNumber("0909000111")
                .roleId(roleId)
                .managementLevel(null)
                .build();
        assertThatThrownBy(() -> adminUserService.createUser(missingLevel))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);

        missingLevel.setManagementLevel(com.cityfix.backend.model.enums.ManagementLevel.THIRD_PARTY);
        assertThatThrownBy(() -> adminUserService.createUser(missingLevel))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("createUser_nonManagerWithManagementLevel_throwsValidationError")
    void createUser_nonManagerWithManagementLevel_throwsValidationError() {
        Role staffRole = Role.builder().roleId(roleId).roleName("STAFF").build();
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(anyString())).thenReturn(Optional.empty());

        AdminUserRequest staffWithLevel = AdminUserRequest.builder()
                .email("staff-level@cityfix.vn")
                .password("Password@123")
                .fullName("Staff")
                .phoneNumber("0909000222")
                .roleId(roleId)
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.WARD)
                .build();
        assertThatThrownBy(() -> adminUserService.createUser(staffWithLevel))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("createUser_wardManagerAssignedCityDepartment_throwsValidationError")
    void createUser_wardManagerAssignedCityDepartment_throwsValidationError() {
        Role managerRole = Role.builder().roleId(roleId).roleName("MANAGER").build();
        UUID cityDeptId = UUID.randomUUID();
        Department cityDept = Department.builder()
                .departmentId(cityDeptId)
                .name("Sở Giao thông TP")
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.CITY)
                .build();

        when(roleRepository.findById(roleId)).thenReturn(Optional.of(managerRole));
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(anyString())).thenReturn(Optional.empty());
        when(departmentRepository.findAllById(any())).thenReturn(List.of(cityDept));

        AdminUserRequest wardMgrWithCityDept = AdminUserRequest.builder()
                .email("ward-mgr@cityfix.vn")
                .password("Password@123")
                .fullName("Ward Mgr")
                .phoneNumber("0909000333")
                .roleId(roleId)
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.WARD)
                .departmentIds(List.of(cityDeptId))
                .build();

        assertThatThrownBy(() -> adminUserService.createUser(wardMgrWithCityDept))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("updateUser_updateStatusToBlocked_returnsUpdatedStatus")
    void updateUser_updateStatusToBlocked_returnsUpdatedStatus() {
        userRequest.setStatus(UserStatus.BLOCKED);
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber(userRequest.getPhoneNumber())).thenReturn(Optional.empty());
        when(passwordEncoder.encode(userRequest.getPassword())).thenReturn("newhashedpassword");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        AdminUserResponse result = adminUserService.updateUser(userId, userRequest);

        assertThat(result).isNotNull();
        assertThat(result.getStatus()).isEqualTo(UserStatus.BLOCKED);
        verify(tokenService).revokeAllRefreshTokens(userId);
    }

    @Test
    @DisplayName("updateUser_userNotFound_throwsAccountNotFound")
    void updateUser_userNotFound_throwsAccountNotFound() {
        UUID unknownId = UUID.randomUUID();
        when(userRepository.findByUserIdAndIsDeletedFalse(unknownId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminUserService.updateUser(unknownId, userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.ACCOUNT_NOT_FOUND);
    }

    @Test
    @DisplayName("updateUser_targetUserIsAdmin_throwsValidationError")
    void updateUser_targetUserIsAdmin_throwsValidationError() {
        user.setRole(new Role(UUID.randomUUID(), "ADMIN"));
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> adminUserService.updateUser(userId, userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("updateUser_duplicateEmailOfAnotherUser_throwsEmailAlreadyExists")
    void updateUser_duplicateEmailOfAnotherUser_throwsEmailAlreadyExists() {
        User anotherUser = User.builder().userId(UUID.randomUUID()).email(userRequest.getEmail()).build();
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse(userRequest.getEmail())).thenReturn(Optional.of(anotherUser));

        assertThatThrownBy(() -> adminUserService.updateUser(userId, userRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.EMAIL_ALREADY_EXISTS);
    }

    @Test
    @DisplayName("deleteUser_adminUser_throwsValidationError")
    void deleteUser_adminUser_throwsValidationError() {
        user.setRole(new Role(UUID.randomUUID(), "ADMIN"));
        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> adminUserService.deleteUser(userId))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("deleteUser_userNotFound_throwsAccountNotFound")
    void deleteUser_userNotFound_throwsAccountNotFound() {
        UUID unknownId = UUID.randomUUID();
        when(userRepository.findByUserIdAndIsDeletedFalse(unknownId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminUserService.deleteUser(unknownId))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.ACCOUNT_NOT_FOUND);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("createUser_weakPasswordFailsRegex_throwsValidationError")
    void createUser_weakPasswordFailsRegex_throwsValidationError() {
        AdminUserRequest weakPwdRequest = AdminUserRequest.builder()
                .roleId(roleId)
                .email("Vanc@gmail.com")
                .phoneNumber("0901234567")
                .password("weak123")
                .fullName("Van C")
                .province("TP. Hồ Chí Minh")
                .ward("Phường Bến Nghé")
                .address("123 Lê Lợi")
                .status(UserStatus.ACTIVE)
                .build();

        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse("vanc@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0901234567")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminUserService.createUser(weakPwdRequest))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.VALIDATION_ERROR);

        verify(passwordEncoder, never()).encode(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("createUser_uppercaseEmailAndStrongPassword_normalizesEmailAndEncodesPasswordOnceWithBCrypt")
    void createUser_uppercaseEmailAndStrongPassword_normalizesEmailAndEncodesPasswordOnceWithBCrypt() {
        org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder realEncoder =
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();
        String rawPassword = "StrongPass@2026";

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(roleId)
                .email("  Vanc@Gmail.COM  ")
                .phoneNumber("0909888777")
                .password(rawPassword)
                .fullName("Van C")
                .province("TP. Hồ Chí Minh")
                .ward("Phường Bến Nghé")
                .address("123 Lê Lợi")
                .status(UserStatus.ACTIVE)
                .build();

        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(userRepository.findByEmailAndIsDeletedFalse("vanc@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0909888777")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(rawPassword)).thenAnswer(inv -> realEncoder.encode(inv.getArgument(0)));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setUserId(userId);
            return u;
        });
        when(userDepartmentRepository.findDepartmentsByUserId(userId)).thenReturn(List.of());

        AdminUserResponse response = adminUserService.createUser(req);

        org.mockito.ArgumentCaptor<User> captor = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository, times(1)).save(captor.capture());
        verify(passwordEncoder, times(1)).encode(rawPassword);

        User saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("vanc@gmail.com");
        assertThat(response.getEmail()).isEqualTo("vanc@gmail.com");
        assertThat(saved.getPasswordHash()).isNotEqualTo(rawPassword);
        assertThat(realEncoder.matches(rawPassword, saved.getPasswordHash())).isTrue();
    }

    @Test
    @DisplayName("createUser_activeStaffInThirdPartyWithExistingActiveStaff_throwsConflict")
    void createUser_activeStaffInThirdPartyWithExistingActiveStaff_throwsConflict() {
        UUID staffRoleId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        Role staffRole = new Role(staffRoleId, "STAFF");
        Department thirdPartyDept = Department.builder()
                .departmentId(deptId)
                .name("Cấp nước TP")
                .managementLevel(ManagementLevel.THIRD_PARTY)
                .build();

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(staffRoleId)
                .email("staff2@water.vn")
                .phoneNumber("0902223334")
                .password("Password@123")
                .fullName("Staff 2")
                .province("TP.HCM")
                .ward("Phường 1")
                .address("123 ABC")
                .departmentId(deptId)
                .status(UserStatus.ACTIVE)
                .build();

        when(roleRepository.findById(staffRoleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse("staff2@water.vn")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0902223334")).thenReturn(Optional.empty());
        when(departmentRepository.findAllById(any())).thenReturn(List.of(thirdPartyDept));
        when(userDepartmentRepository.countActiveStaffByDepartmentId(deptId)).thenReturn(1L);

        assertThatThrownBy(() -> adminUserService.createUser(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.THIRD_PARTY_SINGLE_STAFF_LIMIT);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateUser_unblockStaffInThirdPartyWithExistingActiveStaff_throwsConflict")
    void updateUser_unblockStaffInThirdPartyWithExistingActiveStaff_throwsConflict() {
        UUID staffRoleId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        Role staffRole = new Role(staffRoleId, "STAFF");
        Department thirdPartyDept = Department.builder()
                .departmentId(deptId)
                .name("Viễn thông TP")
                .managementLevel(ManagementLevel.THIRD_PARTY)
                .build();

        User blockedStaff = User.builder()
                .userId(userId)
                .email("blocked@tel.vn")
                .phoneNumber("0901234567")
                .fullName("Blocked Staff")
                .province("TP.HCM")
                .ward("Phường 1")
                .address("123 ABC")
                .role(staffRole)
                .department(thirdPartyDept)
                .status(UserStatus.BLOCKED)
                .build();

        AdminUserRequest unblockReq = AdminUserRequest.builder()
                .roleId(staffRoleId)
                .email("blocked@tel.vn")
                .phoneNumber("0901234567")
                .fullName("Blocked Staff")
                .province("TP.HCM")
                .ward("Phường 1")
                .address("123 ABC")
                .status(UserStatus.ACTIVE)
                .build();

        when(userRepository.findByUserIdAndIsDeletedFalse(userId)).thenReturn(Optional.of(blockedStaff));
        when(roleRepository.findById(staffRoleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse("blocked@tel.vn")).thenReturn(Optional.of(blockedStaff));
        when(userRepository.findByPhoneNumber("0901234567")).thenReturn(Optional.of(blockedStaff));
        when(userDepartmentRepository.countActiveStaffByDepartmentIdExcludingUser(deptId, userId)).thenReturn(1L);

        assertThatThrownBy(() -> adminUserService.updateUser(userId, unblockReq))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.THIRD_PARTY_SINGLE_STAFF_LIMIT);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("createUser_staffWithSpecialtyIds_savesStaffSpecialties")
    void createUser_staffWithSpecialtyIds_savesStaffSpecialties() {
        UUID staffRoleId = UUID.randomUUID();
        UUID specialtyId = UUID.randomUUID();
        Role staffRole = new Role(staffRoleId, "STAFF");
        Specialty specialty = Specialty.builder().specialtyId(specialtyId).name("Cây xanh").isActive(true).build();

        AdminUserRequest req = AdminUserRequest.builder()
                .roleId(staffRoleId)
                .email("team1@cityfix.vn")
                .phoneNumber("0908889990")
                .password("Password@123")
                .fullName("Đội 1")
                .province("TP.HCM")
                .ward("Phường 1")
                .address("123 ABC")
                .specialtyIds(List.of(specialtyId))
                .status(UserStatus.ACTIVE)
                .build();

        when(roleRepository.findById(staffRoleId)).thenReturn(Optional.of(staffRole));
        when(userRepository.findByEmailAndIsDeletedFalse("team1@cityfix.vn")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0908889990")).thenReturn(Optional.empty());
        when(specialtyRepository.findBySpecialtyIdInAndIsDeletedFalse(any())).thenReturn(List.of(specialty));
        when(passwordEncoder.encode("Password@123")).thenReturn("encoded");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setUserId(userId);
            return u;
        });
        when(userDepartmentRepository.findDepartmentsByUserId(userId)).thenReturn(List.of());
        when(staffSpecialtyRepository.findActiveSpecialtiesByStaffId(userId)).thenReturn(List.of(specialty));

        AdminUserResponse res = adminUserService.createUser(req);

        assertThat(res.getSpecialties()).hasSize(1);
        assertThat(res.getSpecialties().get(0).getSpecialtyId()).isEqualTo(specialtyId);
        verify(staffSpecialtyRepository).save(any(StaffSpecialty.class));
    }
}
