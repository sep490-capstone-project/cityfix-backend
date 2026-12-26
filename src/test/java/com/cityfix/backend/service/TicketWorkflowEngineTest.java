package com.cityfix.backend.service;

import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.ActionType;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.ResolutionEvidenceRepository;
import com.cityfix.backend.repository.TicketHistoryRepository;
import com.cityfix.backend.repository.TicketRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.service.impl.TicketWorkflowEngineImpl;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TicketWorkflowEngineTest {

    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private ResolutionEvidenceRepository resolutionEvidenceRepository;
    @Mock
    private TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private NotificationService notificationService;
    @Mock
    private StaffAvailabilitySyncService staffAvailabilitySyncService;
    @Mock
    private StaffTicketQueueService staffTicketQueueService;

    @InjectMocks
    private TicketWorkflowEngineImpl workflowEngine;

    private Ticket mockTicket;
    private User mockCitizen;
    private Step mockStep1Def;
    private Step mockStep2Def;
    private TicketStep mockStep1;
    private TicketStep mockStep2;

    @BeforeEach
    void setUp() {
        mockCitizen = User.builder()
                .userId(UUID.randomUUID())
                .fullName("Nguyễn Văn A")
                .email("citizen@example.com")
                .build();

        mockTicket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .user(mockCitizen)
                .status(TicketStatus.IN_PROGRESS)
                .build();

        mockStep1Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1: Khảo sát").duration(4).build();
        mockStep2Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 2: Sửa chữa").duration(6).build();

        mockStep1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(mockStep1Def)
                .status(AssignmentStatus.COMPLETED)
                .dependsOn(new HashSet<>())
                .build();

        mockStep2 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(mockStep2Def)
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(List.of(mockStep1)))
                .build();
    }

    @Test
    @DisplayName("stepCompleted_transitionsDependentStepToInProgress")
    void stepCompleted_transitionsDependentStepToInProgress() {
        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep1.getId());

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(mockStep2.getStartedAt()).isNotNull();
        assertThat(mockStep2.getDeadline()).isEqualTo(mockStep2.getStartedAt().plusHours(6));
        verify(ticketStepRepository, atLeastOnce()).save(mockStep2);
        verify(ticketHistoryRepository, times(1)).save(any(TicketHistory.class));
        verify(notificationService, times(1)).notifyStepStarted(eq(mockStep2), any());
        verify(notificationService, times(1)).notifyStepCompleted(eq(mockStep1), any(), eq(false));
    }

    @Test
    @DisplayName("stepCompleted_parallelFanOut_activatesMultipleDownstreamStepsConcurrently")
    void stepCompleted_parallelFanOut_activatesMultipleDownstreamStepsConcurrently() {
        // Step 3 also depends on Step 1 (Fan-out)
        Step mockStep3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3: Lắp đặt biển báo").duration(2).build();
        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(mockStep3Def)
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(List.of(mockStep1)))
                .build();

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep1.getId());

        // Both Step 2 and Step 3 must be activated to IN_PROGRESS simultaneously
        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        verify(ticketStepRepository).save(mockStep2);
        verify(ticketStepRepository).save(mockStep3);
        verify(notificationService).notifyStepStarted(eq(mockStep2), any());
        verify(notificationService).notifyStepStarted(eq(mockStep3), any());
    }

    @Test
    @DisplayName("stepCompleted_fanIn_doesNotActivateUntilAllPrerequisitesResolved")
    void stepCompleted_fanIn_doesNotActivateUntilAllPrerequisitesResolved() {
        // Step 3 depends on both Step 1 and Step 2
        Step mockStep3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3: Nghiệm thu").duration(2).build();
        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(mockStep3Def)
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(List.of(mockStep1, mockStep2)))
                .build();

        // Step 2 is still IN_PROGRESS (not resolved)
        mockStep2.setStatus(AssignmentStatus.IN_PROGRESS);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));

        workflowEngine.handleStepCompletion(mockStep1.getId());

        // Step 3 MUST remain ASSIGNED because Step 2 is not RESOLVED/COMPLETED
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        verify(ticketStepRepository, never()).save(mockStep3);
    }

    @Test
    @DisplayName("stepCompleted_fanIn_activatesWhenLastPrerequisiteCompletes")
    void stepCompleted_fanIn_activatesWhenLastPrerequisiteCompletes() {
        // Step 3 depends on both Step 1 and Step 2
        Step mockStep3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3: Nghiệm thu").duration(2).build();
        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(mockStep3Def)
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(new HashSet<>(List.of(mockStep1, mockStep2)))
                .build();

        // Step 1 was already COMPLETED earlier
        mockStep1.setStatus(AssignmentStatus.COMPLETED);
        // Now Step 2 completes
        mockStep2.setStatus(AssignmentStatus.RESOLVED);

        when(ticketStepRepository.findById(mockStep2.getId())).thenReturn(Optional.of(mockStep2));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep2.getId());

        // Now both Step 1 and Step 2 are satisfied -> Step 3 must be activated
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        verify(ticketStepRepository, atLeastOnce()).save(mockStep3);
    }

    @Test
    @DisplayName("lastStepCompleted_resolvesOverallTicket")
    void lastStepCompleted_resolvesOverallTicket() {
        mockStep1.setStatus(AssignmentStatus.COMPLETED);
        mockStep2.setStatus(AssignmentStatus.COMPLETED);

        when(ticketStepRepository.findById(mockStep2.getId())).thenReturn(Optional.of(mockStep2));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep2.getId());

        assertThat(mockTicket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        verify(ticketRepository, times(1)).save(mockTicket);
        verify(ticketHistoryRepository, times(1)).save(any(TicketHistory.class));
        verify(notificationService, times(1)).notifyStepCompleted(eq(mockStep2), any(), eq(true));
        verify(notificationService, times(1)).notifySosTicketStatusChanged(eq(mockTicket), any(), eq(TicketStatus.RESOLVED));
    }

    @Test
    @DisplayName("allStepsResolved_transitionsTicketToResolved")
    void allStepsResolved_transitionsTicketToResolved() {
        mockStep1.setStatus(AssignmentStatus.RESOLVED);
        mockStep2.setStatus(AssignmentStatus.RESOLVED);

        when(ticketStepRepository.findById(mockStep2.getId())).thenReturn(Optional.of(mockStep2));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep2.getId());

        assertThat(mockTicket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        verify(ticketRepository, times(1)).save(mockTicket);
        verify(ticketHistoryRepository, times(1)).save(any(TicketHistory.class));
        verify(notificationService, times(1)).notifyStepCompleted(eq(mockStep2), any(), eq(true));
        verify(notificationService, times(1)).notifySosTicketStatusChanged(eq(mockTicket), any(), eq(TicketStatus.RESOLVED));
    }

    @Test
    @DisplayName("singleStepTicket_resolvesImmediately")
    void singleStepTicket_resolvesImmediately() {
        mockStep1.setStatus(AssignmentStatus.COMPLETED);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep1.getId());

        assertThat(mockTicket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        verify(ticketRepository, times(1)).save(mockTicket);
        verify(notificationService, times(1)).notifyStepCompleted(eq(mockStep1), any(), eq(true));
        verify(notificationService, times(1)).notifySosTicketStatusChanged(eq(mockTicket), any(), eq(TicketStatus.RESOLVED));
    }

    @Test
    @DisplayName("handleStepCompletion_ticketAlreadyInPersistenceContext_flushesLocksAndRefreshesToPreventStaleL1Cache")
    void handleStepCompletion_ticketAlreadyInPersistenceContext_flushesLocksAndRefreshesToPreventStaleL1Cache() {
        EntityManager mockEntityManager = mock(EntityManager.class);
        ReflectionTestUtils.setField(workflowEngine, "entityManager", mockEntityManager);

        mockStep1.setStatus(AssignmentStatus.COMPLETED);
        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(mockEntityManager.contains(mockTicket)).thenReturn(true);
        when(ticketStepRepository.findByTicket_TicketId(mockTicket.getTicketId())).thenReturn(List.of(mockStep1));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any())).thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep1.getId());

        InOrder order = inOrder(mockEntityManager, ticketRepository);
        order.verify(mockEntityManager).flush();
        order.verify(ticketRepository).lockTicketRowById(mockTicket.getTicketId());
        order.verify(ticketRepository).findById(mockTicket.getTicketId());
        order.verify(mockEntityManager).refresh(mockTicket);
    }

    @Test
    @DisplayName("handleStepReopen_directDependent_revertsToAssignedClearsEvidenceAndPreservesNotes")
    void handleStepReopen_directDependent_revertsToAssignedClearsEvidenceAndPreservesNotes() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        User staff2 = User.builder().userId(UUID.randomUUID()).fullName("Staff B").build();

        ResolutionEvidence ev1 = ResolutionEvidence.builder()
                .evidenceId(UUID.randomUUID())
                .ticketStep(mockStep1)
                .imageUrl("https://cdn.example/step1.jpg")
                .resolutionNote("Staff 1 old note")
                .build();
        ResolutionEvidence ev2 = ResolutionEvidence.builder()
                .evidenceId(UUID.randomUUID())
                .ticketStep(mockStep2)
                .imageUrl("https://cdn.example/step2.jpg")
                .resolutionNote("Staff 2 old note")
                .build();

        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);
        mockStep1.setEvidences(new ArrayList<>(List.of(ev1)));

        LocalDateTime originalDeadline = LocalDateTime.now().plusHours(8);
        mockStep2.setAssignee(staff2);
        mockStep2.setStatus(AssignmentStatus.RESOLVED);
        mockStep2.setStartedAt(LocalDateTime.now().minusHours(2));
        mockStep2.setCompletedAt(LocalDateTime.now().minusHours(1));
        mockStep2.setDeadline(originalDeadline);
        mockStep2.setNotes("Hướng dẫn ban đầu từ Manager cho bước 2");
        mockStep2.setEvidences(new ArrayList<>(List.of(ev2)));

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection()))
                .thenReturn(List.of(ev1, ev2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Bước 1 làm chưa đạt yêu cầu");

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep2.getStartedAt()).isNull();
        assertThat(mockStep2.getCompletedAt()).isNull();
        assertThat(mockStep2.getDeadline()).isEqualTo(originalDeadline);
        assertThat(mockStep2.getNotes()).isEqualTo("Hướng dẫn ban đầu từ Manager cho bước 2");
        assertThat(mockStep1.getEvidences()).isEmpty();
        assertThat(mockStep2.getEvidences()).isEmpty();

        verify(resolutionEvidenceRepository).findByTicketStep_IdIn(Set.of(mockStep1.getId(), mockStep2.getId()));
        verify(resolutionEvidenceRepository).deleteAll(List.of(ev1, ev2));
        verify(ticketStepRepository).save(mockStep2);
        verify(ticketHistoryMapper).toTicketHistory(
                eq(mockTicket), eq(manager), eq(ActionType.ASSIGNED),
                eq(TicketStatus.IN_PROGRESS), eq(TicketStatus.IN_PROGRESS),
                contains("Bước 1 làm chưa đạt yêu cầu")
        );
        verify(ticketHistoryRepository).save(any(TicketHistory.class));
        verify(notificationService).createAndSendNotification(
                eq(mockTicket), eq(List.of(staff2)), anyString(), contains("Bước 1: Khảo sát")
        );
    }

    @Test
    @DisplayName("handleStepReopen_transitiveChain_revertsAllDownstreamSteps")
    void handleStepReopen_transitiveChain_revertsAllDownstreamSteps() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        Step mockStep3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3: Nghiệm thu").duration(2).build();
        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(mockStep3Def)
                .status(AssignmentStatus.COMPLETED)
                .startedAt(LocalDateTime.now().minusHours(2))
                .completedAt(LocalDateTime.now().minusHours(1))
                .dependsOn(new HashSet<>(List.of(mockStep2)))
                .build();

        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);
        mockStep2.setStatus(AssignmentStatus.RESOLVED);
        mockStep2.setStartedAt(LocalDateTime.now().minusHours(4));
        mockStep2.setCompletedAt(LocalDateTime.now().minusHours(3));

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Làm lại từ bước 1");

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep2.getStartedAt()).isNull();
        assertThat(mockStep2.getCompletedAt()).isNull();
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep3.getStartedAt()).isNull();
        assertThat(mockStep3.getCompletedAt()).isNull();
        verify(ticketStepRepository, times(1)).save(mockStep2);
        verify(ticketStepRepository, times(1)).save(mockStep3);
    }

    @Test
    @DisplayName("handleStepReopen_diamondDag_revertsEachDownstreamStepOnce")
    void handleStepReopen_diamondDag_revertsEachDownstreamStepOnce() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        Step step3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3").duration(2).build();
        Step step4Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 4").duration(2).build();

        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(step3Def)
                .status(AssignmentStatus.RESOLVED)
                .dependsOn(new HashSet<>(List.of(mockStep1)))
                .build();
        TicketStep mockStep4 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(step4Def)
                .status(AssignmentStatus.IN_PROGRESS)
                .dependsOn(new HashSet<>(List.of(mockStep2, mockStep3)))
                .build();

        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);
        mockStep2.setStatus(AssignmentStatus.RESOLVED);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3, mockStep4));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Làm lại");

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep4.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        verify(ticketStepRepository, times(1)).save(mockStep2);
        verify(ticketStepRepository, times(1)).save(mockStep3);
        verify(ticketStepRepository, times(1)).save(mockStep4);
    }

    @Test
    @DisplayName("handleStepReopen_fanIn_doesNotRevertIndependentPrerequisite")
    void handleStepReopen_fanIn_doesNotRevertIndependentPrerequisite() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        Step step3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3: Tổng hợp").duration(2).build();

        // S1 và S2 độc lập nhau; S3 phụ thuộc cả S1 và S2
        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);
        mockStep2.setDependsOn(new HashSet<>());
        mockStep2.setStatus(AssignmentStatus.RESOLVED);
        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(step3Def)
                .status(AssignmentStatus.RESOLVED)
                .dependsOn(new HashSet<>(List.of(mockStep1, mockStep2)))
                .build();

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Làm lại bước 1");

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        verify(ticketStepRepository, never()).save(mockStep2);
        verify(ticketStepRepository, times(1)).save(mockStep3);
        verify(resolutionEvidenceRepository).findByTicketStep_IdIn(Set.of(mockStep1.getId(), mockStep3.getId()));
    }

    @Test
    @DisplayName("handleStepReopen_skipsCancelledAndDeletedSteps")
    void handleStepReopen_skipsCancelledAndDeletedSteps() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        TicketStep cancelledDep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .status(AssignmentStatus.CANCELLED)
                .dependsOn(new HashSet<>(List.of(mockStep1)))
                .build();
        TicketStep deletedDep = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .status(AssignmentStatus.RESOLVED)
                .isDeleted(true)
                .dependsOn(new HashSet<>(List.of(mockStep1)))
                .build();

        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, cancelledDep, deletedDep));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());

        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Làm lại");

        assertThat(cancelledDep.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(deletedDep.getStatus()).isEqualTo(AssignmentStatus.RESOLVED);
        verify(ticketStepRepository, never()).save(any(TicketStep.class));
    }

    @Test
    @DisplayName("handleStepReopen_thenHandleStepCompletion_reActivatesOnlyNextReadyStep")
    void handleStepReopen_thenHandleStepCompletion_reActivatesOnlyNextReadyStep() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        Step step3Def = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 3: Hoàn tất").duration(3).build();
        TicketStep mockStep3 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(mockTicket)
                .step(step3Def)
                .status(AssignmentStatus.RESOLVED)
                .dependsOn(new HashSet<>(List.of(mockStep2)))
                .build();

        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);
        mockStep2.setStatus(AssignmentStatus.RESOLVED);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2, mockStep3));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        // 1. Manager cho Bước 1 làm lại -> Bước 2 & 3 về ASSIGNED
        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Làm lại bước 1");
        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);

        // 2. Staff hoàn thành lại Bước 1 (RESOLVED) -> Bước 2 tự động sang IN_PROGRESS, Bước 3 vẫn ASSIGNED
        mockStep1.setStatus(AssignmentStatus.RESOLVED);
        workflowEngine.handleStepCompletion(mockStep1.getId());

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(mockStep2.getStartedAt()).isNotNull();
        assertThat(mockStep3.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
    }

    @Test
    @DisplayName("handleStepCompletion_notifiesUnlockedStaffForDownstreamStep")
    void handleStepCompletion_notifiesUnlockedStaffForDownstreamStep() {
        User staff2 = User.builder().userId(UUID.randomUUID()).fullName("Staff 2").build();
        mockStep2.setAssignee(staff2);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep1.getId());

        verify(notificationService).notifyStepStarted(eq(mockStep2), eq(staff2));
        verify(notificationService).notifyStepUnlockedForStaff(eq(mockStep2), eq(mockStep1));
    }

    @Test
    @DisplayName("handleStepReopen_notifiesReopenedStepAssignee_evenWithoutDownstreamSteps")
    void handleStepReopen_notifiesReopenedStepAssignee_evenWithoutDownstreamSteps() {
        User manager = User.builder().userId(UUID.randomUUID()).fullName("Manager A").build();
        User staff1 = User.builder().userId(UUID.randomUUID()).fullName("Staff 1").build();
        mockStep1.setAssignee(staff1);
        mockStep1.setStatus(AssignmentStatus.IN_PROGRESS);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());

        workflowEngine.handleStepReopen(mockStep1.getId(), manager, "Bằng chứng chưa đạt");

        verify(notificationService).notifyStepReopenedForStaff(eq(mockStep1), eq(manager), eq("Bằng chứng chưa đạt"));
        verify(staffAvailabilitySyncService).markBusy(eq(staff1.getUserId()));
        verify(staffAvailabilitySyncService).syncCompletedTasksCount(eq(staff1.getUserId()));
    }

    @Test
    @DisplayName("handleStepCompletion_syncsStaffAvailabilityForCompletedAndActivatedSteps")
    void handleStepCompletion_syncsStaffAvailabilityForCompletedAndActivatedSteps() {
        User staff1 = User.builder().userId(UUID.randomUUID()).fullName("Staff 1").build();
        User staff2 = User.builder().userId(UUID.randomUUID()).fullName("Staff 2").build();
        mockStep1.setAssignee(staff1);
        mockStep2.setAssignee(staff2);

        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());

        workflowEngine.handleStepCompletion(mockStep1.getId());

        verify(staffAvailabilitySyncService).refreshAvailabilityOnStepFreed(eq(staff1.getUserId()));
        verify(staffAvailabilitySyncService).syncCompletedTasksCount(eq(staff1.getUserId()));
        verify(staffAvailabilitySyncService).markBusy(eq(staff2.getUserId()));
    }

    @Test
    @DisplayName("handleStepCompletion_downstreamStaffAlreadyInProgress_queuesUnlockedStepAsAssigned")
    void handleStepCompletion_downstreamStaffAlreadyInProgress_queuesUnlockedStepAsAssigned() {
        User staff1 = User.builder().userId(UUID.randomUUID()).fullName("Staff 1").build();
        User busyStaff2 = User.builder().userId(UUID.randomUUID()).fullName("Busy Staff 2").build();
        mockStep1.setAssignee(staff1);
        mockStep2.setAssignee(busyStaff2);

        LocalDateTime queuedAt = LocalDateTime.now();
        when(ticketStepRepository.findById(mockStep1.getId())).thenReturn(Optional.of(mockStep1));
        when(ticketRepository.lockTicketRowById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket.getTicketId()));
        when(ticketRepository.findById(mockTicket.getTicketId())).thenReturn(Optional.of(mockTicket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(mockTicket.getTicketId()))
                .thenReturn(List.of(mockStep1, mockStep2));
        when(ticketStepRepository.save(any(TicketStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketHistoryMapper.toTicketHistory(any(), any(), any(), any(), any(), any()))
                .thenReturn(new TicketHistory());
        when(staffTicketQueueService.hasInProgressStep(busyStaff2.getUserId())).thenReturn(true);
        when(staffTicketQueueService.nextQueueTimestamp(eq(busyStaff2.getUserId()), any())).thenReturn(queuedAt);

        workflowEngine.handleStepCompletion(mockStep1.getId());

        assertThat(mockStep2.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(mockStep2.getStartedAt()).isNull();
        assertThat(mockStep2.getQueuedAt()).isEqualTo(queuedAt);
        verify(notificationService, never()).notifyStepStarted(eq(mockStep2), any());
        verify(notificationService).notifyStepAssigned(eq(mockStep2), any());
    }
}
