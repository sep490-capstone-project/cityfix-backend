package com.cityfix.backend.listener;

import com.cityfix.backend.event.SosTicketStatusChangedEvent;
import com.cityfix.backend.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class SosTicketStatusChangedEventListener {

    private final NotificationService notificationService;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleSosTicketStatusChanged(SosTicketStatusChangedEvent event) {
        if (event == null || event.getTicketId() == null) {
            return;
        }
        try {
            log.info("Processing SosTicketStatusChangedEvent after commit for ticketId={}, transition={}->{}",
                    event.getTicketId(), event.getPrevStatus(), event.getNewStatus());
            notificationService.processSosTicketStatusChanged(
                    event.getTicketId(),
                    event.getPrevStatus(),
                    event.getNewStatus()
            );
        } catch (Exception e) {
            log.error("Failed to process SosTicketStatusChangedEvent for ticketId={}: {}",
                    event.getTicketId(), e.getMessage(), e);
        }
    }
}

