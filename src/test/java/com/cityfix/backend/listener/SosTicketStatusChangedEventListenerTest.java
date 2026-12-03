package com.cityfix.backend.listener;

import com.cityfix.backend.event.SosTicketStatusChangedEvent;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.service.NotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SosTicketStatusChangedEventListenerTest {

    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private SosTicketStatusChangedEventListener listener;

    @Test
    @DisplayName("handleSosTicketStatusChanged_validEvent_delegatesToNotificationService")
    void handleSosTicketStatusChanged_validEvent_delegatesToNotificationService() {
        UUID ticketId = UUID.randomUUID();
        SosTicketStatusChangedEvent event = new SosTicketStatusChangedEvent(
                ticketId, TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS
        );

        listener.handleSosTicketStatusChanged(event);

        verify(notificationService, times(1))
                .processSosTicketStatusChanged(ticketId, TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("handleSosTicketStatusChanged_nullOrMissingTicketId_doesNothing")
    void handleSosTicketStatusChanged_nullOrMissingTicketId_doesNothing() {
        listener.handleSosTicketStatusChanged(null);
        listener.handleSosTicketStatusChanged(new SosTicketStatusChangedEvent(null, TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS));

        verifyNoInteractions(notificationService);
    }
}

