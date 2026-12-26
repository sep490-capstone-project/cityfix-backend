package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.WorkflowDispatchPlan;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import org.locationtech.jts.geom.Point;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TicketWorkflowEngine {
    void handleStepCompletion(UUID stepId);

    void handleStepReopen(UUID stepId, User actor, String reason);

    WorkflowDispatchPlan prepareWorkflowDispatchPlan(
            List<SubCategory> subCategories,
            Point ticketLocation,
            String rawAddress
    );

    WorkflowDispatchPlan prepareWorkflowDispatchPlan(
            List<SubCategory> subCategories,
            Point ticketLocation,
            String rawAddress,
            boolean isLifeThreatening
    );

    List<TicketStep> instantiateWorkflowSteps(Ticket ticket, WorkflowDispatchPlan plan);

    void cloneSubStepsForTicketSteps(Collection<TicketStep> ticketSteps);
}
