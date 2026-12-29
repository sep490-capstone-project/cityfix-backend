package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.UpdateTicketStepDeadlineRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepOrderRequest;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketStepSubStepResponse;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.TicketStepSubStep;
import com.cityfix.backend.model.entity.User;
import org.hibernate.Hibernate;
import org.mapstruct.AfterMapping;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Mapper(componentModel = "spring", uses = {EvidenceMapper.class})
public interface TicketStepMapper {

    @Mapping(target = "stepId", source = "step.stepId")
    @Mapping(target = "stepName", source = "step.stepName")
    @Mapping(target = "assigneeId", source = "assignee.userId")
    @Mapping(target = "assigneeName", source = "assignee.fullName")
    @Mapping(target = "createdByManagerId", ignore = true)
    @Mapping(target = "createdByManagerName", ignore = true)
    @Mapping(target = "isAdditionalStep", ignore = true)
    @Mapping(target = "isPDF", expression = "java(Boolean.TRUE.equals(ticketStep.getIsPDF()))")
    @Mapping(target = "isImage", expression = "java(Boolean.TRUE.equals(ticketStep.getIsImage()))")
    @Mapping(target = "stepNumber", source = "stepNumber")
    @Mapping(target = "dependsOnStepIds", source = "dependsOn")
    @Mapping(target = "subSteps", source = "subSteps")
    @Mapping(target = "queuedAt", source = "queuedAt")
    @Mapping(target = "queuePosition", ignore = true)
    @Mapping(target = "totalSubSteps", ignore = true)
    @Mapping(target = "completedSubSteps", ignore = true)
    TicketStepResponse toTicketStepResponse(TicketStep ticketStep);

    List<TicketStepResponse> toTicketStepResponseList(List<TicketStep> ticketSteps);

    default List<TicketStepSubStepResponse> mapSubSteps(List<TicketStepSubStep> subSteps) {
        if (subSteps == null || !Hibernate.isInitialized(subSteps) || subSteps.isEmpty()) {
            return Collections.emptyList();
        }
        return subSteps.stream()
                .filter(Objects::nonNull)
                .sorted(Comparator
                        .comparing(TicketStepSubStep::getOrderIndex, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(TicketStepSubStep::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(TicketStepSubStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(this::toTicketStepSubStepResponse)
                .toList();
    }

    default TicketStepSubStepResponse toTicketStepSubStepResponse(TicketStepSubStep subStep) {
        if (subStep == null) {
            return null;
        }
        UUID ticketStepId = subStep.getTicketStep() != null ? subStep.getTicketStep().getId() : null;
        UUID sourceSubStepId = null;
        if (subStep.getSourceSubStep() != null) {
            try {
                sourceSubStepId = subStep.getSourceSubStep().getSubStepId();
            } catch (Exception ignored) {
                sourceSubStepId = null;
            }
        }
        UUID completedById = null;
        String completedByName = null;
        User completedBy = subStep.getCompletedBy();
        if (completedBy != null) {
            try {
                completedById = completedBy.getUserId();
                if (Hibernate.isInitialized(completedBy)) {
                    completedByName = completedBy.getFullName();
                }
            } catch (Exception ignored) {
                completedByName = null;
            }
        }
        return TicketStepSubStepResponse.builder()
                .id(subStep.getId())
                .ticketStepId(ticketStepId)
                .sourceSubStepId(sourceSubStepId)
                .title(subStep.getTitle())
                .description(subStep.getDescription())
                .orderIndex(subStep.getOrderIndex())
                .isCompleted(subStep.isCompleted())
                .completedAt(subStep.getCompletedAt())
                .completedById(completedById)
                .completedByName(completedByName)
                .build();
    }

    @AfterMapping
    default void populateCreatorMetadata(TicketStep source, @MappingTarget TicketStepResponse response) {
        if (source == null || response == null) {
            return;
        }
        User creator = source.getCreatedByManager();
        if (creator != null) {
            response.setAdditionalStep(true);
            try {
                response.setCreatedByManagerId(creator.getUserId());
                if (Hibernate.isInitialized(creator)) {
                    response.setCreatedByManagerName(creator.getFullName());
                }
            } catch (Exception ignored) {
                response.setCreatedByManagerName(null);
            }
        } else {
            response.setAdditionalStep(false);
            response.setCreatedByManagerId(null);
            response.setCreatedByManagerName(null);
        }
    }

    @AfterMapping
    default void populateSubStepCounts(@MappingTarget TicketStepResponse response) {
        if (response == null) {
            return;
        }
        List<TicketStepSubStepResponse> items = response.getSubSteps();
        if (items == null || items.isEmpty()) {
            response.setSubSteps(Collections.emptyList());
            response.setTotalSubSteps(0);
            response.setCompletedSubSteps(0);
            return;
        }
        int total = items.size();
        int completed = (int) items.stream().filter(Objects::nonNull).filter(TicketStepSubStepResponse::isCompleted).count();
        response.setTotalSubSteps(total);
        response.setCompletedSubSteps(completed);
    }

    default List<UUID> mapDependsOnToIds(java.util.Set<TicketStep> dependsOn) {
        if (dependsOn == null || dependsOn.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return dependsOn.stream()
                .filter(java.util.Objects::nonNull)
                .map(TicketStep::getId)
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "ticket", source = "ticket")
    @Mapping(target = "step", source = "step")
    @Mapping(target = "assignee", source = "assignee")
    @Mapping(target = "createdByManager", ignore = true)
    @Mapping(target = "status", source = "status")
    @Mapping(target = "stepNumber", ignore = true)
    @Mapping(target = "dependsOn", ignore = true)
    @Mapping(target = "dependentSteps", ignore = true)
    @Mapping(target = "subSteps", ignore = true)
    @Mapping(target = "startedAt", ignore = true)
    @Mapping(target = "queuedAt", ignore = true)
    @Mapping(target = "completedAt", ignore = true)
    @Mapping(target = "deadline", ignore = true)
    @Mapping(target = "notes", ignore = true)
    @Mapping(target = "isDeleted", ignore = true)
    @Mapping(target = "isPDF", expression = "java(step != null && Boolean.TRUE.equals(step.getIsPDF()))")
    @Mapping(target = "isImage", expression = "java(step != null && Boolean.TRUE.equals(step.getIsImage()))")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    TicketStep toTicketStep(
            com.cityfix.backend.model.entity.Ticket ticket,
            com.cityfix.backend.model.entity.Step step,
            com.cityfix.backend.model.entity.User assignee,
            com.cityfix.backend.model.enums.AssignmentStatus status
    );

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "ticket", source = "ticket")
    @Mapping(target = "step", source = "step")
    @Mapping(target = "assignee", source = "assignee")
    @Mapping(target = "createdByManager", ignore = true)
    @Mapping(target = "status", source = "status")
    @Mapping(target = "stepNumber", ignore = true)
    @Mapping(target = "dependsOn", ignore = true)
    @Mapping(target = "dependentSteps", ignore = true)
    @Mapping(target = "subSteps", ignore = true)
    @Mapping(target = "startedAt", source = "startedAt")
    @Mapping(target = "queuedAt", ignore = true)
    @Mapping(target = "completedAt", ignore = true)
    @Mapping(target = "deadline", source = "deadline")
    @Mapping(target = "notes", source = "notes")
    @Mapping(target = "isDeleted", ignore = true)
    @Mapping(target = "isPDF", expression = "java(step != null && Boolean.TRUE.equals(step.getIsPDF()))")
    @Mapping(target = "isImage", expression = "java(step != null && Boolean.TRUE.equals(step.getIsImage()))")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    TicketStep toTicketStepWithTimeline(
            com.cityfix.backend.model.entity.Ticket ticket,
            com.cityfix.backend.model.entity.Step step,
            com.cityfix.backend.model.entity.User assignee,
            com.cityfix.backend.model.enums.AssignmentStatus status,
            java.time.LocalDateTime startedAt,
            java.time.LocalDateTime deadline,
            String notes
    );

    @BeanMapping(nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateDeadline(UpdateTicketStepDeadlineRequest request, @MappingTarget TicketStep ticketStep);

    @BeanMapping(ignoreByDefault = true)
    @Mapping(target = "startedAt", source = "startedAt")
    @Mapping(target = "deadline", source = "deadline")
    @Mapping(target = "updatedAt", source = "updatedAt")
    void updateTicketStepTimeline(
            java.time.LocalDateTime startedAt,
            java.time.LocalDateTime deadline,
            java.time.LocalDateTime updatedAt,
            @MappingTarget TicketStep ticketStep
    );
}

