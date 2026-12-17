package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.SpecialtyMapper;
import com.cityfix.backend.model.dto.request.UpdateStaffAvailabilityRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffLocationRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffSpecialtiesRequest;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.dto.response.StaffDispatchProfileResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.StaffSpecialty;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.repository.StaffSpecialtyRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.impl.ManagerDepartmentAccessValidator;
import com.cityfix.backend.service.impl.StaffManagementServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StaffManagementServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private SpecialtyRepository specialtyRepository;

    @Mock
    private StaffSpecialtyRepository staffSpecialtyRepository;

    @Mock
    private UserDepartmentRepository userDepartmentRepository;

    @Mock
    private ManagerDepartmentAccessValidator managerDepartmentAccessValidator;

    @Mock
    private SpecialtyMapper specialtyMapper;

    @InjectMocks
    private StaffManagementServiceImpl staffManagementService;

    private UUID adminId;
    private UUID managerId;
    private UUID staffId;
    private UUID deptId;
    private UUID otherDeptId;
    private UUID specialtyId;

    private User adminUser;
    private User managerUser;
    private User staffUser;
    private Department department;
    private Specialty specialty;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        adminId = UUID.randomUUID();
        managerId = UUID.randomUUID();
        staffId = UUID.randomUUID();
        deptId = UUID.randomUUID();
        otherDeptId = UUID.randomUUID();
        specialtyId = UUID.randomUUID();

        department = Department.builder().departmentId(deptId).name("Phường Bến Nghé").build();

        adminUser = User.builder()
                .userId(adminId)
                .email("admin@cityfix.vn")
                .fullName("Admin")
                .role(new Role(UUID.randomUUID(), "ADMIN"))
                .build();

        managerUser = User.builder()
                .userId(managerId)
                .email("manager@cityfix.vn")
                .fullName("Manager")
                .role(new Role(UUID.randomUUID(), "MANAGER"))
                .build();

        staffUser = User.builder()
                .userId(staffId)
                .email("staff@cityfix.vn")
                .fullName("Đội Cây Xanh 1")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .isAvailable(true)
                .completedTasksCount(4)
                .build();

        specialty = Specialty.builder()
                .specialtyId(specialtyId)
                .name("Cưa cắt cây xanh")
                .isActive(true)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mockAuthenticatedEmail(String email) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList())
        );
        SecurityContextHolder.setContext(context);
    }

    @Test
    @DisplayName("updateStaffSpecialties_asAdmin_replacesSpecialtiesSuccessfully")
    void updateStaffSpecialties_asAdmin_replacesSpecialtiesSuccessfully() {
        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(specialtyRepository.findBySpecialtyIdInAndIsDeletedFalse(Set.of(specialtyId))).thenReturn(List.of(specialty));
        when(specialtyMapper.toResponseList(List.of(specialty))).thenReturn(List.of(
                SpecialtyResponse.builder().specialtyId(specialtyId).name("Cưa cắt cây xanh").isActive(true).build()
        ));

        StaffDispatchProfileResponse response = staffManagementService.updateStaffSpecialties(
                staffId, UpdateStaffSpecialtiesRequest.builder().specialtyIds(List.of(specialtyId)).build()
        );

        assertThat(response.getUserId()).isEqualTo(staffId);
        assertThat(response.getSpecialties()).hasSize(1);
        verify(staffSpecialtyRepository).deleteByStaffUserId(staffId);
        verify(staffSpecialtyRepository).save(any(StaffSpecialty.class));
    }

    @Test
    @DisplayName("updateStaffSpecialties_asManagerDifferentDepartment_throwsForbidden")
    void updateStaffSpecialties_asManagerDifferentDepartment_throwsForbidden() {
        mockAuthenticatedEmail(managerUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(managerUser.getEmail())).thenReturn(Optional.of(managerUser));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(managerDepartmentAccessValidator.requireManagedDepartmentIds(managerUser)).thenReturn(Set.of(otherDeptId));
        when(userDepartmentRepository.findDepartmentsByUserId(staffId)).thenReturn(List.of(department));

        assertThatThrownBy(() -> staffManagementService.updateStaffSpecialties(
                staffId, UpdateStaffSpecialtiesRequest.builder().specialtyIds(List.of(specialtyId)).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(staffSpecialtyRepository, never()).deleteByStaffUserId(any());
    }

    @Test
    @DisplayName("updateStaffSpecialties_targetNotStaff_throwsUserNotStaff")
    void updateStaffSpecialties_targetNotStaff_throwsUserNotStaff() {
        User resident = User.builder()
                .userId(staffId)
                .email("resident@cityfix.vn")
                .role(new Role(UUID.randomUUID(), "RESIDENT"))
                .build();
        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(resident));

        assertThatThrownBy(() -> staffManagementService.updateStaffSpecialties(
                staffId, UpdateStaffSpecialtiesRequest.builder().specialtyIds(List.of(specialtyId)).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USER_NOT_STAFF);
    }

    @Test
    @DisplayName("updateStaffSpecialties_missingSpecialty_throwsSpecialtyNotFound")
    void updateStaffSpecialties_missingSpecialty_throwsSpecialtyNotFound() {
        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(specialtyRepository.findBySpecialtyIdInAndIsDeletedFalse(Set.of(specialtyId))).thenReturn(Collections.emptyList());

        assertThatThrownBy(() -> staffManagementService.updateStaffSpecialties(
                staffId, UpdateStaffSpecialtiesRequest.builder().specialtyIds(List.of(specialtyId)).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SPECIALTY_NOT_FOUND);
    }

    @Test
    @DisplayName("updateStaffAvailability_asManagerSameDepartment_updatesIsAvailable")
    void updateStaffAvailability_asManagerSameDepartment_updatesIsAvailable() {
        mockAuthenticatedEmail(managerUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(managerUser.getEmail())).thenReturn(Optional.of(managerUser));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(managerDepartmentAccessValidator.requireManagedDepartmentIds(managerUser)).thenReturn(Set.of(deptId));
        when(userDepartmentRepository.findDepartmentsByUserId(staffId)).thenReturn(List.of(department));
        when(userRepository.save(staffUser)).thenReturn(staffUser);
        when(staffSpecialtyRepository.findActiveSpecialtiesByStaffId(staffId)).thenReturn(Collections.emptyList());
        when(specialtyMapper.toResponseList(Collections.emptyList())).thenReturn(Collections.emptyList());

        StaffDispatchProfileResponse response = staffManagementService.updateStaffAvailability(
                staffId, UpdateStaffAvailabilityRequest.builder().isAvailable(false).build()
        );

        assertThat(response.getIsAvailable()).isFalse();
        assertThat(staffUser.getIsAvailable()).isFalse();
        verify(userRepository).save(staffUser);
    }

    @Test
    @DisplayName("updateStaffAvailability_asStaff_throwsForbidden")
    void updateStaffAvailability_asStaff_throwsForbidden() {
        mockAuthenticatedEmail(staffUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(staffUser.getEmail())).thenReturn(Optional.of(staffUser));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));

        assertThatThrownBy(() -> staffManagementService.updateStaffAvailability(
                staffId, UpdateStaffAvailabilityRequest.builder().isAvailable(false).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateMyLocation_asStaff_savesPointWithSrid4326")
    void updateMyLocation_asStaff_savesPointWithSrid4326() {
        mockAuthenticatedEmail(staffUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(staffUser.getEmail())).thenReturn(Optional.of(staffUser));
        when(userRepository.save(staffUser)).thenReturn(staffUser);
        when(staffSpecialtyRepository.findActiveSpecialtiesByStaffId(staffId)).thenReturn(Collections.emptyList());
        when(specialtyMapper.toResponseList(Collections.emptyList())).thenReturn(Collections.emptyList());

        StaffDispatchProfileResponse response = staffManagementService.updateMyLocation(
                UpdateStaffLocationRequest.builder().latitude(10.7769).longitude(106.7009).build()
        );

        assertThat(staffUser.getLastLoginLocation()).isNotNull();
        assertThat(staffUser.getLastLoginLocation().getSRID()).isEqualTo(4326);
        assertThat(staffUser.getLastLoginLocation().getY()).isEqualTo(10.7769);
        assertThat(staffUser.getLastLoginLocation().getX()).isEqualTo(106.7009);
        assertThat(response.getLastLoginLatitude()).isEqualTo(10.7769);
        assertThat(response.getLastLoginLongitude()).isEqualTo(106.7009);
    }
}
