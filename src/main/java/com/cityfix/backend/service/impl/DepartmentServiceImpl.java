package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.DepartmentMapper;
import com.cityfix.backend.model.dto.request.AssignDepartmentUsersRequest;
import com.cityfix.backend.model.dto.request.CreateDepartmentRequest;
import com.cityfix.backend.model.dto.request.UpdateDepartmentRequest;
import com.cityfix.backend.model.dto.response.DepartmentResponse;
import com.cityfix.backend.model.dto.response.DepartmentUserResponse;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.RoutingRule;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.StaffSpecialty;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.UserStatus;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.RoutingRuleRepository;
import com.cityfix.backend.repository.StaffSpecialtyRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.DepartmentService;
import com.cityfix.backend.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DepartmentServiceImpl implements DepartmentService {

    private final DepartmentRepository departmentRepository;
    private final UserRepository userRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final SubCategoryRepository subCategoryRepository;
    private final RoutingRuleRepository routingRuleRepository;
    private final StaffSpecialtyRepository staffSpecialtyRepository;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final DepartmentMapper departmentMapper;

    @Override
    @Transactional
    public DepartmentResponse createDepartment(CreateDepartmentRequest request) {
        String normalizedName = normalizeDepartmentName(request.name());
        if (departmentRepository.existsByNameIgnoreCaseAndIsDeletedFalse(normalizedName)) {
            throw new AppException(ErrorCode.DEPARTMENT_NAME_EXISTS);
        }

        Department department = departmentMapper.toEntity(request);
        department.setName(normalizedName);
        if (department.getManagementLevel() == null) {
            department.setManagementLevel(request.managementLevel() != null ? request.managementLevel() : ManagementLevel.WARD);
        }
        Department savedDepartment = departmentRepository.save(department);

        return departmentMapper.toResponse(savedDepartment);
    }

    @Override
    @Transactional
    public DepartmentResponse updateDepartment(UUID id, UpdateDepartmentRequest request) {
        Department department = departmentRepository.findById(id)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        boolean isReactivating = department.isDeleted() && Boolean.TRUE.equals(request.isActive());
        if (department.isDeleted() && !isReactivating) {
            throw new AppException(ErrorCode.DEPARTMENT_NOT_FOUND);
        }

        String currentNormalizedName = normalizeDepartmentNameOrNull(department.getName());
        String targetName = request.name() != null ? normalizeDepartmentName(request.name()) : currentNormalizedName;
        boolean nameChanged = targetName != null
                && (currentNormalizedName == null || !targetName.equalsIgnoreCase(currentNormalizedName));
        if ((nameChanged || isReactivating) && targetName != null) {
            if (departmentRepository.existsByNameIgnoreCaseAndDepartmentIdNotAndIsDeletedFalse(targetName, id)) {
                throw new AppException(ErrorCode.DEPARTMENT_NAME_EXISTS);
            }
        }

        if (request.managementLevel() == ManagementLevel.THIRD_PARTY
                && userDepartmentRepository.countActiveStaffByDepartmentId(id) > 1) {
            throw new AppException(ErrorCode.THIRD_PARTY_SINGLE_STAFF_LIMIT);
        }

        departmentMapper.updateEntityFromRequest(request, department);
        if (targetName != null) {
            department.setName(targetName);
        }
        if (request.managementLevel() != null) {
            department.setManagementLevel(request.managementLevel());
        } else if (department.getManagementLevel() == null) {
            department.setManagementLevel(ManagementLevel.WARD);
        }

        if (request.isActive() != null) {
            if (Boolean.FALSE.equals(request.isActive())) {
                department.setDeleted(true);
                department.setDeletedAt(LocalDateTime.now());
            } else {
                department.setDeleted(false);
                department.setDeletedAt(null);
            }
        }

        Department updatedDepartment = departmentRepository.save(department);

        return departmentMapper.toResponse(updatedDepartment);
    }

    @Override
    @Transactional(readOnly = true)
    public DepartmentResponse getDepartmentById(UUID id) {
        Department department = departmentRepository.findByDepartmentIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        enforceManagerDepartmentScope(id);

        return departmentMapper.toResponse(department);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<DepartmentResponse> getAllDepartments(Pageable pageable, Boolean activeOnly) {
        Page<Department> page;
        if (Boolean.TRUE.equals(activeOnly)) {
            page = departmentRepository.findByIsDeletedFalse(pageable);
        } else {
            page = departmentRepository.findAll(pageable);
        }

        List<Department> content = page.getContent();
        if (content.isEmpty()) {
            return page.map(departmentMapper::toResponse);
        }

        List<UUID> deptIds = content.stream()
                .map(Department::getDepartmentId)
                .filter(Objects::nonNull)
                .toList();

        Map<UUID, Integer> officerCounts = new HashMap<>();
        if (!deptIds.isEmpty()) {
            List<Object[]> rawCounts = userDepartmentRepository.countActiveOfficersByDepartmentIdIn(deptIds);
            if (rawCounts != null) {
                for (Object[] row : rawCounts) {
                    if (row != null && row.length >= 2 && row[0] instanceof UUID deptId && row[1] instanceof Number cnt) {
                        officerCounts.put(deptId, cnt.intValue());
                    }
                }
            }
        }

        return page.map(dept -> {
            int count = dept.getDepartmentId() != null ? officerCounts.getOrDefault(dept.getDepartmentId(), 0) : 0;
            DepartmentResponse resp = departmentMapper.toResponseWithOfficerCount(dept, count);
            return resp != null ? resp : departmentMapper.toResponse(dept);
        });
    }

    @Override
    @Transactional
    public void deleteDepartment(UUID id) {
        Department department = departmentRepository.findByDepartmentIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        department.setDeleted(true);
        department.setDeletedAt(LocalDateTime.now());
        departmentRepository.save(department);
    }

    @Override
    @Transactional
    public List<DepartmentUserResponse> assignUsersToDepartment(UUID departmentId, AssignDepartmentUsersRequest request) {
        Department department = departmentRepository.findByDepartmentIdAndIsDeletedFalse(departmentId)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        if (request.getUserIds() != null) {
            List<UUID> distinctUserIds = request.getUserIds().stream().distinct().toList();
            List<User> usersToAdd = new ArrayList<>();
            long newActiveStaffCount = 0;

            for (UUID userId : distinctUserIds) {
                User user = userRepository.findById(userId)
                        .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

                if (user.isDeleted()) {
                    throw new AppException(ErrorCode.ACCOUNT_NOT_FOUND);
                }

                String roleName = user.getRole() != null ? user.getRole().getRoleName().toUpperCase() : "";
                if (!"STAFF".equals(roleName) && !"MANAGER".equals(roleName)) {
                    throw new AppException(ErrorCode.INVALID_REQUEST);
                }

                if ("MANAGER".equals(roleName)
                        && department.getManagementLevel() == ManagementLevel.CITY
                        && user.getManagementLevel() != ManagementLevel.CITY) {
                    throw new AppException(
                            ErrorCode.VALIDATION_ERROR,
                            "Quản lý cấp Phường (WARD) không thể được gán vào phòng ban cấp Thành phố (CITY)"
                    );
                }

                if (!userDepartmentRepository.existsByUserUserIdAndDepartmentDepartmentId(userId, departmentId)) {
                    usersToAdd.add(user);
                    if ("STAFF".equals(roleName) && user.getStatus() == UserStatus.ACTIVE) {
                        newActiveStaffCount++;
                    }
                }
            }

            if (department.getManagementLevel() == ManagementLevel.THIRD_PARTY && newActiveStaffCount > 0) {
                long existingActiveStaffCount = userDepartmentRepository.countActiveStaffByDepartmentId(departmentId);
                if (existingActiveStaffCount + newActiveStaffCount > 1) {
                    throw new AppException(ErrorCode.THIRD_PARTY_SINGLE_STAFF_LIMIT);
                }
            }

            for (User user : usersToAdd) {
                UserDepartment mapping = UserDepartment.builder()
                        .user(user)
                        .department(department)
                        .createdAt(LocalDateTime.now())
                        .build();
                userDepartmentRepository.save(mapping);
            }
        }

        return getDepartmentUsers(departmentId);
    }

    @Override
    @Transactional
    public void removeUserFromDepartment(UUID departmentId, UUID userId) {
        departmentRepository.findByDepartmentIdAndIsDeletedFalse(departmentId)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        userDepartmentRepository.deleteByUserUserIdAndDepartmentDepartmentId(userId, departmentId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DepartmentUserResponse> getDepartmentUsers(UUID departmentId) {
        departmentRepository.findByDepartmentIdAndIsDeletedFalse(departmentId)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        enforceManagerDepartmentScope(departmentId);

        List<DepartmentUserResponse> responses = userDepartmentRepository.findDepartmentUsersWithRole(departmentId).stream()
                .map(departmentMapper::toDepartmentUserResponse)
                .filter(Objects::nonNull)
                .toList();
        enrichSpecialties(responses);
        return responses;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DepartmentUserResponse> getDepartmentStaffBySubCategoryIds(List<UUID> subCategoryIds, String province, String ward) {
        if (subCategoryIds == null || subCategoryIds.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        Set<UUID> distinctSubCategoryIds = subCategoryIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        if (distinctSubCategoryIds.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        List<SubCategory> foundSubCategories = subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(distinctSubCategoryIds);
        Map<UUID, SubCategory> subCatById = (foundSubCategories != null ? foundSubCategories : Collections.<SubCategory>emptyList())
                .stream()
                .filter(sc -> sc != null && sc.getSubCategoryId() != null)
                .collect(Collectors.toMap(SubCategory::getSubCategoryId, sc -> sc, (a, b) -> a));

        Set<UUID> categoryIds = new LinkedHashSet<>();
        for (UUID subCatId : distinctSubCategoryIds) {
            SubCategory subCategory = subCatById.get(subCatId);
            if (subCategory == null
                    || !subCategory.isActive() || subCategory.isDeleted()
                    || subCategory.getCategory() == null || subCategory.getCategory().isDeleted()) {
                throw new AppException(ErrorCode.SUBCATEGORY_NOT_FOUND);
            }
            categoryIds.add(subCategory.getCategory().getCategoryId());
        }

        List<RoutingRule> allCategoryRules = routingRuleRepository.findByCategoryCategoryIdInAndIsDeletedFalse(categoryIds);
        Map<UUID, List<RoutingRule>> rulesByCategoryId = (allCategoryRules != null ? allCategoryRules : Collections.<RoutingRule>emptyList())
                .stream()
                .filter(r -> r != null && r.getCategory() != null && r.getCategory().getCategoryId() != null)
                .collect(Collectors.groupingBy(r -> r.getCategory().getCategoryId()));

        Set<UUID> matchedDepartmentIds = categoryIds.stream()
                .flatMap(catId -> findMatchingDepartmentIdsForCategory(
                        rulesByCategoryId.getOrDefault(catId, Collections.emptyList()), province, ward).stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        Set<UUID> managerScopeDeptIds = resolveManagerScopeDepartmentIdsIfManager();
        if (managerScopeDeptIds != null) {
            matchedDepartmentIds.retainAll(managerScopeDeptIds);
        }

        if (matchedDepartmentIds.isEmpty()) {
            return Collections.emptyList();
        }

        Map<UUID, DepartmentUserResponse> staffMap = new LinkedHashMap<>();
        List<UserDepartment> allMappings = userDepartmentRepository.findDepartmentUsersWithRoleByDepartmentIdIn(matchedDepartmentIds);
        if (allMappings != null) {
            for (UserDepartment ud : allMappings) {
                if (isActiveStaffMapping(ud)) {
                    UUID userId = ud.getUser().getUserId();
                    staffMap.computeIfAbsent(userId, k -> departmentMapper.toDepartmentUserResponse(ud));
                }
            }
        }

        List<DepartmentUserResponse> responses = new ArrayList<>(staffMap.values());
        enrichSpecialties(responses);
        return responses;
    }

    private void enrichSpecialties(List<DepartmentUserResponse> responses) {
        if (responses == null || responses.isEmpty() || staffSpecialtyRepository == null) {
            return;
        }
        List<UUID> staffIds = responses.stream()
                .filter(Objects::nonNull)
                .map(DepartmentUserResponse::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (staffIds.isEmpty()) {
            return;
        }
        List<StaffSpecialty> mappings = staffSpecialtyRepository.findActiveMappingsWithSpecialtyByStaffIdIn(staffIds);
        if (mappings == null || mappings.isEmpty()) {
            return;
        }
        Map<UUID, List<SpecialtyResponse>> specialtiesByStaffId = new HashMap<>();
        for (StaffSpecialty ss : mappings) {
            if (ss != null && ss.getStaff() != null && ss.getStaff().getUserId() != null
                    && ss.getSpecialty() != null && ss.getSpecialty().isActive() && !ss.getSpecialty().isDeleted()) {
                Specialty sp = ss.getSpecialty();
                specialtiesByStaffId.computeIfAbsent(ss.getStaff().getUserId(), k -> new ArrayList<>())
                        .add(SpecialtyResponse.builder()
                                .specialtyId(sp.getSpecialtyId())
                                .name(sp.getName())
                                .description(sp.getDescription())
                                .isActive(sp.isActive())
                                .build());
            }
        }
        for (DepartmentUserResponse resp : responses) {
            if (resp != null && resp.getUserId() != null) {
                resp.setSpecialties(specialtiesByStaffId.getOrDefault(resp.getUserId(), Collections.emptyList()));
            }
        }
    }

    private String normalizeDepartmentName(String rawName) {
        String normalized = normalizeDepartmentNameOrNull(rawName);
        if (normalized == null || normalized.isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Tên phòng ban không được để trống");
        }
        return normalized;
    }

    private String normalizeDepartmentNameOrNull(String rawName) {
        if (rawName == null) {
            return null;
        }
        String normalized = rawName.trim().replaceAll("\\s+", " ");
        return normalized.isEmpty() ? null : normalized;
    }

    private void enforceManagerDepartmentScope(UUID departmentId) {
        Set<UUID> managerDeptIds = resolveManagerScopeDepartmentIdsIfManager();
        if (managerDeptIds != null && !managerDeptIds.contains(departmentId)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền truy cập phòng ban ngoài phạm vi quản lý.");
        }
    }

    /**
     * Trả về tập departmentId mà MANAGER hiện tại được quyền quản lý;
     * trả về {@code null} nếu người dùng hiện tại không phải MANAGER (VD: ADMIN hoặc chưa có SecurityContext trong test nội bộ).
     */
    private Set<UUID> resolveManagerScopeDepartmentIdsIfManager() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }

        User currentUser = resolveCurrentUser(auth);
        if (currentUser == null || isRole(currentUser, "ADMIN") || !isRole(currentUser, "MANAGER")) {
            return null;
        }

        if (managerDepartmentAccessValidator != null) {
            return managerDepartmentAccessValidator.requireManagedDepartmentIds(currentUser);
        }

        Set<UUID> deptIds = new LinkedHashSet<>();
        if (currentUser.getUserId() != null && userDepartmentRepository != null) {
            List<Department> fromDb = userDepartmentRepository.findDepartmentsByUserId(currentUser.getUserId());
            if (fromDb != null) {
                for (Department d : fromDb) {
                    if (d != null && !d.isDeleted() && d.getDepartmentId() != null) {
                        deptIds.add(d.getDepartmentId());
                    }
                }
            }
        }
        if (currentUser.getUserDepartments() != null) {
            currentUser.getUserDepartments().stream()
                    .filter(Objects::nonNull)
                    .map(UserDepartment::getDepartment)
                    .filter(d -> d != null && !d.isDeleted() && d.getDepartmentId() != null)
                    .map(Department::getDepartmentId)
                    .forEach(deptIds::add);
        }
        if (deptIds.isEmpty()) {
            throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
        }
        return deptIds;
    }

    private User resolveCurrentUser(Authentication auth) {
        Optional<User> principalOpt = SecurityUtils.getCurrentUserPrincipal();
        if (principalOpt.isPresent()) {
            return principalOpt.get();
        }
        String email = null;
        try {
            email = SecurityUtils.getCurrentUserEmail();
        } catch (AppException ignored) {
            return null;
        }
        if (email == null || email.isBlank() || userRepository == null) {
            return null;
        }
        final String resolvedEmail = email;
        return userRepository.findByEmailAndIsDeletedFalse(resolvedEmail)
                .or(() -> userRepository.findByEmail(resolvedEmail))
                .orElse(null);
    }

    private boolean isRole(User user, String expectedRole) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String actual = user.getRole().getRoleName().trim().toUpperCase();
        return expectedRole.equals(actual) || ("ROLE_" + expectedRole).equals(actual);
    }

    private boolean isActiveStaffMapping(UserDepartment ud) {
        if (ud == null || ud.getUser() == null || ud.getUser().getUserId() == null) {
            return false;
        }
        User u = ud.getUser();
        return !u.isDeleted()
                && u.getStatus() == UserStatus.ACTIVE
                && u.getRole() != null
                && "STAFF".equalsIgnoreCase(u.getRole().getRoleName());
    }

    private Set<UUID> findMatchingDepartmentIdsForCategory(List<RoutingRule> categoryRules, String province, String ward) {
        boolean hasProvince = province != null && !province.isBlank();
        boolean hasWard = ward != null && !ward.isBlank();

        String normProvince = hasProvince ? normalizeLocationName(province, "PROVINCE") : "";
        String normWard = hasWard ? normalizeLocationName(ward, "WARD") : "";

        if (categoryRules == null || categoryRules.isEmpty()) {
            return Collections.emptySet();
        }

        List<RoutingRule> validRules = categoryRules.stream()
                .filter(Objects::nonNull)
                .filter(r -> !r.isDeleted()
                        && r.getDepartment() != null
                        && !r.getDepartment().isDeleted()
                        && r.getDepartment().getDepartmentId() != null)
                .toList();

        if (validRules.isEmpty()) {
            return Collections.emptySet();
        }

        // Trường hợp 1: Không truyền cả province và ward -> lấy toàn bộ departmentId của category
        if (!hasProvince && !hasWard) {
            return validRules.stream()
                    .map(r -> r.getDepartment().getDepartmentId())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }

        // Trường hợp 2: Chỉ truyền province -> lấy tất cả departmentId có rule.province khớp normProvince
        if (hasProvince && !hasWard) {
            return validRules.stream()
                    .filter(r -> {
                        String ruleProvince = normalizeLocationName(r.getProvince(), "PROVINCE");
                        return !ruleProvince.isEmpty() && normProvince.equalsIgnoreCase(ruleProvince);
                    })
                    .map(r -> r.getDepartment().getDepartmentId())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }

        // Trường hợp 4: Chỉ truyền ward (không truyền province) -> lấy tất cả departmentId có rule.ward khớp normWard ở mọi tỉnh
        if (!hasProvince && hasWard) {
            return validRules.stream()
                    .filter(r -> {
                        String ruleWard = normalizeLocationName(r.getWard(), "WARD");
                        return !ruleWard.isEmpty() && normWard.equalsIgnoreCase(ruleWard);
                    })
                    .map(r -> r.getDepartment().getDepartmentId())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }

        // Trường hợp 3: Truyền cả province và ward -> ưu tiên khớp cả province + ward; nếu rỗng thì fallback rule cấp tỉnh (ward null/blank)
        Set<UUID> wardMatchedDeptIds = validRules.stream()
                .filter(r -> {
                    String ruleProvince = normalizeLocationName(r.getProvince(), "PROVINCE");
                    String ruleWard = normalizeLocationName(r.getWard(), "WARD");
                    return !ruleProvince.isEmpty() && !ruleWard.isEmpty()
                            && normProvince.equalsIgnoreCase(ruleProvince)
                            && normWard.equalsIgnoreCase(ruleWard);
                })
                .map(r -> r.getDepartment().getDepartmentId())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        if (!wardMatchedDeptIds.isEmpty()) {
            return wardMatchedDeptIds;
        }

        return validRules.stream()
                .filter(r -> r.getWard() == null || r.getWard().isBlank())
                .filter(r -> {
                    String ruleProvince = normalizeLocationName(r.getProvince(), "PROVINCE");
                    return !ruleProvince.isEmpty() && normProvince.equalsIgnoreCase(ruleProvince);
                })
                .map(r -> r.getDepartment().getDepartmentId())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private String normalizeLocationName(String rawName, String type) {
        if (rawName == null) {
            return "";
        }
        String cleaned = rawName.trim().replaceAll("\\s+", " ");
        if (cleaned.isEmpty()) {
            return "";
        }
        if ("PROVINCE".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(thành\\s+phố|tp\\.|tp|tỉnh)\\s*", "").trim();
            if ("HCM".equalsIgnoreCase(cleaned) || "TPHCM".equalsIgnoreCase(cleaned)) {
                cleaned = "Hồ Chí Minh";
            }
        } else if ("WARD".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*)", "").trim();
        }
        return cleaned.replaceAll("\\s+", " ").trim().toLowerCase();
    }
}
