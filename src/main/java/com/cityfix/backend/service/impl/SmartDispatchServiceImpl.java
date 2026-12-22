package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse.SmartDispatchCandidateResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.SmartDispatchStrategy;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.repository.projection.SmartDispatchCandidateProjection;
import com.cityfix.backend.service.SmartDispatchService;
import com.cityfix.backend.util.GeoUtils;
import com.cityfix.backend.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SmartDispatchServiceImpl implements SmartDispatchService {

    static final UUID DUMMY_UUID = new UUID(0L, 0L);
    private static final int DEFAULT_LIMIT = 5;
    private static final int MIN_LIMIT = 1;
    private static final int MAX_LIMIT = 50;

    private static final List<AssignmentStatus> ACTIVE_ASSIGNMENT_STATUSES = List.of(
            AssignmentStatus.ASSIGNED,
            AssignmentStatus.IN_PROGRESS
    );

    private static final List<AssignmentStatus> COMPLETED_ASSIGNMENT_STATUSES = List.of(
            AssignmentStatus.RESOLVED,
            AssignmentStatus.COMPLETED
    );

    private static final List<TicketStatus> EXCLUDED_TICKET_STATUSES = List.of(
            TicketStatus.CANCELLED,
            TicketStatus.REJECTED,
            TicketStatus.COMPLETED
    );

    private static final Comparator<SmartDispatchCandidateProjection> CANDIDATE_COMPARATOR = Comparator
            .comparingInt((SmartDispatchCandidateProjection c) -> safeNonNegative(c.getActiveStepsCount()))
            .thenComparingInt(c -> safeNonNegative(c.getMonthlyCompletedStepsCount()))
            .thenComparing(
                    c -> sanitizeDistance(c.getDistanceMeters()),
                    Comparator.nullsLast(Comparator.naturalOrder())
            )
            .thenComparing(
                    c -> c.getUserId() != null ? c.getUserId().toString() : "",
                    Comparator.naturalOrder()
            );

    private final UserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final StepRepository stepRepository;
    private final TicketStepRepository ticketStepRepository;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;

    @Override
    @Transactional(readOnly = true)
    public Optional<User> selectBestStaff(Department department, Step step, Point ticketLocation) {
        return selectBestStaff(department, step, ticketLocation, Collections.emptySet());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> selectBestStaff(
            Department department,
            Step step,
            Point ticketLocation,
            Collection<UUID> excludedStaffIds
    ) {
        if (department == null || department.getDepartmentId() == null || department.isDeleted()) {
            return Optional.empty();
        }

        ManagementLevel level = resolveManagementLevel(department);
        if (level == ManagementLevel.THIRD_PARTY) {
            return userRepository.findRepresentativeStaffByDepartmentId(department.getDepartmentId());
        }

        Specialty activeSpecialty = resolveActiveSpecialty(step);
        UUID requiredSpecialtyId = activeSpecialty != null ? activeSpecialty.getSpecialtyId() : null;
        Set<UUID> excludedSet = sanitizeExcludedStaffIds(excludedStaffIds);

        boolean hasLocation = isValidPoint(ticketLocation);
        double ticketLat = hasLocation ? ticketLocation.getY() : 0.0;
        double ticketLng = hasLocation ? ticketLocation.getX() : 0.0;

        YearMonth currentMonth = YearMonth.now();
        LocalDateTime monthStart = currentMonth.atDay(1).atStartOfDay();
        LocalDateTime nextMonthStart = currentMonth.plusMonths(1).atDay(1).atStartOfDay();

        List<SmartDispatchCandidateProjection> ranked = queryAndRankCandidates(
                department.getDepartmentId(),
                requiredSpecialtyId,
                excludedSet,
                hasLocation,
                ticketLat,
                ticketLng,
                monthStart,
                nextMonthStart,
                1
        );

        if (ranked.isEmpty()) {
            return Optional.empty();
        }

        UUID winnerId = ranked.get(0).getUserId();
        return winnerId != null
                ? userRepository.findByUserIdAndIsDeletedFalse(winnerId)
                : Optional.empty();
    }

    @Override
    @Transactional(readOnly = true)
    public SmartDispatchRecommendationResponse recommendStaff(
            UUID departmentId,
            UUID stepId,
            Double latitude,
            Double longitude,
            Collection<UUID> excludedStaffIds,
            Integer limit
    ) {
        if (departmentId == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "departmentId không được để trống");
        }

        boolean hasLocation = validateAndCheckCoordinates(latitude, longitude);
        int normalizedLimit = resolveLimit(limit);

        User currentUser = getCurrentUser();
        validateRecommendPermission(currentUser, departmentId);

        Department department = departmentRepository.findByDepartmentIdAndIsDeletedFalse(departmentId)
                .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));

        Step step = null;
        if (stepId != null) {
            step = stepRepository.findByStepIdAndIsDeletedFalse(stepId)
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        }

        Specialty activeSpecialty = resolveActiveSpecialty(step);
        ManagementLevel managementLevel = resolveManagementLevel(department);
        YearMonth currentMonth = YearMonth.now();
        LocalDateTime monthStart = currentMonth.atDay(1).atStartOfDay();
        LocalDateTime nextMonthStart = currentMonth.plusMonths(1).atDay(1).atStartOfDay();

        SmartDispatchRecommendationResponse.SmartDispatchRecommendationResponseBuilder responseBuilder =
                SmartDispatchRecommendationResponse.builder()
                        .departmentId(department.getDepartmentId())
                        .departmentName(department.getName())
                        .managementLevel(managementLevel)
                        .stepId(step != null ? step.getStepId() : null)
                        .stepName(step != null ? step.getStepName() : null)
                        .requiredSpecialtyId(activeSpecialty != null ? activeSpecialty.getSpecialtyId() : null)
                        .requiredSpecialtyName(activeSpecialty != null ? activeSpecialty.getName() : null)
                        .workloadMonth(currentMonth.toString());

        if (managementLevel == ManagementLevel.THIRD_PARTY) {
            Optional<User> repOpt = userRepository.findRepresentativeStaffByDepartmentId(departmentId);
            List<SmartDispatchCandidateResponse> candidates = repOpt
                    .map(rep -> List.of(toThirdPartyCandidateResponse(
                            rep, hasLocation, latitude, longitude, monthStart, nextMonthStart)))
                    .orElseGet(Collections::emptyList);

            return responseBuilder
                    .dispatchStrategy(SmartDispatchStrategy.THIRD_PARTY_DIRECT)
                    .matched(!candidates.isEmpty())
                    .selectedCandidate(candidates.isEmpty() ? null : candidates.get(0))
                    .candidates(candidates)
                    .build();
        }

        UUID requiredSpecialtyId = activeSpecialty != null ? activeSpecialty.getSpecialtyId() : null;
        Set<UUID> excludedSet = sanitizeExcludedStaffIds(excludedStaffIds);

        List<SmartDispatchCandidateProjection> ranked = queryAndRankCandidates(
                departmentId,
                requiredSpecialtyId,
                excludedSet,
                hasLocation,
                hasLocation ? latitude : 0.0,
                hasLocation ? longitude : 0.0,
                monthStart,
                nextMonthStart,
                normalizedLimit
        );

        List<SmartDispatchCandidateResponse> candidateResponses = new ArrayList<>(ranked.size());
        for (int i = 0; i < ranked.size(); i++) {
            SmartDispatchCandidateProjection p = ranked.get(i);
            candidateResponses.add(SmartDispatchCandidateResponse.builder()
                    .rank(i + 1)
                    .userId(p.getUserId())
                    .fullName(p.getFullName())
                    .email(p.getEmail())
                    .isAvailable(Boolean.TRUE.equals(p.getIsAvailable()))
                    .activeStepsCount(safeNonNegative(p.getActiveStepsCount()))
                    .monthlyCompletedStepsCount(safeNonNegative(p.getMonthlyCompletedStepsCount()))
                    .completedTasksCount(safeNonNegative(p.getCompletedTasksCount()))
                    .lastLoginLatitude(p.getLastLoginLatitude())
                    .lastLoginLongitude(p.getLastLoginLongitude())
                    .distanceMeters(sanitizeDistance(p.getDistanceMeters()))
                    .build());
        }

        return responseBuilder
                .dispatchStrategy(SmartDispatchStrategy.SMART_SCORING_3_TIER)
                .matched(!candidateResponses.isEmpty())
                .selectedCandidate(candidateResponses.isEmpty() ? null : candidateResponses.get(0))
                .candidates(candidateResponses)
                .build();
    }

    private List<SmartDispatchCandidateProjection> queryAndRankCandidates(
            UUID departmentId,
            UUID requiredSpecialtyId,
            Set<UUID> excludedSet,
            boolean hasLocation,
            double ticketLat,
            double ticketLng,
            LocalDateTime monthStart,
            LocalDateTime nextMonthStart,
            int limit
    ) {
        boolean filterBySpecialty = requiredSpecialtyId != null;
        boolean hasExcludedStaff = !excludedSet.isEmpty();

        List<SmartDispatchCandidateProjection> rawCandidates = userRepository.findSmartDispatchCandidates(
                departmentId,
                filterBySpecialty,
                filterBySpecialty ? requiredSpecialtyId : DUMMY_UUID,
                hasExcludedStaff,
                hasExcludedStaff ? excludedSet : List.of(DUMMY_UUID),
                hasLocation,
                ticketLat,
                ticketLng,
                monthStart,
                nextMonthStart,
                limit
        );

        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return Collections.emptyList();
        }

        return rawCandidates.stream()
                .filter(Objects::nonNull)
                .filter(c -> c.getUserId() != null)
                .filter(c -> Boolean.TRUE.equals(c.getIsAvailable()))
                .filter(c -> !excludedSet.contains(c.getUserId()))
                .sorted(CANDIDATE_COMPARATOR)
                .limit(limit)
                .toList();
    }

    private SmartDispatchCandidateResponse toThirdPartyCandidateResponse(
            User representative,
            boolean hasLocation,
            Double ticketLat,
            Double ticketLng,
            LocalDateTime monthStart,
            LocalDateTime nextMonthStart
    ) {
        UUID staffId = representative.getUserId();
        int activeCount = 0;
        int monthlyCompletedCount = 0;
        if (staffId != null && ticketStepRepository != null) {
            activeCount = clampToInt(ticketStepRepository.countActiveStepsByAssignee(
                    staffId, ACTIVE_ASSIGNMENT_STATUSES, EXCLUDED_TICKET_STATUSES));
            monthlyCompletedCount = clampToInt(ticketStepRepository.countCompletedStepsInRange(
                    staffId, COMPLETED_ASSIGNMENT_STATUSES, monthStart, nextMonthStart));
        }

        Point loginPoint = representative.getLastLoginLocation();
        Double loginLat = isValidPoint(loginPoint) ? loginPoint.getY() : null;
        Double loginLng = isValidPoint(loginPoint) ? loginPoint.getX() : null;
        Double distanceMeters = (hasLocation && loginLat != null && loginLng != null)
                ? GeoUtils.haversineMeters(loginLat, loginLng, ticketLat, ticketLng)
                : null;

        return SmartDispatchCandidateResponse.builder()
                .rank(1)
                .userId(staffId)
                .fullName(representative.getFullName())
                .email(representative.getEmail())
                .isAvailable(representative.getIsAvailable())
                .activeStepsCount(activeCount)
                .monthlyCompletedStepsCount(monthlyCompletedCount)
                .completedTasksCount(safeNonNegative(representative.getCompletedTasksCount()))
                .lastLoginLatitude(loginLat)
                .lastLoginLongitude(loginLng)
                .distanceMeters(distanceMeters)
                .build();
    }

    private User getCurrentUser() {
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private void validateRecommendPermission(User currentUser, UUID departmentId) {
        if (isRole(currentUser, "ADMIN")) {
            return;
        }
        if (isRole(currentUser, "MANAGER")) {
            Set<UUID> managedDeptIds = managerDepartmentAccessValidator.requireManagedDepartmentIds(currentUser);
            if (!managedDeptIds.contains(departmentId)) {
                throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền điều phối cho phòng ban này");
            }
            return;
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    private boolean isRole(User user, String expected) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String actual = user.getRole().getRoleName().trim().toUpperCase();
        return expected.equals(actual) || ("ROLE_" + expected).equals(actual);
    }

    private ManagementLevel resolveManagementLevel(Department department) {
        return department.getManagementLevel() != null
                ? department.getManagementLevel()
                : ManagementLevel.WARD;
    }

    private Specialty resolveActiveSpecialty(Step step) {
        if (step == null || step.getRequiredSpecialty() == null) {
            return null;
        }
        Specialty specialty = step.getRequiredSpecialty();
        if (!specialty.isActive() || specialty.isDeleted() || specialty.getSpecialtyId() == null) {
            return null;
        }
        return specialty;
    }

    private Set<UUID> sanitizeExcludedStaffIds(Collection<UUID> excludedStaffIds) {
        if (excludedStaffIds == null || excludedStaffIds.isEmpty()) {
            return Collections.emptySet();
        }
        return excludedStaffIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private boolean validateAndCheckCoordinates(Double latitude, Double longitude) {
        if (latitude == null && longitude == null) {
            return false;
        }
        if (latitude == null || longitude == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Phải truyền đồng thời cả latitude và longitude");
        }
        if (!isValidCoordinate(latitude, longitude)) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Tọa độ không hợp lệ (latitude trong [-90, 90], longitude trong [-180, 180])");
        }
        return true;
    }

    private int resolveLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new AppException(
                    ErrorCode.INVALID_REQUEST,
                    "Tham số limit phải nằm trong khoảng [" + MIN_LIMIT + ", " + MAX_LIMIT + "]"
            );
        }
        return limit;
    }

    private boolean isValidPoint(Point point) {
        return point != null && !point.isEmpty() && isValidCoordinate(point.getY(), point.getX());
    }

    private boolean isValidCoordinate(double latitude, double longitude) {
        return Double.isFinite(latitude)
                && Double.isFinite(longitude)
                && latitude >= -90.0
                && latitude <= 90.0
                && longitude >= -180.0
                && longitude <= 180.0;
    }

    private static int safeNonNegative(Integer value) {
        return value != null && value > 0 ? value : 0;
    }

    private static int clampToInt(long value) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, value));
    }

    private static Double sanitizeDistance(Double distance) {
        if (distance == null || !Double.isFinite(distance) || distance < 0.0) {
            return null;
        }
        return distance;
    }
}
