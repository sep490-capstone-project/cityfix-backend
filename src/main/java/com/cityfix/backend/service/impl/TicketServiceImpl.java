package com.cityfix.backend.service.impl;

import com.cityfix.backend.config.LocationProperties;
import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.ImageMapper;
import com.cityfix.backend.mapper.SubCategoryMapper;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.request.*;
import com.cityfix.backend.model.dto.response.DuplicateTicketResponse;
import com.cityfix.backend.model.dto.response.ImageUploadResponse;
import com.cityfix.backend.model.dto.response.LocationBoundary;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketUpvoterResponse;
import com.cityfix.backend.model.dto.response.TicketUpvotesResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.repository.projection.DuplicateTicketProjection;
import com.cityfix.backend.repository.projection.TopUpvotedTicketProjection;
import com.cityfix.backend.event.RecurringTicketEvent;
import com.cityfix.backend.service.EmailService;
import com.cityfix.backend.service.LocationService;
import com.cityfix.backend.service.NotificationService;
import com.cityfix.backend.service.TicketService;
import org.springframework.context.ApplicationEventPublisher;
import com.cloudinary.Cloudinary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import com.cityfix.backend.util.GeoUtils;
import com.cityfix.backend.util.SecurityUtils;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

@Service
@Slf4j
@RequiredArgsConstructor
public class TicketServiceImpl implements TicketService {

    private final TicketRepository ticketRepository;
    private final TicketVoteRepository ticketVoteRepository;
    private final UserRepository userRepository;
    private final UserDepartmentRepository userDepartmentRepository;
    private final SubCategoryRepository subCategoryRepository;
    private final ReportImageRepository reportImageRepository;
    private final RoutingRuleRepository routingRuleRepository;
    private final TicketStepRepository ticketStepRepository;
    private final TicketSubCategoryRepository ticketSubCategoryRepository;
    private final SubCategoryMapper subCategoryMapper;
    private final StepRepository stepRepository;
    private final TicketHistoryRepository ticketHistoryRepository;
    private final Cloudinary cloudinary;
    private final ImageMapper imageMapper;
    private final TicketMapper ticketMapper;
    private final LocationService locationService;
    private final TicketStepMapper ticketStepMapper;
    private final TicketHistoryMapper ticketHistoryMapper;
    private final EmailService emailService;
    private final SimpMessagingTemplate messagingTemplate;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher eventPublisher;
    private final UserTemporaryAddressRepository userTemporaryAddressRepository;
    private final LocationProperties locationProperties;
    private final ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    private final com.cityfix.backend.service.StaffDeadlineViolationService staffDeadlineViolationService;
    private final com.cityfix.backend.service.StaffAvailabilitySyncService staffAvailabilitySyncService;

    private static final List<String> ALLOWED_IMAGE_MIME_TYPES = List.of(
            "image/jpeg",
            "image/jpg",
            "image/png",
            "image/webp",
            "image/gif",
            "image/heic",
            "image/heif"
    );

    private static final List<String> ALLOWED_VIDEO_MIME_TYPES = List.of(
            "video/mp4",
            "video/quicktime",
            "video/webm",
            "video/x-msvideo",
            "video/3gpp"
    );

    private static final long MAX_IMAGE_SIZE = 10 * 1024 * 1024; // 10MB
    private static final long MAX_VIDEO_SIZE = 50 * 1024 * 1024; // 50MB
    private static final int MAX_FILE_COUNT = 7;

    private static final Executor uploadExecutor = Executors.newFixedThreadPool(
            Math.min(Runtime.getRuntime().availableProcessors() * 2, 8)
    );

    private final GeometryFactory geometryFactory = new GeometryFactory(new PrecisionModel(), 4326);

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

    private boolean isAdmin(User user) {
        return user != null && user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getRoleName());
    }

    private boolean isStaff(User user) {
        if (user == null || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String roleName = user.getRole().getRoleName().trim();
        return "STAFF".equalsIgnoreCase(roleName) || "ROLE_STAFF".equalsIgnoreCase(roleName);
    }

    private boolean isManager(User user) {
        return user != null && user.getRole() != null && "MANAGER".equalsIgnoreCase(user.getRole().getRoleName());
    }

    private boolean isManagerOrStaff(User user) {
        if (user == null || user.getRole() == null) return false;
        String role = user.getRole().getRoleName();
        return "MANAGER".equalsIgnoreCase(role) || "STAFF".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role);
    }

    private Set<UUID> resolveUserDepartmentIds(User user) {
        if (user == null) {
            return Collections.emptySet();
        }
        Set<UUID> deptIds = new LinkedHashSet<>();
        if (user.getUserDepartments() != null) {
            try {
                for (UserDepartment ud : user.getUserDepartments()) {
                    if (ud != null && ud.getDepartment() != null && !ud.getDepartment().isDeleted() && ud.getDepartment().getDepartmentId() != null) {
                        deptIds.add(ud.getDepartment().getDepartmentId());
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (deptIds.isEmpty() && user.getUserId() != null && userDepartmentRepository != null) {
            List<Department> fromRepo = userDepartmentRepository.findDepartmentsByUserId(user.getUserId());
            if (fromRepo != null) {
                for (Department d : fromRepo) {
                    if (d != null && !d.isDeleted() && d.getDepartmentId() != null) {
                        deptIds.add(d.getDepartmentId());
                    }
                }
            }
        }
        return deptIds;
    }

    private void validateStaffDepartmentAccess(Ticket ticket, User currentUser) {
        if (isAdmin(currentUser)) return;

        if (!isStaff(currentUser)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Set<UUID> userDeptIds = resolveUserDepartmentIds(currentUser);
        if (userDeptIds.isEmpty()) {
            throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
        }

        boolean hasSteps = ticket.getSteps() != null && !ticket.getSteps().isEmpty();
        if (hasSteps) {
            boolean belongsToDept = ticket.getSteps().stream()
                    .anyMatch(step -> {
                        if (step.getAssignee() == null) return false;
                        Set<UUID> assigneeDeptIds = resolveUserDepartmentIds(step.getAssignee());
                        return assigneeDeptIds.stream().anyMatch(userDeptIds::contains);
                    });

            if (!belongsToDept) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
        }
    }

    private void createOrUpdateTicketStep(Ticket ticket, Step step, User assignee, AssignmentStatus status) {
        createOrUpdateTicketStep(ticket, step, assignee, status, null, null);
    }

    private void createOrUpdateTicketStep(Ticket ticket, Step step, User assignee, AssignmentStatus status, LocalDateTime deadline) {
        createOrUpdateTicketStep(ticket, step, assignee, status, null, deadline);
    }

    private void createOrUpdateTicketStep(Ticket ticket, Step step, User assignee, AssignmentStatus status, LocalDateTime startedAt, LocalDateTime deadline) {
        if (ticket.getSteps() == null) {
            ticket.setSteps(new ArrayList<>());
        }
        TicketStep existingStep = ticket.getSteps().stream()
                .filter(ts -> ts.getStep() != null && step.getStepId().equals(ts.getStep().getStepId()))
                .findFirst()
                .orElse(null);

        if (existingStep != null) {
            UUID previousAssigneeId = existingStep.getAssignee() != null ? existingStep.getAssignee().getUserId() : null;
            existingStep.setAssignee(assignee);
            existingStep.setStatus(status);
            if (startedAt != null) {
                existingStep.setStartedAt(startedAt);
            }
            if (deadline != null) {
                existingStep.setDeadline(deadline);
            }
            ticketStepRepository.save(existingStep);
            syncStaffAvailabilityOnAssignment(previousAssigneeId, assignee, status);
        } else {
            TicketStep ts = ticketStepMapper.toTicketStepWithTimeline(ticket, step, assignee, status, startedAt, deadline, null);
            if (ts == null) {
                ts = ticketStepMapper.toTicketStep(ticket, step, assignee, status);
            }
            if (ts == null) {
                ts = TicketStep.builder()
                        .ticket(ticket)
                        .step(step)
                        .assignee(assignee)
                        .status(status)
                        .startedAt(startedAt)
                        .deadline(deadline)
                        .build();
            } else {
                if (startedAt != null) {
                    ts.setStartedAt(startedAt);
                }
                if (deadline != null) {
                    ts.setDeadline(deadline);
                }
            }
            ticketStepRepository.save(ts);
            ticket.getSteps().add(ts);
            syncStaffAvailabilityOnAssignment(null, assignee, status);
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

    /**
     * Bóc tách an toàn Province hoặc Ward từ chuỗi địa chỉ sự cố theo chuẩn Việt Nam.
     * Chuỗi địa chỉ chuẩn: "Số nhà, Đường, Phường/Xã, Quận/Huyện, Tỉnh/Thành phố"
     *
     * @param address Chuỗi địa chỉ sự cố từ request
     * @param type    "PROVINCE" hoặc "WARD"
     * @return Tên địa phương tương ứng hoặc null nếu không thể bóc tách
     */
    private String extractLocationFromAddress(String address, String type) {
        if (address == null || address.isBlank()) {
            return null;
        }

        String[] parts = address.split(",");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
        }

        int length = parts.length;
        if (length == 0) {
            return null;
        }

        if ("PROVINCE".equalsIgnoreCase(type)) {
            // Theo chuẩn Việt Nam: Tỉnh/Thành phố luôn nằm ở thành phần cuối cùng
            String province = parts[length - 1];
            return province.isEmpty() ? null : province;
        } else if ("WARD".equalsIgnoreCase(type)) {
            // Ưu tiên tìm thành phần có tiền tố Phường/P./Xã/Thị trấn rõ ràng (hỗ trợ cả địa chỉ 3 cấp và 2 cấp)
            for (int i = length - 2; i >= 0; i--) {
                if (parts[i].matches("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*).*")) {
                    return parts[i];
                }
            }
            // Chuẩn 4-5 thành phần: "..., Phường/Xã, Quận/Huyện, Tỉnh/Thành phố" -> (length - 3)
            if (length >= 3) {
                String ward = parts[length - 3];
                return ward.isEmpty() ? null : ward;
            } else if (length == 2) {
                // Rút gọn: "Phường/Xã, Tỉnh/Thành phố" -> parts[0]
                String ward = parts[0];
                return ward.isEmpty() ? null : ward;
            }
        }

        return null;
    }

    /**
     * Chuẩn hóa tên Tỉnh/Thành phố hoặc Phường/Xã/Thị trấn:
     * Loại bỏ khoảng trắng thừa và các tiền tố hành chính phổ biến
     * ("TP.", "Thành phố", "Tỉnh", "Phường", "P.", "Xã", "Thị trấn")
     * trước khi đối chiếu với RoutingRule.
     */
    private String normalizeLocationName(String rawName, String type) {
        if (rawName == null) {
            return null;
        }
        String cleaned = rawName.trim().replaceAll("\\s+", " ");
        if (cleaned.isEmpty()) {
            return null;
        }
        if ("PROVINCE".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(thành\\s+phố|tp\\.|tp|tỉnh)\\s*", "").trim();
            if ("HCM".equalsIgnoreCase(cleaned) || "TPHCM".equalsIgnoreCase(cleaned)) {
                cleaned = "Hồ Chí Minh";
            }
        } else if ("WARD".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*)", "").trim();
        } else {
            cleaned = cleaned.replaceFirst("(?iu)^(thành\\s+phố\\s+|tỉnh\\s+|tp\\.\\s*|tp\\s+|phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*)", "").trim();
        }
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    /**
     * Tìm kiếm nhân viên đại diện (active staff) cho phòng ban:
     * Ưu tiên tìm ở bảng chính (user_account.department_id), nếu không có sẽ fallback sang bảng phụ (user_department).
     */
    private Optional<User> findRepresentativeStaffForDepartment(UUID departmentId) {
        if (departmentId == null) {
            return Optional.empty();
        }
        Optional<User> primaryStaff = userRepository.findRepresentativeStaffByDepartmentId(departmentId);
        if (primaryStaff.isPresent()) {
            return primaryStaff;
        }
        if (userDepartmentRepository != null) {
            List<User> secondaryStaffs = userDepartmentRepository.findActiveStaffByDepartmentId(departmentId);
            if (secondaryStaffs != null && !secondaryStaffs.isEmpty()) {
                return secondaryStaffs.stream()
                        .filter(Objects::nonNull)
                        .findFirst();
            }
        }
        return Optional.empty();
    }

    /**
     * Tìm kiếm RoutingRule phù hợp cho Category, Tỉnh/Thành phố và Phường/Xã
     * kết hợp cả so khớp chính xác và so khớp chuẩn hóa linh hoạt.
     */
    private Optional<RoutingRule> findMatchingRoutingRule(UUID categoryId, String province, String ward, String rawAddress) {
        Optional<RoutingRule> ruleOpt = Optional.empty();
        if (province != null && ward != null) {
            ruleOpt = routingRuleRepository.findByCategoryCategoryIdAndProvinceAndWardAndIsDeletedFalse(
                    categoryId, province, ward);
        }
        if (ruleOpt.isPresent()) {
            return ruleOpt;
        }

        String normProvince = normalizeLocationName(province, "PROVINCE");
        String normWard = normalizeLocationName(ward, "WARD");
        String lowerAddress = rawAddress != null ? rawAddress.trim().replaceAll("\\s+", " ").toLowerCase() : "";

        List<RoutingRule> categoryRules = routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId);
        if (categoryRules != null && !categoryRules.isEmpty()) {
            // 1. So khớp chuẩn hóa cả Tỉnh/Thành phố và Phường/Xã
            if (normProvince != null && !normProvince.isEmpty() && normWard != null && !normWard.isEmpty()) {
                ruleOpt = categoryRules.stream()
                        .filter(r -> r != null && !r.isDeleted() && r.getDepartment() != null)
                        .filter(r -> r.getProvince() != null && !r.getProvince().isBlank()
                                && r.getWard() != null && !r.getWard().isBlank())
                        .filter(r -> {
                            String ruleProvince = normalizeLocationName(r.getProvince(), "PROVINCE");
                            String ruleWard = normalizeLocationName(r.getWard(), "WARD");
                            return normProvince.equalsIgnoreCase(ruleProvince)
                                    && normWard.equalsIgnoreCase(ruleWard);
                        })
                        .findFirst();
                if (ruleOpt.isPresent()) {
                    return ruleOpt;
                }
            }

            // 2. Đối chiếu chuẩn hóa trực tiếp trên chuỗi địa chỉ (trường hợp địa chỉ không chuẩn dấu phẩy)
            if (!lowerAddress.isEmpty()) {
                ruleOpt = categoryRules.stream()
                        .filter(r -> r != null && !r.isDeleted() && r.getDepartment() != null)
                        .filter(r -> r.getProvince() != null && !r.getProvince().isBlank()
                                && r.getWard() != null && !r.getWard().isBlank())
                        .filter(r -> {
                            String ruleProvince = normalizeLocationName(r.getProvince(), "PROVINCE");
                            String ruleWard = normalizeLocationName(r.getWard(), "WARD");
                            boolean provMatch = (ruleProvince != null && !ruleProvince.isEmpty() && lowerAddress.contains(ruleProvince.toLowerCase()))
                                    || (normProvince != null && normProvince.equalsIgnoreCase(ruleProvince));
                            boolean wardMatch = (ruleWard != null && !ruleWard.isEmpty() && lowerAddress.contains(ruleWard.toLowerCase()))
                                    || (normWard != null && normWard.equalsIgnoreCase(ruleWard));
                            return provMatch && wardMatch;
                        })
                        .findFirst();
                if (ruleOpt.isPresent()) {
                    return ruleOpt;
                }
            }
        }

        // 3. Fallback cấp Tỉnh/Thành phố (ward = null)
        if (province != null) {
            ruleOpt = routingRuleRepository.findByCategoryCategoryIdAndProvinceAndWardAndIsDeletedFalse(
                    categoryId, province, null);
            if (ruleOpt.isPresent()) {
                return ruleOpt;
            }
        }

        if (categoryRules != null && !categoryRules.isEmpty() && normProvince != null && !normProvince.isEmpty()) {
            ruleOpt = categoryRules.stream()
                    .filter(r -> r != null && !r.isDeleted() && r.getDepartment() != null)
                    .filter(r -> r.getProvince() != null && !r.getProvince().isBlank()
                            && (r.getWard() == null || r.getWard().isBlank()))
                    .filter(r -> {
                        String ruleProvince = normalizeLocationName(r.getProvince(), "PROVINCE");
                        return normProvince.equalsIgnoreCase(ruleProvince);
                    })
                    .findFirst();
        }

        return ruleOpt;
    }

    @Override
    @Transactional
    public TicketResponse createTicket(CreateTicketRequest request) {
        User user = getCurrentUser();

        List<SubCategory> subCategories = new ArrayList<>();
        if (request.getSubCategoryIds() != null && !request.getSubCategoryIds().isEmpty()) {
            Set<UUID> seenSubCatIds = new HashSet<>();
            for (UUID subCatId : request.getSubCategoryIds()) {
                if (subCatId == null) {
                    throw new AppException(ErrorCode.INVALID_REQUEST, "Mã sự cố phụ không được để trống");
                }
                if (!seenSubCatIds.add(subCatId)) {
                    throw new AppException(ErrorCode.INVALID_REQUEST, "Duplicate subcategory is not allowed");
                }
            }
            for (UUID subCatId : request.getSubCategoryIds()) {
                SubCategory subCat = subCategoryRepository.findById(subCatId)
                        .orElseThrow(() -> new AppException(ErrorCode.SUBCATEGORY_NOT_FOUND));
                if (!subCat.isActive() || subCat.isDeleted()) {
                    throw new AppException(ErrorCode.INVALID_REQUEST, "Sự cố phụ đã bị vô hiệu hóa hoặc bị xóa");
                }
                subCategories.add(subCat);
            }
        }

        Point location = geometryFactory.createPoint(new Coordinate(request.getLongitude(), request.getLatitude()));

        boolean isDangerous = (request.getPriority() == com.cityfix.backend.model.enums.Priority.HIGH || request.getPriority() == com.cityfix.backend.model.enums.Priority.MEDIUM);
        boolean isAiUncertain = (request.getConfidenceScore() != null && request.getConfidenceScore() < 70.0);
        boolean needsReview = isDangerous || isAiUncertain;
        boolean isMultiSubCategory = subCategories.size() > 1;
        boolean finalNeedsReview = needsReview || isMultiSubCategory;

        // Auto-Routing Engine lookup: Ưu tiên Tọa độ GPS (PostGIS) -> Fallback Address
        Department assignedDepartment = null;
        User autoStaff = null;

        if (!finalNeedsReview && !subCategories.isEmpty()) {
            Category singleCategory = subCategories.get(0).getCategory();
            if (singleCategory != null) {
                String province = null;
                String ward = null;

                // Ưu tiên 1: Tra cứu địa giới hành chính bằng PostGIS từ tọa độ GPS
                if (request.getLatitude() != null && request.getLongitude() != null) {
                    LocationBoundary boundary = locationService.getBoundaryFromCoordinates(
                            request.getLatitude(), request.getLongitude()
                    );
                    if (boundary != null) {
                        province = boundary.getProvince();
                        ward = boundary.getWard();
                    }
                }

                // Ưu tiên 2 (Fallback): Bóc tách từ chuỗi Address nếu chưa xác định được từ GPS
                if (province == null || ward == null) {
                    if (province == null) {
                        province = extractLocationFromAddress(request.getAddress(), "PROVINCE");
                    }
                    if (ward == null) {
                        ward = extractLocationFromAddress(request.getAddress(), "WARD");
                    }
                }

                Optional<RoutingRule> ruleOpt = findMatchingRoutingRule(
                        singleCategory.getCategoryId(), province, ward, request.getAddress());

                if (ruleOpt.isPresent()) {
                    assignedDepartment = ruleOpt.get().getDepartment();
                }
            }

            if (assignedDepartment != null) {
                autoStaff = findRepresentativeStaffForDepartment(assignedDepartment.getDepartmentId()).orElse(null);
            }

            // Nếu không tìm thấy department hoặc không tìm thấy staff -> chuyển sang duyệt thủ công
            if (assignedDepartment == null || autoStaff == null) {
                finalNeedsReview = true;
            }
        }

        TicketStatus initialStatus = finalNeedsReview ? TicketStatus.INITIATED : TicketStatus.ASSIGNED;

        Ticket ticket = ticketMapper.toTicket(request, user, location, initialStatus, finalNeedsReview);
        if (request.getIsAnonymous() != null) {
            ticket.setIsAnonymous(request.getIsAnonymous());
        }
        ticket = ticketRepository.save(ticket);

        LocalDateTime currentStart = ticket.getCreatedAt() != null ? ticket.getCreatedAt() : LocalDateTime.now();
        for (SubCategory subCat : subCategories) {
            TicketSubCategory tsc = TicketSubCategory.builder()
                    .ticket(ticket)
                    .subCategory(subCat)
                    .build();
            ticketSubCategoryRepository.save(tsc);
            ticket.getSubCategories().add(tsc);

            // Persist corresponding TicketStep rows with autoStaff
            if (!finalNeedsReview && autoStaff != null) {
                List<Step> steps = stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCat.getSubCategoryId());
                for (Step s : steps) {
                    LocalDateTime stepStart = currentStart;
                    LocalDateTime stepDeadline = null;
                    if (s.getDuration() != null && s.getDuration() > 0) {
                        stepDeadline = stepStart.plusHours(s.getDuration());
                        currentStart = stepDeadline;
                    }
                    createOrUpdateTicketStep(ticket, s, autoStaff, AssignmentStatus.ASSIGNED, stepStart, stepDeadline);
                }
            }
        }

        // Calculate and set deadline
        ticket.setDeadline(calculateTicketDeadline(ticket));

        if (!finalNeedsReview && autoStaff != null && notificationService != null && ticket.getSteps() != null) {
            for (TicketStep assignedStep : ticket.getSteps()) {
                if (assignedStep != null && !assignedStep.isDeleted() && assignedStep.getAssignee() != null) {
                    notificationService.notifyStepAssigned(assignedStep, null);
                }
            }
        }

        // Audit Log
        String historyNote;
        if (finalNeedsReview) {
            if (isMultiSubCategory) {
                historyNote = "Chuyển sang duyệt thủ công do sự cố có nhiều danh mục chi tiết";
            } else if (assignedDepartment != null) {
                historyNote = "Chuyển sang duyệt thủ công do tính chất nguy hiểm hoặc điểm AI thấp (Đã dự kiến gợi ý: " + assignedDepartment.getName() + ")";
            } else {
                historyNote = "Chuyển sang duyệt thủ công do chưa có quy tắc định tuyến phù hợp";
            }
        } else {
            historyNote = "Tự động định tuyến thành công tới đơn vị: " + assignedDepartment.getName();
        }

        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, user, ActionType.ROUTED, null, initialStatus, historyNote
        );
        ticketHistoryRepository.save(history);

        List<String> finalImageUrls = new ArrayList<>();
        if (request.getImageUrls() != null && !request.getImageUrls().isEmpty()) {
            request.getImageUrls().stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(url -> !url.isBlank())
                    .forEach(finalImageUrls::add);
        } else if (request.getImageUrl() != null && !request.getImageUrl().isBlank()) {
            finalImageUrls.add(request.getImageUrl().trim());
        }

        for (String imgUrl : finalImageUrls) {
            ReportImage reportImage = imageMapper.toReportImage(ticket, imgUrl);
            if (reportImage.getTicket() == null) {
                reportImage.setTicket(ticket);
            }
            ticket.getImages().add(reportImage);
            reportImageRepository.save(reportImage);
        }

        String firstImageUrl = finalImageUrls.isEmpty() ? null : finalImageUrls.get(0);
        ticket.setImageUrl(firstImageUrl);

        // Recurring Ticket Alert Engine (Event-driven, Non-blocking, Transaction-safe)
        if (request.getLatitude() != null && request.getLongitude() != null && request.getSubCategoryIds() != null && !request.getSubCategoryIds().isEmpty()) {
            try {
                long completedCount = ticketRepository.countRecurringCompletedTickets(
                        request.getLatitude(),
                        request.getLongitude(),
                        request.getSubCategoryIds(),
                        ticket.getTicketId()
                );
                if (completedCount >= 2) {
                    List<UUID> recurringTicketIds = ticketRepository.findRecurringCompletedTicketIds(
                            request.getLatitude(),
                            request.getLongitude(),
                            request.getSubCategoryIds(),
                            ticket.getTicketId()
                    );
                    eventPublisher.publishEvent(new RecurringTicketEvent(ticket, completedCount + 1, recurringTicketIds));
                }
            } catch (Exception e) {
                log.error("Lỗi khi kiểm tra cảnh báo sự cố tái diễn cho ticket {}: {}", ticket.getTicketId(), e.getMessage(), e);
            }
        }

        return ticketMapper.toTicketResponse(ticket);
    }

    @Override
    @Transactional
    public void upvoteTicket(UUID ticketId) {
        User user = getCurrentUser();

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        if (ticket.getUser() != null
                && ticket.getUser().getUserId() != null
                && ticket.getUser().getUserId().equals(user.getUserId())) {
            throw new AppException(ErrorCode.TICKET_CREATOR_CANNOT_UPVOTE);
        }

        Set<TicketStatus> restrictedStatuses = EnumSet.of(
                TicketStatus.RESOLVED,
                TicketStatus.COMPLETED,
                TicketStatus.CANCELLED
        );

        if (restrictedStatuses.contains(ticket.getStatus())) {
            throw new AppException(ErrorCode.TICKET_CANNOT_UPVOTE);
        }

        if (ticketVoteRepository.existsByTicket_TicketIdAndUser_UserId(ticketId, user.getUserId())) {
            throw new AppException(ErrorCode.TICKET_ALREADY_UPVOTED);
        }

        TicketVote vote = TicketVote.builder()
                .ticket(ticket)
                .user(user)
                .build();
        
        ticketVoteRepository.save(vote);
    }

    @Override
    @Transactional(readOnly = true)
    public TicketUpvotesResponse getTicketUpvotes(UUID ticketId) {
        if (!ticketRepository.existsById(ticketId)) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }

        List<TicketVote> votes = ticketVoteRepository.findByTicketIdWithUserOrderByCreatedAtDesc(ticketId);
        List<TicketUpvoterResponse> upvoters = votes.stream()
                .filter(Objects::nonNull)
                .map(vote -> {
                    User upvoter = vote.getUser();
                    return TicketUpvoterResponse.builder()
                            .userId(upvoter != null ? upvoter.getUserId() : null)
                            .fullName(upvoter != null ? upvoter.getFullName() : null)
                            .upvotedAt(vote.getCreatedAt())
                            .build();
                })
                .toList();

        return TicketUpvotesResponse.builder()
                .ticketId(ticketId)
                .upvoteCount(upvoters.size())
                .upvoters(upvoters)
                .build();
    }

    @Override
    public List<ImageUploadResponse> uploadImage(List<MultipartFile> files, String folder) {
        if (files == null || files.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_FILE_FORMAT);
        }

        if (files.size() > MAX_FILE_COUNT) {
            throw new AppException(ErrorCode.FILE_COUNT_EXCEEDED);
        }

        for (MultipartFile file : files) {
            validateFile(file);
        }

        String targetFolder = (folder != null && !folder.isBlank()) ? folder : "cityfix/reports";

        List<CompletableFuture<ImageUploadResponse>> futures = files.stream()
                .map(file -> CompletableFuture.supplyAsync(() -> uploadSingleFile(file, targetFolder), uploadExecutor))
                .toList();

        try {
            CompletableFuture<Void> allOf = CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
            allOf.join();
            return futures.stream().map(CompletableFuture::join).toList();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof AppException appException) {
                throw appException;
            }
            log.error("Lỗi khi upload tệp lên Cloudinary: {}", e.getMessage(), e);
            throw new AppException(ErrorCode.IMAGE_UPLOAD_FAILED);
        }
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_FILE_FORMAT);
        }

        String contentType = file.getContentType();
        if (contentType == null) {
            throw new AppException(ErrorCode.INVALID_FILE_FORMAT);
        }

        String lowerContentType = contentType.toLowerCase();
        boolean isImage = ALLOWED_IMAGE_MIME_TYPES.contains(lowerContentType);
        boolean isVideo = ALLOWED_VIDEO_MIME_TYPES.contains(lowerContentType);

        if (!isImage && !isVideo) {
            throw new AppException(ErrorCode.INVALID_FILE_FORMAT);
        }

        if (isImage && file.getSize() > MAX_IMAGE_SIZE) {
            throw new AppException(ErrorCode.FILE_SIZE_EXCEEDED);
        }

        if (isVideo && file.getSize() > MAX_VIDEO_SIZE) {
            throw new AppException(ErrorCode.FILE_SIZE_EXCEEDED);
        }
    }

    private ImageUploadResponse uploadSingleFile(MultipartFile file, String targetFolder) {
        try {
            Map<String, Object> uploadParams = Map.of(
                    "folder", targetFolder,
                    "resource_type", "auto",
                    "unique_filename", true
            );
            @SuppressWarnings("unchecked")
            Map<String, Object> uploadResult = cloudinary.uploader().upload(file.getBytes(), uploadParams);
            return imageMapper.toImageUploadResponse(uploadResult);
        } catch (IOException e) {
            log.error("Lỗi khi upload tệp lên Cloudinary: {}", e.getMessage(), e);
            throw new AppException(ErrorCode.IMAGE_UPLOAD_FAILED);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<DuplicateTicketResponse> findDuplicateTickets(Double latitude, Double longitude, UUID subCategoryId) {
        if (latitude == null || longitude == null || subCategoryId == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR);
        }
        List<DuplicateTicketProjection> projections = ticketRepository.findDuplicateTickets(latitude, longitude, subCategoryId);
        return ticketMapper.toDuplicateTicketResponseList(projections);
    }
    
    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getInitiatedTickets(Pageable pageable) {
        Page<Ticket> tickets = ticketRepository.findByStatus(TicketStatus.INITIATED, pageable);
        return tickets.map(ticketMapper::toTicketResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getInProgressTickets(Pageable pageable) {
        Page<Ticket> tickets = ticketRepository.findByStatus(TicketStatus.IN_PROGRESS, pageable);
        return tickets.map(ticketMapper::toTicketResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getMyReportedTickets(Pageable pageable) {
        User currentUser = getCurrentUser();
        Page<Ticket> tickets = ticketRepository.findByUserId(currentUser.getUserId(), pageable);
        return tickets.map(ticketMapper::toTicketResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getMyUpvotedTickets(Pageable pageable) {
        User currentUser = getCurrentUser();
        Page<Ticket> tickets = ticketRepository.findUpvotedTicketsByUserId(currentUser.getUserId(), pageable);
        return tickets.map(ticketMapper::toTicketResponse);
    }

    private Optional<GeoUtils.WardLocationFilter> resolveCurrentUserWardFilter(User currentUser) {
        if (currentUser == null) {
            return Optional.empty();
        }
        return GeoUtils.buildWardLocationFilter(currentUser.getWard(), currentUser.getProvince());
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getLifeThreateningTicketsInSameWard(Pageable pageable) {
        User currentUser = getCurrentUser();

        Optional<GeoUtils.WardLocationFilter> homeFilterOpt = resolveCurrentUserWardFilter(currentUser);
        List<TicketStatus> targetStatuses = List.of(
                TicketStatus.ASSIGNED,
                TicketStatus.IN_PROGRESS,
                TicketStatus.RESOLVED
        );

        long ttlHours = locationProperties != null ? locationProperties.getTemporaryTtlHours() : 4L;
        double radiusMeters = locationProperties != null ? locationProperties.getSosRadiusMeters() : 1000.0;
        LocalDateTime cutoffTime = LocalDateTime.now().minusHours(ttlHours);

        Optional<UserTemporaryAddress> activeTempOpt = (userTemporaryAddressRepository != null && currentUser.getUserId() != null)
                ? userTemporaryAddressRepository.findActiveByUserId(currentUser.getUserId(), cutoffTime)
                : Optional.empty();

        // Fallback an toàn: nếu chưa có vị trí tạm thời hoặc đã quá hạn TTL -> lọc theo user_address như cũ
        if (activeTempOpt.isEmpty()) {
            if (homeFilterOpt.isEmpty()) {
                return Page.empty(pageable);
            }
            GeoUtils.WardLocationFilter filter = homeFilterOpt.get();
            Page<Ticket> tickets = ticketRepository.findLifeThreateningTicketsByWard(
                    filter.rawWard(), filter.wardPattern(), filter.province(), targetStatuses, pageable
            );
            return tickets.map(ticketMapper::toTicketResponse);
        }

        UserTemporaryAddress tempAddress = activeTempOpt.get();
        Optional<GeoUtils.WardLocationFilter> tempFilterOpt = GeoUtils.buildWardLocationFilter(
                tempAddress.getWard(), tempAddress.getProvince()
        );

        boolean hasHomeWard = homeFilterOpt.isPresent();
        String homeWardPattern = hasHomeWard ? homeFilterOpt.get().wardPattern() : "";
        List<String> homeWardCandidates = hasHomeWard
                ? GeoUtils.buildWardMatchCandidates(homeFilterOpt.get())
                : List.of("__NONE__");
        String homeProvince = hasHomeWard ? homeFilterOpt.get().province() : "";

        boolean hasTempWard = tempFilterOpt.isPresent();
        String tempWardPattern = hasTempWard ? tempFilterOpt.get().wardPattern() : "";
        List<String> tempWardCandidates = hasTempWard
                ? GeoUtils.buildWardMatchCandidates(tempFilterOpt.get())
                : List.of("__NONE__");
        String tempProvince = hasTempWard ? tempFilterOpt.get().province() : "";

        boolean hasTempCoords = tempAddress.getLatitude() != null && tempAddress.getLongitude() != null;
        double tempLat = hasTempCoords ? tempAddress.getLatitude() : 0.0;
        double tempLng = hasTempCoords ? tempAddress.getLongitude() : 0.0;

        if (!hasHomeWard && !hasTempWard && !hasTempCoords) {
            return Page.empty(pageable);
        }

        List<String> statusNames = targetStatuses.stream().map(Enum::name).toList();
        Page<UUID> ticketIdPage = ticketRepository.findLifeThreateningTicketIdsByHomeOrTempLocation(
                hasHomeWard,
                homeWardPattern,
                homeWardCandidates,
                homeProvince,
                hasTempWard,
                tempWardPattern,
                tempWardCandidates,
                tempProvince,
                hasTempCoords,
                tempLat,
                tempLng,
                radiusMeters,
                statusNames,
                pageable
        );

        if (ticketIdPage == null || ticketIdPage.isEmpty()) {
            return Page.empty(pageable);
        }

        List<UUID> orderedIds = ticketIdPage.getContent();
        List<Ticket> fetchedTickets = ticketRepository.findAllWithSubCategoriesByTicketIdIn(orderedIds);
        Map<UUID, Ticket> ticketMap = fetchedTickets.stream()
                .collect(Collectors.toMap(Ticket::getTicketId, t -> t, (a, b) -> a));

        List<TicketResponse> orderedResponses = orderedIds.stream()
                .map(ticketMap::get)
                .filter(Objects::nonNull)
                .map(ticketMapper::toTicketResponse)
                .toList();

        return new PageImpl<>(orderedResponses, pageable, ticketIdPage.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public List<TicketResponse> getTopUpvotedTicketsInSameWard() {
        User currentUser = getCurrentUser();

        Optional<GeoUtils.WardLocationFilter> filterOpt = resolveCurrentUserWardFilter(currentUser);
        if (filterOpt.isEmpty()) {
            return Collections.emptyList();
        }

        GeoUtils.WardLocationFilter filter = filterOpt.get();
        List<TicketStatus> targetStatuses = List.of(
                TicketStatus.ASSIGNED,
                TicketStatus.IN_PROGRESS
        );

        List<TopUpvotedTicketProjection> topProjections = ticketRepository.findTopUpvotedTicketIdsByWard(
                filter.rawWard(),
                filter.wardPattern(),
                filter.province(),
                targetStatuses,
                PageRequest.of(0, 3)
        );

        if (topProjections == null || topProjections.isEmpty()) {
            return Collections.emptyList();
        }

        List<UUID> topTicketIds = new ArrayList<>(topProjections.size());
        Map<UUID, Long> upvoteCountMap = new HashMap<>(topProjections.size());
        for (TopUpvotedTicketProjection proj : topProjections) {
            if (proj != null && proj.getTicketId() != null) {
                topTicketIds.add(proj.getTicketId());
                upvoteCountMap.put(proj.getTicketId(), proj.getUpvoteCount() != null ? proj.getUpvoteCount() : 0L);
            }
        }

        if (topTicketIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<Ticket> hydratedTickets = ticketRepository.findAllWithSubCategoriesByTicketIdIn(topTicketIds);
        if (hydratedTickets == null || hydratedTickets.isEmpty()) {
            return Collections.emptyList();
        }

        Map<UUID, Ticket> ticketById = new HashMap<>(hydratedTickets.size());
        for (Ticket ticket : hydratedTickets) {
            if (ticket != null && ticket.getTicketId() != null) {
                ticketById.put(ticket.getTicketId(), ticket);
            }
        }

        List<TicketResponse> orderedResponses = new ArrayList<>(topTicketIds.size());
        for (UUID ticketId : topTicketIds) {
            Ticket ticket = ticketById.get(ticketId);
            if (ticket != null) {
                TicketResponse response = ticketMapper.toTicketResponse(ticket);
                if (response != null) {
                    response.setUpvoteCount(upvoteCountMap.getOrDefault(ticketId, 0L));
                    orderedResponses.add(response);
                }
            }
        }

        return orderedResponses;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TicketResponse> getAssignedTicketsForStaff(
            AssignmentStatus status, Pageable pageable) {
        User currentUser = getCurrentUser();

        if (resolveUserDepartmentIds(currentUser).isEmpty()) {
            throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
        }

        List<AssignmentStatus> targetStatuses = (status != null)
                ? List.of(status)
                : List.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_PROGRESS, AssignmentStatus.RESOLVED);

        Pageable unsortedPageable = (pageable == null || pageable.isUnpaged())
                ? Pageable.unpaged()
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.unsorted());

        Page<Ticket> ticketsPage =
                ticketStepRepository.findDistinctTicketsByAssigneeUserIdAndStatusIn(
                        currentUser.getUserId(), targetStatuses, unsortedPageable
                );

        return ticketsPage.map(ticket -> {
            TicketResponse response = ticketMapper.toTicketResponse(ticket);
            if (response != null) {
                List<TicketStep> staffSteps = (ticket.getSteps() != null ? ticket.getSteps() : Collections.<TicketStep>emptyList())
                        .stream()
                        .filter(s -> s != null && !s.isDeleted())
                        .filter(s -> s.getAssignee() != null && currentUser.getUserId().equals(s.getAssignee().getUserId()))
                        .filter(s -> targetStatuses.contains(s.getStatus()))
                        .sorted(Comparator.comparing(TicketStep::getStepNumber, Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(TicketStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(TicketStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                        .toList();
                response.setSteps(ticketStepMapper.toTicketStepResponseList(staffSteps));
            }
            return response;
        });
    }

    @Override
    @Transactional
    public TicketResponse assignTicket(UUID ticketId, AssignTicketRequest request) {
        User currentUser = getCurrentUser();

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        validateStaffDepartmentAccess(ticket, currentUser);

        if (ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.COMPLETED) {
            throw new AppException(ErrorCode.TICKET_INVALID_STATUS);
        }

        List<TicketStep> steps = ticketStepRepository.findByTicketTicketIdAndStatusInOrderByCreatedAtAsc(
                ticketId, List.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_PROGRESS));

        TicketStep stepToAssign;
        if (request.getStepId() != null) {
            stepToAssign = steps.stream()
                    .filter(s -> s.getId() != null && s.getId().equals(request.getStepId()))
                    .findFirst()
                    .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));
        } else {
            stepToAssign = steps.stream().findFirst()
                    .orElseThrow(() -> new AppException(ErrorCode.INVALID_REQUEST));
        }

        User assignee = userRepository.findById(request.getAssigneeId())
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (assignee.isDeleted() || assignee.getStatus() != com.cityfix.backend.model.enums.UserStatus.ACTIVE) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Nhân viên được phân công không còn hoạt động");
        }
        if (!isStaff(assignee)) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Người được phân công bước xử lý phải có vai trò STAFF");
        }

        Set<UUID> assigneeDeptIds = resolveUserDepartmentIds(assignee);
        if (assigneeDeptIds.isEmpty()) {
            throw new AppException(ErrorCode.USER_NOT_IN_DEPARTMENT);
        }

        if (stepToAssign.getAssignee() != null) {
            Set<UUID> currentAssigneeDeptIds = resolveUserDepartmentIds(stepToAssign.getAssignee());
            if (!currentAssigneeDeptIds.isEmpty() && assigneeDeptIds.stream().noneMatch(currentAssigneeDeptIds::contains)) {
                throw new AppException(ErrorCode.INVALID_REQUEST);
            }
        }
        if (!isAdmin(currentUser)) {
            Set<UUID> currentUserDeptIds = resolveUserDepartmentIds(currentUser);
            if (currentUserDeptIds.isEmpty() || assigneeDeptIds.stream().noneMatch(currentUserDeptIds::contains)) {
                throw new AppException(ErrorCode.INVALID_REQUEST);
            }
        }

        UUID previousAssigneeId = stepToAssign.getAssignee() != null ? stepToAssign.getAssignee().getUserId() : null;
        stepToAssign.setAssignee(assignee);
        stepToAssign.setStatus(AssignmentStatus.ASSIGNED);
        ticketStepRepository.save(stepToAssign);
        syncStaffAvailabilityOnAssignment(previousAssigneeId, assignee, AssignmentStatus.ASSIGNED);

        TicketStatus prevStatus = ticket.getStatus();
        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket = ticketRepository.save(ticket);

        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, currentUser, ActionType.ASSIGNED, prevStatus, TicketStatus.ASSIGNED, "Phân công cho " + assignee.getFullName()
        );
        ticketHistoryRepository.save(history);
        if (notificationService != null) {
            notificationService.notifyStepAssigned(stepToAssign, currentUser);
            notificationService.notifySosTicketStatusChanged(ticket, prevStatus, TicketStatus.ASSIGNED);
        }

        return ticketMapper.toTicketResponse(ticket);
    }

    @Override
    @Transactional
    public TicketResponse cancelTicket(UUID ticketId) {
        User currentUser = getCurrentUser();

        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new AppException(ErrorCode.TICKET_NOT_FOUND));

        if (ticket.getUser() == null || !ticket.getUser().getUserId().equals(currentUser.getUserId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        if (ticket.getStatus() != TicketStatus.INITIATED) {
            throw new AppException(ErrorCode.TICKET_INVALID_STATUS);
        }

        ticket.setStatus(TicketStatus.CANCELLED);
        cascadeCancelTicketSteps(ticketId);

        TicketHistory history = ticketHistoryMapper.toTicketHistory(
                ticket, currentUser, ActionType.CANCELLED, TicketStatus.INITIATED, TicketStatus.CANCELLED, "Người dân tự hủy vé"
        );
        ticketHistoryRepository.save(history);

        ticket = ticketRepository.save(ticket);
        return ticketMapper.toTicketResponse(ticket);
    }

    @Override
    @Transactional(readOnly = true)
    public List<com.cityfix.backend.model.dto.response.TicketHistoryResponse> getTicketHistory(UUID ticketId) {
        if (!ticketRepository.existsById(ticketId)) {
            throw new AppException(ErrorCode.TICKET_NOT_FOUND);
        }
        List<TicketHistory> histories = ticketHistoryRepository.findByTicketTicketIdOrderByCreatedAtDesc(ticketId);
        return ticketHistoryMapper.toTicketHistoryResponseList(histories);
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
        if (ticket != null && ticket.getTicketId() != null) {
            List<TicketStep> steps = ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticket.getTicketId());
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
                ticket.setSteps(steps);
            }
            ticket.setDeadline(calculateTicketDeadline(ticket));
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

        ticket.setSteps(steps);
        ticket.setDeadline(calculateTicketDeadline(ticket));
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
    public LocalDateTime calculateTicketDeadline(Ticket ticket) {
        if (ticket == null) return null;
        List<TicketStep> steps = ticket.getSteps();
        if (steps == null || steps.isEmpty()) {
            if (ticket.getTicketId() != null) {
                steps = ticketStepRepository.findByTicketTicketId(ticket.getTicketId());
            }
        }
        if (steps == null || steps.isEmpty()) {
            return null;
        }
        return steps.stream()
                .filter(Objects::nonNull)
                .filter(s -> !s.isDeleted())
                .filter(s -> s.getStatus() != AssignmentStatus.CANCELLED)
                .map(TicketStep::getDeadline)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);
    }
}
