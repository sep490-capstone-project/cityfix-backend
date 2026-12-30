package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.response.ManagerDepartmentResponse;
import com.cityfix.backend.model.dto.response.SuggestedAssigneeResponse;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.Priority;

import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.impl.ManagerTicketServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import com.cityfix.backend.model.dto.request.ReviewTicketRequest;
import com.cityfix.backend.model.dto.request.StepDeadlineItem;
import com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepDependenciesRequest;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.enums.AssignmentStatus;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ManagerTicketServiceImplTest {

    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private TicketMapper ticketMapper;
    @Mock
    private TicketStepMapper ticketStepMapper;
    @Mock
    private TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private TicketService ticketService;
    @Mock
    private DepartmentRepository departmentRepository;
    @Mock
    private RoutingRuleRepository routingRuleRepository;
    @Mock
    private StepRepository stepRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private SubCategoryRepository subCategoryRepository;
    @Mock
    private UserDepartmentRepository userDepartmentRepository;
    @Mock
    private NotificationService notificationService;
    @Mock
    private EmailService emailService;
    @Mock
    private TicketWorkflowEngine ticketWorkflowEngine;
    @Mock
    private com.cityfix.backend.service.impl.ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    @Mock
    private StaffDeadlineViolationService staffDeadlineViolationService;
    @Mock
    private StaffTicketQueueService staffTicketQueueService;
    @Mock
    private TicketStepSubStepRepository ticketStepSubStepRepository;
    @Mock
    private StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;
    @Mock
    private SecurityContext securityContext;

    @InjectMocks
    private ManagerTicketServiceImpl managerTicketService;

    private User managerUser;
    private User staffUser;
    private Ticket ticket;
    private UUID ticketId;

    @BeforeEach
    void setUp() {
        Role managerRole = new Role(UUID.randomUUID(), "MANAGER");
        Role staffRole = new Role(UUID.randomUUID(), "STAFF");

        managerUser = new User();
        managerUser.setUserId(UUID.randomUUID());
        managerUser.setEmail("manager@cityfix.com");
        managerUser.setRole(managerRole);
        managerUser.setManagementLevel(com.cityfix.backend.model.enums.ManagementLevel.WARD);

        lenient().when(managerDepartmentAccessValidator.resolveAllowedTicketLevels(any()))
                .thenReturn(Set.of(
                        com.cityfix.backend.model.enums.ManagementLevel.WARD,
                        com.cityfix.backend.model.enums.ManagementLevel.THIRD_PARTY
                ));

        staffUser = new User();
        staffUser.setUserId(UUID.randomUUID());
        staffUser.setEmail("staff@cityfix.com");
        staffUser.setRole(staffRole);

        ticketId = UUID.randomUUID();
        ticket = new Ticket();
        ticket.setTicketId(ticketId);
    }

    private void mockCurrentUser(User user) {
        SecurityContextHolder.setContext(securityContext);
        when(securityContext.getAuthentication()).thenReturn(
                new UsernamePasswordAuthenticationToken(user.getEmail(), "password", Collections.emptyList())
        );
        when(userRepository.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("updateTicketStepDeadline_byManager_cascadesSubsequentStepsAndUpdatesTicketDeadline")
    void updateTicketStepDeadline_byManager_cascadesSubsequentStepsAndUpdatesTicketDeadline() {
        mockCurrentUser(managerUser);

        UUID stepId1 = UUID.randomUUID();
        UUID stepId2 = UUID.randomUUID();

        Step s1 = Step.builder().stepId(UUID.randomUUID()).duration(6).build();
        Step s2 = Step.builder().stepId(UUID.randomUUID()).duration(12).build();

        TicketStep ts1 = TicketStep.builder()
                .id(stepId1)
                .ticket(ticket)
                .step(s1)
                .createdAt(LocalDateTime.now())
                .status(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED)
                .deadline(LocalDateTime.now().plusHours(6))
                .build();

        TicketStep ts2 = TicketStep.builder()
                .id(stepId2)
                .ticket(ticket)
                .step(s2)
                .createdAt(LocalDateTime.now().plusSeconds(1))
                .status(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED)
                .startedAt(LocalDateTime.now().plusHours(6))
                .deadline(LocalDateTime.now().plusHours(18))
                .build();

        LocalDateTime newDeadline1 = LocalDateTime.now().plusHours(24);
        LocalDateTime expectedDeadline2 = newDeadline1.plusHours(12);

        when(ticketStepRepository.findById(stepId1)).thenReturn(Optional.of(ts1));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId)).thenReturn(List.of(ts1, ts2));
        when(ticketStepRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(stepId1).deadline(newDeadline1).build()
        );

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest(newDeadline1);

        managerTicketService.updateTicketStepDeadline(stepId1, request);

        assertThat(ts1.getDeadline()).isEqualTo(newDeadline1);
        assertThat(ts2.getStartedAt()).isEqualTo(newDeadline1);
        assertThat(ts2.getDeadline()).isEqualTo(expectedDeadline2);
        assertThat(ts2.getUpdatedAt()).isNotNull();
        assertThat(ticket.getDeadline()).isEqualTo(expectedDeadline2);
    }

    @Test
    @DisplayName("rejectInitiatedTicket_cascadesCancelSteps_andSetsTimestamps")
    void rejectInitiatedTicket_cascadesCancelSteps_andSetsTimestamps() {
        mockCurrentUser(managerUser);

        ticket.setStatus(com.cityfix.backend.model.enums.TicketStatus.INITIATED);

        TicketStep activeStep = new TicketStep();
        activeStep.setId(UUID.randomUUID());
        activeStep.setStatus(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(List.of(activeStep));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(TicketResponse.builder().id(ticketId).build());

        managerTicketService.rejectInitiatedTicket(ticketId, "Không hợp lệ");

        assertThat(ticket.getStatus()).isEqualTo(com.cityfix.backend.model.enums.TicketStatus.REJECTED);
        assertThat(activeStep.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.CANCELLED);
        assertThat(activeStep.getCompletedAt()).isNotNull();
        verify(ticketStepRepository).saveAll(argThat(iterable -> {
            List<TicketStep> steps = (List<TicketStep>) iterable;
            return steps.size() == 1 && steps.get(0).getStatus() == com.cityfix.backend.model.enums.AssignmentStatus.CANCELLED;
        }));
    }

    @Test
    @DisplayName("reviewTicket_byNonManager_throwsForbidden")
    void reviewTicket_byNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = new com.cityfix.backend.model.dto.request.ReviewTicketRequest();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("reviewTicket_byManager_validAllInOnePayload_success")
    void reviewTicket_byManager_validAllInOnePayload_success() {
        mockCurrentUser(managerUser);

        ticket.setStatus(TicketStatus.INITIATED);
        ticket.setNeedsManualReview(true);
        ticket.setUser(managerUser);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .name("Sự cố sạt lở")
                .isActive(true)
                .sla(24)
                .build();

        UUID stepId = UUID.randomUUID();
        Step mockStep = Step.builder()
                .stepId(stepId)
                .stepName("Khảo sát hiện trường")
                .build();

        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng QLĐT").build();
        User staffInDept = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Nguyễn Văn A")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .department(dept)
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));
        when(stepRepository.findAllById(any())).thenReturn(List.of(mockStep));
        when(userRepository.findAllById(any())).thenReturn(List.of(staffInDept));
        when(ticketService.calculateTicketDeadline(any(Ticket.class))).thenReturn(LocalDateTime.now().plusHours(12));
        when(ticketStepRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketResponse mockResponse = TicketResponse.builder().id(ticketId).status(TicketStatus.IN_PROGRESS).build();
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(mockResponse);

        TicketHistory mockHistory = TicketHistory.builder()
                .actionType(com.cityfix.backend.model.enums.ActionType.MANUAL_APPROVED)
                .currentStatus(TicketStatus.IN_PROGRESS)
                .build();
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(mockHistory);

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .isLifeThreatening(true)
                .reviewNote("Duyệt khẩn cấp")
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(stepId)
                        .assigneeId(staffInDept.getUserId())
                        .deadline(LocalDateTime.now().plusHours(12))
                        .notes("Giao khảo sát")
                        .build()))
                .build();

        TicketResponse response = managerTicketService.reviewTicket(ticketId, request);

        assertThat(response).isNotNull();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(ticket.getNeedsManualReview()).isFalse();
        assertThat(ticket.getIsLifeThreatening()).isTrue();
        assertThat(ticket.getReviewNote()).isEqualTo("Duyệt khẩn cấp");
        assertThat(ticket.getSubCategories()).hasSize(1);
        assertThat(ticket.getSteps()).hasSize(1);
        assertThat(ticket.getSteps().get(0).getAssignee()).isEqualTo(staffInDept);
        assertThat(ticket.getSteps().get(0).getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);

        verify(ticketWorkflowEngine).cloneSubStepsForTicketSteps(argThat(steps -> steps != null && steps.size() == 1));
        verify(notificationService).createAndSendNotification(eq(ticket), any(), any(), any());
        verify(ticketHistoryRepository, atLeastOnce()).save(argThat(h ->
                h != null
                        && h.getActionType() == com.cityfix.backend.model.enums.ActionType.MANUAL_APPROVED
                        && h.getCurrentStatus() == TicketStatus.IN_PROGRESS
        ));
    }

    @Test
    @DisplayName("reviewTicket_ticketNotInitiated_throwsTICKET_NOT_INITIATED")
    void reviewTicket_ticketNotInitiated_throwsTICKET_NOT_INITIATED() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.ASSIGNED); // Not INITIATED

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = new com.cityfix.backend.model.dto.request.ReviewTicketRequest();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_NOT_INITIATED);
    }

    @Test
    @DisplayName("reviewTicket_emptySubCategories_throwsINVALID_REQUEST")
    void reviewTicket_emptySubCategories_throwsINVALID_REQUEST() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .subCategoryIds(Collections.emptyList())
                .build();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("reviewTicket_duplicateStepId_throwsINVALID_REQUEST")
    void reviewTicket_duplicateStepId_throwsINVALID_REQUEST() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .isActive(true)
                .build();

        UUID stepId = UUID.randomUUID();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(
                        com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                                .stepId(stepId).assigneeId(UUID.randomUUID()).build(),
                        com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                                .stepId(stepId).assigneeId(UUID.randomUUID()).build()
                ))
                .build();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("reviewTicket_pastDeadline_throwsINVALID_REQUEST")
    void reviewTicket_pastDeadline_throwsINVALID_REQUEST() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .isActive(true)
                .build();

        UUID stepId = UUID.randomUUID();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(
                        com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                                .stepId(stepId)
                                .assigneeId(UUID.randomUUID())
                                .deadline(LocalDateTime.now().minusDays(1)) // Past deadline
                                .build()
                ))
                .build();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("rejectInitiatedTicket_byNonManager_throwsForbidden")
    void rejectInitiatedTicket_byNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);

        assertThatThrownBy(() -> managerTicketService.rejectInitiatedTicket(ticketId, "Lý do"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getDepartmentTickets_asManager_withExplicitDepartment_success")
    void getDepartmentTickets_asManager_withExplicitDepartment_success() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Test Dept").build();
        managerUser.setDepartment(dept);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 10);
        Ticket t = new Ticket();
        t.setTicketId(UUID.randomUUID());
        Page<Ticket> ticketPage = new PageImpl<>(List.of(t));

        when(ticketRepository.findTicketsByDepartmentAndCriteria(eq(deptId), eq(Priority.HIGH), eq(TicketStatus.IN_PROGRESS), anyCollection(), eq(pageable)))
                .thenReturn(ticketPage);
        when(ticketMapper.toTicketResponse(t)).thenReturn(TicketResponse.builder().id(t.getTicketId()).build());
        when(departmentRepository.findById(deptId)).thenReturn(Optional.of(dept));

        Page<TicketResponse> result = managerTicketService.getDepartmentTickets(
                deptId, Priority.HIGH, TicketStatus.IN_PROGRESS, pageable);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getId()).isEqualTo(t.getTicketId());
    }

    @Test
    @DisplayName("getDepartmentTickets_asManager_withNoExplicitDepartment_usesManagerDepartment")
    void getDepartmentTickets_asManager_withNoExplicitDepartment_usesManagerDepartment() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Test Dept").build();
        managerUser.setDepartment(dept);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 10);
        Page<Ticket> emptyPage = new PageImpl<>(Collections.emptyList());

        when(ticketRepository.findTicketsByDepartmentAndCriteria(eq(deptId), isNull(), isNull(), anyCollection(), eq(pageable)))
                .thenReturn(emptyPage);

        Page<TicketResponse> result = managerTicketService.getDepartmentTickets(
                null, null, null, pageable);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).isEmpty();
        verify(ticketRepository).findTicketsByDepartmentAndCriteria(eq(deptId), isNull(), isNull(), anyCollection(), eq(pageable));
    }

    @Test
    @DisplayName("getDepartmentTickets_asManager_noDepartmentAndNoExplicitParam_throwsUserNotInDepartment")
    void getDepartmentTickets_asManager_noDepartmentAndNoExplicitParam_throwsUserNotInDepartment() {
        managerUser.setDepartment(null);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 10);

        assertThatThrownBy(() -> managerTicketService.getDepartmentTickets(null, null, null, pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);
    }

    @Test
    @DisplayName("getDepartmentTickets_asNonManager_throwsForbidden")
    void getDepartmentTickets_asNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);

        Pageable pageable = PageRequest.of(0, 10);

        assertThatThrownBy(() -> managerTicketService.getDepartmentTickets(UUID.randomUUID(), null, null, pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getDepartmentTickets_asManager_passingOtherDepartment_throwsForbidden")
    void getDepartmentTickets_asManager_passingOtherDepartment_throwsForbidden() {
        UUID myDeptId = UUID.randomUUID();
        UUID otherDeptId = UUID.randomUUID();

        Department myDept = new Department();
        myDept.setDepartmentId(myDeptId);
        managerUser.setDepartment(myDept);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 10);

        assertThatThrownBy(() -> managerTicketService.getDepartmentTickets(otherDeptId, null, null, pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getDepartmentTickets_asManager_passingOwnDepartment_success")
    void getDepartmentTickets_asManager_passingOwnDepartment_success() {
        UUID myDeptId = UUID.randomUUID();
        Department myDept = new Department();
        myDept.setDepartmentId(myDeptId);
        myDept.setName("Phòng QLĐT");
        managerUser.setDepartment(myDept);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 10);
        Page<Ticket> emptyPage = new PageImpl<>(Collections.emptyList(), pageable, 0);

        when(ticketRepository.findTicketsByDepartmentAndCriteria(eq(myDeptId), isNull(), isNull(), anyCollection(), eq(pageable)))
                .thenReturn(emptyPage);
        when(departmentRepository.findById(myDeptId)).thenReturn(Optional.of(myDept));

        Page<TicketResponse> result = managerTicketService.getDepartmentTickets(
                myDeptId, null, null, pageable);

        assertThat(result).isNotNull();
        verify(ticketRepository).findTicketsByDepartmentAndCriteria(eq(myDeptId), isNull(), isNull(), anyCollection(), eq(pageable));
    }

    @Test
    @DisplayName("getDepartmentTickets_asAdmin_passingAnyDepartment_success")
    void getDepartmentTickets_asAdmin_passingAnyDepartment_success() {
        User adminUser = new User();
        adminUser.setUserId(UUID.randomUUID());
        adminUser.setEmail("admin@cityfix.com");
        adminUser.setRole(new Role(UUID.randomUUID(), "ADMIN"));
        mockCurrentUser(adminUser);

        UUID anyDeptId = UUID.randomUUID();
        Department anyDept = new Department();
        anyDept.setDepartmentId(anyDeptId);
        anyDept.setName("Sở GTVT");

        Pageable pageable = PageRequest.of(0, 10);
        Page<Ticket> emptyPage = new PageImpl<>(Collections.emptyList(), pageable, 0);

        when(ticketRepository.findTicketsByDepartmentAndCriteria(eq(anyDeptId), isNull(), isNull(), anyCollection(), eq(pageable)))
                .thenReturn(emptyPage);
        when(departmentRepository.findById(anyDeptId)).thenReturn(Optional.of(anyDept));

        Page<TicketResponse> result = managerTicketService.getDepartmentTickets(
                anyDeptId, null, null, pageable);

        assertThat(result).isNotNull();
        verify(ticketRepository).findTicketsByDepartmentAndCriteria(eq(anyDeptId), isNull(), isNull(), anyCollection(), eq(pageable));
    }

    @Test
    @DisplayName("getManagerDepartments_asManager_returnsDepartmentsWithStaff")
    void getManagerDepartments_asManager_returnsDepartmentsWithStaff() {
        mockCurrentUser(managerUser);

        Department dept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng Quản lý Đô thị")
                .contactEmail("dept@cityfix.vn")
                .phoneNumber("0281234567")
                .build();

        User staff = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Trần Cán Bộ")
                .phoneNumber("0912345678")
                .email("staff@cityfix.vn")
                .department(dept)
                .build();

        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(List.of(dept));
        when(userDepartmentRepository.findActiveStaffByDepartmentId(dept.getDepartmentId()))
                .thenReturn(List.of(staff));

        List<ManagerDepartmentResponse> result = managerTicketService.getManagerDepartments();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDepartmentId()).isEqualTo(dept.getDepartmentId());
        assertThat(result.get(0).getDepartmentName()).isEqualTo("Phòng Quản lý Đô thị");
        assertThat(result.get(0).getStaffs()).hasSize(1);
        assertThat(result.get(0).getStaffs().get(0).getUserId()).isEqualTo(staff.getUserId());
        assertThat(result.get(0).getStaffs().get(0).getFullName()).isEqualTo("Trần Cán Bộ");
        assertThat(result.get(0).getStaffs().get(0).getUsername()).isEqualTo("staff@cityfix.vn");
        assertThat(result.get(0).getStaffs().get(0).getEmail()).isEqualTo("staff@cityfix.vn");
    }

    @Test
    @DisplayName("getManagerDepartments_asStaff_throwsForbidden")
    void getManagerDepartments_asStaff_throwsForbidden() {
        mockCurrentUser(staffUser);

        assertThatThrownBy(() -> managerTicketService.getManagerDepartments())
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("reviewTicket_nullDeadline_setsDefaultDeadlineFromStepDuration")
    void reviewTicket_nullDeadline_setsDefaultDeadlineFromStepDuration() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .isActive(true)
                .build();

        UUID stepId = UUID.randomUUID();
        Step mockStep = Step.builder()
                .stepId(stepId)
                .stepName("Khảo sát")
                .duration(6)
                .build();

        Department dept = Department.builder().departmentId(UUID.randomUUID()).build();
        User staffInDept = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Lê Nhân Viên")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .department(dept)
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));
        when(stepRepository.findAllById(any())).thenReturn(List.of(mockStep));
        when(userRepository.findAllById(any())).thenReturn(List.of(staffInDept));
        when(ticketStepRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketResponse mockResponse = TicketResponse.builder().id(ticketId).status(TicketStatus.IN_PROGRESS).build();
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(mockResponse);

        TicketHistory mockHistory = TicketHistory.builder()
                .actionType(com.cityfix.backend.model.enums.ActionType.MANUAL_APPROVED)
                .currentStatus(TicketStatus.IN_PROGRESS)
                .build();
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(mockHistory);

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(stepId)
                        .assigneeId(staffInDept.getUserId())
                        .deadline(null) // Không truyền deadline
                        .build()))
                .build();

        LocalDateTime before = LocalDateTime.now();
        TicketResponse response = managerTicketService.reviewTicket(ticketId, request);

        assertThat(response).isNotNull();
        assertThat(ticket.getSteps()).hasSize(1);
        assertThat(ticket.getSteps().get(0).getStartedAt()).isNotNull();
        assertThat(ticket.getSteps().get(0).getDeadline()).isNotNull();
        assertThat(ticket.getSteps().get(0).getDeadline()).isAfterOrEqualTo(before.plusHours(6).minusSeconds(5));
        assertThat(ticket.getDeadline()).isEqualTo(ticket.getSteps().get(0).getDeadline());
    }

    @Test
    @DisplayName("reviewTicket_multipleSteps_dagDependenciesAndAnchorActivation")
    void reviewTicket_multipleSteps_dagDependenciesAndAnchorActivation() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .isActive(true)
                .build();

        UUID stepId1 = UUID.randomUUID();
        Step mockStep1 = Step.builder()
                .stepId(stepId1)
                .stepName("Khảo sát")
                .duration(6)
                .build();

        UUID stepId2 = UUID.randomUUID();
        Step mockStep2 = Step.builder()
                .stepId(stepId2)
                .stepName("Thi công")
                .duration(12)
                .build();

        Department dept = Department.builder().departmentId(UUID.randomUUID()).build();
        User staffInDept = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Lê Nhân Viên")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .department(dept)
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));
        when(stepRepository.findAllById(any())).thenReturn(List.of(mockStep1, mockStep2));
        when(userRepository.findAllById(any())).thenReturn(List.of(staffInDept));
        when(ticketStepRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketResponse mockResponse = TicketResponse.builder().id(ticketId).status(TicketStatus.IN_PROGRESS).build();
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(mockResponse);

        TicketHistory mockHistory = TicketHistory.builder()
                .actionType(com.cityfix.backend.model.enums.ActionType.MANUAL_APPROVED)
                .currentStatus(TicketStatus.IN_PROGRESS)
                .build();
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(mockHistory);

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(
                        com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                                .stepId(stepId1)
                                .assigneeId(staffInDept.getUserId())
                                .dependsOnStepIds(Collections.emptyList())
                                .deadline(null)
                                .build(),
                        com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                                .stepId(stepId2)
                                .assigneeId(staffInDept.getUserId())
                                .dependsOnStepIds(List.of(stepId1))
                                .deadline(null)
                                .build()
                ))
                .build();

        managerTicketService.reviewTicket(ticketId, request);

        assertThat(ticket.getSteps()).hasSize(2);
        TicketStep ts1 = ticket.getSteps().get(0);
        TicketStep ts2 = ticket.getSteps().get(1);
        assertThat(ts1.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(ts1.getDeadline()).isEqualTo(ts1.getStartedAt().plusHours(6));
        assertThat(ts2.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED);
        assertThat(ts2.getDependsOn()).contains(ts1);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("getManagerAssignedDepartmentTickets_asManager_returnsFullTicketAndAllSteps")
    void getManagerAssignedDepartmentTickets_asManager_returnsFullTicketAndAllSteps() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phòng Quản lý Đô thị").build();
        mockCurrentUser(managerUser);

        LocalDateTime now = LocalDateTime.now();
        TicketStep step2 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdAt(now.plusSeconds(1)).build();
        TicketStep step1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdAt(now).build();
        ticket.setSteps(List.of(step2, step1));

        com.cityfix.backend.model.dto.response.TicketStepResponse stepRes1 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(step1.getId()).build();
        com.cityfix.backend.model.dto.response.TicketStepResponse stepRes2 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(step2.getId()).build();

        Pageable pageable = PageRequest.of(0, 20);
        Page<Ticket> ticketPage = new PageImpl<>(List.of(ticket), pageable, 1);

        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId())).thenReturn(List.of(dept));
        when(ticketRepository.findTicketsByAssigneeDepartmentIds(any(), anyCollection(), eq(pageable))).thenReturn(ticketPage);
        when(ticketMapper.toTicketResponse(ticket)).thenReturn(TicketResponse.builder().id(ticketId).description("Sự cố ngập nước").build());
        when(ticketStepMapper.toTicketStepResponseList(List.of(step1, step2))).thenReturn(List.of(stepRes1, stepRes2));

        Page<TicketResponse> result = managerTicketService.getManagerAssignedDepartmentTickets(null, pageable);

        assertThat(result.getContent()).hasSize(1);
        TicketResponse res = result.getContent().get(0);
        assertThat(res.getId()).isEqualTo(ticketId);
        assertThat(res.getSteps()).hasSize(2);
        assertThat(res.getSteps().get(0).getId()).isEqualTo(step1.getId());
        assertThat(res.getSteps().get(1).getId()).isEqualTo(step2.getId());
    }

    @Test
    @DisplayName("getManagerAssignedDepartmentTickets_asStaff_throwsForbidden")
    void getManagerAssignedDepartmentTickets_asStaff_throwsForbidden() {
        mockCurrentUser(staffUser);

        assertThatThrownBy(() -> managerTicketService.getManagerAssignedDepartmentTickets(null, PageRequest.of(0, 20)))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getManagerAssignedDepartmentTickets_unmanagedDepartmentId_throwsForbidden")
    void getManagerAssignedDepartmentTickets_unmanagedDepartmentId_throwsForbidden() {
        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng A").build();
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId())).thenReturn(List.of(dept));

        assertThatThrownBy(() -> managerTicketService.getManagerAssignedDepartmentTickets(UUID.randomUUID(), PageRequest.of(0, 20)))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getResolvedTickets_asManager_returnsResolvedTicketsWithSteps")
    void getResolvedTickets_asManager_returnsResolvedTicketsWithSteps() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phòng QLĐT").build();
        managerUser.setDepartment(dept);
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.RESOLVED);

        TicketStep step1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();
        ticket.setSteps(List.of(step1));

        com.cityfix.backend.model.dto.response.TicketStepResponse stepRes1 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(step1.getId())
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                        .build();

        Pageable pageable = PageRequest.of(0, 20);
        Page<Ticket> ticketPage = new PageImpl<>(List.of(ticket), pageable, 1);

        when(ticketRepository.findResolvedTicketsWithAllStepsResolvedByDepartmentIds(eq(Set.of(deptId)), anyCollection(), eq(pageable)))
                .thenReturn(ticketPage);
        when(ticketMapper.toTicketResponse(ticket)).thenReturn(
                TicketResponse.builder().id(ticketId).status(TicketStatus.RESOLVED).build()
        );
        when(ticketStepMapper.toTicketStepResponseList(List.of(step1))).thenReturn(List.of(stepRes1));

        Page<TicketResponse> result = managerTicketService.getResolvedTickets(pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getId()).isEqualTo(ticketId);
        assertThat(result.getContent().get(0).getStatus()).isEqualTo(TicketStatus.RESOLVED);
        assertThat(result.getContent().get(0).getSteps()).hasSize(1);
        assertThat(result.getContent().get(0).getSteps().get(0).getStatus())
                .isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED);
        verify(ticketRepository, never()).findResolvedTicketsWithAllStepsResolved(any());
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_toCompleted_triggersWorkflowEngine")
    void updateResolvedTicketStepStatus_toCompleted_triggersWorkflowEngine() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.RESOLVED);

        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED)
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId, com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED);

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED);
        assertThat(step.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED);
        assertThat(step.getCompletedAt()).isNotNull();
        verify(ticketWorkflowEngine).handleStepCompletion(stepId);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_toCompletedWithNote_savesNoteAndHistory")
    void updateResolvedTicketStepStatus_toCompletedWithNote_savesNoteAndHistory() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.RESOLVED);

        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED)
                        .notes("Đã nghiệm thu đạt yêu cầu")
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId,
                        com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED,
                        "  Đã nghiệm thu đạt yêu cầu  "
                );

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED);
        assertThat(step.getNotes()).isEqualTo("Đã nghiệm thu đạt yêu cầu");
        verify(ticketWorkflowEngine).handleStepCompletion(stepId);
        verify(ticketHistoryMapper).toTicketHistory(
                eq(ticket), eq(managerUser), eq(com.cityfix.backend.model.enums.ActionType.CLOSED),
                eq(TicketStatus.RESOLVED), any(), contains("Đã nghiệm thu đạt yêu cầu")
        );
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_toInProgress_revertsStepAndTicketToInProgress")
    void updateResolvedTicketStepStatus_toInProgress_revertsStepAndTicketToInProgress() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.RESOLVED);

        UUID stepId = UUID.randomUUID();
        LocalDateTime oldStartedAt = LocalDateTime.now().minusHours(5);
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .startedAt(oldStartedAt)
                .completedAt(LocalDateTime.now())
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS)
                        .notes("Bằng chứng chưa rõ nét, yêu cầu làm lại")
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId,
                        com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS,
                        "Bằng chứng chưa rõ nét, yêu cầu làm lại"
                );

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStartedAt()).isAfter(oldStartedAt);
        assertThat(step.getCompletedAt()).isNull();
        assertThat(step.getNotes()).isEqualTo("Bằng chứng chưa rõ nét, yêu cầu làm lại");
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        verify(ticketRepository).save(ticket);
        verify(ticketHistoryMapper).toTicketHistory(
                eq(ticket), eq(managerUser), eq(com.cityfix.backend.model.enums.ActionType.WORK_STARTED),
                eq(TicketStatus.RESOLVED), eq(TicketStatus.IN_PROGRESS), contains("Bằng chứng chưa rõ nét, yêu cầu làm lại")
        );
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
        verify(ticketWorkflowEngine).handleStepReopen(stepId, managerUser, "Bằng chứng chưa rõ nét, yêu cầu làm lại");
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_resolvedToInProgressWithoutNote_throwsValidationError")
    void updateResolvedTicketStepStatus_resolvedToInProgressWithoutNote_throwsValidationError() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS, "   "))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_completedToResolvedWithNote_revertsTicketWithoutWorkflowEngine")
    void updateResolvedTicketStepStatus_completedToResolvedWithNote_revertsTicketWithoutWorkflowEngine() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.COMPLETED);

        UUID stepId = UUID.randomUUID();
        LocalDateTime completedTime = LocalDateTime.now().minusHours(1);
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED)
                .completedAt(completedTime)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                        .notes("Mở lại để kiểm tra lại hồ sơ")
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId,
                        com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED,
                        "Mở lại để kiểm tra lại hồ sơ"
                );

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED);
        assertThat(step.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED);
        assertThat(step.getNotes()).isEqualTo("Mở lại để kiểm tra lại hồ sơ");
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
        verify(ticketWorkflowEngine, never()).handleStepReopen(any(), any(), any());
        verify(ticketRepository).save(ticket);
        verify(notificationService).notifySosTicketStatusChanged(ticket, TicketStatus.COMPLETED, TicketStatus.RESOLVED);
        verify(ticketHistoryMapper).toTicketHistory(
                eq(ticket), eq(managerUser), eq(com.cityfix.backend.model.enums.ActionType.WORK_STARTED),
                eq(TicketStatus.COMPLETED), eq(TicketStatus.RESOLVED), contains("Mở lại để kiểm tra lại hồ sơ")
        );
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_completedToResolvedWithoutNote_throwsValidationError")
    void updateResolvedTicketStepStatus_completedToResolvedWithoutNote_throwsValidationError() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_completedToInProgressWithNote_revertsStepAndTicket")
    void updateResolvedTicketStepStatus_completedToInProgressWithNote_revertsStepAndTicket() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.COMPLETED);

        UUID stepId = UUID.randomUUID();
        LocalDateTime oldStartedAt = LocalDateTime.now().minusHours(6);
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED)
                .startedAt(oldStartedAt)
                .completedAt(LocalDateTime.now())
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS)
                        .notes("Sự cố tái phát, cần xử lý lại")
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId,
                        com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS,
                        "Sự cố tái phát, cần xử lý lại"
                );

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStartedAt()).isAfter(oldStartedAt);
        assertThat(step.getCompletedAt()).isNull();
        assertThat(step.getNotes()).isEqualTo("Sự cố tái phát, cần xử lý lại");
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        verify(ticketRepository).save(ticket);
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
        verify(ticketWorkflowEngine).handleStepReopen(stepId, managerUser, "Sự cố tái phát, cần xử lý lại");
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_completedToInProgressWithoutNote_throwsValidationError")
    void updateResolvedTicketStepStatus_completedToInProgressWithoutNote_throwsValidationError() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_assignedToInProgressWithoutNote_succeedsAndNotifies")
    void updateResolvedTicketStepStatus_assignedToInProgressWithoutNote_succeedsAndNotifies() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.ASSIGNED);

        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED)
                .notes("Ghi chú ban đầu")
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS)
                        .notes("Ghi chú ban đầu")
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId, com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS, null);

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStartedAt()).isNotNull();
        assertThat(step.getNotes()).isEqualTo("Ghi chú ban đầu");
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        verify(notificationService).notifyStepStarted(eq(step), any());
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
        verify(ticketWorkflowEngine, never()).handleStepReopen(any(), any(), any());
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet")
    void updateResolvedTicketStepStatus_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        TicketStep prereqStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS)
                .build();

        UUID stepId = UUID.randomUUID();
        TicketStep dependentStep = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(Set.of(prereqStep)))
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(dependentStep));

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS, "Ép chạy sớm"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_inProgressToResolvedWithoutNote_triggersWorkflowEngine")
    void updateResolvedTicketStepStatus_inProgressToResolvedWithoutNote_triggersWorkflowEngine() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(step)).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(stepId)
                        .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                        .build()
        );

        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateResolvedTicketStepStatus(
                        stepId, com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED, null);

        assertThat(response.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED);
        assertThat(step.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED);
        assertThat(step.getCompletedAt()).isNotNull();
        verify(ticketWorkflowEngine).handleStepCompletion(stepId);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_invalidTargetsOrCancelledOrSameStatus_throwsInvalidStatusTransition")
    void updateResolvedTicketStepStatus_invalidTargetsOrCancelledOrSameStatus_throwsInvalidStatusTransition() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();

        // Target CANCELLED is rejected
        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.CANCELLED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        // Target ASSIGNED is rejected
        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        // Step currently CANCELLED is rejected
        TicketStep cancelledStep = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.CANCELLED)
                .build();
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(cancelledStep));

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS, "note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        // Same status transition is rejected
        TicketStep resolvedStep = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(resolvedStep));

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED, "note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_noteExceeds1000Chars_throwsValidationError")
    void updateResolvedTicketStepStatus_noteExceeds1000Chars_throwsValidationError() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        String longNote = "a".repeat(1001);

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS, longNote))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("reviewTicket_twoPhaseDag_activatesAnchorStepsAndSetsTicketInProgress")
    void reviewTicket_twoPhaseDag_activatesAnchorStepsAndSetsTicketInProgress() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        SubCategory sc = SubCategory.builder()
                .subCategoryId(UUID.randomUUID())
                .name("Ổ gà đường phố")
                .isActive(true)
                .build();
        when(subCategoryRepository.findAllById(any())).thenReturn(List.of(sc));

        Step s1 = Step.builder().stepId(UUID.randomUUID()).stepName("Khảo sát").duration(2).build();
        Step s2 = Step.builder().stepId(UUID.randomUUID()).stepName("Trám vá").duration(4).build();
        when(stepRepository.findAllById(any())).thenReturn(List.of(s1, s2));

        staffUser.setStatus(com.cityfix.backend.model.enums.UserStatus.ACTIVE);
        staffUser.setDepartment(new Department());
        when(userRepository.findAllById(any())).thenReturn(List.of(staffUser));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.saveAll(anyList())).thenAnswer(inv -> {
            List<TicketStep> steps = inv.getArgument(0);
            for (TicketStep st : steps) {
                if (st.getId() == null) st.setId(UUID.randomUUID());
            }
            return steps;
        });
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(
                TicketResponse.builder().id(ticketId).status(TicketStatus.IN_PROGRESS).build()
        );

        ReviewTicketRequest request = new ReviewTicketRequest();
        request.setSubCategoryIds(List.of(sc.getSubCategoryId()));
        request.setSteps(List.of(
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s1.getStepId())
                        .assigneeId(staffUser.getUserId())
                        .dependsOnStepIds(Collections.emptyList())
                        .build(),
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s2.getStepId())
                        .assigneeId(staffUser.getUserId())
                        .dependsOnStepIds(List.of(s1.getStepId()))
                        .build()
        ));

        TicketResponse response = managerTicketService.reviewTicket(ticketId, request);

        assertThat(response).isNotNull();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);

        // Kiểm tra bước 1 (Anchor) được kích hoạt IN_PROGRESS và tự động gán stepNumber = 1
        TicketStep anchorStep = ticket.getSteps().stream()
                .filter(ts -> ts.getStep().getStepId().equals(s1.getStepId()))
                .findFirst().orElseThrow();
        assertThat(anchorStep.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS);
        assertThat(anchorStep.getStepNumber()).isEqualTo(1);
        assertThat(anchorStep.getStartedAt()).isNotNull();
        assertThat(anchorStep.getDeadline()).isNotNull();
        verify(notificationService).notifyStepStarted(eq(anchorStep), eq(managerUser));

        // Kiểm tra bước 2 ở trạng thái ASSIGNED, tự động gán stepNumber = 2 và phụ thuộc vào bước 1
        TicketStep dependentStep = ticket.getSteps().stream()
                .filter(ts -> ts.getStep().getStepId().equals(s2.getStepId()))
                .findFirst().orElseThrow();
        assertThat(dependentStep.getStatus()).isEqualTo(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED);
        assertThat(dependentStep.getStepNumber()).isEqualTo(2);
        assertThat(dependentStep.getDependsOn()).contains(anchorStep);
    }

    @Test
    @DisplayName("reviewTicket_whenDagHasCycle_throwsStepCycleDetected")
    void reviewTicket_whenDagHasCycle_throwsStepCycleDetected() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        SubCategory sc = SubCategory.builder().subCategoryId(UUID.randomUUID()).isActive(true).build();
        when(subCategoryRepository.findAllById(any())).thenReturn(List.of(sc));

        Step s0 = Step.builder().stepId(UUID.randomUUID()).build();
        Step s1 = Step.builder().stepId(UUID.randomUUID()).build();
        Step s2 = Step.builder().stepId(UUID.randomUUID()).build();
        when(stepRepository.findAllById(any())).thenReturn(List.of(s0, s1, s2));

        staffUser.setStatus(com.cityfix.backend.model.enums.UserStatus.ACTIVE);
        staffUser.setDepartment(new Department());
        when(userRepository.findAllById(any())).thenReturn(List.of(staffUser));
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        ReviewTicketRequest request = new ReviewTicketRequest();
        request.setSubCategoryIds(List.of(sc.getSubCategoryId()));
        // s0 is anchor, s1 depends on s2, s2 depends on s1 (cycle)
        request.setSteps(List.of(
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s0.getStepId()).assigneeId(staffUser.getUserId()).dependsOnStepIds(Collections.emptyList()).build(),
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s1.getStepId()).assigneeId(staffUser.getUserId()).dependsOnStepIds(List.of(s2.getStepId())).build(),
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s2.getStepId()).assigneeId(staffUser.getUserId()).dependsOnStepIds(List.of(s1.getStepId())).build()
        ));

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_CYCLE_DETECTED);
    }

    @Test
    @DisplayName("reviewTicket_whenNoAnchorStep_throwsAnchorStepRequired")
    void reviewTicket_whenNoAnchorStep_throwsAnchorStepRequired() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        SubCategory sc = SubCategory.builder().subCategoryId(UUID.randomUUID()).isActive(true).build();
        when(subCategoryRepository.findAllById(any())).thenReturn(List.of(sc));

        Step s1 = Step.builder().stepId(UUID.randomUUID()).build();
        Step s2 = Step.builder().stepId(UUID.randomUUID()).build();
        when(stepRepository.findAllById(any())).thenReturn(List.of(s1, s2));

        staffUser.setStatus(com.cityfix.backend.model.enums.UserStatus.ACTIVE);
        staffUser.setDepartment(new Department());
        when(userRepository.findAllById(any())).thenReturn(List.of(staffUser));
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        ReviewTicketRequest request = new ReviewTicketRequest();
        request.setSubCategoryIds(List.of(sc.getSubCategoryId()));
        // both have dependencies -> no anchor
        request.setSteps(List.of(
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s1.getStepId()).assigneeId(staffUser.getUserId()).dependsOnStepIds(List.of(s2.getStepId())).build(),
                ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(s2.getStepId()).assigneeId(staffUser.getUserId()).dependsOnStepIds(List.of(s1.getStepId())).build()
        ));

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ANCHOR_STEP_REQUIRED);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_success")
    void updateTicketStepDependencies_success() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.IN_PROGRESS).dependsOn(new HashSet<>()).build();
        TicketStep ts2 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>(Set.of(ts1))).build();
        TicketStep ts3 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerUser).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>(Set.of(ts2))).build();

        when(ticketStepRepository.findById(ts3.getId())).thenReturn(Optional.of(ts3));
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(List.of(ts1, ts2, ts3));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(ts3.getId()).dependsOnStepIds(List.of(ts1.getId())).build()
        );

        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of(ts1.getId()));
        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateTicketStepDependencies(ts3.getId(), request);

        assertThat(response).isNotNull();
        assertThat(ts3.getDependsOn()).containsExactly(ts1);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_selfDependency_throwsInvalidStepDependency")
    void updateTicketStepDependencies_selfDependency_throwsInvalidStepDependency() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerUser).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();

        when(ticketStepRepository.findById(ts1.getId())).thenReturn(Optional.of(ts1));

        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of(ts1.getId()));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDependencies(ts1.getId(), request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STEP_DEPENDENCY);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_cycleDetected_throwsStepCycleDetected")
    void updateTicketStepDependencies_cycleDetected_throwsStepCycleDetected() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerUser).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();
        TicketStep ts2 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>(Set.of(ts1))).build();

        when(ticketStepRepository.findById(ts1.getId())).thenReturn(Optional.of(ts1));
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(List.of(ts1, ts2));

        // Making ts1 depend on ts2 creates a cycle ts1 -> ts2 -> ts1 and leaves no anchor step!
        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of(ts2.getId()));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDependencies(ts1.getId(), request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isIn(ErrorCode.STEP_CYCLE_DETECTED, ErrorCode.ANCHOR_STEP_REQUIRED);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_crossTicket_throwsInvalidStepDependency")
    void updateTicketStepDependencies_crossTicket_throwsInvalidStepDependency() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerUser).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();
        UUID outsideStepId = UUID.randomUUID();

        when(ticketStepRepository.findById(ts1.getId())).thenReturn(Optional.of(ts1));
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(List.of(ts1));

        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of(outsideStepId));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDependencies(ts1.getId(), request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STEP_DEPENDENCY);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_adminFlowStep_updatesSuccessfully")
    void updateTicketStepDependencies_adminFlowStep_updatesSuccessfully() {
        mockCurrentUser(managerUser);
        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(null).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();
        TicketStep adminStep = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(null).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();
        when(ticketStepRepository.findById(adminStep.getId())).thenReturn(Optional.of(adminStep));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(ts1, adminStep));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class)))
                .thenReturn(TicketStepResponse.builder().id(adminStep.getId()).dependsOnStepIds(List.of(ts1.getId())).build());

        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of(ts1.getId()));

        TicketStepResponse response = managerTicketService.updateTicketStepDependencies(adminStep.getId(), request);

        assertThat(response.getDependsOnStepIds()).containsExactly(ts1.getId());
        verify(managerDepartmentAccessValidator).validateTicketAccess(managerUser, ticket);
        verify(ticketStepRepository).save(adminStep);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_whenSubmissionApproved_throwsStatusLocked")
    void updateTicketStepDependencies_whenSubmissionApproved_throwsStatusLocked() {
        mockCurrentUser(managerUser);
        TicketStep approvedStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .createdByManager(managerUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .build();
        when(ticketStepRepository.findById(approvedStep.getId())).thenReturn(Optional.of(approvedStep));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusAndIsDeletedFalse(
                approvedStep.getId(), com.cityfix.backend.model.enums.StepAcceptanceStatus.APPROVED))
                .thenReturn(true);

        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of());

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDependencies(approvedStep.getId(), request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_STEP_STATUS_LOCKED);
    }

    @Test
    @DisplayName("getInitiatedTickets_asManager_filtersByManagerDepartmentAndDoesNotLeakOtherWards")
    void getInitiatedTickets_asManager_filtersByManagerDepartmentAndDoesNotLeakOtherWards() {
        UUID deptAId = UUID.randomUUID();
        UUID deptBId = UUID.randomUUID();
        Department deptA = Department.builder().departmentId(deptAId).name("Phường Bến Nghé").build();
        Department deptB = Department.builder().departmentId(deptBId).name("Phường Bến Thành").build();

        managerUser.setDepartment(deptA);
        mockCurrentUser(managerUser);

        UUID catId = UUID.randomUUID();
        Category cat = Category.builder().categoryId(catId).name("Giao thông").build();
        SubCategory subCat = SubCategory.builder().subCategoryId(UUID.randomUUID()).category(cat).build();

        Ticket ticketWardA = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .status(TicketStatus.INITIATED)
                .address("12 Lê Lợi, P. Bến Nghé, TP. Hồ Chí Minh")
                .build();
        ticketWardA.setSubCategories(List.of(TicketSubCategory.builder().ticket(ticketWardA).subCategory(subCat).build()));

        Ticket ticketWardB = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .status(TicketStatus.INITIATED)
                .address("50 Lê Lai, Phường Bến Thành, TP. Hồ Chí Minh")
                .build();
        ticketWardB.setSubCategories(List.of(TicketSubCategory.builder().ticket(ticketWardB).subCategory(subCat).build()));

        Ticket ticketUnmatchedWard = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .status(TicketStatus.INITIATED)
                .address("99 Nguyễn Văn Linh, Phường Tân Phong, TP. Hồ Chí Minh")
                .build();
        ticketUnmatchedWard.setSubCategories(List.of(TicketSubCategory.builder().ticket(ticketUnmatchedWard).subCategory(subCat).build()));

        RoutingRule ruleA = RoutingRule.builder()
                .category(cat)
                .department(deptA)
                .province("Thành phố Hồ Chí Minh")
                .ward("Phường Bến Nghé")
                .build();
        RoutingRule ruleB = RoutingRule.builder()
                .category(cat)
                .department(deptB)
                .province("Thành phố Hồ Chí Minh")
                .ward("Phường Bến Thành")
                .build();

        Pageable pageable = PageRequest.of(0, 20);
        when(ticketRepository.findInitiatedTicketsByDepartmentIds(eq(Set.of(deptAId)), anyCollection(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(ticketWardA), pageable, 25));
        when(routingRuleRepository.findByCategoryCategoryIdInAndIsDeletedFalse(any()))
                .thenReturn(List.of(ruleA, ruleB));

        when(ticketMapper.toTicketResponse(ticketWardA))
                .thenReturn(TicketResponse.builder().id(ticketWardA.getTicketId()).status(TicketStatus.INITIATED).build());

        Page<TicketResponse> result = managerTicketService.getInitiatedTickets(pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getTotalElements()).isEqualTo(25);
        assertThat(result.getContent().get(0).getId()).isEqualTo(ticketWardA.getTicketId());
        assertThat(result.getContent().get(0).getDepartmentId()).isEqualTo(deptAId);
        verify(ticketRepository).findInitiatedTicketsByDepartmentIds(eq(Set.of(deptAId)), anyCollection(), eq(pageable));
        verify(ticketRepository, never()).findByStatus(eq(TicketStatus.INITIATED), any());
    }

    @Test
    @DisplayName("getResolvedTickets_asManagerWithoutDepartment_throwsUserNotInDepartment")
    void getResolvedTickets_asManagerWithoutDepartment_throwsUserNotInDepartment() {
        managerUser.setDepartment(null);
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(Collections.emptyList());

        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getResolvedTickets(pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);

        verify(ticketRepository, never()).findResolvedTicketsWithAllStepsResolved(any());
        verify(ticketRepository, never()).findResolvedTicketsWithAllStepsResolvedByDepartmentIds(any(), any(), any());
    }

    @Test
    @DisplayName("getResolvedTickets_asManagerWithDepartment_queriesByManagerDepartmentIds")
    void getResolvedTickets_asManagerWithDepartment_queriesByManagerDepartmentIds() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phòng QLĐT").build();
        managerUser.setDepartment(dept);
        mockCurrentUser(managerUser);

        ticket.setStatus(TicketStatus.RESOLVED);
        TicketStep step1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();
        ticket.setSteps(List.of(step1));

        Pageable pageable = PageRequest.of(0, 20);
        Page<Ticket> ticketPage = new PageImpl<>(List.of(ticket), pageable, 1);

        when(ticketRepository.findResolvedTicketsWithAllStepsResolvedByDepartmentIds(any(), anyCollection(), eq(pageable)))
                .thenReturn(ticketPage);
        when(ticketMapper.toTicketResponse(ticket)).thenReturn(
                TicketResponse.builder().id(ticketId).status(TicketStatus.RESOLVED).build()
        );
        when(ticketStepMapper.toTicketStepResponseList(List.of(step1))).thenReturn(Collections.emptyList());

        Page<TicketResponse> result = managerTicketService.getResolvedTickets(pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(ticketRepository).findResolvedTicketsWithAllStepsResolvedByDepartmentIds(eq(Set.of(deptId)), anyCollection(), eq(pageable));
    }

    @Test
    @DisplayName("getResolvedTickets_whenNoResolvedTickets_returnsEmptyPage")
    void getResolvedTickets_whenNoResolvedTickets_returnsEmptyPage() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phòng QLĐT").build();
        managerUser.setDepartment(dept);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 20);
        when(ticketRepository.findResolvedTicketsWithAllStepsResolvedByDepartmentIds(eq(Set.of(deptId)), anyCollection(), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        Page<TicketResponse> result = managerTicketService.getResolvedTickets(pageable);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).isEmpty();
        assertThat(result.getTotalElements()).isZero();
        verify(ticketRepository).findResolvedTicketsWithAllStepsResolvedByDepartmentIds(eq(Set.of(deptId)), anyCollection(), eq(pageable));
    }

    @Test
    @DisplayName("getResolvedTickets_asNonManager_throwsForbidden")
    void getResolvedTickets_asNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);
        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getResolvedTickets(pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketRepository, never()).findResolvedTicketsWithAllStepsResolvedByDepartmentIds(any(), any(), any());
    }

    @Test
    @DisplayName("departmentIsolation_ticketAutoRoutedToDepartmentB_managerOfDepartmentAGetsEmptyList")
    void departmentIsolation_ticketAutoRoutedToDepartmentB_managerOfDepartmentAGetsEmptyList() {
        UUID deptAId = UUID.randomUUID();
        UUID deptBId = UUID.randomUUID();
        Department deptA = Department.builder().departmentId(deptAId).name("Phòng ban A").build();
        Department deptB = Department.builder().departmentId(deptBId).name("Phòng ban B").build();

        managerUser.setDepartment(deptA);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 20);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(List.of(deptA));
        when(ticketRepository.findTicketsByAssigneeDepartmentIds(eq(Set.of(deptAId)), anyCollection(), eq(pageable)))
                .thenReturn(Page.empty(pageable));
        when(ticketRepository.findTicketsByDepartmentAndCriteria(eq(deptAId), eq(null), eq(null), anyCollection(), eq(pageable)))
                .thenReturn(Page.empty(pageable));
        when(departmentRepository.findById(deptAId)).thenReturn(Optional.of(deptA));

        // 1. Gọi API danh sách vé đã gán cho phòng ban của Manager A -> rỗng (0 kết quả)
        Page<TicketResponse> assignedResult = managerTicketService.getManagerAssignedDepartmentTickets(null, pageable);
        assertThat(assignedResult.getContent()).isEmpty();
        assertThat(assignedResult.getTotalElements()).isZero();

        // 2. Gọi API danh sách vé theo phòng ban của Manager A -> rỗng (0 kết quả)
        Page<TicketResponse> deptResult = managerTicketService.getDepartmentTickets(null, null, null, pageable);
        assertThat(deptResult.getContent()).isEmpty();
        assertThat(deptResult.getTotalElements()).isZero();

        // 3. Nếu Manager A cố tình truyền ID của Phòng ban B -> bị chặn FORBIDDEN
        assertThatThrownBy(() -> managerTicketService.getDepartmentTickets(deptBId, null, null, pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getInitiatedTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment")
    void getInitiatedTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment() {
        Department softDeletedDept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng ban đã xóa")
                .build();
        softDeletedDept.setDeleted(true);

        managerUser.setDepartment(softDeletedDept);
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(Collections.emptyList());

        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getInitiatedTickets(pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);

        verify(ticketRepository, never()).findInitiatedTicketsByDepartmentIds(any(), any(), any());
    }

    @Test
    @DisplayName("getResolvedTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment")
    void getResolvedTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment() {
        Department softDeletedDept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng ban đã xóa")
                .build();
        softDeletedDept.setDeleted(true);

        managerUser.setDepartment(softDeletedDept);
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(Collections.emptyList());

        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getResolvedTickets(pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);

        verify(ticketRepository, never()).findResolvedTicketsWithAllStepsResolvedByDepartmentIds(any(), any(), any());
    }

    @Test
    @DisplayName("getManagerAssignedDepartmentTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment")
    void getManagerAssignedDepartmentTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment() {
        Department softDeletedDept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng ban đã xóa")
                .build();
        softDeletedDept.setDeleted(true);

        managerUser.setDepartment(softDeletedDept);
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(Collections.emptyList());

        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getManagerAssignedDepartmentTickets(null, pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);

        verify(ticketRepository, never()).findTicketsByAssigneeDepartmentIds(any(), any(), any());
    }

    @Test
    @DisplayName("getDepartmentTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment")
    void getDepartmentTickets_asManagerWithSoftDeletedDepartment_throwsUserNotInDepartment() {
        Department softDeletedDept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng ban đã xóa")
                .build();
        softDeletedDept.setDeleted(true);

        managerUser.setDepartment(softDeletedDept);
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(Collections.emptyList());

        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getDepartmentTickets(null, null, null, pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);

        verify(ticketRepository, never()).findTicketsByDepartmentAndCriteria(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("getManagerDepartments_asManagerWithSoftDeletedDepartment_returnsEmptyList")
    void getManagerDepartments_asManagerWithSoftDeletedDepartment_returnsEmptyList() {
        Department softDeletedDept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng ban đã xóa")
                .build();
        softDeletedDept.setDeleted(true);

        managerUser.setDepartment(softDeletedDept);
        mockCurrentUser(managerUser);
        when(userDepartmentRepository.findDepartmentsByUserId(managerUser.getUserId()))
                .thenReturn(Collections.emptyList());

        assertThat(managerTicketService.getManagerDepartments()).isEmpty();
    }

    @Test
    @DisplayName("reviewTicket_withAssigneeInSoftDeletedDepartment_throwsUserNotInDepartment")
    void reviewTicket_withAssigneeInSoftDeletedDepartment_throwsUserNotInDepartment() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .name("Sự cố đường bộ")
                .isActive(true)
                .sla(24)
                .build();

        UUID stepId = UUID.randomUUID();
        Step mockStep = Step.builder()
                .stepId(stepId)
                .stepName("Khảo sát hiện trường")
                .build();

        Department softDeletedDept = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng đã xóa")
                .build();
        softDeletedDept.setDeleted(true);

        User staffInDeletedDept = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Nguyễn Văn B")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .department(softDeletedDept)
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));
        when(stepRepository.findAllById(any())).thenReturn(List.of(mockStep));
        when(userRepository.findAllById(any())).thenReturn(List.of(staffInDeletedDept));
        when(userDepartmentRepository.findUserIdsWithDepartment(any())).thenReturn(Collections.emptySet());

        com.cityfix.backend.model.dto.request.ReviewTicketRequest request = com.cityfix.backend.model.dto.request.ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(com.cityfix.backend.model.dto.request.ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(stepId)
                        .assigneeId(staffInDeletedDept.getUserId())
                        .deadline(LocalDateTime.now().plusHours(12))
                        .build()))
                .build();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_IN_DEPARTMENT);
    }

    @Test
    @DisplayName("getInitiatedTickets_whenDepartmentHasZeroInitiatedTickets_returnsEmptyPage")
    void getInitiatedTickets_whenDepartmentHasZeroInitiatedTickets_returnsEmptyPage() {
        UUID deptId = UUID.randomUUID();
        Department dept = Department.builder().departmentId(deptId).name("Phường Bến Nghé").build();
        managerUser.setDepartment(dept);
        mockCurrentUser(managerUser);

        Pageable pageable = PageRequest.of(0, 20);
        when(ticketRepository.findInitiatedTicketsByDepartmentIds(eq(Set.of(deptId)), anyCollection(), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        Page<TicketResponse> result = managerTicketService.getInitiatedTickets(pageable);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).isEmpty();
        assertThat(result.getTotalElements()).isZero();
    }

    @Test
    @DisplayName("getInitiatedTickets_asNonManager_throwsForbidden")
    void getInitiatedTickets_asNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);
        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> managerTicketService.getInitiatedTickets(pageable))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("rejectInitiatedTicket_blankOrNullReason_usesDefaultRejectionReason")
    void rejectInitiatedTicket_blankOrNullReason_usesDefaultRejectionReason() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketId(ticketId))
                .thenReturn(Collections.emptyList());
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketMapper.toTicketResponse(ticket)).thenReturn(
                TicketResponse.builder().id(ticketId).status(TicketStatus.REJECTED).reviewNote("Không có lý do từ chối").build()
        );

        TicketResponse response = managerTicketService.rejectInitiatedTicket(ticketId, "   ");

        assertThat(response).isNotNull();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.REJECTED);
        assertThat(ticket.getReviewNote()).isEqualTo("Không có lý do từ chối");
        verify(ticketHistoryRepository).save(any());
    }

    @Test
    @DisplayName("rejectInitiatedTicket_whenTicketNotInitiated_throwsTicketNotInitiated")
    void rejectInitiatedTicket_whenTicketNotInitiated_throwsTicketNotInitiated() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        assertThatThrownBy(() -> managerTicketService.rejectInitiatedTicket(ticketId, "Trùng lặp"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_NOT_INITIATED);
    }

    @Test
    @DisplayName("updateTicketStepDeadline_pastDeadline_throwsInvalidRequest")
    void updateTicketStepDeadline_pastDeadline_throwsInvalidRequest() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest(LocalDateTime.now().minusHours(2));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadline(stepId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("updateTicketStepDeadline_stepNotFound_throwsStepNotFound")
    void updateTicketStepDeadline_stepNotFound_throwsStepNotFound() {
        mockCurrentUser(managerUser);
        UUID unknownStepId = UUID.randomUUID();
        when(ticketStepRepository.findById(unknownStepId)).thenReturn(Optional.empty());

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest(LocalDateTime.now().plusHours(24));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadline(unknownStepId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("updateTicketStepDeadline_asNonManager_throwsForbidden")
    void updateTicketStepDeadline_asNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);
        UUID stepId = UUID.randomUUID();
        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest(LocalDateTime.now().plusHours(24));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadline(stepId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_parallelFanInDependencies_updatesSuccessfully")
    void updateTicketStepDependencies_parallelFanInDependencies_updatesSuccessfully() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.IN_PROGRESS).dependsOn(new HashSet<>()).build();
        TicketStep ts2 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();
        TicketStep ts3 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerUser).status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();

        when(ticketStepRepository.findById(ts3.getId())).thenReturn(Optional.of(ts3));
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(List.of(ts1, ts2, ts3));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder()
                        .id(ts3.getId())
                        .dependsOnStepIds(List.of(ts1.getId(), ts2.getId()))
                        .build()
        );

        UpdateTicketStepDependenciesRequest request =
                new UpdateTicketStepDependenciesRequest(List.of(ts1.getId(), ts2.getId()));
        com.cityfix.backend.model.dto.response.TicketStepResponse response =
                managerTicketService.updateTicketStepDependencies(ts3.getId(), request);

        assertThat(response).isNotNull();
        assertThat(ts3.getDependsOn()).containsExactlyInAnyOrder(ts1, ts2);
    }

    @Test
    @DisplayName("updateTicketStepDependencies_stepNotFound_throwsStepNotFound")
    void updateTicketStepDependencies_stepNotFound_throwsStepNotFound() {
        mockCurrentUser(managerUser);
        UUID unknownStepId = UUID.randomUUID();
        when(ticketStepRepository.findById(unknownStepId)).thenReturn(Optional.empty());

        UpdateTicketStepDependenciesRequest request = new UpdateTicketStepDependenciesRequest(List.of());

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDependencies(unknownStepId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("updateTicketStepDeadlines_asManager_updatesDeadlinesAndRecalculatesTicketDeadline")
    void updateTicketStepDeadlines_asManager_updatesDeadlinesAndRecalculatesTicketDeadline() {
        mockCurrentUser(managerUser);
        UUID stepId1 = UUID.randomUUID();
        UUID stepId2 = UUID.randomUUID();
        TicketStep step1 = TicketStep.builder().id(stepId1).ticket(ticket).status(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED).build();
        TicketStep step2 = TicketStep.builder().id(stepId2).ticket(ticket).status(com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED).build();
        LocalDateTime d1 = LocalDateTime.now().plusHours(12);
        LocalDateTime d2 = LocalDateTime.now().plusHours(36);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId)).thenReturn(List.of(step1, step2));
        when(ticketStepRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponseList(anyList())).thenReturn(List.of(
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(stepId1).deadline(d1).build(),
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(stepId2).deadline(d2).build()
        ));

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest(List.of(
                        new com.cityfix.backend.model.dto.request.StepDeadlineItem(stepId1, d1),
                        new com.cityfix.backend.model.dto.request.StepDeadlineItem(stepId2, d2)
                ));

        List<com.cityfix.backend.model.dto.response.TicketStepResponse> res =
                managerTicketService.updateTicketStepDeadlines(ticketId, request);

        assertThat(res).hasSize(2);
        assertThat(step1.getDeadline()).isEqualTo(d1);
        assertThat(step2.getDeadline()).isEqualTo(d2);
        verify(ticketRepository).save(ticket);
    }

    @Test
    @DisplayName("updateTicketStepDeadlines_asNonManager_throwsForbidden")
    void updateTicketStepDeadlines_asNonManager_throwsForbidden() {
        mockCurrentUser(staffUser);
        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest(List.of());

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadlines(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStepDeadlines_pastDeadline_throwsInvalidRequest")
    void updateTicketStepDeadlines_pastDeadline_throwsInvalidRequest() {
        mockCurrentUser(managerUser);
        UUID stepId1 = UUID.randomUUID();
        TicketStep step1 = TicketStep.builder().id(stepId1).ticket(ticket).build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId)).thenReturn(List.of(step1));

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest(List.of(
                        new com.cityfix.backend.model.dto.request.StepDeadlineItem(stepId1, LocalDateTime.now().minusHours(5))
                ));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadlines(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("updateTicketStepDeadlines_stepNotBelongingToTicket_throwsStepNotFound")
    void updateTicketStepDeadlines_stepNotBelongingToTicket_throwsStepNotFound() {
        mockCurrentUser(managerUser);
        UUID stepId1 = UUID.randomUUID();
        TicketStep step1 = TicketStep.builder().id(stepId1).ticket(ticket).build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId)).thenReturn(List.of(step1));

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest(List.of(
                        new com.cityfix.backend.model.dto.request.StepDeadlineItem(UUID.randomUUID(), LocalDateTime.now().plusHours(12))
                ));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadlines(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_stepNotFound_throwsStepNotFound")
    void updateResolvedTicketStepStatus_stepNotFound_throwsStepNotFound() {
        mockCurrentUser(managerUser);
        UUID unknownStepId = UUID.randomUUID();
        when(ticketStepRepository.findById(unknownStepId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                unknownStepId, com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("reviewTicket_whenAssigneeIsNotStaffRole_throwsInvalidRequest")
    void reviewTicket_whenAssigneeIsNotStaffRole_throwsInvalidRequest() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);

        UUID subCatId = UUID.randomUUID();
        SubCategory mockSubCat = SubCategory.builder()
                .subCategoryId(subCatId)
                .name("Sự cố đường bộ")
                .isActive(true)
                .sla(24)
                .build();

        UUID stepId = UUID.randomUUID();
        Step mockStep = Step.builder()
                .stepId(stepId)
                .stepName("Khảo sát hiện trường")
                .build();

        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng QLĐT").build();
        User anotherManager = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Quản Lý Khác")
                .role(new Role(UUID.randomUUID(), "MANAGER"))
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .department(dept)
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(mockSubCat));
        when(stepRepository.findAllById(any())).thenReturn(List.of(mockStep));
        when(userRepository.findAllById(any())).thenReturn(List.of(anotherManager));

        ReviewTicketRequest request = ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCatId))
                .steps(List.of(ReviewTicketRequest.StepAssignmentRequest.builder()
                        .stepId(stepId)
                        .assigneeId(anotherManager.getUserId())
                        .deadline(LocalDateTime.now().plusHours(12))
                        .build()))
                .build();

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("reviewTicket_whenTicketOutsideManagerDepartment_throwsForbidden")
    void reviewTicket_whenTicketOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateTicketAccess(managerUser, ticket);

        assertThatThrownBy(() -> managerTicketService.reviewTicket(ticketId, new ReviewTicketRequest()))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejectInitiatedTicket_whenTicketOutsideManagerDepartment_throwsForbidden")
    void rejectInitiatedTicket_whenTicketOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateTicketAccess(managerUser, ticket);

        assertThatThrownBy(() -> managerTicketService.rejectInitiatedTicket(ticketId, "Lý do"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_whenStepAssigneeOutsideManagerDepartment_throwsForbidden")
    void updateResolvedTicketStepStatus_whenStepAssigneeOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .status(com.cityfix.backend.model.enums.AssignmentStatus.RESOLVED)
                .build();
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateStepAccess(managerUser, step, true);

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(
                stepId, com.cityfix.backend.model.enums.AssignmentStatus.COMPLETED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepDeadline_whenTicketOutsideManagerDepartment_throwsForbidden")
    void updateTicketStepDeadline_whenTicketOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder().id(stepId).ticket(ticket).build();
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateStepAccess(managerUser, step, false);

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest(LocalDateTime.now().plusDays(1));

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadline(stepId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepDeadlines_whenTicketOutsideManagerDepartment_throwsForbidden")
    void updateTicketStepDeadlines_whenTicketOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateTicketAccess(managerUser, ticket);

        com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest request =
                new com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlinesRequest(List.of());

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDeadlines(ticketId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("updateTicketStepDependencies_whenTicketOutsideManagerDepartment_throwsForbidden")
    void updateTicketStepDependencies_whenTicketOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder().id(stepId).ticket(ticket).createdByManager(managerUser).status(AssignmentStatus.ASSIGNED).isDeleted(false).build();
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateTicketAccess(managerUser, ticket);

        UpdateTicketStepDependenciesRequest request = UpdateTicketStepDependenciesRequest.builder()
                .dependsOnStepIds(List.of())
                .build();

        assertThatThrownBy(() -> managerTicketService.updateTicketStepDependencies(stepId, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepDeadline_recordsOldDeadlineForBothTargetAndCascadedStepBeforeOverwriting")
    void updateTicketStepDeadline_recordsOldDeadlineForBothTargetAndCascadedStepBeforeOverwriting() {
        mockCurrentUser(managerUser);
        LocalDateTime oldDeadline1 = LocalDateTime.now().minusMinutes(10);
        LocalDateTime oldDeadline2 = LocalDateTime.now().minusMinutes(5);
        LocalDateTime newDeadline1 = LocalDateTime.now().plusHours(4);

        Step masterStep1 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").duration(2).build();
        Step masterStep2 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 2").duration(3).build();

        TicketStep step1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep1)
                .assignee(staffUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(oldDeadline1)
                .createdAt(LocalDateTime.now().minusHours(5))
                .isDeleted(false)
                .build();

        TicketStep step2 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep2)
                .assignee(staffUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(oldDeadline2)
                .createdAt(LocalDateTime.now().minusHours(4))
                .isDeleted(false)
                .build();

        when(ticketStepRepository.findById(step1.getId())).thenReturn(Optional.of(step1));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId)).thenReturn(new ArrayList<>(List.of(step1, step2)));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(TicketStepResponse.builder().id(step1.getId()).build());

        Map<UUID, LocalDateTime> capturedDeadlinesAtCheckTime = new HashMap<>();
        when(staffDeadlineViolationService.recordViolationIfOverdue(any(TicketStep.class), any(LocalDateTime.class)))
                .thenAnswer(inv -> {
                    TicketStep s = inv.getArgument(0);
                    capturedDeadlinesAtCheckTime.put(s.getId(), s.getDeadline());
                    return true;
                });

        UpdateTicketStepDeadlineRequest request = new UpdateTicketStepDeadlineRequest();
        request.setDeadline(newDeadline1);

        managerTicketService.updateTicketStepDeadline(step1.getId(), request);

        assertThat(capturedDeadlinesAtCheckTime).containsEntry(step1.getId(), oldDeadline1);
        assertThat(capturedDeadlinesAtCheckTime).containsEntry(step2.getId(), oldDeadline2);
        assertThat(step1.getDeadline()).isEqualTo(newDeadline1);
        assertThat(step2.getDeadline()).isEqualTo(newDeadline1.plusHours(3));
    }

    @Test
    @DisplayName("updateTicketStepDeadlines_recordsOldDeadlineForBothRequestedAndCascadedStepBeforeOverwriting")
    void updateTicketStepDeadlines_recordsOldDeadlineForBothRequestedAndCascadedStepBeforeOverwriting() {
        mockCurrentUser(managerUser);
        LocalDateTime oldDeadline1 = LocalDateTime.now().minusMinutes(10);
        LocalDateTime oldDeadline2 = LocalDateTime.now().minusMinutes(5);
        LocalDateTime newDeadline1 = LocalDateTime.now().plusHours(4);

        Step masterStep1 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").duration(2).build();
        Step masterStep2 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 2").duration(3).build();

        TicketStep step1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep1)
                .assignee(staffUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(oldDeadline1)
                .createdAt(LocalDateTime.now().minusHours(5))
                .isDeleted(false)
                .build();

        TicketStep step2 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep2)
                .assignee(staffUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(oldDeadline2)
                .createdAt(LocalDateTime.now().minusHours(4))
                .isDeleted(false)
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId)).thenReturn(new ArrayList<>(List.of(step1, step2)));
        when(ticketStepRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponseList(any())).thenReturn(List.of());

        Map<UUID, LocalDateTime> capturedDeadlinesAtCheckTime = new HashMap<>();
        when(staffDeadlineViolationService.recordViolationIfOverdue(any(TicketStep.class), any(LocalDateTime.class)))
                .thenAnswer(inv -> {
                    TicketStep s = inv.getArgument(0);
                    capturedDeadlinesAtCheckTime.put(s.getId(), s.getDeadline());
                    return true;
                });

        StepDeadlineItem item = new StepDeadlineItem();
        item.setTicketStepId(step1.getId());
        item.setDeadline(newDeadline1);
        UpdateTicketStepDeadlinesRequest request = new UpdateTicketStepDeadlinesRequest(List.of(item));

        managerTicketService.updateTicketStepDeadlines(ticketId, request);

        assertThat(capturedDeadlinesAtCheckTime).containsEntry(step1.getId(), oldDeadline1);
        assertThat(capturedDeadlinesAtCheckTime).containsEntry(step2.getId(), oldDeadline2);
        assertThat(step1.getDeadline()).isEqualTo(newDeadline1);
        assertThat(step2.getDeadline()).isEqualTo(newDeadline1.plusHours(3));
        verify(notificationService).notifyStepDeadlineUpdatedForStaff(
                eq(step1), eq(oldDeadline1), eq(newDeadline1), eq(true), eq(managerUser)
        );
        verify(notificationService).notifyStepDeadlineUpdatedForStaff(
                eq(step2), eq(oldDeadline2), eq(newDeadline1.plusHours(3)), eq(true), eq(managerUser)
        );
    }

    @Test
    @DisplayName("reviewTicket_notifiesAssignedStaffForAnchorAndDependentStepsWithoutDuplicateUnlock")
    void reviewTicket_notifiesAssignedStaffForAnchorAndDependentStepsWithoutDuplicateUnlock() {
        mockCurrentUser(managerUser);
        ticket.setStatus(TicketStatus.INITIATED);
        ticket.setIsLifeThreatening(true);

        SubCategory subCategory = SubCategory.builder().subCategoryId(UUID.randomUUID()).name("Sụt lún").build();
        Step step1Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").duration(2).build();
        Step step2Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 2").duration(4).build();

        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Hạ tầng").build();
        staffUser.setStatus(com.cityfix.backend.model.enums.UserStatus.ACTIVE);
        staffUser.setDepartment(dept);

        User staff2 = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Staff 2")
                .email("staff2@cityfix.com")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .department(dept)
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .build();

        ReviewTicketRequest.StepAssignmentRequest reqStep1 = ReviewTicketRequest.StepAssignmentRequest.builder()
                .stepId(step1Def.getStepId())
                .assigneeId(staffUser.getUserId())
                .dependsOnStepIds(Collections.emptyList())
                .build();
        ReviewTicketRequest.StepAssignmentRequest reqStep2 = ReviewTicketRequest.StepAssignmentRequest.builder()
                .stepId(step2Def.getStepId())
                .assigneeId(staff2.getUserId())
                .dependsOnStepIds(List.of(step1Def.getStepId()))
                .build();

        ReviewTicketRequest request = ReviewTicketRequest.builder()
                .subCategoryIds(List.of(subCategory.getSubCategoryId()))
                .isLifeThreatening(true)
                .steps(List.of(reqStep1, reqStep2))
                .build();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(any())).thenReturn(List.of(subCategory));
        when(stepRepository.findAllById(any())).thenReturn(List.of(step1Def, step2Def));
        when(userRepository.findAllById(any())).thenReturn(List.of(staffUser, staff2));
        when(ticketStepRepository.saveAll(any())).thenAnswer(inv -> {
            List<TicketStep> list = inv.getArgument(0);
            for (TicketStep ts : list) {
                if (ts.getId() == null) {
                    ts.setId(UUID.randomUUID());
                }
            }
            return list;
        });
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(TicketResponse.builder().id(ticketId).build());

        managerTicketService.reviewTicket(ticketId, request);

        verify(notificationService, times(2)).notifyStepAssigned(any(TicketStep.class), eq(managerUser));
        verify(notificationService, never()).notifyStepUnlockedForStaff(any(), any());
    }

    @Test
    @DisplayName("updateTicketStepDeadline_notifiesTargetOverdueAndCascadedNonOverdueStaff")
    void updateTicketStepDeadline_notifiesTargetOverdueAndCascadedNonOverdueStaff() {
        mockCurrentUser(managerUser);
        LocalDateTime oldDeadline1 = LocalDateTime.now().minusHours(1);
        LocalDateTime oldDeadline2 = LocalDateTime.now().plusHours(2);
        LocalDateTime newDeadline1 = LocalDateTime.now().plusHours(5);

        Step masterStep1 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").duration(2).build();
        Step masterStep2 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 2").duration(3).build();

        TicketStep step1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep1)
                .assignee(staffUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(oldDeadline1)
                .createdAt(LocalDateTime.now().minusHours(5))
                .isDeleted(false)
                .build();

        TicketStep step2 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep2)
                .assignee(staffUser)
                .status(AssignmentStatus.ASSIGNED)
                .deadline(oldDeadline2)
                .createdAt(LocalDateTime.now().minusHours(4))
                .isDeleted(false)
                .build();

        when(ticketStepRepository.findById(step1.getId())).thenReturn(Optional.of(step1));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepRepository.findByTicketTicketIdOrderByCreatedAtAsc(ticketId))
                .thenReturn(new ArrayList<>(List.of(step1, step2)));
        when(ticketStepRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any())).thenReturn(TicketStepResponse.builder().id(step1.getId()).build());

        UpdateTicketStepDeadlineRequest request = new UpdateTicketStepDeadlineRequest();
        request.setDeadline(newDeadline1);

        managerTicketService.updateTicketStepDeadline(step1.getId(), request);

        verify(notificationService).notifyStepDeadlineUpdatedForStaff(
                eq(step1), eq(oldDeadline1), eq(newDeadline1), eq(true), eq(managerUser)
        );
        verify(notificationService).notifyStepDeadlineUpdatedForStaff(
                eq(step2), eq(oldDeadline2), eq(newDeadline1.plusHours(3)), eq(false), eq(managerUser)
        );
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_assignedToInProgress_notifiesStaffUnlocked")
    void updateResolvedTicketStepStatus_assignedToInProgress_notifiesStaffUnlocked() {
        mockCurrentUser(managerUser);
        TicketStep step = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").build())
                .assignee(staffUser)
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>())
                .build();

        when(ticketStepRepository.findById(step.getId())).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any())).thenReturn(TicketStepResponse.builder().id(step.getId()).build());

        managerTicketService.updateResolvedTicketStepStatus(step.getId(), AssignmentStatus.IN_PROGRESS, null);

        verify(notificationService).notifyStepStarted(eq(step), eq(staffUser));
        verify(notificationService).notifyStepUnlockedForStaff(eq(step), isNull());
    }

    @Test
    @DisplayName("updateResolvedTicketStepStatus_toCompletedOrResolvedWithIncompleteSubSteps_throwsSubStepsIncomplete")
    void updateResolvedTicketStepStatus_toCompletedOrResolvedWithIncompleteSubSteps_throwsSubStepsIncomplete() {
        mockCurrentUser(managerUser);
        UUID stepId = UUID.randomUUID();
        TicketStep step = TicketStep.builder()
                .id(stepId)
                .ticket(ticket)
                .step(Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").build())
                .assignee(staffUser)
                .status(AssignmentStatus.IN_PROGRESS)
                .dependsOn(new HashSet<>())
                .build();

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)).thenReturn(true);

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(stepId, AssignmentStatus.COMPLETED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);

        assertThatThrownBy(() -> managerTicketService.updateResolvedTicketStepStatus(stepId, AssignmentStatus.RESOLVED, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);

        verify(ticketStepRepository, never()).save(any());
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
    }

    @Test
    @DisplayName("reviewTicket_whenStaffAlreadyHasInProgress_keepsAnchorStepAndTicketAssignedInQueue")
    void reviewTicket_whenStaffAlreadyHasInProgress_keepsAnchorStepAndTicketAssignedInQueue() {
        mockCurrentUser(managerUser);

        Department dept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Cây Xanh").build();
        UserDepartment ud = UserDepartment.builder().user(staffUser).department(dept).build();
        staffUser.setUserDepartments(List.of(ud));
        staffUser.setStatus(com.cityfix.backend.model.enums.UserStatus.ACTIVE);

        UUID subCatId = UUID.randomUUID();
        SubCategory subCat = SubCategory.builder().subCategoryId(subCatId).name("Cây ngã").isActive(true).build();
        UUID masterStepId = UUID.randomUUID();
        Step masterStep = Step.builder().stepId(masterStepId).stepName("Cưa cây").duration(3).build();

        ticket.setStatus(TicketStatus.INITIATED);
        ticket.setSteps(new ArrayList<>());
        ticket.setSubCategories(new ArrayList<>());

        ReviewTicketRequest req = new ReviewTicketRequest();
        req.setSubCategoryIds(List.of(subCatId));
        req.setIsLifeThreatening(true);
        ReviewTicketRequest.StepAssignmentRequest stepReq = ReviewTicketRequest.StepAssignmentRequest.builder()
                .stepId(masterStepId)
                .assigneeId(staffUser.getUserId())
                .dependsOnStepIds(Collections.emptyList())
                .build();
        req.setSteps(List.of(stepReq));

        LocalDateTime queuedAt = LocalDateTime.now();
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(subCategoryRepository.findAllById(List.of(subCatId))).thenReturn(List.of(subCat));
        when(stepRepository.findAllById(Set.of(masterStepId))).thenReturn(List.of(masterStep));
        when(userRepository.findAllById(Set.of(staffUser.getUserId()))).thenReturn(List.of(staffUser));
        when(ticketStepRepository.saveAll(any())).thenAnswer(inv -> {
            List<TicketStep> list = inv.getArgument(0);
            for (TicketStep ts : list) {
                if (ts.getId() == null) {
                    ts.setId(UUID.randomUUID());
                }
            }
            return list;
        });
        when(staffTicketQueueService.hasInProgressStep(staffUser.getUserId())).thenReturn(true);
        when(staffTicketQueueService.nextQueueTimestamp(eq(staffUser.getUserId()), any())).thenReturn(queuedAt);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenAnswer(inv -> {
            Ticket t = inv.getArgument(0);
            return TicketResponse.builder().id(t.getTicketId()).status(t.getStatus()).build();
        });

        TicketResponse response = managerTicketService.reviewTicket(ticketId, req);

        assertThat(response.getStatus()).isEqualTo(TicketStatus.ASSIGNED);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ASSIGNED);
        assertThat(ticket.getSteps()).hasSize(1);
        assertThat(ticket.getSteps().get(0).getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(ticket.getSteps().get(0).getStartedAt()).isNull();
        assertThat(ticket.getSteps().get(0).getQueuedAt()).isEqualTo(queuedAt);
        verify(notificationService, never()).notifyStepStarted(any(), any());
        verify(notificationService).notifyStepAssigned(eq(ticket.getSteps().get(0)), eq(managerUser));
    }
}
