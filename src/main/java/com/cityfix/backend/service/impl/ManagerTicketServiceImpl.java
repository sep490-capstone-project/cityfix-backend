package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.DepartmentMapper;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.request.*;
import com.cityfix.backend.model.dto.response.DepartmentResponse;
import com.cityfix.backend.model.dto.response.ManagerDepartmentResponse;
import com.cityfix.backend.model.dto.response.SuggestedAssigneeResponse;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.Priority;

import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.EmailService;
import com.cityfix.backend.service.ManagerTicketService;
import com.cityfix.backend.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.cityfix.backend.util.SecurityUtils;
import com.cityfix.backend.util.StepDagValidator;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ManagerTicketServiceImpl implements ManagerTicketService {

    private final TicketRepository ticketRepository;
    private final TicketStepRepository ticketStepRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final UserRepository userRepository;
    private final RoutingRuleRepository routingRuleRepository;
    private final DepartmentRepository departmentRepository;
    private final StepRepository stepRepository;
    private final CategoryRepository categoryRepository;
    private final SubCategoryRepository subCategoryRepository;
    private final UserDepartmentRepository userDepartmentRepository;

    private final TicketMapper ticketMapper;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final TicketStepMapper ticketStepMapper;
    private final DepartmentMapper departmentMapper;

    private final TicketService ticketService;
    private final com.cityfix.backend.service.TicketWorkflowEngine ticketWorkflowEngine;
    private final com.cityfix.backend.service.NotificationService notificationService;
    private final EmailService emailService;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final com.cityfix.backend.service.StaffDeadlineViolationService staffDeadlineViolationService;
    private final com.cityfix.backend.service.StaffAvailabilitySyncService staffAvailabilitySyncService;
    private final com.cityfix.backend.service.StaffTicketQueueService staffTicketQueueService;
    private final TicketStepSubStepRepository ticketStepSubStepRepository;
    private final StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;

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

    private Page<Ticket> hydrateTicketPageSubCategories(Page<Ticket> ticketsPage, Pageable pageable) {
        if (ticketsPage == null || ticketsPage.isEmpty()) {
            return ticketsPage;
        }
        List<Ticket> pageTickets = ticketsPage.getContent();
        List<UUID> ticketIds = pageTickets.stream()
                .map(Ticket::getTicketId)
                .filter(Objects::nonNull)
                .toList();
        if (ticketIds.isEmpty()) {
            return ticketsPage;
        }
        List<Ticket> hydrated = ticketRepository.findAllWithSubCategoriesByTicketIdIn(ticketIds);
        if (hydrated == null || hydrated.isEmpty()) {
            return ticketsPage;
        }
        Map<UUID, Ticket> hydratedById = hydrated.stream()
                .filter(t -> t != null && t.getTicketId() != null)
                .collect(Collectors.toMap(Ticket::getTicketId, t -> t, (a, b) -> a));
        List<Ticket> ordered = pageTickets.stream()
                .map(t -> t != null && t.getTicketId() != null ? hydratedById.getOrDefault(t.getTicketId(), t) : t)
                .toList();
        return new PageImpl<>(ordered, pageable, ticketsPage.getTotalElements());
    }

    private boolean isManager(User user) {
        if (user != null && user.getRole() != null) {
            try {
                if ("MANAGER".equalsIgnoreCase(user.getRole().getRoleName())) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream().anyMatch(a ->
                    a.getAuthority().equalsIgnoreCase("ROLE_MANAGER") || a.getAuthority().equalsIgnoreCase("MANAGER"));
        }
        return false;
    }

    private boolean isAdmin(User user) {
        if (user != null && user.getRole() != null) {
            try {
                if ("ADMIN".equalsIgnoreCase(user.getRole().getRoleName())) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream().anyMatch(a ->
                    a.getAuthority().equalsIgnoreCase("ROLE_ADMIN") || a.getAuthority().equalsIgnoreCase("ADMIN"));
        }
        return false;
    }

    private TicketStep createOrUpdateTicketStep(
            Ticket ticket, Step step, User assignee, AssignmentStatus status) {
        TicketStep existingStep = ticketStepRepository
                .findByTicketTicketIdAndStepStepId(ticket.getTicketId(), step.getStepId())
                .orElse(null);

        if (existingStep != null) {
            UUID previousAssigneeId = existingStep.getAssignee() != null ? existingStep.getAssignee().getUserId() : null;
            existingStep.setAssignee(assignee);
            existingStep.setStatus(status);
            TicketStep saved = ticketStepRepository.save(existingStep);
            syncStaffAvailabilityOnAssignment(previousAssigneeId, assignee, status);
            return saved;
        } else {
            TicketStep newStep = ticketStepMapper.toTicketStep(ticket, step, assignee, status);
            TicketStep saved = ticketStepRepository.save(newStep);
            syncStaffAvailabilityOnAssignment(null, assignee, status);
            return saved;
        }
    }

    private void syncStaffAvailabilityOnAssignment(UUID previousAssigneeId, User newAssignee, AssignmentStatus status) {
        if (staffAvailabilitySyncService == null) {
            return;
        }
        UUID newAssigneeId = newAssignee != null ? newAssignee.getUserId() : null;
        if (newAssigneeId != null && (status == AssignmentStatus.ASSIGNED || status == AssignmentStatus.IN_PROGRESS)) {
            staffAvailabilitySyncService.markBusy(newAssigneeId);
        }
        if (previousAssigneeId != null && !previousAssigneeId.equals(newAssigneeId)) {
            staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(previousAssigneeId);
        }
    }

    private void cascadeCancelTicketSteps(UUID ticketId) {
        List<TicketStep> steps = ticketStepRepository.findByTicketTicketId(ticketId);
        LocalDateTime now = LocalDateTime.now();
        List<TicketStep> stepsToCancel = new ArrayList<>();
        for (TicketStep step : steps) {
            if (step.getStatus() != AssignmentStatus.CANCELLED) {
                step.setStatus(AssignmentStatus.CANCELLED);
                if (step.getCompletedAt() == null) {
                    step.setCompletedAt(now);
                }
                step.setUpdatedAt(now);
                stepsToCancel.add(step);
            }
        }
        if (!stepsToCancel.isEmpty()) {
            ticketStepRepository.saveAll(stepsToCancel);
            if (staffAvailabilitySyncService != null) {
                stepsToCancel.stream()
                        .map(TicketStep::getAssignee)
                        .filter(Objects::nonNull)
                        .map(User::getUserId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .forEach(staffAvailabilitySyncService::refreshAvailabilityOnStepFreed);
            }
        }
    }

    private List<Department> getManagedDepartments(User currentUser) {
        if (currentUser == null) {
            return Collections.emptyList();
        }
        List<Department> mgrDepts = new ArrayList<>();
        Set<UUID> seenDeptIds = new LinkedHashSet<>();
        if (currentUser.getUserId() != null && userDepartmentRepository != null) {
            List<Department> fromUserDept = userDepartmentRepository.findDepartmentsByUserId(currentUser.getUserId());
            if (fromUserDept != null) {
                for (Department d : fromUserDept) {
                    if (d != null && !d.isDeleted() && d.getDepartmentId() != null && seenDeptIds.add(d.getDepartmentId())) {
                        mgrDepts.add(d);
                    }
                }
            }
        }
        if (currentUser.getUserDepartments() != null) {
            try {
                for (UserDepartment ud : currentUser.getUserDepartments()) {
                    if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted() && ud.getDepartment().getDepartmentId() != null) {
                        if (seenDeptIds.add(ud.getDepartment().getDepartmentId())) {
                            mgrDepts.add(ud.getDepartment());
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return mgrDepts;
    }

    private Set<UUID> getManagedDepartmentIds(User currentUser) {
        return getManagedDepartments(currentUser).stream()
                .filter(d -> d != null && !d.isDeleted())
                .map(Department::getDepartmentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private String normalizeLocationName(String rawName, String type) {
        if (rawName == null) {
            return null;
        }
        String cleaned = rawName.trim().replaceAll("\\s+", " ");
        if (cleaned.isEmpty()) {
            return null;
        }
        if ("PROVINCE".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(thành\\s+phố\\s+|tỉnh\\s+|tp\\.\\s*|tp\\s+)", "").trim();
        } else if ("WARD".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*)", "").trim();
        } else {
            cleaned = cleaned.replaceFirst("(?iu)^(thành\\s+phố\\s+|tỉnh\\s+|tp\\.\\s*|tp\\s+|phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*)", "").trim();
        }
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getInitiatedTickets(Pageable pageable) {
        User currentUser = getCurrentUser();
        boolean isMgr = isManager(currentUser);
        boolean isAdm = isAdmin(currentUser);

        if (!isMgr && !isAdm) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Page<Ticket> tickets;
        if (isAdm) {
            tickets = ticketRepository.findByStatus(TicketStatus.INITIATED, pageable);
        } else {
            Set<UUID> mgrDeptIds = getManagedDepartmentIds(currentUser);
            if (mgrDeptIds.isEmpty()) {
                throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
            }
            Set<com.cityfix.backend.model.enums.ManagementLevel> allowedLevels =
                    managerDepartmentAccessValidator.resolveAllowedTicketLevels(currentUser);
            tickets = ticketRepository.findInitiatedTicketsByDepartmentIds(mgrDeptIds, allowedLevels, pageable);
        }

        tickets = hydrateTicketPageSubCategories(tickets, pageable);
        Page<TicketResponse> responses = tickets.map(ticketMapper::toTicketResponse);
        enrichInitiatedTicketsDepartment(tickets.getContent(), responses.getContent());
        return responses;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getManagerAssignedDepartmentTickets(UUID departmentId, Pageable pageable) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        List<Department> mgrDepts = getManagedDepartments(currentUser);

        if (mgrDepts.isEmpty()) {
            throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
        }

        Set<UUID> mgrDeptIds = mgrDepts.stream()
                .filter(d -> d != null && !d.isDeleted())
                .map(Department::getDepartmentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        Set<UUID> targetDeptIds;
        if (departmentId != null) {
            if (!mgrDeptIds.contains(departmentId)) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
            targetDeptIds = Set.of(departmentId);
        } else {
            targetDeptIds = mgrDeptIds;
        }

        Set<com.cityfix.backend.model.enums.ManagementLevel> allowedLevels =
                managerDepartmentAccessValidator.resolveAllowedTicketLevels(currentUser);
        Page<Ticket> tickets = hydrateTicketPageSubCategories(
                ticketRepository.findTicketsByAssigneeDepartmentIds(targetDeptIds, allowedLevels, pageable),
                pageable
        );

        return tickets.map(ticket -> {
            TicketResponse response = ticketMapper.toTicketResponse(ticket);
            if (response != null) {
                List<TicketStep> allSteps = (ticket.getSteps() != null ? ticket.getSteps() : Collections.<TicketStep>emptyList())
                        .stream()
                        .filter(s -> s != null && !s.isDeleted())
                        .sorted(Comparator.comparing(TicketStep::getStepNumber, Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(TicketStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(TicketStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                        .toList();
                response.setSteps(ticketStepMapper.toTicketStepResponseList(allSteps));
            }
            return response;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getDepartmentTickets(
            UUID departmentId,

            Priority priority,
            TicketStatus status,
            Pageable pageable) {
        User currentUser = getCurrentUser();
        boolean isMgr = isManager(currentUser);
        boolean isAdm = isAdmin(currentUser);

        if (!isMgr && !isAdm) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        UUID targetDeptId;
        if (isMgr) {
            List<Department> mgrDepts = getManagedDepartments(currentUser);
            if (mgrDepts.isEmpty()) {
                throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
            }
            Set<UUID> mgrDeptIds = mgrDepts.stream()
                    .filter(d -> d != null && !d.isDeleted())
                    .map(Department::getDepartmentId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (departmentId != null) {
                if (!mgrDeptIds.contains(departmentId)) {
                    throw new AppException(ErrorCode.FORBIDDEN);
                }
                targetDeptId = departmentId;
            } else {
                targetDeptId = mgrDepts.get(0).getDepartmentId();
            }
        } else {
            // ADMIN
            List<Department> adminDepts = getManagedDepartments(currentUser);
            if (departmentId != null) {
                targetDeptId = departmentId;
            } else if (!adminDepts.isEmpty()) {
                targetDeptId = adminDepts.get(0).getDepartmentId();
            } else {
                throw new AppException(ErrorCode.INVALID_REQUEST);
            }
        }

        Set<com.cityfix.backend.model.enums.ManagementLevel> allowedLevels = isMgr
                ? managerDepartmentAccessValidator.resolveAllowedTicketLevels(currentUser)
                : EnumSet.allOf(com.cityfix.backend.model.enums.ManagementLevel.class);

        Page<Ticket> tickets = hydrateTicketPageSubCategories(
                ticketRepository.findTicketsByDepartmentAndCriteria(targetDeptId, priority, status, allowedLevels, pageable),
                pageable
        );
        Page<TicketResponse> responses = tickets.map(ticketMapper::toTicketResponse);

        Department targetDept = departmentRepository.findById(targetDeptId).orElse(null);
        String targetDeptName = targetDept != null ? targetDept.getName() : null;

        responses.forEach(res -> {
            if (res.getDepartmentId() == null) {
                res.setDepartmentId(targetDeptId);
                res.setDepartmentName(targetDeptName);
            }
        });

        return responses;
    }

    private void enrichInitiatedTicketsDepartment(List<Ticket> tickets, List<TicketResponse> responses) {
        if (tickets == null || responses == null || tickets.isEmpty() || responses.isEmpty()) {
            return;
        }

        Set<UUID> categoryIdsToFetch = new HashSet<>();
        for (int i = 0; i < tickets.size(); i++) {
            Ticket t = tickets.get(i);
            TicketResponse res = responses.get(i);
            UUID catId = getTicketCategoryId(t);
            if (res.getDepartmentId() == null && catId != null) {
                categoryIdsToFetch.add(catId);
            }
        }

        if (categoryIdsToFetch.isEmpty()) {
            return;
        }

        List<RoutingRule> rules = routingRuleRepository.findByCategoryCategoryIdInAndIsDeletedFalse(categoryIdsToFetch);
        if (rules == null || rules.isEmpty()) {
            return;
        }

        Map<UUID, List<RoutingRule>> rulesByCategory = rules.stream()
                .filter(r -> r.getCategory() != null && r.getCategory().getCategoryId() != null)
                .collect(Collectors.groupingBy(r -> r.getCategory().getCategoryId()));

        for (int i = 0; i < tickets.size(); i++) {
            Ticket t = tickets.get(i);
            TicketResponse res = responses.get(i);
            UUID catId = getTicketCategoryId(t);
            if (res.getDepartmentId() == null && catId != null) {
                List<RoutingRule> categoryRules = rulesByCategory.get(catId);
                if (categoryRules != null && !categoryRules.isEmpty()) {
                    String address = t.getAddress() != null ? t.getAddress().toLowerCase() : "";
                    Department matchedDept = categoryRules.stream()
                            .filter(rule -> {
                                String ruleProvince = rule.getProvince();
                                String normRuleProvince = normalizeLocationName(ruleProvince, "PROVINCE");
                                boolean provinceMatch = ruleProvince == null || ruleProvince.isBlank()
                                        || address.contains(ruleProvince.trim().toLowerCase())
                                        || (normRuleProvince != null && !normRuleProvince.isEmpty()
                                            && address.contains(normRuleProvince.toLowerCase()));

                                String ruleWard = rule.getWard();
                                String normRuleWard = normalizeLocationName(ruleWard, "WARD");
                                boolean wardMatch = ruleWard == null || ruleWard.isBlank()
                                        || address.contains(ruleWard.trim().toLowerCase())
                                        || (normRuleWard != null && !normRuleWard.isEmpty()
                                            && address.contains(normRuleWard.toLowerCase()));
                                return provinceMatch && wardMatch;
                            })
                            .sorted((r1, r2) -> {
                                boolean r1HasWard = r1.getWard() != null && !r1.getWard().isBlank();
                                boolean r2HasWard = r2.getWard() != null && !r2.getWard().isBlank();
                                return Boolean.compare(r2HasWard, r1HasWard);
                            })
                            .map(RoutingRule::getDepartment)
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null);

                    if (matchedDept != null) {
                        res.setDepartmentId(matchedDept.getDepartmentId());
                        res.setDepartmentName(matchedDept.getName());
                    }
                }
            }
        }
    }

    private UUID getTicketCategoryId(Ticket ticket) {
        if (ticket != null && ticket.getSubCategories() != null && !ticket.getSubCategories().isEmpty()) {
            TicketSubCategory tsc = ticket.getSubCategories().get(0);
            if (tsc != null && tsc.getSubCategory() != null && tsc.getSubCategory().getCategory() != null) {
                return tsc.getSubCategory().getCategory().getCategoryId();
            }
        }
        return null;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ManagerDepartmentResponse> getManagerDepartments() {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        List<Department> departments = getManagedDepartments(currentUser);
        if (departments.isEmpty()) {
            return Collections.emptyList();
        }

        List<ManagerDepartmentResponse> result = new ArrayList<>();
        for (Department dept : departments) {
            List<User> activeStaffs = userDepartmentRepository.findActiveStaffByDepartmentId(dept.getDepartmentId());
            if (activeStaffs.isEmpty()) {
                activeStaffs = userRepository.findActiveStaffByDepartmentId(dept.getDepartmentId());
            }

            List<ManagerDepartmentResponse.StaffSummaryResponse> staffResponses = activeStaffs.stream()
                    .map(staff -> ManagerDepartmentResponse.StaffSummaryResponse.builder()
                            .userId(staff.getUserId())
                            .username(staff.getEmail())
                            .fullName(staff.getFullName())
                            .email(staff.getEmail())
                            .phoneNumber(staff.getPhoneNumber())
                            .build())
                    .toList();

            result.add(ManagerDepartmentResponse.builder()
                    .departmentId(dept.getDepartmentId())
                    .departmentName(dept.getName())
                    .contactEmail(dept.getContactEmail())
                    .phoneNumber(dept.getPhoneNumber())
                    .staffs(staffResponses)
                    .build());
        }

        return result;
    }

    @Override
    @Transactional
    public TicketResponse reviewTicket(UUID ticketId, ReviewTicketRequest request) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);

        if (ticket.getStatus() != TicketStatus.INITIATED) {
            throw new AppException(ErrorCode.TICKET_NOT_INITIATED);
        }

        List<SubCategory> subCategories = validateAndFetchSubCategories(request.getSubCategoryIds());

        Map<UUID, Step> stepMap = validateAndFetchSteps(request.getSteps());
        Map<UUID, User> assigneeMap = validateAndFetchAssignees(request.getSteps());

        Set<UUID> allMasterStepIds = request.getSteps().stream()
                .map(ReviewTicketRequest.StepAssignmentRequest::getStepId)
                .collect(Collectors.toSet());

        if(allMasterStepIds.size() != request.getSteps().size()) {
            throw new AppException(ErrorCode.DUPLICATE_STEP_ASSIGNMENT);
        }

        Map<UUID, Set<UUID>> adjacencyMap = new HashMap<>();
        for (ReviewTicketRequest.StepAssignmentRequest stepReq : request.getSteps()) {
            Set<UUID> deps = stepReq.getDependsOnStepIds() != null
                    ? new HashSet<>(stepReq.getDependsOnStepIds())
                    : Collections.emptySet();
            adjacencyMap.put(stepReq.getStepId(), deps);
        }
        StepDagValidator.validateDag(allMasterStepIds, adjacencyMap);

        if (request.getIsLifeThreatening() != null) {
            ticket.setIsLifeThreatening(request.getIsLifeThreatening());
        }
        if (request.getReviewNote() != null) {
            ticket.setReviewNote(request.getReviewNote());
        }

        updateTicketSubCategories(ticket, subCategories);

        // Xử lý Hibernate Collection: Ticket_Step (Quy trình 2 pha & kích hoạt/đưa vào hàng chờ Anchor Steps)
        List<TicketStep> startedAnchorSteps = updateTicketSteps(ticket, request.getSteps(), stepMap, assigneeMap);

        // Chuyển trạng thái vé: IN_PROGRESS nếu có ít nhất 1 bước mốc tự động bắt đầu, ngược lại ASSIGNED (vào hàng chờ)
        TicketStatus prevStatus = ticket.getStatus();
        TicketStatus targetTicketStatus = startedAnchorSteps.isEmpty() ? TicketStatus.ASSIGNED : TicketStatus.IN_PROGRESS;
        ticket.setStatus(targetTicketStatus);
        ticket.setNeedsManualReview(false);

        // Tính toán hạn chót (deadline) của Ticket từ hạn chót trễ nhất của các bước
        ticket.setDeadline(resolveTicketDeadline(ticket));

        ticket = ticketRepository.save(ticket);

        String historyNote = (request.getReviewNote() != null && !request.getReviewNote().isBlank())
                ? request.getReviewNote()
                : (targetTicketStatus == TicketStatus.IN_PROGRESS
                    ? "Duyệt thủ công vé thành công, chuyển sang Đang xử lý"
                    : "Duyệt thủ công vé thành công, đưa vào hàng chờ xử lý (ASSIGNED) do nhân viên đang bận");
        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, currentUser, ActionType.MANUAL_APPROVED, prevStatus, targetTicketStatus, historyNote
        );
        ticketHistoryRepository.save(history);

        for (TicketStep anchorStep : startedAnchorSteps) {
            TicketHistory stepHistory = ticketHistoryMapper.toTicketHistory(
                    ticket, currentUser, ActionType.WORK_STARTED, targetTicketStatus, targetTicketStatus,
                    "Bắt đầu thực hiện bước mốc: " + (anchorStep.getStep() != null ? anchorStep.getStep().getStepName() : anchorStep.getId())
            );
            ticketHistoryRepository.save(stepHistory);
            notificationService.notifyStepStarted(anchorStep, currentUser);
        }

        if (notificationService != null && ticket.getSteps() != null) {
            for (TicketStep assignedStep : ticket.getSteps()) {
                if (assignedStep != null && !assignedStep.isDeleted() && assignedStep.getAssignee() != null) {
                    notificationService.notifyStepAssigned(assignedStep, currentUser);
                }
            }
        }

        //Gửi thông báo
        sendReviewSuccessNotification(ticket);
        if (notificationService != null) {
            notificationService.notifySosTicketStatusChanged(ticket, prevStatus, targetTicketStatus);
        }

        return ticketMapper.toTicketResponse(ticket);
    }

    private LocalDateTime resolveTicketDeadline(Ticket ticket) {
        if (ticket == null) return null;
        LocalDateTime calculated = ticketService.calculateTicketDeadline(ticket);
        if (calculated != null) {
            return calculated;
        }
        if (ticket.getSteps() != null && !ticket.getSteps().isEmpty()) {
            return ticket.getSteps().stream()
                    .filter(Objects::nonNull)
                    .filter(s -> !s.isDeleted())
                    .filter(s -> s.getStatus() != AssignmentStatus.CANCELLED)
                    .map(TicketStep::getDeadline)
                    .filter(Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(null);
        }
        return null;
    }

    private List<SubCategory> validateAndFetchSubCategories(List<UUID> subCategoryIds) {
        if (subCategoryIds == null || subCategoryIds.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Danh sách sự cố phụ không được để trống");
        }
        Set<UUID> uniqueSubCatIds = new HashSet<>(subCategoryIds);
        if (uniqueSubCatIds.size() != subCategoryIds.size()) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Danh sách sự cố phụ không được chứa ID trùng lặp");
        }
        List<SubCategory> subCategories = subCategoryRepository.findAllById(subCategoryIds);
        if (subCategories.size() != subCategoryIds.size()) {
            throw new AppException(ErrorCode.SUBCATEGORY_NOT_FOUND);
        }
        for (SubCategory sc : subCategories) {
            if (!sc.isActive() || sc.isDeleted()) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Sự cố phụ '" + sc.getName() + "' đã bị vô hiệu hóa hoặc bị xóa");
            }
        }
        return subCategories;
    }

    private Map<UUID, Step> validateAndFetchSteps(List<ReviewTicketRequest.StepAssignmentRequest> stepRequests) {
        if (stepRequests == null || stepRequests.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Danh sách bước xử lý không được để trống");
        }
        Set<UUID> uniqueStepIds = new HashSet<>();
        for (ReviewTicketRequest.StepAssignmentRequest stepReq : stepRequests) {
            if (!uniqueStepIds.add(stepReq.getStepId())) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Danh sách bước xử lý chứa stepId trùng lặp: " + stepReq.getStepId());
            }
            if (stepReq.getDeadline() != null && stepReq.getDeadline().isBefore(LocalDateTime.now())) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Hạn chót của bước xử lý không được ở quá khứ");
            }
        }
        List<Step> stepEntities = stepRepository.findAllById(uniqueStepIds);
        if (stepEntities.size() != uniqueStepIds.size() || stepEntities.stream().anyMatch(Step::isDeleted)) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }
        return stepEntities.stream().collect(Collectors.toMap(Step::getStepId, Function.identity()));
    }

    private Map<UUID, User> validateAndFetchAssignees(List<ReviewTicketRequest.StepAssignmentRequest> stepRequests) {
        Set<UUID> assigneeIds = stepRequests.stream()
                .map(ReviewTicketRequest.StepAssignmentRequest::getAssigneeId)
                .collect(Collectors.toSet());
        List<User> assignees = userRepository.findAllById(assigneeIds);
        if (assignees.size() != assigneeIds.size()) {
            throw new AppException(ErrorCode.ACCOUNT_NOT_FOUND, "Không tìm thấy một số nhân viên được phân công");
        }
        for (User staff : assignees) {
            if (staff.isDeleted() || staff.getStatus() != com.cityfix.backend.model.enums.UserStatus.ACTIVE) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Nhân viên '" + staff.getFullName() + "' không còn hoạt động");
            }
            if (!isStaffRole(staff)) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Người được phân công bước xử lý phải có vai trò STAFF");
            }
        }

        // Batch query kiểm tra phòng ban qua bảng user_department để tránh N+1 query
        Set<UUID> staffsToCheck = assignees.stream()
                .filter(staff -> !hasActiveDepartmentInMemory(staff))
                .map(User::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Set<UUID> userIdsWithNNDept = (staffsToCheck.isEmpty() || userDepartmentRepository == null)
                ? Collections.emptySet()
                : userDepartmentRepository.findUserIdsWithDepartment(staffsToCheck);

        for (User staff : assignees) {
            boolean hasDept = hasActiveDepartmentInMemory(staff)
                    || userIdsWithNNDept.contains(staff.getUserId());
            if (!hasDept) {
                throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT, "Nhân viên '" + staff.getFullName() + "' không thuộc phòng ban nào");
            }
        }
        return assignees.stream().collect(Collectors.toMap(User::getUserId, Function.identity()));
    }

    private boolean isStaffRole(User user) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String roleName = user.getRole().getRoleName().trim();
        return "STAFF".equalsIgnoreCase(roleName) || "ROLE_STAFF".equalsIgnoreCase(roleName);
    }

    private boolean hasActiveDepartmentInMemory(User user) {
        if (user == null || user.getUserDepartments() == null) {
            return false;
        }
        try {
            return user.getUserDepartments().stream()
                    .anyMatch(ud -> ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted());
        } catch (Exception ignored) {
            return false;
        }
    }

    private void updateTicketSubCategories(Ticket ticket, List<SubCategory> subCategories) {
        if (ticket.getSubCategories() == null) {
            ticket.setSubCategories(new ArrayList<>());
        }

        Set<UUID> targetSubCatIds = subCategories.stream()
                .map(SubCategory::getSubCategoryId)
                .collect(Collectors.toSet());

        // 1. Loại bỏ các subcategory không còn nằm trong danh sách review
        ticket.getSubCategories().removeIf(tsc ->
                tsc.getSubCategory() == null || !targetSubCatIds.contains(tsc.getSubCategory().getSubCategoryId()));

        // 2. Xác định các subcategory đã tồn tại sẵn để giữ nguyên (tránh vi phạm unique constraint uk_ticket_subcategory)
        Set<UUID> existingSubCatIds = ticket.getSubCategories().stream()
                .filter(tsc -> tsc.getSubCategory() != null)
                .map(tsc -> tsc.getSubCategory().getSubCategoryId())
                .collect(Collectors.toSet());

        // 3. Chỉ thêm mới những subcategory chưa từng có
        for (SubCategory sc : subCategories) {
            if (!existingSubCatIds.contains(sc.getSubCategoryId())) {
                TicketSubCategory tsc = TicketSubCategory.builder()
                        .ticket(ticket)
                        .subCategory(sc)
                        .build();
                ticket.getSubCategories().add(tsc);
            }
        }
    }

    private List<TicketStep> updateTicketSteps(Ticket ticket, List<ReviewTicketRequest.StepAssignmentRequest> stepRequests,
                                               Map<UUID, Step> stepMap, Map<UUID, User> assigneeMap) {
        if (ticket.getSteps() == null) {
            ticket.setSteps(new ArrayList<>());
        }

        Set<UUID> targetStepIds = stepRequests.stream()
                .map(ReviewTicketRequest.StepAssignmentRequest::getStepId)
                .collect(Collectors.toSet());

        // 1. Loại bỏ các step không còn nằm trong danh sách review
        Set<UUID> previousAssigneeIds = ticket.getSteps().stream()
                .filter(Objects::nonNull)
                .map(TicketStep::getAssignee)
                .filter(Objects::nonNull)
                .map(User::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        ticket.getSteps().removeIf(ts -> ts.getStep() == null || !targetStepIds.contains(ts.getStep().getStepId()));

        Map<UUID, TicketStep> existingStepMap = ticket.getSteps().stream()
                .filter(ts -> ts.getStep() != null)
                .collect(Collectors.toMap(ts -> ts.getStep().getStepId(), Function.identity(), (a, b) -> a));
        Set<UUID> newlyCreatedMasterStepIds = new HashSet<>();

        LocalDateTime now = LocalDateTime.now();

        // Pha 1: Tạo/Cập nhật các entity TicketStep để có ID thực tế và tự động gán stepNumber theo thứ tự từ trên xuống (1, 2, 3...)
        for (int i = 0; i < stepRequests.size(); i++) {
            ReviewTicketRequest.StepAssignmentRequest stepReq = stepRequests.get(i);
            int stepNumber = i + 1;
            Step step = stepMap.get(stepReq.getStepId());
            User assignee = assigneeMap.get(stepReq.getAssigneeId());
            LocalDateTime deadline = stepReq.getDeadline();

            TicketStep ticketStep = existingStepMap.get(stepReq.getStepId());
            if (ticketStep != null) {
                ticketStep.setAssignee(assignee);
                ticketStep.setStatus(AssignmentStatus.ASSIGNED);
                ticketStep.setStepNumber(stepNumber);
                ticketStep.setIsPDF(step != null && Boolean.TRUE.equals(step.getIsPDF()));
                ticketStep.setIsImage(step != null && Boolean.TRUE.equals(step.getIsImage()));
                ticketStep.setDeadline(deadline);
                ticketStep.setNotes(stepReq.getNotes());
                ticketStep.setUpdatedAt(now);
            } else {
                ticketStep = ticketStepMapper.toTicketStepWithTimeline(
                        ticket, step, assignee, AssignmentStatus.ASSIGNED,
                        null, deadline, stepReq.getNotes()
                );
                if (ticketStep == null) {
                    ticketStep = TicketStep.builder()
                            .ticket(ticket)
                            .step(step)
                            .assignee(assignee)
                            .status(AssignmentStatus.ASSIGNED)
                            .stepNumber(stepNumber)
                            .isPDF(step != null && Boolean.TRUE.equals(step.getIsPDF()))
                            .isImage(step != null && Boolean.TRUE.equals(step.getIsImage()))
                            .deadline(deadline)
                            .notes(stepReq.getNotes())
                            .dependsOn(new HashSet<>())
                            .build();
                } else {
                    ticketStep.setStepNumber(stepNumber);
                    ticketStep.setIsPDF(step != null && Boolean.TRUE.equals(step.getIsPDF()));
                    ticketStep.setIsImage(step != null && Boolean.TRUE.equals(step.getIsImage()));
                    ticketStep.setDeadline(deadline);
                    ticketStep.setNotes(stepReq.getNotes());
                    if (ticketStep.getDependsOn() == null) {
                        ticketStep.setDependsOn(new HashSet<>());
                    }
                }
                ticket.getSteps().add(ticketStep);
                newlyCreatedMasterStepIds.add(stepReq.getStepId());
            }
        }

        // Lưu các entity TicketStep xuống DB để sinh ID thực tế
        List<TicketStep> savedSteps = ticketStepRepository.saveAll(ticket.getSteps());
        if (ticket.getSteps() == null) {
            ticket.setSteps(new ArrayList<>(savedSteps));
        } else if (ticket.getSteps() != savedSteps) {
            List<TicketStep> copy = new ArrayList<>(savedSteps);
            ticket.getSteps().clear();
            ticket.getSteps().addAll(copy);
        }

        // Lưu map tra cứu Map<UUID, TicketStep> masterStepToTicketStepMap
        Map<UUID, TicketStep> masterStepToTicketStepMap = new HashMap<>();
        for (TicketStep ts : ticket.getSteps()) {
            if (ts.getStep() != null && ts.getStep().getStepId() != null) {
                masterStepToTicketStepMap.put(ts.getStep().getStepId(), ts);
            }
        }

        // Pha 2: Dựa trên dependsOnStepIds (danh sách master step ID), map sang TicketStep thực thể tương ứng và nạp vào step.getDependsOn()
        for (ReviewTicketRequest.StepAssignmentRequest stepReq : stepRequests) {
            TicketStep currentStep = masterStepToTicketStepMap.get(stepReq.getStepId());
            if (currentStep != null) {
                Set<TicketStep> dependsOnSet = new HashSet<>();
                if (stepReq.getDependsOnStepIds() != null) {
                    for (UUID masterDepId : stepReq.getDependsOnStepIds()) {
                        TicketStep depTicketStep = masterStepToTicketStepMap.get(masterDepId);
                        if (depTicketStep != null) {
                            dependsOnSet.add(depTicketStep);
                        }
                    }
                }
                currentStep.setDependsOn(dependsOnSet);
            }
        }

        // Khóa hàng đợi của các Staff nhận anchor step theo thứ tự UUID tăng dần (chống race condition 2 ticket cùng tự lên IN_PROGRESS & tránh deadlock)
        if (staffTicketQueueService != null) {
            ticket.getSteps().stream()
                    .filter(s -> s != null && (s.getDependsOn() == null || s.getDependsOn().isEmpty()))
                    .map(TicketStep::getAssignee)
                    .filter(Objects::nonNull)
                    .map(User::getUserId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .sorted()
                    .forEach(staffTicketQueueService::lockStaffQueue);
        }

        // Kích hoạt Anchor Steps: chỉ tự động chuyển sang IN_PROGRESS nếu nhân viên chưa có bước nào IN_PROGRESS;
        // nếu nhân viên đã có >= 1 bước IN_PROGRESS thì giữ ASSIGNED và đưa vào hàng chờ Priority FIFO
        List<TicketStep> startedAnchorSteps = new ArrayList<>();
        Set<UUID> staffIdsWithInProgressInTx = new HashSet<>();
        Map<UUID, LocalDateTime> lastQueuedAtInTx = new HashMap<>();
        for (TicketStep step : ticket.getSteps()) {
            if (step.getDependsOn() == null || step.getDependsOn().isEmpty()) {
                UUID assigneeId = step.getAssignee() != null ? step.getAssignee().getUserId() : null;
                boolean alreadyInProgress = assigneeId != null && (
                        staffIdsWithInProgressInTx.contains(assigneeId)
                                || (staffTicketQueueService != null && staffTicketQueueService.hasInProgressStep(assigneeId))
                );
                if (!alreadyInProgress) {
                    step.setStatus(AssignmentStatus.IN_PROGRESS);
                    step.setStartedAt(now);
                    step.setQueuedAt(null);
                    if (step.getDeadline() == null && step.getStep() != null && step.getStep().getDuration() != null && step.getStep().getDuration() > 0) {
                        step.setDeadline(now.plusHours(step.getStep().getDuration()));
                    }
                    startedAnchorSteps.add(step);
                    if (assigneeId != null) {
                        staffIdsWithInProgressInTx.add(assigneeId);
                    }
                } else {
                    step.setStatus(AssignmentStatus.ASSIGNED);
                    step.setStartedAt(null);
                    LocalDateTime baseQueueTime = lastQueuedAtInTx.containsKey(assigneeId)
                            ? lastQueuedAtInTx.get(assigneeId).plusNanos(1_000_000L)
                            : (staffTicketQueueService != null
                                ? staffTicketQueueService.nextQueueTimestamp(assigneeId, now)
                                : now);
                    step.setQueuedAt(baseQueueTime);
                    lastQueuedAtInTx.put(assigneeId, baseQueueTime);
                }
            } else {
                step.setStatus(AssignmentStatus.ASSIGNED);
                step.setStartedAt(null);
                step.setQueuedAt(null);
            }
            step.setUpdatedAt(now);
        }

        savedSteps = ticketStepRepository.saveAll(ticket.getSteps());
        if (ticket.getSteps() == null) {
            ticket.setSteps(new ArrayList<>(savedSteps));
        } else if (ticket.getSteps() != savedSteps) {
            List<TicketStep> copy = new ArrayList<>(savedSteps);
            ticket.getSteps().clear();
            ticket.getSteps().addAll(copy);
        }
        if (ticketWorkflowEngine != null && !newlyCreatedMasterStepIds.isEmpty()) {
            List<TicketStep> newlyCreatedTicketSteps = ticket.getSteps().stream()
                    .filter(Objects::nonNull)
                    .filter(ts -> ts.getStep() != null && newlyCreatedMasterStepIds.contains(ts.getStep().getStepId()))
                    .toList();
            if (!newlyCreatedTicketSteps.isEmpty()) {
                ticketWorkflowEngine.cloneSubStepsForTicketSteps(newlyCreatedTicketSteps);
            }
        }
        if (staffAvailabilitySyncService != null) {
            Set<UUID> currentAssigneeIds = ticket.getSteps().stream()
                    .filter(Objects::nonNull)
                    .map(TicketStep::getAssignee)
                    .filter(Objects::nonNull)
                    .map(User::getUserId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            for (UUID assignedId : currentAssigneeIds) {
                staffAvailabilitySyncService.markBusy(assignedId);
            }
            for (UUID oldAssigneeId : previousAssigneeIds) {
                if (!currentAssigneeIds.contains(oldAssigneeId)) {
                    staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(oldAssigneeId);
                }
            }
        }
        return startedAnchorSteps;
    }

    private void sendReviewSuccessNotification(Ticket ticket) {
        User creator = ticket.getUser();
        if (creator == null) return;

        String title = "Sự cố của bạn đã được tiếp nhận và xử lý";
        String message = "Phản ánh của bạn đã được quản lý phê duyệt và chuyển cho cán bộ chuyên trách tiến hành xử lý.";

        notificationService.createAndSendNotification(ticket, List.of(creator), title, message);

        if (creator.getEmail() != null && !creator.getEmail().isBlank()) {
            try {
                // Email sending is disabled; notification is saved to DB and sent via WebSocket
                log.debug("Ticket status email skipped (saved to DB only): {}", ticket.getTicketId());
            } catch (Exception e) {
                log.error("Lỗi khi gửi email notification cho vé {}: {}", ticket.getTicketId(), e.getMessage());
            }
        }
    }

    private void sendRejectNotification(Ticket ticket, String reason) {
        User creator = ticket.getUser();
        if (creator == null) return;

        String title = "Sự cố của bạn đã bị từ chối tiếp nhận";
        String message = "Phản ánh của bạn đã bị từ chối với lý do: " + reason;

        notificationService.createAndSendNotification(ticket, List.of(creator), title, message);

        if (creator.getEmail() != null && !creator.getEmail().isBlank()) {
            try {
                // Email sending is disabled; notification is saved to DB and sent via WebSocket
                log.debug("Ticket status email skipped (saved to DB only): {}", ticket.getTicketId());
            } catch (Exception e) {
                log.error("Lỗi khi gửi email notification cho vé {}: {}", ticket.getTicketId(), e.getMessage());
            }
        }
    }

    @Override
    @Transactional
    public TicketResponse rejectInitiatedTicket(UUID ticketId, String reason) {
        User currentUser = getCurrentUser();

        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);

        if (ticket.getStatus() != TicketStatus.INITIATED) {
            throw new AppException(ErrorCode.TICKET_NOT_INITIATED);
        }

        String finalReason = (reason == null || reason.trim().isEmpty()) ? "Không có lý do từ chối" : reason;

        ticket.setStatus(TicketStatus.REJECTED);
        ticket.setNeedsManualReview(false);
        ticket.setReviewNote(finalReason);

        cascadeCancelTicketSteps(ticketId);

        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, currentUser, ActionType.REJECTED, TicketStatus.INITIATED, TicketStatus.REJECTED, finalReason
        );
        ticketHistoryRepository.save(history);

        ticket = ticketRepository.save(ticket);
        sendRejectNotification(ticket, finalReason);
        return ticketMapper.toTicketResponse(ticket);
    }

    @Override
    @Transactional
    public TicketStepResponse updateTicketStepDeadline(UUID ticketStepId, UpdateTicketStepDeadlineRequest request) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        if (request.getDeadline() != null && request.getDeadline().isBefore(LocalDateTime.now())) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        TicketStep ticketStep = ticketStepRepository.findById(ticketStepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        managerDepartmentAccessValidator.validateStepAccess(currentUser, ticketStep, false);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime oldDeadline = ticketStep.getDeadline();
        boolean wasOverdue = oldDeadline != null && oldDeadline.isBefore(now) && isStepPendingOrActive(ticketStep);

        if (staffDeadlineViolationService != null && isStepPendingOrActive(ticketStep)) {
            staffDeadlineViolationService.recordViolationIfOverdue(ticketStep, now);
        }
        ticketStepMapper.updateDeadline(request, ticketStep);
        if (request.getDeadline() != null) {
            ticketStep.setDeadline(request.getDeadline());
        }
        ticketStep.setUpdatedAt(now);
        ticketStep = ticketStepRepository.save(ticketStep);

        List<TicketStep> cascadedSteps = Collections.emptyList();
        Map<UUID, LocalDateTime> oldDeadlinesByStepId = new HashMap<>();
        Map<UUID, Boolean> wasOverdueByStepId = new HashMap<>();

        Ticket ticket = ticketStep.getTicket();
        if (ticket != null) {
            List<TicketStep> steps = null;
            if (ticket.getTicketId() != null) {
                steps = ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticket.getTicketId());
            }
            if (steps == null || steps.isEmpty()) {
                steps = ticket.getSteps();
            }
            if (steps != null && !steps.isEmpty()) {
                for (TicketStep s : steps) {
                    if (s != null && s.getId() != null) {
                        LocalDateTime sOld = s.getDeadline();
                        oldDeadlinesByStepId.put(s.getId(), sOld);
                        wasOverdueByStepId.put(s.getId(), sOld != null && sOld.isBefore(now) && isStepPendingOrActive(s));
                    }
                }
                List<TicketStep> cascaded = cascadeSubsequentStepDeadlines(steps, ticketStep, now);
                if (!cascaded.isEmpty()) {
                    ticketStepRepository.saveAll(cascaded);
                    cascadedSteps = cascaded;
                }
                if (ticket.getSteps() == null) {
                    ticket.setSteps(new ArrayList<>(steps));
                } else if (ticket.getSteps() != steps) {
                    ticket.getSteps().clear();
                    ticket.getSteps().addAll(steps);
                }
            }
            ticket.setDeadline(resolveTicketDeadline(ticket));
            ticketRepository.save(ticket);
        }

        if (notificationService != null) {
            notificationService.notifyStepDeadlineUpdatedForStaff(
                    ticketStep, oldDeadline, ticketStep.getDeadline(), wasOverdue, currentUser
            );
            for (TicketStep cascadedStep : cascadedSteps) {
                if (cascadedStep != null) {
                    LocalDateTime cascadedOld = cascadedStep.getId() != null
                            ? oldDeadlinesByStepId.get(cascadedStep.getId())
                            : null;
                    boolean cascadedWasOverdue = cascadedStep.getId() != null
                            && Boolean.TRUE.equals(wasOverdueByStepId.get(cascadedStep.getId()));
                    notificationService.notifyStepDeadlineUpdatedForStaff(
                            cascadedStep, cascadedOld, cascadedStep.getDeadline(), cascadedWasOverdue, currentUser
                    );
                }
            }
        }

        return ticketStepMapper.toTicketStepResponse(ticketStep);
    }

    @Override
    @Transactional
    public List<TicketStepResponse> updateTicketStepDeadlines(UUID ticketId, UpdateTicketStepDeadlinesRequest request) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);

        List<TicketStep> steps = ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId);
        Map<UUID, TicketStep> stepMap = steps.stream()
                .collect(Collectors.toMap(TicketStep::getId, java.util.function.Function.identity()));

        Map<UUID, LocalDateTime> requestedDeadlines = new HashMap<>();
        for (StepDeadlineItem item : request.getStepDeadlines()) {
            if (item.getDeadline() != null && item.getDeadline().isBefore(LocalDateTime.now())) {
                throw new AppException(ErrorCode.INVALID_REQUEST);
            }
            TicketStep step = stepMap.get(item.getTicketStepId());
            if (step == null) {
                throw new AppException(ErrorCode.STEP_NOT_FOUND);
            }
            requestedDeadlines.put(item.getTicketStepId(), item.getDeadline());
        }

        LocalDateTime now = LocalDateTime.now();
        List<TicketStep> sortedSteps = steps.stream()
                .sorted(Comparator.comparing(TicketStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(TicketStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.toList());

        Map<UUID, LocalDateTime> oldDeadlinesByStepId = new HashMap<>();
        Map<UUID, Boolean> wasOverdueByStepId = new HashMap<>();
        for (TicketStep step : sortedSteps) {
            if (step != null && step.getId() != null) {
                LocalDateTime oldDl = step.getDeadline();
                oldDeadlinesByStepId.put(step.getId(), oldDl);
                wasOverdueByStepId.put(step.getId(), oldDl != null && oldDl.isBefore(now) && isStepPendingOrActive(step));
            }
        }

        boolean cascade = false;
        LocalDateTime prevDeadline = null;
        for (TicketStep step : sortedSteps) {
            if (requestedDeadlines.containsKey(step.getId())) {
                LocalDateTime newDeadline = requestedDeadlines.get(step.getId());
                if (staffDeadlineViolationService != null && isStepPendingOrActive(step)) {
                    staffDeadlineViolationService.recordViolationIfOverdue(step, now);
                }
                if (cascade && prevDeadline != null && isStepPendingOrActive(step)) {
                    step.setStartedAt(prevDeadline);
                }
                step.setDeadline(newDeadline);
                step.setUpdatedAt(now);
                prevDeadline = newDeadline;
                cascade = true;
            } else if (cascade && prevDeadline != null && isStepPendingOrActive(step)) {
                if (staffDeadlineViolationService != null) {
                    staffDeadlineViolationService.recordViolationIfOverdue(step, now);
                }
                int duration = (step.getStep() != null && step.getStep().getDuration() != null && step.getStep().getDuration() > 0)
                        ? step.getStep().getDuration()
                        : 0;
                LocalDateTime nextStart = prevDeadline;
                LocalDateTime nextDeadline = nextStart.plusHours(duration);
                ticketStepMapper.updateTicketStepTimeline(nextStart, nextDeadline, now, step);
                step.setStartedAt(nextStart);
                step.setDeadline(nextDeadline);
                step.setUpdatedAt(now);
                prevDeadline = nextDeadline;
            } else {
                prevDeadline = step.getDeadline();
            }
        }

        steps = ticketStepRepository.saveAll(steps);

        if (ticket.getSteps() == null) {
            ticket.setSteps(new ArrayList<>(steps));
        } else if (ticket.getSteps() != steps) {
            ticket.getSteps().clear();
            ticket.getSteps().addAll(steps);
        }
        ticket.setDeadline(resolveTicketDeadline(ticket));
        ticketRepository.save(ticket);

        if (notificationService != null) {
            for (TicketStep step : sortedSteps) {
                if (step != null && !step.isDeleted()) {
                    LocalDateTime oldDl = step.getId() != null ? oldDeadlinesByStepId.get(step.getId()) : null;
                    boolean wasOverdue = step.getId() != null && Boolean.TRUE.equals(wasOverdueByStepId.get(step.getId()));
                    notificationService.notifyStepDeadlineUpdatedForStaff(
                            step, oldDl, step.getDeadline(), wasOverdue, currentUser
                    );
                }
            }
        }

        return ticketStepMapper.toTicketStepResponseList(steps);
    }

    private boolean isStepPendingOrActive(TicketStep step) {
        if (step == null || step.isDeleted()) return false;
        AssignmentStatus status = step.getStatus();
        return status != AssignmentStatus.COMPLETED
                && status != AssignmentStatus.RESOLVED
                && status != AssignmentStatus.CANCELLED;
    }

    private List<TicketStep> cascadeSubsequentStepDeadlines(List<TicketStep> steps, TicketStep targetStep, LocalDateTime now) {
        List<TicketStep> sortedSteps = steps.stream()
                .filter(Objects::nonNull)
                .filter(s -> !s.isDeleted())
                .sorted(Comparator.comparing(TicketStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(TicketStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        boolean foundTarget = false;
        LocalDateTime prevDeadline = targetStep.getDeadline();
        List<TicketStep> cascaded = new ArrayList<>();

        for (TicketStep s : sortedSteps) {
            if (!foundTarget) {
                if (s == targetStep || (s.getId() != null && s.getId().equals(targetStep.getId()))) {
                    s.setDeadline(targetStep.getDeadline());
                    s.setUpdatedAt(now);
                    prevDeadline = s.getDeadline();
                    foundTarget = true;
                }
            } else if (isStepPendingOrActive(s) && prevDeadline != null) {
                if (staffDeadlineViolationService != null) {
                    staffDeadlineViolationService.recordViolationIfOverdue(s, now);
                }
                int duration = (s.getStep() != null && s.getStep().getDuration() != null && s.getStep().getDuration() > 0)
                        ? s.getStep().getDuration()
                        : 0;
                LocalDateTime nextStart = prevDeadline;
                LocalDateTime nextDeadline = nextStart.plusHours(duration);
                ticketStepMapper.updateTicketStepTimeline(nextStart, nextDeadline, now, s);
                s.setStartedAt(nextStart);
                s.setDeadline(nextDeadline);
                s.setUpdatedAt(now);
                prevDeadline = nextDeadline;
                cascaded.add(s);
            }
        }
        return cascaded;
    }

    @Override
    @Transactional
    public TicketStepResponse updateTicketStepDependencies(UUID ticketStepId, UpdateTicketStepDependenciesRequest request) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        TicketStep initialStep = ticketStepRepository.findById(ticketStepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        if (initialStep.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        Ticket initialTicket = initialStep.getTicket();
        if (initialTicket == null || initialTicket.getTicketId() == null) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }

        // Khóa dòng Ticket cha trước, sau đó reload targetStep mới nhất từ DB rồi mới kiểm tra quyền & trạng thái
        ticketRepository.lockTicketRowById(initialTicket.getTicketId());

        TicketStep targetStep = ticketStepRepository.findById(ticketStepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        if (targetStep.isDeleted()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        if (targetStep.getCreatedByManager() == null) {
            throw new AppException(ErrorCode.TICKET_STEP_IMMUTABLE_ADMIN_FLOW);
        }
        if (currentUser.getUserId() == null
                || !Objects.equals(targetStep.getCreatedByManager().getUserId(), currentUser.getUserId())) {
            throw new AppException(ErrorCode.TICKET_STEP_NOT_OWNER);
        }
        if (targetStep.getStatus() == AssignmentStatus.RESOLVED
                || targetStep.getStatus() == AssignmentStatus.COMPLETED
                || targetStep.getStatus() == AssignmentStatus.CANCELLED) {
            throw new AppException(ErrorCode.TICKET_STEP_STATUS_LOCKED);
        }
        if (stepAcceptanceSubmissionRepository != null
                && stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusAndIsDeletedFalse(
                        ticketStepId, com.cityfix.backend.model.enums.StepAcceptanceStatus.APPROVED)) {
            throw new AppException(ErrorCode.TICKET_STEP_STATUS_LOCKED, "Bước xử lý đã có tài liệu nghiệm thu được phê duyệt (APPROVED)");
        }

        Ticket ticket = targetStep.getTicket();
        if (ticket == null) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }

        managerDepartmentAccessValidator.validateStepAccess(currentUser, targetStep, false);

        if (ticket.getStatus() == TicketStatus.INITIATED
                || ticket.getStatus() == TicketStatus.COMPLETED
                || ticket.getStatus() == TicketStatus.REJECTED
                || ticket.getStatus() == TicketStatus.CANCELLED) {
            throw new AppException(
                    ErrorCode.INVALID_STATUS_TRANSITION,
                    "Không thể cập nhật phụ thuộc bước xử lý khi sự cố đang ở trạng thái " + ticket.getStatus()
            );
        }

        List<TicketStep> allSteps = ticketStepRepository.findByTicketTicketId(ticket.getTicketId())
                .stream()
                .filter(s -> !s.isDeleted())
                .toList();

        Map<UUID, TicketStep> stepByIdMap = allSteps.stream()
                .collect(Collectors.toMap(TicketStep::getId, Function.identity()));

        List<UUID> requestedDepIds = request.getDependsOnStepIds() != null
                ? request.getDependsOnStepIds()
                : Collections.emptyList();

        // 1. Kiểm tra không tự phụ thuộc
        if (requestedDepIds.contains(ticketStepId)) {
            throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY);
        }

        // 2. Kiểm tra các bước phụ thuộc phải cùng thuộc một vé và chưa RESOLVED / COMPLETED / CANCELLED
        for (UUID depId : requestedDepIds) {
            TicketStep prereq = stepByIdMap.get(depId);
            if (prereq == null) {
                throw new AppException(ErrorCode.INVALID_STEP_DEPENDENCY);
            }
            if (prereq.getStatus() == AssignmentStatus.RESOLVED
                    || prereq.getStatus() == AssignmentStatus.COMPLETED
                    || prereq.getStatus() == AssignmentStatus.CANCELLED) {
                throw new AppException(
                        ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS,
                        "Không thể đặt phụ thuộc vào bước tiền đề đã đạt trạng thái RESOLVED, COMPLETED hoặc CANCELLED"
                );
            }
        }

        // 3. Xây dựng adjacency map mô phỏng sau khi cập nhật
        Set<UUID> allStepIds = stepByIdMap.keySet();
        Map<UUID, Set<UUID>> adjacencyMap = new HashMap<>();
        for (TicketStep s : allSteps) {
            if (s.getId().equals(ticketStepId)) {
                adjacencyMap.put(s.getId(), new HashSet<>(requestedDepIds));
            } else {
                Set<UUID> existingDeps = (s.getDependsOn() != null)
                        ? s.getDependsOn().stream()
                                .filter(dep -> !dep.isDeleted())
                                .map(TicketStep::getId)
                                .collect(Collectors.toSet())
                        : Collections.emptySet();
                adjacencyMap.put(s.getId(), existingDeps);
            }
        }

        // 4. Kiểm tra chu trình và đảm bảo sau khi sửa vẫn còn ít nhất 1 anchor step
        StepDagValidator.validateDag(allStepIds, adjacencyMap);

        // 5. Cập nhật lại trường dependsOn cho stepId
        Set<TicketStep> newDependsOn = requestedDepIds.stream()
                .map(stepByIdMap::get)
                .collect(Collectors.toSet());

        targetStep.setDependsOn(newDependsOn);
        LocalDateTime now = LocalDateTime.now();
        targetStep.setUpdatedAt(now);

        // Nếu vé đang IN_PROGRESS (hoặc ASSIGNED) và step đang ASSIGNED mà các điều kiện tiên quyết đã hoàn tất:
        // tự kích hoạt nếu nhân viên không có việc IN_PROGRESS, ngược lại đưa vào hàng chờ Priority FIFO
        if ((ticket.getStatus() == TicketStatus.IN_PROGRESS || ticket.getStatus() == TicketStatus.ASSIGNED)
                && targetStep.getStatus() == AssignmentStatus.ASSIGNED) {
            boolean allPrerequisitesResolved = newDependsOn.stream()
                    .filter(dep -> !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                    .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED 
                                  || dep.getStatus() == AssignmentStatus.COMPLETED);
            if (allPrerequisitesResolved) {
                UUID assigneeId = targetStep.getAssignee() != null ? targetStep.getAssignee().getUserId() : null;
                boolean staffBusy = assigneeId != null
                        && staffTicketQueueService != null
                        && staffTicketQueueService.hasInProgressStep(assigneeId);
                if (!staffBusy) {
                    targetStep.setStatus(AssignmentStatus.IN_PROGRESS);
                    targetStep.setStartedAt(now);
                    targetStep.setQueuedAt(null);
                    if (targetStep.getDeadline() == null && targetStep.getStep() != null && targetStep.getStep().getDuration() != null && targetStep.getStep().getDuration() > 0) {
                        targetStep.setDeadline(now.plusHours(targetStep.getStep().getDuration()));
                    }
                    if (ticket.getStatus() == TicketStatus.ASSIGNED) {
                        ticket.setStatus(TicketStatus.IN_PROGRESS);
                        ticketRepository.save(ticket);
                    }
                    if (notificationService != null) {
                        notificationService.notifyStepStarted(targetStep, currentUser);
                        notificationService.notifyStepUnlockedForStaff(targetStep, null);
                    }
                } else {
                    targetStep.setStatus(AssignmentStatus.ASSIGNED);
                    targetStep.setStartedAt(null);
                    targetStep.setQueuedAt(staffTicketQueueService.nextQueueTimestamp(assigneeId, now));
                    if (notificationService != null) {
                        notificationService.notifyStepAssigned(targetStep, currentUser);
                    }
                }
            } else {
                targetStep.setQueuedAt(null);
            }
        }

        targetStep = ticketStepRepository.save(targetStep);
        return ticketStepMapper.toTicketStepResponse(targetStep);
    }

    @Override
    @Transactional
    @Deprecated(since = "v2.0", forRemoval = false)
    public TicketStepResponse updateTicketStepOrderIndex(UUID ticketStepId, UpdateTicketStepOrderRequest request) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        TicketStep ticketStep = ticketStepRepository.findById(ticketStepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        managerDepartmentAccessValidator.validateStepAccess(currentUser, ticketStep, false);

        return ticketStepMapper.toTicketStepResponse(ticketStep);
    }

    @Override
    @Transactional
    @Deprecated(since = "v2.0", forRemoval = false)
    public List<TicketStepResponse> reorderTicketSteps(UUID ticketId, ReorderTicketStepsRequest request) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        managerDepartmentAccessValidator.validateTicketAccess(currentUser, ticket);

        List<TicketStep> steps = ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId);
        return ticketStepMapper.toTicketStepResponseList(steps);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getResolvedTickets(Pageable pageable) {
        User currentUser = getCurrentUser();
        boolean isMgr = isManager(currentUser);
        boolean isAdm = isAdmin(currentUser);

        if (!isMgr && !isAdm) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Page<Ticket> tickets;
        if (isAdm) {
            tickets = ticketRepository.findResolvedTicketsWithAllStepsResolved(pageable);
        } else {
            Set<UUID> mgrDeptIds = getManagedDepartmentIds(currentUser);
            if (mgrDeptIds.isEmpty()) {
                throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
            }
            Set<com.cityfix.backend.model.enums.ManagementLevel> allowedLevels =
                    managerDepartmentAccessValidator.resolveAllowedTicketLevels(currentUser);
            tickets = ticketRepository.findResolvedTicketsWithAllStepsResolvedByDepartmentIds(mgrDeptIds, allowedLevels, pageable);
        }

        return tickets.map(ticket -> {
            TicketResponse response = ticketMapper.toTicketResponse(ticket);
            if (response != null) {
                List<TicketStep> steps = ticket.getSteps();
                if ((steps == null || steps.isEmpty()) && ticket.getTicketId() != null) {
                    steps = ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticket.getTicketId());
                }
                List<TicketStep> allSteps = (steps != null ? steps : Collections.<TicketStep>emptyList())
                        .stream()
                        .filter(s -> s != null && !s.isDeleted())
                        .sorted(Comparator.comparing(TicketStep::getStepNumber, Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(TicketStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(TicketStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                        .toList();
                response.setSteps(ticketStepMapper.toTicketStepResponseList(allSteps));
            }
            return response;
        });
    }

    private void validateStepPrerequisites(TicketStep targetStep) {
        if (targetStep == null || targetStep.getDependsOn() == null || targetStep.getDependsOn().isEmpty()) {
            return;
        }
        boolean prerequisitesResolved = targetStep.getDependsOn().stream()
                .filter(dep -> dep != null && !dep.isDeleted() && dep.getStatus() != AssignmentStatus.CANCELLED)
                .allMatch(dep -> dep.getStatus() == AssignmentStatus.RESOLVED
                        || dep.getStatus() == AssignmentStatus.COMPLETED);
        if (!prerequisitesResolved) {
            throw new AppException(ErrorCode.STEP_PREREQUISITES_NOT_MET);
        }
    }

    @Override
    @Transactional
    public TicketStepResponse updateResolvedTicketStepStatus(UUID stepId, AssignmentStatus targetStatus, String note) {
        User currentUser = getCurrentUser();
        if (!isManager(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        if (targetStatus == null
                || (targetStatus != AssignmentStatus.IN_PROGRESS
                && targetStatus != AssignmentStatus.RESOLVED
                && targetStatus != AssignmentStatus.COMPLETED)) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION);
        }

        TicketStep step = ticketStepRepository.findById(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        managerDepartmentAccessValidator.validateStepAccess(currentUser, step, true);

        AssignmentStatus currentStatus = step.getStatus();
        if (currentStatus == AssignmentStatus.CANCELLED || currentStatus == targetStatus) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION);
        }

        validateStepPrerequisites(step);

        boolean isCompletingOrResolving = targetStatus == AssignmentStatus.COMPLETED
                || (targetStatus == AssignmentStatus.RESOLVED && currentStatus != AssignmentStatus.COMPLETED);
        if (isCompletingOrResolving
                && ticketStepSubStepRepository != null
                && ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)) {
            throw new AppException(ErrorCode.SUB_STEPS_INCOMPLETE);
        }

        String normalizedNote = (note != null && !note.isBlank()) ? note.trim() : null;
        if (normalizedNote != null && normalizedNote.length() > 1000) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Ghi chú không được vượt quá 1000 ký tự");
        }

        boolean isNoteRequired = (currentStatus == AssignmentStatus.RESOLVED && targetStatus == AssignmentStatus.IN_PROGRESS)
                || (currentStatus == AssignmentStatus.COMPLETED
                && (targetStatus == AssignmentStatus.RESOLVED || targetStatus == AssignmentStatus.IN_PROGRESS));

        if (isNoteRequired && normalizedNote == null) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Vui lòng nhập ghi chú (note) khi chuyển trạng thái từ " + currentStatus + " sang " + targetStatus
            );
        }

        LocalDateTime now = LocalDateTime.now();
        if (normalizedNote != null) {
            step.setNotes(normalizedNote);
        }

        String stepName = (step.getStep() != null && step.getStep().getStepName() != null)
                ? step.getStep().getStepName()
                : String.valueOf(step.getId());

        Ticket ticket = step.getTicket();
        TicketStatus prevTicketStatus = (ticket != null) ? ticket.getStatus() : null;

        if (targetStatus == AssignmentStatus.COMPLETED) {
            step.setStatus(AssignmentStatus.COMPLETED);
            if (step.getStartedAt() == null) {
                step.setStartedAt(now);
            }
            if (step.getCompletedAt() == null) {
                step.setCompletedAt(now);
            }
            step.setUpdatedAt(now);
            step = ticketStepRepository.save(step);

            if (ticketWorkflowEngine != null) {
                ticketWorkflowEngine.handleStepCompletion(stepId);
                step = ticketStepRepository.findById(stepId).orElse(step);
            } else if (staffAvailabilitySyncService != null && step.getAssignee() != null) {
                UUID assigneeId = step.getAssignee().getUserId();
                staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(assigneeId);
                staffAvailabilitySyncService.syncCompletedTasksCount(assigneeId);
            }

            Ticket updatedTicket = step.getTicket() != null ? step.getTicket() : ticket;
            if (normalizedNote != null && updatedTicket != null && ticketHistoryMapper != null) {
                TicketHistory history = ticketHistoryMapper.toTicketHistory(
                        updatedTicket, currentUser, ActionType.CLOSED, prevTicketStatus, updatedTicket.getStatus(),
                        "Quản lý xác nhận hoàn thành bước xử lý '" + stepName + "' (" + currentStatus + " -> COMPLETED). Ghi chú: " + normalizedNote
                );
                if (history != null) {
                    ticketHistoryRepository.save(history);
                }
            }
        } else if (targetStatus == AssignmentStatus.RESOLVED) {
            step.setStatus(AssignmentStatus.RESOLVED);
            if (step.getStartedAt() == null) {
                step.setStartedAt(now);
            }
            if (step.getCompletedAt() == null) {
                step.setCompletedAt(now);
            }
            step.setUpdatedAt(now);
            step = ticketStepRepository.save(step);

            if (currentStatus == AssignmentStatus.COMPLETED) {
                if (staffAvailabilitySyncService != null && step.getAssignee() != null) {
                    staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(step.getAssignee().getUserId());
                }
                if (ticket != null) {
                    if (prevTicketStatus == TicketStatus.COMPLETED) {
                        ticket.setStatus(TicketStatus.RESOLVED);
                        ticketRepository.save(ticket);
                        if (notificationService != null) {
                            notificationService.notifySosTicketStatusChanged(ticket, prevTicketStatus, TicketStatus.RESOLVED);
                        }
                    }

                    if (ticketHistoryMapper != null) {
                        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                                ticket, currentUser, ActionType.WORK_STARTED, prevTicketStatus, ticket.getStatus(),
                                "Quản lý chuyển bước xử lý '" + stepName + "' từ COMPLETED về RESOLVED. Ghi chú: " + normalizedNote
                        );
                        if (history != null) {
                            ticketHistoryRepository.save(history);
                        }
                    }
                }
            } else {
                if (ticketWorkflowEngine != null) {
                    ticketWorkflowEngine.handleStepCompletion(stepId);
                    step = ticketStepRepository.findById(stepId).orElse(step);
                } else if (staffAvailabilitySyncService != null && step.getAssignee() != null) {
                    UUID assigneeId = step.getAssignee().getUserId();
                    staffAvailabilitySyncService.refreshAvailabilityOnStepFreed(assigneeId);
                    staffAvailabilitySyncService.syncCompletedTasksCount(assigneeId);
                }

                Ticket updatedTicket = step.getTicket() != null ? step.getTicket() : ticket;
                if (normalizedNote != null && updatedTicket != null && ticketHistoryMapper != null) {
                    TicketHistory history = ticketHistoryMapper.toTicketHistory(
                            updatedTicket, currentUser, ActionType.CLOSED, prevTicketStatus, updatedTicket.getStatus(),
                            "Quản lý chuyển bước xử lý '" + stepName + "' sang RESOLVED (" + currentStatus + " -> RESOLVED). Ghi chú: " + normalizedNote
                    );
                    if (history != null) {
                        ticketHistoryRepository.save(history);
                    }
                }
            }
        } else if (targetStatus == AssignmentStatus.IN_PROGRESS) {
            boolean isReopen = currentStatus == AssignmentStatus.RESOLVED || currentStatus == AssignmentStatus.COMPLETED;
            step.setStatus(AssignmentStatus.IN_PROGRESS);
            if (isReopen || step.getStartedAt() == null) {
                step.setStartedAt(now);
            }
            step.setQueuedAt(null);
            step.setCompletedAt(null);
            step.setUpdatedAt(now);
            step = ticketStepRepository.save(step);

            if (staffAvailabilitySyncService != null && step.getAssignee() != null) {
                staffAvailabilitySyncService.markBusy(step.getAssignee().getUserId());
            }

            if (ticket != null) {
                if (prevTicketStatus != TicketStatus.IN_PROGRESS) {
                    ticket.setStatus(TicketStatus.IN_PROGRESS);
                    ticketRepository.save(ticket);
                    if (notificationService != null) {
                        notificationService.notifySosTicketStatusChanged(ticket, prevTicketStatus, TicketStatus.IN_PROGRESS);
                    }
                }

                if (currentStatus == AssignmentStatus.ASSIGNED && notificationService != null) {
                    User staffToNotify = step.getAssignee() != null ? step.getAssignee() : currentUser;
                    notificationService.notifyStepStarted(step, staffToNotify);
                    if (step.getAssignee() != null
                            && (currentUser == null || currentUser.getUserId() == null
                            || !currentUser.getUserId().equals(step.getAssignee().getUserId()))) {
                        notificationService.notifyStepUnlockedForStaff(step, null);
                    }
                }

                if (ticketHistoryMapper != null) {
                    String historyNote;
                    if (currentStatus == AssignmentStatus.ASSIGNED) {
                        historyNote = (normalizedNote != null)
                                ? "Quản lý chuyển bước xử lý '" + stepName + "' sang Đang xử lý. Ghi chú: " + normalizedNote
                                : "Quản lý chuyển bước xử lý '" + stepName + "' sang Đang xử lý.";
                    } else {
                        historyNote = "Quản lý yêu cầu thực hiện lại bước xử lý '" + stepName + "' (" + currentStatus + " -> IN_PROGRESS). Ghi chú: " + normalizedNote;
                    }
                    TicketHistory history = ticketHistoryMapper.toTicketHistory(
                            ticket, currentUser, ActionType.WORK_STARTED, prevTicketStatus, TicketStatus.IN_PROGRESS,
                            historyNote
                    );
                    if (history != null) {
                        ticketHistoryRepository.save(history);
                    }
                }
            }

            if (isReopen && ticketWorkflowEngine != null) {
                ticketWorkflowEngine.handleStepReopen(stepId, currentUser, normalizedNote);
                step = ticketStepRepository.findById(stepId).orElse(step);
            } else if (isReopen && staffAvailabilitySyncService != null && step.getAssignee() != null) {
                staffAvailabilitySyncService.syncCompletedTasksCount(step.getAssignee().getUserId());
            }
        }

        return ticketStepMapper.toTicketStepResponse(step);
    }
}
