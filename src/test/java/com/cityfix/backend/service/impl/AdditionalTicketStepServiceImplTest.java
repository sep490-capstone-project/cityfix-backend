package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.EvidenceMapper;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.request.CreateTicketStepRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepRequest;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.StepAcceptanceStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.NotificationService;
import com.cityfix.backend.service.StaffAvailabilitySyncService;
import com.cityfix.backend.service.StaffDeadlineViolationService;
import com.cityfix.backend.service.TicketService;
import com.cityfix.backend.service.TicketWorkflowEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdditionalTicketStepServiceImplTest {

    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ResolutionEvidenceRepository resolutionEvidenceRepository;
    @Mock
    private TicketStepMapper ticketStepMapper;
    @Mock
    private TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private EvidenceMapper evidenceMapper;
    @Mock
    private TicketService ticketService;
    @Mock
    private TicketWorkflowEngine ticketWorkflowEngine;
    @Mock
    private NotificationService notificationService;
    @Mock
    private ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    @Mock
    private StaffDeadlineViolationService staffDeadlineViolationService;
    @Mock
    private StaffAvailabilitySyncService staffAvailabilitySyncService;
    @Mock
    private TicketStepSubStepRepository ticketStepSubStepRepository;
    @Mock
    private UserDepartmentRepository userDepartmentRepository;
    @Mock
    private StepRepository stepRepository;
    @Mock
    private AcceptanceReportRepository acceptanceReportRepository;
    @Mock
    private StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;

    @InjectMocks
    private TicketStepServiceImpl service;

    private User managerA;
    private User managerB;
    private User staff1;
    private User staff2;
    private User outsideStaff;
    private Department managedDept;
    private Department otherDept;
    private Step stepDef1;
    private Step stepDef2;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        Role managerRole = Role.builder().roleId(UUID.randomUUID()).roleName("MANAGER").build();
        Role staffRole = Role.builder().roleId(UUID.randomUUID()).roleName("STAFF").build();

        managedDept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Hạ tầng").build();
        otherDept = Department.builder().departmentId(UUID.randomUUID()).name("Phòng Khác").build();

        managerA = User.builder().userId(UUID.randomUUID()).email("managerA@cityfix.vn").fullName("Manager A").role(managerRole).build();
        managerB = User.builder().userId(UUID.randomUUID()).email("managerB@cityfix.vn").fullName("Manager B").role(managerRole).build();
        staff1 = User.builder().userId(UUID.randomUUID()).email("staff1@cityfix.vn").fullName("Staff 1").role(staffRole).build();
        staff2 = User.builder().userId(UUID.randomUUID()).email("staff2@cityfix.vn").fullName("Staff 2").role(staffRole).build();
        outsideStaff = User.builder().userId(UUID.randomUUID()).email("outside@cityfix.vn").fullName("Outside Staff").role(staffRole).build();

        stepDef1 = Step.builder().stepId(UUID.randomUUID()).stepName("Khảo sát bổ sung").duration(4).isPDF(true).isImage(false).build();
        stepDef2 = Step.builder().stepId(UUID.randomUUID()).stepName("Gia cố mặt đường").duration(6).isPDF(false).isImage(true).build();

        ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .status(TicketStatus.IN_PROGRESS)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of())
        );
    }

    private void stubManagedStaff(User manager, User staff, Department dept) {
        when(userRepository.findById(staff.getUserId())).thenReturn(Optional.of(staff));
        when(managerDepartmentAccessValidator.requireManagedDepartmentIds(manager))
                .thenReturn(Set.of(managedDept.getDepartmentId()));
        when(userDepartmentRepository.findDepartmentsByUserId(staff.getUserId()))
                .thenReturn(List.of(dept));
    }

    @Test
    @DisplayName("createAdditionalTicketStep_allowsDuplicateStepIdInsertsBetweenAAndBClonesSubStepsAndNotifies")
    void createAdditionalTicketStep_allowsDuplicateStepIdInsertsBetweenAAndBClonesSubStepsAndNotifies() {
        authenticateAs(managerA);
        // stepA dùng cùng stepDef1 để xác nhận cho phép trùng stepId trong cùng 1 ticket
        TicketStep stepA = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .status(AssignmentStatus.IN_PROGRESS).stepNumber(1)
                .deadline(LocalDateTime.now().plusHours(2))
                .dependsOn(new HashSet<>()).build();
        TicketStep stepB = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef2)
                .status(AssignmentStatus.ASSIGNED).stepNumber(2)
                .dependsOn(new HashSet<>(Set.of(stepA))).build();

        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(stepRepository.findById(stepDef1.getStepId())).thenReturn(Optional.of(stepDef1));
        stubManagedStaff(managerA, staff1, managedDept);
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(stepA, stepB));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> {
            TicketStep s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            return s;
        });
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenAnswer(inv -> {
            TicketStep s = inv.getArgument(0);
            return TicketStepResponse.builder()
                    .id(s.getId()).stepId(s.getStep().getStepId())
                    .createdByManagerId(s.getCreatedByManager().getUserId())
                    .isAdditionalStep(s.isAdditionalStep())
                    .isPDF(s.getIsPDF())
                    .isImage(s.getIsImage())
                    .status(s.getStatus()).build();
        });

        CreateTicketStepRequest req = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId())
                .assigneeId(staff1.getUserId())
                .dependsOnStepIds(List.of(stepA.getId()))
                .dependentStepIds(List.of(stepB.getId()))
                .notes("Phát sinh khảo sát lại")
                .build();

        TicketStepResponse response = service.createAdditionalTicketStep(ticket.getTicketId(), req);

        assertThat(response.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(response.isAdditionalStep()).isTrue();
        assertThat(response.getIsPDF()).isTrue();
        assertThat(response.getIsImage()).isFalse();
        assertThat(response.getCreatedByManagerId()).isEqualTo(managerA.getUserId());
        assertThat(stepB.getDependsOn()).extracting(TicketStep::getId).contains(response.getId());
        verify(managerDepartmentAccessValidator).validateTicketAccess(managerA, ticket);
        verify(ticketRepository).lockTicketRowById(ticket.getTicketId());
        verify(ticketWorkflowEngine).cloneSubStepsForTicketSteps(anyCollection());
        verify(staffAvailabilitySyncService).markBusy(staff1.getUserId());
        verify(notificationService).notifyStepAssigned(any(TicketStep.class), eq(managerA));
    }

    @Test
    @DisplayName("createAdditionalTicketStep_whenTicketResolvedAndNoOpenReport_reopensToInProgressAndNotifies")
    void createAdditionalTicketStep_whenTicketResolvedAndNoOpenReport_reopensToInProgressAndNotifies() {
        authenticateAs(managerA);
        ticket.setStatus(TicketStatus.RESOLVED);
        TicketStep completedStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .status(AssignmentStatus.COMPLETED).stepNumber(1)
                .dependsOn(new HashSet<>()).build();

        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(acceptanceReportRepository.findByTicket_TicketIdAndIsDeletedFalseAndIsLockedFalse(ticket.getTicketId()))
                .thenReturn(Collections.emptyList());
        when(stepRepository.findById(stepDef1.getStepId())).thenReturn(Optional.of(stepDef1));
        stubManagedStaff(managerA, staff1, managedDept);
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(completedStep));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> {
            TicketStep s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            return s;
        });
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(any())).thenReturn(TicketStepResponse.builder().id(UUID.randomUUID()).build());

        CreateTicketStepRequest req = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId())
                .assigneeId(staff1.getUserId())
                .dependsOnStepIds(List.of(completedStep.getId()))
                .build();

        service.createAdditionalTicketStep(ticket.getTicketId(), req);

        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        verify(notificationService).notifyStepAssigned(any(TicketStep.class), eq(managerA));
        verify(notificationService).notifySosTicketStatusChanged(ticket, TicketStatus.RESOLVED, TicketStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("createAdditionalTicketStep_whenDependsOnStepIdsEmptyOrTicketInitiated_throwsError")
    void createAdditionalTicketStep_whenDependsOnStepIdsEmptyOrTicketInitiated_throwsError() {
        authenticateAs(managerA);
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(stepRepository.findById(stepDef1.getStepId())).thenReturn(Optional.of(stepDef1));
        stubManagedStaff(managerA, staff1, managedDept);
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(Collections.emptyList());

        CreateTicketStepRequest emptyCreate = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId())
                .assigneeId(staff1.getUserId())
                .dependsOnStepIds(Collections.emptyList())
                .build();
        assertThatThrownBy(() -> service.createAdditionalTicketStep(ticket.getTicketId(), emptyCreate))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        ticket.setStatus(TicketStatus.INITIATED);
        CreateTicketStepRequest initiatedCreate = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId())
                .assigneeId(staff1.getUserId())
                .dependsOnStepIds(List.of(UUID.randomUUID()))
                .build();
        assertThatThrownBy(() -> service.createAdditionalTicketStep(ticket.getTicketId(), initiatedCreate))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
    }

    @Test
    @DisplayName("createAdditionalTicketStep_whenTicketResolvedWithOpenV50Report_throwsAcceptanceOpen")
    void createAdditionalTicketStep_whenTicketResolvedWithOpenV50Report_throwsAcceptanceOpen() {
        authenticateAs(managerA);
        ticket.setStatus(TicketStatus.RESOLVED);
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(acceptanceReportRepository.findByTicket_TicketIdAndIsDeletedFalseAndIsLockedFalse(ticket.getTicketId()))
                .thenReturn(List.of(AcceptanceReport.builder().reportId(UUID.randomUUID()).isLocked(false).build()));

        CreateTicketStepRequest req = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId())
                .assigneeId(staff1.getUserId())
                .build();

        assertThatThrownBy(() -> service.createAdditionalTicketStep(ticket.getTicketId(), req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TICKET_STEP_ACCEPTANCE_OPEN);
    }

    @Test
    @DisplayName("createAdditionalTicketStep_invalidPrerequisiteOrDependentStatus_throwsInvalidTargetStatus")
    void createAdditionalTicketStep_invalidPrerequisiteOrDependentStatus_throwsInvalidTargetStatus() {
        authenticateAs(managerA);
        TicketStep assignedPrereq = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.ASSIGNED).build();
        TicketStep resolvedStep = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.RESOLVED).build();
        TicketStep inProgressStep = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).status(AssignmentStatus.IN_PROGRESS).build();

        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(stepRepository.findById(stepDef1.getStepId())).thenReturn(Optional.of(stepDef1));
        stubManagedStaff(managerA, staff1, managedDept);
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(assignedPrereq, resolvedStep, inProgressStep));

        // Chặn tiền đề đã RESOLVED
        CreateTicketStepRequest badPrereq = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId()).assigneeId(staff1.getUserId())
                .dependsOnStepIds(List.of(resolvedStep.getId())).build();
        assertThatThrownBy(() -> service.createAdditionalTicketStep(ticket.getTicketId(), badPrereq))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS);

        // Chặn hậu đề đang IN_PROGRESS
        CreateTicketStepRequest badChild = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId()).assigneeId(staff1.getUserId())
                .dependsOnStepIds(List.of(assignedPrereq.getId()))
                .dependentStepIds(List.of(inProgressStep.getId())).build();
        assertThatThrownBy(() -> service.createAdditionalTicketStep(ticket.getTicketId(), badChild))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TICKET_STEP_INVALID_TARGET_STATUS);
    }

    @Test
    @DisplayName("updateAdditionalTicketStep_ownerChangesStepIdAssigneeAndDetachesChild_reclonesAndActivatesChild")
    void updateAdditionalTicketStep_ownerChangesStepIdAssigneeAndDetachesChild_reclonesAndActivatesChild() {
        authenticateAs(managerA);
        TicketStep rootStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .status(AssignmentStatus.IN_PROGRESS).dependsOn(new HashSet<>()).build();
        TicketStep additionalStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .assignee(staff1).createdByManager(managerA)
                .status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>(Set.of(rootStep))).build();
        TicketStep childStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef2)
                .assignee(staff2).status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(Set.of(additionalStep))).build();

        when(ticketStepRepository.findById(additionalStep.getId())).thenReturn(Optional.of(additionalStep));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(stepRepository.findById(stepDef2.getStepId())).thenReturn(Optional.of(stepDef2));
        stubManagedStaff(managerA, staff2, managedDept);
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(rootStep, additionalStep, childStep));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());
        when(ticketStepMapper.toTicketStepResponse(any())).thenReturn(TicketStepResponse.builder().id(additionalStep.getId()).build());

        UpdateTicketStepRequest req = UpdateTicketStepRequest.builder()
                .stepId(stepDef2.getStepId())
                .assigneeId(staff2.getUserId())
                .dependsOnStepIds(List.of(rootStep.getId()))
                .dependentStepIds(Collections.emptyList()) // Gỡ cạnh additionalStep -> childStep
                .build();

        service.updateAdditionalTicketStep(additionalStep.getId(), req);

        // Đổi stepId -> xóa sub-step cũ, kế thừa lại isPDF/isImage và re-clone mới
        assertThat(additionalStep.getIsPDF()).isFalse();
        assertThat(additionalStep.getIsImage()).isTrue();
        verify(ticketStepSubStepRepository).deleteByTicketStep_Id(additionalStep.getId());
        verify(ticketWorkflowEngine).cloneSubStepsForTicketSteps(List.of(additionalStep));
        // Đổi assignee -> sync availability cho cả 2 staff và gửi thông báo
        verify(staffAvailabilitySyncService).refreshAvailabilityOnStepFreed(staff1.getUserId());
        verify(staffAvailabilitySyncService, atLeastOnce()).markBusy(staff2.getUserId());
        verify(notificationService).notifyStepAssigned(additionalStep, managerA);
        // Gỡ cạnh tới childStep khi ticket đang IN_PROGRESS -> tự kích hoạt childStep sang IN_PROGRESS
        assertThat(childStep.getDependsOn()).isEmpty();
        assertThat(childStep.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("updateAndDelete_allowsAdminFlowAndOtherManagerSteps_blocksUnauthorizedLockedAndLastStep")
    void updateAndDelete_allowsAdminFlowAndOtherManagerSteps_blocksUnauthorizedLockedAndLastStep() {
        authenticateAs(managerA);
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));

        // 1. Sửa Anchor Step gốc của Admin (createdByManager = null, dependsOnStepIds = []) -> thành công
        TicketStep adminAnchorStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .assignee(staff1).createdByManager(null)
                .status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();
        TicketStep otherManagerStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef2)
                .assignee(staff2).createdByManager(managerB)
                .status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>(Set.of(adminAnchorStep))).build();

        when(ticketStepRepository.findById(adminAnchorStep.getId())).thenReturn(Optional.of(adminAnchorStep));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(adminAnchorStep, otherManagerStep));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any())).thenReturn(TicketStepResponse.builder().id(adminAnchorStep.getId()).build());

        TicketStepResponse anchorRes = service.updateAdditionalTicketStep(
                adminAnchorStep.getId(),
                UpdateTicketStepRequest.builder().dependsOnStepIds(Collections.emptyList()).notes("Cập nhật bước mở đầu").build()
        );
        assertThat(anchorRes.getId()).isEqualTo(adminAnchorStep.getId());
        assertThat(adminAnchorStep.getNotes()).isEqualTo("Cập nhật bước mở đầu");
        verify(managerDepartmentAccessValidator).validateTicketAccess(managerA, ticket);

        // 2. Xóa bước của Manager khác (khi còn > 1 bước active) -> thành công
        when(ticketStepRepository.findById(otherManagerStep.getId())).thenReturn(Optional.of(otherManagerStep));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());
        service.deleteTicketStep(otherManagerStep.getId());
        verify(ticketStepRepository).delete(otherManagerStep);

        // 3. Chặn xóa bước active duy nhất còn lại của ticket
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(adminAnchorStep));
        assertThatThrownBy(() -> service.deleteTicketStep(adminAnchorStep.getId()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_ERROR);

        // 4. Chặn khi bước đã RESOLVED hoặc đã có PDF APPROVED
        TicketStep resolvedStep = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerA).status(AssignmentStatus.RESOLVED).build();
        when(ticketStepRepository.findById(resolvedStep.getId())).thenReturn(Optional.of(resolvedStep));
        assertThatThrownBy(() -> service.deleteTicketStep(resolvedStep.getId()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.TICKET_STEP_STATUS_LOCKED);

        TicketStep approvedSubmissionStep = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).createdByManager(managerA).status(AssignmentStatus.IN_PROGRESS).build();
        when(ticketStepRepository.findById(approvedSubmissionStep.getId())).thenReturn(Optional.of(approvedSubmissionStep));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusAndIsDeletedFalse(
                approvedSubmissionStep.getId(), StepAcceptanceStatus.APPROVED)).thenReturn(true);
        assertThatThrownBy(() -> service.deleteTicketStep(approvedSubmissionStep.getId()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.TICKET_STEP_STATUS_LOCKED);

        // 5. Chặn 403 FORBIDDEN với Manager không có quyền truy cập ticket
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateTicketAccess(managerA, ticket);
        assertThatThrownBy(() -> service.updateAdditionalTicketStep(
                adminAnchorStep.getId(), UpdateTicketStepRequest.builder().notes("unauthorized").build()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);
        assertThatThrownBy(() -> service.deleteTicketStep(adminAnchorStep.getId()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("deleteTicketStep_bridgesParentToChildAndCleansDependencies")
    void deleteTicketStep_bridgesParentToChildAndCleansDependencies() {
        authenticateAs(managerA);
        TicketStep stepA = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).step(stepDef1).status(AssignmentStatus.IN_PROGRESS).dependsOn(new HashSet<>()).build();
        TicketStep middleAdditional = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .assignee(staff1).createdByManager(managerA)
                .status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>(Set.of(stepA))).build();
        TicketStep stepB = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef2)
                .assignee(staff2).status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(Set.of(middleAdditional))).build();

        when(ticketStepRepository.findById(middleAdditional.getId())).thenReturn(Optional.of(middleAdditional));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(stepA, middleAdditional, stepB));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        service.deleteTicketStep(middleAdditional.getId());

        // Nối bắc cầu A -> B và dọn sạch dependsOn của middleAdditional
        assertThat(stepB.getDependsOn()).containsExactly(stepA);
        assertThat(middleAdditional.getDependsOn()).isEmpty();
        verify(ticketStepRepository).delete(middleAdditional);
        verify(staffAvailabilitySyncService).refreshAvailabilityOnStepFreed(staff1.getUserId());
        verify(notificationService).createAndSendNotification(eq(ticket), eq(List.of(staff1)), anyString(), anyString());
    }

    @Test
    @DisplayName("deleteTicketStep_deletingLastIncompleteAdditionalStep_transitionsTicketBackToResolved")
    void deleteTicketStep_deletingLastIncompleteAdditionalStep_transitionsTicketBackToResolved() {
        authenticateAs(managerA);
        TicketStep completedAdminStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef1)
                .status(AssignmentStatus.COMPLETED).dependsOn(new HashSet<>()).build();
        TicketStep extraStep = TicketStep.builder()
                .id(UUID.randomUUID()).ticket(ticket).step(stepDef2)
                .assignee(staff1).createdByManager(managerA)
                .status(AssignmentStatus.ASSIGNED).dependsOn(new HashSet<>()).build();

        when(ticketStepRepository.findById(extraStep.getId())).thenReturn(Optional.of(extraStep));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicketTicketId(ticket.getTicketId())).thenReturn(List.of(completedAdminStep, extraStep));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        service.deleteTicketStep(extraStep.getId());

        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        verify(notificationService).notifySosTicketStatusChanged(ticket, TicketStatus.IN_PROGRESS, TicketStatus.RESOLVED);
    }

    @Test
    @DisplayName("createAdditionalTicketStep_staffOutsideManagedDepartment_throwsForbidden")
    void createAdditionalTicketStep_staffOutsideManagedDepartment_throwsForbidden() {
        authenticateAs(managerA);
        when(ticketRepository.findById(ticket.getTicketId())).thenReturn(Optional.of(ticket));
        when(ticketRepository.lockTicketRowById(ticket.getTicketId())).thenReturn(Optional.of(ticket.getTicketId()));
        when(stepRepository.findById(stepDef1.getStepId())).thenReturn(Optional.of(stepDef1));
        stubManagedStaff(managerA, outsideStaff, otherDept);

        CreateTicketStepRequest req = CreateTicketStepRequest.builder()
                .stepId(stepDef1.getStepId())
                .assigneeId(outsideStaff.getUserId())
                .build();

        assertThatThrownBy(() -> service.createAdditionalTicketStep(ticket.getTicketId(), req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }
}

