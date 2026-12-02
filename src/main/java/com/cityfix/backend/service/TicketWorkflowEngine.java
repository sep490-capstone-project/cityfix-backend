package com.cityfix.backend.service;

import com.cityfix.backend.model.entity.User;

import java.util.UUID;

public interface TicketWorkflowEngine {
    void handleStepCompletion(UUID stepId);

    void handleStepReopen(UUID stepId, User actor, String reason);
}
