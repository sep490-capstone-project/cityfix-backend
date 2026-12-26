package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.StaffMonthlyDeadlineViolationResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.StaffDeadlineViolation;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserDepartment;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.StaffDeadlineViolationRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.NotificationService;
import com.cityfix.backend.service.StaffDeadlineViolationService;
import com.cityfix.backend.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class StaffDeadlineViolationServiceImpl implements StaffDeadlineViolationService {

    private static final List<AssignmentStatus> ACTIVE_OVERDUE_STATUSES = List.of(
            AssignmentStatus.IN_PROGRESS,
            AssignmentStatus.ASSIGNED
    );

    private static final List<TicketStatus> EXCLUDED_TICKET_STATUSES = List.of(
            TicketStatus.CANCELLED,
            TicketStatus.REJECTED
    );

    private final StaffDeadlineViolationRepository violationRepository;
    private final TicketStepRepository ticketStepRepository;
    private final UserRepository userRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final DepartmentRepository departmentRepository;
    private final NotificationService notificationService;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final PlatformTransactionManager transactionManager;

    private boolean executeInRequiresNew(BooleanSupplier action) {
        if (transactionManager == null) {
            return action.getAsBoolean();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Boolean result = template.execute(status -> action.getAsBoolean());
        return Boolean.TRUE.equals(result);
    }

    @Override
    public int scanAndRecordOverdueSteps() {
        LocalDateTime now = LocalDateTime.now();
        List<TicketStep> overdueSteps = ticketStepRepository.findOverdueActiveSteps(
                now,
                ACTIVE_OVERDUE_STATUSES,
                EXCLUDED_TICKET_STATUSES
        );

        if (overdueSteps == null || overdueSteps.isEmpty()) {
            return 0;
        }

        int recordedCount = 0;
        for (TicketStep step : overdueSteps) {
            try {
                if (executeInRequiresNew(() -> recordViolationInternal(step, now, false))) {
                    recordedCount++;
                }
            } catch (DataIntegrityViolationException ex) {
                log.debug("Deadline violation already recorded concurrently for stepId={}",
                        step != null ? step.getId() : null);
            } catch (Exception ex) {
                log.error("Lỗi khi ghi nhận trễ deadline cho stepId={}: {}",
                        step != null ? step.getId() : null, ex.getMessage(), ex);
            }
        }
        return recordedCount;
    }

    @Override
    public boolean recordViolationIfOverdue(TicketStep step, LocalDateTime referenceTime) {
        if (step == null) {
            return false;
        }
        LocalDateTime effectiveTime = referenceTime != null ? referenceTime : LocalDateTime.now();
        try {
            return executeInRequiresNew(() -> {
                TicketStep managedStep = (step.getId() != null)
                        ? ticketStepRepository.findById(step.getId()).orElse(step)
                        : step;
                return recordViolationInternal(managedStep, effectiveTime, false);
            });
        } catch (DataIntegrityViolationException ex) {
            log.debug("Deadline violation already recorded concurrently for stepId={}", step.getId());
            return false;
        }
    }

    @Override
    public boolean recordViolationIfOverdueInNewTx(TicketStep step, LocalDateTime referenceTime) {
        return recordViolationIfOverdue(step, referenceTime);
    }

    @Override
    public void recordViolationOnStepCompletion(TicketStep step) {
        if (step == null || step.getDeadline() == null) {
            return;
        }
        LocalDateTime completionTime = step.getCompletedAt() != null ? step.getCompletedAt() : LocalDateTime.now();
        if (!completionTime.isAfter(step.getDeadline())) {
            return;
        }
        try {
            executeInRequiresNew(() -> {
                TicketStep managedStep = (step.getId() != null)
                        ? ticketStepRepository.findById(step.getId()).orElse(step)
                        : step;
                return recordViolationInternal(managedStep, completionTime, true);
            });
        } catch (DataIntegrityViolationException ex) {
            log.debug("Deadline violation already recorded concurrently on completion for stepId={}", step.getId());
        }
    }

    private boolean recordViolationInternal(TicketStep step, LocalDateTime referenceTime, boolean isCompletion) {
        if (!isEligibleForViolation(step, isCompletion)) {
            return false;
        }

        LocalDateTime deadline = step.getDeadline();
        if (referenceTime == null || !referenceTime.isAfter(deadline)) {
            return false;
        }

        User assignee = step.getAssignee();
        UUID stepId = step.getId();
        UUID staffId = assignee.getUserId();

        Optional<StaffDeadlineViolation> existingOpt = violationRepository
                .findByTicketStepIdAndStaff_UserIdAndDeadline(stepId, staffId, deadline);

        if (existingOpt.isPresent()) {
            StaffDeadlineViolation existing = existingOpt.get();
            if (isCompletion && existing.getCompletedAt() == null) {
                existing.setCompletedAt(referenceTime);
                existing.setUpdatedAt(LocalDateTime.now());
                violationRepository.saveAndFlush(existing);
            }
            return false;
        }

        String stepName = (step.getStep() != null && step.getStep().getStepName() != null)
                ? step.getStep().getStepName()
                : null;

        StaffDeadlineViolation violation = StaffDeadlineViolation.builder()
                .staff(assignee)
                .ticketStepId(stepId)
                .ticketId(step.getTicket().getTicketId())
                .stepName(stepName)
                .deadline(deadline)
                .missedAt(referenceTime)
                .completedAt(isCompletion ? referenceTime : null)
                .build();

        violationRepository.saveAndFlush(violation);

        if (notificationService != null) {
            try {
                notificationService.notifyStepDeadlineExceeded(step, assignee, deadline, isCompletion);
            } catch (Exception ex) {
                log.error("Lỗi khi gửi thông báo quá hạn deadline cho stepId={}, staffId={}: {}",
                        stepId, staffId, ex.getMessage(), ex);
            }
        }

        log.info("Recorded staff deadline violation: staffId={}, ticketId={}, stepId={}, deadline={}, missedAt={}, isCompletion={}",
                staffId, step.getTicket().getTicketId(), stepId, deadline, referenceTime, isCompletion);
        return true;
    }

    private boolean isEligibleForViolation(TicketStep step, boolean isCompletion) {
        if (step == null || step.isDeleted()) {
            return false;
        }
        if (step.getId() == null || step.getDeadline() == null) {
            return false;
        }
        Ticket ticket = step.getTicket();
        if (ticket == null || ticket.getTicketId() == null) {
            return false;
        }
        User assignee = step.getAssignee();
        if (assignee == null || assignee.getUserId() == null || !isStaffRole(assignee)) {
            return false;
        }

        if (!isCompletion) {
            AssignmentStatus status = step.getStatus();
            if (status != AssignmentStatus.IN_PROGRESS && status != AssignmentStatus.ASSIGNED) {
                return false;
            }
            if (ticket.getStatus() != null && EXCLUDED_TICKET_STATUSES.contains(ticket.getStatus())) {
                return false;
            }
            if (status == AssignmentStatus.ASSIGNED && (step.getQueuedAt() != null || !arePrerequisitesResolved(step))) {
                return false;
            }
        }
        return true;
    }

    private boolean arePrerequisitesResolved(TicketStep step) {
        if (step.getDependsOn() == null || step.getDependsOn().isEmpty()) {
            return true;
        }
        return step.getDependsOn().stream()
                .filter(dep -> dep != null && !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED
                        || dep.getStatus() == AssignmentStatus.COMPLETED);
    }

    @Override
    @Transactional(readOnly = true)
    public StaffMonthlyDeadlineViolationResponse getMyMonthlyViolations(Integer month, Integer year) {
        User currentUser = getCurrentUser();
        if (!isStaffRole(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        YearMonth targetMonth = resolveYearMonth(month, year);
        LocalDateTime startOfMonth = targetMonth.atDay(1).atStartOfDay();
        LocalDateTime startOfNextMonth = targetMonth.plusMonths(1).atDay(1).atStartOfDay();

        List<StaffDeadlineViolation> violations = violationRepository
                .findByStaff_UserIdAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
                        currentUser.getUserId(), startOfMonth, startOfNextMonth
                );

        Map<UUID, TicketStep> stepMap = loadTicketStepMap(violations);
        return buildMonthlyResponse(currentUser, targetMonth, violations, stepMap);
    }

    @Override
    @Transactional(readOnly = true)
    public StaffMonthlyDeadlineViolationResponse getStaffMonthlyViolations(UUID staffId, Integer month, Integer year) {
        User currentUser = getCurrentUser();
        boolean isAdm = isAdmin(currentUser);
        boolean isMgr = isManager(currentUser);

        if (!isAdm && !isMgr) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        YearMonth targetMonth = resolveYearMonth(month, year);

        User staff = userRepository.findByUserIdAndIsDeletedFalse(staffId)
                .orElseThrow(() -> new AppException(ErrorCode.STAFF_NOT_FOUND));

        if (!isStaffRole(staff)) {
            throw new AppException(ErrorCode.STAFF_NOT_FOUND);
        }

        if (!isAdm) {
            Set<UUID> managerDeptIds = managerDepartmentAccessValidator.requireManagedDepartmentIds(currentUser);
            Set<UUID> staffDeptIds = resolveUserDepartmentIds(staff);
            boolean belongsToManagerDept = staffDeptIds.stream().anyMatch(managerDeptIds::contains);
            if (!belongsToManagerDept) {
                throw new AppException(ErrorCode.FORBIDDEN, "Nhân viên không thuộc phòng ban bạn quản lý.");
            }
        }

        LocalDateTime startOfMonth = targetMonth.atDay(1).atStartOfDay();
        LocalDateTime startOfNextMonth = targetMonth.plusMonths(1).atDay(1).atStartOfDay();

        List<StaffDeadlineViolation> violations = violationRepository
                .findByStaff_UserIdAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
                        staff.getUserId(), startOfMonth, startOfNextMonth
                );

        Map<UUID, TicketStep> stepMap = loadTicketStepMap(violations);
        return buildMonthlyResponse(staff, targetMonth, violations, stepMap);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StaffMonthlyDeadlineViolationResponse> getDepartmentOrAllStaffMonthlyViolations(
            UUID departmentId,
            Integer month,
            Integer year
    ) {
        User currentUser = getCurrentUser();
        boolean isAdm = isAdmin(currentUser);
        boolean isMgr = isManager(currentUser);

        if (!isAdm && !isMgr) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        YearMonth targetMonth = resolveYearMonth(month, year);
        List<User> targetStaffs;

        if (isAdm) {
            if (departmentId != null) {
                Department dept = departmentRepository.findById(departmentId)
                        .filter(d -> !d.isDeleted())
                        .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));
                targetStaffs = fetchActiveStaffByDepartmentIds(Set.of(dept.getDepartmentId()));
            } else {
                targetStaffs = userRepository.findAllActiveStaff();
            }
        } else {
            Set<UUID> managerDeptIds = managerDepartmentAccessValidator.requireManagedDepartmentIds(currentUser);
            Set<UUID> targetDeptIds;
            if (departmentId != null) {
                if (!managerDeptIds.contains(departmentId)) {
                    throw new AppException(ErrorCode.FORBIDDEN, "Phòng ban không thuộc phạm vi bạn quản lý.");
                }
                targetDeptIds = Set.of(departmentId);
            } else {
                targetDeptIds = managerDeptIds;
            }
            targetStaffs = fetchActiveStaffByDepartmentIds(targetDeptIds);
        }

        if (targetStaffs == null || targetStaffs.isEmpty()) {
            return Collections.emptyList();
        }

        // Deduplicate staffs by userId while preserving order
        Map<UUID, User> uniqueStaffMap = new LinkedHashMap<>();
        for (User staff : targetStaffs) {
            if (staff != null && staff.getUserId() != null) {
                uniqueStaffMap.putIfAbsent(staff.getUserId(), staff);
            }
        }

        List<UUID> staffIds = new ArrayList<>(uniqueStaffMap.keySet());
        LocalDateTime startOfMonth = targetMonth.atDay(1).atStartOfDay();
        LocalDateTime startOfNextMonth = targetMonth.plusMonths(1).atDay(1).atStartOfDay();

        List<StaffDeadlineViolation> allViolations = violationRepository
                .findByStaff_UserIdInAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
                        staffIds, startOfMonth, startOfNextMonth
                );

        Map<UUID, TicketStep> stepMap = loadTicketStepMap(allViolations);

        Map<UUID, List<StaffDeadlineViolation>> violationsByStaffId = (allViolations != null ? allViolations : Collections.<StaffDeadlineViolation>emptyList())
                .stream()
                .filter(v -> v != null && v.getStaff() != null && v.getStaff().getUserId() != null)
                .collect(Collectors.groupingBy(v -> v.getStaff().getUserId()));

        List<StaffMonthlyDeadlineViolationResponse> responses = new ArrayList<>();
        for (User staff : uniqueStaffMap.values()) {
            List<StaffDeadlineViolation> staffViolations = violationsByStaffId.getOrDefault(
                    staff.getUserId(),
                    Collections.emptyList()
            );
            responses.add(buildMonthlyResponse(staff, targetMonth, staffViolations, stepMap));
        }

        responses.sort(Comparator
                .comparingLong(StaffMonthlyDeadlineViolationResponse::getTotalViolations).reversed()
                .thenComparing(
                        StaffMonthlyDeadlineViolationResponse::getStaffName,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                ));

        return responses;
    }

    private List<User> fetchActiveStaffByDepartmentIds(Collection<UUID> departmentIds) {
        if (departmentIds == null || departmentIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<User> staffs = userDepartmentRepository.findActiveStaffByDepartmentIds(departmentIds);
        if (staffs != null && !staffs.isEmpty()) {
            return staffs;
        }
        List<User> fallback = new ArrayList<>();
        for (UUID deptId : departmentIds) {
            List<User> deptStaffs = userRepository.findActiveStaffByDepartmentId(deptId);
            if (deptStaffs != null) {
                fallback.addAll(deptStaffs);
            }
        }
        return fallback;
    }

    private Map<UUID, TicketStep> loadTicketStepMap(List<StaffDeadlineViolation> violations) {
        if (violations == null || violations.isEmpty()) {
            return Collections.emptyMap();
        }
        Set<UUID> stepIds = violations.stream()
                .filter(Objects::nonNull)
                .map(StaffDeadlineViolation::getTicketStepId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (stepIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<TicketStep> steps = ticketStepRepository.findAllByIdIn(stepIds);
        if (steps == null || steps.isEmpty()) {
            return Collections.emptyMap();
        }
        return steps.stream()
                .filter(s -> s != null && s.getId() != null)
                .collect(Collectors.toMap(TicketStep::getId, Function.identity(), (a, b) -> a));
    }

    private StaffMonthlyDeadlineViolationResponse buildMonthlyResponse(
            User staff,
            YearMonth targetMonth,
            List<StaffDeadlineViolation> violations,
            Map<UUID, TicketStep> stepMap
    ) {
        List<StaffDeadlineViolation> safeList = violations != null ? violations : Collections.emptyList();

        List<StaffMonthlyDeadlineViolationResponse.ViolationDetailResponse> detailResponses = safeList.stream()
                .filter(Objects::nonNull)
                .map(v -> {
                    TicketStep step = stepMap.get(v.getTicketStepId());
                    String resolvedStepName = v.getStepName();
                    if ((resolvedStepName == null || resolvedStepName.isBlank())
                            && step != null && step.getStep() != null) {
                        resolvedStepName = step.getStep().getStepName();
                    }
                    AssignmentStatus stepStatus = step != null ? step.getStatus() : null;

                    return StaffMonthlyDeadlineViolationResponse.ViolationDetailResponse.builder()
                            .id(v.getId())
                            .ticketId(v.getTicketId())
                            .ticketStepId(v.getTicketStepId())
                            .stepName(resolvedStepName)
                            .stepStatus(stepStatus)
                            .deadline(v.getDeadline())
                            .missedAt(v.getMissedAt())
                            .completedAt(v.getCompletedAt())
                            .build();
                })
                .toList();

        return StaffMonthlyDeadlineViolationResponse.builder()
                .staffId(staff.getUserId())
                .staffName(staff.getFullName())
                .staffEmail(staff.getEmail())
                .month(targetMonth.getMonthValue())
                .year(targetMonth.getYear())
                .totalViolations(detailResponses.size())
                .violations(detailResponses)
                .build();
    }

    private YearMonth resolveYearMonth(Integer month, Integer year) {
        LocalDate today = LocalDate.now();
        int resolvedMonth = (month != null) ? month : today.getMonthValue();
        int resolvedYear = (year != null) ? year : today.getYear();

        if (resolvedMonth < 1 || resolvedMonth > 12) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Tháng phải nằm trong khoảng từ 1 đến 12");
        }
        if (resolvedYear < 2000 || resolvedYear > 2100) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Năm phải nằm trong khoảng từ 2000 đến 2100");
        }
        return YearMonth.of(resolvedYear, resolvedMonth);
    }

    private User getCurrentUser() {
        Optional<User> principalOpt = SecurityUtils.getCurrentUserPrincipal();
        if (principalOpt.isPresent() && principalOpt.get().getUserId() != null) {
            return principalOpt.get();
        }
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmail(email)
                .or(SecurityUtils::getCurrentUserPrincipal)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private boolean isStaffRole(User user) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String roleName = user.getRole().getRoleName().trim();
        return "STAFF".equalsIgnoreCase(roleName) || "ROLE_STAFF".equalsIgnoreCase(roleName);
    }

    private boolean isManager(User user) {
        if (user != null && user.getRole() != null && user.getRole().getRoleName() != null) {
            String roleName = user.getRole().getRoleName().trim();
            if ("MANAGER".equalsIgnoreCase(roleName) || "ROLE_MANAGER".equalsIgnoreCase(roleName)) {
                return true;
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream().anyMatch(a ->
                    "ROLE_MANAGER".equalsIgnoreCase(a.getAuthority()) || "MANAGER".equalsIgnoreCase(a.getAuthority()));
        }
        return false;
    }

    private boolean isAdmin(User user) {
        if (user != null && user.getRole() != null && user.getRole().getRoleName() != null) {
            String roleName = user.getRole().getRoleName().trim();
            if ("ADMIN".equalsIgnoreCase(roleName) || "ROLE_ADMIN".equalsIgnoreCase(roleName)) {
                return true;
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream().anyMatch(a ->
                    "ROLE_ADMIN".equalsIgnoreCase(a.getAuthority()) || "ADMIN".equalsIgnoreCase(a.getAuthority()));
        }
        return false;
    }

    private Set<UUID> resolveUserDepartmentIds(User user) {
        if (user == null) {
            return Collections.emptySet();
        }
        Set<UUID> deptIds = new LinkedHashSet<>();
        if (user.getUserId() != null && userDepartmentRepository != null) {
            List<Department> fromRepo = userDepartmentRepository.findDepartmentsByUserId(user.getUserId());
            if (fromRepo != null) {
                for (Department d : fromRepo) {
                    if (d != null && !d.isDeleted() && d.getDepartmentId() != null) {
                        deptIds.add(d.getDepartmentId());
                    }
                }
            }
        }
        if (user.getUserDepartments() != null) {
            try {
                for (UserDepartment ud : user.getUserDepartments()) {
                    if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted()
                            && ud.getDepartment().getDepartmentId() != null) {
                        deptIds.add(ud.getDepartment().getDepartmentId());
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return deptIds;
    }
}
