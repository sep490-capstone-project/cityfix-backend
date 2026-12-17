package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.SpecialtyMapper;
import com.cityfix.backend.model.dto.request.UpdateStaffAvailabilityRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffLocationRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffSpecialtiesRequest;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.dto.response.StaffDispatchProfileResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.StaffSpecialty;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.repository.StaffSpecialtyRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.StaffManagementService;
import com.cityfix.backend.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StaffManagementServiceImpl implements StaffManagementService {

    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory(new PrecisionModel(), 4326);

    private final UserRepository userRepository;
    private final SpecialtyRepository specialtyRepository;
    private final StaffSpecialtyRepository staffSpecialtyRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final SpecialtyMapper specialtyMapper;

    @Override
    @Transactional(readOnly = true)
    public StaffDispatchProfileResponse getStaffDispatchProfile(UUID staffId) {
        User currentUser = getCurrentUser();
        User targetStaff = resolveStaffUser(staffId);
        validateViewPermission(currentUser, targetStaff);

        List<Specialty> specialties = staffSpecialtyRepository.findActiveSpecialtiesByStaffId(staffId);
        return toResponse(targetStaff, specialties);
    }

    @Override
    @Transactional
    public StaffDispatchProfileResponse updateStaffSpecialties(UUID staffId, UpdateStaffSpecialtiesRequest request) {
        User currentUser = getCurrentUser();
        User targetStaff = resolveStaffUser(staffId);
        validateManagePermission(currentUser, targetStaff);

        Set<UUID> distinctIds = request.getSpecialtyIds() == null
                ? Collections.emptySet()
                : request.getSpecialtyIds().stream()
                        .filter(Objects::nonNull)
                        .collect(Collectors.toCollection(LinkedHashSet::new));

        List<Specialty> resolvedSpecialties = Collections.emptyList();
        if (!distinctIds.isEmpty()) {
            resolvedSpecialties = specialtyRepository.findBySpecialtyIdInAndIsDeletedFalse(distinctIds).stream()
                    .filter(sp -> sp != null && sp.isActive() && !sp.isDeleted())
                    .toList();
            if (resolvedSpecialties.size() != distinctIds.size()) {
                throw new AppException(ErrorCode.SPECIALTY_NOT_FOUND);
            }
        }

        staffSpecialtyRepository.deleteByStaffUserId(staffId);
        for (Specialty specialty : resolvedSpecialties) {
            staffSpecialtyRepository.save(StaffSpecialty.builder()
                    .staff(targetStaff)
                    .specialty(specialty)
                    .build());
        }

        return toResponse(targetStaff, resolvedSpecialties);
    }

    @Override
    @Transactional
    public StaffDispatchProfileResponse updateStaffAvailability(UUID staffId, UpdateStaffAvailabilityRequest request) {
        User currentUser = getCurrentUser();
        User targetStaff = resolveStaffUser(staffId);
        validateManagePermission(currentUser, targetStaff);

        targetStaff.setIsAvailable(request.getIsAvailable());
        User saved = userRepository.save(targetStaff);

        List<Specialty> specialties = staffSpecialtyRepository.findActiveSpecialtiesByStaffId(staffId);
        return toResponse(saved, specialties);
    }

    @Override
    @Transactional
    public StaffDispatchProfileResponse updateMyLocation(UpdateStaffLocationRequest request) {
        User currentUser = getCurrentUser();
        if (!isRole(currentUser, "STAFF")) {
            throw new AppException(ErrorCode.FORBIDDEN, "Chỉ tài khoản STAFF mới được cập nhật vị trí đội thi công");
        }

        Point point = GEOMETRY_FACTORY.createPoint(new Coordinate(request.getLongitude(), request.getLatitude()));
        point.setSRID(4326);
        currentUser.setLastLoginLocation(point);
        User saved = userRepository.save(currentUser);

        List<Specialty> specialties = staffSpecialtyRepository.findActiveSpecialtiesByStaffId(saved.getUserId());
        return toResponse(saved, specialties);
    }

    private User getCurrentUser() {
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private User resolveStaffUser(UUID staffId) {
        User user = userRepository.findByUserIdAndIsDeletedFalse(staffId)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
        if (!isRole(user, "STAFF")) {
            throw new AppException(ErrorCode.USER_NOT_STAFF);
        }
        return user;
    }

    private void validateManagePermission(User currentUser, User targetStaff) {
        if (isRole(currentUser, "ADMIN")) {
            return;
        }
        if (isRole(currentUser, "MANAGER")) {
            Set<UUID> managerDeptIds = managerDepartmentAccessValidator.requireManagedDepartmentIds(currentUser);
            Set<UUID> staffDeptIds = resolveDepartmentIds(targetStaff);
            boolean sharesDepartment = staffDeptIds.stream().anyMatch(managerDeptIds::contains);
            if (!sharesDepartment) {
                throw new AppException(ErrorCode.FORBIDDEN, "Nhân viên không thuộc phòng ban bạn quản lý");
            }
            return;
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    private void validateViewPermission(User currentUser, User targetStaff) {
        if (isRole(currentUser, "STAFF")) {
            if (!Objects.equals(currentUser.getUserId(), targetStaff.getUserId())) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
            return;
        }
        validateManagePermission(currentUser, targetStaff);
    }

    private Set<UUID> resolveDepartmentIds(User user) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (user.getUserId() != null && userDepartmentRepository != null) {
            List<Department> fromDb = userDepartmentRepository.findDepartmentsByUserId(user.getUserId());
            if (fromDb != null) {
                for (Department d : fromDb) {
                    if (d != null && !d.isDeleted() && d.getDepartmentId() != null) {
                        ids.add(d.getDepartmentId());
                    }
                }
            }
        }
        if (user.getUserDepartments() != null) {
            user.getUserDepartments().stream()
                    .filter(Objects::nonNull)
                    .map(ud -> ud.getDepartment())
                    .filter(d -> d != null && !d.isDeleted() && d.getDepartmentId() != null)
                    .map(Department::getDepartmentId)
                    .forEach(ids::add);
        }
        return ids;
    }

    private boolean isRole(User user, String expected) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String actual = user.getRole().getRoleName().trim().toUpperCase();
        return expected.equals(actual) || ("ROLE_" + expected).equals(actual);
    }

    private StaffDispatchProfileResponse toResponse(User staff, List<Specialty> specialties) {
        Point location = staff.getLastLoginLocation();
        List<SpecialtyResponse> specialtyResponses = specialties == null
                ? Collections.emptyList()
                : specialtyMapper.toResponseList(specialties);

        return StaffDispatchProfileResponse.builder()
                .userId(staff.getUserId())
                .fullName(staff.getFullName())
                .isAvailable(staff.getIsAvailable())
                .completedTasksCount(staff.getCompletedTasksCount())
                .lastLoginLatitude(location != null ? location.getY() : null)
                .lastLoginLongitude(location != null ? location.getX() : null)
                .specialties(specialtyResponses != null ? specialtyResponses : Collections.emptyList())
                .build();
    }
}
