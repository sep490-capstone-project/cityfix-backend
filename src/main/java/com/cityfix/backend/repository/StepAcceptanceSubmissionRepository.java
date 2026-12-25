package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.StepAcceptanceSubmission;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StepAcceptanceSubmissionRepository extends JpaRepository<StepAcceptanceSubmission, UUID> {

    @EntityGraph(attributePaths = {"ticketStep", "ticketStep.ticket", "ticketStep.step", "ticketStep.assignee", "submittedBy", "submittedBy.userProfile", "reviewedBy", "reviewedBy.userProfile"})
    Optional<StepAcceptanceSubmission> findBySubmissionIdAndIsDeletedFalse(UUID submissionId);

    @EntityGraph(attributePaths = {"submittedBy", "submittedBy.userProfile", "reviewedBy", "reviewedBy.userProfile"})
    List<StepAcceptanceSubmission> findByTicketStep_IdAndIsDeletedFalseOrderByCreatedAtDesc(UUID ticketStepId);

    boolean existsByTicketStep_IdAndStatusAndIsDeletedFalse(
            UUID ticketStepId,
            com.cityfix.backend.model.enums.StepAcceptanceStatus status
    );
}

