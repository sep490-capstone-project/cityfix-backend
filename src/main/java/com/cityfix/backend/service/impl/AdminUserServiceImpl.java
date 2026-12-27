package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.AdminUserMapper;
import com.cityfix.backend.model.dto.request.AdminUserRequest;
import com.cityfix.backend.model.dto.response.AdminUserResponse;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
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
import com.cityfix.backend.service.AdminUserService;
import com.cityfix.backend.service.TokenService;
import com.cityfix.backend.util.ValidationPatterns;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminUserServiceImpl implements AdminUserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final DepartmentRepository departmentRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final SpecialtyRepository specialtyRepository;
    private final StaffSpecialtyRepository staffSpecialtyRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final AdminUserMapper adminUserMapper;

    @Override
    @Transactional(readOnly = true)
    public List<AdminUserResponse> getAllUsers() {
        List<User> users = userRepository.findAllByIsDeletedFalse();
        if (users == null || users.isEmpty()) {
            return Collections.emptyList();
        }
        List<UUID> userIds = users.stream()
                .map(User::getUserId)
                .filter(Objects::nonNull)
                .toList();

        Map<UUID, List<Department>> deptsByUserId = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<UserDepartment> mappings = userDepartmentRepository.findActiveMappingsWithDepartmentByUserIdIn(userIds);
            if (mappings != null) {
                for (UserDepartment ud : mappings) {
                    if (ud != null && ud.getUser() != null && ud.getUser().getUserId() != null
                            && ud.getDepartment() != null && !ud.getDepartment().isDeleted()) {
                        deptsByUserId.computeIfAbsent(ud.getUser().getUserId(), k -> new ArrayList<>())
                                .add(ud.getDepartment());
                    }
                }
            }
        }

        Map<UUID, List<SpecialtyResponse>> specialtiesByUserId = loadSpecialtiesByStaffIds(userIds);

        return users.stream()
                .map(u -> mapToResponse(
                        u,
                        deptsByUserId.getOrDefault(u.getUserId(), Collections.emptyList()),
                        specialtiesByUserId.getOrDefault(u.getUserId(), Collections.emptyList()),
                        false
                ))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public AdminUserResponse createUser(AdminUserRequest request) {
        Role role = roleRepository.findById(request.getRoleId())
                .orElseThrow(() -> new AppException(ErrorCode.ROLE_NOT_FOUND));

        if ("ADMIN".equalsIgnoreCase(role.getRoleName())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Cannot create user with ADMIN role through this API");
        }

        String normalizedEmail = normalizeEmail(request.getEmail());

        userRepository.findByEmailAndIsDeletedFalse(normalizedEmail).ifPresent(existing -> {
            throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        });

        userRepository.findByPhoneNumber(request.getPhoneNumber()).ifPresent(existing -> {
            throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
        });

        List<Department> departments = resolveDepartments(request.getDepartmentId(), request.getDepartmentIds());
        UserStatus targetStatus = request.getStatus() != null ? request.getStatus() : UserStatus.ACTIVE;

        ManagementLevel resolvedManagerLevel = validateAndResolveManagementLevel(role, request.getManagementLevel(), departments);

        if (isStaff(role) && targetStatus == UserStatus.ACTIVE) {
            validateThirdPartySingleActiveStaff(departments, null);
        }

        List<Specialty> resolvedSpecialties = (isStaff(role) && request.getSpecialtyIds() != null)
                ? resolveActiveSpecialties(request.getSpecialtyIds())
                : Collections.emptyList();

        if (request.getPassword() == null || request.getPassword().isBlank()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Password is required for creating a new user");
        }
        if (!request.getPassword().matches(ValidationPatterns.PASSWORD_REGEX)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, ValidationPatterns.PASSWORD_MESSAGE);
        }

        User user = User.builder()
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .fullName(request.getFullName())
                .phoneNumber(request.getPhoneNumber())
                .province(request.getProvince())
                .ward(request.getWard())
                .address(request.getAddress())
                .role(role)
                .managementLevel(resolvedManagerLevel)
                .isAvailable(request.getIsAvailable() != null ? request.getIsAvailable() : Boolean.TRUE)
                .status(targetStatus)
                .build();

        User savedUser = userRepository.save(user);

        // Đồng bộ N-N vào bảng user_department nếu role là STAFF hoặc MANAGER
        if (isStaffOrManager(role)) {
            for (Department dept : departments) {
                UserDepartment ud = UserDepartment.builder()
                        .user(savedUser)
                        .department(dept)
                        .build();
                userDepartmentRepository.save(ud);
            }
        }

        if (isStaff(role) && !resolvedSpecialties.isEmpty() && staffSpecialtyRepository != null) {
            for (Specialty sp : resolvedSpecialties) {
                staffSpecialtyRepository.save(StaffSpecialty.builder()
                        .staff(savedUser)
                        .specialty(sp)
                        .build());
            }
        }

        return mapToResponse(savedUser);
    }

    @Override
    @Transactional
    public AdminUserResponse updateUser(UUID id, AdminUserRequest request) {
        User user = userRepository.findByUserIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getRoleName())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Cannot update an ADMIN user");
        }

        Role newRole = roleRepository.findById(request.getRoleId())
                .orElseThrow(() -> new AppException(ErrorCode.ROLE_NOT_FOUND));

        if ("ADMIN".equalsIgnoreCase(newRole.getRoleName())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Cannot change role to ADMIN");
        }

        String normalizedEmail = normalizeEmail(request.getEmail());

        userRepository.findByEmailAndIsDeletedFalse(normalizedEmail).ifPresent(existing -> {
            if (!existing.getUserId().equals(id)) {
                throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
            }
        });

        userRepository.findByPhoneNumber(request.getPhoneNumber()).ifPresent(existing -> {
            if (!existing.getUserId().equals(id)) {
                throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
            }
        });

        String oldEmail = normalizeEmail(user.getEmail());
        boolean emailChanged = !Objects.equals(oldEmail, normalizedEmail);
        UUID oldRoleId = user.getRole() != null ? user.getRole().getRoleId() : null;
        String oldRoleName = user.getRole() != null ? user.getRole().getRoleName() : null;
        boolean roleChanged = !Objects.equals(oldRoleId, newRole.getRoleId())
                || (oldRoleName != null && !oldRoleName.equalsIgnoreCase(newRole.getRoleName()));
        boolean blockedNow = request.getStatus() == UserStatus.BLOCKED && user.getStatus() != UserStatus.BLOCKED;
        boolean passwordChanged = request.getPassword() != null && !request.getPassword().isBlank();

        if (!Objects.equals(user.getEmail(), normalizedEmail)) {
            user.setEmail(normalizedEmail);
        }

        user.setFullName(request.getFullName());
        user.setPhoneNumber(request.getPhoneNumber());
        user.setProvince(request.getProvince());
        user.setWard(request.getWard());
        user.setAddress(request.getAddress());
        user.setRole(newRole);

        // Xử lý đồng bộ phòng ban N-N trực tiếp trên managed collection để tương thích CascadeType.ALL + orphanRemoval
        UserStatus targetStatus = request.getStatus() != null ? request.getStatus() : user.getStatus();
        List<Department> effectiveDepartments = Collections.emptyList();
        if (!isStaffOrManager(newRole)) {
            // Nếu đổi role sang RESIDENT, gỡ bỏ toàn bộ liên kết phòng ban
            if (user.getUserDepartments() != null) {
                user.getUserDepartments().clear();
            }
        } else {
            boolean hasDeptInput = request.getDepartmentIds() != null || request.getDepartmentId() != null;
            if (hasDeptInput) {
                effectiveDepartments = resolveDepartments(request.getDepartmentId(), request.getDepartmentIds());
            } else {
                effectiveDepartments = extractActiveDepartments(user);
                if (effectiveDepartments.isEmpty() && userDepartmentRepository != null) {
                    List<Department> fromDb = userDepartmentRepository.findDepartmentsByUserId(id);
                    if (fromDb != null) {
                        effectiveDepartments = fromDb;
                    }
                }
            }

            if (isStaff(newRole) && targetStatus == UserStatus.ACTIVE) {
                validateThirdPartySingleActiveStaff(effectiveDepartments, id);
            }

            if (hasDeptInput) {
                syncUserDepartments(user, effectiveDepartments);
            }
        }

        ManagementLevel resolvedManagerLevel = validateAndResolveManagementLevel(newRole, request.getManagementLevel(), effectiveDepartments);
        user.setManagementLevel(resolvedManagerLevel);

        if (request.getIsAvailable() != null) {
            user.setIsAvailable(request.getIsAvailable());
        }

        if (request.getStatus() != null) {
            user.setStatus(request.getStatus());
        }

        List<Specialty> targetSpecialties = null;
        if (!isStaff(newRole)) {
            if (staffSpecialtyRepository != null) {
                staffSpecialtyRepository.deleteByStaffUserId(id);
            }
        } else if (request.getSpecialtyIds() != null) {
            targetSpecialties = resolveActiveSpecialties(request.getSpecialtyIds());
        }

        if (passwordChanged) {
            if (!request.getPassword().matches(ValidationPatterns.PASSWORD_REGEX)) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, ValidationPatterns.PASSWORD_MESSAGE);
            }
            user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        }

        User updatedUser = userRepository.save(user);

        if (isStaff(newRole) && targetSpecialties != null && staffSpecialtyRepository != null) {
            staffSpecialtyRepository.deleteByStaffUserId(updatedUser.getUserId());
            for (Specialty sp : targetSpecialties) {
                staffSpecialtyRepository.save(StaffSpecialty.builder()
                        .staff(updatedUser)
                        .specialty(sp)
                        .build());
            }
        }

        if ((emailChanged || passwordChanged || roleChanged || blockedNow) && tokenService != null) {
            tokenService.revokeAllRefreshTokens(user.getUserId());
        }

        List<SpecialtyResponse> specialtyResponses = targetSpecialties != null
                ? toSpecialtyResponses(targetSpecialties)
                : loadSpecialtiesForStaff(updatedUser.getUserId());

        return mapToResponse(updatedUser, extractActiveDepartments(updatedUser), specialtyResponses, false);
    }

    @Override
    @Transactional
    public void deleteUser(UUID id) {
        User user = userRepository.findByUserIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getRoleName())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Cannot delete an ADMIN user");
        }

        // Xóa liên kết user_department thông qua managed collection (orphanRemoval = true)
        if (user.getUserDepartments() != null) {
            user.getUserDepartments().clear();
        }
        if (staffSpecialtyRepository != null) {
            staffSpecialtyRepository.deleteByStaffUserId(id);
        }

        user.setDeleted(true);
        user.setDeletedAt(LocalDateTime.now());
        userRepository.save(user);

        if (tokenService != null) {
            tokenService.revokeAllRefreshTokens(id);
        }
    }

    private String normalizeEmail(String rawEmail) {
        return rawEmail == null ? null : rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    private List<Department> resolveDepartments(UUID singleDeptId, List<UUID> multiDeptIds) {
        Set<UUID> targetIds = new LinkedHashSet<>();
        if (multiDeptIds != null) {
            targetIds.addAll(multiDeptIds);
        } else if (singleDeptId != null) {
            targetIds.add(singleDeptId);
        }

        if (targetIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<Department> departments = departmentRepository.findAllById(targetIds).stream()
                .filter(d -> !d.isDeleted())
                .collect(Collectors.toList());

        if (departments.size() != targetIds.size()) {
            throw new AppException(ErrorCode.DEPARTMENT_NOT_FOUND);
        }
        return departments;
    }

    private boolean isManager(Role role) {
        if (role == null || role.getRoleName() == null) return false;
        String r = role.getRoleName().toUpperCase();
        return "MANAGER".equals(r) || "ROLE_MANAGER".equals(r);
    }

    private ManagementLevel validateAndResolveManagementLevel(
            Role role,
            ManagementLevel requestedLevel,
            List<Department> departments
    ) {
        if (isManager(role)) {
            if (requestedLevel == null
                    || (requestedLevel != ManagementLevel.WARD && requestedLevel != ManagementLevel.CITY)) {
                throw new AppException(
                        ErrorCode.VALIDATION_ERROR,
                        "Tài khoản vai trò MANAGER bắt buộc phải cấu hình managementLevel là WARD hoặc CITY"
                );
            }
            if (requestedLevel == ManagementLevel.WARD && departments != null) {
                boolean hasCityDept = departments.stream()
                        .filter(Objects::nonNull)
                        .anyMatch(d -> d.getManagementLevel() == ManagementLevel.CITY);
                if (hasCityDept) {
                    throw new AppException(
                            ErrorCode.VALIDATION_ERROR,
                            "Quản lý cấp Phường (WARD) không thể được gán vào phòng ban cấp Thành phố (CITY)"
                    );
                }
            }
            return requestedLevel;
        }
        if (requestedLevel != null) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Chỉ tài khoản vai trò MANAGER mới được phép truyền managementLevel"
            );
        }
        return null;
    }

    private boolean isStaff(Role role) {
        if (role == null || role.getRoleName() == null) return false;
        String r = role.getRoleName().toUpperCase();
        return "STAFF".equals(r) || "ROLE_STAFF".equals(r);
    }

    private boolean isStaffOrManager(Role role) {
        if (role == null || role.getRoleName() == null) return false;
        String r = role.getRoleName().toUpperCase();
        return "STAFF".equals(r) || "ROLE_STAFF".equals(r) || "MANAGER".equals(r) || "ROLE_MANAGER".equals(r);
    }

    private void validateThirdPartySingleActiveStaff(List<Department> departments, UUID excludeUserId) {
        if (departments == null || departments.isEmpty() || userDepartmentRepository == null) {
            return;
        }
        for (Department dept : departments) {
            if (dept != null && dept.getDepartmentId() != null && dept.getManagementLevel() == ManagementLevel.THIRD_PARTY) {
                long existingActiveStaff = excludeUserId == null
                        ? userDepartmentRepository.countActiveStaffByDepartmentId(dept.getDepartmentId())
                        : userDepartmentRepository.countActiveStaffByDepartmentIdExcludingUser(dept.getDepartmentId(), excludeUserId);
                if (existingActiveStaff >= 1) {
                    throw new AppException(ErrorCode.THIRD_PARTY_SINGLE_STAFF_LIMIT);
                }
            }
        }
    }

    private List<Specialty> resolveActiveSpecialties(List<UUID> specialtyIds) {
        if (specialtyIds == null || specialtyIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<UUID> distinctIds = new LinkedHashSet<>(specialtyIds);
        if (specialtyRepository == null) {
            throw new AppException(ErrorCode.SPECIALTY_NOT_FOUND);
        }
        List<Specialty> found = specialtyRepository.findBySpecialtyIdInAndIsDeletedFalse(distinctIds).stream()
                .filter(sp -> sp != null && sp.isActive() && !sp.isDeleted())
                .toList();
        if (found.size() != distinctIds.size()) {
            throw new AppException(ErrorCode.SPECIALTY_NOT_FOUND);
        }
        return found;
    }

    private List<SpecialtyResponse> loadSpecialtiesForStaff(UUID userId) {
        if (userId == null || staffSpecialtyRepository == null) {
            return Collections.emptyList();
        }
        List<Specialty> specialties = staffSpecialtyRepository.findActiveSpecialtiesByStaffId(userId);
        return toSpecialtyResponses(specialties);
    }

    private Map<UUID, List<SpecialtyResponse>> loadSpecialtiesByStaffIds(List<UUID> userIds) {
        Map<UUID, List<SpecialtyResponse>> result = new HashMap<>();
        if (userIds == null || userIds.isEmpty() || staffSpecialtyRepository == null) {
            return result;
        }
        List<StaffSpecialty> mappings = staffSpecialtyRepository.findActiveMappingsWithSpecialtyByStaffIdIn(userIds);
        if (mappings != null) {
            for (StaffSpecialty ss : mappings) {
                if (ss != null && ss.getStaff() != null && ss.getStaff().getUserId() != null
                        && ss.getSpecialty() != null && ss.getSpecialty().isActive() && !ss.getSpecialty().isDeleted()) {
                    Specialty sp = ss.getSpecialty();
                    result.computeIfAbsent(ss.getStaff().getUserId(), k -> new ArrayList<>())
                            .add(SpecialtyResponse.builder()
                                    .specialtyId(sp.getSpecialtyId())
                                    .name(sp.getName())
                                    .description(sp.getDescription())
                                    .isActive(sp.isActive())
                                    .build());
                }
            }
        }
        return result;
    }

    private List<SpecialtyResponse> toSpecialtyResponses(List<Specialty> specialties) {
        return resolveMapper().toSpecialtyResponses(specialties);
    }

    private void syncUserDepartments(User user, List<Department> targetDepartments) {
        if (user.getUserDepartments() == null) {
            user.setUserDepartments(new ArrayList<>());
        }

        Set<UUID> targetIds = targetDepartments.stream()
                .map(Department::getDepartmentId)
                .collect(Collectors.toSet());

        // Xóa các liên kết không còn được chọn (orphanRemoval sẽ tự DELETE trong DB)
        user.getUserDepartments().removeIf(ud ->
                ud == null
                        || ud.getDepartment() == null
                        || !targetIds.contains(ud.getDepartment().getDepartmentId())
        );

        Set<UUID> existingIds = user.getUserDepartments().stream()
                .filter(ud -> ud != null && ud.getDepartment() != null)
                .map(ud -> ud.getDepartment().getDepartmentId())
                .collect(Collectors.toSet());

        // Thêm các liên kết mới (CascadeType.ALL sẽ tự INSERT trong DB)
        for (Department dept : targetDepartments) {
            if (!existingIds.contains(dept.getDepartmentId())) {
                UserDepartment ud = UserDepartment.builder()
                        .user(user)
                        .department(dept)
                        .build();
                user.getUserDepartments().add(ud);
            }
        }
    }

    private List<Department> extractActiveDepartments(User user) {
        if (user == null || user.getUserDepartments() == null) {
            return Collections.emptyList();
        }
        return user.getUserDepartments().stream()
                .filter(ud -> ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted())
                .map(UserDepartment::getDepartment)
                .collect(Collectors.toList());
    }

    private AdminUserResponse mapToResponse(User user) {
        List<Department> userDepts = userDepartmentRepository.findDepartmentsByUserId(user.getUserId());
        List<SpecialtyResponse> specialties = loadSpecialtiesForStaff(user.getUserId());
        return mapToResponse(user, userDepts, specialties, false);
    }

    private AdminUserMapper resolveMapper() {
        return adminUserMapper != null
                ? adminUserMapper
                : org.mapstruct.factory.Mappers.getMapper(AdminUserMapper.class);
    }

    private AdminUserResponse mapToResponse(User user, List<Department> preloadedDepts, List<SpecialtyResponse> specialties, boolean allowLazyFallback) {
        List<Department> userDepts = preloadedDepts;
        if (allowLazyFallback && (userDepts == null || userDepts.isEmpty()) && user.getUserDepartments() != null) {
            try {
                userDepts = user.getUserDepartments().stream()
                        .filter(ud -> ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted())
                        .map(UserDepartment::getDepartment)
                        .toList();
            } catch (Exception ignored) {
                userDepts = Collections.emptyList();
            }
        }
        return resolveMapper().toAdminUserResponse(user, userDepts, specialties);
    }
}
