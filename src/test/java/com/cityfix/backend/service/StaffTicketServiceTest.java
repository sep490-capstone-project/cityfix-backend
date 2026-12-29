package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.EvidenceMapper;
import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.mapper.TicketMapper;
import com.cityfix.backend.model.dto.request.UpdateStaffTicketStatusRequest;
import com.cityfix.backend.model.dto.response.ImageUploadResponse;
import com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.impl.StaffTicketServiceImpl;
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
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class StaffTicketServiceTest {

    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private ResolutionEvidenceRepository resolutionEvidenceRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserDepartmentRepository userDepartmentRepository;
    @Mock
    private TicketMapper ticketMapper;
    @Mock
    private com.cityfix.backend.mapper.TicketStepMapper ticketStepMapper;
    @Mock
    private TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private EvidenceMapper evidenceMapper;
    @Mock
    private TicketService ticketService;
    @Mock
    private EmailService emailService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private com.cityfix.backend.service.TicketWorkflowEngine ticketWorkflowEngine;
    @Mock
    private com.cityfix.backend.service.StaffAvailabilitySyncService staffAvailabilitySyncService;
    @Mock
    private com.cityfix.backend.service.StaffTicketQueueService staffTicketQueueService;
    @Mock
    private TicketStepSubStepRepository ticketStepSubStepRepository;
    @Mock
    private StepAcceptanceSubmissionRepository stepAcceptanceSubmissionRepository;
    @Mock
    private SecurityContext securityContext;

    @InjectMocks
    private StaffTicketServiceImpl staffTicketService;

    private User staffUser;
    private Department department;
    private Ticket ticket;
    private UUID ticketId;

    @BeforeEach
    void setUp() {
        department = new Department();
        department.setDepartmentId(UUID.randomUUID());

        Role staffRole = new Role(UUID.randomUUID(), "STAFF");

        staffUser = new User();
        staffUser.setUserId(UUID.randomUUID());
        staffUser.setEmail("staff@cityfix.com");
        staffUser.setRole(staffRole);
        staffUser.setDepartment(department);

        ticketId = UUID.randomUUID();
        ticket = new Ticket();
        ticket.setTicketId(ticketId);
        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket.setSteps(new ArrayList<>());
        
        User reporter = new User();
        reporter.setUserId(UUID.randomUUID());
        reporter.setEmail("reporter@cityfix.com");
        ticket.setUser(reporter);
    }

    private void setupSecurityContext() {
        SecurityContextHolder.setContext(securityContext);
        when(securityContext.getAuthentication()).thenReturn(
                new UsernamePasswordAuthenticationToken(staffUser.getEmail(), "password", Collections.emptyList())
        );
        when(userRepository.findByEmail(staffUser.getEmail())).thenReturn(Optional.of(staffUser));
    }

    private void setupActiveAssignment() {
        TicketStep step = new TicketStep();
        step.setId(UUID.randomUUID());
        step.setStatus(AssignmentStatus.ASSIGNED);
        step.setAssignee(staffUser);
        step.setTicket(ticket);
        ticket.getSteps().add(step);
        lenient().when(ticketStepRepository.findByTicketTicketIdAndStatusInOrderByCreatedAtAsc(any(), any()))
                .thenReturn(List.of(step));
        lenient().when(ticketStepRepository.findByTicketTicketIdAndStatusIn(any(), any()))
                .thenReturn(List.of(step));
    }

    @Test
    @DisplayName("updateTicketStatus_in_progress_success")
    void updateTicketStatus_in_progress_success() {
        setupSecurityContext();
        setupActiveAssignment();

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest("bắt đầu");

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenReturn(ticket);

        TicketResponse mockResponse = TicketResponse.builder().build();
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(mockResponse);

        TicketResponse response = staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, request);

        assertThat(response).isNotNull();
        verify(ticketHistoryRepository).save(any());
        verify(ticketRepository).save(any());
        verify(notificationService).notifyStepStarted(any(TicketStep.class), eq(staffUser));
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("updateTicketStatus_forbidden")
    void updateTicketStatus_forbidden() {
        setupSecurityContext();

        // No active assignment matching the staff's department
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStatus_completed_without_acceptance_pdf_throws_exception")
    void updateTicketStatus_completed_missing_evidence() {
        setupSecurityContext();
        setupActiveAssignment();

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        TicketStep activeStep = ticket.getSteps().get(0);
        activeStep.setIsPDF(true);
        UUID stepId = activeStep.getId();
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(stepId), anyCollection())).thenReturn(false);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.COMPLETED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_ACCEPTANCE_PDF_REQUIRED);
    }

    @Test
    @DisplayName("updateTicketStatus_directComplete_whenIsImageTrueAndMissingEvidence_throwsEvidenceRequired")
    void updateTicketStatus_directComplete_whenIsImageTrueAndMissingEvidence_throwsEvidenceRequired() {
        setupSecurityContext();
        setupActiveAssignment();

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        TicketStep activeStep = ticket.getSteps().get(0);
        activeStep.setIsPDF(false);
        activeStep.setIsImage(true);
        UUID stepId = activeStep.getId();
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(resolutionEvidenceRepository.existsByTicketStep_Id(stepId)).thenReturn(false);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.COMPLETED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.EVIDENCE_REQUIRED);
    }

    @Test
    @DisplayName("updateTicketStatus_completed_with_evidence_success")
    void updateTicketStatus_completed_with_evidence_success() {
        setupSecurityContext();
        setupActiveAssignment();

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.getSteps().get(0).setStatus(AssignmentStatus.RESOLVED);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenReturn(ticket);
        
        TicketResponse mockResponse = TicketResponse.builder().status(TicketStatus.COMPLETED).build();
        when(ticketMapper.toTicketResponse(any())).thenReturn(mockResponse);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        staffTicketService.updateTicketStatus(ticketId, TicketStatus.COMPLETED, request);

        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.COMPLETED);
        verify(ticketHistoryRepository).save(any());
    }

    @Test
    @DisplayName("updateTicketStatus_invalid_transition_throws_exception")
    void updateTicketStatus_invalid_transition() {
        setupSecurityContext();
        setupActiveAssignment();

        // Current status is ASSIGNED, trying to jump to COMPLETED
        ticket.setStatus(TicketStatus.ASSIGNED);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.COMPLETED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
    }


    @Test
    @DisplayName("updateTicketStatus_stepOfDifferentDepartment_throwsFORBIDDEN")
    void updateTicketStatus_stepOfDifferentDepartment_throwsFORBIDDEN() {
        setupSecurityContext();

        Department otherDept = new Department();
        otherDept.setDepartmentId(UUID.randomUUID());

        User otherStaff = new User();
        otherStaff.setUserId(UUID.randomUUID());
        otherStaff.setDepartment(otherDept);

        TicketStep otherStep = new TicketStep();
        otherStep.setId(UUID.randomUUID());
        otherStep.setStatus(AssignmentStatus.ASSIGNED);
        otherStep.setAssignee(otherStaff);

        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket.setSteps(new ArrayList<>(List.of(otherStep)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(otherStep.getId());

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("updateTicketStatus_noStepInStaffDepartment_throwsFORBIDDEN")
    void updateTicketStatus_noStepInStaffDepartment_throwsFORBIDDEN() {
        setupSecurityContext();

        Department otherDept = new Department();
        otherDept.setDepartmentId(UUID.randomUUID());

        User otherStaff = new User();
        otherStaff.setUserId(UUID.randomUUID());
        otherStaff.setDepartment(otherDept);

        TicketStep otherStep = new TicketStep();
        otherStep.setId(UUID.randomUUID());
        otherStep.setStatus(AssignmentStatus.ASSIGNED);
        otherStep.setAssignee(otherStaff);

        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket.setSteps(new ArrayList<>(List.of(otherStep)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("resolveStep_midWorkflow_ticketRemainsInProgress")
    void resolveStep_midWorkflow_ticketRemainsInProgress() {
        setupSecurityContext();

        TicketStep step1 = new TicketStep();
        step1.setId(UUID.randomUUID());
        step1.setStatus(AssignmentStatus.IN_PROGRESS);
        step1.setIsPDF(true);
        step1.setAssignee(staffUser);
        step1.setTicket(ticket);

        Department otherDept = new Department();
        otherDept.setDepartmentId(UUID.randomUUID());
        User otherStaff = new User();
        otherStaff.setUserId(UUID.randomUUID());
        otherStaff.setDepartment(otherDept);

        TicketStep step2 = new TicketStep();
        step2.setId(UUID.randomUUID());
        step2.setStatus(AssignmentStatus.ASSIGNED);
        step2.setAssignee(otherStaff);
        step2.setTicket(ticket);

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(step1, step2)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(step1.getId()), anyCollection())).thenReturn(true);
        doAnswer(inv -> {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
            return null;
        }).when(ticketWorkflowEngine).handleStepCompletion(step1.getId());

        when(ticketMapper.toTicketResponse(any())).thenAnswer(inv ->
                TicketResponse.builder().status(ticket.getStatus()).build()
        );

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(step1.getId());

        TicketResponse response = staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request);

        assertThat(response.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(step1.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        verify(ticketWorkflowEngine).handleStepCompletion(step1.getId());
        verify(ticketRepository, never()).save(any());
        verify(ticketHistoryRepository).save(any());
    }

    @Test
    @DisplayName("resolveStep_finalStep_ticketTransitionToCompletedNotResolved")
    void resolveStep_finalStep_ticketTransitionToCompletedNotResolved() {
        setupSecurityContext();

        TicketStep step1 = new TicketStep();
        step1.setId(UUID.randomUUID());
        step1.setStatus(AssignmentStatus.RESOLVED);
        step1.setTicket(ticket);

        TicketStep step2 = new TicketStep();
        step2.setId(UUID.randomUUID());
        step2.setStatus(AssignmentStatus.IN_PROGRESS);
        step2.setIsPDF(true);
        step2.setAssignee(staffUser);
        step2.setTicket(ticket);

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(step1, step2)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                eq(step2.getId()), anyCollection())).thenReturn(true);
        doAnswer(inv -> {
            ticket.setStatus(TicketStatus.COMPLETED);
            return null;
        }).when(ticketWorkflowEngine).handleStepCompletion(step2.getId());

        when(ticketMapper.toTicketResponse(any())).thenAnswer(inv ->
                TicketResponse.builder().status(ticket.getStatus()).build()
        );

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(step2.getId());

        TicketResponse response = staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request);

        assertThat(response.getStatus()).isEqualTo(TicketStatus.COMPLETED);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.COMPLETED);
        assertThat(step2.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        verify(ticketWorkflowEngine).handleStepCompletion(step2.getId());
        verify(ticketRepository, never()).save(any());
        verify(ticketHistoryRepository).save(any());
    }

    @Test
    @DisplayName("updateTicketStatus_directComplete_whenStepNotResolved_throwsException")
    void updateTicketStatus_directComplete_whenStepNotResolved_throwsException() {
        setupSecurityContext();

        TicketStep step1 = new TicketStep();
        step1.setId(UUID.randomUUID());
        step1.setStatus(AssignmentStatus.RESOLVED);
        step1.setAssignee(staffUser);
        step1.setTicket(ticket);

        TicketStep step2 = new TicketStep();
        step2.setId(UUID.randomUUID());
        step2.setStatus(AssignmentStatus.IN_PROGRESS);
        step2.setIsPDF(true);
        step2.setAssignee(staffUser);
        step2.setTicket(ticket);

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(step1, step2)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(stepAcceptanceSubmissionRepository.existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
                any(), anyCollection())).thenReturn(true);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.COMPLETED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
    }

    @Test
    @DisplayName("resolveStep_whenBothFlagsFalse_resolvesImmediatelyWithoutPdfOrEvidence")
    void resolveStep_whenBothFlagsFalse_resolvesImmediatelyWithoutPdfOrEvidence() {
        setupSecurityContext();

        TicketStep step1 = new TicketStep();
        step1.setId(UUID.randomUUID());
        step1.setStatus(AssignmentStatus.IN_PROGRESS);
        step1.setIsPDF(false);
        step1.setIsImage(false);
        step1.setAssignee(staffUser);
        step1.setTicket(ticket);

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(step1)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(step1.getId())).thenReturn(false);
        doAnswer(inv -> {
            ticket.setStatus(TicketStatus.RESOLVED);
            return null;
        }).when(ticketWorkflowEngine).handleStepCompletion(step1.getId());
        when(ticketMapper.toTicketResponse(any())).thenAnswer(inv ->
                TicketResponse.builder().status(ticket.getStatus()).build()
        );

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(step1.getId());

        TicketResponse response = staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request);

        assertThat(response.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        assertThat(step1.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        verify(stepAcceptanceSubmissionRepository, never()).existsByTicketStep_IdAndStatusInAndIsDeletedFalse(any(), anyCollection());
        verify(resolutionEvidenceRepository, never()).existsByTicketStep_Id(any());
        verify(ticketWorkflowEngine).handleStepCompletion(step1.getId());
    }

    @Test
    @DisplayName("resolveStep_whenIsImageTrueWithoutEvidence_throwsEvidenceRequired")
    void resolveStep_whenIsImageTrueWithoutEvidence_throwsEvidenceRequired() {
        setupSecurityContext();

        TicketStep step1 = new TicketStep();
        step1.setId(UUID.randomUUID());
        step1.setStatus(AssignmentStatus.IN_PROGRESS);
        step1.setIsPDF(false);
        step1.setIsImage(true);
        step1.setAssignee(staffUser);
        step1.setTicket(ticket);

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(step1)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(resolutionEvidenceRepository.existsByTicketStep_Id(step1.getId())).thenReturn(false);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(step1.getId());

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.EVIDENCE_REQUIRED);
    }

    @Test
    @DisplayName("startStep_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet")
    void startStep_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet() {
        setupSecurityContext();

        TicketStep prereqStep = new TicketStep();
        prereqStep.setId(UUID.randomUUID());
        prereqStep.setStatus(AssignmentStatus.IN_PROGRESS);

        TicketStep targetStep = new TicketStep();
        targetStep.setId(UUID.randomUUID());
        targetStep.setStatus(AssignmentStatus.ASSIGNED);
        targetStep.setAssignee(staffUser);
        targetStep.setTicket(ticket);
        targetStep.setDependsOn(Set.of(prereqStep));

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(prereqStep, targetStep)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(targetStep.getId());

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);
    }

    @Test
    @DisplayName("completeStep_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet")
    void completeStep_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet() {
        setupSecurityContext();

        TicketStep prereqStep = new TicketStep();
        prereqStep.setId(UUID.randomUUID());
        prereqStep.setStatus(AssignmentStatus.ASSIGNED);

        TicketStep targetStep = new TicketStep();
        targetStep.setId(UUID.randomUUID());
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);
        targetStep.setAssignee(staffUser);
        targetStep.setTicket(ticket);
        targetStep.setDependsOn(Set.of(prereqStep));

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setSteps(new ArrayList<>(List.of(prereqStep, targetStep)));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(targetStep.getId());

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);
    }

    @Test
    @DisplayName("submitEvidence_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet")
    void submitEvidence_whenPrerequisitesNotMet_throwsStepPrerequisitesNotMet() {
        setupSecurityContext();

        TicketStep prereqStep = new TicketStep();
        prereqStep.setId(UUID.randomUUID());
        prereqStep.setStatus(AssignmentStatus.IN_PROGRESS);

        TicketStep targetStep = new TicketStep();
        targetStep.setId(UUID.randomUUID());
        targetStep.setStatus(AssignmentStatus.ASSIGNED);
        targetStep.setAssignee(staffUser);
        targetStep.setTicket(ticket);
        targetStep.setDependsOn(Set.of(prereqStep));

        when(ticketStepRepository.findById(targetStep.getId())).thenReturn(Optional.of(targetStep));

        MultipartFile file = mock(MultipartFile.class);

        assertThatThrownBy(() -> staffTicketService.submitEvidence(targetStep.getId(), List.of(file), "Bằng chứng"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_PREREQUISITES_NOT_MET);
    }

    @Test
    @DisplayName("submitEvidence_validFilesAndNote_savesEvidencesAndHistory")
    void submitEvidence_validFilesAndNote_savesEvidencesAndHistory() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);

        when(ticketStepRepository.findById(targetStep.getId())).thenReturn(Optional.of(targetStep));

        MultipartFile file1 = mock(MultipartFile.class);
        MultipartFile file2 = mock(MultipartFile.class);
        List<MultipartFile> files = List.of(file1, file2);

        ImageUploadResponse up1 = ImageUploadResponse.builder().secureUrl("https://cloudinary.com/ev1.jpg").build();
        ImageUploadResponse up2 = ImageUploadResponse.builder().secureUrl("https://cloudinary.com/ev2.png").build();
        when(ticketService.uploadImage(files, "cityfix/evidences")).thenReturn(List.of(up1, up2));

        ResolutionEvidence ev1 = ResolutionEvidence.builder().evidenceId(UUID.randomUUID()).imageUrl("https://cloudinary.com/ev1.jpg").build();
        ResolutionEvidence ev2 = ResolutionEvidence.builder().evidenceId(UUID.randomUUID()).imageUrl("https://cloudinary.com/ev2.png").build();
        when(evidenceMapper.toResolutionEvidence(eq(targetStep), eq(staffUser), anyString(), eq("Đã sửa xong"))).thenReturn(ev1, ev2);
        when(resolutionEvidenceRepository.saveAll(anyList())).thenReturn(List.of(ev1, ev2));

        ResolutionEvidenceResponse res1 = ResolutionEvidenceResponse.builder().evidenceId(ev1.getEvidenceId()).imageUrl("https://cloudinary.com/ev1.jpg").build();
        ResolutionEvidenceResponse res2 = ResolutionEvidenceResponse.builder().evidenceId(ev2.getEvidenceId()).imageUrl("https://cloudinary.com/ev2.png").build();
        when(evidenceMapper.toResponseList(List.of(ev1, ev2))).thenReturn(List.of(res1, res2));

        List<ResolutionEvidenceResponse> result = staffTicketService.submitEvidence(targetStep.getId(), files, "Đã sửa xong");

        assertThat(result).hasSize(2);
        verify(resolutionEvidenceRepository).saveAll(anyList());
        verify(ticketHistoryRepository).save(any());
    }

    @Test
    @DisplayName("submitEvidence_emptyOrNullFilesList_throwsInvalidFileFormat")
    void submitEvidence_emptyOrNullFilesList_throwsInvalidFileFormat() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);

        when(ticketStepRepository.findById(targetStep.getId())).thenReturn(Optional.of(targetStep));
        when(ticketService.uploadImage(Collections.emptyList(), "cityfix/evidences"))
                .thenThrow(new AppException(ErrorCode.INVALID_FILE_FORMAT));

        assertThatThrownBy(() -> staffTicketService.submitEvidence(targetStep.getId(), Collections.emptyList(), "Note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_FILE_FORMAT);

        verify(resolutionEvidenceRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("submitEvidence_fileExceedsMax10MbLimit_throwsFileSizeExceeded")
    void submitEvidence_fileExceedsMax10MbLimit_throwsFileSizeExceeded() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);

        MultipartFile oversizedFile = mock(MultipartFile.class);
        List<MultipartFile> files = List.of(oversizedFile);

        when(ticketStepRepository.findById(targetStep.getId())).thenReturn(Optional.of(targetStep));
        when(ticketService.uploadImage(files, "cityfix/evidences"))
                .thenThrow(new AppException(ErrorCode.FILE_SIZE_EXCEEDED));

        assertThatThrownBy(() -> staffTicketService.submitEvidence(targetStep.getId(), files, "Note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.FILE_SIZE_EXCEEDED);

        verify(resolutionEvidenceRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("submitEvidence_whenStepDeadlineExceeded_throwsStepDeadlineExceeded")
    void submitEvidence_whenStepDeadlineExceeded_throwsStepDeadlineExceeded() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);
        targetStep.setDeadline(java.time.LocalDateTime.now().minusMinutes(5));

        MultipartFile file = mock(MultipartFile.class);
        when(ticketStepRepository.findById(targetStep.getId())).thenReturn(Optional.of(targetStep));

        assertThatThrownBy(() -> staffTicketService.submitEvidence(targetStep.getId(), List.of(file), "Note"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_DEADLINE_EXCEEDED);

        verify(ticketService, never()).uploadImage(any(), any());
        verify(resolutionEvidenceRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("updateTicketStatus_whenStepDeadlineExceededForStaff_throwsStepDeadlineExceeded")
    void updateTicketStatus_whenStepDeadlineExceededForStaff_throwsStepDeadlineExceeded() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);
        targetStep.setDeadline(java.time.LocalDateTime.now().minusMinutes(5));
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(targetStep.getId());

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.STEP_DEADLINE_EXCEEDED);

        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStatus_withDetachedStaffPrincipalSameDepartment_resolvesDepartmentViaRepositoryAndSucceeds")
    void updateTicketStatus_withDetachedStaffPrincipalSameDepartment_resolvesDepartmentViaRepositoryAndSucceeds() {
        User detachedStaff = spy(new User());
        detachedStaff.setUserId(UUID.randomUUID());
        detachedStaff.setEmail("detached-staff@cityfix.com");
        detachedStaff.setRole(new Role(UUID.randomUUID(), "STAFF"));
        lenient().when(detachedStaff.getUserDepartments())
                .thenThrow(new org.hibernate.LazyInitializationException("detached principal"));

        SecurityContextHolder.setContext(securityContext);
        when(securityContext.getAuthentication()).thenReturn(
                new UsernamePasswordAuthenticationToken(detachedStaff, null, Collections.emptyList())
        );

        User colleagueAssignee = new User();
        colleagueAssignee.setUserId(UUID.randomUUID());
        colleagueAssignee.setEmail("colleague@cityfix.com");
        colleagueAssignee.setRole(new Role(UUID.randomUUID(), "STAFF"));

        TicketStep step = new TicketStep();
        step.setId(UUID.randomUUID());
        step.setStatus(AssignmentStatus.ASSIGNED);
        step.setAssignee(colleagueAssignee);
        step.setTicket(ticket);
        ticket.getSteps().add(step);

        when(userDepartmentRepository.findDepartmentsByUserId(detachedStaff.getUserId()))
                .thenReturn(List.of(department));
        when(userDepartmentRepository.findDepartmentsByUserId(colleagueAssignee.getUserId()))
                .thenReturn(List.of(department));
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenReturn(ticket);
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenReturn(TicketResponse.builder().build());

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest("bắt đầu xử lý");
        TicketResponse response = staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, request);

        assertThat(response).isNotNull();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        verify(userDepartmentRepository, atLeastOnce()).findDepartmentsByUserId(detachedStaff.getUserId());
        verify(userDepartmentRepository, atLeastOnce()).findDepartmentsByUserId(colleagueAssignee.getUserId());
        verify(detachedStaff, never()).getUserDepartments();
    }

    @Test
    @DisplayName("updateTicketStatus_resolvedStepWithIncompleteSubSteps_throwsSubStepsIncomplete")
    void updateTicketStatus_resolvedStepWithIncompleteSubSteps_throwsSubStepsIncomplete() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.IN_PROGRESS);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(targetStep.getId())).thenReturn(true);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(targetStep.getId());

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);

        verify(ticketStepRepository, never()).save(any());
        verify(ticketWorkflowEngine, never()).handleStepCompletion(any());
    }

    @Test
    @DisplayName("updateTicketStatus_directTicketCloseWithIncompleteSubSteps_throwsSubStepsIncomplete")
    void updateTicketStatus_directTicketCloseWithIncompleteSubSteps_throwsSubStepsIncomplete() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep targetStep = ticket.getSteps().get(0);
        targetStep.setStatus(AssignmentStatus.RESOLVED);
        ticket.setStatus(TicketStatus.IN_PROGRESS);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepSubStepRepository.existsByTicketStep_IdInAndIsCompletedFalse(List.of(targetStep.getId())))
                .thenReturn(true);

        UpdateStaffTicketStatusRequest request = new UpdateStaffTicketStatusRequest();
        request.setStepId(null);

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.RESOLVED, request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUB_STEPS_INCOMPLETE);

        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("startQueuedTicket_whenAtHeadOfQueue_transitionsToInProgressAndRecalculatesDeadline")
    void startQueuedTicket_whenAtHeadOfQueue_transitionsToInProgressAndRecalculatesDeadline() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep step = ticket.getSteps().get(0);
        step.setQueuedAt(LocalDateTime.now().minusMinutes(30));

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(staffTicketQueueService.arePrerequisitesMet(step)).thenReturn(true);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());
        when(ticketMapper.toTicketResponse(any(Ticket.class))).thenAnswer(inv -> {
            Ticket t = inv.getArgument(0);
            return TicketResponse.builder().id(t.getTicketId()).status(t.getStatus()).build();
        });

        TicketResponse response = staffTicketService.startQueuedTicket(ticketId, new UpdateStaffTicketStatusRequest("Bắt đầu xử lý"));

        assertThat(response.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(step.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(step.getQueuedAt()).isNull();
        assertThat(step.getStartedAt()).isNotNull();
        verify(staffTicketQueueService).lockStaffQueue(staffUser.getUserId());
        verify(staffTicketQueueService).validateTicketAtQueueHead(staffUser.getUserId(), ticketId);
        verify(staffTicketQueueService).recalculateDeadlinesOnStepStart(eq(ticket), eq(List.of(step)), any(LocalDateTime.class));
        verify(staffAvailabilitySyncService).markBusy(staffUser.getUserId());
    }

    @Test
    @DisplayName("startQueuedTicket_whenNotAtQueueHead_throwsTicketNotAtQueueHead")
    void startQueuedTicket_whenNotAtQueueHead_throwsTicketNotAtQueueHead() {
        setupSecurityContext();
        setupActiveAssignment();
        TicketStep step = ticket.getSteps().get(0);

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(staffTicketQueueService.arePrerequisitesMet(step)).thenReturn(true);
        doThrow(new AppException(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD))
                .when(staffTicketQueueService).validateTicketAtQueueHead(staffUser.getUserId(), ticketId);

        assertThatThrownBy(() -> staffTicketService.startQueuedTicket(ticketId, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD);

        verify(ticketStepRepository, never()).save(any());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateTicketStatus_legacyEndpointWhenNotAtQueueHead_throwsTicketNotAtQueueHead")
    void updateTicketStatus_legacyEndpointWhenNotAtQueueHead_throwsTicketNotAtQueueHead() {
        setupSecurityContext();
        setupActiveAssignment();

        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        doThrow(new AppException(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD))
                .when(staffTicketQueueService).validateTicketAtQueueHead(staffUser.getUserId(), ticketId);

        assertThatThrownBy(() -> staffTicketService.updateTicketStatus(ticketId, TicketStatus.IN_PROGRESS, null))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD);

        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("getMyQueuedTickets_returnsPriorityFifoListWithQueuePositionAndCanStart")
    void getMyQueuedTickets_returnsPriorityFifoListWithQueuePositionAndCanStart() {
        setupSecurityContext();
        Ticket sosTicket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(true).build();
        Ticket normalTicket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(false).build();
        TicketStep sosStep = TicketStep.builder().id(UUID.randomUUID()).ticket(sosTicket).assignee(staffUser).status(AssignmentStatus.ASSIGNED).build();
        TicketStep normalStep = TicketStep.builder().id(UUID.randomUUID()).ticket(normalTicket).assignee(staffUser).status(AssignmentStatus.ASSIGNED).build();

        LocalDateTime now = LocalDateTime.now();
        when(staffTicketQueueService.getOrderedQueueEntries(staffUser.getUserId())).thenReturn(List.of(
                StaffTicketQueueService.QueuedTicketEntry.builder()
                        .queuePosition(1).canStart(true).isLifeThreatening(true).queuedAt(now)
                        .ticket(sosTicket).readySteps(List.of(sosStep)).build(),
                StaffTicketQueueService.QueuedTicketEntry.builder()
                        .queuePosition(2).canStart(false).isLifeThreatening(false).queuedAt(now.minusMinutes(5))
                        .ticket(normalTicket).readySteps(List.of(normalStep)).build()
        ));
        when(ticketMapper.toTicketResponse(sosTicket)).thenReturn(TicketResponse.builder().id(sosTicket.getTicketId()).build());
        when(ticketMapper.toTicketResponse(normalTicket)).thenReturn(TicketResponse.builder().id(normalTicket.getTicketId()).build());

        var result = staffTicketService.getMyQueuedTickets();

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getQueuePosition()).isEqualTo(1);
        assertThat(result.get(0).isCanStart()).isTrue();
        assertThat(result.get(0).isLifeThreatening()).isTrue();
        assertThat(result.get(1).getQueuePosition()).isEqualTo(2);
        assertThat(result.get(1).isCanStart()).isFalse();
        assertThat(result.get(1).isLifeThreatening()).isFalse();
    }
}
