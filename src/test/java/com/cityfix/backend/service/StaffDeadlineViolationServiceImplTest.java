package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.StaffMonthlyDeadlineViolationResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.model.enums.UserStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.impl.ManagerDepartmentAccessValidator;
import com.cityfix.backend.service.impl.StaffDeadlineViolationServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StaffDeadlineViolationServiceImplTest {

    @Mock
    private StaffDeadlineViolationRepository violationRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserDepartmentRepository userDepartmentRepository;
    @Mock
    private DepartmentRepository departmentRepository;
    @Mock
    private NotificationService notificationService;
    @Mock
    private ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private StaffDeadlineViolationServiceImpl service;

    private Role staffRole;
    private Role managerRole;
    private Role adminRole;
    private Department deptA;
    private Department deptB;
    private User staff1;
    private User staff2;
    private User managerUser;
    private User adminUser;
    private Ticket ticket;
    private Step masterStep;

    @BeforeEach
    void setUp() {
        staffRole = new Role(UUID.randomUUID(), "STAFF");
        managerRole = new Role(UUID.randomUUID(), "MANAGER");
        adminRole = new Role(UUID.randomUUID(), "ADMIN");

        deptA = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Cấp Nước").build();
        deptB = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Điện Lực").build();

        staff1 = User.builder()
                .userId(UUID.randomUUID())
                .email("staff1@cityfix.vn")
                .fullName("Nguyễn Văn A")
                .role(staffRole)
                .status(UserStatus.ACTIVE)
                .department(deptA)
                .build();

        staff2 = User.builder()
                .userId(UUID.randomUUID())
                .email("staff2@cityfix.vn")
                .fullName("Trần Thị B")
                .role(staffRole)
                .status(UserStatus.ACTIVE)
                .department(deptA)
                .build();

        managerUser = User.builder()
                .userId(UUID.randomUUID())
                .email("manager@cityfix.vn")
                .fullName("Quản Lý A")
                .role(managerRole)
                .status(UserStatus.ACTIVE)
                .department(deptA)
                .build();

        adminUser = User.builder()
                .userId(UUID.randomUUID())
                .email("admin@cityfix.vn")
                .fullName("System Admin")
                .role(adminRole)
                .status(UserStatus.ACTIVE)
                .build();

        ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .description("Vỡ đường ống nước")
                .address("123 Nguyễn Trãi, Phường 1")
                .status(TicketStatus.IN_PROGRESS)
                .build();

        masterStep = Step.builder()
                .stepId(UUID.randomUUID())
                .stepName("Khảo sát hiện trường")
                .duration(4)
                .build();

        lenient().when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mockCurrentUser(User user) {
        Authentication auth = mock(Authentication.class);
        SecurityContext ctx = mock(SecurityContext.class);
        lenient().when(auth.isAuthenticated()).thenReturn(true);
        lenient().when(auth.getName()).thenReturn(user.getEmail());
        lenient().when(auth.getPrincipal()).thenReturn(user);
        lenient().when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);
        lenient().when(userRepository.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("scanAndRecordOverdueSteps_inProgressOverdueStep_recordsViolationAndNotifies")
    void scanAndRecordOverdueSteps_inProgressOverdueStep_recordsViolationAndNotifies() {
        LocalDateTime pastDeadline = LocalDateTime.now().minusMinutes(5);
        TicketStep overdueStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(pastDeadline)
                .dependsOn(new HashSet<>())
                .build();

        when(ticketStepRepository.findOverdueActiveSteps(any(), any(), any())).thenReturn(List.of(overdueStep));
        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(overdueStep.getId(), staff1.getUserId(), pastDeadline))
                .thenReturn(Optional.empty());
        when(violationRepository.saveAndFlush(any(StaffDeadlineViolation.class))).thenAnswer(inv -> inv.getArgument(0));

        int recorded = service.scanAndRecordOverdueSteps();

        assertThat(recorded).isEqualTo(1);
        ArgumentCaptor<StaffDeadlineViolation> captor = ArgumentCaptor.forClass(StaffDeadlineViolation.class);
        verify(violationRepository).saveAndFlush(captor.capture());
        StaffDeadlineViolation saved = captor.getValue();
        assertThat(saved.getStaff()).isEqualTo(staff1);
        assertThat(saved.getTicketStepId()).isEqualTo(overdueStep.getId());
        assertThat(saved.getTicketId()).isEqualTo(ticket.getTicketId());
        assertThat(saved.getStepName()).isEqualTo("Khảo sát hiện trường");
        assertThat(saved.getDeadline()).isEqualTo(pastDeadline);
        assertThat(saved.getMissedAt()).isNotNull();
        assertThat(saved.getCompletedAt()).isNull();

        verify(notificationService).notifyStepDeadlineExceeded(overdueStep, staff1, pastDeadline, false);
    }

    @Test
    @DisplayName("scanAndRecordOverdueSteps_whenFirstStepHitsConstraintViolation_isolatesTxAndCommitsSecondStep")
    void scanAndRecordOverdueSteps_whenFirstStepHitsConstraintViolation_isolatesTxAndCommitsSecondStep() {
        LocalDateTime deadline1 = LocalDateTime.now().minusMinutes(10);
        LocalDateTime deadline2 = LocalDateTime.now().minusMinutes(5);

        TicketStep step1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(deadline1)
                .dependsOn(new HashSet<>())
                .build();

        TicketStep step2 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff2)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(deadline2)
                .dependsOn(new HashSet<>())
                .build();

        when(ticketStepRepository.findOverdueActiveSteps(any(), any(), any())).thenReturn(List.of(step1, step2));
        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(step1.getId(), staff1.getUserId(), deadline1))
                .thenReturn(Optional.empty());
        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(step2.getId(), staff2.getUserId(), deadline2))
                .thenReturn(Optional.empty());

        when(violationRepository.saveAndFlush(any(StaffDeadlineViolation.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"))
                .thenAnswer(inv -> inv.getArgument(0));

        int recorded = service.scanAndRecordOverdueSteps();

        assertThat(recorded).isEqualTo(1);
        ArgumentCaptor<TransactionDefinition> txDefCaptor = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, times(2)).getTransaction(txDefCaptor.capture());
        assertThat(txDefCaptor.getAllValues())
                .allMatch(def -> def.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        verify(transactionManager, times(1)).rollback(any());
        verify(transactionManager, times(1)).commit(any());
        verify(notificationService, never()).notifyStepDeadlineExceeded(eq(step1), any(), any(), anyBoolean());
        verify(notificationService).notifyStepDeadlineExceeded(step2, staff2, deadline2, false);
    }

    @Test
    @DisplayName("scanAndRecordOverdueSteps_assignedStepBlockedByUnresolvedPrerequisite_skipsRecording")
    void scanAndRecordOverdueSteps_assignedStepBlockedByUnresolvedPrerequisite_skipsRecording() {
        LocalDateTime pastDeadline = LocalDateTime.now().minusMinutes(10);
        TicketStep prerequisiteStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .status(AssignmentStatus.IN_PROGRESS)
                .build();

        TicketStep downstreamStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff2)
                .status(AssignmentStatus.ASSIGNED)
                .deadline(pastDeadline)
                .dependsOn(new HashSet<>(List.of(prerequisiteStep)))
                .build();

        when(ticketStepRepository.findOverdueActiveSteps(any(), any(), any())).thenReturn(List.of(downstreamStep));

        int recorded = service.scanAndRecordOverdueSteps();

        assertThat(recorded).isZero();
        verify(violationRepository, never()).saveAndFlush(any());
        verify(notificationService, never()).notifyStepDeadlineExceeded(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("scanAndRecordOverdueSteps_assignedStepWithResolvedPrerequisites_recordsViolation")
    void scanAndRecordOverdueSteps_assignedStepWithResolvedPrerequisites_recordsViolation() {
        LocalDateTime pastDeadline = LocalDateTime.now().minusMinutes(10);
        TicketStep prerequisiteStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .status(AssignmentStatus.RESOLVED)
                .build();

        TicketStep readyStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff2)
                .status(AssignmentStatus.ASSIGNED)
                .deadline(pastDeadline)
                .dependsOn(new HashSet<>(List.of(prerequisiteStep)))
                .build();

        when(ticketStepRepository.findOverdueActiveSteps(any(), any(), any())).thenReturn(List.of(readyStep));
        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(readyStep.getId(), staff2.getUserId(), pastDeadline))
                .thenReturn(Optional.empty());
        when(violationRepository.saveAndFlush(any(StaffDeadlineViolation.class))).thenAnswer(inv -> inv.getArgument(0));

        int recorded = service.scanAndRecordOverdueSteps();

        assertThat(recorded).isEqualTo(1);
        verify(violationRepository).saveAndFlush(any(StaffDeadlineViolation.class));
        verify(notificationService).notifyStepDeadlineExceeded(readyStep, staff2, pastDeadline, false);
    }

    @Test
    @DisplayName("scanAndRecordOverdueSteps_duplicateSameDeadline_doesNotInsertOrSpamNotification")
    void scanAndRecordOverdueSteps_duplicateSameDeadline_doesNotInsertOrSpamNotification() {
        LocalDateTime pastDeadline = LocalDateTime.now().minusMinutes(15);
        TicketStep overdueStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(pastDeadline)
                .dependsOn(new HashSet<>())
                .build();

        StaffDeadlineViolation existing = StaffDeadlineViolation.builder()
                .id(UUID.randomUUID())
                .staff(staff1)
                .ticketStepId(overdueStep.getId())
                .ticketId(ticket.getTicketId())
                .deadline(pastDeadline)
                .missedAt(pastDeadline.plusMinutes(1))
                .build();

        when(ticketStepRepository.findOverdueActiveSteps(any(), any(), any())).thenReturn(List.of(overdueStep));
        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(overdueStep.getId(), staff1.getUserId(), pastDeadline))
                .thenReturn(Optional.of(existing));

        int recorded = service.scanAndRecordOverdueSteps();

        assertThat(recorded).isZero();
        verify(violationRepository, never()).saveAndFlush(any());
        verify(notificationService, never()).notifyStepDeadlineExceeded(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("recordViolationIfOverdue_afterManagerExtendedToNewDeadlineAndMissedAgain_recordsSecondViolation")
    void recordViolationIfOverdue_afterManagerExtendedToNewDeadlineAndMissedAgain_recordsSecondViolation() {
        LocalDateTime newExtendedDeadline = LocalDateTime.now().minusMinutes(2);
        TicketStep step = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(newExtendedDeadline)
                .dependsOn(new HashSet<>())
                .build();

        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(step.getId(), staff1.getUserId(), newExtendedDeadline))
                .thenReturn(Optional.empty());
        when(violationRepository.saveAndFlush(any(StaffDeadlineViolation.class))).thenAnswer(inv -> inv.getArgument(0));

        boolean recorded = service.recordViolationIfOverdue(step, LocalDateTime.now());

        assertThat(recorded).isTrue();
        verify(violationRepository).saveAndFlush(any(StaffDeadlineViolation.class));
        verify(notificationService).notifyStepDeadlineExceeded(step, staff1, newExtendedDeadline, false);
    }

    @Test
    @DisplayName("recordViolationOnStepCompletion_completedOnTime_doesNothing")
    void recordViolationOnStepCompletion_completedOnTime_doesNothing() {
        LocalDateTime deadline = LocalDateTime.now().plusHours(2);
        TicketStep step = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.RESOLVED)
                .deadline(deadline)
                .completedAt(LocalDateTime.now())
                .build();

        service.recordViolationOnStepCompletion(step);

        verify(violationRepository, never()).saveAndFlush(any());
        verify(notificationService, never()).notifyStepDeadlineExceeded(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("recordViolationOnStepCompletion_newLateCompletionViolation_notifiesWithStepAlreadyCompletedTrue")
    void recordViolationOnStepCompletion_newLateCompletionViolation_notifiesWithStepAlreadyCompletedTrue() {
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(2);
        LocalDateTime completedAt = LocalDateTime.now();
        TicketStep step = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.RESOLVED)
                .deadline(deadline)
                .completedAt(completedAt)
                .build();

        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(step.getId(), staff1.getUserId(), deadline))
                .thenReturn(Optional.empty());
        when(violationRepository.saveAndFlush(any(StaffDeadlineViolation.class))).thenAnswer(inv -> inv.getArgument(0));

        service.recordViolationOnStepCompletion(step);

        verify(violationRepository).saveAndFlush(any(StaffDeadlineViolation.class));
        verify(notificationService).notifyStepDeadlineExceeded(step, staff1, deadline, true);
    }

    @Test
    @DisplayName("recordViolationOnStepCompletion_existingViolation_updatesCompletedAtWithoutDuplicateNotification")
    void recordViolationOnStepCompletion_existingViolation_updatesCompletedAtWithoutDuplicateNotification() {
        LocalDateTime deadline = LocalDateTime.now().minusHours(2);
        LocalDateTime completedAt = LocalDateTime.now();
        TicketStep step = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.RESOLVED)
                .deadline(deadline)
                .completedAt(completedAt)
                .build();

        StaffDeadlineViolation existing = StaffDeadlineViolation.builder()
                .id(UUID.randomUUID())
                .staff(staff1)
                .ticketStepId(step.getId())
                .ticketId(ticket.getTicketId())
                .deadline(deadline)
                .missedAt(deadline.plusMinutes(1))
                .completedAt(null)
                .build();

        when(violationRepository.findByTicketStepIdAndStaff_UserIdAndDeadline(step.getId(), staff1.getUserId(), deadline))
                .thenReturn(Optional.of(existing));

        service.recordViolationOnStepCompletion(step);

        assertThat(existing.getCompletedAt()).isEqualTo(completedAt);
        verify(violationRepository).saveAndFlush(existing);
        verify(notificationService, never()).notifyStepDeadlineExceeded(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("getMyMonthlyViolations_defaultCurrentMonth_returnsCountAndTimestamps")
    void getMyMonthlyViolations_defaultCurrentMonth_returnsCountAndTimestamps() {
        mockCurrentUser(staff1);
        LocalDate today = LocalDate.now();
        YearMonth currentYm = YearMonth.of(today.getYear(), today.getMonthValue());
        LocalDateTime start = currentYm.atDay(1).atStartOfDay();
        LocalDateTime nextStart = currentYm.plusMonths(1).atDay(1).atStartOfDay();

        UUID stepId = UUID.randomUUID();
        LocalDateTime deadline = start.plusDays(3).plusHours(13);
        LocalDateTime missedAt = deadline.plusMinutes(1);
        StaffDeadlineViolation violation = StaffDeadlineViolation.builder()
                .id(UUID.randomUUID())
                .staff(staff1)
                .ticketStepId(stepId)
                .ticketId(ticket.getTicketId())
                .stepName("Khảo sát hiện trường")
                .deadline(deadline)
                .missedAt(missedAt)
                .completedAt(null)
                .build();

        TicketStep step = TicketStep.builder()
                .id(stepId)
                .status(AssignmentStatus.IN_PROGRESS)
                .build();

        when(violationRepository.findByStaff_UserIdAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
                staff1.getUserId(), start, nextStart
        )).thenReturn(List.of(violation));
        when(ticketStepRepository.findAllByIdIn(Set.of(stepId))).thenReturn(List.of(step));

        StaffMonthlyDeadlineViolationResponse response = service.getMyMonthlyViolations(null, null);

        assertThat(response.getStaffId()).isEqualTo(staff1.getUserId());
        assertThat(response.getMonth()).isEqualTo(today.getMonthValue());
        assertThat(response.getYear()).isEqualTo(today.getYear());
        assertThat(response.getTotalViolations()).isEqualTo(1L);
        assertThat(response.getViolations()).hasSize(1);
        assertThat(response.getViolations().get(0).getDeadline()).isEqualTo(deadline);
        assertThat(response.getViolations().get(0).getMissedAt()).isEqualTo(missedAt);
        assertThat(response.getViolations().get(0).getStepStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("getMyMonthlyViolations_invalidMonth_throwsInvalidRequest")
    void getMyMonthlyViolations_invalidMonth_throwsInvalidRequest() {
        mockCurrentUser(staff1);

        assertThatThrownBy(() -> service.getMyMonthlyViolations(13, 2026))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("getStaffMonthlyViolations_managerViewingStaffInManagedDept_success")
    void getStaffMonthlyViolations_managerViewingStaffInManagedDept_success() {
        mockCurrentUser(managerUser);
        when(userRepository.findByUserIdAndIsDeletedFalse(staff1.getUserId())).thenReturn(Optional.of(staff1));
        when(managerDepartmentAccessValidator.requireManagedDepartmentIds(managerUser))
                .thenReturn(Set.of(deptA.getDepartmentId()));
        when(userDepartmentRepository.findDepartmentsByUserId(staff1.getUserId())).thenReturn(List.of(deptA));
        when(violationRepository.findByStaff_UserIdAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
                eq(staff1.getUserId()), any(), any()
        )).thenReturn(Collections.emptyList());

        StaffMonthlyDeadlineViolationResponse response = service.getStaffMonthlyViolations(staff1.getUserId(), 5, 2026);

        assertThat(response.getStaffId()).isEqualTo(staff1.getUserId());
        assertThat(response.getMonth()).isEqualTo(5);
        assertThat(response.getYear()).isEqualTo(2026);
        assertThat(response.getTotalViolations()).isZero();
        assertThat(response.getViolations()).isEmpty();
    }

    @Test
    @DisplayName("getStaffMonthlyViolations_managerViewingStaffOutsideDept_throwsForbidden")
    void getStaffMonthlyViolations_managerViewingStaffOutsideDept_throwsForbidden() {
        mockCurrentUser(managerUser);
        User otherDeptStaff = User.builder()
                .userId(UUID.randomUUID())
                .email("other@cityfix.vn")
                .role(staffRole)
                .department(deptB)
                .build();

        when(userRepository.findByUserIdAndIsDeletedFalse(otherDeptStaff.getUserId())).thenReturn(Optional.of(otherDeptStaff));
        when(managerDepartmentAccessValidator.requireManagedDepartmentIds(managerUser))
                .thenReturn(Set.of(deptA.getDepartmentId()));
        when(userDepartmentRepository.findDepartmentsByUserId(otherDeptStaff.getUserId())).thenReturn(List.of(deptB));

        assertThatThrownBy(() -> service.getStaffMonthlyViolations(otherDeptStaff.getUserId(), 5, 2026))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("getDepartmentOrAllStaffMonthlyViolations_adminWithoutDept_returnsAllStaffSortedByViolationDesc")
    void getDepartmentOrAllStaffMonthlyViolations_adminWithoutDept_returnsAllStaffSortedByViolationDesc() {
        mockCurrentUser(adminUser);
        when(userRepository.findAllActiveStaff()).thenReturn(List.of(staff1, staff2));

        StaffDeadlineViolation v1 = StaffDeadlineViolation.builder()
                .id(UUID.randomUUID())
                .staff(staff2)
                .ticketStepId(UUID.randomUUID())
                .ticketId(ticket.getTicketId())
                .stepName("Bước 1")
                .deadline(LocalDateTime.of(2026, 5, 10, 13, 0))
                .missedAt(LocalDateTime.of(2026, 5, 10, 13, 1))
                .build();

        StaffDeadlineViolation v2 = StaffDeadlineViolation.builder()
                .id(UUID.randomUUID())
                .staff(staff2)
                .ticketStepId(UUID.randomUUID())
                .ticketId(ticket.getTicketId())
                .stepName("Bước 2")
                .deadline(LocalDateTime.of(2026, 5, 15, 13, 0))
                .missedAt(LocalDateTime.of(2026, 5, 15, 13, 1))
                .build();

        when(violationRepository.findByStaff_UserIdInAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
                any(), eq(LocalDateTime.of(2026, 5, 1, 0, 0)), eq(LocalDateTime.of(2026, 6, 1, 0, 0))
        )).thenReturn(List.of(v2, v1));
        when(ticketStepRepository.findAllByIdIn(any())).thenReturn(Collections.emptyList());

        List<StaffMonthlyDeadlineViolationResponse> result =
                service.getDepartmentOrAllStaffMonthlyViolations(null, 5, 2026);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getStaffId()).isEqualTo(staff2.getUserId());
        assertThat(result.get(0).getTotalViolations()).isEqualTo(2L);
        assertThat(result.get(1).getStaffId()).isEqualTo(staff1.getUserId());
        assertThat(result.get(1).getTotalViolations()).isZero();
    }

    @Test
    @DisplayName("scanAndRecordOverdueSteps_assignedStepInStaffQueue_skipsRecording")
    void scanAndRecordOverdueSteps_assignedStepInStaffQueue_skipsRecording() {
        LocalDateTime pastDeadline = LocalDateTime.now().minusMinutes(10);
        TicketStep queuedStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(masterStep)
                .assignee(staff1)
                .status(AssignmentStatus.ASSIGNED)
                .queuedAt(LocalDateTime.now().minusHours(2))
                .deadline(pastDeadline)
                .dependsOn(new HashSet<>())
                .build();

        when(ticketStepRepository.findOverdueActiveSteps(any(), any(), any())).thenReturn(List.of(queuedStep));

        int recorded = service.scanAndRecordOverdueSteps();

        assertThat(recorded).isZero();
        verify(violationRepository, never()).saveAndFlush(any());
        verify(notificationService, never()).notifyStepDeadlineExceeded(any(), any(), any(), anyBoolean());
    }
}
