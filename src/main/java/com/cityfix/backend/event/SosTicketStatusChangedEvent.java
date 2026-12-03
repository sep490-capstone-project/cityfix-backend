package com.cityfix.backend.event;

import com.cityfix.backend.model.enums.TicketStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.UUID;

@Getter
@AllArgsConstructor
public class SosTicketStatusChangedEvent {
    private final UUID ticketId;
    private final TicketStatus prevStatus;
    private final TicketStatus newStatus;
}

