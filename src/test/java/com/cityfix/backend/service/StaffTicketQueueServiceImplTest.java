package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.StaffTicketQueueService.QueuedTicketEntry;
import com.cityfix.backend.service.impl.StaffTicketQueueServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffTicketQueueServiceImplTest {

    @Mock
    private TicketStepRepository ticketStepRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private StaffTicketQueueServiceImpl queueService;

    private UUID staffId;
    private User staff;

    @BeforeEach
    void setUp() {
        staffId = UUID.randomUUID();
        staff = User.builder().userId(staffId).fullName("Đội 1").build();
    }

    @Test
    @DisplayName("getOrderedQueueEntries_sosAlwaysAheadOfNormalAndFifoWithinEachTier")
    void getOrderedQueueEntries_sosAlwaysAheadOfNormalAndFifoWithinEachTier() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 26, 9, 0);

        Ticket normal1 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(false).build();
        Ticket normal2 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(false).build();
        Ticket sos1 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(true).build();
        Ticket sos2 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(true).build();

        TicketStep stepN1 = TicketStep.builder().id(UUID.randomUUID()).ticket(normal1).assignee(staff).status(AssignmentStatus.ASSIGNED).queuedAt(base.plusMinutes(1)).createdAt(base.plusMinutes(1)).dependsOn(new HashSet<>()).build();
        TicketStep stepN2 = TicketStep.builder().id(UUID.randomUUID()).ticket(normal2).assignee(staff).status(AssignmentStatus.ASSIGNED).queuedAt(base.plusMinutes(2)).createdAt(base.plusMinutes(2)).dependsOn(new HashSet<>()).build();
        TicketStep stepSos1 = TicketStep.builder().id(UUID.randomUUID()).ticket(sos1).assignee(staff).status(AssignmentStatus.ASSIGNED).queuedAt(base.plusMinutes(5)).createdAt(base.plusMinutes(5)).dependsOn(new HashSet<>()).build();
        TicketStep stepSos2 = TicketStep.builder().id(UUID.randomUUID()).ticket(sos2).assignee(staff).status(AssignmentStatus.ASSIGNED).queuedAt(base.plusMinutes(6)).createdAt(base.plusMinutes(6)).dependsOn(new HashSet<>()).build();

        when(ticketStepRepository.findAssignedStepsForQueueByAssignee(eq(staffId), any()))
                .thenReturn(List.of(stepN1, stepN2, stepSos1, stepSos2));

        List<QueuedTicketEntry> entries = queueService.getOrderedQueueEntries(staffId);

        assertThat(entries).hasSize(4);
        assertThat(entries).extracting(e -> e.getTicket().getTicketId())
                .containsExactly(sos1.getTicketId(), sos2.getTicketId(), normal1.getTicketId(), normal2.getTicketId());
        assertThat(entries).extracting(QueuedTicketEntry::getQueuePosition)
                .containsExactly(1, 2, 3, 4);
        assertThat(entries).extracting(QueuedTicketEntry::isCanStart)
                .containsExactly(true, false, false, false);
    }

    @Test
    @DisplayName("getOrderedQueueEntries_skipsStepsWithUnmetPrerequisites")
    void getOrderedQueueEntries_skipsStepsWithUnmetPrerequisites() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 26, 9, 0);
        Ticket blockedTicket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(true).build();
        Ticket readyTicket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(false).build();

        TicketStep unfinishedPrereq = TicketStep.builder().id(UUID.randomUUID()).status(AssignmentStatus.IN_PROGRESS).build();
        TicketStep blockedStep = TicketStep.builder().id(UUID.randomUUID()).ticket(blockedTicket).assignee(staff).status(AssignmentStatus.ASSIGNED)
                .queuedAt(base).createdAt(base).dependsOn(Set.of(unfinishedPrereq)).build();
        TicketStep readyStep = TicketStep.builder().id(UUID.randomUUID()).ticket(readyTicket).assignee(staff).status(AssignmentStatus.ASSIGNED)
                .queuedAt(base.plusMinutes(10)).createdAt(base.plusMinutes(10)).dependsOn(new HashSet<>()).build();

        when(ticketStepRepository.findAssignedStepsForQueueByAssignee(eq(staffId), any()))
                .thenReturn(List.of(blockedStep, readyStep));

        List<QueuedTicketEntry> entries = queueService.getOrderedQueueEntries(staffId);

        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getTicket().getTicketId()).isEqualTo(readyTicket.getTicketId());
        assertThat(entries.get(0).getQueuePosition()).isEqualTo(1);
        assertThat(entries.get(0).isCanStart()).isTrue();
    }

    @Test
    @DisplayName("validateTicketAtQueueHead_blocksNonHeadAndNormalBehindSos")
    void validateTicketAtQueueHead_blocksNonHeadAndNormalBehindSos() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 26, 9, 0);
        Ticket normalTicket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(false).build();
        Ticket sosTicket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(true).build();

        TicketStep stepNormal = TicketStep.builder().id(UUID.randomUUID()).ticket(normalTicket).assignee(staff).status(AssignmentStatus.ASSIGNED).queuedAt(base).createdAt(base).dependsOn(new HashSet<>()).build();
        TicketStep stepSos = TicketStep.builder().id(UUID.randomUUID()).ticket(sosTicket).assignee(staff).status(AssignmentStatus.ASSIGNED).queuedAt(base.plusMinutes(3)).createdAt(base.plusMinutes(3)).dependsOn(new HashSet<>()).build();

        when(ticketStepRepository.findAssignedStepsForQueueByAssignee(eq(staffId), any()))
                .thenReturn(List.of(stepNormal, stepSos));

        // SOS at head -> allowed
        assertThatCode(() -> queueService.validateTicketAtQueueHead(staffId, sosTicket.getTicketId()))
                .doesNotThrowAnyException();

        // Normal shifted to #2 -> blocked
        assertThatThrownBy(() -> queueService.validateTicketAtQueueHead(staffId, normalTicket.getTicketId()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TICKET_NOT_AT_QUEUE_HEAD);
    }

    @Test
    @DisplayName("nextQueueTimestamp_whenNowNotAfterMaxQueuedAt_returnsStrictlyGreaterTimestamp")
    void nextQueueTimestamp_whenNowNotAfterMaxQueuedAt_returnsStrictlyGreaterTimestamp() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 10, 0, 0);
        when(ticketStepRepository.findMaxQueuedAtByAssignee(staffId)).thenReturn(now);

        LocalDateTime next = queueService.nextQueueTimestamp(staffId, now);

        assertThat(next).isAfter(now);
    }

    @Test
    @DisplayName("recalculateDeadlinesOnStepStart_recomputesStartedStepCascadesDownstreamAndUpdatesTicketDeadline")
    void recalculateDeadlinesOnStepStart_recomputesStartedStepCascadesDownstreamAndUpdatesTicketDeadline() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 12, 0);
        Ticket ticket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).build();

        Step master1 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 1").duration(3).build();
        Step master2 = Step.builder().stepId(UUID.randomUUID()).stepName("Bước 2").duration(5).build();

        TicketStep ts1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(master1)
                .status(AssignmentStatus.IN_PROGRESS)
                .deadline(now.minusHours(2)) // cũ đã qua khi nằm trong hàng chờ
                .dependsOn(new HashSet<>())
                .build();
        TicketStep ts2 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(master2)
                .status(AssignmentStatus.ASSIGNED)
                .deadline(now.plusHours(1))
                .dependsOn(Set.of(ts1))
                .build();

        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticket.getTicketId()))
                .thenReturn(List.of(ts1, ts2));

        queueService.recalculateDeadlinesOnStepStart(ticket, List.of(ts1), now);

        assertThat(ts1.getDeadline()).isEqualTo(now.plusHours(3));
        assertThat(ts2.getDeadline()).isEqualTo(now.plusHours(8));
        assertThat(ticket.getDeadline()).isEqualTo(now.plusHours(8));
        verify(ticketStepRepository).saveAll(List.of(ts2));
    }
}
