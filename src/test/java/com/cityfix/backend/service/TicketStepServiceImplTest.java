package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.TicketStepMapper;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.impl.TicketStepServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TicketStepServiceImplTest {

    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private com.cityfix.backend.repository.ResolutionEvidenceRepository resolutionEvidenceRepository;
    @Mock
    private TicketStepMapper ticketStepMapper;
    @Mock
    private com.cityfix.backend.mapper.EvidenceMapper evidenceMapper;
    @Mock
    private com.cityfix.backend.mapper.TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private com.cityfix.backend.repository.TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private TicketService ticketService;
    @Mock
    private TicketWorkflowEngine ticketWorkflowEngine;
    @Mock
    private NotificationService notificationService;
    @Mock
    private com.cityfix.backend.service.impl.ManagerDepartmentAccessValidator managerDepartmentAccessValidator;
    @Mock
    private StaffTicketQueueService staffTicketQueueService;
    @Mock
    private com.cityfix.backend.repository.TicketStepSubStepRepository ticketStepSubStepRepository;
    @Mock
    private com.cityfix.backend.repository.StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;
    @Mock
    private com.cityfix.backend.repository.UserDepartmentRepository userDepartmentRepository;
    @Mock
    private SecurityContext securityContext;

    @InjectMocks
    private TicketStepServiceImpl ticketStepService;

    private User managerUser;
    private User adminUser;
    private User staffUser;
    private User otherStaffUser;
    private Department department;
    private Department otherDepartment;
    private TicketStep step;
    private UUID stepId;

    @BeforeEach
    void setUp() {
        department = new Department();
        department.setDepartmentId(UUID.randomUUID());

        otherDepartment = new Department();
        otherDepartment.setDepartmentId(UUID.randomUUID());

        Role managerRole = new Role(UUID.randomUUID(), "MANAGER");
        Role adminRole = new Role(UUID.randomUUID(), "ADMIN");
        Role staffRole = new Role(UUID.randomUUID(), "STAFF");

        managerUser = new User();
        managerUser.setUserId(UUID.randomUUID());
        managerUser.setEmail("manager@cityfix.com");
        managerUser.setRole(managerRole);

        adminUser = new User();
        adminUser.setUserId(UUID.randomUUID());
        adminUser.setEmail("admin@cityfix.com");
        adminUser.setRole(adminRole);

        staffUser = new User();
        staffUser.setUserId(UUID.randomUUID());
        staffUser.setEmail("staff@cityfix.com");
        staffUser.setRole(staffRole);
        staffUser.setDepartment(department);

        otherStaffUser = new User();
        otherStaffUser.setUserId(UUID.randomUUID());
        otherStaffUser.setEmail("otherstaff@cityfix.com");
        otherStaffUser.setRole(staffRole);
        otherStaffUser.setDepartment(otherDepartment);

        stepId = UUID.randomUUID();
        step = new TicketStep();
        step.setId(stepId);
        step.setStatus(AssignmentStatus.ASSIGNED);
        step.setAssignee(staffUser);
    }

    private void mockCurrentUser(User user) {
        SecurityContextHolder.setContext(securityContext);
        when(securityContext.getAuthentication()).thenReturn(
                new UsernamePasswordAuthenticationToken(user.getEmail(), "password", Collections.emptyList())
        );
        when(userRepository.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenCurrentUserIsAssignee_success")
    void updateTicketStepStatus_whenCurrentUserIsAssignee_success() {
        mockCurrentUser(staffUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.findByIdWithAssigneeAndDepartment(stepId)).thenReturn(Optional.of(step));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketStepResponse mockResponse = TicketStepResponse.builder().id(stepId).status(AssignmentStatus.IN_PROGRESS).build();
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(mockResponse);

        TicketStepResponse response = ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS);

        assertThat(response).isNotNull();
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(step.getStartedAt()).isNotNull();
        assertThat(step.getUpdatedAt()).isNotNull();
        verify(notificationService).notifyStepStarted(step, staffUser);
    }

    @Test
    @DisplayName("updateTicketStepStatus_staffAttemptCompleted_throwsInvalidStatusTransition")
    void updateTicketStepStatus_staffAttemptCompleted_throwsInvalidStatusTransition() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.COMPLETED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        verify(ticketStepRepository, never()).save(any());
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_staffAttemptCancelled_throwsInvalidStatusTransition")
    void updateTicketStepStatus_staffAttemptCancelled_throwsInvalidStatusTransition() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.CANCELLED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_assignedDirectToResolved_throwsInvalidStatusTransition")
    void updateTicketStepStatus_assignedDirectToResolved_throwsInvalidStatusTransition() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.ASSIGNED);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        verify(ticketStepRepository, never()).save(any());
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolvedBackToInProgressByStaff_throwsInvalidStatusTransition")
    void updateTicketStepStatus_resolvedBackToInProgressByStaff_throwsInvalidStatusTransition() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.RESOLVED);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_withoutActivePdf_throwsStepAcceptancePdfRequired")
    void updateTicketStepStatus_resolved_withoutEvidence_throwsEvidenceRequired() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(true);
        step.setIsImage(false);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(stepId), anyCollection())).thenReturn(false);

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_PDF_REQUIRED);
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_withActivePdf_success")
    void updateTicketStepStatus_resolved_withEvidence_success() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(true);
        step.setIsImage(false);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(stepId), anyCollection())).thenReturn(true);
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketStepResponse mockResponse = TicketStepResponse.builder().id(stepId).status(AssignmentStatus.RESOLVED).build();
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(mockResponse);

        TicketStepResponse response = ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED);

        assertThat(response).isNotNull();
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        assertThat(step.getCompletedAt()).isNotNull();
        verify(ticketWorkflowEngine).handleStepCompletion(stepId);
        verify(resolutionEvidenceRepository, never()).existsByTicketStep_Id(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_whenBothFlagsFalseAndChecklistComplete_resolvesImmediately")
    void updateTicketStepStatus_resolved_whenBothFlagsFalse_resolvesImmediately() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(false);
        step.setIsImage(false);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)).thenReturn(false);
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TicketStepResponse mockResponse = TicketStepResponse.builder().id(stepId).status(AssignmentStatus.RESOLVED).build();
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(mockResponse);

        TicketStepResponse response = ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED);

        assertThat(response).isNotNull();
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        verify(stepAcceptanceSubmissionRepository, never()).existsByTicketStep_IdAndStatusInAndIsDeletedFalse(any(), anyCollection());
        verify(resolutionEvidenceRepository, never()).existsByTicketStep_Id(any());
        verify(ticketWorkflowEngine).handleStepCompletion(stepId);
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_whenBothFlagsFalseButChecklistIncomplete_throwsSubStepsIncomplete")
    void updateTicketStepStatus_resolved_whenBothFlagsFalseButChecklistIncomplete_throwsSubStepsIncomplete() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(false);
        step.setIsImage(false);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)).thenReturn(true);

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_whenIsImageTrueWithoutEvidence_throwsEvidenceRequired")
    void updateTicketStepStatus_resolved_whenIsImageTrueWithoutEvidence_throwsEvidenceRequired() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(false);
        step.setIsImage(true);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(resolutionEvidenceRepository.existsByTicketStep_Id(stepId)).thenReturn(false);

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.EVIDENCE_REQUIRED);
        verify(stepAcceptanceSubmissionRepository, never()).existsByTicketStep_IdAndStatusInAndIsDeletedFalse(any(), anyCollection());
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_whenIsImageTrueWithEvidence_resolvesWithoutPdf")
    void updateTicketStepStatus_resolved_whenIsImageTrueWithEvidence_resolvesWithoutPdf() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(false);
        step.setIsImage(true);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(resolutionEvidenceRepository.existsByTicketStep_Id(stepId)).thenReturn(true);
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class)))
                .thenReturn(TicketStepResponse.builder().id(stepId).status(AssignmentStatus.RESOLVED).build());

        TicketStepResponse response = ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED);

        assertThat(response).isNotNull();
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        verify(stepAcceptanceSubmissionRepository, never()).existsByTicketStep_IdAndStatusInAndIsDeletedFalse(any(), anyCollection());
        verify(ticketWorkflowEngine).handleStepCompletion(stepId);
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolved_whenBothFlagsTrue_requiresBothPdfAndEvidence")
    void updateTicketStepStatus_resolved_whenBothFlagsTrue_requiresBothPdfAndEvidence() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(true);
        step.setIsImage(true);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(stepId), anyCollection())).thenReturn(true);
        when(resolutionEvidenceRepository.existsByTicketStep_Id(stepId)).thenReturn(false);

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.EVIDENCE_REQUIRED);

        when(resolutionEvidenceRepository.existsByTicketStep_Id(stepId)).thenReturn(true);
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class)))
                .thenReturn(TicketStepResponse.builder().id(stepId).status(AssignmentStatus.RESOLVED).build());

        TicketStepResponse response = ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED);
        assertThat(response).isNotNull();
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenCurrentUserIsNotAssignee_throwsForbidden")
    void updateTicketStepStatus_whenCurrentUserIsNotAssignee_throwsForbidden() {
        User colleagueStaff = new User();
        colleagueStaff.setUserId(UUID.randomUUID());
        colleagueStaff.setEmail("colleague@cityfix.com");
        colleagueStaff.setRole(new Role(UUID.randomUUID(), "STAFF"));
        colleagueStaff.setDepartment(department); // same department, but not assignee

        mockCurrentUser(colleagueStaff);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenAssigneeIsNull_throwsForbidden")
    void updateTicketStepStatus_whenAssigneeIsNull_throwsForbidden() {
        mockCurrentUser(staffUser);
        step.setAssignee(null);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenManager_throwsForbidden")
    void updateTicketStepStatus_whenManager_throwsForbidden() {
        mockCurrentUser(managerUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenAdmin_throwsForbidden")
    void updateTicketStepStatus_whenAdmin_throwsForbidden() {
        mockCurrentUser(adminUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenPrerequisiteIncomplete_throwsStepPrerequisitesNotMet")
    void updateTicketStepStatus_whenPrerequisiteIncomplete_throwsStepPrerequisitesNotMet() {
        mockCurrentUser(staffUser);
        TicketStep prereq = new TicketStep();
        prereq.setId(UUID.randomUUID());
        prereq.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setDependsOn(java.util.Set.of(prereq));

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_recalculatesTicketDeadline")
    void updateTicketStepStatus_recalculatesTicketDeadline() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setIsPDF(true);

        Ticket ticket = new Ticket();
        ticket.setTicketId(UUID.randomUUID());
        ticket.setSubCategories(List.of(new TicketSubCategory(), new TicketSubCategory()));
        step.setTicket(ticket);
        java.time.LocalDateTime expectedDeadline = java.time.LocalDateTime.now().plusHours(48);

        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(stepId), anyCollection())).thenReturn(true);
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketService.calculateTicketDeadline(ticket)).thenReturn(expectedDeadline);

        TicketStepResponse mockResponse = TicketStepResponse.builder().id(stepId).status(AssignmentStatus.RESOLVED).build();
        when(ticketStepMapper.toTicketStepResponse(any(TicketStep.class))).thenReturn(mockResponse);

        ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED);

        verify(ticketService).calculateTicketDeadline(ticket);
        verify(ticketRepository).save(ticket);
        assertThat(ticket.getDeadline()).isEqualTo(expectedDeadline);
    }

    @Test
    @DisplayName("getTicketStepsByTicketId_success")
    void getTicketStepsByTicketId_success() {
        UUID ticketId = UUID.randomUUID();
        when(ticketRepository.existsById(ticketId)).thenReturn(true);
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId)).thenReturn(List.of(step));

        TicketStepResponse mockResponse = TicketStepResponse.builder().id(stepId).build();
        when(ticketStepMapper.toTicketStepResponseList(List.of(step))).thenReturn(List.of(mockResponse));

        List<TicketStepResponse> result = ticketStepService.getTicketStepsByTicketId(ticketId);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getId()).isEqualTo(stepId);
    }

    @Test
    @DisplayName("getTicketStepsByTicketId_sortsByStepNumberAscending")
    void getTicketStepsByTicketId_sortsByStepNumberAscending() {
        UUID ticketId = UUID.randomUUID();
        TicketStep step2 = TicketStep.builder().id(UUID.randomUUID()).stepNumber(2).build();
        TicketStep step1 = TicketStep.builder().id(UUID.randomUUID()).stepNumber(1).build();
        TicketStepResponse res1 = TicketStepResponse.builder().id(step1.getId()).stepNumber(1).build();
        TicketStepResponse res2 = TicketStepResponse.builder().id(step2.getId()).stepNumber(2).build();

        when(ticketRepository.existsById(ticketId)).thenReturn(true);
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId)).thenReturn(List.of(step2, step1));
        when(ticketStepMapper.toTicketStepResponseList(List.of(step1, step2))).thenReturn(List.of(res1, res2));

        List<TicketStepResponse> result = ticketStepService.getTicketStepsByTicketId(ticketId);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getStepNumber()).isEqualTo(1);
        assertThat(result.get(1).getStepNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("getTicketStepsByTicketId_zeroSteps_returnsEmptyList")
    void getTicketStepsByTicketId_zeroSteps_returnsEmptyList() {
        UUID ticketId = UUID.randomUUID();
        when(ticketRepository.existsById(ticketId)).thenReturn(true);
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId)).thenReturn(Collections.emptyList());
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(Collections.emptyList());
        when(ticketStepMapper.toTicketStepResponseList(Collections.emptyList())).thenReturn(Collections.emptyList());

        List<TicketStepResponse> result = ticketStepService.getTicketStepsByTicketId(ticketId);

        assertThat(result).isNotNull().isEmpty();
    }

    @Test
    @DisplayName("getTicketStepsByTicketId_ticketNotFound_throwsAppException")
    void getTicketStepsByTicketId_ticketNotFound_throwsAppException() {
        UUID ticketId = UUID.randomUUID();
        when(ticketRepository.existsById(ticketId)).thenReturn(false);

        assertThatThrownBy(() -> ticketStepService.getTicketStepsByTicketId(ticketId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_NOT_FOUND);
    }

    @Test
    @DisplayName("deleteTicketStep_whenCurrentUserIsManager_success")
    void deleteTicketStep_whenCurrentUserIsManager_success() {
        mockCurrentUser(managerUser);
        Ticket managedTicket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .status(com.cityfix.backend.model.enums.TicketStatus.IN_PROGRESS)
                .build();
        step.setTicket(managedTicket);
        step.setCreatedByManager(null); // Cho phép xóa cả bước gốc của Admin thuộc ticket quản lý
        step.setStatus(AssignmentStatus.ASSIGNED);
        TicketStep otherActiveStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(managedTicket)
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(new java.util.HashSet<>())
                .build();
        when(ticketRepository.lockTicketRowById(managedTicket.getTicketId())).thenReturn(Optional.of(managedTicket.getTicketId()));
        when(ticketRepository.findById(managedTicket.getTicketId())).thenReturn(Optional.of(managedTicket));
        when(ticketStepRepository.findByTicketTicketId(managedTicket.getTicketId())).thenReturn(List.of(step, otherActiveStep));
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        ticketStepService.deleteTicketStep(stepId);

        verify(managerDepartmentAccessValidator).validateTicketAccess(managerUser, managedTicket);
        verify(ticketStepRepository).delete(step);
    }

    @Test
    @DisplayName("deleteTicketStep_whenTicketOutsideManagerDepartment_throwsForbidden")
    void deleteTicketStep_whenTicketOutsideManagerDepartment_throwsForbidden() {
        mockCurrentUser(managerUser);
        Ticket managedTicket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .status(com.cityfix.backend.model.enums.TicketStatus.IN_PROGRESS)
                .build();
        step.setTicket(managedTicket);
        step.setCreatedByManager(managerUser);
        step.setStatus(AssignmentStatus.ASSIGNED);
        when(ticketRepository.lockTicketRowById(managedTicket.getTicketId())).thenReturn(Optional.of(managedTicket.getTicketId()));
        when(ticketRepository.findById(managedTicket.getTicketId())).thenReturn(Optional.of(managedTicket));
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        doThrow(new AppException(ErrorCode.FORBIDDEN))
                .when(managerDepartmentAccessValidator).validateTicketAccess(managerUser, managedTicket);

        assertThatThrownBy(() -> ticketStepService.deleteTicketStep(stepId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).delete(any());
    }

    @Test
    @DisplayName("deleteTicketStep_whenCurrentUserIsNotManager_throwsForbidden")
    void deleteTicketStep_whenCurrentUserIsNotManager_throwsForbidden() {
        mockCurrentUser(staffUser);

        assertThatThrownBy(() -> ticketStepService.deleteTicketStep(stepId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).delete(any());
    }

    @Test
    @DisplayName("deleteTicketStep_stepNotFound_throwsAppException")
    void deleteTicketStep_stepNotFound_throwsAppException() {
        mockCurrentUser(managerUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> ticketStepService.deleteTicketStep(stepId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("deleteTicketStep_whenCurrentUserIsAdmin_throwsForbidden")
    void deleteTicketStep_whenCurrentUserIsAdmin_throwsForbidden() {
        mockCurrentUser(adminUser);

        assertThatThrownBy(() -> ticketStepService.deleteTicketStep(stepId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepRepository, never()).delete(any());
    }

    @Test
    @DisplayName("cascadeCancelTicketSteps_cancelsActiveStepsAndSetsTimestamps")
    void cascadeCancelTicketSteps_cancelsActiveStepsAndSetsTimestamps() {
        UUID ticketId = UUID.randomUUID();
        TicketStep openStep = new TicketStep();
        openStep.setId(UUID.randomUUID());
        openStep.setStatus(AssignmentStatus.ASSIGNED);

        TicketStep inProgressStep = new TicketStep();
        inProgressStep.setId(UUID.randomUUID());
        inProgressStep.setStatus(AssignmentStatus.IN_PROGRESS);

        TicketStep alreadyCancelledStep = new TicketStep();
        alreadyCancelledStep.setId(UUID.randomUUID());
        alreadyCancelledStep.setStatus(AssignmentStatus.CANCELLED);

        when(ticketStepRepository.findByTicketTicketId(ticketId))
                .thenReturn(List.of(openStep, inProgressStep, alreadyCancelledStep));

        ticketStepService.cascadeCancelTicketSteps(ticketId);

        assertThat(openStep.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(openStep.getCompletedAt()).isNotNull();
        assertThat(inProgressStep.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(inProgressStep.getCompletedAt()).isNotNull();

        verify(ticketStepRepository).saveAll(argThat(iterable -> {
            List<TicketStep> saved = (List<TicketStep>) iterable;
            return saved.size() == 2;
        }));
    }

    @Test
    @DisplayName("cascadeCancelTicketSteps_allThreeStepsActive_cancelsAllThreeInBatch")
    void cascadeCancelTicketSteps_allThreeStepsActive_cancelsAllThreeInBatch() {
        UUID ticketId = UUID.randomUUID();
        TicketStep s1 = TicketStep.builder().id(UUID.randomUUID()).status(AssignmentStatus.ASSIGNED).build();
        TicketStep s2 = TicketStep.builder().id(UUID.randomUUID()).status(AssignmentStatus.IN_PROGRESS).build();
        TicketStep s3 = TicketStep.builder().id(UUID.randomUUID()).status(AssignmentStatus.ASSIGNED).build();

        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(List.of(s1, s2, s3));

        ticketStepService.cascadeCancelTicketSteps(ticketId);

        assertThat(s1.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(s2.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(s3.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        verify(ticketStepRepository).saveAll(argThat(iterable -> ((List<TicketStep>) iterable).size() == 3));
    }

    @Test
    @DisplayName("cascadeCancelTicketSteps_emptyStepList_doesNotCallSaveAll")
    void cascadeCancelTicketSteps_emptyStepList_doesNotCallSaveAll() {
        UUID ticketId = UUID.randomUUID();
        when(ticketStepRepository.findByTicketTicketId(ticketId)).thenReturn(Collections.emptyList());

        ticketStepService.cascadeCancelTicketSteps(ticketId);

        verify(ticketStepRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("submitEvidence_whenCurrentUserIsAssignee_success")
    void submitEvidence_whenCurrentUserIsAssignee_success() {
        mockCurrentUser(staffUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        org.springframework.web.multipart.MultipartFile file = mock(org.springframework.web.multipart.MultipartFile.class);
        List<org.springframework.web.multipart.MultipartFile> files = List.of(file);
        com.cityfix.backend.model.dto.response.ImageUploadResponse uploadRes =
                com.cityfix.backend.model.dto.response.ImageUploadResponse.builder().secureUrl("https://image.url/pic.jpg").build();
        when(ticketService.uploadImage(files, "cityfix/evidences")).thenReturn(List.of(uploadRes));

        ResolutionEvidence evidence = ResolutionEvidence.builder()
                .evidenceId(UUID.randomUUID())
                .ticketStep(step)
                .staff(staffUser)
                .imageUrl("https://image.url/pic.jpg")
                .resolutionNote("Đã xử lý xong")
                .build();
        when(evidenceMapper.toResolutionEvidence(eq(step), eq(staffUser), eq("https://image.url/pic.jpg"), eq("Đã xử lý xong")))
                .thenReturn(evidence);
        when(resolutionEvidenceRepository.saveAll(anyList())).thenReturn(List.of(evidence));

        com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse evidenceRes =
                com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse.builder()
                        .evidenceId(evidence.getEvidenceId())
                        .imageUrl("https://image.url/pic.jpg")
                        .resolutionNote("Đã xử lý xong")
                        .build();
        when(evidenceMapper.toResponseList(List.of(evidence))).thenReturn(List.of(evidenceRes));

        List<com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse> result =
                ticketStepService.submitEvidence(stepId, files, "Đã xử lý xong");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getImageUrl()).isEqualTo("https://image.url/pic.jpg");
        verify(resolutionEvidenceRepository).saveAll(anyList());
    }

    @Test
    @DisplayName("submitEvidence_whenCurrentUserIsNotAssignee_throwsForbidden")
    void submitEvidence_whenCurrentUserIsNotAssignee_throwsForbidden() {
        mockCurrentUser(otherStaffUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        org.springframework.web.multipart.MultipartFile file = mock(org.springframework.web.multipart.MultipartFile.class);
        List<org.springframework.web.multipart.MultipartFile> files = List.of(file);

        assertThatThrownBy(() -> ticketStepService.submitEvidence(stepId, files, "Ghi chú"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketService, never()).uploadImage(any(), any());
        verify(resolutionEvidenceRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("uploadEvidences_stepNotFound_throwsStepNotFound")
    void uploadEvidences_stepNotFound_throwsStepNotFound() {
        UUID unknownStepId = UUID.randomUUID();
        when(ticketStepRepository.findById(unknownStepId)).thenReturn(Optional.empty());

        org.springframework.web.multipart.MultipartFile file = mock(org.springframework.web.multipart.MultipartFile.class);

        assertThatThrownBy(() -> ticketStepService.uploadEvidences(unknownStepId, List.of(file), "Note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);

        verify(ticketService, never()).uploadImage(any(), any());
    }

    @Test
    @DisplayName("uploadEvidences_emptyOrNullFilesList_throwsInvalidFileFormat")
    void uploadEvidences_emptyOrNullFilesList_throwsInvalidFileFormat() {
        mockCurrentUser(staffUser);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketService.uploadImage(Collections.emptyList(), "cityfix/evidences"))
                .thenThrow(new AppException(ErrorCode.INVALID_FILE_FORMAT));

        assertThatThrownBy(() -> ticketStepService.uploadEvidences(stepId, Collections.emptyList(), "Note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_FILE_FORMAT);

        verify(resolutionEvidenceRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("uploadEvidences_whenStepDeadlineExceeded_throwsStepDeadlineExceeded")
    void uploadEvidences_whenStepDeadlineExceeded_throwsStepDeadlineExceeded() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setDeadline(java.time.LocalDateTime.now().minusMinutes(1));
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        org.springframework.web.multipart.MultipartFile file = mock(org.springframework.web.multipart.MultipartFile.class);

        assertThatThrownBy(() -> ticketStepService.uploadEvidences(stepId, List.of(file), "Note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_DEADLINE_EXCEEDED);

        verify(ticketService, never()).uploadImage(any(), any());
        verify(resolutionEvidenceRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_whenStepDeadlineExceeded_throwsStepDeadlineExceeded")
    void updateTicketStepStatus_whenStepDeadlineExceeded_throwsStepDeadlineExceeded() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        step.setDeadline(java.time.LocalDateTime.now().minusMinutes(1));
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_DEADLINE_EXCEEDED);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStepStatus_resolvedWithIncompleteSubSteps_throwsSubStepsIncomplete")
    void updateTicketStepStatus_resolvedWithIncompleteSubSteps_throwsSubStepsIncomplete() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(stepId)).thenReturn(true);

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.RESOLVED))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);

        verify(ticketStepRepository, never()).save(any());
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
    }

    @Test
    @DisplayName("updateSubStepCompletion_assigneeChecksTrue_setsCompletedTimestampAndUser")
    void updateSubStepCompletion_assigneeChecksTrue_setsCompletedTimestampAndUser() {
        mockCurrentUser(staffUser);
        staffUser.setFullName("Đội Xử Lý A");
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        UUID subStepId = UUID.randomUUID();
        TicketStepSubStep subStep = TicketStepSubStep.builder()
                .id(subStepId)
                .ticketStep(step)
                .title("Đặt rào chắn an toàn")
                .orderIndex(1)
                .isCompleted(false)
                .build();

        when(ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)).thenReturn(Optional.of(subStep));
        when(ticketStepSubStepRepository.save(any(TicketStepSubStep.class))).thenAnswer(inv -> inv.getArgument(0));

        com.cityfix.backend.model.dto.response.TicketStepSubStepResponse response = ticketStepService.updateSubStepCompletion(
                stepId,
                subStepId,
                com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest.builder().isCompleted(true).build()
        );

        assertThat(response.isCompleted()).isTrue();
        assertThat(response.getCompletedAt()).isNotNull();
        assertThat(response.getCompletedById()).isEqualTo(staffUser.getUserId());
        assertThat(response.getCompletedByName()).isEqualTo("Đội Xử Lý A");
        verify(ticketStepSubStepRepository).save(subStep);
    }

    @Test
    @DisplayName("updateSubStepCompletion_assigneeUnchecksFalse_clearsCompletedTimestampAndUser")
    void updateSubStepCompletion_assigneeUnchecksFalse_clearsCompletedTimestampAndUser() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        UUID subStepId = UUID.randomUUID();
        TicketStepSubStep subStep = TicketStepSubStep.builder()
                .id(subStepId)
                .ticketStep(step)
                .title("Đặt rào chắn an toàn")
                .orderIndex(1)
                .isCompleted(true)
                .completedAt(java.time.LocalDateTime.now().minusMinutes(5))
                .completedBy(staffUser)
                .build();

        when(ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)).thenReturn(Optional.of(subStep));
        when(ticketStepSubStepRepository.save(any(TicketStepSubStep.class))).thenAnswer(inv -> inv.getArgument(0));

        com.cityfix.backend.model.dto.response.TicketStepSubStepResponse response = ticketStepService.updateSubStepCompletion(
                stepId,
                subStepId,
                com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest.builder().isCompleted(false).build()
        );

        assertThat(response.isCompleted()).isFalse();
        assertThat(response.getCompletedAt()).isNull();
        assertThat(response.getCompletedById()).isNull();
    }

    @Test
    @DisplayName("updateSubStepCompletion_otherStaffNotAssignee_throwsForbidden")
    void updateSubStepCompletion_otherStaffNotAssignee_throwsForbidden() {
        mockCurrentUser(otherStaffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        UUID subStepId = UUID.randomUUID();
        TicketStepSubStep subStep = TicketStepSubStep.builder()
                .id(subStepId)
                .ticketStep(step)
                .title("Đặt rào chắn an toàn")
                .orderIndex(1)
                .build();

        when(ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)).thenReturn(Optional.of(subStep));

        assertThatThrownBy(() -> ticketStepService.updateSubStepCompletion(
                stepId,
                subStepId,
                com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest.builder().isCompleted(true).build()
        ))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(ticketStepSubStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateSubStepCompletion_subStepBelongsToDifferentStep_throwsNotFound")
    void updateSubStepCompletion_subStepBelongsToDifferentStep_throwsNotFound() {
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        UUID subStepId = UUID.randomUUID();
        TicketStepSubStep subStep = TicketStepSubStep.builder()
                .id(subStepId)
                .ticketStep(step)
                .title("Đặt rào chắn an toàn")
                .orderIndex(1)
                .build();

        when(ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)).thenReturn(Optional.of(subStep));

        assertThatThrownBy(() -> ticketStepService.updateSubStepCompletion(
                UUID.randomUUID(),
                subStepId,
                com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest.builder().isCompleted(true).build()
        ))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_STEP_SUB_STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("updateSubStepCompletion_parentStepNotInProgress_throwsInvalidStatusTransition")
    void updateSubStepCompletion_parentStepNotInProgress_throwsInvalidStatusTransition() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.ASSIGNED);
        UUID subStepId = UUID.randomUUID();
        TicketStepSubStep subStep = TicketStepSubStep.builder()
                .id(subStepId)
                .ticketStep(step)
                .title("Đặt rào chắn an toàn")
                .orderIndex(1)
                .build();

        when(ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)).thenReturn(Optional.of(subStep));

        assertThatThrownBy(() -> ticketStepService.updateSubStepCompletion(
                stepId,
                subStepId,
                com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest.builder().isCompleted(true).build()
        ))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
    }

    @Test
    @DisplayName("getSubStepsByTicketStepId_assigneeAllowed_otherDepartmentStaffForbidden")
    void getSubStepsByTicketStepId_assigneeAllowed_otherDepartmentStaffForbidden() {
        mockCurrentUser(staffUser);
        TicketStepSubStep ss1 = TicketStepSubStep.builder().id(UUID.randomUUID()).ticketStep(step).title("Mục 1").orderIndex(1).build();
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(ticketStepSubStepRepository.findByTicketStepIdOrderByOrderIndexAscCreatedAtAsc(stepId)).thenReturn(List.of(ss1));

        List<com.cityfix.backend.model.dto.response.TicketStepSubStepResponse> result =
                ticketStepService.getSubStepsByTicketStepId(stepId);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTitle()).isEqualTo("Mục 1");

        // Staff thuộc phòng ban khác bị chặn 403
        mockCurrentUser(otherStaffUser);
        when(userDepartmentRepository.findDepartmentsByUserId(otherStaffUser.getUserId())).thenReturn(List.of(otherDepartment));
        when(userDepartmentRepository.findDepartmentsByUserId(staffUser.getUserId())).thenReturn(List.of(department));

        assertThatThrownBy(() -> ticketStepService.getSubStepsByTicketStepId(stepId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateSubStepCompletion_withRoleStaffPrefix_succeeds")
    void updateSubStepCompletion_withRoleStaffPrefix_succeeds() {
        staffUser.setRole(new Role(UUID.randomUUID(), " ROLE_STAFF "));
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.IN_PROGRESS);
        UUID subStepId = UUID.randomUUID();
        TicketStepSubStep subStep = TicketStepSubStep.builder()
                .id(subStepId)
                .ticketStep(step)
                .title("Kiểm tra an toàn")
                .orderIndex(1)
                .isCompleted(false)
                .build();

        when(ticketStepSubStepRepository.findByIdWithTicketStepAndAssignee(subStepId)).thenReturn(Optional.of(subStep));
        when(ticketStepSubStepRepository.save(any(TicketStepSubStep.class))).thenAnswer(inv -> inv.getArgument(0));

        com.cityfix.backend.model.dto.response.TicketStepSubStepResponse response = ticketStepService.updateSubStepCompletion(
                stepId,
                subStepId,
                com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest.builder().isCompleted(true).build()
        );

        assertThat(response.isCompleted()).isTrue();
        assertThat(response.getCompletedById()).isEqualTo(staffUser.getUserId());
    }

    @Test
    @DisplayName("updateTicketStepStatus_toInProgressWhenNotAtQueueHead_throwsTicketNotAtQueueHead")
    void updateTicketStepStatus_toInProgressWhenNotAtQueueHead_throwsTicketNotAtQueueHead() {
        mockCurrentUser(staffUser);
        step.setStatus(AssignmentStatus.ASSIGNED);
        when(ticketStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        doThrow(new AppException(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD))
                .when(staffTicketQueueService).validateStepAtQueueHead(staffUser.getUserId(), step);

        assertThatThrownBy(() -> ticketStepService.updateTicketStepStatus(stepId, AssignmentStatus.IN_PROGRESS))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD);

        verify(ticketStepRepository, never()).save(any());
    }
}
