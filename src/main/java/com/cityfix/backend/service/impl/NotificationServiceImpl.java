package com.cityfix.backend.service.impl;

import com.cityfix.backend.config.LocationProperties;
import com.cityfix.backend.event.SosTicketStatusChangedEvent;
import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.NotificationMapper;
import com.cityfix.backend.model.dto.request.CreateStaffRequest;
import com.cityfix.backend.model.dto.response.LocationBoundary;
import com.cityfix.backend.model.dto.response.NotificationResponse;
import com.cityfix.backend.model.dto.response.StaffRequestResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Notification;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.TicketSubCategory;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserNotification;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.model.enums.UserStatus;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.NotificationRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.TicketVoteRepository;
import com.cityfix.backend.repository.UserDepartmentRepository;
import com.cityfix.backend.repository.UserNotificationRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.LocationService;
import com.cityfix.backend.service.NotificationService;
import com.cityfix.backend.util.GeoUtils;
import com.cityfix.backend.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private static final Set<TicketStatus> SOS_NOTIFY_STATUSES = EnumSet.of(
            TicketStatus.ASSIGNED,
            TicketStatus.IN_PROGRESS,
            TicketStatus.RESOLVED,
            TicketStatus.COMPLETED
    );

    private final NotificationRepository notificationRepository;
    private final UserNotificationRepository userNotificationRepository;
    private final TicketVoteRepository ticketVoteRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final UserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final NotificationMapper notificationMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final TicketStepRepository ticketStepRepository;
    private final TicketRepository ticketRepository;
    private final LocationService locationService;
    private final LocationProperties locationProperties;
    private final ApplicationEventPublisher eventPublisher;

    private User getCurrentUser() {
        String email = SecurityUtils.getCurrentUserEmail();
        return userRepository.findByEmailAndIsDeletedFalse(email)
                .or(() -> userRepository.findByEmail(email))
                .or(SecurityUtils::getCurrentUserPrincipal)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    private boolean isEligibleRecipient(User user, UUID actorId) {
        if (user == null || user.getUserId() == null) {
            return false;
        }
        if (actorId != null && actorId.equals(user.getUserId())) {
            return false;
        }
        if (user.isDeleted()) {
            return false;
        }
        return user.getStatus() == null || user.getStatus() == UserStatus.ACTIVE;
    }

    private UUID extractDepartmentId(Department dept) {
        if (dept == null) {
            return null;
        }
        if (dept instanceof org.hibernate.proxy.HibernateProxy proxy) {
            Object id = proxy.getHibernateLazyInitializer().getIdentifier();
            if (id instanceof UUID uuid) {
                return uuid;
            }
        }
        return dept.getDepartmentId();
    }

    private UUID extractDirectDepartmentId(User user) {
        if (user == null) {
            return null;
        }
        try {
            return extractDepartmentId(user.getDepartment());
        } catch (Exception ignored) {
            return null;
        }
    }

    private Set<UUID> resolveUserDepartmentIds(User user, List<String> departmentNamesOut) {
        if (user == null) {
            return Collections.emptySet();
        }
        Set<UUID> departmentIds = new LinkedHashSet<>();
        if (user.getUserId() != null && userDepartmentRepository != null) {
            List<Department> depts = userDepartmentRepository.findDepartmentsByUserId(user.getUserId());
            if (depts != null) {
                for (Department dept : depts) {
                    if (dept != null && !dept.isDeleted() && dept.getDepartmentId() != null) {
                        departmentIds.add(dept.getDepartmentId());
                        if (departmentNamesOut != null && dept.getName() != null && !departmentNamesOut.contains(dept.getName())) {
                            departmentNamesOut.add(dept.getName());
                        }
                    }
                }
            }
        }
        if (user.getUserDepartments() != null) {
            try {
                for (com.cityfix.backend.model.entity.UserDepartment ud : user.getUserDepartments()) {
                    if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted()) {
                        UUID deptId = extractDepartmentId(ud.getDepartment());
                        if (deptId != null) {
                            departmentIds.add(deptId);
                            if (departmentNamesOut != null && ud.getDepartment().getName() != null
                                    && !departmentNamesOut.contains(ud.getDepartment().getName())) {
                                departmentNamesOut.add(ud.getDepartment().getName());
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return departmentIds;
    }

    private List<User> resolveDepartmentManagers(User staff) {
        if (staff == null) {
            return Collections.emptyList();
        }

        Set<UUID> departmentIds = new LinkedHashSet<>();
        Map<UUID, User> managers = new LinkedHashMap<>();

        if (staff.getUserId() != null && userDepartmentRepository != null) {
            List<Department> staffDepts = userDepartmentRepository.findDepartmentsByUserId(staff.getUserId());
            if (staffDepts != null) {
                for (Department dept : staffDepts) {
                    if (dept != null && !dept.isDeleted() && dept.getDepartmentId() != null) {
                        departmentIds.add(dept.getDepartmentId());
                    }
                }
            }
        }

        UUID directDeptId = extractDirectDepartmentId(staff);
        if (directDeptId != null) {
            Optional<Department> deptOpt = departmentRepository.findById(directDeptId);
            if (deptOpt.isPresent()) {
                Department dept = deptOpt.get();
                if (!Boolean.TRUE.equals(dept.isDeleted())) {
                    departmentIds.add(dept.getDepartmentId());
                } else if (departmentIds.isEmpty()) {
                    return Collections.emptyList();
                }
            } else if (departmentIds.isEmpty()) {
                throw new AppException(ErrorCode.DEPARTMENT_NOT_FOUND);
            }
        }

        if (!departmentIds.isEmpty()) {
            if (userDepartmentRepository != null) {
                List<User> udManagers = userDepartmentRepository.findActiveManagersByDepartmentIds(departmentIds);
                if (udManagers != null) {
                    for (User mgr : udManagers) {
                        if (mgr != null && mgr.getUserId() != null) {
                            managers.put(mgr.getUserId(), mgr);
                        }
                    }
                }
            }

            List<User> directManagers = userRepository.findActiveManagersByDepartmentIds(departmentIds);
            if (directManagers != null) {
                for (User mgr : directManagers) {
                    if (mgr != null && mgr.getUserId() != null) {
                        managers.put(mgr.getUserId(), mgr);
                    }
                }
            }
        }

        return new ArrayList<>(managers.values());
    }

    @Override
    @Transactional
    public void createAndSendNotification(Collection<User> recipients, String title, String content) {
        createAndSendNotification(null, recipients, title, content);
    }

    @Override
    @Transactional
    public void createAndSendNotification(Ticket ticket, Collection<User> recipients, String title, String content) {
        if (recipients == null || recipients.isEmpty()) {
            log.warn("createAndSendNotification called with empty or null recipients. ticketId={}, title={}",
                    ticket != null ? ticket.getTicketId() : null, title);
            return;
        }

        Notification notification = Notification.builder()
                .ticket(ticket)
                .title(title)
                .content(content)
                .build();

        Set<UUID> addedUserIds = new HashSet<>();
        for (User recipient : recipients) {
            if (isEligibleRecipient(recipient, null) && addedUserIds.add(recipient.getUserId())) {
                notification.addRecipient(recipient);
            }
        }

        if (notification.getRecipients().isEmpty()) {
            log.warn("No eligible active recipients found for notification. ticketId={}, title={}",
                    ticket != null ? ticket.getTicketId() : null, title);
            return;
        }

        Notification saved = notificationRepository.save(notification);
        Notification target = saved != null ? saved : notification;

        for (UserNotification un : target.getRecipients()) {
            try {
                NotificationResponse response = notificationMapper.toResponse(un);
                messagingTemplate.convertAndSend("/topic/notifications/" + un.getUser().getUserId(), response);
            } catch (Exception e) {
                log.error("Lỗi khi gửi WebSocket notification cho user {}: {}", un.getUser().getUserId(), e.getMessage());
            }
        }
    }

    @Override
    @Transactional
    public void notifyStepStarted(TicketStep step, User staff) {
        if (step == null || step.getTicket() == null) {
            return;
        }

        Ticket ticket = step.getTicket();
        User effectiveStaff = staff != null ? staff : step.getAssignee();
        UUID actorId = effectiveStaff != null ? effectiveStaff.getUserId() : null;

        String stepName = (step.getStep() != null && step.getStep().getStepName() != null && !step.getStep().getStepName().isBlank())
                ? step.getStep().getStepName()
                : "Bước xử lý";
        String staffName = (effectiveStaff != null && effectiveStaff.getFullName() != null && !effectiveStaff.getFullName().isBlank())
                ? effectiveStaff.getFullName()
                : "Cán bộ xử lý";
        String address = (ticket.getAddress() != null && !ticket.getAddress().isBlank())
                ? ticket.getAddress()
                : "";

        Set<UUID> notifiedCitizenIds = new HashSet<>();
        List<User> citizenRecipients = new ArrayList<>();

        // 1. Người báo cáo (Reporter)
        User reporter = ticket.getUser();
        if (isEligibleRecipient(reporter, actorId) && notifiedCitizenIds.add(reporter.getUserId())) {
            citizenRecipients.add(reporter);
        }

        // 2. Người upvote (Upvoters)
        if (ticket.getTicketId() != null) {
            List<User> upvoters = ticketVoteRepository.findUpvotersByTicketId(ticket.getTicketId());
            if (upvoters != null) {
                for (User upvoter : upvoters) {
                    if (isEligibleRecipient(upvoter, actorId) && notifiedCitizenIds.add(upvoter.getUserId())) {
                        citizenRecipients.add(upvoter);
                    }
                }
            }
        }

        if (!citizenRecipients.isEmpty()) {
            String title = "Tiến độ sự cố: Bắt đầu bước xử lý";
            String content = "Sự cố của bạn đang được nhân viên " + staffName + " thực hiện tại bước '" + stepName + "'.";
            createAndSendNotification(ticket, citizenRecipients, title, content);
        }

        // 3. Manager cùng phòng ban với Staff
        List<User> managers = resolveDepartmentManagers(effectiveStaff);
        List<User> managerRecipients = new ArrayList<>();
        Set<UUID> notifiedManagerIds = new HashSet<>();
        for (User manager : managers) {
            if (isEligibleRecipient(manager, actorId) && notifiedManagerIds.add(manager.getUserId())) {
                managerRecipients.add(manager);
            }
        }

        if (!managerRecipients.isEmpty()) {
            String title = "Tiến độ xử lý của nhân viên: Bắt đầu bước xử lý";
            String content = "Nhân viên " + staffName + " đã bắt đầu thực hiện bước '" + stepName + "'"
                    + (address.isEmpty() ? "." : " (Sự cố tại: " + address + ").");
            createAndSendNotification(ticket, managerRecipients, title, content);
        }

        log.info("Sent step-started notifications for ticketId={}, stepId={}, actorId={}, citizenCount={}, managerCount={}",
                ticket.getTicketId(), step.getId(), actorId, citizenRecipients.size(), managerRecipients.size());
    }

    @Override
    @Transactional
    public void notifyStepCompleted(TicketStep step, User staff, boolean isTicketResolved) {
        if (step == null || step.getTicket() == null) {
            return;
        }

        Ticket ticket = step.getTicket();
        User effectiveStaff = staff != null ? staff : step.getAssignee();
        UUID actorId = effectiveStaff != null ? effectiveStaff.getUserId() : null;

        String stepName = (step.getStep() != null && step.getStep().getStepName() != null && !step.getStep().getStepName().isBlank())
                ? step.getStep().getStepName()
                : "Bước xử lý";
        String staffName = (effectiveStaff != null && effectiveStaff.getFullName() != null && !effectiveStaff.getFullName().isBlank())
                ? effectiveStaff.getFullName()
                : "Cán bộ xử lý";
        String address = (ticket.getAddress() != null && !ticket.getAddress().isBlank())
                ? ticket.getAddress()
                : "";

        Set<UUID> notifiedCitizenIds = new HashSet<>();
        List<User> citizenRecipients = new ArrayList<>();

        // 1. Người báo cáo (Reporter)
        User reporter = ticket.getUser();
        if (isEligibleRecipient(reporter, actorId) && notifiedCitizenIds.add(reporter.getUserId())) {
            citizenRecipients.add(reporter);
        }

        // 2. Người upvote (Upvoters)
        if (ticket.getTicketId() != null) {
            List<User> upvoters = ticketVoteRepository.findUpvotersByTicketId(ticket.getTicketId());
            if (upvoters != null) {
                for (User upvoter : upvoters) {
                    if (isEligibleRecipient(upvoter, actorId) && notifiedCitizenIds.add(upvoter.getUserId())) {
                        citizenRecipients.add(upvoter);
                    }
                }
            }
        }

        boolean isTicketCompleted = isTicketResolved && ticket.getStatus() == TicketStatus.COMPLETED;

        if (!citizenRecipients.isEmpty()) {
            String title;
            String content;
            if (isTicketCompleted) {
                title = "Sự cố đã hoàn thành";
                content = "Toàn bộ các bước xử lý của sự cố đã được xác nhận hoàn thành. Vui lòng kiểm tra và đánh giá kết quả.";
            } else if (isTicketResolved) {
                title = "Sự cố đã được giải quyết";
                content = "Nhân viên " + staffName + " đã hoàn thành bước '" + stepName + "'. Toàn bộ các bước xử lý của sự cố đã hoàn tất và đang chờ quản lý xác nhận hoàn thành.";
            } else {
                title = "Tiến độ sự cố: Hoàn thành bước xử lý";
                content = "Bước '" + stepName + "' trong sự cố của bạn đã được nhân viên " + staffName + " hoàn thành.";
            }
            createAndSendNotification(ticket, citizenRecipients, title, content);
        }

        // 3. Manager cùng phòng ban với Staff
        List<User> managers = resolveDepartmentManagers(effectiveStaff);
        List<User> managerRecipients = new ArrayList<>();
        Set<UUID> notifiedManagerIds = new HashSet<>();
        for (User manager : managers) {
            if (isEligibleRecipient(manager, actorId) && notifiedManagerIds.add(manager.getUserId())) {
                managerRecipients.add(manager);
            }
        }

        if (!managerRecipients.isEmpty()) {
            String title = isTicketResolved
                    ? "Sự cố đã được giải quyết hoàn tất"
                    : "Tiến độ xử lý của nhân viên: Hoàn thành bước xử lý";
            String content = isTicketResolved
                    ? "Nhân viên " + staffName + " đã hoàn thành bước cuối cùng '" + stepName + "'"
                            + (address.isEmpty() ? "" : " (Sự cố tại: " + address + ")")
                            + ". Toàn bộ sự cố đã chuyển sang trạng thái Đã giải quyết."
                    : "Nhân viên " + staffName + " đã hoàn thành bước '" + stepName + "'"
                            + (address.isEmpty() ? "." : " (Sự cố tại: " + address + ").");
            createAndSendNotification(ticket, managerRecipients, title, content);
        }

        log.info("Sent step-completed notifications for ticketId={}, stepId={}, actorId={}, isTicketResolved={}, citizenCount={}, managerCount={}",
                ticket.getTicketId(), step.getId(), actorId, isTicketResolved, citizenRecipients.size(), managerRecipients.size());
    }

    @Override
    @Transactional
    public void notifyStepDeadlineExceeded(TicketStep step, User staff, LocalDateTime deadline, boolean stepAlreadyCompleted) {
        if (step == null || step.getTicket() == null) {
            return;
        }

        Ticket ticket = step.getTicket();
        User effectiveStaff = staff != null ? staff : step.getAssignee();
        if (effectiveStaff == null) {
            return;
        }

        UUID staffId = effectiveStaff.getUserId();
        LocalDateTime effectiveDeadline = deadline != null ? deadline : step.getDeadline();
        String formattedDeadline = effectiveDeadline != null
                ? effectiveDeadline.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                : "không xác định";

        String stepName = (step.getStep() != null && step.getStep().getStepName() != null && !step.getStep().getStepName().isBlank())
                ? step.getStep().getStepName()
                : "Bước xử lý";
        String staffName = (effectiveStaff.getFullName() != null && !effectiveStaff.getFullName().isBlank())
                ? effectiveStaff.getFullName()
                : (effectiveStaff.getEmail() != null ? effectiveStaff.getEmail() : "Cán bộ xử lý");
        String address = (ticket.getAddress() != null && !ticket.getAddress().isBlank())
                ? ticket.getAddress()
                : "";
        String locationSuffix = address.isEmpty() ? "" : " (Sự cố tại: " + address + ")";

        // 1. Gửi thông báo quá hạn cho Staff xử lý bước đó
        if (isEligibleRecipient(effectiveStaff, null)) {
            String staffTitle;
            String staffContent;
            if (stepAlreadyCompleted) {
                staffTitle = "[Trễ deadline] Bước xử lý hoàn thành sau thời hạn";
                staffContent = "Bước '" + stepName + "'" + locationSuffix
                        + " đã được hoàn thành sau hạn deadline (" + formattedDeadline + "). "
                        + "Lần trễ hạn này đã được hệ thống ghi nhận vào thống kê tháng.";
            } else {
                staffTitle = "[Quá hạn deadline] Bước xử lý đã quá thời hạn";
                staffContent = "Bước '" + stepName + "'" + locationSuffix
                        + " đã quá hạn deadline (" + formattedDeadline + "). "
                        + "Bạn hiện không thể tải lên bằng chứng hay chuyển trạng thái bước này. "
                        + "Vui lòng liên hệ quản lý để gia hạn deadline.";
            }
            createAndSendNotification(ticket, List.of(effectiveStaff), staffTitle, staffContent);
        }

        // 2. Gửi thông báo quá hạn cho Manager quản lý phòng ban của Staff / Ticket
        List<User> managers = resolveDepartmentManagers(effectiveStaff);
        List<User> managerRecipients = new ArrayList<>();
        Set<UUID> notifiedManagerIds = new HashSet<>();
        for (User manager : managers) {
            if (isEligibleRecipient(manager, staffId) && notifiedManagerIds.add(manager.getUserId())) {
                managerRecipients.add(manager);
            }
        }

        if (!managerRecipients.isEmpty()) {
            String managerTitle;
            String managerContent;
            if (stepAlreadyCompleted) {
                managerTitle = "[Trễ deadline] Nhân viên hoàn thành bước xử lý sau thời hạn";
                managerContent = "Nhân viên " + staffName + " đã hoàn thành bước '" + stepName + "'" + locationSuffix
                        + " sau hạn deadline (" + formattedDeadline + "). "
                        + "Hệ thống đã ghi nhận lần trễ hạn này vào thống kê tháng.";
            } else {
                managerTitle = "[Cảnh báo quá hạn] Nhân viên trễ deadline xử lý sự cố";
                managerContent = "Nhân viên " + staffName + " đã trễ deadline (" + formattedDeadline + ") "
                        + "tại bước '" + stepName + "'" + locationSuffix + ". "
                        + "Bước xử lý hiện đã bị khóa cập nhật đối với nhân viên, vui lòng kiểm tra và gia hạn deadline nếu cần.";
            }
            createAndSendNotification(ticket, managerRecipients, managerTitle, managerContent);
        }

        log.info("Sent step-deadline-exceeded notifications for ticketId={}, stepId={}, staffId={}, stepAlreadyCompleted={}, managerCount={}",
                ticket.getTicketId(), step.getId(), staffId, stepAlreadyCompleted, managerRecipients.size());
    }

    private String formatDeadline(LocalDateTime deadline) {
        return deadline != null
                ? deadline.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                : null;
    }

    private String resolveStepName(TicketStep step) {
        return (step != null && step.getStep() != null && step.getStep().getStepName() != null && !step.getStep().getStepName().isBlank())
                ? step.getStep().getStepName().trim()
                : "Bước xử lý";
    }

    private String resolveLocationSuffix(Ticket ticket) {
        if (ticket == null || ticket.getAddress() == null || ticket.getAddress().isBlank()) {
            return "";
        }
        return " (Sự cố tại: " + ticket.getAddress().trim() + ")";
    }

    private String resolveSosPrefix(Ticket ticket) {
        return (ticket != null && Boolean.TRUE.equals(ticket.getIsLifeThreatening()))
                ? "[SOS KHẨN CẤP] "
                : "";
    }

    @Override
    @Transactional
    public void notifyStepAssigned(TicketStep step, User actor) {
        if (step == null || step.getTicket() == null || step.getAssignee() == null) {
            return;
        }

        Ticket ticket = step.getTicket();
        User assignee = step.getAssignee();
        UUID actorId = actor != null ? actor.getUserId() : null;
        if (!isEligibleRecipient(assignee, actorId)) {
            return;
        }

        String stepName = resolveStepName(step);
        String locationSuffix = resolveLocationSuffix(ticket);
        String sosPrefix = resolveSosPrefix(ticket);
        boolean isImmediateStart = step.getStatus() == AssignmentStatus.IN_PROGRESS;
        String formattedDeadline = formatDeadline(step.getDeadline());

        String title = isImmediateStart
                ? sosPrefix + "Bạn được phân công xử lý ngay bước mới"
                : sosPrefix + "Bạn được phân công bước xử lý mới";

        StringBuilder content = new StringBuilder();
        if (Boolean.TRUE.equals(ticket.getIsLifeThreatening())) {
            content.append("Sự cố khẩn cấp nguy hiểm đến tính mạng! ");
        }
        content.append("Bạn vừa được phân công thực hiện bước '").append(stepName).append("'").append(locationSuffix).append(". ");
        if (isImmediateStart) {
            content.append("Trạng thái hiện tại: Đang xử lý (IN_PROGRESS) — vui lòng bắt đầu thực hiện ngay.");
        } else {
            content.append("Trạng thái hiện tại: Đã phân công (ASSIGNED) — vui lòng theo dõi và chờ đến lượt thực hiện.");
        }
        if (formattedDeadline != null) {
            content.append(" Hạn chót: ").append(formattedDeadline).append(".");
        }
        if (step.getNotes() != null && !step.getNotes().isBlank()) {
            content.append(" Ghi chú quản lý: ").append(step.getNotes().trim());
        }

        createAndSendNotification(ticket, List.of(assignee), title, content.toString());

        log.info("Sent step-assigned notification for ticketId={}, stepId={}, assigneeId={}, status={}, isSos={}",
                ticket.getTicketId(), step.getId(), assignee.getUserId(), step.getStatus(), Boolean.TRUE.equals(ticket.getIsLifeThreatening()));
    }

    @Override
    @Transactional
    public void notifyStepUnlockedForStaff(TicketStep step, TicketStep prerequisiteStep) {
        if (step == null || step.getTicket() == null || step.getAssignee() == null) {
            return;
        }

        Ticket ticket = step.getTicket();
        User assignee = step.getAssignee();
        if (!isEligibleRecipient(assignee, null)) {
            return;
        }

        String stepName = resolveStepName(step);
        String locationSuffix = resolveLocationSuffix(ticket);
        String sosPrefix = resolveSosPrefix(ticket);
        String formattedDeadline = formatDeadline(step.getDeadline());

        String title = sosPrefix + "Đến lượt xử lý: Bước của bạn đã được mở khóa";

        StringBuilder content = new StringBuilder();
        if (prerequisiteStep != null) {
            String prereqName = resolveStepName(prerequisiteStep);
            content.append("Bước tiên quyết '").append(prereqName).append("' đã hoàn thành. ");
        }
        content.append("Bước '").append(stepName).append("'").append(locationSuffix)
                .append(" của bạn đã được mở khóa và chuyển sang trạng thái Đang xử lý (IN_PROGRESS). Vui lòng tiến hành thực hiện.");
        if (formattedDeadline != null) {
            content.append(" Hạn chót mới: ").append(formattedDeadline).append(".");
        }

        createAndSendNotification(ticket, List.of(assignee), title, content.toString());

        log.info("Sent step-unlocked notification to staff for ticketId={}, stepId={}, assigneeId={}, isSos={}",
                ticket.getTicketId(), step.getId(), assignee.getUserId(), Boolean.TRUE.equals(ticket.getIsLifeThreatening()));
    }

    @Override
    @Transactional
    public void notifyStepReopenedForStaff(TicketStep step, User actor, String reason) {
        if (step == null || step.getTicket() == null || step.getAssignee() == null) {
            return;
        }

        Ticket ticket = step.getTicket();
        User assignee = step.getAssignee();
        UUID actorId = actor != null ? actor.getUserId() : null;
        if (!isEligibleRecipient(assignee, actorId)) {
            return;
        }

        String stepName = resolveStepName(step);
        String locationSuffix = resolveLocationSuffix(ticket);
        String sosPrefix = resolveSosPrefix(ticket);
        String actorName = (actor != null && actor.getFullName() != null && !actor.getFullName().isBlank())
                ? "Quản lý " + actor.getFullName().trim()
                : "Quản lý";
        String formattedDeadline = formatDeadline(step.getDeadline());

        String title = sosPrefix + "Yêu cầu làm lại bước xử lý";

        StringBuilder content = new StringBuilder();
        content.append(actorName).append(" đã yêu cầu bạn thực hiện lại bước '").append(stepName).append("'").append(locationSuffix).append(".");
        if (reason != null && !reason.isBlank()) {
            content.append(" Lý do: ").append(reason.trim()).append(".");
        }
        content.append(" Bằng chứng cũ đã được xóa, vui lòng xử lý lại và nộp bằng chứng mới.");
        if (formattedDeadline != null) {
            content.append(" Hạn chót hiện tại: ").append(formattedDeadline).append(".");
        }

        createAndSendNotification(ticket, List.of(assignee), title, content.toString());

        log.info("Sent step-reopened notification to staff for ticketId={}, stepId={}, assigneeId={}, actorId={}",
                ticket.getTicketId(), step.getId(), assignee.getUserId(), actorId);
    }

    @Override
    @Transactional
    public void notifyStepDeadlineUpdatedForStaff(
            TicketStep step,
            LocalDateTime oldDeadline,
            LocalDateTime newDeadline,
            boolean wasOverdue,
            User actor
    ) {
        if (step == null || step.getTicket() == null || step.getAssignee() == null || newDeadline == null) {
            return;
        }
        if (Objects.equals(oldDeadline, newDeadline)) {
            return;
        }

        Ticket ticket = step.getTicket();
        User assignee = step.getAssignee();
        UUID actorId = actor != null ? actor.getUserId() : null;
        if (!isEligibleRecipient(assignee, actorId)) {
            return;
        }

        String stepName = resolveStepName(step);
        String locationSuffix = resolveLocationSuffix(ticket);
        String sosPrefix = resolveSosPrefix(ticket);
        String formattedOld = formatDeadline(oldDeadline);
        String formattedNew = formatDeadline(newDeadline);

        String title = wasOverdue
                ? sosPrefix + "[Gia hạn deadline] Bước xử lý đã được mở khóa"
                : sosPrefix + "[Cập nhật deadline] Thời hạn bước xử lý đã thay đổi";

        StringBuilder content = new StringBuilder();
        if (wasOverdue) {
            content.append("Quản lý đã gia hạn deadline cho bước '").append(stepName).append("'").append(locationSuffix);
            if (formattedOld != null) {
                content.append(" từ ").append(formattedOld);
            }
            content.append(" sang ").append(formattedNew).append(". ")
                    .append("Bước xử lý đã được mở khóa, vui lòng tiếp tục cập nhật tiến độ và nộp bằng chứng.");
        } else {
            content.append("Quản lý đã cập nhật deadline cho bước '").append(stepName).append("'").append(locationSuffix);
            if (formattedOld != null) {
                content.append(" từ ").append(formattedOld);
            }
            content.append(" sang ").append(formattedNew).append(". Vui lòng lưu ý hoàn thành đúng thời hạn mới.");
        }

        createAndSendNotification(ticket, List.of(assignee), title, content.toString());

        log.info("Sent step-deadline-updated notification to staff for ticketId={}, stepId={}, assigneeId={}, wasOverdue={}, newDeadline={}",
                ticket.getTicketId(), step.getId(), assignee.getUserId(), wasOverdue, formattedNew);
    }

    private List<User> resolveManagersForRecurringTickets(Collection<UUID> recurringTicketIds) {
        if (recurringTicketIds == null || recurringTicketIds.isEmpty()) {
            return Collections.emptyList();
        }

        Map<UUID, User> targetManagers = new LinkedHashMap<>();

        // 1. Tìm các Manager từ lịch sử duyệt/xử lý của các vé cũ (TicketHistory)
        List<User> historyManagers = ticketHistoryRepository.findActiveManagersByTicketIds(recurringTicketIds);
        if (historyManagers != null) {
            for (User mgr : historyManagers) {
                if (mgr != null && mgr.getUserId() != null) {
                    targetManagers.put(mgr.getUserId(), mgr);
                }
            }
        }

        // 2. Nếu chưa có, tìm Manager của các phòng ban phụ trách các bước (TicketStep) của các vé cũ
        if (targetManagers.isEmpty()) {
            List<TicketStep> steps = ticketStepRepository.findByTicketTicketIdIn(recurringTicketIds);
            if (steps != null && !steps.isEmpty()) {
                Set<UUID> departmentIds = new LinkedHashSet<>();
                for (TicketStep s : steps) {
                    if (s != null && !s.isDeleted() && s.getAssignee() != null) {
                        departmentIds.addAll(resolveUserDepartmentIds(s.getAssignee(), null));
                    }
                }
                if (!departmentIds.isEmpty()) {
                    List<User> deptManagers = userRepository.findActiveManagersByDepartmentIds(departmentIds);
                    if (deptManagers != null) {
                        for (User mgr : deptManagers) {
                            if (mgr != null && mgr.getUserId() != null) {
                                targetManagers.put(mgr.getUserId(), mgr);
                            }
                        }
                    }
                    List<User> udManagers = userDepartmentRepository.findActiveManagersByDepartmentIds(departmentIds);
                    if (udManagers != null) {
                        for (User mgr : udManagers) {
                            if (mgr != null && mgr.getUserId() != null) {
                                targetManagers.put(mgr.getUserId(), mgr);
                            }
                        }
                    }
                }
            }
        }

        return new ArrayList<>(targetManagers.values());
    }

    @Override
    @Transactional
    public void notifyRecurringTicketAlert(Ticket ticket, long occurrenceCount, Collection<UUID> recurringTicketIds) {
        if (ticket == null) {
            return;
        }

        List<User> targetManagers = resolveManagersForRecurringTickets(recurringTicketIds);
        if (targetManagers == null || targetManagers.isEmpty()) {
            targetManagers = userRepository.findActiveManagers();
        }

        if (targetManagers == null || targetManagers.isEmpty()) {
            log.warn("No active managers found for recurring ticket alert. ticketId={}", ticket.getTicketId());
            return;
        }

        String address = (ticket.getAddress() != null && !ticket.getAddress().isBlank())
                ? ticket.getAddress()
                : "vị trí đã báo";

        String title = "[Cảnh báo] Sự cố tái diễn (Lần thứ " + occurrenceCount + ")";
        String content = "Sự cố tại địa chỉ \"" + address + "\" đã xảy ra lần thứ " + occurrenceCount
                + " trong vòng 30 ngày qua dù trước đó đã hoàn tất xử lý. Vui lòng kiểm tra chất lượng giải quyết của các đơn vị phụ trách.";

        createAndSendNotification(ticket, targetManagers, title, content);

        log.info("Sent recurring ticket alert to {} targeted managers for ticketId={}, occurrenceCount={}",
                targetManagers.size(), ticket.getTicketId(), occurrenceCount);
    }

    @Override
    @Transactional
    public void notifySosTicketStatusChanged(Ticket ticket, TicketStatus prevStatus, TicketStatus newStatus) {
        if (ticket == null || ticket.getTicketId() == null || !Boolean.TRUE.equals(ticket.getIsLifeThreatening())) {
            return;
        }
        if (newStatus == null || !SOS_NOTIFY_STATUSES.contains(newStatus)) {
            return;
        }
        if (prevStatus == newStatus) {
            return;
        }

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new SosTicketStatusChangedEvent(ticket.getTicketId(), prevStatus, newStatus));
        } else {
            processSosTicketStatusChangedInternal(ticket, prevStatus, newStatus);
        }
    }

    @Override
    @Transactional
    public void processSosTicketStatusChanged(UUID ticketId, TicketStatus prevStatus, TicketStatus newStatus) {
        if (ticketId == null || newStatus == null || !SOS_NOTIFY_STATUSES.contains(newStatus) || prevStatus == newStatus) {
            return;
        }
        Ticket ticket = ticketRepository.findById(ticketId).orElse(null);
        if (ticket == null || !Boolean.TRUE.equals(ticket.getIsLifeThreatening())) {
            return;
        }
        processSosTicketStatusChangedInternal(ticket, prevStatus, newStatus);
    }

    private void processSosTicketStatusChangedInternal(Ticket ticket, TicketStatus prevStatus, TicketStatus newStatus) {
        boolean hasCoordinates = ticket.getLocation() != null;
        double sosLat = hasCoordinates ? ticket.getLocation().getY() : 0.0;
        double sosLng = hasCoordinates ? ticket.getLocation().getX() : 0.0;

        LocationBoundary boundary = null;
        if (hasCoordinates && locationService != null) {
            boundary = locationService.getBoundaryFromCoordinates(sosLat, sosLng);
        }

        String ticketAddress = (ticket.getAddress() != null && !ticket.getAddress().isBlank())
                ? ticket.getAddress().trim()
                : null;

        Optional<GeoUtils.WardLocationFilter> wardFilterOpt = Optional.empty();
        if (boundary != null && boundary.getWard() != null && !boundary.getWard().isBlank()) {
            wardFilterOpt = GeoUtils.buildWardLocationFilter(boundary.getWard(), boundary.getProvince());
        }
        if (wardFilterOpt.isEmpty() && ticketAddress != null) {
            wardFilterOpt = GeoUtils.extractWardFilterFromAddress(ticketAddress);
        }

        boolean hasWard = wardFilterOpt.isPresent();
        if (!hasWard && !hasCoordinates) {
            log.warn("Cannot resolve ward or GPS coordinates for SOS notification. ticketId={}", ticket.getTicketId());
            return;
        }

        List<String> wardCandidates = hasWard
                ? GeoUtils.buildWardMatchCandidates(wardFilterOpt.get())
                : List.of("__NONE__");
        String province = hasWard ? wardFilterOpt.get().province() : "";

        long ttlHours = locationProperties != null ? locationProperties.getTemporaryTtlHours() : 4L;
        double radiusMeters = locationProperties != null ? locationProperties.getSosRadiusMeters() : 1000.0;
        LocalDateTime cutoffTime = LocalDateTime.now().minusHours(ttlHours);

        // Lớp 1: Native UNION query khử trùng user_id trên 3 nhánh (user_address, user_temporary_address cùng phường, bán kính 1km)
        List<UUID> targetUserIds = userRepository.findSosTargetResidentIds(
                hasWard,
                wardCandidates,
                province,
                hasCoordinates,
                sosLat,
                sosLng,
                radiusMeters,
                cutoffTime
        );

        if (targetUserIds == null || targetUserIds.isEmpty()) {
            log.info("No active RESIDENT users matched SOS area for ticketId={}, status={}", ticket.getTicketId(), newStatus);
            return;
        }

        String locationLabel = ticketAddress != null
                ? ticketAddress
                : (boundary != null && boundary.getWard() != null ? boundary.getWard().trim() : "khu vực lân cận");
        String issueSummary = extractIssueSummary(ticket);
        String issueDetail = issueSummary.isEmpty() ? "" : " (" + issueSummary + ")";

        String title;
        String content;
        switch (newStatus) {
            case ASSIGNED -> {
                title = "[SOS Khu vực] Sự cố khẩn cấp đã được phân công";
                content = "Cảnh báo sự cố nguy hiểm" + issueDetail + " tại " + locationLabel
                        + " đã được tiếp nhận và phân công đơn vị chuyên trách. Người dân lưu ý cẩn trọng khi di chuyển qua khu vực này.";
            }
            case IN_PROGRESS -> {
                if (prevStatus == TicketStatus.RESOLVED) {
                    title = "[SOS Khu vực] Sự cố khẩn cấp đang được xử lý bổ sung";
                    content = "Cảnh báo sự cố nguy hiểm" + issueDetail + " tại " + locationLabel
                            + " đang được lực lượng chức năng tiếp tục xử lý bổ sung tại hiện trường. Người dân vui lòng chú ý an toàn.";
                } else {
                    title = "[SOS Khu vực] Cảnh báo sự cố khẩn cấp đang xử lý";
                    content = "Cảnh báo sự cố nguy hiểm đến tính mạng" + issueDetail + " tại " + locationLabel
                            + ": Lực lượng chức năng đang tiến hành xử lý tại hiện trường. Người dân vui lòng hạn chế di chuyển qua khu vực này.";
                }
            }
            case RESOLVED -> {
                title = "[SOS Khu vực] Sự cố khẩn cấp đã được khắc phục tại hiện trường";
                content = "Sự cố nguy hiểm" + issueDetail + " tại " + locationLabel
                        + " đã được đơn vị thi công xử lý xong tại hiện trường và đang chờ kiểm tra nghiệm thu.";
            }
            case COMPLETED -> {
                title = "[SOS Khu vực] Sự cố khẩn cấp đã hoàn tất xử lý an toàn";
                content = "Sự cố nguy hiểm" + issueDetail + " tại " + locationLabel
                        + " đã được xác nhận hoàn thành và đảm bảo an toàn cho khu vực.";
            }
            default -> {
                return;
            }
        }

        // Lớp 2: Chống trùng thông báo theo bộ (user_id, ticket_id, title)
        Set<UUID> alreadyNotifiedIds = userNotificationRepository.findNotifiedUserIdsByTicketIdAndTitle(
                ticket.getTicketId(), title
        );
        Set<UUID> excludedIds = alreadyNotifiedIds != null ? alreadyNotifiedIds : Collections.emptySet();

        List<UUID> remainingUserIds = new ArrayList<>();
        Set<UUID> dedupedIds = new LinkedHashSet<>();
        for (UUID uid : targetUserIds) {
            if (uid != null && !excludedIds.contains(uid) && dedupedIds.add(uid)) {
                remainingUserIds.add(uid);
            }
        }

        if (remainingUserIds.isEmpty()) {
            log.info("All matched residents already received SOS notification '{}' for ticketId={}. Skipping.",
                    title, ticket.getTicketId());
            return;
        }

        List<User> matchingResidents = userRepository.findAllById(remainingUserIds);
        if (matchingResidents == null || matchingResidents.isEmpty()) {
            return;
        }

        createAndSendNotification(ticket, matchingResidents, title, content);

        log.info("Sent SOS area notification for ticketId={}, transition={}->{}, recipientCount={}",
                ticket.getTicketId(), prevStatus, newStatus, matchingResidents.size());
    }

    private String extractIssueSummary(Ticket ticket) {
        try {
            if (ticket.getSubCategories() != null && !ticket.getSubCategories().isEmpty()) {
                List<String> names = new ArrayList<>();
                for (TicketSubCategory tsc : ticket.getSubCategories()) {
                    if (tsc != null && tsc.getSubCategory() != null
                            && tsc.getSubCategory().getName() != null
                            && !tsc.getSubCategory().getName().isBlank()) {
                        names.add(tsc.getSubCategory().getName().trim());
                    }
                }
                if (!names.isEmpty()) {
                    return String.join(", ", names);
                }
            }
        } catch (Exception ignored) {
            // Phòng ngừa LazyInitializationException nếu subCategories chưa được khởi tạo
        }
        return "";
    }

    @Override
    @Transactional(readOnly = true)
    public Page<NotificationResponse> getMyNotifications(Boolean isRead, Pageable pageable) {
        User currentUser = getCurrentUser();
        Pageable effectivePageable = (pageable == null || pageable.isUnpaged())
                ? Pageable.unpaged()
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.unsorted());

        Page<UserNotification> userNotifications;
        if (isRead != null) {
            userNotifications = userNotificationRepository.findByUserIdAndIsReadOrderByCreatedAtDesc(
                    currentUser.getUserId(), isRead, effectivePageable);
        } else {
            userNotifications = userNotificationRepository.findByUserIdOrderByCreatedAtDesc(
                    currentUser.getUserId(), effectivePageable);
        }
        return userNotifications.map(notificationMapper::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public long getUnreadCount() {
        User currentUser = getCurrentUser();
        return userNotificationRepository.countByUser_UserIdAndIsReadFalse(currentUser.getUserId());
    }

    @Override
    @Transactional
    public NotificationResponse markAsRead(UUID notificationId) {
        User currentUser = getCurrentUser();
        UserNotification userNotification = userNotificationRepository.findByNotificationIdAndUserId(notificationId, currentUser.getUserId())
                .orElse(null);

        if (userNotification == null) {
            if (notificationRepository.existsById(notificationId)) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
            throw new AppException(ErrorCode.NOTIFICATION_NOT_FOUND);
        }

        if (!userNotification.isRead()) {
            userNotification.setRead(true);
            userNotification.setReadAt(ZonedDateTime.now());
            userNotification = userNotificationRepository.save(userNotification);
        }
        return notificationMapper.toResponse(userNotification);
    }

    @Override
    @Transactional
    public void markAllAsRead() {
        User currentUser = getCurrentUser();
        userNotificationRepository.markAllAsReadByUserId(currentUser.getUserId());
    }

    @Override
    @Transactional
    public StaffRequestResponse sendStaffRequestToManager(CreateStaffRequest request) {
        User staff = getCurrentUser();

        if (staff.getRole() == null || !"STAFF".equalsIgnoreCase(staff.getRole().getRoleName())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Set<UUID> departmentIds = new LinkedHashSet<>();
        List<String> departmentNames = new ArrayList<>();

        if (staff.getUserId() != null && userDepartmentRepository != null) {
            List<Department> staffDepts = userDepartmentRepository.findDepartmentsByUserId(staff.getUserId());
            if (staffDepts != null) {
                for (Department dept : staffDepts) {
                    if (dept != null && !dept.isDeleted() && dept.getDepartmentId() != null) {
                        departmentIds.add(dept.getDepartmentId());
                        if (dept.getName() != null && !departmentNames.contains(dept.getName())) {
                            departmentNames.add(dept.getName());
                        }
                    }
                }
            }
        }

        UUID directDeptId = extractDirectDepartmentId(staff);
        if (directDeptId != null) {
            departmentRepository.findById(directDeptId)
                    .filter(dept -> !Boolean.TRUE.equals(dept.isDeleted()))
                    .ifPresent(dept -> {
                        departmentIds.add(dept.getDepartmentId());
                        if (dept.getName() != null && !departmentNames.contains(dept.getName())) {
                            departmentNames.add(dept.getName());
                        }
                    });
        }

        if (departmentIds.isEmpty()) {
            throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
        }

        Map<UUID, User> managersMap = new LinkedHashMap<>();
        List<User> udManagers = userDepartmentRepository.findActiveManagersByDepartmentIds(departmentIds);
        if (udManagers != null) {
            for (User mgr : udManagers) {
                if (mgr != null && mgr.getUserId() != null) {
                    managersMap.put(mgr.getUserId(), mgr);
                }
            }
        }
        List<User> directManagers = userRepository.findActiveManagersByDepartmentIds(departmentIds);
        if (directManagers != null) {
            for (User mgr : directManagers) {
                if (mgr != null && mgr.getUserId() != null) {
                    managersMap.put(mgr.getUserId(), mgr);
                }
            }
        }

        List<User> eligibleManagers = new ArrayList<>();
        Set<UUID> addedManagerIds = new HashSet<>();

        for (User mgr : managersMap.values()) {
            if (isEligibleRecipient(mgr, staff.getUserId()) && addedManagerIds.add(mgr.getUserId())) {
                eligibleManagers.add(mgr);
            }
        }

        if (eligibleManagers.isEmpty()) {
            throw new AppException(ErrorCode.MANAGER_NOT_FOUND);
        }

        TicketStep targetStep = null;
        Ticket ticket = null;

        if (request.getStepId() != null) {
            targetStep = ticketStepRepository.findById(request.getStepId())
                    .filter(s -> !s.isDeleted())
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

            if (request.getTicketId() != null && !targetStep.getTicket().getTicketId().equals(request.getTicketId())) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Bước xử lý không thuộc về sự cố đã chọn");
            }
            ticket = targetStep.getTicket();

            boolean isAssignedToStaff = targetStep.getAssignee() != null
                    && staff.getUserId() != null
                    && staff.getUserId().equals(targetStep.getAssignee().getUserId());

            boolean isAssignedToStaffDepartment = false;
            if (targetStep.getAssignee() != null) {
                Set<UUID> stepAssigneeDeptIds = resolveUserDepartmentIds(targetStep.getAssignee(), null);
                if (stepAssigneeDeptIds.stream().anyMatch(departmentIds::contains)) {
                    isAssignedToStaffDepartment = true;
                }
            }

            if (!isAssignedToStaff && !isAssignedToStaffDepartment) {
                throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền gửi yêu cầu cho bước xử lý này");
            }
        } else if (request.getTicketId() != null) {
            ticket = ticketRepository.findById(request.getTicketId())
                    .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

            List<TicketStep> ticketSteps = ticketStepRepository.findByTicketTicketId(ticket.getTicketId());
            List<TicketStep> staffRelevantSteps = new ArrayList<>();

            if (ticketSteps != null) {
                for (TicketStep s : ticketSteps) {
                    if (s != null && !s.isDeleted() && s.getAssignee() != null) {
                        boolean isMyStep = staff.getUserId() != null && staff.getUserId().equals(s.getAssignee().getUserId());
                        Set<UUID> assigneeDeptIds = resolveUserDepartmentIds(s.getAssignee(), null);
                        boolean isMyDeptStep = assigneeDeptIds.stream().anyMatch(departmentIds::contains);
                        if (isMyStep || isMyDeptStep) {
                            staffRelevantSteps.add(s);
                        }
                    }
                }
            }

            if (staffRelevantSteps.isEmpty()) {
                throw new AppException(ErrorCode.FORBIDDEN, "Bạn không có quyền gửi yêu cầu liên quan đến sự cố này");
            }

            List<TicketStep> myDirectSteps = staffRelevantSteps.stream()
                    .filter(s -> staff.getUserId() != null && s.getAssignee() != null && staff.getUserId().equals(s.getAssignee().getUserId()))
                    .toList();
            if (myDirectSteps.size() == 1) {
                targetStep = myDirectSteps.get(0);
            } else if (staffRelevantSteps.size() == 1) {
                targetStep = staffRelevantSteps.get(0);
            }
        }

        String title = request.getTitle() != null ? request.getTitle().trim() : "";
        String formattedTitle = title.startsWith("[") ? title : "[Yêu cầu từ cán bộ] " + title;
        if (formattedTitle.length() > 255) {
            formattedTitle = formattedTitle.substring(0, 255);
        }

        String deptInfo = !departmentNames.isEmpty() ? String.join(", ", departmentNames) : "Không xác định";
        StringBuilder sb = new StringBuilder();
        sb.append("Cán bộ gửi: ").append(staff.getFullName() != null ? staff.getFullName() : "Cán bộ");
        if (staff.getEmail() != null) {
            sb.append(" (").append(staff.getEmail()).append(")");
        }
        sb.append("\nPhòng ban: ").append(deptInfo).append("\n");

        if (ticket != null) {
            sb.append("Sự cố: ").append(ticket.getTicketId());
            if (ticket.getAddress() != null && !ticket.getAddress().isBlank()) {
                sb.append(" (").append(ticket.getAddress()).append(")");
            }
            sb.append("\n");
        }

        if (targetStep != null) {
            String stepName = (targetStep.getStep() != null && targetStep.getStep().getStepName() != null)
                    ? targetStep.getStep().getStepName()
                    : "Bước xử lý";
            sb.append("Bước xử lý: [").append(stepName).append("] (Mã bước: ").append(targetStep.getId()).append(")\n");
        }

        sb.append("Nội dung: ").append(request.getContent() != null ? request.getContent().trim() : "");
        String formattedContent = sb.toString();

        Notification notification = Notification.builder()
                .ticket(ticket)
                .title(formattedTitle)
                .content(formattedContent)
                .build();

        for (User manager : eligibleManagers) {
            notification.addRecipient(manager);
        }

        Notification saved = notificationRepository.save(notification);
        Notification target = saved != null ? saved : notification;

        for (UserNotification un : target.getRecipients()) {
            try {
                NotificationResponse notifResponse = notificationMapper.toResponse(un);
                messagingTemplate.convertAndSend("/topic/notifications/" + un.getUser().getUserId(), notifResponse);
            } catch (Exception e) {
                log.error("Lỗi khi gửi WebSocket notification cho manager {}: {}", un.getUser().getUserId(), e.getMessage());
            }
        }

        log.info("Staff {} sent request to {} managers. notificationId={}",
                staff.getUserId(), eligibleManagers.size(), target.getNotificationId());

        return StaffRequestResponse.builder()
                .notificationId(target.getNotificationId())
                .ticketId(ticket != null ? ticket.getTicketId() : null)
                .stepId(targetStep != null ? targetStep.getId() : null)
                .stepName(targetStep != null && targetStep.getStep() != null ? targetStep.getStep().getStepName() : null)
                .title(target.getTitle())
                .content(target.getContent())
                .recipientManagerIds(eligibleManagers.stream().map(User::getUserId).toList())
                .recipientManagerNames(eligibleManagers.stream().map(User::getFullName).toList())
                .createdAt(target.getCreatedAt() != null ? target.getCreatedAt() : ZonedDateTime.now())
                .build();
    }

    @Override
    @Transactional
    public void notifyStepAcceptanceSubmitted(TicketStep step, User staff) {
        if (step == null || step.getTicket() == null) {
            return;
        }
        Ticket ticket = step.getTicket();
        String stepName = resolveStepName(step);
        String staffName = staff != null && staff.getFullName() != null ? staff.getFullName() : "Nhân viên";
        List<User> managers = resolveDepartmentManagers(staff);
        if (managers.isEmpty()) {
            return;
        }
        String title = "Nhân viên đã nộp tài liệu nghiệm thu bước xử lý";
        String content = staffName + " vừa nộp tệp PDF nghiệm thu cho bước '" + stepName + "'"
                + resolveLocationSuffix(ticket) + ". Vui lòng kiểm tra và xác nhận.";
        createAndSendNotification(ticket, managers, title, content);
    }

    @Override
    @Transactional
    public void notifyStepAcceptanceReviewed(TicketStep step, User manager, boolean approved, String reviewNote) {
        if (step == null || step.getTicket() == null || step.getAssignee() == null) {
            return;
        }
        Ticket ticket = step.getTicket();
        String stepName = resolveStepName(step);
        String noteSuffix = (reviewNote != null && !reviewNote.isBlank()) ? " Ghi chú: " + reviewNote.trim() : "";
        String title = approved
                ? "Tài liệu nghiệm thu bước đã được phê duyệt"
                : "Tài liệu nghiệm thu bước bị từ chối";
        String content = approved
                ? "Quản lý đã phê duyệt tài liệu nghiệm thu cho bước '" + stepName + "'" + resolveLocationSuffix(ticket) + "." + noteSuffix
                : "Quản lý đã từ chối tài liệu nghiệm thu cho bước '" + stepName + "'" + resolveLocationSuffix(ticket) + ". Vui lòng kiểm tra và nộp lại." + noteSuffix;
        createAndSendNotification(ticket, List.of(step.getAssignee()), title, content);
    }

    @Override
    @Transactional
    public void notifyAcceptanceReportCreated(Ticket ticket, int version, User manager, Collection<User> staffs) {
        if (ticket == null || staffs == null || staffs.isEmpty()) {
            return;
        }
        String title = "Yêu cầu xác nhận biên bản nghiệm thu tổng (v" + version + ")";
        String content = "Quản lý vừa tạo biên bản nghiệm thu tổng phiên bản v" + version
                + " cho sự cố" + resolveLocationSuffix(ticket)
                + ". Vui lòng kiểm tra tài liệu PDF và xác nhận đồng thuận (CONFIRMED) hoặc gửi phản hồi tranh chấp (DISPUTED).";
        createAndSendNotification(ticket, staffs, title, content);
    }

    @Override
    @Transactional
    public void notifyAcceptanceReportDisputed(Ticket ticket, int version, User staff, User manager, String disputeReason) {
        if (ticket == null || manager == null) {
            return;
        }
        String staffName = staff != null && staff.getFullName() != null ? staff.getFullName() : "Nhân viên";
        String reasonSuffix = (disputeReason != null && !disputeReason.isBlank()) ? " Lý do: " + disputeReason.trim() : "";
        String title = "Cảnh báo tranh chấp biên bản nghiệm thu tổng (v" + version + ")";
        String content = staffName + " đã gửi phản hồi TRANH CHẤP (DISPUTED) đối với biên bản nghiệm thu tổng v" + version
                + " của sự cố" + resolveLocationSuffix(ticket) + "." + reasonSuffix
                + " Vui lòng kiểm tra lại và cập nhật phiên bản biên bản mới nếu cần.";
        createAndSendNotification(ticket, List.of(manager), title, content);
    }

    @Override
    @Transactional
    public void notifyAcceptanceReportCompleted(Ticket ticket, int version, User finalStaff, Collection<User> participants) {
        if (ticket == null || participants == null || participants.isEmpty()) {
            return;
        }
        String title = "Biên bản nghiệm thu tổng (v" + version + ") đã hoàn tất đồng thuận";
        String content = "100% nhân sự tham gia đã xác nhận đồng thuận biên bản nghiệm thu tổng v" + version
                + " cho sự cố" + resolveLocationSuffix(ticket)
                + ". Sự cố đã chính thức chuyển sang trạng thái Hoàn thành (COMPLETED).";
        createAndSendNotification(ticket, participants, title, content);
    }
}
