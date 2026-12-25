package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.CreateStaffRequest;
import com.cityfix.backend.model.dto.response.NotificationResponse;
import com.cityfix.backend.model.dto.response.StaffRequestResponse;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.TicketStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.UUID;

public interface NotificationService {

    void createAndSendNotification(Ticket ticket, Collection<User> recipients, String title, String content);

    void createAndSendNotification(Collection<User> recipients, String title, String content);

    void notifyStepStarted(TicketStep step, User staff);

    void notifyStepCompleted(TicketStep step, User staff, boolean isTicketResolved);

    void notifyStepDeadlineExceeded(TicketStep step, User staff, LocalDateTime deadline, boolean stepAlreadyCompleted);

    default void notifyStepDeadlineExceeded(TicketStep step, User staff, LocalDateTime deadline) {
        notifyStepDeadlineExceeded(step, staff, deadline, false);
    }

    void notifyStepAssigned(TicketStep step, User actor);

    void notifyStepUnlockedForStaff(TicketStep step, TicketStep prerequisiteStep);

    void notifyStepReopenedForStaff(TicketStep step, User actor, String reason);

    void notifyStepDeadlineUpdatedForStaff(TicketStep step, LocalDateTime oldDeadline, LocalDateTime newDeadline, boolean wasOverdue, User actor);
    
    void notifyRecurringTicketAlert(Ticket ticket, long occurrenceCount, Collection<UUID> recurringTicketIds);
    
    default void notifyRecurringTicketAlert(Ticket ticket, long occurrenceCount) {
        notifyRecurringTicketAlert(ticket, occurrenceCount, java.util.Collections.emptyList());
    }

    void notifySosTicketStatusChanged(Ticket ticket, TicketStatus prevStatus, TicketStatus newStatus);

    void processSosTicketStatusChanged(UUID ticketId, TicketStatus prevStatus, TicketStatus newStatus);

    StaffRequestResponse sendStaffRequestToManager(CreateStaffRequest request);

    Page<NotificationResponse> getMyNotifications(Boolean isRead, Pageable pageable);

    long getUnreadCount();

    NotificationResponse markAsRead(UUID notificationId);

    void markAllAsRead();

    void notifyStepAcceptanceSubmitted(TicketStep step, User staff);

    void notifyStepAcceptanceReviewed(TicketStep step, User manager, boolean approved, String reviewNote);

    void notifyAcceptanceReportCreated(Ticket ticket, int version, User manager, Collection<User> staffs);

    void notifyAcceptanceReportDisputed(Ticket ticket, int version, User staff, User manager, String disputeReason);

    void notifyAcceptanceReportCompleted(Ticket ticket, int version, User finalStaff, Collection<User> participants);
}
