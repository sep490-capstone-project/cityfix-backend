package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse.SmartDispatchCandidateResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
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

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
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
public class SmartDispatchServiceImpl implements SmartDispatchService {

    static final UUID DUMMY_UUID = new UUID(0L, 0L);
    private static final int DEFAULT_LIMIT = 5;
    private static final int MIN_LIMIT = 1;
    private static final int MAX_LIMIT = 50;
    private static final long SECONDS_PER_HOUR = 3600L;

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

    private static final Comparator<BusyCandidateEvaluation> NORMAL_QUEUE_FALLBACK_COMPARATOR = Comparator
            .comparingInt((BusyCandidateEvaluation e) -> e.queuedTicketsCount)
            .thenComparingLong(e -> e.totalWaitSeconds)
            .thenComparing(
                    e -> sanitizeDistance(e.referenceTicketDistanceMeters),
                    Comparator.nullsLast(Comparator.naturalOrder())
            )
            .thenComparing(
                    e -> e.projection.getUserId() != null ? e.projection.getUserId().toString() : "",
                    Comparator.naturalOrder()
            );

    private static final Comparator<BusyCandidateEvaluation> SOS_QUEUE_FALLBACK_COMPARATOR = Comparator
            .comparingInt((BusyCandidateEvaluation e) -> e.activeSosTicketsCount)
            .thenComparingInt(e -> e.inProgressTicketsCount)
            .thenComparing(
                    e -> sanitizeDistance(e.referenceTicketDistanceMeters),
                    Comparator.nullsLast(Comparator.naturalOrder())
            )
            .thenComparing(
                    e -> e.projection.getUserId() != null ? e.projection.getUserId().toString() : "",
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
        return selectBestStaff(department, step, ticketLocation, Collections.emptySet(), false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> selectBestStaff(
            Department department,
            Step step,
            Point ticketLocation,
            Collection<UUID> excludedStaffIds
    ) {
        return selectBestStaff(department, step, ticketLocation, excludedStaffIds, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> selectBestStaff(
            Department department,
            Step step,
            Point ticketLocation,
            Collection<UUID> excludedStaffIds,
            boolean isLifeThreatening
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

        // Pha 1: Ưu tiên Staff đang rảnh (is_available = true)
        List<SmartDispatchCandidateProjection> availableRanked = queryAndRankAvailableCandidates(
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

        if (!availableRanked.isEmpty()) {
            UUID winnerId = availableRanked.get(0).getUserId();
            return winnerId != null
                    ? userRepository.findByUserIdAndIsDeletedFalse(winnerId)
                    : Optional.empty();
        }

        // Pha 2: Tất cả Staff có chuyên môn phù hợp đều không rảnh -> Fallback điều phối hàng chờ
        List<BusyCandidateEvaluation> busyRanked = queryAndRankBusyCandidates(
                department.getDepartmentId(),
                requiredSpecialtyId,
                excludedSet,
                hasLocation,
                ticketLat,
                ticketLng,
                monthStart,
                nextMonthStart,
                isLifeThreatening,
                1
        );

        if (busyRanked.isEmpty()) {
            return Optional.empty();
        }

        UUID winnerId = busyRanked.get(0).projection.getUserId();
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
        return recommendStaff(departmentId, stepId, latitude, longitude, excludedStaffIds, limit, Boolean.FALSE);
    }

    @Override
    @Transactional(readOnly = true)
    public SmartDispatchRecommendationResponse recommendStaff(
            UUID departmentId,
            UUID stepId,
            Double latitude,
            Double longitude,
            Collection<UUID> excludedStaffIds,
            Integer limit,
            Boolean isLifeThreatening
    ) {
        if (departmentId == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "departmentId không được để trống");
        }

        boolean hasLocation = validateAndCheckCoordinates(latitude, longitude);
        int normalizedLimit = resolveLimit(limit);
        boolean sos = Boolean.TRUE.equals(isLifeThreatening);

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
                        .workloadMonth(currentMonth.toString())
                        .isLifeThreatening(sos);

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

        // Pha 1: Staff rảnh (is_available = true)
        List<SmartDispatchCandidateProjection> availableRanked = queryAndRankAvailableCandidates(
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

        if (!availableRanked.isEmpty()) {
            List<SmartDispatchCandidateResponse> candidateResponses = new ArrayList<>(availableRanked.size());
            for (int i = 0; i < availableRanked.size(); i++) {
                SmartDispatchCandidateProjection p = availableRanked.get(i);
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
                        .inProgressTicketsCount(0)
                        .queuedTicketsCount(0)
                        .activeSosTicketsCount(0)
                        .estimatedInProgressRemainingMinutes(0L)
                        .estimatedQueuedMinutes(0L)
                        .estimatedTotalWaitMinutes(0L)
                        .willQueueOnAssign(Boolean.FALSE)
                        .build());
            }

            return responseBuilder
                    .dispatchStrategy(SmartDispatchStrategy.SMART_SCORING_3_TIER)
                    .matched(true)
                    .selectedCandidate(candidateResponses.get(0))
                    .candidates(candidateResponses)
                    .build();
        }

        // Pha 2: Tất cả Staff phù hợp đều bận -> Fallback hàng chờ (Thường hoặc SOS)
        List<BusyCandidateEvaluation> busyRanked = queryAndRankBusyCandidates(
                departmentId,
                requiredSpecialtyId,
                excludedSet,
                hasLocation,
                hasLocation ? latitude : 0.0,
                hasLocation ? longitude : 0.0,
                monthStart,
                nextMonthStart,
                sos,
                normalizedLimit
        );

        if (busyRanked.isEmpty()) {
            return responseBuilder
                    .dispatchStrategy(SmartDispatchStrategy.SMART_SCORING_3_TIER)
                    .matched(false)
                    .selectedCandidate(null)
                    .candidates(Collections.emptyList())
                    .build();
        }

        List<SmartDispatchCandidateResponse> candidateResponses = new ArrayList<>(busyRanked.size());
        for (int i = 0; i < busyRanked.size(); i++) {
            BusyCandidateEvaluation eval = busyRanked.get(i);
            SmartDispatchCandidateProjection p = eval.projection;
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
                    .inProgressTicketsCount(eval.inProgressTicketsCount)
                    .queuedTicketsCount(eval.queuedTicketsCount)
                    .activeSosTicketsCount(eval.activeSosTicketsCount)
                    .estimatedInProgressRemainingMinutes(toRoundedMinutes(eval.inProgressRemainingSeconds))
                    .estimatedQueuedMinutes(toRoundedMinutes(eval.queuedEstimatedSeconds))
                    .estimatedTotalWaitMinutes(toRoundedMinutes(eval.totalWaitSeconds))
                    .referenceTicketDistanceMeters(sanitizeDistance(eval.referenceTicketDistanceMeters))
                    .referenceTicketId(eval.referenceTicketId)
                    .willQueueOnAssign(eval.inProgressTicketsCount > 0)
                    .build());
        }

        SmartDispatchStrategy fallbackStrategy = sos
                ? SmartDispatchStrategy.SOS_QUEUE_WAIT_FALLBACK
                : SmartDispatchStrategy.QUEUE_WAIT_FALLBACK;

        return responseBuilder
                .dispatchStrategy(fallbackStrategy)
                .matched(true)
                .selectedCandidate(candidateResponses.get(0))
                .candidates(candidateResponses)
                .build();
    }

    private List<SmartDispatchCandidateProjection> queryAndRankAvailableCandidates(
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

    private List<BusyCandidateEvaluation> queryAndRankBusyCandidates(
            UUID departmentId,
            UUID requiredSpecialtyId,
            Set<UUID> excludedSet,
            boolean hasLocation,
            double ticketLat,
            double ticketLng,
            LocalDateTime monthStart,
            LocalDateTime nextMonthStart,
            boolean isLifeThreatening,
            int limit
    ) {
        boolean filterBySpecialty = requiredSpecialtyId != null;
        boolean hasExcludedStaff = !excludedSet.isEmpty();

        List<SmartDispatchCandidateProjection> rawBusyCandidates = userRepository.findBusySmartDispatchCandidates(
                departmentId,
                filterBySpecialty,
                filterBySpecialty ? requiredSpecialtyId : DUMMY_UUID,
                hasExcludedStaff,
                hasExcludedStaff ? excludedSet : List.of(DUMMY_UUID),
                hasLocation,
                ticketLat,
                ticketLng,
                monthStart,
                nextMonthStart
        );

        if (rawBusyCandidates == null || rawBusyCandidates.isEmpty()) {
            return Collections.emptyList();
        }

        List<SmartDispatchCandidateProjection> filteredBusy = rawBusyCandidates.stream()
                .filter(Objects::nonNull)
                .filter(c -> c.getUserId() != null)
                .filter(c -> !Boolean.TRUE.equals(c.getIsAvailable()))
                .filter(c -> safeNonNegative(c.getActiveStepsCount()) > 0)
                .filter(c -> !excludedSet.contains(c.getUserId()))
                .toList();

        if (filteredBusy.isEmpty()) {
            return Collections.emptyList();
        }

        Set<UUID> busyStaffIds = filteredBusy.stream()
                .map(SmartDispatchCandidateProjection::getUserId)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        List<TicketStep> allActiveSteps = (ticketStepRepository != null && !busyStaffIds.isEmpty())
                ? ticketStepRepository.findActiveStepsByAssigneeIds(
                        busyStaffIds, ACTIVE_ASSIGNMENT_STATUSES, EXCLUDED_TICKET_STATUSES)
                : Collections.emptyList();

        Map<UUID, List<TicketStep>> stepsByStaffId = new HashMap<>();
        if (allActiveSteps != null) {
            for (TicketStep ts : allActiveSteps) {
                if (ts == null || ts.isDeleted() || ts.getAssignee() == null || ts.getAssignee().getUserId() == null) {
                    continue;
                }
                if (ts.getTicket() == null || ts.getTicket().getTicketId() == null) {
                    continue;
                }
                if (ts.getTicket().getStatus() != null && EXCLUDED_TICKET_STATUSES.contains(ts.getTicket().getStatus())) {
                    continue;
                }
                stepsByStaffId.computeIfAbsent(ts.getAssignee().getUserId(), k -> new ArrayList<>()).add(ts);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        List<BusyCandidateEvaluation> evaluations = new ArrayList<>(filteredBusy.size());
        for (SmartDispatchCandidateProjection candidate : filteredBusy) {
            List<TicketStep> staffSteps = stepsByStaffId.getOrDefault(candidate.getUserId(), Collections.emptyList());
            evaluations.add(evaluateBusyCandidate(
                    candidate, staffSteps, hasLocation, ticketLat, ticketLng, isLifeThreatening, now
            ));
        }

        Comparator<BusyCandidateEvaluation> comparator = isLifeThreatening
                ? SOS_QUEUE_FALLBACK_COMPARATOR
                : NORMAL_QUEUE_FALLBACK_COMPARATOR;

        return evaluations.stream()
                .sorted(comparator)
                .limit(limit)
                .toList();
    }

    private BusyCandidateEvaluation evaluateBusyCandidate(
            SmartDispatchCandidateProjection projection,
            List<TicketStep> staffSteps,
            boolean hasTargetLocation,
            double targetLat,
            double targetLng,
            boolean isLifeThreatening,
            LocalDateTime now
    ) {
        Map<UUID, TicketGroup> groupsByTicketId = new LinkedHashMap<>();
        for (TicketStep ts : staffSteps) {
            UUID ticketId = ts.getTicket().getTicketId();
            TicketGroup group = groupsByTicketId.computeIfAbsent(ticketId, id -> new TicketGroup(ts.getTicket()));
            group.steps.add(ts);
        }

        List<TicketGroup> inProgressTickets = new ArrayList<>();
        List<TicketGroup> queuedTickets = new ArrayList<>();

        for (TicketGroup group : groupsByTicketId.values()) {
            boolean hasInProgress = group.steps.stream().anyMatch(s -> s.getStatus() == AssignmentStatus.IN_PROGRESS);
            if (hasInProgress) {
                group.computeInProgressRemainingSeconds(now);
                inProgressTickets.add(group);
            } else {
                boolean hasAssigned = group.steps.stream().anyMatch(s -> s.getStatus() == AssignmentStatus.ASSIGNED);
                if (hasAssigned) {
                    group.computeQueuedMetrics();
                    queuedTickets.add(group);
                }
            }
        }

        // Sắp xếp hàng chờ của Staff đúng thứ tự Priority FIFO để xác định chính xác ticket ở cuối hàng chờ
        queuedTickets.sort(Comparator
                .comparing((TicketGroup g) -> g.isLifeThreatening, Comparator.reverseOrder())
                .thenComparing(g -> g.earliestQueueTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(g -> g.earliestCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(g -> g.minStepId, Comparator.nullsLast(Comparator.naturalOrder()))
        );

        long inProgressRemainingSeconds = inProgressTickets.stream()
                .mapToLong(g -> g.estimatedSeconds)
                .sum();
        long queuedEstimatedSeconds = queuedTickets.stream()
                .mapToLong(g -> g.estimatedSeconds)
                .sum();
        long totalWaitSeconds = inProgressRemainingSeconds + queuedEstimatedSeconds;

        int activeSosTicketsCount = (int) (
                inProgressTickets.stream().filter(g -> g.isLifeThreatening).count()
                        + queuedTickets.stream().filter(g -> g.isLifeThreatening).count()
        );

        Double referenceDistanceMeters = null;
        UUID referenceTicketId = null;

        if (isLifeThreatening) {
            // SOS fallback: lấy ticket đang IN_PROGRESS có vị trí gần ticket SOS nhất
            for (TicketGroup ipGroup : inProgressTickets) {
                Double dist = distanceToTicket(ipGroup.ticket, hasTargetLocation, targetLat, targetLng);
                if (dist != null && (referenceDistanceMeters == null || dist < referenceDistanceMeters)) {
                    referenceDistanceMeters = dist;
                    referenceTicketId = ipGroup.ticket.getTicketId();
                }
            }
        } else {
            // Normal fallback: nếu có hàng chờ -> lấy vị trí ticket ở CUỐI hàng chờ; nếu hàng chờ = 0 -> lấy ticket IN_PROGRESS hoàn thành sau cùng
            if (!queuedTickets.isEmpty()) {
                TicketGroup tailQueued = queuedTickets.get(queuedTickets.size() - 1);
                referenceTicketId = tailQueued.ticket.getTicketId();
                referenceDistanceMeters = distanceToTicket(tailQueued.ticket, hasTargetLocation, targetLat, targetLng);
            } else if (!inProgressTickets.isEmpty()) {
                TicketGroup lastFinishingIp = inProgressTickets.stream()
                        .max(Comparator
                                .comparingLong((TicketGroup g) -> g.estimatedSeconds)
                                .thenComparing(g -> {
                                    Double dist = distanceToTicket(g.ticket, hasTargetLocation, targetLat, targetLng);
                                    return dist != null ? -dist : Double.NEGATIVE_INFINITY;
                                }))
                        .orElse(inProgressTickets.get(0));
                referenceTicketId = lastFinishingIp.ticket.getTicketId();
                referenceDistanceMeters = distanceToTicket(lastFinishingIp.ticket, hasTargetLocation, targetLat, targetLng);
            }
        }

        return new BusyCandidateEvaluation(
                projection,
                inProgressTickets.size(),
                queuedTickets.size(),
                activeSosTicketsCount,
                inProgressRemainingSeconds,
                queuedEstimatedSeconds,
                totalWaitSeconds,
                referenceDistanceMeters,
                referenceTicketId
        );
    }

    private Double distanceToTicket(Ticket ticket, boolean hasTargetLocation, double targetLat, double targetLng) {
        if (!hasTargetLocation || ticket == null) {
            return null;
        }
        Point loc = ticket.getLocation();
        if (!isValidPoint(loc)) {
            return null;
        }
        return sanitizeDistance(GeoUtils.haversineMeters(loc.getY(), loc.getX(), targetLat, targetLng));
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

    private static long stepDurationSeconds(TicketStep ts) {
        if (ts == null || ts.getStep() == null || ts.getStep().getDuration() == null || ts.getStep().getDuration() <= 0) {
            return 0L;
        }
        return ts.getStep().getDuration().longValue() * SECONDS_PER_HOUR;
    }

    private static long toRoundedMinutes(long seconds) {
        if (seconds <= 0L) {
            return 0L;
        }
        return (seconds + 30L) / 60L;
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

    private static final class TicketGroup {
        private final Ticket ticket;
        private final boolean isLifeThreatening;
        private final List<TicketStep> steps = new ArrayList<>();
        private long estimatedSeconds;
        private LocalDateTime earliestQueueTime;
        private LocalDateTime earliestCreatedAt;
        private String minStepId;

        private TicketGroup(Ticket ticket) {
            this.ticket = ticket;
            this.isLifeThreatening = Boolean.TRUE.equals(ticket.getIsLifeThreatening());
        }

        private void computeInProgressRemainingSeconds(LocalDateTime now) {
            long total = 0L;
            for (TicketStep ts : steps) {
                if (ts.getStatus() == AssignmentStatus.IN_PROGRESS) {
                    if (ts.getDeadline() != null) {
                        long remaining = Duration.between(now, ts.getDeadline()).getSeconds();
                        total += Math.max(0L, remaining);
                    } else {
                        total += stepDurationSeconds(ts);
                    }
                } else if (ts.getStatus() == AssignmentStatus.ASSIGNED) {
                    total += stepDurationSeconds(ts);
                }
            }
            this.estimatedSeconds = total;
        }

        private void computeQueuedMetrics() {
            long total = 0L;
            for (TicketStep ts : steps) {
                if (ts.getStatus() == AssignmentStatus.ASSIGNED) {
                    total += stepDurationSeconds(ts);
                    LocalDateTime qTime = ts.getQueuedAt() != null ? ts.getQueuedAt() : ts.getCreatedAt();
                    if (qTime != null && (earliestQueueTime == null || qTime.isBefore(earliestQueueTime))) {
                        earliestQueueTime = qTime;
                    }
                    if (ts.getCreatedAt() != null && (earliestCreatedAt == null || ts.getCreatedAt().isBefore(earliestCreatedAt))) {
                        earliestCreatedAt = ts.getCreatedAt();
                    }
                    String idStr = ts.getId() != null ? ts.getId().toString() : null;
                    if (idStr != null && (minStepId == null || idStr.compareTo(minStepId) < 0)) {
                        minStepId = idStr;
                    }
                }
            }
            this.estimatedSeconds = total;
        }
    }

    private static final class BusyCandidateEvaluation {
        private final SmartDispatchCandidateProjection projection;
        private final int inProgressTicketsCount;
        private final int queuedTicketsCount;
        private final int activeSosTicketsCount;
        private final long inProgressRemainingSeconds;
        private final long queuedEstimatedSeconds;
        private final long totalWaitSeconds;
        private final Double referenceTicketDistanceMeters;
        private final UUID referenceTicketId;

        private BusyCandidateEvaluation(
                SmartDispatchCandidateProjection projection,
                int inProgressTicketsCount,
                int queuedTicketsCount,
                int activeSosTicketsCount,
                long inProgressRemainingSeconds,
                long queuedEstimatedSeconds,
                long totalWaitSeconds,
                Double referenceTicketDistanceMeters,
                UUID referenceTicketId
        ) {
            this.projection = projection;
            this.inProgressTicketsCount = inProgressTicketsCount;
            this.queuedTicketsCount = queuedTicketsCount;
            this.activeSosTicketsCount = activeSosTicketsCount;
            this.inProgressRemainingSeconds = inProgressRemainingSeconds;
            this.queuedEstimatedSeconds = queuedEstimatedSeconds;
            this.totalWaitSeconds = totalWaitSeconds;
            this.referenceTicketDistanceMeters = referenceTicketDistanceMeters;
            this.referenceTicketId = referenceTicketId;
        }
    }
}
